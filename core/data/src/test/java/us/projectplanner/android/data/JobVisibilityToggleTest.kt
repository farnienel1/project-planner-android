package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * A tick on a job's View page (parity A41; iOS `ProjectDetailView.toggleVisibility`): [JobEditor.setOperativeSees]
 * against canned rulebook answers (`job-visibility-canned.json`). The fake engine answers only a call whose arguments
 * match exactly, so a change in what Android passes fails here. Nothing here decides who is hidden: the new list is
 * `hiddenOperativeIdsAfterToggle(stored, personIds, hide)` (1.132.0, P31, as iOS and web), and the write is
 * `jobSaveFields` with only `hiddenOperativeUserIds` plus `writeMetadataFields(uid, 'android')`.
 */
class JobVisibilityToggleTest {
    private val canned: List<JsonObject> =
        Json.parseToJsonElement(javaClass.getResource("/job-visibility-canned.json")!!.readText()).jsonObject["calls"]!!.jsonArray.map { it.jsonObject }

    private class Canned(private val calls: List<JsonObject>) : RulebookEngine {
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function $args")
            }
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private val session = Session(
        uid = "u1",
        email = "ann@x.test",
        organizationId = "org1",
        organizationName = "Test organisation",
        timeZone = "Europe/London",
        permissionLevel = "admin",
        user = JsonObject(emptyMap()),
        userDocument = JsonObject(emptyMap()),
    )

    /** The job as `parseJobDocument` reads it, hidden from "OLLIE" (stored in capitals) and u9. */
    private val job: JsonObject = Json.parseToJsonElement(
        """{"id":"job1","kind":"project","collection":"projects","jobNumber":"C646","siteName":"Lancelot Place",
            "addressLine1":"1 Lancelot Place","addressLine2":null,"townCity":"London","postcode":"SW7 1DR",
            "siteAddress":"1 Lancelot Place, London, SW7 1DR","client":{"id":"c1","idStored":true,"name":"Acme","email":"a@acme.test","phone":null},
            "startMs":1796083200000,"startDayKey":"2026-12-01","endMs":1798675200000,"endDayKey":"2026-12-31","jobType":"CAT A",
            "customJobType":null,"managerName":null,"managerId":"u1","managerIds":["u1"],"managerUserIds":["u1"],"isLive":true,
            "description":"Notes","notes":null,"latitude":null,"longitude":null,"usesMapPinForLocation":false,
            "hiddenOperativeUserIds":["OLLIE","u9"],"status":null,"organizationId":"org1","createdAtMs":null,"updatedAtMs":null}""",
    ).jsonObject

    private fun TestScope.editor(engine: RulebookEngine, sink: FakeSink, online: Boolean = true) = JobEditor(
        engine = engine,
        writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        gate = OfflineGate(engine),
        online = MutableStateFlow(online),
        notices = JobCreatedNotices { NoticeReport(written = 1) },
        scope = backgroundScope,
    )

    @Test fun unTickingHidesTheJobByAddingTheirId() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).setOperativeSees(session, job, "projects", listOf("u1"), sees = false)
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (path, fields) = sink.written.single()
        assertEquals("organizations/org1/projects/job1", path)
        assertEquals(
            mapOf(
                "hiddenOperativeUserIds" to listOf("OLLIE", "u9", "u1"),
                "updatedBy" to "u1",
                "updatedFrom" to "android",
                "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    /** "OLLIE" hides the job from ollie by the rulebook's match (case doesn't matter), so ticking ollie takes it out. */
    @Test fun tickingShowsTheJobByTakingOutEveryEntryThatHidesIt() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).setOperativeSees(session, job, "projects", listOf("ollie"), sees = true)
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals(listOf("u9"), fields["hiddenOperativeUserIds"])
        assertEquals(setOf("hiddenOperativeUserIds", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
    }

    /** Every id the person goes by is passed (1.132.0, P31): an entry under their other id is taken out too. */
    @Test fun tickingPassesEveryIdThePersonGoesBy() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).setOperativeSees(session, job, "projects", listOf("ollie-new", "Ollie"), sees = true)
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        assertEquals(listOf("u9"), sink.written.single().second["hiddenOperativeUserIds"])
    }

    @Test fun offlineATickIsOnlineOnly() = runTest {
        val sink = FakeSink()
        val outcome = editor(Canned(canned), sink, online = false).setOperativeSees(session, job, "projects", listOf("u1"), sees = false)
        assertEquals(JobSaveOutcome.Offline("Connect to the internet to change this"), outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noRulebookAnswerWritesNothing() = runTest {
        val sink = FakeSink()
        val outcome = editor(Canned(emptyList()), sink).setOperativeSees(session, job, "projects", listOf("ollie"), sees = true)
        assertEquals(JobSaveOutcome.RulesUnavailable, outcome)
        assertTrue(sink.written.isEmpty())
    }

    /** No answer for the new list (only the gate and the write are canned): nothing is guessed or written. */
    @Test fun noMatchAnswerWritesNothing() = runTest {
        val engine = Canned(canned.filter { it["function"]!!.jsonPrimitive.content != "hiddenOperativeIdsAfterToggle" })
        val sink = FakeSink()
        val outcome = editor(engine, sink).setOperativeSees(session, job, "projects", listOf("ollie"), sees = true)
        assertEquals(JobSaveOutcome.RulesUnavailable, outcome)
        assertTrue(sink.written.isEmpty())
    }

    /**
     * A stored hide list that is not a list is passed to the rulebook as stored, never swapped for [] (which would
     * overwrite data Android does not understand). Without the rulebook's answer for it, nothing is written.
     */
    @Test fun aStoredValueThatIsNotAListIsPassedUntouched() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val odd = JsonObject(job + ("hiddenOperativeUserIds" to JsonPrimitive("OLLIE")))
        val outcome = editor(engine, sink).setOperativeSees(session, odd, "projects", listOf("u1"), sees = false)
        assertEquals(JobSaveOutcome.RulesUnavailable, outcome)
        assertTrue(sink.written.isEmpty())
        assertTrue(engine.missed.toString(), engine.missed.any { it.startsWith("hiddenOperativeIdsAfterToggle [\"OLLIE\",[\"u1\"],true]") })
    }
}
