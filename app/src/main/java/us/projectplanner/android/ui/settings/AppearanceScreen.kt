package us.projectplanner.android.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.theme.PPColor
import javax.inject.Inject

/** Appearance (iOS `AppearanceSettingsView`): the colour mode, kept on this phone. */
@HiltViewModel
class AppearanceViewModel @Inject constructor(private val store: AppearanceStore) : ViewModel() {
    val choice = store.choice

    fun choose(choice: ThemeChoice) = store.choose(choice)
}

@Composable
fun AppearanceScreen(viewModel: AppearanceViewModel, onBack: () -> Unit) {
    val choice by viewModel.choice.collectAsStateWithLifecycle()
    AppearanceContent(choice, onChoose = viewModel::choose, onBack = onBack)
}

@Composable
internal fun AppearanceContent(choice: ThemeChoice, onChoose: (ThemeChoice) -> Unit, onBack: () -> Unit) {
    PPPage(title = stringResource(R.string.account_appearance), tag = "appearanceSettings", onBack = onBack) {
        item { GroupTitle(stringResource(R.string.appearance_colour_mode)) }
        item {
            SettingsCard {
                ThemeChoice.entries.forEachIndexed { index, theme ->
                    if (index > 0) CardDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { onChoose(theme) }.padding(horizontal = 16.dp, vertical = 14.dp)
                            .testTag("appearanceSettings.row.$index"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(theme.label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                        if (theme == choice) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = PPColor.BrandLight, modifier = Modifier.testTag("appearanceSettings.row.$index.checkmark"))
                        }
                    }
                }
            }
        }
        item { SettingsFooter(stringResource(R.string.appearance_footer)) }
    }
}
