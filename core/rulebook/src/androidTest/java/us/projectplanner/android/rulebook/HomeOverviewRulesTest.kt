package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** Home's overview wrappers (HomeOverviewRules.kt, RULEBOOK §6, §11, §21, §23) answer from the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class HomeOverviewRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { json(it) })
        else -> error("unsupported $v")
    }

    private val wednesdayMorning = Instant.parse("2026-12-09T09:00:00Z").toEpochMilli()

    @Test fun theDateLineIsTheOrganisationsDay() = runTest {
        assertEquals("Wednesday 9 Dec", engine.homeHeaderDayLabel(wednesdayMorning, "Europe/London"))
        // 23:30 in London on the 9th is already the 10th in Auckland: the organisation's zone decides, never the phone's.
        val lateEvening = Instant.parse("2026-12-09T23:30:00Z").toEpochMilli()
        assertEquals("Thursday 10 Dec", engine.homeHeaderDayLabel(lateEvening, "Pacific/Auckland"))
    }

    private fun job(id: String, collection: String, start: String, end: String) =
        obj("id" to id, "collection" to collection, "isLive" to true, "startDayKey" to start, "endDayKey" to end)

    private val jobs = listOf(
        job("p1", "projects", "2026-12-01", "2026-12-31"),
        job("s1", "smallWorks", "2026-12-20", "2026-12-31"),
        job("p2", "projects", "2026-11-01", "2026-11-30"),
        job("s2", "smallWorks", "2026-12-09", "2026-12-09"),
    )

    private fun viewer(role: JsonObject) = obj(
        "role" to role,
        "toggles" to obj("projects" to true, "smallWorks" to true),
        "uid" to "u1",
        "ids" to listOf("u1"),
        "email" to null,
    )

    private val admin = viewer(obj("isSuperAdmin" to false, "isAdmin" to true, "isManager" to false, "isOperativeMode" to false))
    private val operative = viewer(obj("isSuperAdmin" to false, "isAdmin" to false, "isManager" to false, "isOperativeMode" to true))
    private val context = obj(
        "managers" to emptyList<Any>(), "operatives" to emptyList<Any>(), "bookings" to emptyList<Any>(),
        "managerSiteBookings" to emptyList<Any>(), "tasks" to emptyList<Any>(), "deadlineJobIds" to emptyList<Any>(),
    )

    @Test fun activeProjectsAreTheListsActiveJobsTogether() = runTest {
        val now = Instant.ofEpochMilli(wednesdayMorning).toString()
        // A project and a small work active today; one upcoming, one finished.
        assertEquals(2, engine.activeJobsCount(jobs, admin, context, now, "Europe/London"))
        // The same jobs the Projects and Small works lists count under Active.
        val visible = engine.visibleJobs(jobs, admin, context)!!
        val listActive = engine.worksTabCounts(visible, now, "Europe/London")!!["active"]!!.jsonPrimitive.intOrNull
        assertEquals(listActive, engine.activeJobsCount(jobs, admin, context, now, "Europe/London"))
        // An operative with no bookings sees none of them.
        assertEquals(0, engine.activeJobsCount(jobs, operative, context, now, "Europe/London"))
        assertEquals(0, engine.activeJobsCount(emptyList(), admin, context, now, "Europe/London"))
    }

    @Test fun upNextListsMyBookingsFromTodayGroupedByDay() = runTest {
        val input = obj(
            "nowMs" to wednesdayMorning,
            "timeZone" to "Europe/London",
            "viewer" to obj("id" to "u1", "email" to null, "formerUserIds" to emptyList<Any>(), "sameEmailUserIds" to emptyList<Any>()),
            "roster" to listOf(obj("id" to "u1")),
            "operatives" to emptyList<Any>(),
            "bookings" to emptyList<Any>(),
            "managerSiteBookings" to listOf(
                obj("id" to "m-tomorrow", "personId" to "u1", "dayKey" to "2026-12-10", "timeSlot" to "FULL DAY"),
                obj("id" to "m-today", "personId" to "u1", "dayKey" to "2026-12-09", "timeSlot" to "FULL DAY"),
                obj("id" to "m-yesterday", "personId" to "u1", "dayKey" to "2026-12-08", "timeSlot" to "FULL DAY"),
                obj("id" to "m-later", "personId" to "u1", "dayKey" to "2026-12-14", "timeSlot" to "FULL DAY"),
                obj("id" to "m-someone", "personId" to "u2", "dayKey" to "2026-12-10", "timeSlot" to "FULL DAY"),
            ),
            "policy" to obj("standardDayStart" to "07:30", "standardDayEnd" to "16:00", "breakWindowStart" to "12:00", "breakWindowEnd" to "12:30"),
            "limit" to 48,
            "minDistinctDays" to 2,
        )
        val days = engine.homeUpNextRows(input)!!
        // Today and tomorrow only (the first two days), never yesterday or someone else's booking.
        assertEquals(listOf("2026-12-09", "2026-12-10"), days.map { it.dayKey })
        assertEquals(listOf("m-today"), days[0].rows.map { it.id })
        assertEquals(listOf("m-tomorrow"), days[1].rows.map { it.id })
        assertEquals("manager", days[0].rows.single().kind)
        assertEquals("07:30", days[0].rows.single().startText)
    }

    @Test fun adminsOutsideOperativeModeGetTheSiteMapCard() = runTest {
        assertEquals(true, engine.isAdminOutsideOperativeMode(obj("role" to "admin")))
        assertEquals(true, engine.isAdminOutsideOperativeMode(obj("adminAccess" to true, "role" to "manager")))
        assertEquals(false, engine.isAdminOutsideOperativeMode(obj("role" to "manager")))
        assertEquals(false, engine.isAdminOutsideOperativeMode(obj("role" to "operative", "operativeMode" to true)))
    }

    @Test fun theBookersNameIsTheRostersName() = runTest {
        assertEquals("Ana Diaz", engine.rosterPersonName(obj("firstName" to " Ana ", "surname" to "Diaz")))
        assertEquals("Bo", engine.rosterPersonName(obj("name" to "Bo")))
        assertEquals("", engine.rosterPersonName(obj()))
    }

    // MARK: Today's overview figures (1.124.0 §23)

    private val tz = "Europe/London"

    private fun figuresInput(tasks: List<JsonObject> = emptyList(), scope: JsonObject? = null) = obj(
        "nowMs" to wednesdayMorning,
        "timeZone" to tz,
        "viewer" to obj("id" to "u1", "email" to "me@example.test"),
        "roster" to listOf(
            obj("id" to "u1", "email" to "me@example.test", "role" to "admin"),
            obj("id" to "m1", "email" to "m1@example.test", "role" to "manager"),
        ),
        "operatives" to listOf(obj("id" to "op1", "email" to "op1@example.test", "isActive" to true), obj("id" to "op2", "isActive" to true)),
        "managers" to listOf(obj("id" to "m1", "email" to "m1@example.test")),
        "tasks" to tasks,
        "bookings" to listOf(
            obj("operativeId" to "op1", "dayKey" to "2026-12-09", "status" to "Confirmed"),
            obj("operativeId" to "OP1", "dayKey" to "2026-12-09", "status" to "Confirmed"),
            obj("operativeId" to "op2", "dayKey" to "2026-12-10", "status" to "Confirmed"),
        ),
        "managerSiteBookings" to listOf(
            obj("userId" to "m1", "dayKey" to "2026-12-09", "locationType" to "project"),
            obj("userId" to "u1", "dayKey" to "2026-12-09", "locationType" to "office"),
        ),
        "holidays" to listOf(obj("operativeId" to "op2", "startDayKey" to "2026-12-09", "endDayKey" to "2026-12-09", "status" to "approved")),
        "nonWorkingDayKeys" to emptyList<Any>(),
        "scope" to scope,
    )

    private fun task(due: String, status: String = "Open", to: String = "u1") =
        obj("status" to status, "dueDate" to due, "assignedManagerIds" to listOf(to))

    @Test fun theFiguresAreOnTheOrganisationsDayEachPersonOnce() = runTest {
        val figures = engine.homeOverviewMetrics(figuresInput(tasks = listOf(
            task("2026-12-09"), task("2026-12-11"), task("2026-12-01"), task("2026-12-09", status = "Completed"), task("2026-12-09", to = "m1"),
        )))!!
        fun n(key: String) = figures[key]!!.jsonPrimitive.intOrNull
        assertEquals("2026-12-09", figures["dayKey"]!!.jsonPrimitive.content)
        assertEquals(1, n("tasksDueToday"))
        assertEquals(2, n("tasksDueThisWeek"))
        assertEquals(1, n("tasksOverdue"))
        // Every task given that is not completed, whoever it is for.
        assertEquals(4, n("outstandingTasksAllUsers"))
        // op1 under two spellings of its id is one person; the office booking is not on site.
        assertEquals(1, n("operativesOnSiteToday"))
        assertEquals(1, n("managersOnSiteToday"))
        assertEquals(2, n("peopleOnSiteToday"))
        assertEquals(1, n("operativesOnALToday"))
        assertEquals(0, n("managersOnALToday"))
    }

    @Test fun aManagersTeamScopeNarrowsThePeopleFigures() = runTest {
        val viewer = obj(
            "role" to obj("isSuperAdmin" to false, "isAdmin" to false, "isManager" to true, "isOperativeMode" to false),
            "toggles" to obj("projects" to true, "smallWorks" to true), "uid" to "m1", "ids" to listOf("m1"), "email" to "m1@example.test",
        )
        val scope = engine.dailyOverviewScopeFor(obj("viewer" to viewer, "roster" to listOf(obj("id" to "m1", "email" to "m1@example.test", "role" to "manager")), "people" to emptyList<Any>(), "operatives" to emptyList<Any>()))!!
        assertEquals("jobs", scope["kind"]!!.jsonPrimitive.content)
        val all = engine.dailyOverviewScopeFor(obj("viewer" to admin, "roster" to emptyList<Any>()))!!
        assertEquals("all", all["kind"]!!.jsonPrimitive.content)
        // Only the manager themself is in their own team here: op1 on site no longer counts.
        val figures = engine.homeOverviewMetrics(figuresInput(scope = scope))!!
        assertEquals(0, figures["operativesOnSiteToday"]!!.jsonPrimitive.intOrNull)
        assertEquals(1, figures["managersOnSiteToday"]!!.jsonPrimitive.intOrNull)
    }

    private val someFigures = obj(
        "tasksDueToday" to 1, "tasksDueThisWeek" to 2, "tasksOverdue" to 0, "outstandingTasksAllUsers" to 4,
        "managersOnSiteToday" to 1, "peopleOnSiteToday" to 5, "operativesOnALToday" to 0, "managersOnALToday" to 0,
    )

    @Test fun eachPersonSeesTheirThreeFigures() = runTest {
        val operative = engine.homeOverviewPills(true, false, null, someFigures, 3, 9)!!
        assertEquals(listOf("Tasks Due Today", "Tasks Due This Week", "My Tasks Overdue"), operative.map { it.title })
        assertEquals(listOf(1, 2, 0), operative.map { it.value })
        val admin = engine.homeOverviewPills(false, true, listOf("operativesOnSite", "warnings"), someFigures, null, 9)!!
        assertEquals(listOf(HomeOverviewPill("operativesOnSite", "People on Site", 5), HomeOverviewPill("warnings", "Warnings", null)), admin)
        // Nothing stored: the admin's default three.
        assertEquals(listOf("tasksDueTodayPersonal", "tasksDueWeekPersonal", "warnings"), engine.homeOverviewPills(false, true, null, someFigures, 0, 9)!!.map { it.id })
        val others = engine.homeOverviewPills(false, false, null, someFigures, 3, null)!!
        assertEquals(listOf("tasksDueToday", "tasksDueThisWeek", "assignedTasks"), others.map { it.id })
        assertEquals("Open Tasks (My Tasks)", others[2].title)
        assertEquals(null, others[2].value)
    }

    @Test fun headsUpWhenAShownFigureAsksForAttention() = runTest {
        val busy = engine.homeOverviewPills(true, false, null, someFigures, null, 0)!!
        assertEquals("Heads up", engine.homeTodayStatus(busy))
        val calm = engine.homeOverviewPills(false, true, listOf("managersOnSite", "operativesOnAL"), someFigures, null, 0)!!
        assertEquals("On track", engine.homeTodayStatus(calm))
        assertEquals("On track", engine.homeTodayStatus(emptyList()))
    }

    @Test fun theWarningsChipSaysScanningAllClearOrActive() = runTest {
        assertEquals("Scanning…", engine.homeWarningsStatusLabel(null))
        assertEquals("All clear", engine.homeWarningsStatusLabel(0))
        assertEquals("3 active", engine.homeWarningsStatusLabel(3))
    }

    @Test fun theAdminsChoiceIsCleanedByTheRulebook() = runTest {
        val defaults = engine.constant("DEFAULT_ADMIN_OVERVIEW_METRICS").valueOrNull()!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(defaults, engine.homeOverviewChosenMetrics(null))
        assertEquals(defaults, engine.homeOverviewChosenMetrics(emptyList()))
        assertEquals(defaults, engine.homeOverviewChosenMetrics(listOf("nonsense")))
        assertEquals(
            listOf("warnings", "managersOnAL", "operativesOnSite"),
            engine.homeOverviewChosenMetrics(listOf(" warnings", "managersOnAL", "warnings", "operativesOnSite", "managersOnSite")),
        )
        assertEquals("homeOverviewMetrics.v1.u1", engine.homeOverviewMetricsStorageKey(" u1 "))
        assertEquals("homeOverviewMetrics.v1.anonymous", engine.homeOverviewMetricsStorageKey(""))
    }

    @Test fun theCustomiseSheetListsEveryMetricWithItsNumber() = runTest {
        val catalog = engine.homeOverviewCatalog()!!
        assertEquals(3, catalog.max)
        assertEquals(8, catalog.metrics.size)
        assertEquals(HomeOverviewMetricChoice("operativesOnSite", "People on Site (Operatives + Managers)", "People on Site"), catalog.metrics[3])
        assertEquals(Maybe(5), engine.homeOverviewMetricValue("operativesOnSite", someFigures, null))
        assertEquals(Maybe(null), engine.homeOverviewMetricValue("warnings", someFigures, null))
        assertEquals(Maybe(2), engine.homeOverviewMetricValue("warnings", someFigures, 2))
    }

    // MARK: Up next words (1.124.0 §23)

    @Test fun upNextDayHeadingsAreFixedEnglishWords() = runTest {
        assertEquals("Wednesday 9th December", engine.homeUpNextDayHeading("2026-12-09"))
        assertEquals("Friday 1st January", engine.homeUpNextDayHeading("2027-01-01"))
        assertEquals("", engine.homeUpNextDayHeading("not a day"))
    }

    @Test fun upNextRowsAreWordedByTheRulebook() = runTest {
        assertEquals(
            HomeUpNextText("Station Rd", "07:30 · C123 · Jo Smith"),
            engine.homeUpNextLabourRowText(obj("siteName" to "Station Rd", "jobNumber" to "C123"), "07:30", "Jo Smith"),
        )
        assertEquals(HomeUpNextText("Scheduled work", "07:30"), engine.homeUpNextLabourRowText(obj("siteName" to " "), "07:30", ""))
        val missing = engine.homeUpNextLabourRowText(null, "07:30", "")!!
        assertEquals("07:30", missing.subtitle)
        assertTrue(missing.title.isNotBlank())
        assertEquals(
            HomeUpNextText("Working from home", "07:30 · Full day"),
            engine.homeUpNextManagerRowText(obj("locationType" to "working_from_home", "timeSlot" to "FULL_DAY"), emptyMap(), "07:30", ""),
        )
        assertEquals(
            HomeUpNextText("Acme House", "08:00 · 08:00–16:00"),
            engine.homeUpNextManagerRowText(obj("locationType" to "project", "locationId" to "p1", "timeSlot" to "AM"), mapOf("p1" to "Acme House"), "08:00", "08:00–16:00"),
        )
        assertEquals(
            HomeUpNextText("Custom location", "09:00 · PM"),
            engine.homeUpNextManagerRowText(obj("locationType" to "custom", "timeSlot" to "PM"), emptyMap(), "09:00", ""),
        )
    }
}
