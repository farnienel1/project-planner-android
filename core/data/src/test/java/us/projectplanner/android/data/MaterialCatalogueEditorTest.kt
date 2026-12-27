package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The catalogue editor's writes (parity A50) against canned rulebook answers. `material-catalogue-canned.json` was
 * produced by running the packed `canonical-business.js` 1.122.2 with node: each entry of `calls` is a function, the
 * exact arguments Android must pass and the rulebook's answer (constants have no arguments). The fake engine answers
 * only a call whose arguments match exactly, so these tests also prove the input Android builds is the one iOS passes
 * (`materialCatalogueItemFields`, `materialCatalogueItemWriteFields`, `materialContentError`). Nothing here decides who
 * may edit or what is stored: the tests check the editor writes what the answers say, where they say, and nothing when
 * they refuse. The real engine is tested on the emulator (`MaterialCatalogueRulesTest`), the real Firestore rules by
 * `MaterialCatalogueEmulatorTest`.
 */
class MaterialCatalogueEditorTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-catalogue-canned.json")!!.readText()).jsonObject
    private val stored: JsonObject = canned["refs"]!!.jsonObject["stored"]!!.jsonObject

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        val asked = mutableListOf<String>()
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function $args")
            }
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private class FakeReader(var answer: DocumentRead) : DocumentReader {
        val asked = mutableListOf<String>()
        val cacheReads = mutableListOf<String>()
        override suspend fun serverThenCache(path: String): DocumentRead { cacheReads += path; return answer }
        override suspend fun serverOnly(path: String): DocumentRead { asked += path; return answer }
    }

    private fun engine(silent: Set<String> = emptySet()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent)

    private val adminDocument = Json.parseToJsonElement("""{"permissions":{"adminAccess":true}}""").jsonObject
    private val managerDocument =
        Json.parseToJsonElement("""{"permissions":{"managerAccess":true},"permissionLevel":"manager"}""").jsonObject

    private fun session(userDocument: JsonObject = adminDocument) = Session(
        uid = "u1",
        email = null,
        organizationId = "org1",
        organizationName = "Test organisation",
        timeZone = "Europe/London",
        permissionLevel = "admin",
        user = JsonObject(emptyMap()),
        userDocument = userDocument,
    )

    private val cable = CatalogueItemInput(name = " Cable ", orderUnit = "Drum", contentAmount = "50", contentMeasure = "m")
    private val path = "organizations/org1/materialCatalogue/id1"

    private fun plain(value: JsonElement): Any? = when (value) {
        JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.longOrNull ?: value.content.toDouble()
        is JsonObject -> value.mapValues { plain(it.value) }
        is JsonArray -> value.map { plain(it) }
    }

    private fun editor(
        engine: Canned,
        sink: FakeSink = FakeSink(),
        reader: FakeReader = FakeReader(DocumentRead.Found(plain(stored) as Map<String, Any?>, fromCache = false)),
        online: Boolean = true,
    ) = MaterialCatalogueEditor(
        engine,
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        reader,
        MutableStateFlow(online),
        newId = { "id1" },
    )

    @Test fun aNewItemIsTheRulebooksFieldsWithTheWriteMetadata() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).create(session(), cable, emptyList())
        assertEquals(engine.missed.toString(), CatalogueSave.Saved, result)
        val (writtenPath, fields, merge) = sink.sets.single()
        assertEquals(path, writtenPath)
        assertFalse("a new item is written whole", merge)
        // Exactly the rulebook's `set` (nulls already dropped), plus the metadata and the server times.
        val expected = plain(stored) as Map<String, Any?> + mapOf(
            "updatedBy" to "u1",
            "updatedFrom" to "android",
            "updatedAt" to "SERVER_TIME",
            "createdAt" to "SERVER_TIME",
        )
        assertEquals(expected, fields)
        assertEquals("Cable", fields["name"])
        assertEquals("Admin", fields["createdByName"])
    }

    @Test fun whatIsInOneTheRulebookRefusesIsNotSaved() = runTest {
        val sink = FakeSink()
        val result = editor(engine(), sink).create(session(), cable.copy(contentAmount = "12,5"), emptyList())
        assertEquals(CatalogueSave.Invalid("Enter what is in one as a number above 0, or leave it blank."), result)
        assertTrue(sink.written.isEmpty())
    }

    /** RULEBOOK §28: nothing is added to a catalogue that did not load; the CSV upload refuses with the same words. */
    @Test fun nothingIsAddedToACatalogueThatDidNotLoad() = runTest {
        val sink = FakeSink()
        val engine = engine()
        val expected = CatalogueSave.Failed("Your catalogue could not be read, so nothing was changed. Check your connection and try again.")
        assertEquals(expected, editor(engine, sink).create(session(), cable, catalogue = null))
        assertEquals("nor with Add anyway", expected, editor(engine, sink).create(session(), cable, catalogue = null, addAnyway = true))
        assertTrue(sink.written.isEmpty())
        assertFalse("a duplicate is never asked about without it", "materialCatalogueDuplicate" in engine.asked)
    }

    @Test fun aSecondOfTheSameMaterialAsksFirst() = runTest {
        val held = canned["refs"]!!.jsonObject["catalogue"]!!.jsonArray.map { it.jsonObject }
        val sink = FakeSink()
        val e = editor(engine(), sink)
        assertEquals(
            CatalogueSave.Duplicate("\"Cable\" with code \"\" is already in your catalogue. Add anyway?"),
            e.create(session(), cable, held),
        )
        assertTrue(sink.written.isEmpty())
        assertEquals(CatalogueSave.Saved, e.create(session(), cable, held, addAnyway = true))
        assertEquals(path, sink.sets.single().first)
    }

    @Test fun aManagerMayNotChangeTheCatalogue() = runTest {
        val sink = FakeSink()
        val reader = FakeReader(DocumentRead.Missing)
        val e = editor(engine(), sink, reader)
        assertEquals(false, e.mayManage(session(managerDocument)))
        assertEquals(CatalogueSave.NotAllowed, e.create(session(managerDocument), cable, emptyList()))
        assertEquals(CatalogueSave.NotAllowed, e.update(session(managerDocument), "id1", cable, cable))
        assertEquals(CatalogueSave.NotAllowed, e.delete(session(managerDocument), "id1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.committed.isEmpty())
        assertTrue(reader.asked.isEmpty())
    }

    @Test fun offlineNothingIsWrittenAndTheRulebookSaysWhy() = runTest {
        val sink = FakeSink()
        val e = editor(engine(), sink, online = false)
        val expected = CatalogueSave.OnlineOnly("Connect to the internet to change this")
        assertEquals(expected, e.blocked())
        assertEquals(expected, e.create(session(), cable, emptyList()))
        assertEquals(expected, e.delete(session(), "id1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.committed.isEmpty())
        assertNull(editor(engine(), online = true).blocked())
    }

    @Test fun anEditWritesOnlyWhatChanged() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val reader = FakeReader(DocumentRead.Found(plain(stored) as Map<String, Any?>, fromCache = false))
        val result = editor(engine, sink, reader).update(session(), "id1", cable.copy(name = "Cable 2.5mm"), opened = cable)
        assertEquals(engine.missed.toString(), CatalogueSave.Saved, result)
        assertEquals("the server copy only", listOf(path), reader.asked)
        assertTrue(reader.cacheReads.isEmpty())
        val (writtenPath, fields) = sink.written.single()
        assertEquals(path, writtenPath)
        assertTrue("a partial update, never a set", sink.sets.isEmpty())
        assertEquals(
            mapOf("name" to "Cable 2.5mm", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            fields,
        )
        // The unit and what is in one did not change, so they are not checked again (iOS `attemptSave`).
        assertFalse("materialContentError" in engine.asked)
    }

    /** Known issue #1583: somebody saved a brand and a code while the sheet was open. Only the name is this person's, so theirs stay. */
    @Test fun whatAColleagueSavedMeanwhileStays() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val now = JsonObject(stored + mapOf("brand" to JsonPrimitive("Prysmian"), "productCode" to JsonPrimitive("C1")))
        val reader = FakeReader(DocumentRead.Found(plain(now) as Map<String, Any?>, fromCache = false))
        val result = editor(engine, sink, reader).update(session(), "id1", cable.copy(name = "Cable 2.5mm"), opened = cable)
        assertEquals(engine.missed.toString(), CatalogueSave.Saved, result)
        assertEquals(setOf("name", "updatedBy", "updatedFrom", "updatedAt"), sink.written.single().second.keys)
        assertEquals("nothing of theirs is put back", CatalogueSave.NothingToSave, editor(engine, sink, reader).update(session(), "id1", cable, opened = cable))
        assertEquals(1, sink.written.size)
    }

    /**
     * The quantity is one thing in seven fields. Ben made this "Each" a drum of 100 m while Ann's sheet was open; her box of 20 is
     * saved whole, so none of Ben's length is left beside it ("Box, 100 m").
     */
    @Test fun aChangedQuantityTakesTheWholeOfAColleaguesAway() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val reader = FakeReader(DocumentRead.Found(plain(canned["refs"]!!.jsonObject["drumOf100m"]!!) as Map<String, Any?>, fromCache = false))
        val each = CatalogueItemInput(name = "Cable")
        val box = each.copy(orderUnit = "Box", contentAmount = "20", contentMeasure = "pcs")
        assertEquals(engine.missed.toString(), CatalogueSave.Saved, editor(engine, sink, reader).update(session(), "id1", box, opened = each))
        assertEquals(
            mapOf(
                "orderUnit" to "Box", "contentAmount" to 20L, "contentMeasure" to "pcs", "defaultUnit" to "Box",
                "length" to "DELETE", "sizeOrLength" to "DELETE", "lengthUnit" to "DELETE",
                "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME",
            ),
            sink.written.single().second,
        )
        val silent = FakeSink()
        assertEquals(CatalogueSave.RulesUnavailable, editor(engine(silent = setOf("MATERIAL_CATALOGUE_QUANTITY_WRITE_GROUP")), silent, reader).update(session(), "id1", box, opened = each))
        assertTrue(silent.written.isEmpty())
    }

    @Test fun anUnchangedEditWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(CatalogueSave.NothingToSave, editor(engine(), sink).update(session(), "id1", cable, opened = cable))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEditOfAnItemDeletedElsewhereIsRefused() = runTest {
        val sink = FakeSink()
        val result = editor(engine(), sink, FakeReader(DocumentRead.Missing)).update(session(), "id1", cable.copy(name = "X"), cable)
        assertEquals(CatalogueSave.Failed("This was deleted on another device."), result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEditIsNeverBuiltOnThePhonesCopy() = runTest {
        val sink = FakeSink()
        val cached = FakeReader(DocumentRead.Found(plain(stored) as Map<String, Any?>, fromCache = true))
        val result = editor(engine(), sink, cached).update(session(), "id1", cable.copy(name = "X"), cable)
        assertEquals(CatalogueSave.Failed("Please try again."), result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anItemTheServerWouldNotShowSaysSoInPlainWords() = runTest {
        val refused = FakeReader(DocumentRead.Failed(FirebaseFirestoreException("PERMISSION_DENIED: Missing or insufficient permissions.", FirebaseFirestoreException.Code.PERMISSION_DENIED)))
        val sink = FakeSink()
        assertEquals(CatalogueSave.Failed("The server refused it."), editor(engine(), sink, refused).update(session(), "id1", cable.copy(name = "X"), cable))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun removeDeletesTheOneDocument() = runTest {
        val sink = FakeSink()
        sink.docs[path] = stored
        assertEquals(CatalogueSave.Saved, editor(engine(), sink).delete(session(), "id1"))
        assertEquals(listOf(listOf(path to null)), sink.committed)
        assertFalse(path in sink.docs)
    }

    @Test fun withoutTheRulesNothingIsWritten() = runTest {
        for (silent in listOf("taskViewerRole", "canManageMaterialCatalogue", "offlineAvailability", "rosterPersonName", "materialCatalogueDuplicate", "materialCatalogueItemFields", "materialCatalogueItemWriteFields")) {
            val sink = FakeSink()
            val e = editor(engine(setOf(silent)), sink)
            assertEquals(silent, CatalogueSave.RulesUnavailable, e.create(session(), cable, emptyList()))
            assertTrue(silent, sink.written.isEmpty())
        }
        val sink = FakeSink()
        assertEquals(CatalogueSave.RulesUnavailable, editor(engine(setOf("taskViewerRole")), sink).delete(session(), "id1"))
        assertTrue(sink.committed.isEmpty())
    }

    @Test fun theCreatorIsTheRulebooksNameThenTheEmailThenAdmin() = runTest {
        val e = editor(engine())
        val named = Json.parseToJsonElement("""{"permissions":{"adminAccess":true},"firstName":" Site ","surname":"Lead"}""").jsonObject
        assertEquals("Site Lead", e.creatorName(session(named)))
        assertEquals("Admin", e.creatorName(session()))
        // With no name, the sign-in email (a placeholder here).
        assertEquals("lead-address", e.creatorName(session().copy(email = " lead-address ")))
        assertNull(editor(engine(setOf("rosterPersonName"))).creatorName(session()))
    }

    @Test fun aSaveWaitsForTheServer() = runTest {
        // iOS awaits setData / updateData: a server that has not answered yet is still waited for, never "Pending sync".
        val sink = FakeSink().apply { answerAtOnce = null }
        val e = editor(engine(), sink)
        val result = async { e.create(session(), cable, emptyList()) }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS - 1)
        runCurrent()
        assertFalse(result.isCompleted)
        sink.finish!!.invoke(null)
        assertEquals(CatalogueSave.Saved, result.await())
    }

    /** Known issue #128: no answer in 15 s is "waiting for the server" (never a spinner for ever), then the late answer. */
    @Test fun aSaveTheServerDoesNotAnswerWaitsForItsLateAnswer() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val e = editor(engine(), sink)
        val waiting = e.create(session(), cable, emptyList()) as CatalogueSave.WaitingForServer
        assertEquals(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS, testScheduler.currentTime)
        sink.finish!!.invoke(null)
        assertEquals(CatalogueSave.Saved, waiting.confirmation.outcome())
        val refused = e.create(session(), cable, emptyList()) as CatalogueSave.WaitingForServer
        sink.finish!!.invoke(us.projectplanner.android.data.write.Refusal("permission-denied"))
        // The canned rulebook has no `editOfMissingDocumentIsRefused` answer: whatever it is, a late refusal is never saved.
        val late = refused.confirmation.outcome()
        assertTrue(late != CatalogueSave.Saved && late !is CatalogueSave.WaitingForServer)
        assertEquals(2, sink.sets.size)
    }
}
