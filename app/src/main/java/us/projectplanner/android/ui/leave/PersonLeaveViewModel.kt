package us.projectplanner.android.ui.leave

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
import us.projectplanner.android.data.AnnualLeaveAdjuster
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeaveAdjustBasis
import us.projectplanner.android.data.LeaveAdjustPreview
import us.projectplanner.android.data.LeaveAdjustResult
import us.projectplanner.android.data.PersonLeaveData
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.ui.feedback.SaveFeedback
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.YearMonth
import javax.inject.Inject

/** A Team person's leave page: shown, or not on the viewer's Team list. */
sealed interface PersonLeavePage {
    data object NotOnTeam : PersonLeavePage
    data class Shown(
        val id: String,
        val name: String,
        /** The stored email (iOS shows "Role · email"; the role hint is Swift-only, proposal P20). */
        val email: String?,
        /** The leave report can be opened (an account the viewer may see the leave history of: [PersonLeaveState.Ready.canOpenReport]). */
        val canOpenReport: Boolean,
        val monthTitle: String,
        val leadingBlanks: Int,
        val days: List<LeaveDayCell>,
        val records: List<LeaveRow>,
        /** Some bank holidays of the month or the records could not be loaded, so they are not counted: a notice. */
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
    ) : PersonLeavePage
}

/**
 * iOS `AnnualLeaveAdjustmentForm`: a button that opens it, then Add / Take off, the days, the reason, the line
 * "Remaining becomes …", the error and Cancel / Save. Every word and figure is the rulebook's except the form's own
 * labels (string resources, as iOS's). The reason is not here: the screen holds it as Compose state
 * ([PersonLeaveViewModel.reason]), so typing never waits on a flow.
 *
 * @property note `ANNUAL_LEAVE_ADJUSTMENT_NOTE`.
 * @property label `annualLeaveAdjustmentLabel` of the signed days ("+1 day"); null while it is asked (nothing shown).
 * @property remaining the days left after it (`annualLeaveBalance` with this adjustment), formatted; null while asked
 *   or without an answer. [belowZero]: that figure is under zero (shown red, as iOS; a display-only copy of Swift,
 *   known issue #190, P281).
 * @property previewMissing the engine gave no label or balance: "Couldn't load the rules — try again".
 * @property maySave `offlineAvailability`: the form may save now; false offline (iOS disables the control and shows
 *   [onlineOnlyMessage]); null while asked or without an answer.
 * @property availabilityMissing the engine gave no `offlineAvailability` (or no online-only words offline): the
 *   control stays off and "Couldn't load the rules — try again" shows under it.
 * @property error `annualLeaveAdjustmentValidationError`'s words, the server's, or null; [rulesUnavailable] for
 *   "Couldn't load the rules — try again", [notSaved] for "That adjustment could not be saved."
 */
data class AdjustFormUi(
    val personName: String,
    val note: String,
    val open: Boolean = false,
    val adds: Boolean = true,
    val canStepDown: Boolean = true,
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
)

/** The form's live line as asked of the rulebook: still asking, its answer, or no answer. */
internal sealed interface AdjustPreview {
    data object Loading : AdjustPreview
    data class Answer(val preview: LeaveAdjustPreview) : AdjustPreview
    data object NoAnswer : AdjustPreview
}

/** `offlineAvailability` for the form: [loaded] once the engine was asked; [maySave] null without an answer. */
internal data class AdjustAvailability(val loaded: Boolean = false, val maySave: Boolean? = null, val onlineOnlyMessage: String? = null)

/** The form's own state, as iOS's `@State` (`isOpen`, `adds`, `days`, `isSaving`, `errorText`; the reason is Compose state). */
internal data class AdjustDraft(
    val open: Boolean = false,
    val adds: Boolean = true,
    /** The days in half-day steps (iOS `Stepper(step: 0.5)` from 1): 2 is one day. Never below one step. */
    val halfDays: Int = 2,
    val saving: Boolean = false,
    val error: AdjustError? = null,
) {
    /** The signed days the rulebook is asked about (iOS `signedDays`). */
    val signedDays: Double get() = (if (adds) halfDays else -halfDays) * HALF_DAY

    companion object {
        /** One step of the stepper: half a day (iOS `step: 0.5`), the unit `annualLeaveAdjustmentValidationError` checks. */
        const val HALF_DAY = 0.5
    }
}

/** Why the last Save did not save (shown in the form, as iOS `errorText`). */
internal sealed interface AdjustError {
    data class Text(val text: String) : AdjustError
    data object RulesUnavailable : AdjustError
    data object NotSaved : AdjustError
}

/** The alert after a save. */
sealed interface AdjustDone {
    /** "Success" / "Annual leave adjusted for {name}." (iOS `successMessage`): the server has it. */
    data class Adjusted(val personName: String) : AdjustDone

    /**
     * Saved on this phone, not yet confirmed: the rulebook's `PENDING_SYNC_MESSAGE` in place of "Success" ([message]
     * null: no answer, "Couldn't load the rules — try again"). A later refusal raises the app's "Change not saved" alert.
     */
    data class PendingSync(val message: String?) : AdjustDone
}

/** A Team person's leave calendar (iOS `OperativeAnnualLeaveCalendarView`), read only. Every answer is [PersonLeaveData]'s. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PersonLeaveViewModel @Inject constructor(
    private val adjuster: AnnualLeaveAdjuster,
) : ViewModel() {
    private val source = MutableStateFlow<Pair<PersonLeaveData, String>?>(null)
    private val monthOffset = MutableStateFlow(0)
    private val draft = MutableStateFlow(AdjustDraft())
    private val doneState = MutableStateFlow<AdjustDone?>(null)

    /** The reason as typed: synchronous Compose state (review L7), read at Save. */
    var reason by mutableStateOf("")
        private set

    /** The "Success" alert after a save, until [doneShown]. */
    val done: StateFlow<AdjustDone?> = doneState.asStateFlow()

    private val state: StateFlow<PersonLeaveState> = combine(source, monthOffset) { s, m -> s to m }
        .flatMapLatest { (s, m) -> s?.first?.state(s.second, m) ?: flowOf(PersonLeaveState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PersonLeaveState.Loading)

    private val basis: Flow<LeaveAdjustBasis?> = state.map { (it as? PersonLeaveState.Ready)?.adjust }.distinctUntilChanged()

    /** The label and "Remaining becomes" for the signed days, asked again as they or the balance change. */
    private val preview: Flow<AdjustPreview> = combine(basis, draft.map { it.signedDays }.distinctUntilChanged()) { b, d -> b to d }
        .transformLatest { (b, d) ->
            // Loading first, so a stale label never stands for the new amount.
            emit(AdjustPreview.Loading)
            if (b != null) emit(adjuster.preview(b, d)?.let { AdjustPreview.Answer(it) } ?: AdjustPreview.NoAnswer)
        }

    /** Asked again as the connection or the engine's state changes, and each time the form opens. */
    private val availability: Flow<AdjustAvailability> = draft.map { it.open }.distinctUntilChanged()
        .flatMapLatest { adjuster.maySave }
        .map { may -> AdjustAvailability(loaded = true, maySave = may, onlineOnlyMessage = if (may == false) adjuster.onlineOnlyMessage() else null) }
        .onStart { emit(AdjustAvailability()) }

    val ui: StateFlow<PageState<PersonLeavePage>> = combine(state, draft, preview, availability) { s, d, p, a ->
        withForm(present(s), s, d, p, a)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, personId: String) {
        if (source.value != null) return
        // The organisation region's bank holidays (`bankHolidaysForRegion`), as Annual leave's: the page shows at once
        // and is counted again as they arrive (iOS `OperativeAnnualLeaveCalendarView`). `platformConfig/app` gives the
        // `privatePay` switch for the balance's pay record, as My leave reads it.
        source.value = PersonLeaveData(
            shared.engine, shared.organization(session), shared.listener, session, shared.bankHolidays, shared.platformConfigSnapshots, viewModelScope,
        ) to personId
    }

    fun moveMonth(by: Int) {
        monthOffset.value += by
    }

    /** "Adjust leave for this year" (iOS `isOpen = true`). */
    fun openAdjust() = draft.update { it.copy(open = true) }

    /** Cancel (iOS: closes the form and clears the error; the amount and reason stay, as iOS). */
    fun cancelAdjust() = draft.update { it.copy(open = false, error = null) }

    /** Add days / Take off days. */
    fun adjustAdds(adds: Boolean) = draft.update { it.copy(adds = adds) }

    /** The stepper's − / + (one half-day step; never below one step, as iOS's `in: 0.5...`). */
    fun stepAdjust(by: Int) = draft.update { it.copy(halfDays = (it.halfDays + by).coerceAtLeast(1)) }

    fun adjustReason(text: String) {
        reason = text
    }

    fun doneShown() {
        doneState.value = null
    }

    /**
     * Save adjustment (iOS `AnnualLeaveAdjustmentForm.save` → `saveAdjustment`): checked and written by
     * [AnnualLeaveAdjuster]; on success the form closes and resets and the "Success" alert says "Annual leave adjusted
     * for {name}.". The save runs to its end even if the page closes, so the admins are never left untold.
     */
    fun saveAdjust() {
        val ready = state.value as? PersonLeaveState.Ready ?: return
        val basis = ready.adjust ?: return
        val now = draft.value
        if (now.saving) return
        val typed = reason
        val name = AnnualLeaveViewModel.nameOf(ready.person).orEmpty()
        draft.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            val result = try {
                withContext(NonCancellable) { adjuster.save(basis, name, now.signedDays, typed) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                LeaveAdjustResult.Failed(e.message)
            }
            Feedback.saved(feedbackFor(result))
            val (next, done) = afterSave(result, draft.value, name)
            draft.value = next
            if (result is LeaveAdjustResult.Saved) reason = ""
            if (done != null) doneState.value = done
        }
    }

    companion object {
        /**
         * The feedback for a save's result (iOS `saveAdjustment`): saved → success; held for sync → saved offline; a
         * validation refusal → nothing (iOS returns before any feedback, review L5); anything else → refused.
         */
        internal fun feedbackFor(result: LeaveAdjustResult): SaveFeedback? = when (result) {
            is LeaveAdjustResult.Saved -> FeedbackDecision.save(succeeded = true, pendingSync = result.pendingSync)
            is LeaveAdjustResult.Refused -> null
            else -> FeedbackDecision.save(succeeded = false)
        }

        /**
         * The form and alert after a save: saved → the form closes and resets and the alert says "Annual leave adjusted
         * for {name}." (held for sync: `PENDING_SYNC_MESSAGE` instead); otherwise the form stays open with the error.
         */
        internal fun afterSave(result: LeaveAdjustResult, current: AdjustDraft, personName: String): Pair<AdjustDraft, AdjustDone?> {
            val kept = current.copy(saving = false)
            return when (result) {
                is LeaveAdjustResult.Saved -> AdjustDraft() to
                    if (result.pendingSync) AdjustDone.PendingSync(result.pendingMessage) else AdjustDone.Adjusted(personName)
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
        ): PageState<PersonLeavePage> {
            val ready = page as? PageState.Ready ?: return page
            val shown = ready.value as? PersonLeavePage.Shown ?: return page
            val offered = state as? PersonLeaveState.Ready ?: return page
            val basis = offered.adjust ?: return page
            if (shown.balance !is BalanceUi.Shown) return page
            val answer = (preview as? AdjustPreview.Answer)?.preview
            val form = AdjustFormUi(
                personName = AnnualLeaveViewModel.nameOf(offered.person).orEmpty(),
                note = basis.note,
                open = draft.open,
                adds = draft.adds,
                canStepDown = draft.halfDays > 1,
                label = answer?.label,
                remaining = answer?.let { AnnualLeaveViewModel.days(it.remaining) },
                belowZero = answer != null && answer.remaining < 0.0,
                previewMissing = preview == AdjustPreview.NoAnswer,
                saving = draft.saving,
                maySave = availability.maySave,
                onlineOnlyMessage = availability.onlineOnlyMessage,
                availabilityMissing = availability.loaded &&
                    (availability.maySave == null || (availability.maySave == false && availability.onlineOnlyMessage == null)),
                error = (draft.error as? AdjustError.Text)?.text,
                rulesUnavailable = draft.error == AdjustError.RulesUnavailable,
                notSaved = draft.error == AdjustError.NotSaved,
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

        internal fun present(state: PersonLeaveState): PageState<PersonLeavePage> = when (state) {
            PersonLeaveState.Loading -> PageState.Loading
            PersonLeaveState.RulesUnavailable -> PageState.RulesUnavailable
            PersonLeaveState.NotOnTeam -> PageState.Ready(PersonLeavePage.NotOnTeam)
            is PersonLeaveState.Ready -> {
                val month = YearMonth.parse(state.monthKey)
                val pending = pendingDays(state)
                PageState.Ready(
                    PersonLeavePage.Shown(
                        id = state.person.text("id").orEmpty(),
                        name = AnnualLeaveViewModel.nameOf(state.person).orEmpty(),
                        email = state.person.text("email")?.takeIf(String::isNotBlank),
                        canOpenReport = state.canOpenReport,
                        monthTitle = month.format(AnnualLeaveViewModel.monthFormat),
                        leadingBlanks = month.atDay(1).dayOfWeek.value - 1,
                        days = AnnualLeaveViewModel.dayCells(state.dayKinds, state.todayKey, state.bankHolidays, state.weekendDayKeys),
                        records = state.records.map { AnnualLeaveViewModel.row(it.record, null, it.days) },
                        holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
                        balance = AnnualLeaveViewModel.balance(state.balance),
                        pendingDays = pending.mapValues { it.value.first },
                        pendingRecords = pending.values.associate { (day, record) -> day.recordId to record },
                    ),
                    offline = state.failedSources > 0,
                )
            }
        }
    }
}
