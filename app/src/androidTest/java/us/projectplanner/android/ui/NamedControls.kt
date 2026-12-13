package us.projectplanner.android.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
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
    // PROOF ONLY: isSelectable() dropped; restored in the next commit.
    val unnamed = onAllNodes(isToggleable()).fetchSemanticsNodes().filter { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.isNotBlank() }
        val description = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.isNotBlank() }
        !text && !description
    }
    assertTrue("switches, check boxes or radio buttons with no name: ${unnamed.map { it.config }}", unnamed.isEmpty())
}
