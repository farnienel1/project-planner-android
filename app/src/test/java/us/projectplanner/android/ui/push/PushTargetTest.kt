package us.projectplanner.android.ui.push

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.notifications.InboxTarget

/** A push opens the inbox's pages, and the inbox itself when its destination is "notifications" (as iOS). */
class PushTargetTest {
    private fun destination(kind: String) = JsonObject(mapOf("kind" to JsonPrimitive(kind)))

    @Test fun theInboxKindOpensTheInbox() {
        assertEquals(InboxTarget.Open(Routes.NOTIFICATIONS), pushTarget(destination("notifications")))
    }

    @Test fun otherKindsFollowTheInboxTable() {
        assertEquals(InboxTarget.Tab("AnnualLeave"), pushTarget(destination("annualLeave")))
        assertEquals(null, pushTarget(null))
    }
}
