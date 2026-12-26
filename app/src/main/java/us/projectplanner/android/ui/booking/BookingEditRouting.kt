package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.OvertimeRateChoice
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EditSlotFields
import us.projectplanner.android.rulebook.EditSlotSave

/**
 * Edit booking's routing, with no rulebook call (JVM-tested): which fields go to [us.projectplanner.android.data.BookingEditor]
 * as `next`, and which message a result shows. Every value placed in `next` is one the screen already holds (a slot word
 * the rulebook gave, the times on the wheels, the break switch). What a slot stores (its word, its times, its break) and
 * whether the person changed the hours are `editSlotSave`'s answer (rulebook 1.144.0, P74, and 1.160.0); [next] only
 * leaves out of it what is stored already (RULEBOOK §1 "Never re-save what you didn't change").
 *
 * iOS: `DailyOverviewView.saveOperativeBookingEdit` / `saveManagerBookingEdit` and `ScheduleBookingEditSave` build the
 * whole changed booking and the store writes only the fields that differ (`BookingWritePatch`).
 */
object BookingEditRouting {
    /**
     * The chip `editSlotChoices` gives for custom hours (an `EditSlotChip.value`; the others are `AM`, `PM` and
     * `FULL DAY`): the one slot whose times are the person's own.
     */
    const val CUSTOM = "CUSTOM"

    /** What the editor showed when it opened: the selected chip, the wheels ("HH:mm") and the break switch. */
    data class Opened(val slot: String, val start: String, val end: String, val breakRemoved: Boolean)

    /**
     * `next` for a save: the four fields of [saved] (`editSlotSave`, or `editHoursOnlySave` for a firm's booking) that
     * differ from [stored]; a null time is a field to remove. Nothing at all when the rulebook says nobody changed the
     * hours (`hoursChanged` false, 1.160.0 §4.3; RULEBOOK §1).
     */
    fun next(stored: EditSlotFields, saved: EditSlotSave): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        val now = saved.fields
        if (saved.hoursChanged) {
            if (now.timeSlot != stored.timeSlot) out["timeSlot"] = text(now.timeSlot)
            if (now.workStartTime != stored.workStartTime) out["workStartTime"] = text(now.workStartTime)
            if (now.workEndTime != stored.workEndTime) out["workEndTime"] = text(now.workEndTime)
            if (now.isBreakRemoved != stored.isBreakRemoved) out["isBreakRemoved"] = JsonPrimitive(now.isBreakRemoved)
        }
        return JsonObject(out)
    }

    private fun text(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

    /**
     * The slot or times change with this save (iOS: `updated.timeSlot != booking.timeSlot || updated.workStartTime !=
     * booking.workStartTime || updated.workEndTime != booking.workEndTime`). [next] holds only what changed ([next]), so
     * a slot field in it is a change.
     */
    fun timesChanged(next: JsonObject): Boolean = SLOT_FIELDS.any { it in next }

    /**
     * Whether Save asks the leave clash gate first (known issue #56): a labour or manager schedule booking whose slot or
     * times change, as iOS's five edit saves do. On My Schedule, which shows a named slot (AM, PM, Full day) as a start and
     * a finish with no chips, any change to such a booking asks, the break or the rate alone too (iOS
     * `ScheduleBookingEditSave.asksAboutLeave`, `slotsOnWheels`). A subcontractor booking never (iOS
     * `SubcontractorBookingEditSheet` has no gate).
     */
    fun leaveGateRuns(target: BookingEditTarget, request: BookingEditRequest.Save): Boolean {
        val collection = target.booking.collection
        if (collection != BookingCollection.LABOUR && collection != BookingCollection.MANAGER_SCHEDULE) return false
        if (timesChanged(request.next)) return true
        val slot = (target.booking.stored["timeSlot"] as? JsonPrimitive)?.contentOrNull
        return !target.options.showsSlotChips && slot != CUSTOM_HOURS && (request.next.isNotEmpty() || rateChanged(target, request.rate))
    }

    /** The rate [rate] saves is not the stored one (iOS `BookingWritePatch.changedLabourFields`); null saves none. */
    private fun rateChanged(target: BookingEditTarget, rate: OvertimeRateChoice?): Boolean =
        rate != null && rate.multiplier != (target.booking.stored["otMultiplierOverride"] as? JsonPrimitive)?.doubleOrNull

    /** The stored slot word of custom hours. */
    private const val CUSTOM_HOURS = "CUSTOM_HOURS"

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
     * message (`Feedback.play`), and so does Android (the feedback is played by the save itself, `withFeedback`). Only
     * [shows] says which message still shows. A refused save is an alert since the iPhone's 24 Dec version ([NotSaved]).
     */
    sealed interface Outcome {
        /** Nothing to show (nothing changed). */
        data object Silent : Outcome

        /** A short message: one of the fixed texts, or the result's own text. */
        data class Message(val kind: MessageKind, val text: String? = null) : Outcome

        /**
         * iOS's alert "Booking not saved" (`BookingNotSavedOnceUncovered`): [about] is whose booking and which day ("Sam Lee,
         * Wed 9 Dec"), as a slow answer can show after another booking was opened; [why] is the reason.
         */
        data class NotSaved(val about: String, val why: Message) : Outcome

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

    /**
     * Edit booking's save on Daily Overview and My Schedule: [saveOutcome], a refused one as the "Booking not saved" alert (iOS
     * `if case .refused(let message)`, `DailyOverviewView.swift:1312`, `MyScheduleView.swift:1213`). No rulebook answer stays
     * "Couldn't load the rules — try again".
     */
    fun editOutcome(result: BookingEditResult, target: BookingEditTarget): Outcome {
        val outcome = saveOutcome(result)
        if (outcome !is Outcome.Message || outcome.kind !in REFUSED) return outcome
        return Outcome.NotSaved(listOf(target.personName, target.dayLabel).filter { it.isNotBlank() }.joinToString(", "), outcome)
    }

    /** The kinds of a save or delete the app or the server refused: nothing was changed. */
    val REFUSED = setOf(MessageKind.TEXT, MessageKind.NOT_ALLOWED, MessageKind.UNREADABLE, MessageKind.NOT_SAVED)

    /** A save's outcome (the message is not shown, [shows]). */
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
