package us.projectplanner.android.ui

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.junit4.ComposeTestRule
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
