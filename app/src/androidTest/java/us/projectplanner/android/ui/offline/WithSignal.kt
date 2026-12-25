package us.projectplanner.android.ui.offline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.components.LocalPhoneOnline

/** `OFFLINE_ONLINE_ONLY_MESSAGE`. */
const val NEEDS_INTERNET = "Connect to the internet to change this"

/** [content] as the app's frame shows it ([OfflineFrame]): with a signal every action may be saved, without one none may. */
@Composable
fun WithSignal(online: Boolean, content: @Composable () -> Unit) {
    val ask: (String) -> Flow<ActionGate> = remember(online) { { flowOf(if (online) ActionGate.Enabled else ActionGate.Disabled(NEEDS_INTERNET)) } }
    CompositionLocalProvider(LocalOnlineOnly provides ask, LocalPhoneOnline provides online, content = content)
}
