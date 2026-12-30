@file:OptIn(ExperimentalTestApi::class)

package us.projectplanner.android.ui

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.ProjectPlannerTheme
import kotlin.math.pow

/**
 * Launch checklist item 6.7: the main screens at the largest text, in dark mode and on a small phone, alone and
 * together. Device only (RULEBOOK §15): nothing here is a business rule.
 *
 * - **Largest text**: font scale 2.0, the most Android's accessibility settings allow.
 * - **Dark mode**: the app's own switch ([PPAppearance], Settings › Appearance), which is what every colour reads.
 * - **Small phone**: 320 × 568 dp (the size of a first iPhone SE, about the smallest phone screen still in use).
 */
enum class PhoneCondition(val fontScale: Float, val dark: Boolean, val small: Boolean) {
    LargeText(2f, dark = false, small = false),
    Dark(1f, dark = true, small = false),
    SmallScreen(1f, dark = false, small = true),
    LargeTextSmallScreen(2f, dark = false, small = true),
    LargeTextDarkSmallScreen(2f, dark = true, small = true),
}

/** The small phone of [PhoneCondition.small]. */
val SmallPhoneSize = DpSize(320.dp, 568.dp)

/**
 * [content] under [condition]. The size comes from `DeviceConfigurationOverride.ForcedSize`. The font scale (and the
 * night mode bit) are set on the context of a view of its own, so the page's dialogs and bottom sheets, which open in
 * windows that read the opening view's context and not the page's density, get them too ([LargeFontWindows]).
 * Dark mode is [PPAppearance], set by [showUnderEachCondition] before the page draws.
 */
@Composable
fun OnPhone(condition: PhoneCondition, content: @Composable () -> Unit) =
    OnPhone(condition.fontScale, condition.dark, if (condition.small) SmallPhoneSize else null, content)

/**
 * [content] at [fontScale], in dark mode or not, on a phone of [size] (null: the test device's own size), as
 * [OnPhone] above. For a check at sizes other than [PhoneCondition]'s, such as the bottom bar at 360 dp.
 */
@Composable
fun OnPhone(fontScale: Float, dark: Boolean, size: DpSize?, content: @Composable () -> Unit) {
    val activity = LocalContext.current
    val context = remember(activity, fontScale, dark) {
        ContextThemeWrapper(activity, activity.theme).apply {
            applyOverrideConfiguration(
                Configuration().apply {
                    this.fontScale = fontScale
                    uiMode = (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO) or
                        Configuration.UI_MODE_TYPE_NORMAL
                },
            )
        }
    }
    val page = @Composable {
        AndroidView(
            factory = { ComposeView(context).apply { setContent { ProjectPlannerTheme(content) } } },
            modifier = Modifier.fillMaxSize(),
        )
    }
    if (size != null) DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size), page) else page()
}

/**
 * Shows [content] once and runs [check] under each [PhoneCondition] in turn (the page is composed afresh for each, so
 * every condition starts scrolled to the top). A failure names the condition. The app's mode goes back to its default
 * afterwards. No keyboard opens where [check], or what comes after it, types ([setContentWithoutKeyboard]).
 */
fun ComposeContentTestRule.showUnderEachCondition(
    conditions: List<PhoneCondition> = PhoneCondition.entries,
    content: @Composable () -> Unit,
    check: (PhoneCondition) -> Unit,
) {
    var current by mutableStateOf(conditions.first())
    PPAppearance.systemDark = false
    PPAppearance.choice = if (current.dark) ThemeChoice.Dark else ThemeChoice.Light
    try {
        setContentWithoutKeyboard { key(current) { OnPhone(current, content) } }
        conditions.forEach { condition ->
            runOnIdle {
                PPAppearance.choice = if (condition.dark) ThemeChoice.Dark else ThemeChoice.Light
                current = condition
            }
            waitForIdle()
            try {
                check(condition)
            } catch (failure: AssertionError) {
                throw AssertionError("Under $condition: ${failure.message}", failure)
            }
        }
    } finally {
        PPAppearance.choice = ThemeChoice.DEFAULT
        PPAppearance.systemDark = false
    }
}

/**
 * The node can be brought into view (scrolled to where its page scrolls), is on screen, and has a size: nothing that
 * matters has been squeezed to nothing.
 */
fun SemanticsNodeInteraction.assertUsable(): SemanticsNodeInteraction {
    scrollIntoReach().assertIsDisplayed()
    val node = fetchSemanticsNode()
    assertTrue("${node.config} has no size: ${node.size}", node.size.width > 0 && node.size.height > 0)
    return this
}

/** The first text drawn in the node tagged [tag] (or the node itself, when it is the text), in the unmerged tree. */
fun SemanticsNodeInteractionsProvider.textOf(tag: String): SemanticsNodeInteraction =
    onAllNodes(
        (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
        useUnmergedTree = true,
    ).onFirst()

/** Every text drawn in the node tagged [tag], apart from those [except] matches, is drawn whole ([assertTextNotCut]). */
fun SemanticsNodeInteractionsProvider.assertTextsNotCut(tag: String, except: SemanticsMatcher? = null) {
    val any = (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    val texts = onAllNodes(if (except == null) any else any and !except, useUnmergedTree = true)
    val count = texts.fetchSemanticsNodes().size
    assertTrue("no text in $tag", count > 0)
    repeat(count) { texts[it].assertTextNotCut() }
}

/**
 * Every text drawn in the node tagged [tag] is drawn at exactly [size] as it is on screen, whatever the phone's text
 * size: an iOS fixed point size (`.font(.system(size:))`), which never grows with Dynamic Type. The layout's style keeps
 * the size asked for, not the one drawn, so the size is read from the glyphs: the first word's first three letters are
 * as wide as the same letters laid out at [size], within 2 % either way (three letters, so a name iOS truncates,
 * "Wholes…", is still measured on letters it shows).
 */
fun SemanticsNodeInteractionsProvider.assertTextsDrawnAt(tag: String, size: Dp) =
    eachTextDrawn(tag, size) { word, drawn, reference ->
        assertTrue(
            "$word is not drawn at $size: ${drawn.toInt()} px wide, ${reference.toInt()} px at $size",
            drawn >= reference * 0.98 && drawn <= reference * 1.02,
        )
    }

/** For each text drawn in [tag]: its first letters' drawn width and their width laid out at [size]. */
private fun SemanticsNodeInteractionsProvider.eachTextDrawn(tag: String, size: Dp, check: (word: String, drawn: Double, reference: Double) -> Unit) {
    val texts = onAllNodes(
        (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
        useUnmergedTree = true,
    )
    val count = texts.fetchSemanticsNodes().size
    assertTrue("no text in $tag", count > 0)
    repeat(count) { index ->
        val node = texts[index].fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("${node.config} is not a text", action != null && action(layouts) && layouts.isNotEmpty())
        layouts.forEach { layout ->
            val input = layout.layoutInput
            // The first word's first three letters: a name iOS truncates ("Wholes…") still shows them, and its hidden
            // letters have no width.
            val word = input.text.text.trim().takeWhile { !it.isWhitespace() }.take(3)
            val start = input.text.text.indexOf(word)
            val drawn = word.indices.sumOf { layout.getBoundingBox(start + it).width.toDouble() }
            val reference = TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection).measure(
                word,
                style = input.style.copy(fontSize = with(input.density) { size.toSp() }),
                softWrap = false,
            )
            check("\"" + input.text.text.replace("\n", "\\n") + "\" (\"$word\")", drawn, word.indices.sumOf { reference.getBoundingBox(it).width.toDouble() })
        }
    }
}

/**
 * The text of this node is drawn whole: not cut short by a line limit or a height too small for it, and no word is
 * split across two lines. Use on the unmerged text node (`useUnmergedTree = true`), where the text's layout is.
 */
fun SemanticsNodeInteraction.assertTextNotCut(): SemanticsNodeInteraction {
    val node = fetchSemanticsNode()
    val layouts = mutableListOf<TextLayoutResult>()
    val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
    assertTrue("${node.config} is not a text", action != null && action(layouts) && layouts.isNotEmpty())
    layouts.forEach { layout ->
        // Not TextLayoutResult.didOverflowWidth: a text is laid out as a paragraph as wide as the room it is offered,
        // then its box shrinks to the words, so the paragraph is wider than the box whenever there is room to spare
        // (seen on CI on short words). For the same reason a centred line's left and right are measured in that
        // wider paragraph: what must fit the box is each line's own width. Each way text is really cut is checked
        // with a pixel of slack: lines dropped by a line limit, an ellipsis, a line wider than the box, or lines
        // taller than it.
        val last = layout.lineCount - 1
        val widest = (0..last).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
        val cut = layout.multiParagraph.didExceedMaxLines ||
            layout.isLineEllipsized(last) ||
            layout.getLineEnd(last, visibleEnd = true) < layout.layoutInput.text.trimEnd().length ||
            widest > layout.size.width + 1f ||
            layout.multiParagraph.height > layout.size.height + 1f
        // Owner, 11 Nov (the leave legend): words are never split across lines. Each line but the last must end at a
        // space (kept on the line by the line breaker), a hyphen or a slash.
        val words = layout.layoutInput.text.text
        for (i in 0 until last) {
            val end = layout.getLineEnd(i)
            val before = words[end - 1]
            assertTrue(
                "\"$words\" is split mid-word after line ${i + 1} (\"${words.substring(layout.getLineStart(i), end)}\")",
                before.isWhitespace() || before == '-' || before == '/' || words.getOrNull(end)?.isWhitespace() == true,
            )
        }
        assertTrue(
            "\"${layout.layoutInput.text}\" is cut off: ${layout.lineCount} lines in ${layout.size}, widest line " +
                "$widest, text height ${layout.multiParagraph.height}, past the line limit ${layout.multiParagraph.didExceedMaxLines}",
            !cut,
        )
    }
    return this
}

/**
 * Every text drawn in the node tagged [tag] matches iOS's line limit and truncation ([assertTextMatchesIosLimit]).
 * Use only where the iOS source sets that limit, and cite its line at the call. Texts [except] matches are left out.
 */
fun SemanticsNodeInteractionsProvider.assertTextsMatchIosLimit(
    tag: String,
    lines: Int,
    ellipsis: Boolean,
    iosBreaksLongWords: Boolean = false,
    except: SemanticsMatcher? = null,
) {
    val any = (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    val texts = onAllNodes(if (except == null) any else any and !except, useUnmergedTree = true)
    val count = texts.fetchSemanticsNodes().size
    assertTrue("no text in $tag", count > 0)
    repeat(count) { texts[it].assertTextMatchesIosLimit(lines, ellipsis, iosBreaksLongWords) }
}

/**
 * Where iOS truncates by design (`lineLimit(n)`, its default tail truncation), the text matches iOS instead of being
 * required whole ([assertTextNotCut]): owner decision 14 Dec, Android looks and works as the iPhone. Use only where the
 * iOS line limit is cited at the call.
 *
 * Checks: the text is laid out with iOS's limit ([lines] as `maxLines`) and, when [ellipsis], ends in "…" where it
 * does not fit (`TextOverflow.Ellipsis`), never silently clipped; it has at most [lines] lines; no line is wider than
 * its box and the lines are not taller than it; and every line but the last ends at a space, a line break, a hyphen or
 * a slash, so no word is split where the text wraps (as [assertTextNotCut]). Without [ellipsis] the text must fit
 * within [lines] whole.
 *
 * [iosBreaksLongWords]: SwiftUI `Text` breaks a single word wider than its box across lines when its line limit allows
 * more than one line (or it has none). Then a line may end mid-word, but only where that whole line is one piece of a
 * single word (no space on it): a word that fits is still never split. Pass it only where the iOS source has no
 * further shrink left (no `minimumScaleFactor`, or already at it) and a line limit above 1 or none, and cite that line
 * at the call. Pass `Int.MAX_VALUE` as [lines] where iOS has no limit. Owner, 14 Dec: as the iPhone, at every text size.
 */
fun SemanticsNodeInteraction.assertTextMatchesIosLimit(
    lines: Int,
    ellipsis: Boolean,
    iosBreaksLongWords: Boolean = false,
): SemanticsNodeInteraction {
    if (iosBreaksLongWords) assertTrue("iOS truncates a one-line text, it never breaks a word on to another line", lines > 1)
    val node = fetchSemanticsNode()
    val layouts = mutableListOf<TextLayoutResult>()
    val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
    assertTrue("${node.config} is not a text", action != null && action(layouts) && layouts.isNotEmpty())
    layouts.forEach { layout ->
        val input = layout.layoutInput
        val words = input.text.text
        val shown = "\"${words.replace("\n", "\\n")}\""
        assertEquals("$shown: iOS's line limit", lines, input.maxLines)
        if (ellipsis) assertEquals("$shown: iOS ends a cut text in \"…\"", TextOverflow.Ellipsis, input.overflow)
        val last = layout.lineCount - 1
        assertTrue("$shown has ${layout.lineCount} lines, iOS at most $lines", layout.lineCount <= lines)
        val cut = layout.multiParagraph.didExceedMaxLines || layout.getLineEnd(last, visibleEnd = true) < words.trimEnd().length
        if (cut) {
            assertTrue("$shown is cut without \"…\" (iOS truncates its last line)", ellipsis && layout.isLineEllipsized(last))
        }
        val widest = (0..last).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
        assertTrue("$shown has a line $widest px wide in a box ${layout.size.width} px wide", widest <= layout.size.width + 1f)
        assertTrue(
            "$shown is ${layout.multiParagraph.height} px tall in a box ${layout.size.height} px tall",
            layout.multiParagraph.height <= layout.size.height + 1f,
        )
        for (i in 0 until last) {
            val end = layout.getLineEnd(i)
            val before = words[end - 1]
            val line = words.substring(layout.getLineStart(i), end)
            val pieceOfOneLongWord = iosBreaksLongWords && line.isNotEmpty() && line.none { it.isWhitespace() }
            assertTrue(
                "$shown is split mid-word after line ${i + 1} (\"$line\")",
                before.isWhitespace() || before == '-' || before == '/' || words.getOrNull(end)?.isWhitespace() == true || pieceOfOneLongWord,
            )
        }
    }
    return this
}

/**
 * Use on a text node (the Text itself: `textOf`, or `useUnmergedTree = true`), so an icon or a border cannot pass it.
 * In dark mode, this node is drawn on a dark backdrop and what is drawn on it (its text) stands out from it: the most
 * common colour on the picture's edge (the backdrop: heavy large letters can fill most of their box, but seldom its
 * edge) is dark, and some pixel differs from it by at least 3:1 (WCAG's ratio for large text; the glyphs' inner pixels
 * carry the text colour).
 */
fun SemanticsNodeInteraction.assertStandsOutInDark(appInDarkMode: Boolean = true): SemanticsNodeInteraction {
    if (appInDarkMode) assertTrue("the app is not in dark mode", PPAppearance.isDark)
    val backdrop = assertStandsOut()
    // 0.05: the app's dark surfaces (page black, cards #1C1C1E, the navy) are all under 0.02; a mid-grey is 0.2.
    assertTrue("the backdrop $backdrop is not dark", luminance(backdrop) < 0.05)
    return this
}

/** As [assertStandsOutInDark], in either mode: something drawn on this node stands out from its backdrop, which it gives. */
fun SemanticsNodeInteraction.assertStandsOut(): Color {
    val pixels = captureToImage().toPixelMap()
    val edge = HashMap<Int, Int>()
    val all = HashSet<Int>()
    for (x in 0 until pixels.width) for (y in 0 until pixels.height) {
        val argb = pixels[x, y].toArgb()
        all += argb
        if (x == 0 || y == 0 || x == pixels.width - 1 || y == pixels.height - 1) edge.merge(argb, 1, Int::plus)
    }
    val backdrop = Color(edge.maxBy { it.value }.key)
    val best = all.maxOf { contrast(Color(it), backdrop) }
    assertTrue("nothing stands out from the backdrop $backdrop (best ${"%.2f".format(best)}:1)", best >= 3.0)
    return backdrop
}

private fun luminance(color: Color): Double {
    fun channel(c: Float): Double = if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
}

private fun contrast(a: Color, b: Color): Double {
    val (light, dark) = listOf(luminance(a), luminance(b)).sortedDescending()
    return (light + 0.05) / (dark + 0.05)
}

/** Two common phones, 360 × 640 and 412 × 915 dp, for layout checks at normal text (#191 review M1). */
val CommonPhoneSizes = listOf(DpSize(360.dp, 640.dp), DpSize(412.dp, 915.dp))

/**
 * Shows [content] at normal text in light mode on each phone of [sizes] in turn and runs [check] on each. A failure
 * names the phone.
 */
fun ComposeContentTestRule.showAtNormalTextOn(
    sizes: List<DpSize> = CommonPhoneSizes,
    content: @Composable () -> Unit,
    check: (DpSize) -> Unit,
) {
    var current by mutableStateOf(sizes.first())
    PPAppearance.systemDark = false
    PPAppearance.choice = ThemeChoice.Light
    try {
        setContent { key(current) { OnPhone(1f, dark = false, size = current, content = content) } }
        sizes.forEach { size ->
            runOnIdle { current = size }
            waitForIdle()
            try {
                check(size)
            } catch (failure: AssertionError) {
                throw AssertionError("On a ${size.width.value.toInt()} × ${size.height.value.toInt()} dp phone at normal text: ${failure.message}", failure)
            }
        }
    } finally {
        PPAppearance.choice = ThemeChoice.DEFAULT
        PPAppearance.systemDark = false
    }
}

/**
 * The node tagged [itemTag] sits beside the text [text] matches (in the unmerged tree), on its line and to its right, as
 * iOS's `HStack { text; Spacer; item }` does: not dropped onto a line of its own under the text.
 */
fun SemanticsNodeInteractionsProvider.assertBeside(text: SemanticsMatcher, itemTag: String) {
    val words = onNode(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
    val item = onNodeWithTag(itemTag, useUnmergedTree = true).getUnclippedBoundsInRoot()
    assertTrue(
        "$itemTag (left ${item.left}, top ${item.top}) is not beside ${text.description} (right ${words.right}, bottom ${words.bottom})",
        item.left >= words.right && item.top < words.bottom,
    )
}
