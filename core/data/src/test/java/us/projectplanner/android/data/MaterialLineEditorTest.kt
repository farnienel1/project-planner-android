package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * A job's material line writes (parity A48) against canned rulebook answers. `material-line-canned.json` was produced by
 * running the packed `canonical-business.js` 1.131.0 with node: each entry of `calls` is a function, the exact
 * arguments Android must pass and the rulebook's answer. The fake engine answers only a call whose arguments match
 * exactly, so these tests also prove the input Android builds is the one iOS `FirebaseBackend.materialLinePayload`
 * passes (`materialLineFields`, `materialLineWriteFields`, `materialQuantityError`, `materialContentError`). Nothing
 * here decides what is stored: the tests check the editor writes what the answers say, where they say, and nothing when
 * they refuse.
 */
class MaterialLineEditorTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-line-canned.json")!!.readText()).jsonObject
    private val createSet: JsonObject = canned["refs"]!!.jsonObject["createWrite"]!!.jsonObject["set"]!!.jsonObject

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
        override suspend fun serverThenCache(path: String): DocumentRead = answer
        override suspend fun serverOnly(path: String): DocumentRead { asked += path; return answer }
    }

    private fun engine(silent: Set<String> = emptySet()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent)

    private val userDocument =
        Json.parseToJsonElement("""{"permissions":{"adminAccess":true},"firstName":" Site ","surname":"Lead"}""").jsonObject

    private fun session(userDocument: JsonObject = this.userDocument) = Session(
        uid = "u1",
        email = null,
        organizationId = "org1",
        organizationName = "Test organisation",
        timeZone = "Europe/London",
        permissionLevel = "admin",
        user = JsonObject(emptyMap()),
        userDocument = userDocument,
    )

    private val cable = MaterialLineInput(
        name = "Cable 2.5mm",
        dayKey = "2026-12-21",
        quantity = "2",
        orderUnit = "Drum",
        contentAmount = "50",
        contentMeasure = "m",
        catalogueItemId = "cat1",
        productCode = "CB25",
        category = "Electrical",
    )
    private val path = "organizations/org1/materials/line1"

    private fun plain(value: JsonElement): Any? = when (value) {
        JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.longOrNull ?: value.content.toDouble()
        is JsonObject -> value.mapValues { plain(it.value) }
        is JsonArray -> value.map { plain(it) }
    }

    /** Each "Material added" asked for: the job, the material and who added it. */
    private val told = mutableListOf<List<String>>()

    private fun stored(): DocumentRead = DocumentRead.Found(plain(createSet) as Map<String, Any?>, fromCache = false)

    private fun editor(
        engine: Canned,
        sink: FakeSink = FakeSink(),
        reader: FakeReader = FakeReader(stored()),
        online: Boolean = true,
    ) = MaterialLineEditor(
        engine,
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        reader,
        MutableStateFlow(online),
        notices = { _, jobId, name, by, _ -> told += listOf(jobId, name, by) },
        newId = { "line1" },
        scope = CoroutineScope(Dispatchers.Unconfined),
        nowMs = { 1_797_811_200_000 },
    )

    private val operative = canned["refs"]!!.jsonObject["operative"]!!.jsonObject
    private val catalogue = canned["refs"]!!.jsonObject["catalogue"]!!.jsonArray.map { it.jsonObject }
    private val glue = MaterialLineInput(name = "Glue", dayKey = "2026-12-21", quantity = "3", orderUnit = "Reel", category = "Fixings")
    private fun storedBy(vararg by: Pair<String, Any?>) =
        FakeReader(DocumentRead.Found((plain(createSet) as Map<String, Any?>) - "addedByUserId" - "addedBy" + by, fromCache = false))

    @Test fun aNewLineIsTheRulebooksFieldsWithTheDayAsATimestamp() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).create(session(), "job1", cable)
        assertEquals(engine.missed.toString(), MaterialLineSave.Saved, result)
        val (writtenPath, fields, merge) = sink.sets.single()
        assertEquals(path, writtenPath)
        assertFalse("a new line is written whole", merge)
        val ms = createSet["date"]!!.jsonPrimitive.longOrNull!!
        val expected = plain(createSet) as Map<String, Any?> + mapOf(
            "date" to "TIMESTAMP($ms)",
            "addedAt" to "SERVER_TIME",
            "updatedBy" to "u1",
            "updatedFrom" to "android",
            "updatedAt" to "SERVER_TIME",
        )
        assertEquals(expected, fields)
        assertEquals("Site Lead", fields["addedBy"])
        assertEquals("u1", fields["addedByUserId"])
        assertEquals("the job's managers are told", listOf(listOf("job1", "Cable 2.5mm", "Site Lead")), told)
    }

    /** The managers are told only of a line the server has: at once, when it answers late, never of one it refuses. */
    @Test fun theManagersAreToldOnlyOnceTheServerHasTheLine() = runTest {
        for (refusal in listOf(null, Refusal("permission-denied"))) {
            val sink = FakeSink().apply { answerAtOnce = null }
            val result = editor(engine(), sink).create(session(), "job1", cable)
            assertTrue("got $result", result is MaterialLineSave.WaitingForServer)
            assertTrue(told.isEmpty())
            sink.finish!!(refusal)
            assertEquals(if (refusal == null) 1 else 0, told.size)
            told.clear()
        }
        editor(engine(), FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }).create(session(), "job1", cable)
        assertTrue(told.isEmpty())
    }

    @Test fun aQuantityTheRulebookRefusesIsNotSaved() = runTest {
        val sink = FakeSink()
        val result = editor(engine(), sink).create(session(), "job1", MaterialLineInput(name = "Glue", dayKey = "2026-12-21", quantity = "0"))
        assertEquals(MaterialLineSave.Invalid("Enter a quantity above 0."), result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineNothingIsWrittenAndTheRulebookSaysWhy() = runTest {
        val sink = FakeSink()
        val reader = FakeReader(stored())
        val e = editor(engine(), sink, reader, online = false)
        val expected = MaterialLineSave.OnlineOnly("Connect to the internet to change this")
        assertEquals(expected, e.blocked())
        assertEquals(expected, e.create(session(), "job1", cable))
        assertEquals(expected, e.update(session(), "job1", "line1", cable.copy(notes = "x"), cable, null to null))
        assertEquals(expected, e.delete(session(), "line1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.committed.isEmpty())
        assertTrue(reader.asked.isEmpty())
        assertNull(editor(engine()).blocked())
    }

    @Test fun anEditWritesOnlyWhatThePersonChanged() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val reader = FakeReader(stored())
        val result = editor(engine, sink, reader)
            .update(session(), "job1", "line1", cable.copy(notes = "Level 3 plant room"), opened = cable, openedEditor = null to null)
        assertEquals(engine.missed.toString(), MaterialLineSave.Saved, result)
        assertEquals("the server copy only", listOf(path), reader.asked)
        assertTrue("an edit tells nobody", told.isEmpty())
        assertTrue("a partial update, never a set", sink.sets.isEmpty())
        val (writtenPath, fields) = sink.written.single()
        assertEquals(path, writtenPath)
        assertEquals(
            mapOf(
                "notes" to "Level 3 plant room",
                "editedBy" to "Site Lead",
                "editedByUserId" to "u1",
                "editedAt" to "SERVER_TIME",
                "updatedBy" to "u1",
                "updatedFrom" to "android",
                "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
        // The quantity, unit and what is in one did not change, so they are not checked again (iOS `validationError(comparedWith:)`).
        assertFalse("materialQuantityError" in engine.asked)
        assertFalse("materialContentError" in engine.asked)
    }

    /** RULEBOOK §28 (1.187.0): saving a line that has no day writes no day, never today; a day picked is stored. */
    @Test fun anEditOfALineWithNoDayWritesNoDay() = runTest {
        val undated = cable.copy(dayKey = "")
        val sink = FakeSink()
        val engine = engine()
        assertEquals(MaterialLineSave.Saved, editor(engine, sink).update(session(), "job1", "line1", undated.copy(notes = "Level 3 plant room"), undated, null to null))
        assertEquals(engine.missed.toString(), setOf("notes", "editedBy", "editedByUserId", "editedAt", "updatedBy", "updatedFrom", "updatedAt"), sink.written.single().second.keys)

        val picked = FakeSink()
        assertEquals(MaterialLineSave.Saved, editor(engine, picked).update(session(), "job1", "line1", undated.copy(notes = "Level 3 plant room", dayKey = "2026-12-22"), undated, null to null))
        val fields = picked.written.single().second
        assertEquals(engine.missed.toString(), "2026-12-22" to "TIMESTAMP(1797897600000)", fields["dayKey"] to fields["date"])
    }

    @Test fun anEditOfALineDeletedElsewhereIsRefused() = runTest {
        val sink = FakeSink()
        val result = editor(engine(), sink, FakeReader(DocumentRead.Missing))
            .update(session(), "job1", "line1", cable.copy(notes = "x"), cable, null to null)
        assertEquals(MaterialLineSave.Failed("This was deleted on another device."), result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEditIsNeverBuiltOnThePhonesCopy() = runTest {
        val sink = FakeSink()
        val cached = FakeReader(DocumentRead.Found(plain(createSet) as Map<String, Any?>, fromCache = true))
        val result = editor(engine(), sink, cached).update(session(), "job1", "line1", cable.copy(notes = "x"), cable, null to null)
        assertEquals(MaterialLineSave.Failed("Please try again."), result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aLineTheServerWouldNotShowSaysSoInPlainWords() = runTest {
        val refused = FakeReader(DocumentRead.Failed(FirebaseFirestoreException("PERMISSION_DENIED: Missing or insufficient permissions.", FirebaseFirestoreException.Code.PERMISSION_DENIED)))
        val sink = FakeSink()
        assertEquals(MaterialLineSave.Failed("The server refused it."), editor(engine(), sink, refused).update(session(), "job1", "line1", cable.copy(notes = "x"), cable, null to null))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun deleteRemovesTheOneDocument() = runTest {
        val sink = FakeSink()
        sink.docs[path] = createSet
        assertEquals(MaterialLineSave.Saved, editor(engine(), sink).delete(session(), "line1"))
        assertEquals(listOf(listOf(path to null)), sink.committed)
        // Already deleted by somebody else: nothing is left to delete.
        assertEquals(MaterialLineSave.Saved, editor(engine(), sink).delete(session(), "line1"))
        assertNull(sink.docs[path])
    }

    /** `canManageMaterialLine` on the line as stored now, as an edit asks it: before, only the server's rules said no. */
    @Test fun anOperativeDeletesOnlyTheirOwnLine() = runTest {
        fun line(vararg by: Pair<String, String>) = JsonObject(createSet - "addedByUserId" - "addedBy" + by.map { (key, value) -> key to JsonPrimitive(value) })
        for (theirs in listOf(line("addedByUserId" to "u2", "addedBy" to "Ollie Op"), line("addedBy" to "Site Lead"), line())) {
            val sink = FakeSink()
            sink.docs[path] = theirs
            assertEquals(MaterialLineSave.NotAllowed, editor(engine(), sink).delete(session(operative), "line1"))
            assertEquals("the line stays", theirs, sink.docs[path])
        }
        val sink = FakeSink()
        sink.docs[path] = line("addedByUserId" to "u1", "addedBy" to "Ollie Op")
        assertEquals(MaterialLineSave.RulesUnavailable, editor(engine(setOf("canManageMaterialLine")), sink).delete(session(operative), "line1"))
        assertEquals(MaterialLineSave.Saved, editor(engine(), sink).delete(session(operative), "line1"))
        assertNull(sink.docs[path])
    }

    @Test fun withoutTheRulesNothingIsWritten() = runTest {
        for (silent in listOf("offlineAvailability", "materialQuantityError", "materialContentError", "rosterPersonName", "materialLineFields", "materialLineWriteFields")) {
            val sink = FakeSink()
            assertEquals(silent, MaterialLineSave.RulesUnavailable, editor(engine(setOf(silent)), sink).create(session(), "job1", cable))
            assertTrue(silent, sink.written.isEmpty())
        }
        val sink = FakeSink()
        assertEquals(MaterialLineSave.RulesUnavailable, editor(engine(setOf("offlineAvailability")), sink).delete(session(), "line1"))
        assertTrue(sink.committed.isEmpty())
    }

    @Test fun theNameIsTheRulebooksThenTheEmailThenUnknown() = runTest {
        assertEquals("Site Lead", editor(engine()).adderName(session()))
        assertNull(editor(engine(setOf("rosterPersonName"))).adderName(session()))
    }

    // MARK: - An operative's own lines (#240, P340)

    @Test fun anOperativeEditsTheLineTheyAdded() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink, storedBy("addedByUserId" to "u1", "addedBy" to "Ollie Op"))
            .update(session(operative), "job1", "line1", cable.copy(notes = "Level 3 plant room"), cable, null to null)
        assertEquals(engine.missed.toString(), MaterialLineSave.Saved, result)
        assertEquals("the edit alone", 1, sink.written.size)
        assertEquals("Ollie Op", sink.written.single().second["editedBy"])
    }

    @Test fun anOperativeMayNotEditSomeoneElsesLine() = runTest {
        for (by in listOf(arrayOf<Pair<String, Any?>>("addedByUserId" to "u2", "addedBy" to "Ollie Op"), arrayOf("addedBy" to "Site Lead"), arrayOf())) {
            val sink = FakeSink()
            val result = editor(engine(), sink, storedBy(*by))
                .update(session(operative), "job1", "line1", cable.copy(notes = "Level 3 plant room"), cable, null to null)
            assertEquals(MaterialLineSave.NotAllowed, result)
            assertTrue(sink.written.isEmpty())
        }
    }

    /** RULEBOOK §28: an operative claims an older line first: `addedByUserId` alone, no write metadata; then the edit. */
    @Test fun anOperativeClaimsAnOlderLineOfTheirsBeforeTheEdit() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink, storedBy("addedBy" to "Ollie Op"))
            .update(session(operative), "job1", "line1", cable.copy(notes = "Level 3 plant room"), cable, null to null)
        assertEquals(engine.missed.toString(), MaterialLineSave.Saved, result)
        assertEquals(path to mapOf<String, Any?>("addedByUserId" to "u1"), sink.written.first())
        assertEquals("Level 3 plant room", sink.written.last().second["notes"])
        assertEquals(2, sink.written.size)
    }

    /** Someone who may change any line claims nothing: the line stays its own person's. */
    @Test fun anAdminEditsAnOlderLineWithoutClaimingIt() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink, storedBy("addedBy" to "Ollie Op"))
            .update(session(), "job1", "line1", cable.copy(notes = "Level 3 plant room"), cable, null to null)
        assertEquals(engine.missed.toString(), MaterialLineSave.Saved, result)
        assertFalse("addedByUserId" in sink.written.single().second)
    }

    // MARK: - A typed material and the catalogue (P342)

    @Test fun aTypedMaterialJoinsTheCatalogueWithItsOwnUnit() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).add(session(), "job1", glue, catalogue = emptyList())
        assertEquals(engine.missed.toString(), MaterialLineSave.Saved, result)
        assertEquals(engine.missed.toString(), listOf(path, "organizations/org1/materialCatalogue/line1"), sink.sets.map { it.first })
        val (_, item, merge) = sink.sets.last()
        assertFalse(merge)
        assertEquals("Glue", item["name"])
        assertEquals("a Reel stays a Reel", "Reel", item["orderUnit"])
        assertEquals("Fixings", item["category"])
        assertEquals("u1", item["createdByUserId"])
        assertEquals("SERVER_TIME", item["createdAt"])
        assertEquals("android", item["updatedFrom"])
    }

    @Test fun nothingJoinsACatalogueThatDidNotLoad() = runTest {
        val engine = engine()
        val sink = FakeSink()
        assertEquals(engine.missed.toString(), MaterialLineSave.Saved, editor(engine, sink).add(session(), "job1", glue, catalogue = null))
        assertEquals("the line alone", listOf(path), sink.sets.map { it.first })
        assertFalse("materialCatalogueItemFromLine" in engine.asked)
        assertFalse("materialCatalogueDuplicate" in engine.asked)
    }

    @Test fun aLinePickedFromTheCatalogueAsksAndAddsNothing() = runTest {
        val engine = engine()
        val sink = FakeSink()
        assertEquals(engine.missed.toString(), MaterialLineSave.Saved, editor(engine, sink).add(session(), "job1", cable, catalogue))
        assertEquals(listOf(path), sink.sets.map { it.first })
        assertFalse("materialCatalogueDuplicate" in engine.asked)
    }

    @Test fun aTypedMaterialTheCatalogueHasAsksFirst() = runTest {
        val sink = FakeSink()
        val e = editor(engine(), sink)
        assertEquals(
            MaterialLineSave.Duplicate("\"Glue\" with code \"\" is already in your catalogue. Add anyway?"),
            e.add(session(), "job1", glue, catalogue),
        )
        assertTrue(sink.written.isEmpty())
        assertEquals(MaterialLineSave.Saved, e.add(session(), "job1", glue, catalogue, addAnyway = true))
        // The rulebook adds no second one, so only the line is written.
        assertEquals(listOf(path), sink.sets.map { it.first })
    }

    @Test fun aTypedCommaIsAPointAndWholeNumbersStayWhole() {
        assertEquals(12.5, MaterialLineInput.number(" 12,5 "))
        assertNull(MaterialLineInput.number("abc"))
        assertEquals(JsonPrimitive(2L), MaterialLineInput.jsonNumber(2.0))
        assertEquals(JsonPrimitive(2.5), MaterialLineInput.jsonNumber(2.5))
    }
}
