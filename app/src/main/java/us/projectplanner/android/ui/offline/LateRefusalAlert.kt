package us.projectplanner.android.ui.offline

import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.lateRefusalMessage
import us.projectplanner.android.rulebook.lateRefusalTitle
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import javax.inject.Inject

/** What the alert says: `LATE_REFUSAL_TITLE` ([title], null: no rulebook answer) over [why]; [booking] is `LATE_REFUSAL_MESSAGE`. */
data class LateRefusalUi(val title: String?, val booking: String?, val why: LateReason = LateReason.Booking)

/**
 * A booking write refused after its wait ran out (iOS `SDKPendingWrites.lateRefusalNotification` → the app-wide
 * "Change not saved" alert), and a save that did not go through once its page had been left ([LateReason]): one at a time,
 * each said once.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class LateRefusalViewModel @Inject constructor(
    private val engine: RulebookEngine,
    private val refusals: LateRefusals,
) : ViewModel() {
    val ui: StateFlow<LateRefusalUi?> = refusals.pending
        .map { it.firstOrNull() }
        .distinctUntilChanged()
        .mapLatest { why -> why?.let { LateRefusalUi(engine.lateRefusalTitle(), if (it == LateReason.Booking) engine.lateRefusalMessage() else null, it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** OK: [ui] has been read. */
    fun told(ui: LateRefusalUi) = refusals.told(ui.why)
}

/** The alert over the app while a late refusal waits to be shown (not while the app lock covers it). */
@Composable
fun LateRefusalAlertHost(viewModel: LateRefusalViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val shown = ui ?: return
    if (LocalAppLockCovering.current) return
    LateRefusalAlert(shown) { viewModel.told(shown) }
}

@Composable
internal fun LateRefusalAlert(ui: LateRefusalUi, onOk: () -> Unit) {
    // No rulebook answer: "Couldn't load the rules — try again" in place of the words, never a guess.
    val said = when (val why = ui.why) {
        LateReason.Booking -> ui.booking
        is LateReason.Words -> named(why.about, why.text)
        is LateReason.Own -> named(why.about, why.detail?.let { stringResource(why.id, it) } ?: stringResource(why.id))
        is LateReason.NoRules -> named(why.about, stringResource(R.string.engine_failed))
        is LateReason.Warning -> why.text
    }
    val title = (ui.why as? LateReason.Warning)?.let { stringResource(it.title) } ?: ui.title ?: stringResource(R.string.engine_failed)
    AlertDialog(
        onDismissRequest = onOk,
        title = { Text(title) },
        text = said?.let { { Text(it, modifier = Modifier.testTag("lateRefusal.message")) } },
        confirmButton = { TextButton(onClick = onOk, modifier = Modifier.testTag("lateRefusal.ok")) { Text(stringResource(R.string.ok)) } },
        modifier = Modifier.testTag("lateRefusal"),
    )
}

/** [words] under what they are [about], when the page named it. */
private fun named(about: String?, words: String) = listOfNotNull(about?.trim()?.ifEmpty { null }, words).joinToString("\n")
