package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.OvertimeRateChoice
import us.projectplanner.android.rulebook.BookingCollection

/**
 * Edit booking's routing, with no rulebook call (JVM-tested): which fields go to [us.projectplanner.android.data.BookingEditor]
 * as `next`, and which message a result shows. Every value placed in `next` is one the screen already holds (a slot word
 * the rulebook gave, the times on the wheels, the break switch). The only thing decided here is "what changed since the
 * editor opened" (RULEBOOK §1 "Never re-save what you didn't change"): a field the person did not touch is never sent.
 *
 * Not decided here (known issue #58, proposal P74): iOS's Swift-only slot rules (`slotOffered`, a newly picked AM / PM
 * writing `isBreakRemoved = false`, a chipless slot keeping its word). Android offers exactly `allowedTimeSlotsOnDay`'s
 * slots plus Custom and sends the break only when the switch moved.
 *
 * iOS: `DailyOverviewView.saveOperativeBookingEdit` / `saveManagerBookingEdit` and `ScheduleBookingEditSave` build the
 * whole changed booking and the store writes only the fields that differ (`BookingWritePatch`).
 */
object BookingEditRouting {
    /** The slot kinds `namedSlotKind` answers that Edit booking can show as chips (iOS `RulebookBookingSlot`). */
    const val FULL_DAY = "FULL_DAY"
    const val AM = "AM"
    const val PM = "PM"
    const val CUSTOM = "CUSTOM"

    /** The chip order (iOS `slotChoiceItems`: AM, PM, Full day, then Custom). Display order only. */
    val CHIP_ORDER = listOf(AM, PM, FULL_DAY)

    /** The booking as stored, as its document reader gives it. */
    data class Stored(
        /** `namedSlotKind(timeSlot)`. */
        val slotKind: String,
        val timeSlot: String?,
        val start: String?,
        val end: String?,
        val breakRemoved: Boolean,
        val rate: Double?,
    )

    /** What the editor showed when it opened: the selected chip, the wheels ("HH:mm") and the break switch. */
    data class Opened(val slot: String, val start: String, val end: String, val breakRemoved: Boolean)

    /**
     * `next` for a save: only what changed since the editor [opened].
     * - A different named slot: its word ([slotWord], the collection's own from `BOOKING_TIME_SLOTS` /
     *   `MANAGER_TIME_SLOTS`), and the stored clock times cleared.
     * - Custom with the slot or a wheel moved: the custom word and the times, each only where it differs from [stored]
     *   (the builder writes the slot group together).
     * - Untouched slot and wheels: no `timeSlot`, `workStartTime` or `workEndTime` at all.
     * - `isBreakRemoved` only when the switch moved.
     */
    fun next(
        stored: Stored,
        opened: Opened,
        slot: String,
        start: String,
        end: String,
        breakRemoved: Boolean,
        slotWord: String,
    ): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        if (slot != CUSTOM) {
            if (slot != opened.slot) {
                out["timeSlot"] = JsonPrimitive(slotWord)
                if (stored.start != null) out["workStartTime"] = JsonNull
                if (stored.end != null) out["workEndTime"] = JsonNull
            }
        } else if (slot != opened.slot || start != opened.start || end != opened.end) {
            if (stored.timeSlot != slotWord) out["timeSlot"] = JsonPrimitive(slotWord)
            if (stored.start != start) out["workStartTime"] = JsonPrimitive(start)
            if (stored.end != end) out["workEndTime"] = JsonPrimitive(end)
        }
        if (breakRemoved != opened.breakRemoved) out["isBreakRemoved"] = JsonPrimitive(breakRemoved)
        return JsonObject(out)
    }

    /**
     * The slot or times change with this save (iOS: `updated.timeSlot != booking.timeSlot || updated.workStartTime !=
     * booking.workStartTime || updated.workEndTime != booking.workEndTime`). [next] holds only what changed ([next]), so
     * a slot field in it is a change.
     */
    fun timesChanged(next: JsonObject): Boolean = SLOT_FIELDS.any { it in next }

    /**
     * Whether Save asks the leave clash gate first (known issue #56): a labour or manager schedule booking whose slot or
     * times change, as iOS's five edit saves do. A subcontractor booking never (iOS `SubcontractorBookingEditSheet` has
     * no gate).
     */
    fun leaveGateRuns(collection: String, next: JsonObject): Boolean =
        (collection == BookingCollection.LABOUR || collection == BookingCollection.MANAGER_SCHEDULE) && timesChanged(next)

    private val SLOT_FIELDS = listOf("timeSlot", "workStartTime", "workEndTime")

    /**
     * The rate to pass from `overtimeMultiplierMoveFields`' answer (iOS `savedOtMultiplierOverride`): `{}` keeps the
     * stored rate (null: pass none); `{ otMultiplierOverride: n }` sets it; `{ otMultiplierOverride: null }` is the
     * organisation's rate. Null too when the answer is not one of those (nothing is rewritten on an unreadable answer).
     */
    fun rateToSave(moveFields: JsonObject): OvertimeRateChoice? {
        val value = moveFields["otMultiplierOverride"] ?: return null
        if (value is JsonNull) return OvertimeRateChoice(null)
        val number = (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
        return OvertimeRateChoice(number)
    }

    /**
     * What a finished save or delete comes to on Daily Overview, My Schedule and the job grid. Owner decision 14 Dec
     * (Q23, match the iPhone): a [Outcome.Message] is the outcome's kind only; iOS plays its sound and haptic and shows no
     * message (`Feedback.play`, `DailyOverviewView.swift:1292`, `MyScheduleView.swift:1929`), and so does Android (the
     * feedback is played by the save itself, `withFeedback`). Only [shows] says which message still shows.
     */
    sealed interface Outcome {
        /** Nothing to show (nothing changed). */
        data object Silent : Outcome

        /** A short message: one of the fixed texts, or the result's own text. */
        data class Message(val kind: MessageKind, val text: String? = null) : Outcome

        /** iOS's alert "Booking not deleted" with the result's text, or "This booking could not be deleted.". */
        data class NotDeleted(val text: String?) : Outcome

        /**
         * iOS's global alert "Booking deleted" carrying `bookingDeleteSignedTimesheetWarning` (OfflineStatusBanner.swift),
         * after a delete on Daily Overview, My Schedule or the job grid ([BookingDeleteWarning]).
         */
        data class DeletedWithWarning(val warning: String) : Outcome
    }

    /** One notice to show once (a new [id] each time, so two identical messages both show). */
    data class Notice(val id: Long, val outcome: Outcome)

    enum class MessageKind { SAVED, PENDING_SYNC, DELETED, TEXT, NOT_ALLOWED, UNREADABLE, RULES_UNAVAILABLE, NOT_SAVED }

    /**
     * Whether a message is shown (as a short snackbar): only "Couldn't load the rules — try again" when the rulebook gave
     * no answer (AGENTS.md rule 3: the screen says so, never a guess). iOS has no such state and plays the refusal only;
     * that difference is an owner question (known issue #136). Every other message is the sound and haptic alone.
     */
    fun shows(message: Outcome.Message): Boolean = message.kind == MessageKind.RULES_UNAVAILABLE

    /** A delete's outcome with the signed-timesheet warning (shown as the "Booking deleted" alert when there is one). */
    fun withDeleteWarning(outcome: Outcome, warning: String?): Outcome =
        if (warning != null && outcome is Outcome.Message && outcome.kind in setOf(MessageKind.DELETED, MessageKind.PENDING_SYNC)) {
            Outcome.DeletedWithWarning(warning)
        } else outcome

    /** A save's outcome (iOS: feedback only; the message is not shown, [shows]). */
    fun saveOutcome(result: BookingEditResult): Outcome = when (result) {
        BookingEditResult.Confirmed -> Outcome.Message(MessageKind.SAVED)
        BookingEditResult.PendingSync, BookingEditResult.Queued -> Outcome.Message(MessageKind.PENDING_SYNC)
        BookingEditResult.NothingToSave -> Outcome.Silent
        // Not reached for an edit (a delete's answer); nothing was sent.
        BookingEditResult.DroppedLocal -> Outcome.Message(MessageKind.SAVED)
        else -> failure(result)
    }

    /**
     * A delete's outcome. iOS alerts "Booking not deleted" for a refused labour delete made from Edit booking
     * (`deleteBookingReportingRefusal`: `DailyOverviewView.swift:1076`, `MyScheduleView.swift:844`,
     * `ProjectDetailView.swift:1997`): [labour] and [reportsRefusal]. A manager schedule delete, and My Schedule's row
     * trash (`deleteBooking`, `MyScheduleView.swift:1928`, :1967), are feedback only, so a message (not shown, [shows]).
     */
    fun deleteOutcome(result: BookingEditResult, labour: Boolean, reportsRefusal: Boolean = true): Outcome = when (result) {
        BookingEditResult.Confirmed, BookingEditResult.DroppedLocal -> Outcome.Message(MessageKind.DELETED)
        BookingEditResult.PendingSync, BookingEditResult.Queued -> Outcome.Message(MessageKind.PENDING_SYNC)
        BookingEditResult.NothingToSave -> Outcome.Silent
        // No rulebook answer: "Couldn't load the rules — try again", never a guess (nothing was deleted).
        BookingEditResult.RulesUnavailable -> Outcome.Message(MessageKind.RULES_UNAVAILABLE)
        else -> if (labour && reportsRefusal) Outcome.NotDeleted(failureText(result)) else failure(result)
    }

    private fun failure(result: BookingEditResult): Outcome = failureText(result)?.let { Outcome.Message(MessageKind.TEXT, it) }
        ?: Outcome.Message(
            when (result) {
                BookingEditResult.NotAllowed -> MessageKind.NOT_ALLOWED
                BookingEditResult.Unreadable -> MessageKind.UNREADABLE
                BookingEditResult.RulesUnavailable -> MessageKind.RULES_UNAVAILABLE
                else -> MessageKind.NOT_SAVED
            },
        )

    /** The result's own text, when it has one (the rulebook's or Firestore's). */
    private fun failureText(result: BookingEditResult): String? = when (result) {
        is BookingEditResult.Invalid -> result.message
        is BookingEditResult.OnlineOnly -> result.message
        is BookingEditResult.WaitsForUpdate -> result.message
        is BookingEditResult.Refused -> result.message
        is BookingEditResult.Failed -> result.message.takeIf { it.isNotBlank() }
        else -> null
    }
}
