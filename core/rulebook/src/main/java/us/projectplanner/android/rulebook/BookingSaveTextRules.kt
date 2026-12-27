package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * The words around saving a booking (RULEBOOK §37, 1.125.0, Android P186–P189 b; web lib/canonical/bookingSaveText.ts):
 * the orange double-booking row (`bookingClashRowText`, `bookingClashPlaceText`, `bookingClashTimeText`,
 * `BOOKING_ALREADY_BOOKED_LABEL`, `BOOKING_CLASH_*`), what the screen says once a save has finished
 * (`bookingSaveOutcome`, `BOOKING_CONFIRMED_*`, `BOOKING_*_MESSAGE`), the one "Pending sync" sentence
 * (`PENDING_SYNC_MESSAGE`) and why a save was refused (`BOOKING_REPLACE_*_MESSAGE`,
 * `BOOKING_ORGANIZATION_CHANGED_MESSAGE`, `BOOKING_PERSON_UNRESOLVED_MESSAGE`).
 *
 * iOS twins: none yet. iOS hand-off v1.125.0 replaces `ScheduleBookingConflictSupport.conflictDetail`,
 * `ScheduleBookingSaveOutcome` (`decide`, titles, `clearsSelection`, `closesScreen`, `forEdit`),
 * `BookingStore.pendingSyncMessage`, `BookingReplaceMessages`, `BookingStore.organizationChangedMessage` and
 * `BookingPersonResolution.unresolvedMessage` with these exports.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

// MARK: - The double-booking row (P186)

/** `bookingClashRowText`' answer: a line per existing booking (at most `BOOKING_CLASH_LINES_MAX`) and the whole row. */
data class BookingClashRow(val lines: List<String>, val detail: String)

/**
 * `bookingClashRowText({ bookings, day })` (1.125.0, P186): "Already booked · 07:30–16:00 · C123 Station Rd".
 * [bookings] are the existing bookings the row overlaps (`BookingClashRowBooking`: `dayKey`, `timeSlot`,
 * `workStartTime`, `workEndTime`, `isBreakRemoved`, `locationType`, `customLocationName`, `job { jobNumber, siteName }`
 * when the job is loaded); [day] the working-hours state, for an AM or PM's clock range. Null without an answer.
 */
suspend fun RulebookEngine.bookingClashRowText(bookings: List<JsonObject>, day: JsonElement?): BookingClashRow? {
    val o = call(
        "bookingClashRowText",
        args(JsonObject(mapOf("bookings" to JsonArray(bookings), "day" to (day ?: JsonNull)))),
    ).valueOrNull() as? JsonObject ?: return null
    return BookingClashRow(
        lines = (o["lines"] as? JsonArray ?: return null).map { it.str() ?: return null },
        detail = o["detail"].str() ?: return null,
    )
}

/** `bookingClashPlaceText(booking)` (1.125.0): where an existing booking is ("C123 Station Rd", "Office", "Another job"). */
suspend fun RulebookEngine.bookingClashPlaceText(booking: JsonObject): String? =
    call("bookingClashPlaceText", args(booking)).valueOrNull().str()

/** `bookingClashTimeText(booking, day)` (1.125.0): when an existing booking is ("07:30–16:00", "Full day"). */
suspend fun RulebookEngine.bookingClashTimeText(booking: JsonObject, day: JsonElement?): String? =
    call("bookingClashTimeText", args(booking, day ?: JsonNull)).valueOrNull().str()

/** `BOOKING_ALREADY_BOOKED_LABEL` ("Already booked"): the orange row's first words and its legend. */
suspend fun RulebookEngine.bookingAlreadyBookedLabel(): String? = textConstant("BOOKING_ALREADY_BOOKED_LABEL")

/** `BOOKING_CLASH_OTHER_JOB_LABEL` ("Another job"). */
suspend fun RulebookEngine.bookingClashOtherJobLabel(): String? = textConstant("BOOKING_CLASH_OTHER_JOB_LABEL")

/** `BOOKING_CLASH_OVERLAP_TEXT` ("overlaps another booking that day"). */
suspend fun RulebookEngine.bookingClashOverlapText(): String? = textConstant("BOOKING_CLASH_OVERLAP_TEXT")

/** `BOOKING_CLASH_LINES_MAX` (3): at most this many existing bookings on one row. */
suspend fun RulebookEngine.bookingClashLinesMax(): Int? =
    (constant("BOOKING_CLASH_LINES_MAX").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()

// MARK: - What the screen says once a save has finished (P187)

/** A booking's own result as `bookingSaveOutcome` takes it (`BookingSaveResultInput.status`). Names only. */
object BookingSaveResultStatus {
    const val SAVED = "saved"
    const val QUEUED = "queued"
    const val REFUSED = "refused"
    const val ALREADY_SAVING = "alreadySaving"
}

/**
 * One booking's own result: [status] one of [BookingSaveResultStatus], [message] its own words, if any. [label] (1.200.0): whose
 * booking it is as the screen names it ("Ann Admin", with several days "Ann Admin — Mon 17 Nov"); null for one person on one day.
 */
data class BookingSaveResultInput(val status: String, val message: String? = null, val label: String? = null)

/**
 * `bookingSaveOutcome`' answer (`BookingSaveOutcome`, 1.125.0 P187).
 *
 * @property kind `confirmed`, `pendingSync`, `savedWithProblem`, `notSaved` or `nothingToSave`.
 * @property clearsSelection the screen's choices are cleared (kept for `notSaved` and, 1.200.0, a new booking's `savedWithProblem`).
 * @property closesScreen OK on the message closes the screen.
 */
data class BookingSaveOutcomeText(
    val kind: String,
    val title: String,
    val message: String,
    val clearsSelection: Boolean,
    val closesScreen: Boolean,
) {
    companion object {
        const val CONFIRMED = "confirmed"
        const val PENDING_SYNC = "pendingSync"
        const val SAVED_WITH_PROBLEM = "savedWithProblem"
        const val NOT_SAVED = "notSaved"
        const val NOTHING_TO_SAVE = "nothingToSave"
    }
}

internal fun readBookingSaveOutcome(answer: JsonElement?): Answered<BookingSaveOutcomeText>? = when (answer) {
    null -> null
    JsonNull -> Answered(null)
    is JsonObject -> BookingSaveOutcomeText(
        kind = answer["kind"].str() ?: return null,
        title = answer["title"].str() ?: return null,
        message = answer["message"].str() ?: return null,
        clearsSelection = answer["clearsSelection"].bool() ?: return null,
        closesScreen = answer["closesScreen"].bool() ?: return null,
    ).let { Answered(it) }
    else -> null
}

/**
 * `bookingSaveOutcome({ results, everyClashingDayDropped, edit })` (1.125.0, P187): what the screen says once a save
 * has finished, from each booking's own result; with their labels it names who was refused and who is saved
 * (`partialSaveMessage`, 1.200.0). [everyClashingDayDropped] is the plan's field; [edit] changing one booking. A null
 * value: the only results were `alreadySaving` (the running save reports itself). Outer null: no answer.
 */
suspend fun RulebookEngine.bookingSaveOutcome(
    results: List<BookingSaveResultInput>,
    everyClashingDayDropped: Boolean,
    edit: Boolean = false,
): Answered<BookingSaveOutcomeText>? {
    val list = JsonArray(results.map { r ->
        JsonObject(buildMap {
            put("status", JsonPrimitive(r.status))
            r.message?.let { put("message", JsonPrimitive(it)) }
            r.label?.let { put("label", JsonPrimitive(it)) }
        })
    })
    val input = JsonObject(mapOf(
        "results" to list,
        "everyClashingDayDropped" to JsonPrimitive(everyClashingDayDropped),
        "edit" to JsonPrimitive(edit),
    ))
    return readBookingSaveOutcome(call("bookingSaveOutcome", args(input)).valueOrNull())
}

/** `BOOKING_CONFIRMED_TITLE` ("Booking Confirmed"). */
suspend fun RulebookEngine.bookingConfirmedTitle(): String? = textConstant("BOOKING_CONFIRMED_TITLE")

/** `BOOKING_CONFIRMED_MESSAGE` ("Operatives have been successfully booked."). */
suspend fun RulebookEngine.bookingConfirmedMessage(): String? = textConstant("BOOKING_CONFIRMED_MESSAGE")

/** `BOOKING_NOTHING_TO_SAVE_MESSAGE`. */
suspend fun RulebookEngine.bookingNothingToSaveMessage(): String? = textConstant("BOOKING_NOTHING_TO_SAVE_MESSAGE")

/** `BOOKING_ALL_DROPPED_MESSAGE`. */
suspend fun RulebookEngine.bookingAllDroppedMessage(): String? = textConstant("BOOKING_ALL_DROPPED_MESSAGE")

/** `BOOKING_NOT_SAVED_MESSAGE` ("This booking could not be saved."). */
suspend fun RulebookEngine.bookingNotSavedMessage(): String? = textConstant("BOOKING_NOT_SAVED_MESSAGE")

/** `BOOKING_EDIT_SAVED_MESSAGE` ("Booking saved."). */
suspend fun RulebookEngine.bookingEditSavedMessage(): String? = textConstant("BOOKING_EDIT_SAVED_MESSAGE")

// MARK: - Pending sync (P188) and why a save was refused (P189 b)

/** `PENDING_SYNC_MESSAGE` (1.125.0, P188): a save made offline, or one the server has not answered. iOS: `BookingStore.pendingSyncMessage`. */
suspend fun RulebookEngine.pendingSyncMessage(): String? = textConstant("PENDING_SYNC_MESSAGE")

/**
 * The online Replace's refusals and a save's own refusals (1.125.0, P189 b), read in one go; a Replace its transaction
 * stops has its words from `onlineReplaceDecision`, one the server refuses from [onlineReplaceFailureMessage]. iOS: `BookingReplaceMessages`
 * (Rulebook+BookingReplace.swift), `BookingStore.organizationChangedMessage`, `BookingPersonResolution.unresolvedMessage`.
 */
data class BookingRefusalWords(
    /** `BOOKING_REPLACE_NOT_SAVED_MESSAGE`. */
    val replaceNotSaved: String,
    /** `BOOKING_REPLACE_NOT_SHOWN_MESSAGE`. */
    val replaceNotShown: String,
    /** `BOOKING_ORGANIZATION_CHANGED_MESSAGE`. */
    val organizationChanged: String,
    /** `BOOKING_PERSON_UNRESOLVED_MESSAGE`. */
    val personUnresolved: String,
)

/**
 * `onlineReplaceFailureMessage({ code, mayWrite, changesBookings })` (1.187.0, #152): what an online Replace that was not saved
 * says. [code] is the server's (null: no answer in time). [mayWrite] is `canWriteBooking` asked again after a refusal and
 * [changesBookings] whether the account's role changes bookings at all ([isStaffAccount]); both null when that cannot be
 * asked. iOS: `CanonicalBusinessEngine.onlineReplaceFailureMessage`.
 */
suspend fun RulebookEngine.onlineReplaceFailureMessage(code: String?, mayWrite: Boolean? = null, changesBookings: Boolean? = null): String? =
    call("onlineReplaceFailureMessage", args(JsonObject(buildMap {
        if (code != null) put("code", JsonPrimitive(code))
        if (mayWrite != null) put("mayWrite", JsonPrimitive(mayWrite))
        if (changesBookings != null) put("changesBookings", JsonPrimitive(changesBookings))
    }))).valueOrNull().str()

/**
 * `isStaffAccount(role)` (§16): a Super Admin, admin or manager who is not in operative mode, the accounts that change bookings.
 * [role]: a `StaffAccountRole` ([staffAccountRoleOf]), as a `JobAccessViewer` holds it. Null when the engine had no answer. iOS:
 * `CanonicalBusinessEngine.isStaffAccount`.
 */
suspend fun RulebookEngine.isStaffAccount(role: JsonElement?): Boolean? = call("isStaffAccount", args(role ?: JsonNull)).valueOrNull().bool()

/**
 * Why [viewer] may not change a booking (`canWriteBooking` said no): `BOOKING_JOB_NOT_MANAGED_MESSAGE` to an account that
 * changes bookings ([isStaffAccount]), else `BOOKING_ADMINS_AND_MANAGERS_ONLY_MESSAGE` (1.187.0, #152); null when either has no answer. iOS: `JobAccessContext.bookingWriteRefusal`.
 */
suspend fun RulebookEngine.bookingNotAllowedMessage(viewer: JsonObject): String? =
    isStaffAccount(viewer["role"])?.let { textConstant(if (it) "BOOKING_JOB_NOT_MANAGED_MESSAGE" else "BOOKING_ADMINS_AND_MANAGERS_ONLY_MESSAGE") }

/** The words of [BookingRefusalWords]; null when any is missing. */
suspend fun RulebookEngine.bookingRefusalWords(): BookingRefusalWords? {
    val names = listOf(
        "BOOKING_REPLACE_NOT_SAVED_MESSAGE", "BOOKING_REPLACE_NOT_SHOWN_MESSAGE",
        "BOOKING_ORGANIZATION_CHANGED_MESSAGE", "BOOKING_PERSON_UNRESOLVED_MESSAGE",
    )
    val words = batch(names.map { RuleCall(it, JsonArray(emptyList()), constant = true) }).map { it.valueOrNull().str() ?: return null }
    return BookingRefusalWords(words[0], words[1], words[2], words[3])
}
