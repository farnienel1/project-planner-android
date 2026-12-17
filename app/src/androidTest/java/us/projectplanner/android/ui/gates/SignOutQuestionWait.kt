package us.projectplanner.android.ui.gates

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.or

/**
 * Waits until the sign-out question opened from [tag] is drawn. Its words are the rulebook's (`signOutConfirmationText`,
 * P38) and the engine answers off the main thread, which Compose's idling does not wait for.
 */
fun ComposeTestRule.waitForSignOutQuestion(tag: String, timeoutMs: Long = 20_000) {
    waitUntil(timeoutMs) {
        onAllNodes(hasTestTag("$tag.signOutConfirm") or hasTestTag("$tag.syncNow") or hasTestTag("$tag.cancel")).fetchSemanticsNodes().isNotEmpty()
    }
}

/** Waits until [text] is on screen (a rulebook word the engine answers off the main thread). */
fun ComposeTestRule.waitForText(text: String, timeoutMs: Long = 20_000) {
    waitUntil(timeoutMs) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
}
