package us.projectplanner.android.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue

/** The node's role for TalkBack (Switch, Radio button, Drop down list…). */
fun isRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

/**
 * One switch that TalkBack reads with [name] (its label is part of it, as iOS `Toggle(label, isOn:)`), never a bare
 * "Switch, off", and at least 48 dp tall: the whole row is the switch.
 */
fun SemanticsNodeInteraction.assertIsNamedSwitch(name: String): SemanticsNodeInteraction =
    assert(isRole(Role.Switch)).assert(isToggleable()).assert(hasText(name, substring = true)).assertHeightIsAtLeast(48.dp)

/** One radio button that TalkBack reads with [name], at least 48 dp tall: the whole row is the radio button. */
fun SemanticsNodeInteraction.assertIsNamedRadioButton(name: String): SemanticsNodeInteraction =
    assert(isRole(Role.RadioButton)).assert(isSelectable()).assert(hasText(name, substring = true)).assertHeightIsAtLeast(48.dp)

/**
 * No switch, check box or radio button on screen is without words: each carries a text or a content description, so
 * TalkBack never reads only "Switch, off".
 */
fun SemanticsNodeInteractionsProvider.assertNoUnnamedToggles() {
    val unnamed = onAllNodes(isToggleable() or isSelectable()).fetchSemanticsNodes().filter { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.isNotBlank() }
        val description = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.isNotBlank() }
        !text && !description
    }
    assertTrue("switches, check boxes or radio buttons with no name: ${unnamed.map { it.config }}", unnamed.isEmpty())
}

/** What TalkBack has to say for a node apart from its state: its words and its descriptions. */
private fun SemanticsNode.spokenName(): String =
    (config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
        .filter { it.isNotBlank() }.joinToString(", ")

/**
 * What Google's own robot looks for on every page it opens (the pre-launch report): each control on screen (a button, a row,
 * a switch, a day, a field) has a name, and no two that show only a picture have the same one ("Edit task" on every card). A
 * field named by nothing but what is typed in it has no name.
 */
fun SemanticsNodeInteractionsProvider.assertEveryControlIsNamed() {
    val faults = badlyNamed(onAllNodes(aControl()).fetchSemanticsNodes())
    assertTrue(faults.joinToString("\n"), faults.isEmpty())
}

/** What a finger or TalkBack can use: a button, a row, a switch, a day, a field. */
fun aControl(): SemanticsMatcher = hasClickAction() or hasSetTextAction() or isToggleable() or isSelectable()

/** What [assertEveryControlIsNamed] says of [controls], the merged nodes of one window: one line for each fault. */
fun badlyNamed(controls: List<SemanticsNode>): List<String> {
    val unnamed = controls.filter { it.spokenName().isEmpty() }.map { "a control with no name: ${it.config}" }
    val twice = controls.filter { it.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() }.groupingBy { it.spokenName() }.eachCount().filter { it.key.isNotEmpty() && it.value > 1 }
    return unnamed + twice.map { (name, times) -> "$times pictures with the same name: $name" }
}

/** A title that TalkBack says is a heading, and can jump to. */
fun SemanticsNodeInteraction.assertIsHeading(): SemanticsNodeInteraction = assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

/** Words that TalkBack says as they come up, without a finger on them. */
fun SemanticsNodeInteraction.assertIsSaidAsItAppears(): SemanticsNodeInteraction =
    assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
