package us.projectplanner.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * What stands in a text field whose page is worked out again after each letter and answers a moment later. Drawn from the
 * page's own copy, the field would put the old words back under a fast typist and letters would go missing. Here the words
 * stay as typed, and the page's answers to them are let by. Words the page sets for another reason (a form emptied, a
 * postcode put in capitals, a number removed) still show.
 */
@Stable
internal class TypedText(value: String) {
    var text by mutableStateOf(value)
        private set

    /** What was typed and has not come back from the page yet, oldest first. */
    private val sent = ArrayDeque<String>()

    fun type(typed: String) {
        text = typed
        sent += typed
    }

    /** The page now holds [value]: an answer to what was typed, or words of its own. */
    fun answered(value: String) {
        val at = sent.indexOf(value)
        when {
            value == text -> sent.clear()
            at >= 0 -> repeat(at + 1) { sent.removeFirst() }
            else -> {
                sent.clear()
                text = value
            }
        }
    }
}

/** The [TypedText] of the field that the page gives [value]. */
@Composable
internal fun rememberTypedText(value: String): TypedText {
    val typed = remember { TypedText(value) }
    LaunchedEffect(value) { typed.answered(value) }
    return typed
}
