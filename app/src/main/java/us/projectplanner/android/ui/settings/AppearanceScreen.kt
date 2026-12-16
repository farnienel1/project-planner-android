package us.projectplanner.android.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.PPColor

/**
 * Appearance (iOS `AppearanceSettingsView`): Light mode / Dark mode / System, the chosen one with a brand checkmark.
 * A tap saves the choice on this phone and the whole app redraws in it at once (iOS `AppSettingsStore.updateTheme`).
 */
@Composable
fun AppearanceScreen(onBack: () -> Unit, viewModel: AppearanceViewModel = hiltViewModel()) {
    AppearanceContent(selected = PPAppearance.choice, onChoose = viewModel::choose, onBack = onBack)
}

/** Saves the choice on this phone and applies it app-wide ([PPAppearance]). No Firestore, no rulebook (RULEBOOK §15). */
@HiltViewModel
class AppearanceViewModel @Inject constructor(private val preference: AppearancePreference) : ViewModel() {
    fun choose(choice: ThemeChoice) {
        preference.save(choice)
        PPAppearance.choice = choice
    }
}

@Composable
internal fun AppearanceContent(selected: ThemeChoice, onChoose: (ThemeChoice) -> Unit, onBack: () -> Unit) {
    PPPage(plainBar = true, title = stringResource(R.string.account_appearance), tag = "appearanceSettings", onBack = onBack) {
        // iOS: page padding 16, then `SettingsHubChrome.sectionTitle("Colour mode")` (14 above).
        item { SettingsSectionTitle(stringResource(R.string.appearance_colour_mode), top = 30.dp) }
        item {
            SettingsCard {
                Column(Modifier.padding(horizontal = 14.dp)) {
                    ThemeChoice.entries.forEachIndexed { index, theme ->
                        if (index > 0) CardDivider(start = 0.dp)
                        val chosen = theme == selected
                        Row(
                            Modifier.fillMaxWidth()
                                .selectable(selected = chosen, role = Role.RadioButton, onClick = { onChoose(theme) })
                                .padding(vertical = 12.dp)
                                .testTag("appearanceSettings.row.$index"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(theme.label),
                                style = SettingsText.Subheadline,
                                fontWeight = FontWeight.Medium,
                                color = PPInk.Ink,
                                modifier = Modifier.weight(1f),
                            )
                            if (chosen) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = PPColor.Brand,
                                    modifier = Modifier.size(20.dp).testTag("appearanceSettings.row.$index.checkmark"),
                                )
                            }
                        }
                    }
                }
            }
        }
        item { SettingsFooter(stringResource(R.string.appearance_footer), "appearanceSettings.footer") }
    }
}
