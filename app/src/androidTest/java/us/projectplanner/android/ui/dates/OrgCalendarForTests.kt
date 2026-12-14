package us.projectplanner.android.ui.dates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import us.projectplanner.android.ProjectPlannerApp
import us.projectplanner.android.rulebook.RulebookEngine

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
