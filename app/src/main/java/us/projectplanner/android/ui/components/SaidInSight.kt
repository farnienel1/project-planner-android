package us.projectplanner.android.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * [page] with a strip under it that stays in sight while there is something [said]: why a save was refused, on a page whose Save
 * stands in the bar or in a row of a long list, so the words are not read only by whoever scrolls to them.
 */
@Composable
internal fun SaidUnderThePage(said: (@Composable () -> Unit)?, page: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) { page() }
        if (said != null) SaidStrip(Modifier.navigationBarsPadding(), said)
    }
}

/** The strip itself, for a page that already has a foot of its own to put it over. */
@Composable
internal fun SaidStrip(modifier: Modifier = Modifier, said: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(PPInk.Card)) {
        HorizontalDivider(color = PPInk.Line)
        // What is said has its own margin at the sides, so the bar stands in that.
        Box(modifier.clearOfTheSides().padding(vertical = 8.dp).testTag("said.room").roomForWords(barFromEnd = (-10).dp)) { said() }
    }
}

/**
 * Room for a refusal's words beside a Save that stays in sight: longer ones scroll in themselves, with a bar beside them, so the
 * page keeps its room; less of it while the keyboard is open, for the box being typed in. [barFromEnd]: as in [scrollBar].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Modifier.roomForWords(barFromEnd: Dp = 6.dp): Modifier {
    val scroll = rememberScrollState()
    return heightIn(max = if (WindowInsets.isImeVisible) 64.dp else 132.dp).scrollBar(scroll, PPInk.Ink3, barFromEnd).verticalScroll(scroll)
}

/** How far this can scroll in all, in pixels: 0 when everything is in sight, and before it is laid out (`maxValue` has no limit then). */
internal val ScrollState.more: Int get() = maxValue.takeIf { it != Int.MAX_VALUE } ?: 0

/**
 * A thin bar beside what [scroll] moves, as long as there is more than is in sight: [fromEnd] right of it, in the margin round it, or
 * as much left of its end where what it moves has the margin itself.
 */
internal fun Modifier.scrollBar(scroll: ScrollState, colour: Color, fromEnd: Dp = 6.dp): Modifier = drawWithContent {
    drawContent()
    val more = scroll.more
    if (more > 0) {
        val length = (size.height * size.height / (size.height + more)).coerceAtLeast(8.dp.toPx()).coerceAtMost(size.height)
        val top = (size.height - length) * scroll.value / more
        drawRoundRect(colour, Offset(size.width + fromEnd.toPx(), top), Size(4.dp.toPx(), length), CornerRadius(2.dp.toPx()))
    }
}

/** A form in a window of its own over the page. Android does not make such a window smaller for the keyboard, so the form does (#804). */
@Composable
internal fun FormWindow(onDismiss: () -> Unit, form: @Composable () -> Unit) =
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { AboveTheKeyboard(form) }

/** [form] ends where the keyboard starts. */
@Composable
internal fun AboveTheKeyboard(form: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize().background(PPInk.Page).imePadding(), propagateMinConstraints = true) { form() }
