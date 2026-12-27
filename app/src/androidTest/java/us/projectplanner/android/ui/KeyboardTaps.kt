@file:OptIn(ExperimentalTestApi::class)

package us.projectplanner.android.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick

/**
 * Does [typing], then taps the button [tag] at the foot of the page once it stands still, as a person does. The keyboard comes up
 * a moment after a field takes focus (seconds, the first time on a fresh CI phone) and lifts the button; a Compose test does not
 * wait for it, so a tap aimed before that lands where the button was and is lost. Where no keyboard comes, the tap goes after 5 s.
 */
fun ComposeContentTestRule.tapOnceStillAfter(tag: String, typing: () -> Unit) {
    stillAfter(tag, typing)
    onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled().performClick()
    waitForIdle()
}

/**
 * Does [typing] and waits until the keyboard it brings has moved [tag] and that stands still. For a button that has to be scrolled
 * to afterwards, with the page itself as [tag]: the keyboard makes it shorter, and scrolls to the field that is typed in.
 */
fun ComposeContentTestRule.stillAfter(tag: String, typing: () -> Unit) {
    fun place(): Rect = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    val before = place()
    typing()
    waitIfItComes(5_000) { place() != before }
    var last: Rect? = null
    var steady = 0
    waitUntil(10_000) {
        val now = place()
        steady = if (now == last) steady + 1 else 0
        last = now
        if (steady < 3) Thread.sleep(100)
        steady >= 3
    }
}

private fun ComposeContentTestRule.waitIfItComes(timeoutMs: Long, condition: () -> Boolean) {
    try {
        waitUntil(timeoutMs, condition)
    } catch (_: ComposeTimeoutException) {
        // None came: nothing moves.
    }
}
