package us.projectplanner.android.ui.offline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import us.projectplanner.android.data.offline.ActionGate

/** Whether an action may be saved now, by its rulebook id, asked again as the connection changes ([OfflineSyncViewModel.onlineOnly]). Null: nobody is there to ask. */
val LocalOnlineOnly = staticCompositionLocalOf<((actionId: String) -> Flow<ActionGate>)?> { null }

/**
 * Why a form for [actionId] cannot be saved now: `OFFLINE_ONLINE_ONLY_MESSAGE` while the phone is offline and the rulebook keeps
 * the action online only. A form holds its Save and says it beside it, and where Save is out of sight at first also at its
 * top, before anything is typed: there in a row that is always in the list, since one that comes and goes above a field
 * takes the keyboard away with every flicker of the signal. Null while it can be saved, and without a rulebook answer
 * (Save then says so itself).
 */
@Composable
internal fun onlineOnlyReason(actionId: String): String? {
    val ask = LocalOnlineOnly.current ?: return null
    val gate by remember(ask, actionId) { ask(actionId) }.collectAsStateWithLifecycle(null)
    return (gate as? ActionGate.Disabled)?.message
}
