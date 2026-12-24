package us.projectplanner.android.ui.notifications

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes

/** The rulebook's `notificationDestination` kinds open the matching Android page or tab. */
class InboxTargetTest {
    private fun destination(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    @Test fun noDestinationOpensNothing() {
        assertEquals(null, inboxTarget(null))
        assertEquals(null, inboxTarget(destination("kind" to "somethingNew")))
    }

    @Test fun aDayOpensTheDailyOverview() {
        assertEquals(InboxTarget.Open(Routes.DAILY_OVERVIEW, mapOf("dayKey" to "2026-12-08")), inboxTarget(destination("kind" to "dailyOverviewDay", "dayKey" to "2026-12-08")))
    }

    @Test fun aJobOpensTheJob() {
        assertEquals(InboxTarget.Open(Routes.JOB, mapOf("id" to "p1", "kind" to "projects")), inboxTarget(destination("kind" to "projectDetail", "relatedId" to "p1")))
        assertEquals(InboxTarget.Tab("SmallWorks"), inboxTarget(destination("kind" to "smallWorksDetail")))
    }

    /** iOS `openHoliday`: a request to decide opens Team, an answer opens My leave, an adjustment that person's page. */
    @Test fun leaveOpensTheSamePartAsTheIPhone() {
        assertEquals(InboxTarget.Tab("AnnualLeave"), inboxTarget(destination("kind" to "annualLeave", "relatedId" to "h1")))
        assertEquals(InboxTarget.Tab("AnnualLeave", teamLeave = true), inboxTarget(destination("kind" to "annualLeavePending", "relatedId" to "h1")))
        assertEquals(
            InboxTarget.Tab("AnnualLeave", then = Page(Routes.PERSON_LEAVE, mapOf("id" to "u2")), teamLeave = true),
            inboxTarget(destination("kind" to "annualLeavePerson", "relatedId" to "u2", "userId" to "u2")),
        )
    }

    /** iOS `openJob(destination, section: "scheduling")`: the job, with Scheduling over it on the booking's day. */
    @Test fun aBookingOnAJobOpensSchedulingOnItsDay() {
        for ((kind, jobKind) in listOf("projectScheduling" to "projects", "smallWorksScheduling" to "smallWorks")) {
            assertEquals(
                InboxTarget.Open(Routes.JOB, mapOf("id" to "p1", "kind" to jobKind, "section" to "Scheduling", "dayKey" to "2026-12-08")),
                inboxTarget(destination("kind" to kind, "relatedId" to "p1", "dayKey" to "2026-12-08")),
            )
        }
        assertEquals("no job: the job list", InboxTarget.Tab("SmallWorks"), inboxTarget(destination("kind" to "smallWorksScheduling")))
    }

    /** iOS `openJob(section:)` and `openVariations`: the job is found first, then its section opens on it. */
    @Test fun aSectionsNoticeOpensTheJobsSection() {
        fun job(kind: String, vararg more: Pair<String, String>) = inboxTarget(destination("kind" to kind, *more))
        assertEquals(
            InboxTarget.Open(Routes.NOTICE_JOB, mapOf("id" to "s1", "kind" to "smallWorks", "section" to "Materials")),
            job("jobMaterials", "relatedId" to "s1", "catalogue" to "smallWorks"),
        )
        // No collection on the notice: it is not guessed here; the page finds it among the jobs.
        assertEquals(InboxTarget.Open(Routes.NOTICE_JOB, mapOf("id" to "p1", "section" to "HealthSafety")), job("healthSafety", "relatedId" to "p1"))
        assertEquals(InboxTarget.Open(Routes.NOTICE_JOB, mapOf("id" to "p1", "section" to "Variations")), job("variations", "relatedId" to "p1"))
        assertEquals(InboxTarget.Open(Routes.NOTICE_JOB, mapOf("variation" to "v1", "section" to "Variations")), job("variationDetail", "relatedId" to "v1"))
        assertEquals("no job: the job list", InboxTarget.Tab("Projects"), job("variations"))
        assertEquals(InboxTarget.Tab("SmallWorks"), job("variations", "catalogue" to "smallWorks"))
    }

    /** iOS `InvoicingView.captureTimesheetDeepLink`: Timesheets, with the surface on top of it. */
    @Test fun timesheetAndOvertimeNoticesOpenTheirPageOverTimesheets() {
        fun over(kind: String, vararg more: Pair<String, String>) = (inboxTarget(destination("kind" to kind, *more)) as InboxTarget.Open).also { assertEquals(Routes.TIMESHEETS, it.route) }.over
        assertEquals(listOf(Page(Routes.MY_TIMESHEETS)), over("timesheetMine"))
        assertEquals(listOf(Page(Routes.USER_TIMESHEETS)), over("timesheetTeamAwaiting"))
        assertEquals(listOf(Page(Routes.USER_TIMESHEETS)), over("timesheetTeamSigned"))
        assertEquals("the signed-in person's own", listOf(Page(Routes.OVERTIME_PERSON)), over("overtimeMine"))
        assertEquals(listOf(Page(Routes.OVERTIME_PERSON, mapOf("person" to "u2"))), over("overtimeUser", "userId" to "u2"))
        assertEquals("nobody named: Timesheets only", emptyList<Page>(), over("overtimeUser"))
    }

    /** Clients is not built on Android: its notices say where to look (never a "coming later" page). */
    @Test fun clientsSaysWhereToLookWhileThePageIsNotBuilt() {
        assertEquals(InboxTarget.ClientsElsewhere, inboxTarget(destination("kind" to "clients")))
    }
}
