package us.projectplanner.android.ui.leave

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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent

/*
 * Your own leave changes on My leave (web P57, rulebook 1.124.0): "Request cancellation" on an approved record and the
 * slot editor a half day opens (iOS `HolidayView.requestCancellation`, `HalfDayHolidayBookingEditorSheet`). Every
 * decision is [OwnLeaveChanger]'s, which asks the rulebook; this file holds the sheet, the alert and the toast.
 */

/** The slot editor (iOS `HalfDayHolidayBookingEditorSheet`): the record it changes and the slot picked in it. */
data class SlotEditorUi(val recordId: String, val slot: String)

/** What a change said, shown once. */
sealed interface LeaveChangeMessage {
    /** iOS `successMessage = "Leave updated."` after a slot change. */
    data object Updated : LeaveChangeMessage

    /** The "Error" alert: [text] the rulebook's or the server's words; null for "Couldn't load the rules — try again". */
    data class Error(val text: String?) : LeaveChangeMessage
}

/** The changes' part of My leave: the open editor, a change in flight, the last outcome. */
data class LeaveChangesUi(
    val editor: SlotEditorUi? = null,
    val busy: Boolean = false,
    val message: LeaveChangeMessage? = null,
)

/** What the changes' controls call. */
internal data class LeaveChangeActions(
    val onRequestCancellation: (String) -> Unit = {},
    val onSlot: (String) -> Unit = {},
    val onSave: () -> Unit = {},
    val onCloseEditor: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
)

/**
 * The state behind [LeaveChangesUi], kept by [AnnualLeaveViewModel]. [ready] is the page's latest state: the person's
 * records (by id) and their [LeaveRequestBasis]. A change runs to its end even if the page closes, so a cancellation
 * request is never left without its notice.
 */
class OwnLeaveChanges(
    private val changer: OwnLeaveChanger,
    private val scope: CoroutineScope,
    private val ready: () -> AnnualLeaveState.Ready?,
) {
    private val editor = MutableStateFlow<SlotEditorUi?>(null)
    private val busy = MutableStateFlow(false)
    private val message = MutableStateFlow<LeaveChangeMessage?>(null)

    val ui: StateFlow<LeaveChangesUi> = combine(editor, busy, message, ::LeaveChangesUi)
        .stateIn(scope, SharingStarted.Eagerly, LeaveChangesUi())

    /** A half day tapped: its record's editor opens on the stored slot (iOS `halfDayBookingEditor = b`). */
    fun openEditor(recordId: String) {
        val record = record(recordId) ?: return
        editor.value = SlotEditorUi(recordId, record.text("timeSlot") ?: return)
    }

    fun pickSlot(slot: String) {
        editor.update { it?.copy(slot = slot) }
    }

    fun closeEditor() {
        if (!busy.value) editor.value = null
    }

    fun messageShown() {
        message.value = null
    }

    /** The editor's Save: the slot change; the editor closes once it is saved (iOS keeps it open on an error). */
    fun saveSlot() {
        val open = editor.value ?: return
        start(open.recordId, fromEditor = true) { basis, record -> changer.changeSlot(basis, record, open.slot) }
    }

    /** "Request cancellation" on [recordId] (iOS `requestCancellation(for:)`): no toast, as iOS; an error alerts. */
    fun requestCancellation(recordId: String) {
        start(recordId, fromEditor = false) { basis, record -> changer.requestCancellation(basis, record) }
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
        scope.launch {
            val result = try {
                withContext(NonCancellable) { change(basis, record) }
            } finally {
                busy.value = false
            }
            Feedback.play(feedbackFor(result))
            settle(recordId, result, fromEditor)
        }
    }

    /** Shows [result]: a saved or unchanged slot closes its editor ("Leave updated." when saved); a failure alerts. */
    private fun settle(recordId: String, result: LeaveChangeResult, fromEditor: Boolean) {
        val editorOpen = fromEditor && editor.value?.recordId == recordId
        if (result is LeaveChangeResult.Saved || result == LeaveChangeResult.NothingToChange) {
            if (editorOpen) {
                editor.value = null
                if (result is LeaveChangeResult.Saved) message.value = LeaveChangeMessage.Updated
            }
        } else {
            message.value = errorFor(result)
        }
    }

    companion object {
        /** The alert for a change that was not saved. */
        internal fun errorFor(result: LeaveChangeResult): LeaveChangeMessage.Error = when (result) {
            is LeaveChangeResult.Refused -> LeaveChangeMessage.Error(result.message)
            is LeaveChangeResult.OnlineOnly -> LeaveChangeMessage.Error(result.message)
            is LeaveChangeResult.Failed -> LeaveChangeMessage.Error(result.message)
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
    }
}

/** The slots the editor offers, as iOS `HolidayTimeSlot.allCases` shows them (their stored words). */
internal val EDITOR_SLOTS = listOf(HolidayTimeSlot.FULL_DAY, HolidayTimeSlot.AM, HolidayTimeSlot.PM)

/** The changes' sheet, alert and toast over My leave. [modifier] places the toast. */
@Composable
internal fun OwnLeaveChangeOverlays(ui: LeaveChangesUi, actions: LeaveChangeActions, modifier: Modifier = Modifier) {
    ui.editor?.let { SlotEditorSheet(it, ui.busy, actions) }
    when (val message = ui.message) {
        LeaveChangeMessage.Updated -> UpdatedToast(actions.onMessageShown, modifier)
        is LeaveChangeMessage.Error -> AlertDialog(
            onDismissRequest = actions.onMessageShown,
            title = { Text(stringResource(R.string.leave_book_error_title)) },
            text = { Text(message.text ?: stringResource(R.string.engine_failed), modifier = Modifier.testTag("leave.change.error.text")) },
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
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = actions.onCloseEditor, enabled = !busy, modifier = Modifier.testTag("halfDayHolidayBookingEditor.cancel")) {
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

/** "Request cancellation" under an approved record (iOS `HolidayRowView`'s bordered caption button). */
@Composable
internal fun RequestCancellationButton(enabled: Boolean, tag: String, onClick: () -> Unit) {
    Text(
        stringResource(R.string.leave_request_cancellation),
        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(LeavePalette.Blue),
        modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).background(LeavePalette.Blue.copy(alpha = 0.12f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp).padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag),
    )
}

/** iOS's toast ("Leave updated."), as Book time off's, gone after 2.2 s. */
@Composable
private fun UpdatedToast(onShown: () -> Unit, modifier: Modifier) {
    LaunchedEffect(Unit) {
        delay(2_200L)
        onShown()
    }
    Text(
        stringResource(R.string.leave_slot_updated),
        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Card,
        modifier = modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(LeavePalette.Ink).padding(14.dp).testTag("leave.change.toast"),
    )
}
