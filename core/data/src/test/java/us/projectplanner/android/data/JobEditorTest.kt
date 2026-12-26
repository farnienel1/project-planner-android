package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Create project, Create small works and Edit job saves (parity A40, rulebook 1.128.0 P222–P224) against canned
 * rulebook answers. `job-editor-canned.json` was recorded with node from the packed `canonical-business.js` 1.128.0:
 * the function, the exact arguments Android passes and the rulebook's answer. The fake engine answers only a call whose
 * arguments match exactly, so a change in what Android passes fails here. Nothing here decides what a job holds: the
 * tests check the editor writes `jobCreateDocument` / `jobSaveFields` plus `writeMetadataFields(uid, 'android')`,
 * refuses with `jobFormRequiredProgress`'s words, and writes nothing when the rulebook says no or has no answer. The
 * wrappers against the real engine are `JobFormRulesTest` (emulator).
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

    /** The notices handed on after a create. */
    private val told = mutableListOf<JobCreatedNotice>()

    /** What was said over the app of a save refused after its form had closed. */
    private val late = mutableListOf<LateReason>()

    private fun TestScope.editor(engine: RulebookEngine, sink: FakeSink, online: Boolean = true) = JobEditor(
        engine = engine,
        writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        gate = OfflineGate(engine),
        online = MutableStateFlow(online),
        notices = JobCreatedNotices { notice -> told += notice; NoticeReport(written = 1) },
        scope = backgroundScope,
        lateRefused = { who, why -> assertEquals(session, who); late += why },
        newId = { "NEW-ID" },
        // 1 Dec 2026, 09:30 UTC: the create instant (`nowIso`).
        nowMs = { 1796117400000L },
    )

    /** [Canned], with the writer's own questions about a refusal answered. */
    private class Answering(calls: List<JsonObject>) : RulebookEngine by Canned(calls) {
        private val rules = Canned(calls)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            rules.call(function, args, memo).takeIf { it is RuleAnswer.Value } ?: cannedWriteRules[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
    }

    private fun assertPending(outcome: JobSaveOutcome) = assertTrue("$outcome", outcome is JobSaveOutcome.PendingSync)

    /** Known issue #1580: no answer in 15 seconds, so the form closed; then the server refuses. */
    @Test fun aNewJobRefusedAfterItsFormClosedIsSaid() = runTest {
        for (code in listOf("permission-denied", "aborted")) {
            late.clear()
            val sink = FakeSink().apply { answerAtOnce = null }
            assertPending(editor(Answering(canned), sink).save(session, context(), newProject))
            assertEquals("nothing is said while it may still go through", emptyList<LateReason>(), late)
            sink.finish!!(Refusal(code))
            runCurrent()
            val said = late.single() as LateReason.Words
            assertEquals("Kings Road", said.about)
            assertTrue(said.text, said.text.isNotBlank())
            assertTrue("nobody is told of a job that is not there", told.isEmpty())
        }
    }

    @Test fun aNewJobConfirmedLateSaysNothing() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        assertPending(editor(Answering(canned), sink).save(session, context(), newProject))
        sink.finish!!(null)
        runCurrent()
        assertEquals(emptyList<LateReason>(), late)
        assertEquals("the admins are told", 1, told.size)
    }

    @Test fun anEditRefusedAfterItsFormClosedIsSaid() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        assertPending(editor(Answering(canned), sink).save(session, context(stored), opened.copy(jobNumber = "C647", townCity = "Chelsea")))
        sink.finish!!(Refusal("permission-denied"))
        runCurrent()
        assertEquals("Lancelot Place", (late.single() as LateReason.Words).about)
    }

    @Test fun aNewProjectIsWrittenWholeAsTheRulebookBuildsIt() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(), newProject)
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/org1/projects/NEW-ID", path)
        assertFalse("a new job is written whole", merge)
        assertEquals(
            mapOf(
                "organizationId" to "org1",
                "jobNumber" to "C700",
                "siteName" to "Kings Road",
                "addressLine1" to "2 Kings Road",
                "addressLine2" to "",
                "townCity" to "London",
                "postcode" to "SW3 4RP",
                "siteAddress" to "2 Kings Road, London, SW3 4RP",
                "client" to mapOf("id" to "c1", "name" to "Acme", "email" to "a@acme.test", "phone" to ""),
                // The organisation's first instant of each day, as SDK Timestamps.
                "startDate" to "TIMESTAMP(1796083200000)",
                "endDate" to "TIMESTAMP(1798675200000)",
                "jobType" to "Maintenance",
                "customJobType" to "Maintenance",
                "manager" to "Ann Lee",
                "managerIds" to listOf("u1"),
                "managerId" to "u1",
                "managerUserIds" to listOf("u1"),
                "isLive" to true,
                "description" to "",
                "hiddenOperativeUserIds" to emptyList<Any>(),
                "usesMapPinForLocation" to false,
                "createdAt" to "TIMESTAMP(1796117400000)",
                "updatedBy" to "u1",
                "updatedFrom" to "android",
                "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
        // Every admin but the creator is told once the job is saved (`jobCreatedNotices`).
        assertEquals(
            listOf(JobCreatedNotice("org1", "u1", "ann@x.test", "projects", "NEW-ID", "C700", "Kings Road")),
            told,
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
        assertEquals("smallWorks", told.single().collection)
    }

    @Test fun aNewJobWithoutAManagerIsRefusedWithTheRulebooksWords() = runTest {
        val sink = FakeSink()
        val engine = Canned(canned)
        val outcome = editor(engine, sink).save(session, context(), newProject.copy(managers = emptyList()))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Incomplete("Please assign at least one manager"), outcome)
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun aNewJobNeedsAClient() = runTest {
        val sink = FakeSink()
        val engine = Canned(canned)
        val outcome = editor(engine, sink).save(session, context(), newProject.copy(clientId = null))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Incomplete("Please select a client"), outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aNewJobEndingBeforeItStartsIsNotSaved() = runTest {
        val sink = FakeSink()
        val engine = Canned(canned)
        val outcome = editor(engine, sink).save(session, context(), newProject.copy(endDayKey = "2026-11-30"))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Incomplete("End date must be on or after start date."), outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aNewJobMissingSeveralFieldsSaysFillTheRequiredFields() = runTest {
        val sink = FakeSink()
        val engine = Canned(canned)
        val outcome = editor(engine, sink).save(session, context(), newProject.copy(siteName = " ", managers = emptyList()))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Incomplete("Fill the 7 required fields to continue"), outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineTheSaveIsOnlineOnly() = runTest {
        val sink = FakeSink()
        val outcome = editor(Canned(canned), sink, online = false).save(session, context(), newProject)
        assertEquals(JobSaveOutcome.Offline("Connect to the internet to change this"), outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRefusedCreateTellsNobody() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val outcome = editor(engine, sink).save(session, context(), newProject)
        assertNotEquals(JobSaveOutcome.Saved, outcome)
        assertTrue(told.isEmpty())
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
        assertTrue("an edit tells nobody", told.isEmpty())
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

    @Test fun anEditWithoutAPlaceSaysEnterAnAddressOrDropAPin() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(job = stored), opened.copy(addressLine1 = "", townCity = "", postcode = ""))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Incomplete("Enter an address or drop a map pin."), outcome)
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

    /** 1.188.0, point 78: old logins are for a notice only. Given to a save they would be stored as the job's managers. */
    @Test fun aJobsSaveIsNeverGivenTheOldLogins() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val opens = context(job = stored)
        val withOld = opens.copy(userRows = opens.userRows.map { JsonObject(it + ("formerUserIds" to JsonArray(listOf(JsonPrimitive("old-login"))))) })
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, editor(engine, sink).save(session, withOld, opened.copy(siteName = "Lancelot Place East")))
        assertTrue("the accounts as the rule was recorded with them", engine.missed.isEmpty())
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

    /** Edit's Address switch on a pinned job: the coordinates go, as the rulebook says (iOS `applyMutualExclusion`). */
    @Test fun movingFromAPinToTheAddressRemovesTheCoordinates() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val pinned = JsonObject(
            stored + mapOf("usesMapPinForLocation" to JsonPrimitive(true), "latitude" to JsonPrimitive(51.4975), "longitude" to JsonPrimitive(-0.1612)),
        )
        val outcome = editor(engine, sink).save(session, context(job = pinned), opened)
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals(false, fields["usesMapPinForLocation"])
        assertEquals("DELETE", fields["latitude"])
        assertEquals("DELETE", fields["longitude"])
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

    /** The rulebook trims an edit's text too (RULEBOOK §21; the iPhone's Edit saved it as typed). */
    @Test fun anEditTrimsTheAddressLinesAsTheRulebookSays() = runTest {
        val engine = Canned(canned)
        val sink = FakeSink()
        val outcome = editor(engine, sink).save(session, context(job = stored), opened.copy(addressLine2 = "Flat 2 "))
        assertEquals(engine.missed.toString(), JobSaveOutcome.Saved, outcome)
        val (_, fields) = sink.written.single()
        assertEquals("Flat 2", fields["addressLine2"])
        assertEquals("1 Lancelot Place, Flat 2, London, SW7 1DR", fields["siteAddress"])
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

    /** The form's count and message (`jobFormRequiredProgress`) are the rulebook's, as the screen shows them. */
    @Test fun theRequiredProgressIsTheRulebooksAnswer() = runTest {
        val engine = Canned(canned)
        val editor = editor(engine, FakeSink())
        val full = editor.progress(context(), newProject)!!
        assertEquals(engine.missed.toString(), 7, full.filled)
        assertEquals(7, full.total)
        assertTrue(full.complete)
        val partial = editor.progress(context(), newProject.copy(siteName = " ", managers = emptyList()))!!
        assertEquals(5, partial.filled)
        assertEquals(listOf("siteName", "managers"), partial.missing)
        assertEquals("Fill the 7 required fields to continue", partial.firstError)
        assertFalse(partial.complete)
    }
}
