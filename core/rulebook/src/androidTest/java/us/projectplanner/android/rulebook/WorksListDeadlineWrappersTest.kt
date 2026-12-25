package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of WorksListRules.kt and DeadlineRules.kt that the earlier tests do not call (list membership, tabs, the
 * My Projects / My Small works list and its picker, and how deadlines read), against the real packed rulebook. Every
 * expected value is what node answered for the same input against `canonical-business.js`. Jobs, viewers and the
 * context are shaped as `WorksListData` builds them; deadlines are reader rows (`parseDeadlineItem`).
 */
@RunWith(AndroidJUnit4::class)
class WorksListDeadlineWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val noonIso = "2026-12-12T12:00:00.000Z"

    private val jobs = objsOf(
        """[{"id":"p1","collection":"projects","isLive":true,"startDayKey":"2026-12-01","endDayKey":"2026-12-31","managerIds":["boss"]},
            {"id":"s1","collection":"smallWorks","isLive":true,"startDayKey":"2026-12-20","endDayKey":"2026-12-31"},
            {"id":"p2","collection":"projects","isLive":true,"startDayKey":"2026-11-01","endDayKey":"2026-11-30"},
            {"id":"P1","collection":"projects","isLive":true,"startDayKey":"2026-12-01","endDayKey":"2026-12-31"},
            {"id":"initial-placeholder","collection":"projects"},
            {"id":"s2","collection":"smallWorks","isLive":true,"startDayKey":"2026-12-09","endDayKey":"2026-12-12","managerId":"boss"},
            {"id":"p3","jobType":"Small works","isLive":true,"startDayKey":"2026-12-01","endDayKey":"2026-12-31"}]""",
    )
    private val listed = jobs.filter { (it["id"] as JsonPrimitive).content != "initial-placeholder" }

    private fun viewer(id: String, admin: Boolean = false, manager: Boolean = false, operativeMode: Boolean = false) = objOf(
        """{"role":{"isSuperAdmin":false,"isAdmin":$admin,"isManager":$manager,"isOperativeMode":$operativeMode},
            "toggles":{"projects":true,"smallWorks":true},"uid":"$id","ids":["$id"],"email":null}""",
    )
    private val boss = viewer("boss", manager = true)
    private val sam = viewer("sam", operativeMode = true)
    private val context = objOf(
        """{"managers":[{"id":"boss","email":"boss@x.test"}],"operatives":[],"bookings":[],"managerSiteBookings":[],"tasks":[],"deadlineJobIds":[]}""",
    )
    private val neverSaved = objOf("""{"projects":null,"smallWorks":null}""")
    private val saved = objOf("""{"projects":["p2","gone"],"smallWorks":[]}""")

    private fun ids(rows: List<JsonObject>?) = answered(rows).map { (it["id"] as JsonPrimitive).content }

    // MARK: - Works lists

    @Test fun eachListHoldsItsKindOnceById() = runTest {
        // "P1" repeats "p1" and the placeholder is never a job; a "Small works" job type with no collection is small works.
        assertEquals(listOf("p1", "p2"), ids(engine.worksListMembership(jobs, "projects")))
        assertEquals(listOf("s1", "s2", "p3"), ids(engine.worksListMembership(jobs, "smallWorks")))
    }

    /** The shared fixture's `workDocuments` cases, through the wrapper: the rows come back whole, though only ids are sent. */
    @Test fun everyJobIsOnceAsTheSharedFixtureHasIt() = runTest {
        val cases = TestEngine.json("CanonicalParityFixture.json").jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("workDocuments") }
        assertTrue("the fixture has cases for it", cases.isNotEmpty())
        for (case in cases) {
            val (projects, smallWorks) = case.getValue("args").jsonArray.map { list -> list.jsonArray.map { it.jsonObject } }
            assertEquals(case.getValue("name").toString(), case.getValue("expected"), JsonArray(answered(engine.workDocuments(projects, smallWorks))))
        }
    }

    @Test fun aJobInBothCollectionsIsTheProject() = runTest {
        val projects = objsOf("""[{"id":"AAAA-1","collection":"projects","jobNumber":"C716"},{"id":"p2","collection":"projects","jobNumber":"C2"}]""")
        val smallWorks = objsOf(
            """[{"id":"AAAA-1","collection":"smallWorks","jobNumber":"C716"},{"id":"s1","collection":"smallWorks","jobNumber":"S1"},
                {"id":"P2","collection":"smallWorks","jobNumber":"C2"},{"id":"initial-placeholder","collection":"smallWorks"}]""",
        )
        assertEquals(projects + smallWorks[1], engine.workDocuments(projects, smallWorks))
        assertEquals("on their own, every small works job", smallWorks.take(3), engine.workDocuments(emptyList(), smallWorks))
        assertEquals(emptyList<JsonObject>(), engine.workDocuments(emptyList(), emptyList()))
    }

    /**
     * Known issue #11: the jobs an operative's documents are read by. Expected as web `worksLists.ts` `operativeJobIds` reads:
     * their bookings that hold a day, then the tasks assigned to them (their row on the Operatives page counts), then the
     * deadline jobs as given, each once without case.
     */
    @Test fun anOperativesJobsAreThoseOfTheirBookingsTasksAndDeadlines() = runTest {
        val me = JsonObject(sam + ("email" to JsonPrimitive("sam@x.test")))
        val on = JsonObject(context + objOf(
            """{"operatives":[{"id":"row-sam","email":"Sam@x.test"},{"id":"row-kim","email":"kim@x.test"}],
                "bookings":[{"operativeId":"SAM","projectId":"j-book","status":"Confirmed"},{"operativeId":"sam","projectId":"j-off","status":"Cancelled"},
                            {"operativeId":"kim","projectId":"j-kim","status":"Confirmed"}],
                "tasks":[{"projectId":"j-task","assignedOperativeIds":["row-sam"]},{"projectId":"J-BOOK","assignedOperativeIds":["sam"]},
                         {"projectId":"j-kim","assignedOperativeIds":["row-kim"]}],
                "deadlineJobIds":["J-DATED"]}""",
        ))
        assertEquals(listOf("j-book", "j-task", "J-DATED"), engine.operativeJobIds(me, on))
        assertEquals("only a task", listOf("j-task"), engine.operativeJobIds(me, JsonObject(on + objOf("""{"bookings":[],"deadlineJobIds":[],"tasks":[{"projectId":"j-task","assignedOperativeIds":["sam"]}]}"""))))
        assertEquals("only a deadline", listOf("J-DATED"), engine.operativeJobIds(me, JsonObject(context + objOf("""{"deadlineJobIds":["J-DATED"]}"""))))
        assertEquals("nothing names them", emptyList<String>(), engine.operativeJobIds(me, context))
        // What they read by: both spellings of an id in capitals, in both collections (`jobQueryPlan`).
        val plan = answered(engine.jobQueryPlan(me, listOf("J-DATED"), enforced = true)).map { it as PlannedQuery.Documents }
        assertEquals(setOf("projects", "smallWorks"), plan.map { it.collection }.toSet())
        assertTrue("$plan", plan.all { it.ids.containsAll(listOf("J-DATED", "j-dated")) })
    }

    @Test fun tabsFollowTheOrganisationDay() = runTest {
        assertEquals(listOf("p1", "P1", "s2", "p3"), ids(engine.worksInTab(listed, "active", noonIso, zone)))
        assertEquals(listOf("s1"), ids(engine.worksInTab(listed, "upcoming", noonIso, zone)))
        assertEquals(listOf("p2"), ids(engine.worksInTab(listed, "completed", noonIso, zone)))
        assertEquals(listOf("p1", "s1", "p2", "P1", "s2", "p3"), ids(engine.worksInTab(listed, "all", noonIso, zone)))
        // s2 ends on 12 Dec: at 02:00 UTC on the 13th it is still active in New York, finished in London.
        val s2 = listOf(jobs[5])
        assertEquals(listOf("s2"), ids(engine.worksInTab(s2, "active", "2026-12-13T02:00:00.000Z", "America/New_York")))
        assertEquals(emptyList<String>(), ids(engine.worksInTab(s2, "active", "2026-12-13T02:00:00.000Z", zone)))
    }

    @Test fun theMyListIsForAdminsAndManagersOutsideOperativeMode() = runTest {
        assertEquals(true, engine.hasMyWorksList(viewer("ad", admin = true)))
        assertEquals(true, engine.hasMyWorksList(boss))
        assertEquals(false, engine.hasMyWorksList(sam))
        assertEquals(false, engine.hasMyWorksList(viewer("boss", manager = true, operativeMode = true)))
        assertEquals(false, engine.hasMyWorksList(objOf("{}")))

        assertEquals("mine", engine.defaultWorksListTab(boss))
        assertEquals("active", engine.defaultWorksListTab(sam))
        assertEquals("active", engine.defaultWorksListTab(viewer("boss", manager = true, operativeMode = true)))
        assertEquals("active", engine.defaultWorksListTab(objOf("{}")))

        assertEquals("My Projects", engine.myWorksTabLabel("projects"))
        assertEquals("My Small works", engine.myWorksTabLabel("smallWorks"))
        assertEquals("No projects in your list yet", engine.myWorksEmptyTitle("projects"))
        assertEquals("No small works in your list yet", engine.myWorksEmptyTitle("smallWorks"))
    }

    @Test fun thePicksAreStoredPerPersonAndReadBack() = runTest {
        assertEquals("organizations/org-1/worksListPicks/boss", engine.myWorksPicksPath("org-1", "boss"))
        assertEquals("organizations/org-1/worksListPicks/boss", engine.myWorksPicksPath(" org-1 ", " boss "))
        // Trimmed, without repeats, text only; a list that isn't one reads as never saved.
        assertEquals(
            objOf("""{"projects":["p2","P1"],"smallWorks":null}"""),
            engine.parseMyWorksPicks(objOf("""{"projects":["p2"," P1 ","",5,"p2"],"smallWorks":"s1","updatedAt":{"seconds":1,"nanoseconds":0}}""")),
        )
        assertEquals(neverSaved, engine.parseMyWorksPicks(null))
        assertEquals(objOf("""{"projects":[],"smallWorks":null}"""), engine.parseMyWorksPicks(objOf("""{"projects":[]}""")))
    }

    @Test fun theMyListIsTheSavedPicksOrTheJobsThePersonManages() = runTest {
        // Never saved: pre-filled with the jobs the manager manages.
        assertEquals(listOf("p1"), engine.myWorksIds(neverSaved, jobs, boss, context, "projects"))
        assertEquals(listOf("s2"), engine.myWorksIds(neverSaved, jobs, boss, context, "smallWorks"))
        // Saved: the whole stored list, a deleted job included.
        assertEquals(listOf("p2", "gone"), engine.myWorksIds(saved, jobs, boss, context, "projects"))
        assertEquals(emptyList<String>(), engine.myWorksIds(saved, jobs, sam, context, "projects"))

        assertEquals(listOf("p1"), ids(engine.myWorksList(jobs, neverSaved, boss, context, "projects")))
        assertEquals(listOf("p2"), ids(engine.myWorksList(jobs, saved, boss, context, "projects")))
        assertEquals(emptyList<String>(), ids(engine.myWorksList(jobs, saved, boss, context, "smallWorks")))
    }

    @Test fun thePickerListsEveryVisibleJobWithItsTick() = runTest {
        val rows = answered(engine.myWorksPickerRows(jobs, saved, boss, context, "projects"))
        // The jobs as passed (p1, p2), each with whether it is in the saved list.
        assertEquals(listOf(jobs[0], jobs[2]), rows.map { it["job"] })
        assertEquals(listOf(JsonPrimitive(false), JsonPrimitive(true)), rows.map { it["picked"] })
        assertEquals(emptyList<JsonObject>(), engine.myWorksPickerRows(jobs, saved, sam, context, "projects"))
    }

    // MARK: - Deadlines

    private val nowMs = 1_796_817_600_000L // 2026-12-09T12:00:00Z, a Wednesday

    private val items = objsOf(
        """[{"id":"d1","title":"Frame","status":"in_progress","progress":20,"dueMs":1796990400000,"startMs":1796126400000,"completedAtMs":null},
            {"id":"d2","title":"Roof","status":"not_started","progress":0,"dueMs":1796644800000,"startMs":null,"completedAtMs":null},
            {"id":"d3","title":"Slab","status":"complete","progress":100,"dueMs":1796472000000,"startMs":null,"completedAtMs":1796385600000},
            {"id":"d4","title":"","status":"in_progress","dueMs":1797422400000,"startMs":null,"completedAtMs":null},
            {"id":"d5","title":"Fit out","status":"in_progress","progress":10,"dueMs":null,"startMs":null,"completedAtMs":null}]""",
    )

    @Test fun deadlineDocumentsAreNamedByTheRulebook() = runTest {
        assertEquals("deadlines_projects_JOB-1", engine.deadlinesDocumentId("Job-1", isSmallWorks = false))
        assertEquals("deadlines_smallWorks_SW/2", engine.deadlinesDocumentId("sw/2", isSmallWorks = true))
        assertEquals("deadlines_projects_J1", engine.deadlinesDocumentId(" j1 ", isSmallWorks = false))
        assertEquals("deadlineAssignments", engine.deadlineAssignmentsDocumentId())
    }

    @Test fun aReadDeadlineIsPassedUnderTheRulesFieldNames() {
        // A field mapping only (iOS `RulebookDeadlineDisplayInput`); no progress reads as 0 and `createdAt` is not sent (#17).
        assertEquals(
            objOf("""{"status":"in_progress","progress":0,"due":1797422400000,"start":null,"createdAt":null,"completedAt":null,"title":""}"""),
            deadlineRuleRow(items[3]),
        )
        assertEquals(
            objOf("""{"status":"in_progress","progress":20,"due":1796990400000,"start":1796126400000,"createdAt":null,"completedAt":null,"title":"Frame"}"""),
            deadlineRuleRow(items[0]),
        )
    }

    @Test fun eachDeadlineReadsAsTheRulebookSays() = runTest {
        assertEquals(
            objsOf(
                """[{"status":"behindPace","statusLabel":"Behind pace","tone":"amber","group":"thisWeek","tabs":["all","thisWeek","behindPace"],
                     "daysRemaining":2,"dueText":"Due in 2 days","pill":"2d","progressPercent":20,"expectedPercent":80,"paceText":"20% · expected 80%"},
                    {"status":"overdue","statusLabel":"Overdue","tone":"red","group":"overdue","tabs":["all","overdue"],"daysRemaining":-2,
                     "dueText":"2 days overdue","pill":"+2d","progressPercent":0,"expectedPercent":null,"paceText":null},
                    {"status":"met","statusLabel":"Met on time","tone":"green","group":"completed","tabs":["all","completed"],"daysRemaining":-4,
                     "dueText":"Met on time","pill":"Done","progressPercent":100,"expectedPercent":null,"paceText":null},
                    {"status":"onTrack","statusLabel":"On track","tone":"primary","group":"nextWeek","tabs":["all"],"daysRemaining":7,
                     "dueText":"Due in 7 days","pill":"7d","progressPercent":0,"expectedPercent":null,"paceText":null},
                    {"status":"onTrack","statusLabel":"On track","tone":"primary","group":"later","tabs":["all"],"daysRemaining":null,
                     "dueText":"No due date","pill":"—","progressPercent":10,"expectedPercent":null,"paceText":null}]""",
            ),
            engine.deadlineDisplays(items, nowMs, zone),
        )
        assertEquals(emptyList<JsonObject>(), engine.deadlineDisplays(emptyList(), nowMs, zone))

        assertEquals(
            mapOf("all" to 5, "overdue" to 1, "thisWeek" to 1, "behindPace" to 1, "completed" to 1),
            engine.deadlineTabCounts(items, nowMs, zone),
        )
        assertEquals("1 of 5 complete · 1 on time · Next: Roof, Mon 7 Dec", engine.deadlineSummaryLine(items, nowMs, zone))
        assertEquals("0 of 0 complete · 0 on time", engine.deadlineSummaryLine(emptyList(), nowMs, zone))

        assertEquals("Fri 27 Nov", engine.deadlineDayText("2026-11-27"))
        assertEquals("Fri 27 Nov 2026", engine.deadlineDayText("2026-11-27", withYear = true))
        assertEquals("", engine.deadlineDayText("27 Nov"))
    }

    @Test fun anOperativesDeadlineJobsAreTheStoredIdsThatNameThem() = runTest {
        val data = objOf("""{"projects":{"JOB-1":["Sam","kim"],"J2":["boss"],"SW-3":["sam"]},"projects.OLD-9":["sam"]}""")
        // Keys map back to the stored job ids without case; a key with no job (OLD-9) is dropped.
        assertEquals(listOf("job-1", "sw-3"), engine.deadlineAssignedProjectIds(data, listOf("sam"), listOf("job-1", "sw-3", "j2")))
        assertEquals(listOf("j2"), engine.deadlineAssignedProjectIds(data, listOf("boss"), listOf("j2")))
        assertEquals(emptyList<String>(), engine.deadlineAssignedProjectIds(data, listOf("SAM", "sam-old"), emptyList()))
        assertEquals(emptyList<String>(), engine.deadlineAssignedProjectIds(data, emptyList(), listOf("job-1")))
        // Before any job is loaded: the document's own keys, which the job reads are planned from (known issue #11).
        assertEquals(listOf("JOB-1", "OLD-9", "SW-3"), engine.deadlineAssignedProjectIds(data, listOf("sam"), null))
        assertEquals(emptyList<String>(), engine.deadlineAssignedProjectIds(null, listOf("sam"), null))
        // No document is read as no assignments.
        assertEquals(emptyList<String>(), engine.deadlineAssignedProjectIds(null, listOf("sam"), listOf("job-1")))
    }
}
