package us.projectplanner.android.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * Material's switch with the iPhone's knob: white while on, in light and dark mode, also when it can't be changed (iOS
 * `Toggle`). Left alone Material draws that knob black in dark mode. A row that is itself the switch passes null for
 * [onCheckedChange].
 */
@Composable
internal fun PPSwitch(
    checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true,
    /** iOS `Toggle(…).tint(…)`: the track while it is on. */
    onColour: Color = MaterialTheme.colorScheme.primary,
) = Switch(
    checked = checked, onCheckedChange = onCheckedChange, modifier = modifier, enabled = enabled,
    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = onColour, disabledCheckedThumbColor = Color.White),
)
