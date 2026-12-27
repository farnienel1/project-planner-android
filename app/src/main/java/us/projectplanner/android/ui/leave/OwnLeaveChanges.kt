package us.projectplanner.android.ui.leave

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.AnnualLeaveState
import us.projectplanner.android.data.LeaveChangeResult
import us.projectplanner.android.data.LeaveRequestBasis
import us.projectplanner.android.data.OwnLeaveChanger
import us.projectplanner.android.rulebook.HolidayTimeSlot
import us.projectplanner.android.rulebook.OwnLeaveRemoveCopy
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import us.projectplanner.android.data.LateReason

/*
 * Your own leave changes on My leave (web P57, rulebook 1.124.0): "Request cancellation" on an approved record and the
 * slot editor a half day opens (iOS `HolidayView.requestCancellation`, `HalfDayHolidayBookingEditorSheet`), and a
 * self-booker's "Remove" after "Remove this booking?" (rulebook 1.133.0, P300; iOS `HolidayView.removeOwnLeave`,
 * `OwnLeaveRemoveConfirmation`). Every decision is [OwnLeaveChanger]'s, which asks the rulebook; this file holds the
 * sheet, the alerts and the toast.
 */

/** The slot editor (iOS `HalfDayHolidayBookingEditorSheet`): the record it changes and the slot picked in it. */
data class SlotEditorUi(val recordId: String, val slot: String)

/** "Remove this booking?" for one record: the rulebook's words (`OWN_LEAVE_REMOVE_COPY`) and the row's dates. */
data class RemoveConfirmUi(val recordId: String, val dates: String, val copy: OwnLeaveRemoveCopy)

/** What a change said, shown once. */
sealed interface LeaveChangeMessage {
    /** iOS `successMessage = "Leave updated."` after a slot change. */
    data object Updated : LeaveChangeMessage

    /** iOS `successMessage` after a removal: `ownLeaveRemoveOutcomeText`'s words, in the same toast; also those for one that failed ([removed] false). */
    data class Removal(val text: String, val removed: Boolean = true) : LeaveChangeMessage

    /** The "Error" alert: [text] the rulebook's or the server's words; null for [words], by default "Couldn't load the rules — try again". */
    data class Error(val text: String?, @param:StringRes val words: Int = R.string.engine_failed) : LeaveChangeMessage

    /** As [BookMessage.forNextVisit]: "Leave updated." goes with its page; an error, or that leave was not removed, is still told. */
    fun forNextVisit(): LeaveChangeMessage? = takeIf { it is Error || (it is Removal && !it.removed) }
}

/** The changes' part of My leave: the open editor, a change in flight, the last outcome. */
data class LeaveChangesUi(
    val editor: SlotEditorUi? = null,
    val busy: Boolean = false,
    val message: LeaveChangeMessage? = null,
    /** "Remove this booking?" is open (iOS `pendingOwnRemoval`). */
    val confirmRemove: RemoveConfirmUi? = null,
)

/** What the changes' controls call. */
internal data class LeaveChangeActions(
    val onRequestCancellation: (String) -> Unit = {},
    val onSlot: (String) -> Unit = {},
    val onSave: () -> Unit = {},
    val onCloseEditor: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
    /** A row's "Remove" (the record id and the row's dates): opens "Remove this booking?". */
    val onRemove: (String, String) -> Unit = { _, _ -> },
    val onConfirmRemove: () -> Unit = {},
    val onKeep: () -> Unit = {},
)

/**
 * The state behind [LeaveChangesUi], kept by [AnnualLeaveViewModel]. [ready] is the page's latest state: the person's
 * records (by id) and their [LeaveRequestBasis]. A change runs to its end even if the page closes, so a cancellation
 * request is never left without its notice.
 */
class OwnLeaveChanges(
    private val changer: OwnLeaveChanger,
    private val scope: CoroutineScope,
    /** Says "Already booked", as a tap on a half day that may not be changed does ([DayTooltip.AlreadyBooked]). */
    private val alreadyBooked: () -> Unit,
    private val ready: () -> AnnualLeaveState.Ready?,
) {
    private val editor = MutableStateFlow<SlotEditorUi?>(null)
    private val busy = MutableStateFlow(false)
    private val message = MutableStateFlow<LeaveChangeMessage?>(null)
    private val removal = MutableStateFlow<RemoveConfirmUi?>(null)

    val ui: StateFlow<LeaveChangesUi> = combine(editor, busy, message, removal, ::LeaveChangesUi)
        .stateIn(scope, SharingStarted.Eagerly, LeaveChangesUi())

    /** Why the last change was not saved, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
    val failed: Flow<LateReason?> = message.map { said ->
        when (said) {
            is LeaveChangeMessage.Error -> said.text?.let { LateReason.Words(it) } ?: if (said.words == R.string.engine_failed) LateReason.NoRules() else LateReason.Own(said.words)
            is LeaveChangeMessage.Removal -> if (said.removed) null else LateReason.Words(said.text)
            LeaveChangeMessage.Updated, null -> null
        }
    }

    /** Counts editors opened and closed, so a late answer closes only the editor that saved. */
    private var opened = 0

    /** A half day tapped: its record's editor opens on the stored slot (iOS `halfDayBookingEditor = b`). */
    fun openEditor(recordId: String) {
        val record = record(recordId) ?: return
        opened++
        editor.value = SlotEditorUi(recordId, record.text("timeSlot") ?: return)
    }

    fun pickSlot(slot: String) {
        editor.update { it?.copy(slot = slot) }
    }

    /** Cancel and back: also while the change is being saved, which carries on (iOS's Cancel is never greyed out). */
    fun closeEditor() {
        opened++
        editor.value = null
    }

    fun messageShown() {
        message.value = null
    }

    /** Counts the page's visits ([tell]). */
    private var visit = 0

    /** Says [said] about what was asked on the visit [asked]. Once that page has closed only why it was not saved ([LeaveChangeMessage.forNextVisit]). */
    private fun tell(said: LeaveChangeMessage, asked: Int) {
        (if (asked == visit) said else said.forNextVisit())?.let { message.value = it }
    }

    /** The page closed: its editor, question and toast go with it. */
    fun startAgain() {
        visit++
        closeEditor()
        keep()
        message.update { it?.forNextVisit() }
    }

    /**
     * The editor's Save: the slot change; the editor closes once it is saved (iOS keeps it open on an error). One approved
     * while its editor was open may not be changed any more ([AnnualLeaveState.Ready.fixedSlotRecordIds]): nothing is sent,
     * and it answers as a tap on that day does now.
     */
    fun saveSlot() {
        val open = editor.value ?: return
        if (!busy.value && ready()?.fixedSlotRecordIds.orEmpty().contains(open.recordId)) {
            closeEditor()
            alreadyBooked()
            return
        }
        start(open.recordId, fromEditor = true) { basis, record -> changer.changeSlot(basis, record, open.slot) }
    }

    /** "Request cancellation" on [recordId] (iOS `requestCancellation(for:)`): no toast, as iOS; an error alerts. */
    fun requestCancellation(recordId: String) {
        start(recordId, fromEditor = false) { basis, record -> changer.requestCancellation(basis, record) }
    }

    /**
     * A row's "Remove" (offered only where `ownLeaveRowAction` answered `remove`): "Remove this booking?" in the
     * rulebook's words. Without them nothing is asked and the error alert says the rules could not be loaded.
     */
    fun askRemove(recordId: String, dates: String) {
        if (busy.value || record(recordId) == null) return
        val asked = visit
        scope.launch {
            val copy = changer.removeCopy()
            // The page has closed meanwhile: nothing was asked yet.
            if (asked != visit) return@launch
            if (copy == null) message.value = LeaveChangeMessage.Error(null) else removal.value = RemoveConfirmUi(recordId, dates, copy)
        }
    }

    /** "Keep it": nothing is written. */
    fun keep() {
        removal.value = null
    }

    /**
     * "Remove" in the alert (iOS `removeOwnLeave`): the removal, then `ownLeaveRemoveOutcomeText`'s words in the toast —
     * "Annual leave removed." only once the server confirmed it. Offline and online only (should the rulebook say so):
     * the error alert with `OFFLINE_ONLINE_ONLY_MESSAGE`, as iOS.
     */
    fun confirmRemove() {
        val open = removal.value ?: return
        removal.value = null
        if (busy.value) return
        val basis = ready()?.request
        val record = record(open.recordId)
        if (basis == null || record == null) {
            message.value = LeaveChangeMessage.Error(null)
            return
        }
        busy.value = true
        val asked = visit
        scope.launch {
            val (result, text) = try {
                withContext(NonCancellable) {
                    val result = changer.removeOwn(basis, record)
                    result to changer.removeOutcomeText(result)
                }
            } finally {
                busy.value = false
            }
            Feedback.play(removalFeedbackFor(result))
            tell(text?.let { LeaveChangeMessage.Removal(it, removed = result is LeaveChangeResult.Saved) } ?: errorFor(result), asked)
        }
    }

    private fun record(id: String): JsonObject? = ready()?.mine?.firstOrNull { it.record.text("id") == id }?.record

    /** Runs [change] on [recordId]'s record, one change at a time. */
    private fun start(recordId: String, fromEditor: Boolean, change: suspend (LeaveRequestBasis, JsonObject) -> LeaveChangeResult) {
        if (busy.value) return
        val state = ready()
        val basis = state?.request
        val record = record(recordId)
        if (basis == null || record == null) {
            message.value = LeaveChangeMessage.Error(null)
            return
        }
        busy.value = true
        val mine = opened
        val asked = visit
        scope.launch {
            val result = try {
                withContext(NonCancellable) { change(basis, record) }
            } finally {
                busy.value = false
            }
            Feedback.play(feedbackFor(result))
            settle(result, fromEditor, open = opened == mine, asked)
        }
    }

    /**
     * Shows [result]: a saved or unchanged slot closes its editor when still [open] ("Leave updated." when saved, also when
     * it was closed meanwhile, as iOS); a failure alerts either way.
     */
    private fun settle(result: LeaveChangeResult, fromEditor: Boolean, open: Boolean, asked: Int) {
        if (result is LeaveChangeResult.Saved || result == LeaveChangeResult.NothingToChange) {
            if (fromEditor) {
                if (open) editor.value = null
                if (result is LeaveChangeResult.Saved) tell(LeaveChangeMessage.Updated, asked)
            }
        } else {
            tell(errorFor(result), asked)
        }
    }

    companion object {
        /** The alert for a change that was not saved. */
        internal fun errorFor(result: LeaveChangeResult): LeaveChangeMessage.Error = when (result) {
            is LeaveChangeResult.Refused -> LeaveChangeMessage.Error(result.message)
            is LeaveChangeResult.OnlineOnly -> LeaveChangeMessage.Error(result.message)
            is LeaveChangeResult.Failed -> LeaveChangeMessage.Error(result.message)
            LeaveChangeResult.FiguresLoading -> LeaveChangeMessage.Error(null, R.string.leave_figures_loading)
            is LeaveChangeResult.Saved, LeaveChangeResult.NothingToChange, LeaveChangeResult.RulesUnavailable -> LeaveChangeMessage.Error(null)
        }

        /**
         * iOS `Feedback.play(FeedbackDecision.leaveEvent(pendingSync:success: .leaveEdited))` for both changes (owner
         * decision 5): saved → `LEAVE_EDITED`, Pending sync → `SAVED_OFFLINE`, not saved → `ACTION_REFUSED`; nothing
         * written → nothing.
         */
        internal fun feedbackFor(result: LeaveChangeResult): FeedbackEvent? = when (result) {
            is LeaveChangeResult.Saved -> if (result.pendingSync) FeedbackEvent.SAVED_OFFLINE else FeedbackEvent.LEAVE_EDITED
            LeaveChangeResult.NothingToChange -> null
            else -> FeedbackEvent.ACTION_REFUSED
        }

        /**
         * iOS `Feedback.play(result, success: .leaveRemoved)` after a removal (owner decision 5): removed →
         * `LEAVE_REMOVED`, Pending sync → `SAVED_OFFLINE`, not removed → `ACTION_REFUSED`.
         */
        internal fun removalFeedbackFor(result: LeaveChangeResult): FeedbackEvent? = when (result) {
            is LeaveChangeResult.Saved -> if (result.pendingSync) FeedbackEvent.SAVED_OFFLINE else FeedbackEvent.LEAVE_REMOVED
            LeaveChangeResult.NothingToChange -> null
            else -> FeedbackEvent.ACTION_REFUSED
        }
    }
}

/** The slots the editor offers, as iOS `HolidayTimeSlot.allCases` shows them (their stored words). */
internal val EDITOR_SLOTS = listOf(HolidayTimeSlot.FULL_DAY, HolidayTimeSlot.AM, HolidayTimeSlot.PM)

/** The changes' sheet, alert and toast over My leave. [modifier] places the toast. */
@Composable
internal fun OwnLeaveChangeOverlays(ui: LeaveChangesUi, actions: LeaveChangeActions, modifier: Modifier = Modifier) {
    ui.editor?.let { SlotEditorSheet(it, ui.busy, actions) }
    ui.confirmRemove?.let { RemoveConfirmation(it, actions) }
    when (val message = ui.message) {
        LeaveChangeMessage.Updated -> UpdatedToast(stringResource(R.string.leave_slot_updated), actions.onMessageShown, modifier)
        is LeaveChangeMessage.Removal -> UpdatedToast(message.text, actions.onMessageShown, modifier)
        is LeaveChangeMessage.Error -> if (!LocalAppLockCovering.current) AlertDialog(
            onDismissRequest = actions.onMessageShown,
            title = { Text(stringResource(R.string.leave_book_error_title)) },
            text = { Text(message.text ?: stringResource(message.words), modifier = Modifier.testTag("leave.change.error.text")) },
            confirmButton = {
                TextButton(onClick = actions.onMessageShown, modifier = Modifier.testTag("leave.change.ok")) { Text(stringResource(R.string.ok)) }
            },
            modifier = Modifier.testTag("leave.change.error"),
        )
        null -> Unit
    }
}

/**
 * iOS `HalfDayHolidayBookingEditorSheet`: "Update booking", the Duration picker (FULL DAY, AM, PM, inline), its footer,
 * Cancel and Save.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SlotEditorSheet(editor: SlotEditorUi, busy: Boolean, actions: LeaveChangeActions) {
    ModalBottomSheet(
        onDismissRequest = actions.onCloseEditor,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("halfDayHolidayBookingEditor"),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = actions.onCloseEditor, modifier = Modifier.testTag("halfDayHolidayBookingEditor.cancel")) {
                    Text(stringResource(R.string.cancel))
                }
                Text(
                    stringResource(R.string.leave_slot_editor_title),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = LeavePalette.Ink,
                    modifier = Modifier.weight(1f).testTag("halfDayHolidayBookingEditor.title"),
                    textAlign = TextAlign.Center,
                )
                if (busy) {
                    CircularProgressIndicator(Modifier.padding(horizontal = 16.dp).size(20.dp).testTag("halfDayHolidayBookingEditor.saving"), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = actions.onSave, modifier = Modifier.testTag("halfDayHolidayBookingEditor.save")) {
                        Text(stringResource(R.string.leave_slot_editor_save), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Text(
                stringResource(R.string.leave_slot_editor_duration),
                style = MaterialTheme.typography.labelLarge, color = LeavePalette.Ink2,
                modifier = Modifier.padding(top = 4.dp),
            )
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LeavePalette.Card).testTag("halfDayHolidayBookingEditor.duration"),
            ) {
                EDITOR_SLOTS.forEach { slot ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = editor.slot == slot, enabled = !busy, role = Role.RadioButton) { actions.onSlot(slot) }
                            .padding(horizontal = 12.dp).testTag("halfDayHolidayBookingEditor.slot.$slot"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = editor.slot == slot, onClick = null, enabled = !busy)
                        Spacer(Modifier.width(8.dp))
                        Text(slot, style = MaterialTheme.typography.bodyLarge, color = LeavePalette.Ink)
                    }
                }
            }
            Text(
                stringResource(R.string.leave_slot_editor_footer),
                style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2,
                modifier = Modifier.testTag("halfDayHolidayBookingEditor.footer"),
            )
        }
    }
}

/**
 * iOS `OwnLeaveRemoveConfirmation`: "Remove this booking?" with the row's dates, Remove (destructive) and Keep it, all
 * in the rulebook's words (`OWN_LEAVE_REMOVE_COPY`).
 */
@Composable
private fun RemoveConfirmation(confirm: RemoveConfirmUi, actions: LeaveChangeActions) {
    AlertDialog(
        onDismissRequest = actions.onKeep,
        title = { Text(confirm.copy.confirmTitle, modifier = Modifier.testTag("leave.removeOwn.title")) },
        text = { Text(confirm.dates, modifier = Modifier.testTag("leave.removeOwn.dates")) },
        confirmButton = {
            TextButton(onClick = actions.onConfirmRemove, modifier = Modifier.testTag("leave.removeOwn.confirm")) {
                Text(confirm.copy.confirmLabel, color = PPInk.RedText, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onKeep, modifier = Modifier.testTag("leave.removeOwn.keep")) { Text(confirm.copy.keepLabel) }
        },
        modifier = Modifier.testTag("leave.removeOwn"),
    )
}

/** "Request cancellation" under an approved record (iOS `HolidayRowView`'s bordered caption button). */
@Composable
internal fun RequestCancellationButton(enabled: Boolean, tag: String, onClick: () -> Unit) =
    OwnLeaveRowButton(stringResource(R.string.leave_request_cancellation), enabled, tag, onClick)

/** A self-booker's "Remove" under their record (iOS `HolidayRowView` with `actionTitle: "Remove"`, the same button). */
@Composable
internal fun RemoveOwnLeaveButton(enabled: Boolean, tag: String, onClick: () -> Unit) =
    OwnLeaveRowButton(stringResource(R.string.leave_remove_own), enabled, tag, onClick)

/** iOS `HolidayRowView`'s bordered caption action button. */
@Composable
private fun OwnLeaveRowButton(label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(LeavePalette.Blue),
        modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).background(LeavePalette.Blue.copy(alpha = 0.12f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp).padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag),
    )
}

/** iOS's toast ("Leave updated.", or a removal's words), as Book time off's, gone after 2.2 s. */
@Composable
private fun UpdatedToast(text: String, onShown: () -> Unit, modifier: Modifier) {
    LaunchedEffect(text) {
        delay(2_200L)
        onShown()
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Card,
        modifier = modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(LeavePalette.Ink).padding(14.dp).spokenWhenItAppears().testTag("leave.change.toast"),
    )
}
