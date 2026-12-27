package us.projectplanner.android.data

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.BookingReplay
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.OvertimeStrike
import us.projectplanner.android.rulebook.REVIEWER_BOOKING_EDITS
import us.projectplanner.android.rulebook.ReviewBookingEdit
import us.projectplanner.android.rulebook.ReviewBookingWarning
import us.projectplanner.android.rulebook.ReviewedBooking
import us.projectplanner.android.rulebook.ReviewedOvertimeRate
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingJobId
import us.projectplanner.android.rulebook.bookingTombstonePath
import us.projectplanner.android.rulebook.canWriteBooking
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.editSlotChoices
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMoneyEach
import us.projectplanner.android.rulebook.namedSlotKind
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.overtimeRateCreateControl
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.payrollTimePolicyForDay
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.reviewerBookingEditRecord
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetLabourLineReviewActions
import us.projectplanner.android.rulebook.timesheetLineBooking
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetReviewBookingEditWrites
import us.projectplanner.android.rulebook.timesheetReviewBookingTombstone
import us.projectplanner.android.rulebook.timesheetReviewDeleteBookingWarning
import us.projectplanner.android.rulebook.timesheetReviewOvertimeStrike
import us.projectplanner.android.rulebook.timesheetTotals

/** ✕ on one labour line: what the reviewer reads before anything is written. */
data class BookingRemoval(
    val lineId: String,
    val warning: ReviewBookingWarning,
    val booking: ReviewedBooking,
    /** The booking as it was read for [warning]: only this one is changed. */
    val stored: JsonObject,
    /** Only its overtime goes: the booking's new times. Null: the whole booking is deleted. */
    val trim: OvertimeStrike.Trim?,
)

sealed interface BookingRemovalAsked {
    data class Ask(val removal: BookingRemoval) : BookingRemovalAsked

    /** It cannot be removed now, and why. */
    data class No(val outcome: ManagerSaveOutcome) : BookingRemovalAsked
}

/** ⚙ on one labour line: what its Edit Hours sheet opens with. */
data class BookingHours(
    val lineId: String,
    val dayKey: String,
    /** "Wed 2 Dec · J-1 · Station Rd". */
    val subtitle: String,
    /** An overtime line changes the rate and keeps the booking's break; a standard line the break. */
    val overtimeLine: Boolean,
    /** `editSlotChoices`' opened times: the booking's own, else its slot's that day. */
    val start: String,
    val end: String,
    val breakRemoved: Boolean,
    /** False for a stored Evening or Overtime: with no times of its own the sheet opens it on the Full day's. */
    val slotKnown: Boolean,
    /** The booking's own overtime rate; null: the organisation's. */
    val rate: Double?,
    /** The `BOOKING_TIME_SLOTS` word custom hours are stored as. */
    val customSlot: String,
    /** `overtimeRateCreateControl(day).organizationMultiplier`. */
    val organizationRate: Double,
    /** `TIMESHEET_REVIEW_EDIT_BOOKING_NOTE`. */
    val note: String,
    /** The organisation's currency (`resolveOrganizationCurrency`). */
    val currency: String,
    val policy: JsonObject,
    val policyState: JsonObject,
    val organization: JsonObject,
    val booking: ReviewedBooking,
    /** The booking as it was read to open the sheet: only this one is changed. */
    val stored: JsonObject,
    /** `timesheetPayrollLines`' input of the sheet, for [ManagerBookingEditor.preview]. */
    val linesInput: JsonObject,
)

/**
 * The booking as the Edit Hours sheet would leave it: "Revised amount (this booking)", and its [hours] (`timeSlot`,
 * `workStartTime`, `workEndTime`, `isBreakRemoved`) for the sheet's figures: a slot kept without times has the ones on the sheet.
 */
data class RevisedBooking(val amount: String, val hours: JsonObject)

/** The hours on the Edit Hours sheet. [rate] null: the organisation's. */
data class HoursTyped(val start: String, val end: String, val breakRemoved: Boolean, val rate: Double?)

sealed interface BookingHoursAsked {
    data class Open(val hours: BookingHours) : BookingHoursAsked

    /** They cannot be changed now, and why. */
    data class No(val outcome: ManagerSaveOutcome) : BookingHoursAsked
}

/**
 * ✕ and ⚙ on a labour line of a timesheet under review (parity A67, RULEBOOK §8 1.72.0, 1.74.0; web
 * `lib/timesheets/timesheetReviewBookingWrite.ts`, iOS `OperativeTimesheetReviewView.requestReviewRemoval` /
 * `confirmReviewRemoval`). It changes the BOOKING, never a review of the line: on an overtime line the booking is trimmed to
 * its standard hours (`timesheetReviewOvertimeStrike`), or deleted when it has none; on a standard line it is deleted with its
 * tombstone (`timesheetReviewBookingDelete`). ⚙ changes its hours, and from an overtime line its rate
 * (`timesheetReviewBookingEditWrites`; iOS `saveReviewBookingEdit`): hours nobody changed write nothing. Online only.
 *
 * [ask] and [hours] read the booking from the server; [remove] and [saveHours] write once the reviewer agrees, in one
 * transaction: the sheet and the booking are read fresh, a booking that changed since it was shown is left alone, and the
 * change is recorded on the sheet in the same commit (`reviewerBookingEdits.{key}`), so the sheet stays with the reviewer.
 * After a delete the booker and the job's managers are told ([BookingCancelledNotices], RULEBOOK §13).
 */
class ManagerBookingEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val context: ReplaySessionContext,
    private val scope: CoroutineScope,
    private val cancelled: BookingCancelledNotices = BookingCancelledNotices.None,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val saving = AtomicBoolean(false)

    private sealed interface Step {
        /** [recorded]: the change sends nothing back to the person: the sheet holds it, or they have not signed yet. */
        data class Written(val recorded: Boolean) : Step
        data object SheetGone : Step
        data object BookingGone : Step
        data object NotNow : Step
    }

    private class Runs {
        @Volatile var sent = 0
        @Volatile var last: Step.Written? = null
        @Volatile var found: Step.Written? = null
    }

    private suspend fun notAllowed(request: ManagerSheetRequest): ManagerSaveOutcome? = when (val g = gate.gate(TimesheetEntryReviewer.ACTION, online.value)) {
        is ActionGate.Disabled -> ManagerSaveOutcome.Offline(g.message)
        ActionGate.RulesUnavailable -> ManagerSaveOutcome.RulesUnavailable
        ActionGate.Enabled -> ManagerSaveOutcome.NotNow.takeIf { !request.who.reviewer || request.inputs.person.text("id") != request.personId }
    }

    private sealed interface Fresh {
        data class Booking(val stored: JsonObject) : Fresh
        data class Not(val outcome: ManagerSaveOutcome) : Fresh
    }

    /** The booking as the server has it now. */
    private suspend fun fresh(session: Session, booking: ReviewedBooking): Fresh {
        val unavailable = Fresh.Not(ManagerSaveOutcome.RulesUnavailable)
        return when (val read = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { read(path(session, booking)) }) {
            is TransactionResult.Committed -> read.value?.let(Fresh::Booking) ?: Fresh.Not(refused(MISSING) ?: return unavailable)
            is TransactionResult.Failed -> Fresh.Not(failed(read) ?: return unavailable)
            else -> unavailable
        }
    }

    private suspend fun parsed(booking: ReviewedBooking, stored: JsonObject, timeZone: String): JsonObject? {
        val documents = listOf(StoredDocument(booking.id, stored))
        return (if (booking.collection == BookingCollection.MANAGER_SCHEDULE) engine.parseManagerSiteBookings(documents, timeZone)
            else engine.parseBookings(documents, timeZone))?.singleOrNull()
    }

    // MARK: - Changing the hours

    /** What the Edit Hours sheet of [line] opens with, from the booking as the server has it now. */
    suspend fun hours(session: Session, request: ManagerSheetRequest, line: ManagerLabourLine): BookingHoursAsked {
        fun no(outcome: ManagerSaveOutcome) = BookingHoursAsked.No(outcome)
        val unavailable = no(ManagerSaveOutcome.RulesUnavailable)
        val zone = session.timeZone
        notAllowed(request)?.let { return no(it) }
        val lines = when (val read = engine.reviewLines(request, zone)) {
            is ReviewLinesRead.Not -> return no(read.outcome)
            is ReviewLinesRead.Ready -> read.lines
        }
        val row = lines.line(line.id) ?: return no(ManagerSaveOutcome.NotNow)
        val booking = (engine.timesheetLineBooking(row) ?: return unavailable).value ?: return no(ManagerSaveOutcome.NotNow)
        val stored = when (val read = fresh(session, booking)) {
            is Fresh.Not -> return no(read.outcome)
            is Fresh.Booking -> read.stored
        }
        val now = parsed(booking, stored, zone) ?: return unavailable
        val organization = request.inputs.organization
        val policy = engine.payrollTimePolicyForDay(lines.policyState, line.dayKey) ?: return unavailable
        val opened = engine.editSlotChoices(now.text("timeSlot"), now.text("workStartTime"), now.text("workEndTime"), line.dayKey, zone, lines.policyState) ?: return unavailable
        val control = engine.overtimeRateCreateControl(organization, line.dayKey, zone) ?: return unavailable
        return BookingHoursAsked.Open(BookingHours(
            lineId = line.id,
            dayKey = line.dayKey,
            subtitle = listOf(engine.englishDayKeyText(line.dayKey, "shortWeekdayDayShortMonth") ?: return unavailable, line.title).filter(String::isNotBlank).joinToString(" · "),
            overtimeLine = row.flag("isOvertimeLine") == true,
            start = opened.openedStart ?: return unavailable,
            end = opened.openedEnd ?: return unavailable,
            breakRemoved = now.flag("isBreakRemoved") == true,
            slotKnown = opened.storedSlotKnown,
            rate = now.number("otMultiplierOverride"),
            customSlot = engine.constantStrings("BOOKING_TIME_SLOTS")?.firstOrNull { engine.namedSlotKind(it) == "CUSTOM" } ?: return unavailable,
            organizationRate = control.number("organizationMultiplier") ?: return unavailable,
            note = engine.textConstant("TIMESHEET_REVIEW_EDIT_BOOKING_NOTE") ?: return unavailable,
            currency = engine.resolveOrganizationCurrency(organization) ?: return unavailable,
            policy = policy,
            policyState = lines.policyState,
            organization = organization,
            booking = booking,
            stored = stored,
            linesInput = lines.input,
        ))
    }

    private suspend fun writes(session: Session, hours: BookingHours, typed: HoursTyped): ReviewBookingEdit? = engine.timesheetReviewBookingEditWrites(
        hours.booking, hours.stored, typed.start, typed.end,
        // An overtime line has no break switch: the booking keeps its own (iOS).
        breakRemoved = if (hours.overtimeLine) hours.breakRemoved else typed.breakRemoved,
        rate = if (!hours.overtimeLine) null
        else ReviewedOvertimeRate(typed.rate ?: hours.organizationRate, hours.rate ?: hours.organizationRate, hours.organizationRate),
        slotWindow = hours.start to hours.end,
        timeZone = session.timeZone,
    )

    /**
     * "Revised amount (this booking)": the booking as [typed] would leave it, priced by the sheet's own rule
     * (`timesheetPayrollLines` over it alone, then `timesheetTotals`), the figure iOS's `revisedPayrollLineAmounts` gives.
     * [Answered.value] null while the times cannot be saved. Null: no rulebook answer.
     */
    suspend fun preview(session: Session, hours: BookingHours, typed: HoursTyped): Answered<RevisedBooking>? {
        val write = when (val edit = writes(session, hours, typed) ?: return null) {
            is ReviewBookingEdit.Refused -> return Answered(null)
            is ReviewBookingEdit.Write -> edit
        }
        val row = parsed(hours.booking, JsonObject(hours.stored - write.remove.toSet() + write.set), session.timeZone) ?: return null
        val alone = JsonArray(listOf(OwnTimesheetLabour.withInstants(row)))
        val none = JsonArray(emptyList())
        val manager = hours.booking.collection == BookingCollection.MANAGER_SCHEDULE
        val worked = engine.timesheetPayrollLines(JsonObject(hours.linesInput + mapOf("bookings" to if (manager) none else alone, "managerSiteBookings" to if (manager) alone else none))) ?: return null
        if (worked.flag("calculationFailed") != false) return null
        val totals = engine.timesheetTotals(JsonObject(mapOf(
            "sheet" to JsonObject(emptyMap()),
            "payrollLines" to (worked["lines"] ?: return null),
            "extrasMode" to JsonPrimitive("raw"),
            "timeZone" to JsonPrimitive(session.timeZone),
        ))) ?: return null
        return Answered(RevisedBooking(
            engine.formatMoneyEach(listOf(totals.number("labour") ?: return null), hours.currency)?.single() ?: return null,
            JsonObject(HOURS_FIELDS.associateWith { row[it] ?: JsonNull } + (
                if (hours.slotKnown && row.text("workStartTime").isNullOrBlank() && row.text("workEndTime").isNullOrBlank())
                    mapOf("workStartTime" to JsonPrimitive(typed.start), "workEndTime" to JsonPrimitive(typed.end))
                else emptyMap()
            )),
        ))
    }

    /** Saves [typed] to the booking of [hours]. [ManagerSaveOutcome.Saved]: the hours are as they were, and nothing was written. */
    suspend fun saveHours(session: Session, request: ManagerSheetRequest, hours: BookingHours, typed: HoursTyped): ManagerSaveOutcome = once {
        when (val edit = writes(session, hours, typed)) {
            null -> ManagerSaveOutcome.RulesUnavailable
            is ReviewBookingEdit.Refused -> ManagerSaveOutcome.Refused(edit.message)
            is ReviewBookingEdit.Write ->
                if (edit.set.isEmpty() && edit.remove.isEmpty()) ManagerSaveOutcome.Saved
                else change(session, request, Change(hours.lineId, hours.booking, hours.stored, Fields(edit.set, edit.remove), hours = true))
        }
    }

    // MARK: - Asking to remove

    suspend fun ask(session: Session, request: ManagerSheetRequest, line: ManagerLabourLine): BookingRemovalAsked {
        fun no(outcome: ManagerSaveOutcome) = BookingRemovalAsked.No(outcome)
        val unavailable = no(ManagerSaveOutcome.RulesUnavailable)
        notAllowed(request)?.let { return no(it) }
        val lines = when (val read = engine.reviewLines(request, session.timeZone)) {
            is ReviewLinesRead.Not -> return no(read.outcome)
            is ReviewLinesRead.Ready -> read.lines
        }
        val row = lines.line(line.id) ?: return no(ManagerSaveOutcome.NotNow)
        val booking = (engine.timesheetLineBooking(row) ?: return unavailable).value ?: return no(ManagerSaveOutcome.NotNow)
        val stored = when (val read = fresh(session, booking)) {
            is Fresh.Not -> return no(read.outcome)
            is Fresh.Booking -> read.stored
        }
        val day = engine.englishDayKeyText(line.dayKey, "shortWeekdayDayShortMonth") ?: return unavailable
        val summary = listOf(day, line.title, line.times).filter(String::isNotBlank).joinToString(" · ")
        val overtime = row.flag("isOvertimeLine") == true
        if (overtime) {
            when (val strike = engine.timesheetReviewOvertimeStrike(booking, stored, line.dayKey, request.inputs.organization, session.timeZone, summary) ?: return unavailable) {
                is OvertimeStrike.Trim -> return BookingRemovalAsked.Ask(BookingRemoval(line.id, strike.warning, booking, stored, strike))
                is OvertimeStrike.Refused -> return no(ManagerSaveOutcome.Refused(strike.message))
                OvertimeStrike.Delete -> Unit
            }
        }
        val warning = engine.timesheetReviewDeleteBookingWarning(summary, overtime, mayRebook(session, booking, stored)) ?: return unavailable
        return BookingRemovalAsked.Ask(BookingRemoval(line.id, warning, booking, stored, trim = null))
    }

    /** `canWriteBooking` for the booking (iOS `reviewViewerCanRebook`). Null when it is not known: no note is shown on a guess. */
    private suspend fun mayRebook(session: Session, booking: ReviewedBooking, stored: JsonObject): Boolean? {
        val access = context.current(session.organizationId, session.uid)?.bookingAccess() ?: return null
        val row = parsed(booking, stored, session.timeZone) ?: return null
        val asked = bookingPermissionRef(booking.collection, row)
        val jobId = (engine.bookingJobId(asked) ?: return null).value?.trim().orEmpty()
        val job = if (jobId.isEmpty()) null else access.jobsFor(row.text("jobCollection")).firstOrNull { it.text("id")?.trim().equals(jobId, ignoreCase = true) }
        return engine.canWriteBooking(access.viewer, asked, job, access.managers)
    }

    // MARK: - Removing

    /** Saves [removal] once the reviewer agreed to its warning. */
    suspend fun remove(session: Session, request: ManagerSheetRequest, removal: BookingRemoval): ManagerSaveOutcome = once {
        change(session, request, Change(removal.lineId, removal.booking, removal.stored, removal.trim?.let { Fields(it.set, it.remove) }, hours = false))
    }

    /** One save at a time, finished in the app's scope when the page goes. */
    private suspend fun once(save: suspend () -> ManagerSaveOutcome): ManagerSaveOutcome {
        if (!saving.compareAndSet(false, true)) return ManagerSaveOutcome.Busy
        return scope.async {
            try {
                save()
            } finally {
                saving.set(false)
            }
        }.await()
    }

    private class Fields(val set: JsonObject, val remove: List<String>)

    /** What happens to [booking], read as [stored]: its [fields] change, or (null) it is deleted. [hours]: ⚙, else ✕. */
    private class Change(val lineId: String, val booking: ReviewedBooking, val stored: JsonObject, val fields: Fields?, val hours: Boolean)

    private suspend fun change(session: Session, request: ManagerSheetRequest, change: Change): ManagerSaveOutcome {
        val unavailable = ManagerSaveOutcome.RulesUnavailable
        notAllowed(request)?.let { return it }
        val gone = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return unavailable
        val updated = engine.textConstant("TIMESHEET_REVIEW_BOOKING_UPDATED_MESSAGE") ?: return unavailable
        val notRecorded = engine.textConstant("TIMESHEET_REVIEW_BOOKING_NOT_RECORDED_MESSAGE") ?: return unavailable
        val lines = when (val read = engine.reviewLines(request, session.timeZone)) {
            is ReviewLinesRead.Not -> return read.outcome
            is ReviewLinesRead.Ready -> read.lines
        }
        val row = lines.line(change.lineId) ?: return ManagerSaveOutcome.NotNow
        val at = nowMs()
        val runs = Runs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { run(session, request, change, lines, row, at, runs) }
        fun written(step: Step.Written): ManagerSaveOutcome {
            if (change.fields == null) cancelled.bookingCancelled(
                CancelledBooking(session.organizationId, session.uid, change.booking.collection, change.booking.id, change.stored, session.timeZone),
            )
            return ManagerSaveOutcome.BookingChanged(if (step.recorded) updated else notRecorded)
        }
        if (result is TransactionResult.Committed) return when (val step = result.value) {
            is Step.Written -> written(step)
            Step.SheetGone -> ManagerSaveOutcome.Gone(gone)
            Step.BookingGone -> refused(MISSING) ?: unavailable
            Step.NotNow -> ManagerSaveOutcome.NotNow
        }
        runs.found?.let { return written(it) }
        val failure = result as? TransactionResult.Failed
        return when {
            // Sent once and turned down, or never sent: nothing was written.
            runs.sent > 1 || runs.sent == 1 && failure?.code !in ManagerTimesheetSaver.REFUSED -> ManagerSaveOutcome.Unconfirmed
            failure == null -> unavailable
            else -> failed(failure) ?: unavailable
        }
    }

    private suspend fun TransactionWriter.run(
        session: Session, request: ManagerSheetRequest, change: Change, lines: ReviewLines, line: JsonObject, at: Long, runs: Runs,
    ): Step {
        val booking = change.booking
        val fields = change.fields
        val sheetPath = "organizations/${session.organizationId}/settings/${request.documentId}"
        val stored = read(sheetPath) ?: return Step.SheetGone
        val live = read(path(session, booking))
        if (live != change.stored) {
            val earlier = runs.last
            // Firestore ran this press again after its first commit's answer was lost, and that commit was saved.
            if (earlier != null && isOurs(live, fields, session.uid)) return earlier.also { runs.found = it }
            return if (live == null) Step.BookingGone else Step.NotNow
        }
        val sheet = engine.timesheetLoadedSheet(stored, request.documentId, session.timeZone, request.ownerUserIds, at) ?: noAnswer()
        val reopened = engine.signedTimesheetChangeForPeriod(ManagerSheetBuilder.changeInput(lines.input, sheet, request.who.subjectSelfSigned)) ?: noAnswer()
        if (!(engine.reviewStanding(stored, reopened, request.who) ?: noAnswer()).bookingsOpen(request, sheet)) return Step.NotNow
        val actions = (engine.timesheetLabourLineReviewActions(stored, listOf(line)) ?: noAnswer()).single()
        if (!(if (change.hours) actions.editBooking else actions.removeBooking)) return Step.NotNow
        val record = (engine.reviewerBookingEditRecord(stored, booking, live, fields?.set, fields?.remove.orEmpty(), session.uid, session.timeZone) ?: noAnswer()).value
        if (fields != null) {
            if (fields.set.isEmpty() && fields.remove.isEmpty()) return Step.NotNow
            update(path(session, booking), RulebookWrite(fields.set, fields.remove), withMetadata = true)
        } else {
            val tombstone = (engine.timesheetReviewBookingTombstone(booking, session.uid) ?: noAnswer()).value ?: return Step.NotNow
            val tombstonePath = engine.bookingTombstonePath(session.organizationId, booking.id)?.value ?: noAnswer()
            delete(path(session, booking))
            create(tombstonePath, tombstone, withMetadata = false, serverTimeFields = listOf(BookingReplay.TOMBSTONE_DELETED_AT))
        }
        if (record != null) {
            // `before` holds the booking's stored values: its times are written as times again.
            val (value, tokens) = StoredRows.tokenized(record.value) { seconds, nanos -> timestamp(seconds, nanos) }
            val dated = JsonObject((value as? JsonObject ?: noAnswer()) + ("editedAt" to JsonPrimitive(EDITED_AT)))
            update(
                sheetPath, RulebookWrite(JsonObject(mapOf("$REVIEWER_BOOKING_EDITS.${record.key}" to dated))), withMetadata = true,
                tokens = tokens + (EDITED_AT to serverTime),
            )
        }
        runs.sent++
        // A sheet the person has not signed yet (a revision) has nothing to go back to them for.
        return Step.Written(recorded = record != null || sheet.text("operativeSignedAt") == null).also { runs.last = it }
    }

    /** [live] is the booking as this press leaves it. */
    private fun isOurs(live: JsonObject?, fields: Fields?, uid: String): Boolean =
        if (fields == null || live == null) fields == null && live == null
        else live.text("updatedBy") == uid && fields.set.all { (key, value) -> live[key] == value } && fields.remove.none(live::containsKey)

    /** What a failure is told as: refused by the security rules, gone, no signal, or why in plain words. */
    private suspend fun failed(failure: TransactionResult.Failed): ManagerSaveOutcome? = when (failure.code) {
        "permission-denied" -> refused("TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE")
        "not-found" -> refused(MISSING)
        "unavailable" -> engine.offlineOnlineOnlyMessage()?.let(ManagerSaveOutcome::Offline)
        else -> ManagerSaveOutcome.Failed(engine.failureWords(NotSaved.TIMESHEET_BOOKING, failure))
    }

    private suspend fun refused(constant: String): ManagerSaveOutcome? = engine.textConstant(constant)?.let(ManagerSaveOutcome::Refused)

    private fun path(session: Session, booking: ReviewedBooking) = "organizations/${session.organizationId}/${booking.collection}/${booking.id}"

    private companion object {
        const val MISSING = "TIMESHEET_REVIEW_BOOKING_MISSING_MESSAGE"
        val HOURS_FIELDS = listOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved")
        const val EDITED_AT = "\u0000pp-review-edited-at"
    }
}

private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
