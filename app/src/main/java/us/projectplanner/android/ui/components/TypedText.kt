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
 * How long nothing is typed and nothing more answered before the field shows what the page holds and nothing typed is waited for
 * any more. As long as a page may take over the next letter (one question to the rulebook may take 10 seconds), and an answer to
 * an earlier letter does not shorten it. By then the two are the same, unless the page put the words back to what they were or
 * its own word looked like a late answer: the field never goes on showing something else than would be saved.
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
        delay(TYPED_TEXT_NO_ANSWER_MS)
        typed.show(value)
    }
    return typed
}

/**
 * What stands in a box that follows what is stored until it is changed, and again once it is typed back to what it had: a page that
 * puts its own words in then, a key late, would take a letter away. As typed from the first key until the box is left ([focused]),
 * a save closes it or nothing has been typed for [TYPED_TEXT_NO_ANSWER_MS]; otherwise the page's words.
 */
@Stable
internal class FollowingText(value: String) {
    var text by mutableStateOf(value)
        private set
    private var focused = false
    var typing by mutableStateOf(false)
        private set

    fun type(typed: String) {
        text = typed
        typing = focused
    }

    fun focused(on: Boolean) {
        focused = on
        if (!on) typing = false
    }

    fun follow(value: String) {
        typing = false
        text = value
    }
}

/** The [FollowingText] of the box that the page gives [value]; [enabled]: it can be typed in. */
@Composable
internal fun rememberFollowingText(value: String, enabled: Boolean): FollowingText {
    val box = remember { FollowingText(value) }
    LaunchedEffect(value, enabled, box.typing) { if (!box.typing || !enabled) box.follow(value) }
    LaunchedEffect(value, box.text) {
        // Typed back to what it had, the page follows what is stored again: what somebody else saved meanwhile must not stay
        // hidden for as long as the box is not left.
        delay(TYPED_TEXT_NO_ANSWER_MS)
        box.follow(value)
    }
    return box
}
