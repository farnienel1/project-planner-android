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

    fun type(typed: String) {
        if (typed == text) return
        text = typed
        words += typed
    }

    /** The page now holds [value]: an answer to what was typed, or words of its own. */
    fun answered(value: String) {
        val at = words.indexOf(value).takeIf { it >= 0 } ?: words.indexOfFirst { it.sameLetters(value) }
        // An answer to an earlier letter: the ones typed since are still to be answered, so the field stays as it is.
        if (at in 0 until words.lastIndex) repeat(at) { words.removeFirst() } else show(value)
    }

    /** The field shows [value], whatever was typed. */
    fun show(value: String) {
        words.clear()
        words += value
        text = value
    }

    /** The same words in the page's own writing: a postcode in capitals. */
    private fun String.sameLetters(other: String) =
        filterNot(Char::isWhitespace).equals(other.filterNot(Char::isWhitespace), ignoreCase = true)
}

/**
 * How long nothing is typed and nothing answered before the field shows what the page holds. The page answers well within
 * it, so by then the two are the same, but for words that looked like a late answer, or that the page put back to exactly
 * what they were: the field never goes on showing something else than would be saved.
 */
internal const val TYPED_TEXT_SETTLES_MS = 5_000L

/** The [TypedText] of the field that the page gives [value]. */
@Composable
internal fun rememberTypedText(value: String): TypedText {
    val typed = remember { TypedText(value) }
    LaunchedEffect(value) { typed.answered(value) }
    LaunchedEffect(value, typed.text) {
        if (typed.text == value) return@LaunchedEffect
        delay(TYPED_TEXT_SETTLES_MS)
        typed.show(value)
    }
    return typed
}
