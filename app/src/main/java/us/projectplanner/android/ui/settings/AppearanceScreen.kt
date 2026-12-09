package us.projectplanner.android.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.theme.PPColor

/**
 * Appearance (iOS `AppearanceSettingsView`). The shared page parts use fixed light colours (`PPInk`), so a dark theme
 * would barely change anything yet: only Light is offered and shown as chosen; Dark and System are shown disabled with
 * a line saying dark mode comes later. `MainActivity` always uses the light theme until then.
 */
@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    AppearanceContent(onBack = onBack)
}

@Composable
internal fun AppearanceContent(onBack: () -> Unit) {
    PPPage(title = stringResource(R.string.account_appearance), tag = "appearanceSettings", onBack = onBack) {
        // iOS: page padding 16, then `SettingsHubChrome.sectionTitle("Colour mode")` (14 above).
        item { SettingsSectionTitle(stringResource(R.string.appearance_colour_mode), top = 30.dp) }
        item {
            SettingsCard {
                Column(Modifier.padding(horizontal = 14.dp)) {
                    ThemeChoice.entries.forEachIndexed { index, theme ->
                        if (index > 0) CardDivider(start = 0.dp)
                        val available = theme == ThemeChoice.Light
                        Row(
                            Modifier.fillMaxWidth()
                                .semantics { role = Role.RadioButton; selected = available; if (!available) disabled() }
                                .padding(vertical = 12.dp)
                                .testTag("appearanceSettings.row.$index"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(theme.label),
                                style = SettingsText.Subheadline,
                                fontWeight = FontWeight.Medium,
                                color = if (available) PPInk.Ink else PPInk.Ink.copy(alpha = 0.38f),
                                modifier = Modifier.weight(1f),
                            )
                            if (available) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = PPColor.BrandLight,
                                    modifier = Modifier.size(20.dp).testTag("appearanceSettings.row.$index.checkmark"),
                                )
                            }
                        }
                    }
                }
            }
        }
        item { SettingsFooter(stringResource(R.string.appearance_footer), "appearanceSettings.footer") }
        item { SettingsFooter(stringResource(R.string.appearance_dark_later), "appearanceSettings.darkLater") }
    }
}
