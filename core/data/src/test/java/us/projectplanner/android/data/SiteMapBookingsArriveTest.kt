package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The site map moved back to a day whose bookings are not on the phone yet: the job's count is not to be shown ("0" on
 * site) until the download that reaches the day has answered, the same check as My Schedule's week
 * ([MyScheduleBookingsCoverTest]). Plumbing only: the rulebook's answers are stand-ins in its shapes, and the zone is UTC.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteMapBookingsArriveTest {
    /** Thursday. The download starts at today, as [Engine]'s stand-in has it. */
    private val now = Instant.parse("2026-12-24T09:00:00Z").toEpochMilli()
    private val session = Session("u1", "ann@example.test", "org-1", "TEST", "UTC", "admin", obj("id" to "u1"), obj("role" to "admin"))
    private val tuesday = StoredDocument("tue", obj("operativeId" to "o1", "date" to "2026-12-22", "projectId" to "job-1"))

    private class Engine : RulebookEngine {
        val missing = mutableSetOf<String>()

        /** Who `siteMapLeaveSummary` says is away. */
        var away: List<JsonObject> = emptyList()

        /** False: no job has a place. */
        var placed = true
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            if (function in missing) RuleAnswer.NoAnswer("turned off: $function")
            else answer(function, args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: $function").also { println(it) }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }

        private fun answer(function: String, a: JsonArray): JsonElement? = when (function) {
            "dayKeyInOrganizationZone" -> JsonPrimitive((a[0] as JsonPrimitive).content.take(10))
            "addCalendarDayKeys" -> JsonPrimitive(LocalDate.parse((a[0] as JsonPrimitive).content).plusDays((a[1] as JsonPrimitive).content.toLong()).toString())
            "organizationDayStartMs" -> JsonPrimitive(startMs((a[0] as JsonPrimitive).content))
            "bookingLoadStart" -> {
                val ask = a[0].jsonObject
                val loaded = ask.text("loadedFromDayKey")
                val earliest = ask.getValue("neededDayKeys").jsonArray.minOf { (it as JsonPrimitive).content }
                val reload = loaded != null && earliest < loaded
                obj("startDayKey" to if (loaded == null || reload) earliest else loaded, "reload" to reload)
            }
            // The person and what they may read.
            "parseUserDocument", "parseOperativeDocument", "parseManagerDocument", "parseJobDocument" ->
                JsonObject(a[1].jsonObject + ("id" to a[0]) + ("collection" to JsonPrimitive("projects")))
            "taskViewerRole" -> obj("isOperativeMode" to false)
            "effectivePermissions" -> obj("projects" to true, "smallWorks" to true)
            "personIdSet", "bookingIdsForAccount", "ownReadIdsForAccount" -> json(listOf("u1"))
            "formerLoginReadIds" -> JsonArray(emptyList())
            "securitySwitchOn", "operativeOwnLeaveEnabled", "isLegacyPlaceholderDocumentId" -> JsonPrimitive(false)
            "bookingQueryPlan" -> obj("queries" to listOf(obj("collection" to "bookings", "kind" to "all"), obj("collection" to "managerSiteBookings", "kind" to "all")))
            "jobQueryPlan" -> obj("queries" to listOf(obj("collection" to "projects", "kind" to "all"), obj("collection" to "smallWorks", "kind" to "all")))
            "parseBookingDocument" -> {
                val data = a[1].jsonObject
                obj("ok" to true, "booking" to obj("id" to a[0], "operativeId" to data["operativeId"], "projectId" to data["projectId"], "dateMs" to startMs(data.text("date")!!)))
            }
            // The map: each job with that day's bookings, all of them placed by a saved pin.
            "siteMapPins" -> {
                val ask = a[0].jsonObject
                val booked = ask.getValue("bookings").jsonArray.map { it.jsonObject }.filter { it.text("date")?.take(10) == ask.text("dayKey") }
                JsonArray(ask.getValue("jobs").jsonArray.map { job ->
                    val count = booked.count { it.text("projectId") == job.jsonObject.text("id") }
                    obj("jobId" to job.jsonObject["id"], "bookingCount" to count, "peopleCount" to count)
                })
            }
            "siteMapJobShown" -> JsonPrimitive(true)
            "siteMapPostcode", "siteMapUnplacedText" -> JsonNull
            "siteMapPlacement" -> if (placed) obj("kind" to "stored", "coordinates" to obj("latitude" to 51.5, "longitude" to -0.1)) else obj("kind" to "noAddress")
            "siteMapPlacementUnplaced" -> JsonPrimitive(!placed)
            "siteMapUnplacedReason" -> JsonPrimitive("No address")
            "formatSiteAddress" -> JsonPrimitive("")
            "canEditJob" -> JsonPrimitive(true)
            cannedWorkDocuments.first -> cannedWorkDocuments.second(a)
            "parseCompanyDetails" -> obj()
            // The card's figures.
            "formatOverviewHours" -> JsonPrimitive((a[0] as JsonPrimitive).content.removeSuffix(".0"))
            "siteMapLeaveSummary" -> obj("onAnnualLeave" to away.size, "people" to away)
            "UNKNOWN_PERSON_LABEL" -> JsonPrimitive("Nobody known")
            "jobManagerDisplayName" -> JsonPrimitive("")
            "deadlineDayText" -> a[0]
            else -> null
        }
    }

    /** What each booking download, by the day it starts at, has answered so far. Nothing yet: no rows. */
    private inner class Listener : PlannedListener {
        val retries = ReadRetries()
        override val retryAsks = retries.asked
        val labour = MutableStateFlow(mapOf("2026-12-24" to server()))
        var projects = server(StoredDocument("job-1", obj("jobNumber" to "P1", "siteName" to "High Street")))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val from = dateFromMs?.let { Instant.ofEpochMilli(it).toString().take(10) }
            return when (queries.single().collection) {
                "bookings" -> labour.map { it[from] }.filterNotNull()
                "projects" -> flowOf(projects)
                else -> flowOf(server())
            }
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(server(StoredDocument("u1", obj("role" to "admin"))))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(server(StoredDocument("org-1", obj("name" to "TEST"))))
        override fun listenDocument(path: String): Flow<PlannedRows> = flowOf(server())
    }

    /** Known issue #1678: "No jobs to show" of jobs nobody had read. */
    @Test fun jobsThatWereNotReadAreNotNone() = runTest {
        fun page(projects: PlannedRows): SiteState.Ready<SiteMapPage> = Rig(this).run {
            listener.projects = projects
            show("2026-12-24")
            shown as SiteState.Ready
        }
        assertEquals(NotRead.WAITING, page(PlannedRows(emptyList(), fromCache = true, failedSources = 0)).unread)
        assertEquals("the server says there are none", null, page(server()).unread)
    }

    /** Failed before: the wait being over, or no signal, forgot that nobody had read the jobs. */
    @Test fun jobsThatWereNotReadAreNotNoneWithoutASignalEither() = runTest {
        fun page(online: Boolean, afterwards: TestScope.() -> Unit = {}): SiteState.Ready<SiteMapPage> = Rig(this).run {
            listener.projects = PlannedRows(emptyList(), fromCache = true, failedSources = 0)
            this.online.value = online
            show("2026-12-22")
            afterwards()
            shown as SiteState.Ready
        }
        val offline = page(online = false)
        assertEquals(WeekBookings.MayBeMissing to NotRead.WAITING, offline.value.bookings to offline.unread)
        val waited = page(online = true) { advanceTimeBy(WarningsData.WAIT_FOR_SERVER_MS + 1); runCurrent() }
        assertEquals(WeekBookings.MayBeMissing to NotRead.WAITING, waited.value.bookings to waited.unread)
    }

    private inner class Rig(private val test: TestScope) {
        val engine = Engine()
        val listener = Listener()
        val needed = MutableStateFlow<List<String>>(emptyList())
        val online = MutableStateFlow(true)
        private val day = MutableStateFlow<String?>(null)
        private val org = OrganizationData(engine, listener, session, flowOf(null), needed, test.backgroundScope, nowMs = { now })
        private val map = SiteMapData(
            engine, org, listener, session, day, flowOf(false),
            PostcodeLookup(engine, folder = null, http = HttpClient { _, _, _ -> error("no network here") }), test.backgroundScope, online,
        )
        var shown: SiteState<SiteMapPage> = SiteState.Loading

        /** [SiteMapPage.bookings] of each page shown. */
        val seen = mutableListOf<WeekBookings>()

        init {
            test.backgroundScope.launch {
                map.page.collect {
                    shown = it
                    if (it is SiteState.Ready) seen += it.value.bookings
                }
            }
        }

        /** As the page does: the day, then its bookings with the days either side. */
        fun show(dayKey: String) {
            day.value = dayKey
            test.runCurrent()
            needed.value = listOf(-1L, 0L, 1L).map { LocalDate.parse(dayKey).plusDays(it).toString() }
            test.runCurrent()
        }

        fun answer(rows: PlannedRows, from: String = "2026-12-21") {
            listener.labour.value += from to rows
            test.runCurrent()
        }

        fun tryAgain() {
            listener.retries.ask()
            test.runCurrent()
        }

        val ready get() = shown as SiteState.Ready
        val page get() = ready.value
        val onSite get() = page.jobs.single().peopleOnSite
    }

    /** Thursday, then back to Tuesday, whose download has said nothing yet. */
    private fun TestScope.movedBack() = Rig(this).apply {
        answer(server(), from = "2026-12-23")
        show("2026-12-24")
        assertEquals(WeekBookings.Arrived, page.bookings)
        show("2026-12-22")
        assertEquals("2026-12-22", page.dayKey)
    }

    @Test fun aDayNotDownloadedYetHasNoCountUntilItsBookingsArrive() = runTest {
        val rig = movedBack()
        assertEquals("nothing counted yet", 0, rig.onSite)
        assertEquals("so the 0 is not to be shown", false, rig.page.bookingsKnown)
        rig.answer(server(tuesday))
        assertEquals(WeekBookings.Arrived to 1, rig.page.bookings to rig.onSite)
        assertEquals(true, rig.page.bookingsKnown)
        assertEquals(false, rig.ready.offline)
    }

    /** Firestore gives the phone's saved rows first, even online. */
    @Test fun thePhonesSavedRowsAreNotTheServersAnswer() = runTest {
        val rig = movedBack()
        rig.answer(saved())
        assertEquals(WeekBookings.Loading, rig.page.bookings)
        rig.answer(server(tuesday))
        assertEquals(WeekBookings.Arrived to 1, rig.page.bookings to rig.onSite)
    }

    @Test fun offlineItShowsWhatThePhoneHasAndSaysSo() = runTest {
        val rig = movedBack()
        rig.answer(saved(tuesday))
        rig.online.value = false
        runCurrent()
        assertEquals(Triple(WeekBookings.MayBeMissing, true, 1), Triple(rig.page.bookings, rig.ready.offline, rig.onSite))
        rig.online.value = true
        rig.answer(server(tuesday))
        assertEquals(WeekBookings.Arrived to false, rig.page.bookings to rig.ready.offline)
    }

    @Test fun afterTenSecondsItStopsWaitingAndTheNextDayWaitsAnew() = runTest {
        val rig = movedBack()
        advanceTimeBy(WarningsData.WAIT_FOR_SERVER_MS - 1)
        runCurrent()
        assertEquals(WeekBookings.Loading, rig.page.bookings)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(WeekBookings.MayBeMissing to true, rig.page.bookings to rig.ready.offline)
        rig.show("2026-12-20")
        assertEquals("2026-12-20" to WeekBookings.Loading, rig.page.dayKey to rig.page.bookings)
    }

    /** The rulebook has no answer for where the download starts: no figure, and the card says the rules did not load. */
    @Test fun noAnswerForTheEarlierDownloadIsNotAZero() = runTest {
        val rig = Rig(this)
        rig.answer(server(), from = "2026-12-23")
        rig.show("2026-12-24")
        rig.engine.missing += "bookingLoadStart"
        rig.show("2026-12-22")
        assertEquals(WeekBookings.RulesUnavailable to false, rig.page.bookings to rig.page.bookingsKnown)

        // "Try again" puts the question to the rulebook again.
        rig.tryAgain()
        assertEquals("still no answer", WeekBookings.RulesUnavailable, rig.page.bookings)
        rig.engine.missing.clear()
        rig.tryAgain()
        assertEquals(WeekBookings.Loading, rig.page.bookings)
        rig.answer(server(tuesday))
        assertEquals(WeekBookings.Arrived to 1, rig.page.bookings to rig.onSite)
    }

    /** Try again on a day that has been open longer than the wait: it waits anew, never "0" while the download is on its way. */
    @Test fun tryAgainLongAfterTheDayOpenedWaitsAnew() = runTest {
        val rig = Rig(this)
        rig.answer(server(), from = "2026-12-23")
        rig.show("2026-12-24")
        rig.engine.missing += "bookingLoadStart"
        rig.show("2026-12-22")
        advanceTimeBy(WarningsData.WAIT_FOR_SERVER_MS + 1_000)
        runCurrent()
        assertEquals(WeekBookings.RulesUnavailable, rig.page.bookings)

        rig.engine.missing.clear()
        rig.seen.clear()
        rig.tryAgain()
        assertEquals(WeekBookings.Loading, rig.page.bookings)
        assertEquals("not for a moment either", false, WeekBookings.MayBeMissing in rig.seen)
        advanceTimeBy(WarningsData.WAIT_FOR_SERVER_MS)
        runCurrent()
        assertEquals("and stops waiting as before", WeekBookings.MayBeMissing, rig.page.bookings)

        // Offline there is nothing to wait for.
        rig.online.value = false
        runCurrent()
        rig.seen.clear()
        rig.tryAgain()
        assertEquals(WeekBookings.MayBeMissing to false, rig.page.bookings to (WeekBookings.Loading in rig.seen))
    }

    /** One of the map's own questions had no answer: "Try again" asks it again, with nothing else changed. */
    @Test fun tryAgainAsksTheMapsOwnQuestionsAgain() = runTest {
        val rig = Rig(this)
        rig.answer(server(), from = "2026-12-23")
        rig.engine.missing += "siteMapPins"
        rig.show("2026-12-24")
        assertEquals(SiteState.RulesUnavailable, rig.shown)
        rig.engine.missing.clear()
        rig.tryAgain()
        assertEquals("High Street", rig.page.jobs.single().siteName)
    }

    /** By site name, whatever its capitals, as the website and as the list of jobs with no place. */
    @Test fun theJobsAreInOrderOfTheirNames() = runTest {
        val rig = Rig(this)
        rig.listener.projects = server(*listOf("Yard", "", "acorn House", "Mews", "Barn").map { StoredDocument("id$it", obj("siteName" to it)) }.toTypedArray())
        rig.answer(server(), from = "2026-12-23")
        rig.show("2026-12-24")
        // A job with no name reads "Untitled site".
        val inOrder = listOf("acorn House", "Barn", "Mews", "", "Yard")
        assertEquals(inOrder, rig.page.jobs.map { it.siteName })

        rig.engine.placed = false
        rig.show("2026-12-23")
        assertEquals(inOrder, rig.page.unplaced.map { it.siteName })
    }

    /**
     * The card's figures are Daily Overview's, worked out apart from the map: until they come from bookings that have
     * arrived too, they are not shown, unless the wait is over.
     */
    @Test fun figuresFromTheRowsBeforeTheDownloadAreNotTheDays() = runTest {
        val rig = movedBack()
        rig.answer(server(tuesday))
        assertEquals(WeekBookings.Arrived, rig.page.bookings)
        suspend fun figures(from: String, answered: Boolean): SiteMapJobDay {
            val reads = Live.Rows(emptyList(), !answered, 0, window = DownloadStart.From(startMs(from)), serverAnswered = answered)
            val day = DailyOverviewState.Ready(
                dayKey = "2026-12-22", day = obj("jobCards" to emptyList<Any>()), settings = obj(), holidays = emptyList(), users = emptyList(), operatives = emptyList(),
                bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0, bookingReads = listOf(reads, reads),
            )
            return rig.engine.siteMapJobDay(day, obj("id" to "job-1"), emptyList(), session)!!
        }
        val before = figures(from = "2026-12-23", answered = true)
        val unanswered = figures(from = "2026-12-21", answered = false)
        val arrived = figures(from = "2026-12-21", answered = true)
        assertEquals(listOf(WeekBookings.Loading, WeekBookings.Loading, WeekBookings.Arrived), listOf(before, unanswered, arrived).map { it.bookings })
        assertEquals(listOf(false, false, true), listOf(before, unanswered, arrived).map(rig.page::mayShow))
        val waitOver = rig.page.copy(bookings = WeekBookings.MayBeMissing)
        assertEquals(listOf(true, true, true), listOf(before, unanswered, arrived).map(waitOver::mayShow))
        assertEquals("another day's", false, waitOver.mayShow(arrived.copy(dayKey = "2026-12-23")))
        assertEquals("nothing while the day waits", false, rig.page.copy(bookings = WeekBookings.Loading).mayShow(arrived))
    }

    /** Somebody away whose name nobody knows reads `UNKNOWN_PERSON_LABEL`; without an answer there are no figures, never words of the app's own. */
    @Test fun somebodyAwayWithoutANameReadsTheRulebooksWord() = runTest {
        val reads = Live.Rows(emptyList(), false, 0, window = DownloadStart.From(startMs("2026-12-21")), serverAnswered = true)
        val engine = Engine().apply { away = listOf(obj("name" to "Al Away"), obj("name" to null)) }
        val day = DailyOverviewState.Ready(
            dayKey = "2026-12-22", day = obj("jobCards" to emptyList<Any>()), settings = obj(), holidays = emptyList(), users = emptyList(), operatives = emptyList(),
            bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0, bookingReads = listOf(reads, reads),
        )
        assertEquals(listOf("Al Away", "Nobody known"), engine.siteMapJobDay(day, obj("id" to "job-1"), emptyList(), session)?.onLeave)
        engine.missing += "UNKNOWN_PERSON_LABEL"
        assertEquals(null, engine.siteMapJobDay(day, obj("id" to "job-1"), emptyList(), session))
    }

    private companion object {
        fun server(vararg rows: StoredDocument) = PlannedRows(rows.toList(), fromCache = false, failedSources = 0, serverAnswered = true)
        fun saved(vararg rows: StoredDocument) = PlannedRows(rows.toList(), fromCache = true, failedSources = 0, serverAnswered = false)
        fun startMs(dayKey: String) = LocalDate.parse(dayKey).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        fun json(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is JsonElement -> value
            is String -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is List<*> -> JsonArray(value.map(::json))
            else -> error("unsupported $value")
        }

        fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })
    }
}
