package us.projectplanner.android.ui.dates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import us.projectplanner.android.ProjectPlannerApp
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable

/**
 * The organisation's calendar for the screen tests: the app's own rulebook engine (one sandbox per process), a fixed
 * moment for "now" and the organisation's zone. Build it on the test's thread (the engine starts there, never on the
 * main thread) and hand it to the screen with [WithOrgCalendar].
 */
object OrgCalendarForTests {
    /** Saturday 12 December 2026, midday in London. */
    const val NOON_12_DEC = "2026-12-12T12:00:00Z"

    val engine: RulebookEngine by lazy {
        (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ProjectPlannerApp).engine
            .also { runBlocking { it.start() } }
    }

    fun calendar(nowIso: String = NOON_12_DEC, zone: String = "Europe/London"): OrganizationCalendar =
        OrganizationCalendar(engine, zone) { nowIso }
}

/** Gives [content] the organisation's [calendar], as `MainNavigation` does in the app. */
@Composable
fun WithOrgCalendar(calendar: OrganizationCalendar, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalOrganizationCalendar provides calendar, content = content)
}

/** A day picker's month grid (its tag ends in ".dayGrid"). */
val isDayGrid = SemanticsMatcher("a day picker's month grid") { node ->
    node.config.getOrNull(SemanticsProperties.TestTag)?.endsWith(".dayGrid") == true
}

/**
 * Waits until a day picker has drawn its month from the rulebook (the engine answers off the main thread, which
 * Compose's idling does not wait for), and, with [title], until that month is shown.
 */
fun ComposeTestRule.waitForDayGrid(title: String? = null, timeoutMs: Long = 20_000) {
    waitUntil(timeoutMs) {
        onAllNodes(isDayGrid, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
            (title == null || onAllNodes(SemanticsMatcher("the title $title") { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == title } == true
            }, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}

/** Two-digit days in every column of December 2026 (Monday 14 … Sunday 27, and the last day, Thursday 31), and a one-digit one. */
private val DAYS_OF_DECEMBER = (14..27).map { "2026-12-$it" } + "2026-12-31" + "2026-12-01"

/** The node lies wholly across its window's width (its root's): nothing of it is past the phone's edge. */
fun SemanticsNodeInteraction.assertWithinWidth(what: String): SemanticsNodeInteraction {
    val node = fetchSemanticsNode()
    var root = node
    while (root.parent != null) root = root.parent!!
    val inner = node.boundsInWindow
    val outer = root.boundsInWindow
    assertTrue(
        "$what runs past the phone's width: ${inner.left}–${inner.right} px in ${outer.left}–${outer.right} px",
        inner.left >= outer.left - 1f && inner.right <= outer.right + 1f,
    )
    return this
}

/** The day picker [tag] on December 2026: its title, its next month arrow and its days can be reached, lie within the phone and are drawn whole. */
fun ComposeTestRule.assertCalendarFits(tag: String) {
    waitForDayGrid("December 2026")
    onNodeWithTag("$tag.title").assertUsable().assertWithinWidth("the month title")
    assertTextsNotCut("$tag.title")
    onNodeWithTag("$tag.next").assertUsable().assertWithinWidth("the next month arrow")
    DAYS_OF_DECEMBER.forEach { key ->
        onNodeWithTag("$tag.day.$key").assertUsable().assertWithinWidth("day $key")
        assertTextsNotCut("$tag.day.$key")
    }
    // Every text in the grid: the weekday header and all 31 numbers.
    assertTextsNotCut("$tag.dayGrid")
}
