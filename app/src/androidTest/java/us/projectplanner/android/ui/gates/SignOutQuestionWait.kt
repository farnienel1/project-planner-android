package us.projectplanner.android.ui.gates

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText

/**
 * Waits until the sign-out question opened from [tag] is drawn. Its words are the rulebook's (`signOutConfirmationText`,
 * P38) and the engine answers off the main thread, which Compose's idling does not wait for.
 */
fun ComposeTestRule.waitForSignOutQuestion(tag: String, timeoutMs: Long = 20_000) {
    // The question opens at once; until the engine answers it says "Couldn't load the rules — try again" (no words yet).
    waitUntil(timeoutMs) {
        onAllNodes(hasTestTag("$tag.signOutConfirm") or hasTestTag("$tag.syncNow") or hasTestTag("$tag.cancel")).fetchSemanticsNodes().isNotEmpty() &&
            onAllNodesWithText(NO_RULES).fetchSemanticsNodes().isEmpty()
    }
}

/** `R.string.engine_failed`, as shown. */
const val NO_RULES = "Couldn't load the rules — try again"

/** Waits until [text] is on screen (a rulebook word the engine answers off the main thread). */
fun ComposeTestRule.waitForText(text: String, timeoutMs: Long = 20_000) {
    waitUntil(timeoutMs) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
}
