package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * Book labour's list and its one-operative clock page (RULEBOOK 1.146.0 §5, `lib/canonical/bookLabour.ts`; Android
 * proposals P214, P215, P216). Kotlin passes the inputs and reads the answers back; null is "the engine had no answer"
 * ("Couldn't load the rules — try again"), never a guess. iOS still builds these in Swift (`BookLabourFlowView`
 * `buildCandidates`, `BookLabourCandidate.roleChips`, `defaultOperativeDraft`); it has no wrapper of them yet.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.num(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.strings(): List<String>? = (this as? JsonArray)?.map { it.str() ?: return null }

/** A text field that may be null: [Answered] null for JSON null or no field, outer null for anything else. */
private fun JsonElement?.optionalStr(): Answered<String>? = when (this) {
    null, JsonNull -> Answered(null)
    else -> str()?.let { Answered(it) }
}

/**
 * One person Book labour lists (`bookLabourCandidates`' row).
 *
 * @property userId their `users` account (the list's key; a manager schedule booking is filed under it).
 * @property operativeRowId their Operatives row, null with none.
 * @property bookingOperativeId the `operativeId` a job booking is written under when [bookedAs] is "operative".
 * @property bookedAs "operative" (booked onto jobs through `bookings`) or "manager" (`managerSiteBookings`).
 * @property roleChips `personRoleChips`: "Operative", or "Manager" / "Admin", else "User".
 * @property tradeDisplay the trade shown beside the chips, null with none.
 * @property focused named on the warning Book labour was opened from (listed first).
 * @property leaveCover set when the person is listed for "Half-day unbooked".
 */
data class BookLabourRow(
    val userId: String,
    val personKey: String,
    val operativeRowId: String?,
    val bookingOperativeId: String,
    val bookedAs: String,
    val displayName: String,
    val roleChips: List<String>,
    val tradeDisplay: String?,
    val focused: Boolean,
    val leaveCover: BookLabourRowCover?,
)

/**
 * A "Half-day unbooked" listing: the leave half and the working half ("AM" / "PM"), the hours missing, the custom hours
 * to open on ([start] / [end], null when the rulebook gives none), the warning's [message] and the row's [line]
 * ("AM annual leave · book the PM 11:45–16:00").
 */
data class BookLabourRowCover(
    val leaveLabel: String,
    val workingLabel: String,
    val missingHours: Double?,
    val start: String?,
    val end: String?,
    val message: String,
    val line: String,
)

internal fun readBookLabourRow(element: JsonElement): BookLabourRow? {
    val o = element as? JsonObject ?: return null
    val cover = when (val c = o["leaveCover"]) {
        null, JsonNull -> null
        is JsonObject -> {
            val hours = when (val h = c["hours"]) {
                null, JsonNull -> null
                is JsonObject -> h
                else -> return null
            }
            BookLabourRowCover(
                leaveLabel = c["leaveLabel"].str() ?: return null,
                workingLabel = c["workingLabel"].str() ?: return null,
                missingHours = c["missingHours"].num(),
                start = hours?.let { it["start"].str() ?: return null },
                end = hours?.let { it["end"].str() ?: return null },
                message = c["message"].str() ?: return null,
                line = c["line"].str() ?: return null,
            )
        }
        else -> return null
    }
    return BookLabourRow(
        userId = o["userId"].str() ?: return null,
        personKey = o["personKey"].str() ?: return null,
        operativeRowId = (o["operativeRowId"].optionalStr() ?: return null).value,
        bookingOperativeId = o["bookingOperativeId"].str() ?: return null,
        bookedAs = o["bookedAs"].str() ?: return null,
        displayName = o["displayName"].str() ?: return null,
        roleChips = o["roleChips"].strings() ?: return null,
        tradeDisplay = (o["tradeDisplay"].optionalStr() ?: return null).value,
        focused = o["focused"].bool() ?: return null,
        leaveCover = cover,
    )
}

/**
 * `bookLabourCandidates(input)` (RULEBOOK 1.146.0 §5, P214 / P216): the people Book labour lists for the day, in its
 * order (the people named on the warning first, then by name) — the people with nothing booked
 * (`unbookedLabourRowsOnDay`) and the "Half-day unbooked" rows (`leaveCoverageRowsForDays`), each matched to their
 * bookable account (`bookLabourUserForRow`), in the viewer's warning scope. [input] is web's `BookLabourCandidatesInput`:
 * `{ dayKey, timeZone, users, operatives, bookings, managerSiteBookings, holidays, warningDetection, payrollPolicy,
 * payrollPolicyState, scope, userIdAliases, projects, focusedUserIds, bankHolidayDayKeys }` (bookings with their `date`
 * as ISO-8601 UTC). Web: `lib/book-labour/candidates.ts` `buildBookLabourCandidates`. iOS: none yet (Swift
 * `BookLabourFlowView.buildCandidates`). Null: no answer.
 */
suspend fun RulebookEngine.bookLabourCandidates(input: JsonObject): List<BookLabourRow>? =
    (call("bookLabourCandidates", args(input)).valueOrNull() as? JsonArray)?.map { readBookLabourRow(it) ?: return null }

/**
 * `warningScopeListsUnbookedLabour(scope)` (RULEBOOK 1.146.0 §5, P214): whether the viewer's warning scope
 * (`warningScopeFor`) lists unbooked labour — no scope or the whole company yes; a job scope only when it reads every
 * booking (`unbookedLabour`). When it does not, Book labour says the viewer can't see unbooked labour for the whole
 * company, never "Everyone is booked". Web: `bookLabourListPhase` `noAccess`. iOS:
 * `CanonicalBusinessEngine.warningScopeListsUnbookedLabour` (`BookLabourFlowView.viewerScopeListsUnbookedLabour`).
 */
suspend fun RulebookEngine.warningScopeListsUnbookedLabour(scope: JsonObject?): Boolean? =
    call("warningScopeListsUnbookedLabour", args(scope ?: JsonNull)).valueOrNull().bool()

/**
 * `personRoleChips(user)` (RULEBOOK 1.146.0 §5, P216): a person's chips — "Operative" alone, else "Manager" and / or
 * "Admin", else "User" (by `effectivePermissions`). `bookLabourCandidates` gives each row's already. iOS: Swift
 * `BookLabourCandidate.roleChips` (from the permission flags).
 */
suspend fun RulebookEngine.personRoleChips(user: JsonObject?): List<String>? =
    call("personRoleChips", args(user ?: JsonNull)).valueOrNull().strings()

/**
 * `bookLabourUserForRow(accounts, ids, aliases)` (RULEBOOK 1.146.0 §5, P214): the `users` account a warning row names by
 * one of [ids] — the id, a kept same-email id ([aliases], `rosterPeople`' `userIdAliases`) or a former id, without case —
 * giving way to the person's live signed-up account (`preferBookableAccount`). [Answered] null when none is named.
 * `bookLabourCandidates` uses it for every row. iOS: Swift `BookLabourFlowView.user(forUnbookedRowUserId:personKey:)`.
 * Outer null: no answer.
 */
suspend fun RulebookEngine.bookLabourUserForRow(accounts: List<JsonObject>, ids: List<String>, aliases: JsonObject?): Answered<JsonObject>? =
    when (val v = call("bookLabourUserForRow", args(JsonArray(accounts), JsonArray(ids.map(::JsonPrimitive)), aliases ?: JsonNull)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(v)
        else -> null
    }

/** One of the clock page's quick buttons: "Full day" with its times. */
data class BookLabourQuickSlot(val key: String, val label: String, val start: String, val end: String)

/**
 * `bookLabourOperativeDraft`' answer: the hours the one-operative clock page shows and saves.
 *
 * @property choice the booking's hours as saved (`timeSlot` CUSTOM_HOURS, `workStartTime`, `workEndTime`,
 *   `isBreakRemoved`, `otMultiplierOverride`).
 * @property quickSlots the quick buttons (none on a day with one slot only).
 * @property showBreakToggle the day takes an unpaid break off, so "No break on this booking" is offered.
 * @property hours `personDayHours`: Existing booked, New booking and Total booked, and the shortfall.
 */
data class BookLabourDraft(
    val choice: JsonObject,
    val start: String,
    val end: String,
    val isBreakRemoved: Boolean,
    val quickSlots: List<BookLabourQuickSlot>,
    val showBreakToggle: Boolean,
    val hours: PersonDayHours,
)

/**
 * `bookLabourOperativeDraft({ dayKey, personIds, bookings, leaveCoverHours?, draft?, policy, timeZone })` (RULEBOOK
 * 1.146.0 §5, P215): one operative booked onto a job. With no [draft] set it opens on the "Half-day unbooked" gap
 * (`leaveCoverHours`), else after the person's bookings that day (and a night shift from the day before), else the
 * day's custom hours prefill; with a draft (`{ start, end, isBreakRemoved, otMultiplierOverride? }`) it keeps it. It
 * gives the quick buttons, whether the break toggle shows and the hours lines. [input]'s `bookings` are
 * `{ personId, dayKey, status, timeSlot, workStartTime, workEndTime, … }`. Based on the iPhone
 * (`BookLabourFlowView.pickSlotOperativeView`, `defaultOperativeDraft`, Swift); web does not call it (owner question).
 * Null: no answer.
 */
suspend fun RulebookEngine.bookLabourOperativeDraft(input: JsonObject): BookLabourDraft? {
    val o = call("bookLabourOperativeDraft", args(input)).valueOrNull() as? JsonObject ?: return null
    val quick = (o["quickSlots"] as? JsonArray ?: return null).map { item ->
        val slot = item as? JsonObject ?: return null
        BookLabourQuickSlot(
            key = slot["key"].str() ?: return null,
            label = slot["label"].str() ?: return null,
            start = slot["start"].str() ?: return null,
            end = slot["end"].str() ?: return null,
        )
    }
    return BookLabourDraft(
        choice = o["choice"] as? JsonObject ?: return null,
        start = o["start"].str() ?: return null,
        end = o["end"].str() ?: return null,
        isBreakRemoved = o["isBreakRemoved"].bool() ?: return null,
        quickSlots = quick,
        showBreakToggle = o["showBreakToggle"].bool() ?: return null,
        hours = readPersonDayHours(o["hours"]) ?: return null,
    )
}
