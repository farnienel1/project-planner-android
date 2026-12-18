package us.projectplanner.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The check itself: [assertNoUnnamedToggles] fails a bare radio button or switch and passes a named row. */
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
}
