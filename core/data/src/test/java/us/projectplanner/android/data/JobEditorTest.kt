package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Create project, Create small works and Edit job saves (parity A40) against canned rulebook answers.
 * `job-editor-canned.json` was produced by running these same tests against the packed `canonical-business.js` 1.124.0
 * with node and recording every call: the function, the exact arguments Android passed and the rulebook's answer. The
 * fake engine answers only a call whose arguments match exactly, so a change in what Android passes fails here. Nothing
 * here decides what a job holds: the tests check the editor writes the rulebook's `jobWriteFields` answer plus
 * `writeMetadataFields(uid, 'android')`, where it says, and nothing when the rulebook (or the form) says no. The wrappers
 * against the real engine are `JobEditRulesTest` (emulator).
 */
class JobEditorTest {
    private val canned: List<JsonObject> =
        Json.parseToJsonElement(javaClass.getResource("/job-editor-canned.json")!!.readText()).jsonObject["calls"]!!.jsonArray.map { it.jsonObject }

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

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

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

    private val acme = obj("""{"id":"c1","name":"Acme","email":"a@acme.test","phone":null}""")
    private val ann = FormManager(id = "u1", candidateId = "u1", name = "Ann Lee", email = "Ann@x.test", note = null)
    private val users = listOf(obj("""{"id":"u1","email":"Ann@x.test","isActive":true,"firstName":"Ann","surname":"Lee"}"""))

    /** The job as `parseJobDocument` read it (node's answer for the stored document). */
    private val stored = obj(
        """{"id":"job1","kind":"project","collection":"projects","jobNumber":"C646","siteName":"Lancelot Place",
            "addressLine1":"1 Lancelot Place","addressLine2":null,"townCity":"London","postcode":"SW7 1DR",
            "siteAddress":"1 Lancelot Place, London, SW7 1DR","client":{"id":"c1","idStored":true,"name":"Acme","email":"a@acme.test","phone":null},
            "startMs":1796083200000,"startDayKey":"2026-12-01","endMs":1798675200000,"endDayKey":"2026-12-31","jobType":"CAT A",
            "customJobType":null,"managerName":null,"managerId":"u1","managerIds":["u1"],"managerUserIds":["u1"],"isLive":true,
            "description":"Notes","notes":null,"latitude":null,"longitude":null,"usesMapPinForLocation":false,
            "hiddenOperativeUserIds":[],"status":null,"organizationId":"org1","createdAtMs":null,"updatedAtMs":null}""",
    )

    private fun context(job: JsonObject? = null, collection: String = "projects", canChangeManagers: Boolean = true) = JobFormContext(
        collection = collection,
        job = job,
        canChangeManagers = canChangeManagers,
        candidates = emptyList(),
        assigned = if (job != null) listOf(ann) else emptyList(),
        clients = listOf(acme),
        jobTypes = listOf("CAT A", "CAT B", "Maintenance"),
        today = "2026-12-01",
        openedType = if (job != null) "CAT A" else "",
        openedPostcode = if (job != null) "SW7 1DR" else "",
        managerRows = emptyList(),
        userRows = users,
    )

    private val newProject = JobFormInput(
        jobNumber = " C700 ",
        siteName = " Kings Road ",
        addressLine1 = "2 Kings Road",
        townCity = "London",
        postcode = "sw3 4rp",
        startDayKey = "2026-12-01",
        endDayKey = "2026-12-31",
        clientId = "c1",
        jobType = "Maintenance",
        managers = listOf(ann),
    )

    /** The form as Edit opens it for [stored]. */
    private val opened = JobFormInput(
        jobNumber = "C646",
        siteName = "Lancelot Place",
        addressLine1 = "1 Lancelot Place",
        townCity = "London",
        postcode = "SW7 1DR",
        startDayKey = "2026-12-01",
        endDayKey = "2026-12-31",
        clientId = "c1",
        jobType = "CAT A",
        description = "Notes",
        managers = listOf(ann),
    )

    private fun editor(engine: RulebookEngine, sink: FakeSink, online: Boolean = true) = JobEditor(
        engine,
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        OfflineGate(engine),
        MutableStateFlow(online),
        newId = { "NEW-ID" },
    )

    /**
     * The iPhone's document shape (`jobDocumentPayload`), built in Kotlin: the rulebook has no job create builder yet
     * (web proposal P222), so no screen reaches this (`JobEditFlags.ENABLED` is off).
     */
    @Test fun aNewProjectIsWrittenWholeAtANewIdInTheIphonesShape() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(), newProject)
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/org1/projects/NEW-ID", path)
        assertFalse("a new job is written whole", merge)
        assertEquals(
            mapOf(
                "jobNumber" to "C700",
                "siteName" to "Kings Road",
                "addressLine1" to "2 Kings Road",
                "addressLine2" to "",
                "townCity" to "London",
                "postcode" to "SW3 4RP",
                "siteAddress" to "2 Kings Road, London, SW3 4RP",
                "client" to mapOf("id" to "c1", "name" to "Acme", "email" to "a@acme.test", "phone" to ""),
                // Organisation-zone midnights (`organizationDayStartMs`) as SDK Timestamps.
                "startDate" to "TIMESTAMP(1796083200000)",
                "endDate" to "TIMESTAMP(1798675200000)",
                "jobType" to "Maintenance",
                "customJobType" to "Maintenance",
                "managerIds" to listOf("u1"),
                "managerId" to "u1",
                "managerUserIds" to listOf("u1"),
                "description" to "",
                "usesMapPinForLocation" to false,
                "isLive" to true,
                "organizationId" to "org1",
                "hiddenOperativeUserIds" to emptyList<Any>(),
                "manager" to "Ann Lee",
                "createdAt" to "SERVER_TIME",
                "updatedBy" to "u1",
                "updatedFrom" to "android",
                "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    @Test fun aNewSmallWorksJobIsStoredAsSmallWorks() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(collection = "smallWorks"), newProject.copy(jobType = ""))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (path, fields, _) = sink.sets.single()
        assertEquals("organizations/org1/smallWorks/NEW-ID", path)
        assertEquals("Small Works", fields["jobType"])
        assertFalse("no custom type is written", "customJobType" in fields)
    }

    @Test fun aNewJobWithoutAManagerIsRefusedWithTheRulebooksWords() = runTest {
        val sink = FakeSink()
        val outcome = editor(Canned(canned), sink).save(session, context(), newProject.copy(managers = emptyList()))
        assertEquals(JobSaveOutcome.ManagerRequired("Please assign at least one manager"), outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aNewJobNeedsAClient() = runTest {
        val sink = FakeSink()
        assertEquals(JobSaveOutcome.NoClient, editor(Canned(canned), sink).save(session, context(), newProject.copy(clientId = null)))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aNewJobEndingBeforeItStartsIsNotSaved() = runTest {
        val sink = FakeSink()
        val outcome = editor(Canned(canned), sink).save(session, context(), newProject.copy(endDayKey = "2026-11-30"))
        assertEquals(JobSaveOutcome.EndBeforeStart, outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineTheSaveIsOnlineOnly() = runTest {
        val sink = FakeSink()
        val outcome = editor(Canned(canned), sink, online = false).save(session, context(), newProject)
        assertEquals(JobSaveOutcome.Offline("Connect to the internet to change this"), outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEditWritesOnlyWhatChangedWithTheWholeAddress() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(job = stored), opened.copy(jobNumber = "C647", townCity = "Chelsea"))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (path, fields) = sink.written.single()
        assertEquals("organizations/org1/projects/job1", path)
        assertEquals(
            mapOf(
                "jobNumber" to "C647",
                "addressLine1" to "1 Lancelot Place",
                "addressLine2" to "",
                "townCity" to "Chelsea",
                "postcode" to "SW7 1DR",
                "siteAddress" to "1 Lancelot Place, Chelsea, SW7 1DR",
                "updatedBy" to "u1",
                "updatedFrom" to "android",
                "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    @Test fun anEditOfTheDaysWritesTheOrganisationMidnight() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(job = stored), opened.copy(endDayKey = "2027-01-15"))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals(setOf("endDate", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        // 15 Jan 2027 is GMT in London: the organisation's midnight is 00:00 UTC.
        assertEquals("TIMESTAMP(1799971200000)", fields["endDate"])
    }

    @Test fun anEditThatChangesNothingWritesNothing() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        assertEquals(engine.missed.toString(), JobSaveOutcome.NothingChanged, editor(engine, sink).save(session, context(job = stored), opened))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aManagerWhoMayNotChangeManagersLeavesThemAsStored() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(
            session, context(job = stored, canChangeManagers = false), opened.copy(siteName = "Lancelot Place East", managers = emptyList()),
        )
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals(setOf("siteName", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("Lancelot Place East", fields["siteName"])
    }

    @Test fun removingEveryManagerOnAnEditRemovesTheFields() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(job = stored), opened.copy(managers = emptyList()))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals("DELETE", fields["managerIds"])
        assertEquals("DELETE", fields["managerId"])
        assertEquals("DELETE", fields["managerUserIds"])
    }

    @Test fun noRulebookAnswerWritesNothing() = runTest {
        val sink = FakeSink()
        val outcome = editor(Canned(emptyList()), sink).save(session, context(), newProject)
        assertEquals(JobSaveOutcome.RulesUnavailable, outcome)
        assertTrue(sink.written.isEmpty())
    }

    /** Another device changed the description after Edit opened: the save diffs against the job as opened. */
    @Test fun anEditDoesNotWriteBackAChangeMadeMeanwhileOnAnotherDevice() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val openedContext = context(job = stored)
        val meanwhile = JsonObject(stored + ("description" to JsonPrimitive("Changed on the iPhone")))
        val latest = context(job = meanwhile)
        val frozen = openedContext.refreshedFrom(latest)
        assertEquals(stored, frozen.job)
        val outcome = editor(engine, sink).save(session, frozen, opened.copy(siteName = "Lancelot Place East"))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals(setOf("siteName", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
    }

    @Test fun refreshingTakesTheNewLookupsButKeepsTheOpenedJob() {
        val openedContext = context(job = stored)
        val latest = context(job = null, canChangeManagers = false).copy(clients = emptyList(), today = "2026-12-02")
        val frozen = openedContext.refreshedFrom(latest)
        assertEquals(stored, frozen.job)
        assertEquals(openedContext.assigned, frozen.assigned)
        assertEquals("CAT A", frozen.openedType)
        assertEquals("SW7 1DR", frozen.openedPostcode)
        assertFalse(frozen.canChangeManagers)
        assertTrue(frozen.clients.isEmpty())
        assertEquals("2026-12-02", frozen.today)
    }

    /** Managers left as opened: `managerUserIds` is not rebuilt from today's accounts, though it differs. */
    @Test fun anEditThatKeepsTheManagersDoesNotRewriteThem() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val staleIds = JsonObject(stored + ("managerUserIds" to JsonArray(listOf(JsonPrimitive("u1"), JsonPrimitive("u9")))))
        val outcome = editor(engine, sink).save(session, context(job = staleIds), opened.copy(siteName = "Lancelot Place East"))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals(setOf("siteName", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
    }

    @Test fun aStoredPinIsKeptOnAnEdit() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val pinned = JsonObject(
            stored + mapOf("usesMapPinForLocation" to JsonPrimitive(true), "latitude" to JsonPrimitive(51.4975), "longitude" to JsonPrimitive(-0.1612)),
        )
        val form = opened.copy(usesPin = true, latitude = 51.4975, longitude = -0.1612, siteName = "Lancelot Place East")
        val outcome = editor(engine, sink).save(session, context(job = pinned), form)
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals(setOf("siteName", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
    }

    /** The job's client was deleted since: an edit keeping it keeps the stored client and writes no client. */
    @Test fun anEditKeepsADeletedClientAsStored() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(job = stored).copy(clients = emptyList()), opened.copy(jobNumber = "C647"))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals(setOf("jobNumber", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
    }

    /** iOS trims the address lines on a create only: Edit saves them as typed. */
    @Test fun anEditSavesTheAddressLinesAsTyped() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(job = stored), opened.copy(addressLine2 = "Flat 2 "))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals("Flat 2 ", fields["addressLine2"])
    }

    /** A point stored on a job placed by its address (web keeps one) survives an Android edit, as on iOS and web. */
    @Test fun aStoredPointWithoutAPinIsKeptOnAnEdit() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val placed = JsonObject(stored + mapOf("latitude" to JsonPrimitive(51.4975), "longitude" to JsonPrimitive(-0.1612)))
        val form = opened.copy(latitude = 51.4975, longitude = -0.1612, siteName = "Lancelot Place East")
        val outcome = editor(engine, sink).save(session, context(job = placed), form)
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals(setOf("siteName", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
    }
}
