package us.projectplanner.android.ui.booking

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingDeleteOfflineAction

/**
 * Keeps an open editor's trash in step with the connection (iOS `deleteDisabledReason`, spec §1.2 item 2): the
 * rulebook's offline action for this collection's delete (`bookingDeleteOfflineAction`: `booking.delete` or
 * `booking.delete_subcontractor`), asked through [OfflineGate] (`offlineAvailability`) each time [online] changes. An
 * online-only delete while offline greys the trash out with `OFFLINE_ONLINE_ONLY_MESSAGE`; anything else leaves it as
 * `bookingRemoveAction` said. With no rulebook answer the trash stays as it is and [us.projectplanner.android.data.BookingEditor.delete]
 * itself answers (it asks the same rules before it writes anything).
 *
 * Runs in [scope] (the editor's own, cancelled when it closes).
 */
fun followDeleteGate(
    scope: CoroutineScope,
    engine: RulebookEngine,
    gate: OfflineGate,
    online: Flow<Boolean>,
    controller: BookingEditorController,
): Job = scope.launch {
    if (!controller.target.canDelete) return@launch
    val action = engine.bookingDeleteOfflineAction(controller.target.booking.collection) ?: return@launch
    online.collectLatest { isOnline ->
        when (val answer = gate.gate(action, isOnline)) {
            ActionGate.Enabled -> controller.setDeleteDisabledReason(null)
            is ActionGate.Disabled -> controller.setDeleteDisabledReason(answer.message)
            ActionGate.RulesUnavailable -> Unit
        }
    }
}
