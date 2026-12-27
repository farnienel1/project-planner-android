package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * The rules Book labour (slice S7; iOS `BookLabourFlowView`) asks that no other wrapper asked yet. Each names its iOS
 * twin. Kotlin passes the input and reads the answer back; null is "the engine had no answer" ("Couldn't load the rules
 * — try again"), never a guess.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/**
 * `canBookOtherLocationsFor(viewer, personUserIds)` (RULEBOOK 1.32.0 §2): whether the viewer may book every one of
 * [userIds] at a place that is not a job (Office, Working from home, Site survey, a custom item). Admins anyone, a
 * manager only themself, operatives never; an empty list is false. iOS:
 * `CanonicalBusinessEngine.canBookOtherLocationsFor(_:personUserIds:)` (`Rulebook+BookingOvertimeRate.swift` :56),
 * called by `BookLabourFlowView.viewerMayBookOtherLocations`.
 */
suspend fun RulebookEngine.canBookOtherLocationsFor(viewer: JsonObject, userIds: List<String>): Boolean? =
    (call("canBookOtherLocationsFor", args(viewer, JsonArray(userIds.map(::JsonPrimitive)))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull

/**
 * `bookableJobs(jobs, viewer, context)` (RULEBOOK 1.21.1 §21): the jobs the viewer may book a person onto — jobs they see
 * (`visibleJobs`), not inactive, whose booking they may write (`canWriteBooking` for `context.bookingCollection`). The
 * job's dates are never checked. [context] is the works lists' `WorksListContext` (managers, operatives, bookings,
 * managerSiteBookings, tasks, deadlineJobIds) plus `bookingCollection`. iOS: `CanonicalBusinessEngine.bookableJobs`
 * (`Rulebook+WorksLists.swift` :131) through `WorkAccess.bookableWorks` (`BookLabourFlowView.liveProjects`).
 */
suspend fun RulebookEngine.bookableJobs(jobs: List<JsonObject>, viewer: JsonObject, context: JsonObject): List<JsonObject>? =
    call("bookableJobs", args(JsonArray(jobs), viewer, context)).valueOrNull().objects()

/**
 * `leaveCoverBookingWindow(row, day)` (RULEBOOK 1.60.0 §5): the custom hours Book labour opens on for a "Half-day
 * unbooked" row — the first uncovered stretch of the working half, `{ start, end, startMinutes, endMinutes }` ("HH:mm").
 * [day] is the working-hours state the row was made under (`payrollPolicyState`, or the policy). `Answered(null)` for a
 * row with nothing uncovered. iOS: `CanonicalBusinessEngine.leaveCoverBookingWindow` (`Rulebook+MultiPersonBooking.swift`
 * :42), read into `BookLabourCandidate.leaveCover` (`gapStart`, `gapEnd`).
 */
suspend fun RulebookEngine.leaveCoverBookingWindow(row: JsonObject, day: JsonElement): Answered<JsonObject>? =
    when (val value = call("leaveCoverBookingWindow", args(row, day)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(value)
        else -> null
    }

/**
 * `projectLocalityText(job)` (jobLocation.ts): a job's second line in a list — the town and the postcode as shown
 * (`formatPostcodeForDisplay`), else the address with its postcodes tidied, else a space. iOS words the same line in
 * Swift (`BookLabourFlowView.projectLocalitySubtitle`, `UKPostcodeText.display`); the rulebook's is used here.
 */
suspend fun RulebookEngine.projectLocalityText(job: JsonObject): String? =
    (call("projectLocalityText", args(job)).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/** [projectLocalityText] of each of [jobs], in order and in trips ([batchInTrips]): null for a job that had no answer, the others keep theirs. */
suspend fun RulebookEngine.projectLocalityTexts(jobs: List<JsonObject>): List<String?> =
    batchInTrips(jobs.map { RuleCall("projectLocalityText", args(it)) }).map { answer -> (answer.valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content }
