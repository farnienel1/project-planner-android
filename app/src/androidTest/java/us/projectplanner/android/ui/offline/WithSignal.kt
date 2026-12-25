package us.projectplanner.android.ui.offline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertTrue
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

/**
 * Somebody types in [field] at the edge of the signal, which [signal] turns off and on: the field keeps the focus, and with it
 * the keyboard, and what was typed. A row that comes or goes above it in the list would take both the place and the focus.
 */
fun ComposeTestRule.assertTypingOutlastsTheSignal(field: String, signal: (online: Boolean) -> Unit) {
    onNodeWithTag(field).performClick()
    onNodeWithTag(field).performTextInput("Ab")
    onNodeWithTag(field).assertIsFocused()
    for (online in listOf(false, true, false)) {
        runOnIdle { signal(online) }
        onNodeWithTag(field).assertIsFocused().assert(hasText("Ab", substring = true))
    }
}

/** The words tagged [words] stand over the button tagged [button]. */
fun ComposeTestRule.assertStandsOver(words: String, button: String) {
    val (note, below) = listOf(words, button).map { onNodeWithTag(it, useUnmergedTree = true).getUnclippedBoundsInRoot() }
    assertTrue("$words ends at ${note.bottom}, $button starts at ${below.top}", note.bottom <= below.top)
}
