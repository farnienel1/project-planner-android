package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

/** The reviewer's rules of rulebook 1.167.0 for a sheet that offers no correction and nothing to cancel: a test replaces what it is about. */
internal val cannedMakeChangesRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "timesheetMakeChangesAction" to { _ -> JsonNull },
    "timesheetMakeChangesHelp" to { _ -> JsonNull },
    "timesheetCorrectionOption" to { _ -> Json.parseToJsonElement("""{"action":null,"label":"Correct this timesheet","help":null,"hasButton":false}""") },
    "timesheetRevisionReviewerMayEditBookings" to { _ -> JsonPrimitive(false) },
    "timesheetReviewerCancelChangesOffered" to { _ -> JsonPrimitive(false) },
    "timesheetRevisionDraftState" to { _ -> Json.parseToJsonElement("""{"draft":false,"reviewerActs":false}""") },
    // `timesheetEntryDeclinedWaiting`: declined, then changed by the person.
    "timesheetEntryDeclinedWaiting" to { a ->
        val entry = a[0].jsonObject
        val revised = (entry["managerRevisedAmount"] as? JsonPrimitive)?.doubleOrNull
        JsonPrimitive(revised == 0.0 && entry["managerDecision"].let { it == null || it == JsonPrimitive("pending") })
    },
    "TIMESHEET_ENTRY_DECLINED_WAITING_LABEL" to { _ -> JsonPrimitive("Declined, changed since, waiting for review") },
    "TIMESHEET_MAKE_CHANGES_ACTIVE_NOTE" to { _ -> JsonPrimitive("Making changes: use the cog or the cross.") },
    "TIMESHEET_MAKE_CHANGES_CANCEL_LABEL" to { _ -> JsonPrimitive("Stop making changes") },
    "TIMESHEET_REVISION_REVIEWER_EDIT_NOTE" to { _ -> JsonPrimitive("You can change this revision's bookings.") },
    "TIMESHEET_REVIEWER_CANCEL_CHANGES_LABEL" to { _ -> JsonPrimitive("Cancel changes") },
)
