package us.projectplanner.android.ui.notifications

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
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

    @Test fun leaveOpensTheLeaveTab() {
        assertEquals(InboxTarget.Tab("AnnualLeave"), inboxTarget(destination("kind" to "annualLeavePending")))
    }

    /** Clients is not built on Android: its notices say where to look (never a "coming later" page). */
    @Test fun clientsSaysWhereToLookWhileThePageIsNotBuilt() {
        assertEquals(InboxTarget.ClientsElsewhere, inboxTarget(destination("kind" to "clients")))
    }
}
