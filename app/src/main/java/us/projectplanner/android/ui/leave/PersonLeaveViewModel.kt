package us.projectplanner.android.ui.leave

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.AnnualLeaveAdjuster
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LeaveAdjustBasis
import us.projectplanner.android.data.LeaveAdjustPreview
import us.projectplanner.android.data.LeaveAdjustResult
import us.projectplanner.android.data.LeaveAdjustWords
import us.projectplanner.android.data.LeaveRecordWords
import us.projectplanner.android.data.NotSaved
import us.projectplanner.android.data.PersonLeaveBookResult
import us.projectplanner.android.data.PersonLeaveBooker
import us.projectplanner.android.data.PersonLeaveData
import us.projectplanner.android.data.PersonLeaveReads
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.AnnualLeaveAdjustmentCopy
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.LeaveBookForOtherAction
import us.projectplanner.android.rulebook.LeavePageList
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.OtherLeaveRemoveCopy
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.SaveFeedback
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.YearMonth
import javax.inject.Inject

/** A titled list of a person's leave, or [empty] when it has no rows. */
data class LeaveListUi(val title: String, val empty: String, val rows: List<LeaveListRow>)

/** A Team person's leave page: shown, or not on the viewer's Team list. */
sealed interface PersonLeavePage {
    data object NotOnTeam : PersonLeavePage
    data class Shown(
        val id: String,
        val name: String,
        /** "Operative · email" (iOS `person.subtitle`): `annualLeaveTeamPersonRow`'s. */
        val subtitle: String?,
        /** The leave report can be opened (an account the viewer may see the leave history of: [PersonLeaveState.Ready.canOpenReport]). */
        val canOpenReport: Boolean,
        val monthTitle: String,
        val leadingBlanks: Int,
        val days: List<LeaveDayCell>,
        /** "Booked annual leave" (iOS `bookedLeaveCard`): `leavePersonPageLists`' `booked`, latest first. */
        val booked: LeaveListUi,
        /** "Pending requests" (iOS `pendingLeaveCard`): its `pending`. */
        val pending: LeaveListUi,
        /** "Upcoming booked annual leave" (iOS `futureApprovedList`): its `upcomingBooked`, earliest first. */
        val upcoming: LeaveListUi,
        /** Every one of the person's records with its dates (and year), days and status word, in the reader's order. */
        val records: List<LeaveListRow>,
        /** Some bank holidays of the month or the records could not be loaded, so they are not counted. The page says nothing of it (#95). */
        val holidaysMissing: Boolean = false,
        /**
         * The person's balance hero (iOS `AnnualLeaveBalanceHero` on `OperativeAnnualLeaveCalendarView`), or why it is not
         * shown; formatted as My leave's ([AnnualLeaveViewModel.balance]). Null shows nothing.
         */
        val balance: BalanceUi? = null,
        /** The adjustment form (iOS `AnnualLeaveAdjustmentForm`), under the hero; null: no form. */
        val adjust: AdjustFormUi? = null,
        /**
         * The month's pending days (`leaveDayKind` `pendingFull` / `pendingHalf`) with their record (`recordId`), for
         * the pending-day panel (iOS `requestPanel`). Display only: which record a day belongs to is the rulebook's.
         */
        val pendingDays: Map<String, PendingDayUi> = emptyMap(),
        /** The pending days' records (id → the reader's record), for the decisions they offer ([LeaveDecisionsController.check]). */
        val pendingRecords: Map<String, JsonObject> = emptyMap(),
        /**
         * The month's approved days (`leaveDayKind` `approvedFull` / `approvedHalf`) with their record's id and slot, for
         * the change panel (iOS `changePanel`). Display only: which record a day belongs to is the rulebook's.
         */
        val approvedDays: Map<String, ApprovedDayUi> = emptyMap(),
        /** Booking and changing from the day panel (iOS `bookPanel`, `changePanel`); null: no panel offered. */
        val bookPanel: BookPanelUi? = null,
        /** The records whose row has "Remove" (iOS `canDecide(booking)` on the booked and upcoming lists): `canDecideLeave`'s. */
        val removable: Set<String> = emptySet(),
        /** The pill under the name (iOS `person.tradeLabel`): `annualLeaveTeamPersonRow`'s; "" shows none. */
        val trade: String = "",
    ) : PersonLeavePage
}

/**
 * iOS `AnnualLeaveAdjustmentForm`: a button that opens it, then Add / Take off, the days, the reason, the line
 * "Remaining becomes …", the error and Cancel / Save. Every word and figure is the rulebook's (1.131.0, P281: the words
 * `ANNUAL_LEAVE_ADJUSTMENT_COPY`, the title `annualLeaveAdjustmentTitle`, the steps, the preview line); only − and +
 * are string resources. The reason is not here: the screen holds it as Compose state ([PersonLeaveViewModel.reason]),
 * so typing never waits on a flow.
 *
 * @property note `ANNUAL_LEAVE_ADJUSTMENT_NOTE`.
 * @property copy `ANNUAL_LEAVE_ADJUSTMENT_COPY`, [title] `annualLeaveAdjustmentTitle(personName)`; both null while asked
 *   or without an answer ([wordsMissing]: "Couldn't load the rules — try again", and the form cannot be opened).
 * @property label `annualLeaveAdjustmentLabel` of the signed days ("+1 day"); null while it is asked (nothing shown).
 * @property remaining `annualLeaveAdjustmentPreview`'s line ("Remaining becomes 23.5 days."); null while asked or
 *   without an answer. [belowZero]: the rulebook's flag (shown red, as iOS).
 * @property previewMissing the engine gave no label or line: "Couldn't load the rules — try again".
 * @property maySave `offlineAvailability`: the form may save now; false offline (iOS disables the control and shows
 *   [onlineOnlyMessage]); null while asked or without an answer.
 * @property availabilityMissing the engine gave no `offlineAvailability` (or no online-only words offline): the
 *   control stays off and "Couldn't load the rules — try again" shows under it.
 * @property error `annualLeaveAdjustmentValidationError`'s words, `annualLeaveAdjustmentSaveMessage`'s for one the server
 *   says was not saved, or null; [rulesUnavailable] for "Couldn't load the rules — try again", [notSaved] for "That
 *   adjustment could not be saved."
 * @property told `annualLeaveAdjustmentSaveMessage`'s words that are no failure: it is not known yet whether the
 *   adjustment was saved, or an earlier one was and the form holds something else by now.
 */
data class AdjustFormUi(
    val personName: String,
    val note: String,
    val open: Boolean = false,
    val adds: Boolean = true,
    val canStepDown: Boolean = true,
    val canStepUp: Boolean = true,
    val title: String? = null,
    val copy: AnnualLeaveAdjustmentCopy? = null,
    /** Under the reason (`LEAVE_NOTE_HINT`). */
    val noteHint: String? = null,
    val wordsMissing: Boolean = false,
    val label: String? = null,
    val remaining: String? = null,
    val belowZero: Boolean = false,
    val previewMissing: Boolean = false,
    val saving: Boolean = false,
    val maySave: Boolean? = true,
    val onlineOnlyMessage: String? = null,
    val availabilityMissing: Boolean = false,
    val error: String? = null,
    val rulesUnavailable: Boolean = false,
    val notSaved: Boolean = false,
    val told: String? = null,
)

/**
 * One approved day of a Team person's calendar (iOS `approvedBooking(on:)`): "21 Dec 2026", its record and slot;
 * [removable] the viewer may remove its record (`canDecideLeave`, iOS `canDecide(booking)`: "Remove this annual leave day").
 */
data class ApprovedDayUi(val dayKey: String, val recordId: String, val dayText: String, val slot: String, val removable: Boolean = false)

/**
 * The book and change panels (iOS `bookPanel` / `changePanel`): [personName] for "Book annual leave for {name}",
 * [mayBook] `canBookLeaveFor` (false: iOS's "Only this person's line manager or an admin can book their annual leave."
 * and the button off), [saving] while a save runs, [onlineOnlyMessage] the rulebook's words offline
 * (`offlineAvailability('annual_leave.book_for_other')`, iOS `.onlineOnly`), [rulesUnavailable] no answer for it.
 */
data class BookPanelUi(
    val personName: String,
    val mayBook: Boolean,
    val saving: Boolean = false,
    val onlineOnlyMessage: String? = null,
    val rulesUnavailable: Boolean = false,
    /**
     * Removing an approved day (1.137.0, P411): `OTHER_LEAVE_REMOVE_COPY` ([removeCopy], null without an answer), the
     * online-only words offline (`offlineAvailability('annual_leave.remove_for_other')`, [removeOnlineOnlyMessage]) and
     * no answer for either ([removeRulesUnavailable]).
     */
    val removeCopy: OtherLeaveRemoveCopy? = null,
    val removeOnlineOnlyMessage: String? = null,
    val removeRulesUnavailable: Boolean = false,
) {
    /** The confirm buttons may be pressed. */
    val enabled: Boolean get() = mayBook && !saving && onlineOnlyMessage == null && !rulesUnavailable

    /** "Remove this annual leave day" may be pressed (shown only on a day [ApprovedDayUi.removable]). */
    val removeEnabled: Boolean get() = !saving && removeCopy != null && removeOnlineOnlyMessage == null && !removeRulesUnavailable
}

/**
 * `offlineAvailability` for booking for someone else: [loaded] once asked; [message] the online-only words offline. The
 * same for removing their leave ([removeMessage], [removeRulesUnavailable]), with its words ([removeCopy]).
 */
internal data class BookAvailability(
    val loaded: Boolean = false,
    val message: String? = null,
    val rulesUnavailable: Boolean = false,
    val removeMessage: String? = null,
    val removeRulesUnavailable: Boolean = false,
    val removeCopy: OtherLeaveRemoveCopy? = null,
)

/** The alert after a book or change (iOS `.alert("Success")` / `.alert("Error")`). */
sealed interface BookDone {
    /** "Success": "Annual leave booked." ([changed] false) or "Annual leave booking updated." ([changed] true). */
    data class Saved(val changed: Boolean) : BookDone

    /** A removal: the rulebook's "Success" / "Annual leave deleted." (`OTHER_LEAVE_REMOVE_COPY`, iOS `removeApprovedBooking`). */
    data class Removed(val title: String, val message: String) : BookDone

    /** "Error" with [message] (the rulebook's or the server's words), or the app's fallback when null. */
    data class Error(val message: String?) : BookDone

    /** "Error": "Only this person's line manager or an admin can book their annual leave." */
    data object NotAllowed : BookDone

    /** "Error": "Couldn't load the rules — try again". */
    data object RulesUnavailable : BookDone
}

/** The form's live line as asked of the rulebook: still asking, its answer, or no answer. */
internal sealed interface AdjustPreview {
    data object Loading : AdjustPreview
    data class Answer(val preview: LeaveAdjustPreview) : AdjustPreview
    data object NoAnswer : AdjustPreview
}

/** The form's words as asked of the rulebook ([AnnualLeaveAdjuster.words]): still asking, its answer, or no answer. */
internal sealed interface AdjustWords {
    data object Loading : AdjustWords
    data class Answer(val words: LeaveAdjustWords) : AdjustWords
    data object NoAnswer : AdjustWords
}

/** `offlineAvailability` for the form: [loaded] once the engine was asked; [maySave] null without an answer. */
internal data class AdjustAvailability(val loaded: Boolean = false, val maySave: Boolean? = null, val onlineOnlyMessage: String? = null) {
    /** Asked, with no answer (or no words for why it may not be saved). */
    val missing: Boolean get() = loaded && (maySave == null || (maySave == false && onlineOnlyMessage == null))
}

/** The form's own state, as iOS's `@State` (`isOpen`, `adds`, `days`, `isSaving`, `errorText`; the reason is Compose state). */
internal data class AdjustDraft(
    val open: Boolean = false,
    val adds: Boolean = true,
    /**
     * The days, unsigned (iOS `@State days = 1`, the form's starting amount). The stepper moves it by the rulebook's
     * `ANNUAL_LEAVE_ADJUSTMENT_STEP_DAYS` within `_MIN_DAYS` … `_MAX_DAYS` ([PersonLeaveViewModel.stepAdjust]).
     */
    val days: Double = 1.0,
    val saving: Boolean = false,
    val error: AdjustError? = null,
    /** What the last Save came to, when that is no failure ([AdjustFormUi.told]). */
    val told: String? = null,
) {
    /** The signed days the rulebook is asked about (iOS `signedDays`). */
    val signedDays: Double get() = if (adds) days else -days
}

/** Why the last Save did not save (shown in the form, as iOS `errorText`). */
internal sealed interface AdjustError {
    data class Text(val text: String) : AdjustError
    data object RulesUnavailable : AdjustError
    data object NotSaved : AdjustError
}

/** The alert after a save. */
sealed interface AdjustDone {
    /**
     * The server has it: [title] `ANNUAL_LEAVE_ADJUSTMENT_COPY.successTitle` ("Success") and [message]
     * `annualLeaveAdjustmentSuccessMessage` ("Annual leave adjusted for Jo."); either null without an answer
     * ("Couldn't load the rules — try again" in its place).
     */
    data class Adjusted(val title: String?, val message: String?) : AdjustDone

    /**
     * An earlier Save was the one saved, and this one added nothing: `annualLeaveAdjustmentSaveMessage`'s [message] in
     * place of "Success" ("Your earlier try was saved (+2 days). …").
     */
    data class EarlierSaved(val message: String) : AdjustDone
}

/** A Team person's leave calendar (iOS `OperativeAnnualLeaveCalendarView`), read only. Every answer is [PersonLeaveData]'s. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PersonLeaveViewModel @Inject constructor(
    private val adjuster: AnnualLeaveAdjuster,
    private val booker: PersonLeaveBooker,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val source = MutableStateFlow<Pair<PersonLeaveReads, String>?>(null)
    private val monthOffset = MutableStateFlow(0)
    private val draft = MutableStateFlow(AdjustDraft())
    private val doneState = MutableStateFlow<AdjustDone?>(null)

    /** The page was closed while a save was running, and is not open again: nobody sees what its form says. */
    private var left = false

    /** The answer [done] tells, until it was read: then the next Save is a new adjustment. */
    private var telling: LeaveAdjustResult.Answer? = null

    /** The reason as typed: synchronous Compose state (review L7), read at Save. */
    var reason by mutableStateOf("")
        private set

    /** The "Success" alert after a save, until [doneShown]. */
    val done: StateFlow<AdjustDone?> = doneState.asStateFlow()

    /** Try again, for the answers this page asks for itself. */
    private val asked: Flow<Unit> = source.flatMapLatest { it?.first?.asked ?: emptyFlow() }

    private val state: StateFlow<PersonLeaveState> = combine(source, monthOffset) { s, m -> s to m }
        .flatMapLatest<_, PersonLeaveState> { (s, m) -> s?.first?.state(s.second, m) ?: flowOf(PersonLeaveState.Loading) }
        // The balance's own words, while the rest of the page stands: a figure its answer lacked.
        .startedAgain(asked) { it is PersonLeaveState.Ready && AnnualLeaveViewModel.balance(it.balance) == BalanceUi.RulesUnavailable }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PersonLeaveState.Loading)

    private val basis: Flow<LeaveAdjustBasis?> = state.map { (it as? PersonLeaveState.Ready)?.adjust }.distinctUntilChanged()

    /** The label and "Remaining becomes" for the signed days, asked again as they or the balance change. */
    private val preview: Flow<AdjustPreview> = combine(basis, draft.map { it.signedDays }.distinctUntilChanged()) { b, d -> b to d }
        .transformLatest<_, AdjustPreview> { (b, d) ->
            // Loading first, so a stale label never stands for the new amount.
            emit(AdjustPreview.Loading)
            if (b != null) emit(adjuster.preview(b, d)?.let { AdjustPreview.Answer(it) } ?: AdjustPreview.NoAnswer)
        }
        .startedAgain(asked) { it == AdjustPreview.NoAnswer }

    /** The form's words and steps for the person shown, asked again when the person or the form's offer changes. */
    private val words: StateFlow<AdjustWords> = state.map { s ->
        (s as? PersonLeaveState.Ready)?.takeIf { it.adjust != null }?.let { AnnualLeaveViewModel.nameOf(it.person).orEmpty() }
    }.distinctUntilChanged()
        .transformLatest<_, AdjustWords> { name ->
            emit(AdjustWords.Loading)
            if (name != null) emit(adjuster.words(name)?.let { AdjustWords.Answer(it) } ?: AdjustWords.NoAnswer)
        }
        .startedAgain(asked) { it == AdjustWords.NoAnswer }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AdjustWords.Loading)

    /** Asked again as the connection or the engine's state changes, and each time the form opens. */
    private val availability: Flow<AdjustAvailability> = draft.map { it.open }.distinctUntilChanged()
        .flatMapLatest { adjuster.maySave }
        .map { may -> AdjustAvailability(loaded = true, maySave = may, onlineOnlyMessage = if (may == false) adjuster.onlineOnlyMessage() else null) }
        .startedAgain(asked) { it.missing }
        .onStart { emit(AdjustAvailability()) }

    private val bookSaving = MutableStateFlow(false)
    private val bookDoneState = MutableStateFlow<BookDone?>(null)

    /** The alert after booking or changing the person's leave, until [bookDoneShown]. */
    val bookDone: StateFlow<BookDone?> = bookDoneState.asStateFlow()

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]), under the person's name. */
    override val failed: Flow<LateReason?>
        get() = combine(bookDoneState, draft) { booked, adjusting ->
            val name = (state.value as? PersonLeaveState.Ready)?.let { AnnualLeaveViewModel.nameOf(it.person) }
            when (booked) {
                is BookDone.Error -> booked.message?.let { LateReason.Words(it, name) } ?: LateReason.Own(R.string.person_leave_book_failed, name)
                BookDone.NotAllowed -> LateReason.Own(R.string.person_leave_book_not_allowed, name)
                BookDone.RulesUnavailable -> LateReason.NoRules(name)
                is BookDone.Saved, is BookDone.Removed, null -> when (val error = adjusting.error) {
                    null -> null
                    is AdjustError.Text -> LateReason.Words(error.text, name)
                    AdjustError.RulesUnavailable -> LateReason.NoRules(name)
                    AdjustError.NotSaved -> (words.value as? AdjustWords.Answer)?.words?.copy?.failed?.let { LateReason.Words(it, name) } ?: LateReason.NoRules(name)
                }
            }
        }

    override fun failedTold() {
        bookDoneState.value = null
        draft.update { it.copy(error = null) }
    }

    /** Asked again as the connection changes (iOS `.onlineOnly(isOnline:)`). */
    private val bookAvailability: Flow<BookAvailability> = booker.connection
        .map {
            val book = when (val blocked = booker.blocked()) {
                null -> BookAvailability(loaded = true)
                is PersonLeaveBookResult.OnlineOnly -> BookAvailability(loaded = true, message = blocked.message)
                else -> BookAvailability(loaded = true, rulesUnavailable = true)
            }
            val copy = booker.removeCopy()
            when (val blocked = booker.blocked(LeaveBookForOtherAction.REMOVE_FOR_OTHER)) {
                null -> book.copy(removeCopy = copy, removeRulesUnavailable = copy == null)
                is PersonLeaveBookResult.OnlineOnly -> book.copy(removeCopy = copy, removeMessage = blocked.message, removeRulesUnavailable = copy == null)
                else -> book.copy(removeCopy = copy, removeRulesUnavailable = true)
            }
        }
        .startedAgain(asked) { it.rulesUnavailable || it.removeRulesUnavailable }
        .onStart { emit(BookAvailability()) }

    private val formPage: Flow<PageState<PersonLeavePage>> = combine(state, draft, preview, availability, words) { s, d, p, a, w ->
        withForm(present(s), s, d, p, a, w)
    }

    val ui: StateFlow<PageState<PersonLeavePage>> = combine(formPage, state, bookSaving, bookAvailability) { page, s, saving, a ->
        withBook(page, s, saving, a)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, personId: String) {
        left = false
        if (source.value != null) return
        // The organisation region's bank holidays (`bankHolidaysForRegion`), as Annual leave's: the page shows at once
        // and is counted again as they arrive (iOS `OperativeAnnualLeaveCalendarView`). `platformConfig/app` gives the
        // `privatePay` switch for the balance's pay record, as My leave reads it.
        open(
            PersonLeaveData(
                shared.engine, shared.organization(session), shared.listener, session, shared.bankHolidays, shared.platformConfigSnapshots, viewModelScope,
            ),
            personId,
        )
    }

    internal fun open(reads: PersonLeaveReads, personId: String) {
        source.value = reads to personId
    }

    fun moveMonth(by: Int) {
        monthOffset.value += by
    }

    /** iOS: the month and the form's amount and reason are the view's own, so they go with it. A save that is running keeps its form. */
    override fun startAgain() {
        monthOffset.value = 0
        if (draft.value.saving) {
            left = true
            return
        }
        draft.value = AdjustDraft()
        reason = ""
    }

    /** "Adjust leave for this year" (iOS `isOpen = true`). */
    fun openAdjust() = draft.update { it.copy(open = true) }

    /** Cancel (iOS: closes the form and clears the error; the amount and reason stay, as iOS). */
    fun cancelAdjust() = draft.update { it.copy(open = false, error = null, told = null) }

    /** Add days / Take off days. */
    fun adjustAdds(adds: Boolean) = draft.update { it.copy(adds = adds) }

    /** The stepper's − / +: one `ANNUAL_LEAVE_ADJUSTMENT_STEP_DAYS` within the rulebook's least and most. Nothing without them. */
    fun stepAdjust(by: Int) {
        val steps = (words.value as? AdjustWords.Answer)?.words?.steps ?: return
        draft.update { it.copy(days = stepped(it.days, by, steps.step, steps.min, steps.max)) }
    }

    fun adjustReason(text: String) {
        reason = text
    }

    fun doneShown() {
        telling?.seen()
        telling = null
        doneState.value = null
    }

    fun bookDoneShown() {
        bookDoneState.value = null
    }

    /**
     * "Book leave" on the confirm alert (iOS `bookSelectedDay`): [slot] (`FULL DAY`, `AM`, `PM`) on [dayKey], approved,
     * by [PersonLeaveBooker]. Runs to its end even if the page closes.
     */
    fun book(dayKey: String, slot: String) {
        val basis = (state.value as? PersonLeaveState.Ready)?.book ?: return
        save(changed = false) { booker.book(basis, dayKey, slot) }
    }

    /** "Save change" on the confirm alert (iOS `saveBookingChange`): [recordId]'s slot becomes [slot]. */
    fun changeSlot(recordId: String, slot: String) {
        val ready = state.value as? PersonLeaveState.Ready ?: return
        val basis = ready.book ?: return
        val record = ready.records.firstOrNull { it.record.text("id") == recordId }?.record ?: return
        save(changed = true) { booker.changeSlot(basis, record, slot) }
    }

    /**
     * "Remove" on "Remove annual leave?" (iOS `removeApprovedBooking`): [recordId]'s whole record is deleted by
     * [PersonLeaveBooker.removeForOther] (online only, `canDecideLeave`), then "Success" / "Annual leave deleted.".
     */
    fun removeLeave(recordId: String) {
        val ready = state.value as? PersonLeaveState.Ready ?: return
        val basis = ready.book ?: return
        val record = ready.records.firstOrNull { it.record.text("id") == recordId }?.record ?: return
        save(changed = false, removing = true) { booker.removeForOther(basis, record) }
    }

    private fun save(changed: Boolean, removing: Boolean = false, write: suspend () -> PersonLeaveBookResult) {
        if (bookSaving.value) return
        bookSaving.value = true
        viewModelScope.launch {
            val result = try {
                withContext(NonCancellable) { write() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                PersonLeaveBookResult.Failed(if (removing) NotSaved.LEAVE_REMOVE else if (changed) NotSaved.LEAVE_CHANGE else null)
            }
            if (removing) Feedback.play(removalFeedbackFor(result)) else Feedback.saved(bookFeedbackFor(result))
            bookSaving.value = false
            val done = if (removing && result is PersonLeaveBookResult.Saved) {
                booker.removeCopy()?.let { BookDone.Removed(it.successTitle, it.removed) } ?: BookDone.RulesUnavailable
            } else {
                bookDoneOf(result, changed)
            }
            done?.let { bookDoneState.value = it }
        }
    }

    /**
     * Save adjustment (iOS `AnnualLeaveAdjustmentForm.save` → `saveAdjustment`): checked and written by
     * [AnnualLeaveAdjuster]; on success the form closes and resets and the "Success" alert says "Annual leave adjusted
     * for {name}.". The save runs to its end even if the page closes, so the admins are never left untold. With no answer
     * within the wait the form stays open and says so; pressing again never adds the days twice.
     */
    fun saveAdjust() {
        val ready = state.value as? PersonLeaveState.Ready ?: return
        val basis = ready.adjust ?: return
        val now = draft.value
        if (now.saving) return
        // Somebody is on the page again: they see what this Save comes to.
        left = false
        val sent = now.signedDays to reason
        val name = AnnualLeaveViewModel.nameOf(ready.person).orEmpty()
        draft.update { it.copy(saving = true, error = null, told = null) }
        viewModelScope.launch {
            val result = try {
                withContext(NonCancellable) { adjuster.save(basis, name, sent.first, sent.second) { late -> hear(late, sent) } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                LeaveAdjustResult.Failed(null)
            }
            show(result, sent)
        }
    }

    /**
     * The server answered after the wait: the open form shows it. Closed, by Cancel or with its page, the answer waits for
     * the next Save, and one that was not saved is told over the app (false). While the next Save is running it brings its own.
     */
    private suspend fun hear(late: LeaveAdjustResult.Answer, sent: Pair<Double, String>): Boolean {
        val shown = viewModelScope.async {
            if (draft.value.saving) return@async true
            if (left || !draft.value.open) return@async false
            show(late, sent)
            true
        }
        return try {
            shown.await()
        } catch (e: Exception) {
            false
        }
    }

    /** What the page does with [result], the answer about the days and reason [sent]. */
    private suspend fun show(result: LeaveAdjustResult, sent: Pair<Double, String>) {
        Feedback.saved(feedbackFor(result))
        val answer = result as? LeaveAdjustResult.Answer
        fun typedSince() = answer?.saved == true && !left && draft.value.open && draft.value.signedDays to reason != sent
        var typed: Boolean
        var said: Answered<String>?
        do {
            typed = typedSince()
            said = answer?.let { adjuster.message(it, typed) }
            // Typed in while the rulebook was asked: asked again.
        } while (typed != typedSince())
        val successTitle = (words.value as? AdjustWords.Answer)?.words?.copy?.successTitle
        val (next, done) = afterSave(result, draft.value, successTitle, said, typed)
        // A form whose page has closed goes with it, as the iPhone's: only what failed stays, to try again.
        val gone = left && next.error == null
        draft.value = if (gone) AdjustDraft() else next
        if (gone || done != null) reason = ""
        if (done != null) {
            telling = answer
            doneState.value = done
        } else if (typed && said != null) {
            answer?.seen()
        }
    }

    companion object {
        /** The feedback for a book or change (iOS: success, saved offline, or refused); nothing when nothing changed. */
        internal fun bookFeedbackFor(result: PersonLeaveBookResult): SaveFeedback? = when (result) {
            is PersonLeaveBookResult.Saved -> FeedbackDecision.save(succeeded = true, pendingSync = result.pendingSync)
            PersonLeaveBookResult.NothingToChange -> null
            else -> FeedbackDecision.save(succeeded = false)
        }

        /**
         * iOS `Feedback.play(removed, success: .leaveRemoved)` after removing someone's leave: removed → `LEAVE_REMOVED`,
         * held for sync → `SAVED_OFFLINE`, not removed → `ACTION_REFUSED`.
         */
        internal fun removalFeedbackFor(result: PersonLeaveBookResult): FeedbackEvent? = when (result) {
            is PersonLeaveBookResult.Saved -> if (result.pendingSync) FeedbackEvent.SAVED_OFFLINE else FeedbackEvent.LEAVE_REMOVED
            PersonLeaveBookResult.NothingToChange -> null
            else -> FeedbackEvent.ACTION_REFUSED
        }

        /** The alert for a book or change ([BookDone]); null when nothing changed (iOS disables Save then). */
        internal fun bookDoneOf(result: PersonLeaveBookResult, changed: Boolean): BookDone? = when (result) {
            is PersonLeaveBookResult.Saved -> BookDone.Saved(changed)
            PersonLeaveBookResult.NothingToChange -> null
            PersonLeaveBookResult.NotAllowed -> BookDone.NotAllowed
            is PersonLeaveBookResult.Refused -> BookDone.Error(result.message)
            is PersonLeaveBookResult.OnlineOnly -> BookDone.Error(result.message)
            is PersonLeaveBookResult.Failed -> BookDone.Error(result.message)
            PersonLeaveBookResult.RulesUnavailable -> BookDone.RulesUnavailable
        }

        /**
         * [page] with the book / change panels' state when [state] has a person to book for
         * ([PersonLeaveState.Ready.book]). Display only: whether the viewer may book is the rulebook's.
         */
        internal fun withBook(
            page: PageState<PersonLeavePage>,
            state: PersonLeaveState,
            saving: Boolean,
            availability: BookAvailability,
        ): PageState<PersonLeavePage> {
            val ready = page as? PageState.Ready ?: return page
            val shown = ready.value as? PersonLeavePage.Shown ?: return page
            val basis = (state as? PersonLeaveState.Ready)?.book ?: return page
            // Until the offline answer is in, the buttons wait (never pressed on a guess).
            val panel = BookPanelUi(
                personName = shown.name,
                mayBook = basis.mayBook,
                saving = saving || !availability.loaded,
                onlineOnlyMessage = availability.message,
                rulesUnavailable = availability.rulesUnavailable,
                removeCopy = availability.removeCopy,
                removeOnlineOnlyMessage = availability.removeMessage,
                removeRulesUnavailable = availability.removeRulesUnavailable,
            )
            return ready.copy(value = shown.copy(bookPanel = panel))
        }

        /**
         * Each approved day of the month (`leaveDayKind`'s `approvedFull` / `approvedHalf`, the deciding record its
         * `recordId`) with that record's slot (iOS `changePanel`: "21 Dec 2026 · currently AM").
         */
        internal fun approvedDays(state: PersonLeaveState.Ready): Map<String, ApprovedDayUi> =
            state.dayKinds.mapNotNull { (dayKey, answer) ->
                if (answer.text("kind")?.startsWith("approved") != true) return@mapNotNull null
                val recordId = answer.text("recordId") ?: return@mapNotNull null
                val record = state.records.firstOrNull { it.record.text("id") == recordId }?.record ?: return@mapNotNull null
                val slot = record.text("timeSlot")?.ifBlank { null } ?: return@mapNotNull null
                dayKey to ApprovedDayUi(dayKey, recordId, AnnualLeaveViewModel.day(dayKey), slot, removable = recordId in state.book?.removable.orEmpty())
            }.toMap()

        /**
         * The feedback for a save's result (iOS `saveAdjustment`): saved → success; not saved → refused; not known yet, or
         * an earlier one saved and nothing added now → nothing; a validation refusal → nothing (iOS returns before any
         * feedback, review L5); anything else → refused.
         */
        internal fun feedbackFor(result: LeaveAdjustResult): SaveFeedback? = when (result) {
            is LeaveAdjustResult.Answer -> when {
                result.outcome == NewRecordOutcome.SAVED && !result.kept -> FeedbackDecision.save(succeeded = true)
                result.outcome == NewRecordOutcome.NOT_SAVED -> FeedbackDecision.save(succeeded = false)
                else -> null
            }
            is LeaveAdjustResult.Refused -> null
            else -> FeedbackDecision.save(succeeded = false)
        }

        /** [days] moved [by] steps of [step], kept within [min] … [max] (the rulebook's numbers; arithmetic only). */
        internal fun stepped(days: Double, by: Int, step: Double, min: Double, max: Double): Double =
            (days + by * step).coerceIn(min, max)

        /**
         * The form and alert after a save: saved → the form closes and resets and the alert says the rulebook's
         * "Annual leave adjusted for {name}." under [successTitle], or [words] (`annualLeaveAdjustmentSaveMessage`) when an
         * earlier one was saved; with something else typed in it since ([typedSince]) the form stays open and says them.
         * Not known yet → the form stays open with the words; otherwise it stays open with the error.
         */
        internal fun afterSave(
            result: LeaveAdjustResult,
            current: AdjustDraft,
            successTitle: String?,
            words: Answered<String>? = null,
            typedSince: Boolean = false,
        ): Pair<AdjustDraft, AdjustDone?> {
            val kept = current.copy(saving = false, error = null, told = null)
            return when (result) {
                is LeaveAdjustResult.Answer -> when {
                    words == null -> kept.copy(error = AdjustError.RulesUnavailable) to null
                    result.outcome == NewRecordOutcome.NOT_SAVED -> kept.copy(error = words.value?.let(AdjustError::Text) ?: AdjustError.NotSaved) to null
                    !result.saved || typedSince -> kept.copy(told = words.value) to null
                    else -> AdjustDraft() to (words.value?.let(AdjustDone::EarlierSaved) ?: AdjustDone.Adjusted(successTitle, result.successMessage))
                }
                is LeaveAdjustResult.Refused -> kept.copy(error = AdjustError.Text(result.message)) to null
                is LeaveAdjustResult.OnlineOnly -> kept.copy(error = AdjustError.Text(result.message)) to null
                // No words from the server: "That adjustment could not be saved." (review L2), never the rules' message.
                is LeaveAdjustResult.Failed -> kept.copy(error = result.message?.let { AdjustError.Text(it) } ?: AdjustError.NotSaved) to null
                LeaveAdjustResult.NotSaved -> kept.copy(error = AdjustError.NotSaved) to null
                LeaveAdjustResult.RulesUnavailable -> kept.copy(error = AdjustError.RulesUnavailable) to null
            }
        }

        /**
         * [page] with the adjustment form when [state] offers one ([PersonLeaveState.Ready.adjust]) and the hero is
         * shown (iOS puts the form under `AnnualLeaveBalanceHero`). Display only: every figure is [preview]'s.
         */
        internal fun withForm(
            page: PageState<PersonLeavePage>,
            state: PersonLeaveState,
            draft: AdjustDraft,
            preview: AdjustPreview,
            availability: AdjustAvailability,
            words: AdjustWords = AdjustWords.Loading,
        ): PageState<PersonLeavePage> {
            val ready = page as? PageState.Ready ?: return page
            val shown = ready.value as? PersonLeavePage.Shown ?: return page
            val offered = state as? PersonLeaveState.Ready ?: return page
            val basis = offered.adjust ?: return page
            if (shown.balance !is BalanceUi.Shown) return page
            val answer = (preview as? AdjustPreview.Answer)?.preview
            val given = (words as? AdjustWords.Answer)?.words
            val steps = given?.steps
            val form = AdjustFormUi(
                personName = AnnualLeaveViewModel.nameOf(offered.person).orEmpty(),
                note = basis.note,
                open = draft.open,
                adds = draft.adds,
                // Whether a step stays within the rulebook's least and most; no steps yet, no stepping.
                canStepDown = steps != null && stepped(draft.days, -1, steps.step, steps.min, steps.max) != draft.days,
                canStepUp = steps != null && stepped(draft.days, 1, steps.step, steps.min, steps.max) != draft.days,
                title = given?.title,
                copy = given?.copy,
                noteHint = given?.noteHint,
                wordsMissing = words == AdjustWords.NoAnswer,
                label = answer?.label,
                remaining = answer?.text,
                belowZero = answer?.belowZero == true,
                previewMissing = preview == AdjustPreview.NoAnswer,
                saving = draft.saving,
                maySave = availability.maySave,
                onlineOnlyMessage = availability.onlineOnlyMessage,
                availabilityMissing = availability.missing,
                error = (draft.error as? AdjustError.Text)?.text,
                rulesUnavailable = draft.error == AdjustError.RulesUnavailable,
                notSaved = draft.error == AdjustError.NotSaved,
                told = draft.told,
            )
            return ready.copy(value = shown.copy(adjust = form))
        }

        /**
         * Each pending day of the month (`leaveDayKind`'s `pendingFull` / `pendingHalf`, the deciding record its
         * `recordId`) with that record, and "14 Dec 2026 · AM" (iOS `requestPanel`: the day, then the record's slot).
         */
        internal fun pendingDays(state: PersonLeaveState.Ready): Map<String, Pair<PendingDayUi, JsonObject>> =
            state.dayKinds.mapNotNull { (dayKey, answer) ->
                if (answer.text("kind")?.startsWith("pending") != true) return@mapNotNull null
                val recordId = answer.text("recordId") ?: return@mapNotNull null
                val record = state.records.firstOrNull { it.record.text("id") == recordId }?.record ?: return@mapNotNull null
                val text = listOfNotNull(AnnualLeaveViewModel.day(dayKey), record.text("timeSlot")?.ifBlank { null }).joinToString(" · ")
                dayKey to (PendingDayUi(dayKey, recordId, text) to record)
            }.toMap()

        /** One of the rulebook's lists, every word its own. */
        private fun listUi(list: LeavePageList) = LeaveListUi(
            list.title, list.emptyText, list.rows.map { LeaveListRow(it.id, it.title, it.slotText, it.status, it.statusText, it.tone) },
        )

        /** A record of the full list: its dates with their year (the list goes back years), slot, days and status word. */
        private fun recordRow(record: JsonObject, words: LeaveRecordWords): LeaveListRow {
            val start = AnnualLeaveViewModel.day(record.text("startDayKey"))
            val end = AnnualLeaveViewModel.day(record.text("endDayKey"))
            return LeaveListRow(
                id = record.text("id").orEmpty(),
                title = if (start == end) start else "$start – $end",
                slot = "${words.slotText} · ${words.daysText}",
                status = words.status.status,
                statusText = words.status.text,
                tone = words.status.tone,
            )
        }

        internal fun present(state: PersonLeaveState): PageState<PersonLeavePage> = when (state) {
            PersonLeaveState.Loading -> PageState.Loading
            PersonLeaveState.RulesUnavailable -> PageState.RulesUnavailable
            PersonLeaveState.NotOnTeam -> PageState.Ready(PersonLeavePage.NotOnTeam)
            is PersonLeaveState.Unread -> PageState.RecordUnread(state.why)
            is PersonLeaveState.Ready -> {
                val month = YearMonth.parse(state.monthKey)
                val pendingRows = pendingDays(state)
                PageState.Ready(
                    PersonLeavePage.Shown(
                        id = state.person.text("id").orEmpty(),
                        name = AnnualLeaveViewModel.nameOf(state.person).orEmpty(),
                        subtitle = state.row?.subtitle,
                        canOpenReport = state.canOpenReport,
                        monthTitle = month.format(AnnualLeaveViewModel.monthFormat),
                        leadingBlanks = month.atDay(1).dayOfWeek.value - 1,
                        days = AnnualLeaveViewModel.dayCells(state.dayKinds, state.todayKey, state.dayColours, state.bankHolidays, state.weekendDayKeys),
                        booked = listUi(state.lists.booked),
                        pending = listUi(state.lists.pending),
                        upcoming = listUi(state.lists.upcomingBooked),
                        records = state.records.map { row -> recordRow(row.record, state.recordWords.getValue(row.record.text("id").orEmpty())) },
                        holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
                        balance = AnnualLeaveViewModel.balance(state.balance),
                        pendingDays = pendingRows.mapValues { it.value.first },
                        pendingRecords = pendingRows.values.associate { (day, record) -> day.recordId to record },
                        approvedDays = approvedDays(state),
                        removable = state.book?.removable.orEmpty().toSet(),
                        trade = state.row?.tradeLabel.orEmpty(),
                    ),
                    offline = state.failedSources > 0,
                    unread = state.leaveUnread,
                )
            }
        }
    }
}
