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
 * A pin set from the site map ([JobEditor.setPin]; iOS `OrgSitesMapView.savePin`, web `SetSitePinButton`) against canned
 * rulebook answers (`job-pin-canned.json`). The fake engine answers only a call whose arguments match exactly, so a
 * change in what Android passes fails here. What is written is `jobSaveFields`' answer plus the write metadata.
 */
class JobPinTest {
    private val canned: List<JsonObject> =
        Json.parseToJsonElement(javaClass.getResource("/job-pin-canned.json")!!.readText()).jsonObject["calls"]!!.jsonArray.map { it.jsonObject }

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

    @Test fun aPinWritesThePinFieldsTogetherAndNothingElse() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).setPin(session, job, "projects", 51.4975, -0.1612)
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (path, fields) = sink.written.single()
        assertEquals("organizations/org1/projects/job1", path)
        assertEquals(
            mapOf(
                "latitude" to 51.4975, "longitude" to -0.1612, "usesMapPinForLocation" to true,
                "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    /** 0, 0 is not a pin to the rulebook (`siteMapPlacement`): "That pin could not be used". */
    @Test fun aPlaceTheRulebookDoesNotTakeWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(JobSaveOutcome.NothingChanged, editor(Canned(canned), sink).setPin(session, job, "projects", 0.0, 0.0))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineAPinIsOnlineOnly() = runTest {
        val sink = FakeSink()
        val outcome = editor(Canned(canned), sink, online = false).setPin(session, job, "projects", 51.4975, -0.1612)
        assertEquals(JobSaveOutcome.Offline("Connect to the internet to change this"), outcome)
        assertTrue(sink.written.isEmpty())
    }

    /** The job was deleted while its pin was being set: the rulebook's words (iOS `savePin`), never silence. */
    @Test fun aJobDeletedMeanwhileIsSaidSo() = runTest {
        val sink = FakeSink()
        val outcome = editor(Canned(canned), sink).setPin(session, null, "projects", 51.4975, -0.1612)
        assertEquals(JobSaveOutcome.Refused("This was deleted on another device."), outcome)
        val without = Canned(canned.filter { it["function"]!!.jsonPrimitive.content != "EDIT_OF_MISSING_DOCUMENT_MESSAGE" })
        assertEquals(JobSaveOutcome.RulesUnavailable, editor(without, sink).setPin(session, null, "projects", 51.4975, -0.1612))
        assertTrue(sink.written.isEmpty())
    }

    /** No `jobSaveFields` answer: nothing is written. */
    @Test fun noRulebookAnswerWritesNothing() = runTest {
        val sink = FakeSink()
        val engine = Canned(canned.filter { it["function"]!!.jsonPrimitive.content != "jobSaveFields" })
        assertEquals(JobSaveOutcome.RulesUnavailable, editor(engine, sink).setPin(session, job, "projects", 51.4975, -0.1612))
        assertTrue(sink.written.isEmpty())
    }
}
