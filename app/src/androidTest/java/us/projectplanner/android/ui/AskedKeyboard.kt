package us.projectplanner.android.ui

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals

/** What the box last tapped asks of the phone's keyboard. No keyboard opens. */
class AskedKeyboard {
    @Volatile private var asked = 0

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun Watch(content: @Composable () -> Unit) = InterceptPlatformTextInput({ request, _ ->
        asked = EditorInfo().also { request.createInputConnection(it) }.inputType
        awaitCancellation()
    }, content)

    /** Taps the box with [tag]: it asks for a capital at the start of a sentence, as the iPhone's `TextField`. */
    fun assertStartsWithACapital(rule: ComposeTestRule, tag: String) {
        asked = 0
        rule.onNodeWithTag(tag).performClick()
        rule.waitUntil(5_000) { asked != 0 }
        assertEquals("$tag starts a sentence with a capital", InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, asked and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
    }
}

/**
 * [keepKeyboardDown] for a box in a sheet or a dialog: that is a window of its own, which the flag doesn't reach. No
 * keyboard opens over [content] or what opens from it, while typing works as before. (Seen on GitHub, 28 Dec 2026: the
 * keyboard was still sliding in, the sheet moved, and the tap on a row went beside it.)
 */
fun ComposeContentTestRule.setContentWithoutKeyboard(content: @Composable () -> Unit) = setContent { WithoutKeyboard(content) }

fun StateRestorationTester.setContentWithoutKeyboard(content: @Composable () -> Unit) = setContent { WithoutKeyboard(content) }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun WithoutKeyboard(content: @Composable () -> Unit) = InterceptPlatformTextInput({ _, _ -> awaitCancellation() }, content)
