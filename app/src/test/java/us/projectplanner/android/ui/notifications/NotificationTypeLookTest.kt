package us.projectplanner.android.ui.notifications

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Notifications
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import us.projectplanner.android.ui.theme.PPFamily

/** The icon tiles of the inbox ([notificationLook]) against the iPhone's `NotificationRowView.iconForType` / `familyForType`. */
class NotificationTypeLookTest {
    /** Every type iOS `AppNotification.NotificationType` gives a picture of its own; the bell is for `push_test` and an unknown type. */
    private val pictured = listOf(
        "booking_created", "booking_cancelled", "operative_created", "operative_deleted", "job_manager_removed", "annual_leave_adjusted",
        "manager_created", "client_created", "project_created", "small_works_created", "booking_clash", "warning_removed", "task_completed",
        "task_created", "holiday_request_submitted", "holiday_request_approved", "holiday_request_declined", "holiday_cancelled_by_manager",
        "holiday_booked_for_you", "timesheet_pending_manager_signoff", "timesheet_signed_by_manager", "timesheet_bookings_changed",
        "timesheet_revision_to_sign", "timesheet_signoff_reminder", "line_manager_peer_update", "material_added", "material_order_placed",
        "toolbox_talk_issued", "deadline_assigned", "deadline_reminder", "deadline_due", "qualification_expiry", "material_order_cut_off",
        "variation_added", "variation_from_tracker", "variation_numbers_updated", "timesheet_submission_reminder", "hs_toolbox_reminder",
        "idea_status", "idea_shipped", "idea_comment", "idea_merged", "variation", "variation_renumbered", "booked_onto_job",
        "material_order_created", "overtime_request_submitted", "overtime_request_reviewed", "booking_hours_changed_by_owner",
    )

    @Test fun everyTypeTheIphonePicturesHasItsOwnPicture() {
        for (type in pictured) assertNotEquals(type, Icons.Rounded.Notifications, notificationLook(type).first)
        for (type in listOf("push_test", "something_new")) assertEquals(type, Icons.Rounded.Notifications to PPFamily.Plan, notificationLook(type))
    }

    /** iOS `calendar.badge.minus`, in the colour of the other bookings. */
    @Test fun aCancelledBookingIsACalendarNotTheBell() =
        assertEquals(Icons.Rounded.EventBusy to PPFamily.Plan, notificationLook("booking_cancelled"))

    /** iOS `shippingbox.fill`: a box, never a lorry. */
    @Test fun materialsAreABox() {
        for (type in listOf("material_added", "material_order_placed", "material_order_created")) {
            assertEquals(type, Icons.Rounded.Inventory2 to PPFamily.Sites, notificationLook(type))
        }
    }
}
