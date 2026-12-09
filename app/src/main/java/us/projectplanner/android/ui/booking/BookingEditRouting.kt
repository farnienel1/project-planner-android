package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.OvertimeRateChoice

/**
 * Edit booking's routing, with no rulebook call (JVM-tested): which fields go to [us.projectplanner.android.data.BookingEditor]
 * as `next`, and which message a result shows. Every value placed in `next` is one the screen already holds (a slot word
 * the rulebook gave, the times on the wheels, the break switch); nothing is worked out here.
 *
 * iOS: `DailyOverviewView.saveOperativeBookingEdit` / `saveManagerBookingEdit` and `ScheduleBookingEditSave` build the
 * whole changed booking and the store writes only the fields that differ (`BookingWritePatch`); Android passes only
 * the changed fields (RULEBOOK §1 "Never re-save what you didn't change").
 */
object BookingEditRouting {
    /** The slot kinds `namedSlotKind` answers that Edit booking offers as chips (iOS `RulebookBookingSlot`). */
    const val FULL_DAY = "FULL_DAY"
    const val AM = "AM"
    const val PM = "PM"
    const val CUSTOM = "CUSTOM"

    /** The chip order (iOS `slotChoiceItems`: AM, PM, Full day, then Custom). */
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

    /**
     * The `isBreakRemoved` a named slot saves (iOS `validateAndSave`): Full day keeps the switch; a newly chosen AM / PM
     * writes false; the stored AM / PM keeps its stored value.
     */
    fun namedSlotBreakRemoved(stored: Stored, slotKind: String, breakOn: Boolean): Boolean = when (slotKind) {
        FULL_DAY -> !breakOn
        else -> if (slotKind == stored.slotKind) stored.breakRemoved else false
    }

    /**
     * `next` for a named slot (iOS `labourNamedSlot` / `managerSiteNamedSlot`): a different slot is written with no clock
     * times; the stored slot keeps its stored times. [slotWord] is the collection's own word for [slotKind]
     * (`BOOKING_TIME_SLOTS` / `MANAGER_TIME_SLOTS`).
     */
    fun namedSlotNext(stored: Stored, slotKind: String, slotWord: String, breakRemoved: Boolean): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        if (slotKind != stored.slotKind) {
            out["timeSlot"] = JsonPrimitive(slotWord)
            if (stored.start != null) out["workStartTime"] = JsonNull
            if (stored.end != null) out["workEndTime"] = JsonNull
        }
        if (breakRemoved != stored.breakRemoved) out["isBreakRemoved"] = JsonPrimitive(breakRemoved)
        return JsonObject(out)
    }

    /**
     * `next` for custom hours (iOS `saveOperativeBookingEdit` without a named slot): the custom word and the times on
     * the wheels. [openedTimes] is set only for a stored slot with no chip (Evening, Overtime, unknown: iOS
     * `openedTimesForChiplessSlot`); saved with the times it opened on, it keeps its slot and stored times.
     */
    fun customNext(
        stored: Stored,
        start: String,
        end: String,
        breakRemoved: Boolean,
        customWord: String,
        openedTimes: Pair<String, String>?,
    ): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        val keepsSlot = stored.slotKind != CUSTOM && openedTimes != null && openedTimes.first == start && openedTimes.second == end
        if (!keepsSlot) {
            if (stored.timeSlot != customWord) out["timeSlot"] = JsonPrimitive(customWord)
            if (stored.start != start) out["workStartTime"] = JsonPrimitive(start)
            if (stored.end != end) out["workEndTime"] = JsonPrimitive(end)
        }
        if (breakRemoved != stored.breakRemoved) out["isBreakRemoved"] = JsonPrimitive(breakRemoved)
        return JsonObject(out)
    }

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

    /** What a finished save or delete shows on Daily Overview (owner question Q23). */
    sealed interface Outcome {
        /** Nothing to show (nothing changed). */
        data object Silent : Outcome

        /** A short message: one of the fixed texts, or the result's own text. */
        data class Message(val kind: MessageKind, val text: String? = null) : Outcome

        /** iOS's alert "Booking not deleted" with the result's text, or "This booking could not be deleted.". */
        data class NotDeleted(val text: String?) : Outcome

        /**
         * iOS's global alert "Booking deleted" carrying `bookingDeleteSignedTimesheetWarning` (OfflineStatusBanner.swift).
         * Not produced yet on Daily Overview: the warning needs the booked person's timesheets (known issue #57).
         */
        data class DeletedWithWarning(val warning: String) : Outcome
    }

    enum class MessageKind { SAVED, PENDING_SYNC, DELETED, TEXT, NOT_ALLOWED, UNREADABLE, RULES_UNAVAILABLE, NOT_SAVED }

    /** A delete's outcome with the signed-timesheet warning (shown as the "Booking deleted" alert when there is one). */
    fun withDeleteWarning(outcome: Outcome, warning: String?): Outcome =
        if (warning != null && outcome is Outcome.Message && outcome.kind in setOf(MessageKind.DELETED, MessageKind.PENDING_SYNC)) {
            Outcome.DeletedWithWarning(warning)
        } else outcome

    /** A save's message (iOS: feedback only; Android words it, Q23). */
    fun saveOutcome(result: BookingEditResult): Outcome = when (result) {
        BookingEditResult.Confirmed -> Outcome.Message(MessageKind.SAVED)
        BookingEditResult.PendingSync, BookingEditResult.Queued -> Outcome.Message(MessageKind.PENDING_SYNC)
        BookingEditResult.NothingToSave -> Outcome.Silent
        // Not reached for an edit (a delete's answer); nothing was sent.
        BookingEditResult.DroppedLocal -> Outcome.Message(MessageKind.SAVED)
        else -> failure(result)
    }

    /**
     * A delete's message. [labour]: iOS alerts "Booking not deleted" for a refused labour delete
     * (`deleteBookingReportingRefusal`); a manager schedule delete is feedback only, so it is a message here.
     */
    fun deleteOutcome(result: BookingEditResult, labour: Boolean): Outcome = when (result) {
        BookingEditResult.Confirmed, BookingEditResult.DroppedLocal -> Outcome.Message(MessageKind.DELETED)
        BookingEditResult.PendingSync, BookingEditResult.Queued -> Outcome.Message(MessageKind.PENDING_SYNC)
        BookingEditResult.NothingToSave -> Outcome.Silent
        // No rulebook answer: "Couldn't load the rules — try again", never a guess (nothing was deleted).
        BookingEditResult.RulesUnavailable -> Outcome.Message(MessageKind.RULES_UNAVAILABLE)
        else -> if (labour) Outcome.NotDeleted(failureText(result)) else failure(result)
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
