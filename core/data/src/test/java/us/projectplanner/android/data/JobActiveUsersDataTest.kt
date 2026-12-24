package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.time.Instant

/**
 * A job's Active users ([JobActiveUsersData]; rows A39 / A41, P32): what is put to `jobActiveUsers` and
 * `canViewJobActiveUsers`, the full booking archive it waits for, and what it says when something is missing. The
 * rulebook's answers are canned (shapes printed by node from the packed script 1.161.0); the rules themselves are
 * checked on the emulator (`JobActiveUsersRulesTest`, `TasksDataTest`).
 */
class JobActiveUsersDataTest {
    private fun rows(json: String): List<JsonObject> = Json.parseToJsonElement(json).jsonArray.map { it.jsonObject }
    private fun obj(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private val userDocument = obj("""{"email":"jo@site.test","role":"manager","permissions":{"manager":true}}""")
    private val session = Session("u-jo", "jo@site.test", "org-1", "TEST", "Europe/London", "manager", JsonObject(emptyMap()), userDocument)
    private val jobs = rows("""[{"id":"JOB-1","collection":"projects","jobNumber":"P1","siteName":"High Street","managerIds":["m-1"]},{"id":"JOB-1","collection":"smallWorks","jobNumber":"S1","siteName":"Other"}]""")
    private val managers = rows("""[{"id":"m-1","name":"Jo Hall","email":"jo@site.test"}]""")
    private val users = rows("""[{"id":"u-jo","email":"jo@site.test"},{"id":"u-jo2","email":"jo@site.test"}]""")
    private val operatives = rows("""[{"id":"op-al","firstName":"Al","lastName":"Op"}]""")
    private val firms = rows("""[{"id":"f-1","name":"Steele Roofing","subcontractorType":"Roofer"}]""")
    private val bookings = rows("""[{"id":"b1","operativeId":"op-al","projectId":"JOB-1"},{"id":"b2","operativeId":"op-al","projectId":"JOB-2"}]""")
    private val managerBookings = rows("""[{"id":"m1","userId":"u-jo","locationId":"JOB-1"}]""")
    private val firmBookings = rows("""[{"id":"s1","subcontractorId":"f-1","projectId":"JOB-1"}]""")
    private val former = rows("""[{"id":"gone","displayName":"Jane Smith","userIds":["gone"]}]""")
    private val now = Instant.parse("2026-12-08T10:00:00Z").toEpochMilli()

    /** One person with one day (`jobActiveUsers`' shape). */
    private val answer = obj(
        """{"people":[{"id":"op-op-al","key":"operative:op-al","kind":"operative","personId":"op-al","name":"Al Op","subtitle":"Operative","initials":"AO",
        "bookingCount":2,"days":1,"hours":12,"hoursText":"12","firstDayKey":"2026-06-01","lastDayKey":"2026-06-01","firstDateMs":1780272000000,"lastDateMs":1780272000000,
        "dayRows":[{"bookingId":"b1","dayKey":"2026-06-01","dateMs":1780272000000,"hours":8,"hoursText":"8","timeText":"FULL DAY"}]}]}""",
    )

    private inner class Engine : RulebookEngine {
        val asked = mutableListOf<RuleCall>()
        val missing = mutableSetOf<String>()
        var allowed = true
        var users: JsonObject = answer
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            asked += c
            if (c.function in missing) return@map RuleAnswer.NoAnswer("turned off")
            val out: JsonElement? = when (c.function) {
                "canViewJobActiveUsers" -> JsonPrimitive(allowed)
                "dayKeyInOrganizationZone" -> JsonPrimitive("2026-12-08")
                // The two sign-ins on one email are one person.
                "rosterPeople" -> obj("""{"people":[{"id":"u-jo","email":"jo@site.test","sameEmailUserIds":["u-jo2"],"formerUserIds":[]}],"userIdAliases":{"u-jo2":"u-jo"}}""")
                "jobActiveUsers" -> users
                else -> null
            }
            out?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: ${c.function}")
        }
        fun input(function: String) = asked.last { it.function == function }.args
        fun count(function: String) = asked.count { it.function == function }
    }

    private fun live(items: List<JsonObject>, window: DownloadStart.From? = null, fromCache: Boolean = false, failed: Int = 0) = Live.Rows(items, fromCache, failed, window = window)
    private val whole = DownloadStart.From(null)

    private fun inputs() = JobActiveUsersInputs(
        jobs = live(jobs.take(1)).copy(twinSmallWorks = jobs.drop(1)), managers = live(managers), users = live(users), operatives = live(operatives), subcontractors = live(firms),
        bookings = live(bookings, whole), managerBookings = live(managerBookings, whole), subcontractorBookings = live(firmBookings, whole),
        organizationDocument = live(rows("""[{"name":"TEST"}]""")), now = now, downloadUnanswered = false, formerPeople = former,
    )

    private val state = obj("""{"current":{"standardDayStart":"07:30"},"history":[]}""")
    private var settings: Map<String, JsonObject>? = mapOf("2026-12-08" to JsonObject(mapOf("payrollPolicyState" to state, "payrollPolicy" to JsonPrimitive("today's"))))
    private var wholeAsked = 0

    private suspend fun page(input: JobActiveUsersInputs, engine: Engine = Engine(), kind: String = "projects", jobId: String = "JOB-1") =
        JobActiveUsersData(engine, session, "Europe/London", jobId, kind, { _, _, _ -> settings }, { wholeAsked++ }, flowOf(input)).page.first()

    private fun ready(state: SiteState<JobActiveUsersPage>): SiteState.Ready<JobActiveUsersPage> {
        assertTrue("got $state", state is SiteState.Ready)
        return state as SiteState.Ready
    }

    @Test fun everyListGoesToTheRuleWholeWithTheWorkingHoursState() = runTest {
        val engine = Engine()
        val ready = ready(page(inputs(), engine))
        assertEquals(false, ready.offline)
        assertEquals(SiteJob("JOB-1", "projects", "P1", "High Street"), ready.value.job)
        assertTrue(ready.value.complete)
        val person = ready.value.users!!.people.single()
        assertEquals("Al Op", person.name)
        assertEquals(1, person.days)
        assertEquals("12", person.hoursText)
        assertEquals("8", person.dayRows.single().hoursText)

        // Exactly the rule's input: nothing filtered, picked or added up in Kotlin (another job's booking goes too).
        assertEquals(
            JsonObject(mapOf(
                "job" to JsonObject(mapOf("id" to JsonPrimitive("JOB-1"))),
                "bookings" to JsonArray(bookings),
                "managerSiteBookings" to JsonArray(managerBookings),
                "subcontractorBookings" to JsonArray(firmBookings),
                "roster" to JsonObject(mapOf(
                    "users" to JsonArray(rows("""[{"id":"u-jo","email":"jo@site.test","sameEmailUserIds":["u-jo2"],"formerUserIds":[]}]""")),
                    "operatives" to JsonArray(operatives), "managers" to JsonArray(managers), "subcontractors" to JsonArray(firms),
                    // A deleted person's bookings keep their name (known issue #572).
                    "formerPeople" to JsonArray(former),
                )),
                "policyState" to state,
                "timeZone" to JsonPrimitive("Europe/London"),
            )),
            engine.input("jobActiveUsers").single(),
        )
        // The viewer is the signed-in person's stored document with its id, as the rule reads it, the job is this kind's
        // own, and the users rows carry the ids another sign-in of theirs has (1.160.0).
        val viewer = JsonObject(userDocument + ("id" to JsonPrimitive("u-jo")))
        assertEquals(listOf(viewer, jobs[0], JsonArray(managers), JsonArray(users)), engine.input("canViewJobActiveUsers").toList())
    }

    @Test fun aShorterDownloadIsStillLoadingAndTheWholeHistoryIsAskedForOnce() = runTest {
        val from = DownloadStart.From(now)
        val source = MutableStateFlow(inputs().copy(bookings = live(bookings, from)))
        val engine = Engine()
        val data = JobActiveUsersData(engine, session, "Europe/London", "JOB-1", "projects", { _, _, _ -> settings }, { wholeAsked++ }, source)
        assertEquals("the days before today are not here yet: never shown as everyone", SiteState.Loading, data.page.first())
        assertEquals(1, wholeAsked)
        assertEquals(0, engine.count("jobActiveUsers"))
        for (short in listOf(inputs().copy(managerBookings = live(managerBookings, from)), inputs().copy(subcontractorBookings = live(firmBookings, from)))) {
            source.value = short
            assertEquals(SiteState.Loading, data.page.first())
        }
        source.value = inputs()
        ready(data.page.first())
        assertEquals("once per opened page", 1, wholeAsked)
    }

    @Test fun noAnswerForTheWholeHistorySaysTheRulesCouldNotLoad() = runTest {
        val short = inputs().copy(bookings = live(bookings, DownloadStart.From(now)), downloadUnanswered = true)
        assertEquals(SiteState.RulesUnavailable, page(short))
    }

    @Test fun someoneWhoMayNotOpenItGetsNoListAndNoDownload() = runTest {
        val engine = Engine().apply { allowed = false }
        val ready = ready(page(inputs(), engine))
        assertTrue(ready.value.found)
        assertEquals(false, ready.value.allowed)
        assertNull(ready.value.users)
        assertEquals(0, wholeAsked)
        assertEquals(0, engine.count("jobActiveUsers"))
    }

    @Test fun aJobThatIsNotThereIsNotFound() = runTest {
        val ready = ready(page(inputs(), jobId = "gone"))
        assertEquals(false, ready.value.found)
        assertNull(ready.value.users)
        assertEquals("a small works with the same id is not this project", "S1", ready(page(inputs(), kind = "smallWorks")).value.job.jobNumber)
    }

    @Test fun offlineNobodyIsNotNobodyBooked() = runTest {
        val engine = Engine().apply { users = obj("""{"people":[]}""") }
        val cached = ready(page(inputs().copy(bookings = live(emptyList(), whole, fromCache = true)), engine))
        assertEquals("only this phone's copy", false, cached.value.complete)
        assertTrue(cached.offline)
        val failed = ready(page(inputs().copy(subcontractorBookings = live(emptyList(), whole, failed = 1)), engine))
        assertEquals(false, failed.value.complete)
        assertTrue(ready(page(inputs(), engine)).value.complete)
    }

    @Test fun nothingLoadedIsLoadingAndNoAnswerIsNeverAnEmptyList() = runTest {
        assertEquals(SiteState.Loading, page(inputs().copy(jobs = null)))
        assertEquals(SiteState.Loading, page(inputs().copy(users = null)))
        assertEquals(SiteState.Loading, page(inputs().copy(organizationDocument = live(emptyList(), fromCache = true))))
        assertEquals("the organisation document is not there", SiteState.RulesUnavailable, page(inputs().copy(organizationDocument = live(emptyList()))))
        assertEquals(SiteState.RulesUnavailable, page(inputs().copy(bookings = Live.RulesUnavailable)))
        assertEquals("who may open it needs the users too", SiteState.RulesUnavailable, page(inputs().copy(users = Live.RulesUnavailable)))
        for (function in listOf("canViewJobActiveUsers", "dayKeyInOrganizationZone", "rosterPeople", "jobActiveUsers")) {
            assertEquals(function, SiteState.RulesUnavailable, page(inputs(), Engine().apply { missing += function }))
        }
        assertEquals("a row without its hours", SiteState.RulesUnavailable, page(inputs(), Engine().apply {
            users = JsonObject(mapOf("people" to JsonArray(listOf(JsonObject(answer.getValue("people").jsonArray[0].jsonObject - "hoursText")))))
        }))
        assertEquals("the names of deleted people could not be read", SiteState.RulesUnavailable, page(inputs().copy(formerPeople = null)))
        settings = null
        assertEquals("no working hours", SiteState.RulesUnavailable, page(inputs()))
    }

    @Test fun onePolicyWhenTheOrganisationHasNoHistory() = runTest {
        settings = mapOf("2026-12-08" to JsonObject(mapOf("payrollPolicyState" to JsonNull, "payrollPolicy" to state)))
        val engine = Engine()
        ready(page(inputs(), engine))
        assertEquals(state, engine.input("jobActiveUsers").single().jsonObject["policyState"])
    }
}
