package us.projectplanner.android.ui.feedback

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.theme.PPColor

/** The two switches as the card shows them. */
data class FeedbackSettingsUi(val sounds: Boolean = true, val haptics: Boolean = true) {
    /** iOS: "Play a sample" is greyed out when both are off. */
    val canSample: Boolean get() = sounds || haptics
}

/** What the card's switches and "Play a sample" call. No-ops by default (a page drawn for a test). */
data class FeedbackSettingsActions(
    val onSounds: (Boolean) -> Unit = {},
    val onHaptics: (Boolean) -> Unit = {},
    val onSample: () -> Unit = {},
)

/**
 * Settings → My notifications → "Sounds & haptics" (iOS `FeedbackSettingsCard`, guide §5): two switches kept on this
 * phone only (`pp.feedback.sounds` / `pp.feedback.haptics`, default on), never Firestore. They change at once and are
 * not part of the page's Save.
 */
@HiltViewModel
class FeedbackSettingsViewModel @Inject constructor(private val center: FeedbackCenter) : ViewModel() {
    private val state = MutableStateFlow(read())
    val ui: StateFlow<FeedbackSettingsUi> = state.asStateFlow()

    private fun read() = FeedbackSettingsUi(sounds = center.soundsEnabled(), haptics = center.hapticsEnabled())

    fun setSounds(on: Boolean) {
        center.setSoundsEnabled(on)
        state.value = read()
    }

    fun setHaptics(on: Boolean) {
        center.setHapticsEnabled(on)
        state.value = read()
    }

    /** "Play a sample": the success sound and haptic with the person's own switches (iOS `playSample`). */
    fun sample() = center.playSample()

    val actions: FeedbackSettingsActions get() = FeedbackSettingsActions(::setSounds, ::setHaptics, ::sample)
}

@Composable
internal fun FeedbackSettingsCard(ui: FeedbackSettingsUi, actions: FeedbackSettingsActions) = Column {
    GroupTitle(stringResource(R.string.feedback_settings_section))
    SettingsCard(tag = "settingsFeedback") {
        FeedbackSwitchRow(stringResource(R.string.feedback_settings_sounds), ui.sounds, "settingsFeedback.sounds", actions.onSounds)
        CardDivider()
        FeedbackSwitchRow(stringResource(R.string.feedback_settings_haptics), ui.haptics, "settingsFeedback.haptics", actions.onHaptics)
        CardDivider()
        val tint = if (ui.canSample) PPColor.Brand else PPInk.Ink2
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = ui.canSample, role = Role.Button, onClick = actions.onSample)
                .padding(horizontal = SettingsCardInset, vertical = 11.dp)
                .testTag("settingsFeedback.playSample"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.feedback_settings_sample), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = tint)
            Spacer(Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        }
    }
    SettingsFooter(stringResource(R.string.feedback_settings_footer))
}

@Composable
private fun FeedbackSwitchRow(title: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    // One switch named by its title (iOS `Toggle(title, isOn:)`); the whole row is the tap target, 48 dp at least.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = SettingsCardInset, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = on,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = PPColor.Brand, checkedThumbColor = Color.White),
        )
    }
}
