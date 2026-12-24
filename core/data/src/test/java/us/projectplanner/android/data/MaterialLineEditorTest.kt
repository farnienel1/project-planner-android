package us.projectplanner.android.data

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

    private fun session() = Session(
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
        notices = { _, jobId, name, by -> told += listOf(jobId, name, by) },
        newId = { "line1" },
    )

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

    @Test fun deleteRemovesTheOneDocument() = runTest {
        val sink = FakeSink()
        sink.docs[path] = createSet
        assertEquals(MaterialLineSave.Saved, editor(engine(), sink).delete(session(), "line1"))
        assertEquals(listOf(listOf(path to null)), sink.committed)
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

    @Test fun aTypedCommaIsAPointAndWholeNumbersStayWhole() {
        assertEquals(12.5, MaterialLineInput.number(" 12,5 "))
        assertNull(MaterialLineInput.number("abc"))
        assertEquals(JsonPrimitive(2L), MaterialLineInput.jsonNumber(2.0))
        assertEquals(JsonPrimitive(2.5), MaterialLineInput.jsonNumber(2.5))
    }
}
