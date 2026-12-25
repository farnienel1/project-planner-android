package us.projectplanner.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * What stands in a text field whose page is worked out again after each letter and answers a moment later. Drawn from the
 * page's own copy, the field would put the old words back under a fast typist and letters would go missing. Here the words
 * stay as typed, and the page's answers to them are let by. Words the page sets for another reason (a form emptied, a
 * postcode put in capitals, a number removed) still show.
 */
@Stable
internal class TypedText(value: String) {
    /**
     * The page's last answer, then everything typed after it, oldest first; the last one is [text]. The same words can be
     * here twice (a letter typed and deleted again), and the page answers in the order they were typed.
     */
    private val words = ArrayDeque(listOf(value))

    var text by mutableStateOf(value)
        private set

    /** The page has said something since the last letter. */
    var heard = true
        private set

    fun type(typed: String) {
        if (typed == text) return
        text = typed
        words += typed
        heard = false
    }

    /** The page now holds [value]: an answer to what was typed, or words of its own. */
    fun answered(value: String) {
        heard = true
        val at = words.indexOf(value).takeIf { it >= 0 } ?: words.indexOfFirst { it.sameLetters(value) }
        // An answer to an earlier letter: the ones typed since are still to be answered, so the field stays as it is.
        if (at in 0 until words.lastIndex) repeat(at) { words.removeFirst() } else show(value)
    }

    /** The field shows [value], whatever was typed. */
    fun show(value: String) {
        words.clear()
        words += value
        text = value
        heard = true
    }

    /** The same words in the page's own writing: a postcode in capitals. */
    private fun String.sameLetters(other: String) =
        filterNot(Char::isWhitespace).equals(other.filterNot(Char::isWhitespace), ignoreCase = true)
}

/**
 * How long nothing is typed and nothing more answered, once the page has answered, before the field shows what the page holds
 * and nothing typed is waited for any more. The two are the same by then, but for words that looked like a late answer: the
 * field never goes on showing something else than would be saved.
 */
internal const val TYPED_TEXT_SETTLES_MS = 5_000L

/**
 * The same for a page that has said nothing at all since the last letter: it may still be working it out (one question to the
 * rulebook may take 10 seconds), so the letters stay longer. Nothing by then: it put the words back to exactly what they were.
 */
internal const val TYPED_TEXT_NO_ANSWER_MS = 15_000L

/** The [TypedText] of the field that the page gives [value]. */
@Composable
internal fun rememberTypedText(value: String): TypedText {
    val typed = remember { TypedText(value) }
    LaunchedEffect(value) { typed.answered(value) }
    LaunchedEffect(value, typed.text) {
        // Also when the two are the same: a slow page answers only the last of several letters, and one still waited for would
        // hold back the page's own next word.
        delay(if (typed.heard) TYPED_TEXT_SETTLES_MS else TYPED_TEXT_NO_ANSWER_MS)
        typed.show(value)
    }
    return typed
}
