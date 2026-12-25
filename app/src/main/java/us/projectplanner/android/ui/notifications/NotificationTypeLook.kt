package us.projectplanner.android.ui.notifications

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.EventNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Update
import androidx.compose.ui.graphics.vector.ImageVector
import us.projectplanner.android.ui.theme.PPFamily

/**
 * The inbox row's icon tile per stored `type`, after iOS `NotificationRowView.iconForType` / `familyForType` (Material
 * symbols stand in for SF Symbols). Drawing only.
 */
internal fun notificationLook(type: String): Pair<ImageVector, PPFamily> = when (type) {
    "booking_created", "booked_onto_job" -> Icons.Rounded.EventAvailable to PPFamily.Plan
    "booking_cancelled" -> Icons.Rounded.EventBusy to PPFamily.Plan
    "operative_created", "manager_created", "client_created" -> Icons.Rounded.PersonAdd to PPFamily.People
    "operative_deleted", "job_manager_removed" -> Icons.Rounded.PersonRemove to PPFamily.People
    "annual_leave_adjusted" -> Icons.Rounded.WbSunny to PPFamily.People
    "project_created" -> Icons.Rounded.Folder to PPFamily.Sites
    "small_works_created" -> Icons.Rounded.Handyman to PPFamily.Trade
    "booking_clash" -> Icons.Rounded.Warning to PPFamily.Alert
    "warning_removed" -> Icons.Rounded.Cancel to PPFamily.Trade
    "task_completed" -> Icons.Rounded.CheckCircle to PPFamily.Sites
    "task_created" -> Icons.AutoMirrored.Rounded.Assignment to PPFamily.Plan
    "deadline_assigned", "deadline_reminder", "deadline_due" -> Icons.Rounded.EventNote to PPFamily.Trade
    "qualification_expiry" -> Icons.Rounded.Verified to PPFamily.Trade
    "material_order_cut_off" -> Icons.Rounded.Inventory2 to PPFamily.Trade
    "material_added", "material_order_placed", "material_order_created" -> Icons.Rounded.Inventory2 to PPFamily.Sites
    "toolbox_talk_issued", "hs_toolbox_reminder" -> Icons.AutoMirrored.Rounded.Assignment to PPFamily.Plan
    "idea_status", "idea_shipped", "idea_comment", "idea_merged" -> Icons.Rounded.Lightbulb to PPFamily.Sites
    "holiday_request_submitted" -> Icons.Rounded.WbSunny to PPFamily.Trade
    "holiday_request_approved", "holiday_booked_for_you" -> Icons.Rounded.WbSunny to PPFamily.Sites
    "holiday_request_declined", "holiday_cancelled_by_manager" -> Icons.Rounded.Cancel to PPFamily.Alert
    "timesheet_pending_manager_signoff", "timesheet_signoff_reminder" -> Icons.Rounded.Draw to PPFamily.Trade
    "timesheet_signed_by_manager" -> Icons.Rounded.Verified to PPFamily.Sites
    "timesheet_bookings_changed" -> Icons.Rounded.Warning to PPFamily.Trade
    "timesheet_revision_to_sign" -> Icons.Rounded.Upload to PPFamily.Trade
    "line_manager_peer_update" -> Icons.Rounded.Groups to PPFamily.People
    "variation_added", "variation_from_tracker", "variation_numbers_updated", "variation", "variation_renumbered" -> Icons.Rounded.LibraryAdd to PPFamily.Trade
    "timesheet_submission_reminder" -> Icons.Rounded.AccessTime to PPFamily.Trade
    "overtime_request_submitted", "overtime_request_reviewed" -> Icons.Rounded.AccessTime to PPFamily.Trade
    "booking_hours_changed_by_owner" -> Icons.Rounded.Update to PPFamily.Trade
    else -> Icons.Rounded.Notifications to PPFamily.Plan
}
