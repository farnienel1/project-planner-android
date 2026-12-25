package us.projectplanner.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.components.spokenField

/** The checks themselves: [assertNoUnnamedToggles] and [assertEveryControlIsNamed] fail a bare control and pass a named one. */
@RunWith(AndroidJUnit4::class)
class NamedControlsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** A radio button with no words is caught: the check looks at selectable nodes, not only toggleable ones. */
    @Test fun anUnnamedRadioButtonFailsTheCheck() {
        rule.setContent { RadioButton(selected = false, onClick = {}) }
        assertThrows(AssertionError::class.java) { rule.assertNoUnnamedToggles() }
    }

    @Test fun anUnnamedSwitchFailsTheCheck() {
        rule.setContent { Switch(checked = false, onCheckedChange = {}) }
        assertThrows(AssertionError::class.java) { rule.assertNoUnnamedToggles() }
    }

    /** The same radio button inside a selectable row with its label passes. */
    @Test fun aNamedRadioRowPassesTheCheck() {
        rule.setContent {
            Row(Modifier.selectable(selected = false, role = Role.RadioButton, onClick = {})) {
                RadioButton(selected = false, onClick = null)
                Text("Ada Admin (Admin)")
            }
        }
        rule.assertNoUnnamedToggles()
    }

    /** A bin with no words is caught, and so are two bins that say the same; each with its row's name passes. */
    @Test fun aPictureNeedsANameOfItsOwn() {
        var names by mutableStateOf(listOf<String?>(null))
        rule.setContent {
            Column { names.forEach { name -> IconButton(onClick = {}) { Icon(Icons.Rounded.Delete, contentDescription = name) } } }
        }
        assertThrows(AssertionError::class.java) { rule.assertEveryControlIsNamed() }
        rule.runOnIdle { names = listOf("Delete", "Delete") }
        assertThrows(AssertionError::class.java) { rule.assertEveryControlIsNamed() }
        rule.runOnIdle { names = listOf("Delete, Site hut", "Delete, Fence") }
        rule.assertEveryControlIsNamed()
    }

    /** A field whose label is drawn beside it is only "Edit box" until [spokenField] gives it that label. */
    @Test fun aFieldNeedsItsLabel() {
        var label by mutableStateOf<String?>(null)
        rule.setContent {
            BasicTextField(value = "07700 900123", onValueChange = {}, modifier = label?.let { Modifier.spokenField(it, "07700 900123") } ?: Modifier)
        }
        assertThrows(AssertionError::class.java) { rule.assertEveryControlIsNamed() }
        rule.runOnIdle { label = "Mobile number" }
        rule.assertEveryControlIsNamed()
    }
}
