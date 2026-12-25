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
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.lateRefusalMessage
import us.projectplanner.android.rulebook.lateRefusalTitle
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import javax.inject.Inject

/** The late refusal alert's words (`LATE_REFUSAL_TITLE`, `LATE_REFUSAL_MESSAGE`); null words: no rulebook answer. */
data class LateRefusalUi(val title: String?, val message: String?)

/**
 * A booking write refused after its wait ran out (iOS `SDKPendingWrites.lateRefusalNotification` → the app-wide
 * "Change not saved" alert). Shown once for the refusals heard so far, in the rulebook's words.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class LateRefusalViewModel @Inject constructor(
    private val engine: RulebookEngine,
    private val refusals: LateRefusals,
) : ViewModel() {
    val ui: StateFlow<LateRefusalUi?> = refusals.pending
        .mapLatest { count -> if (count == 0) null else LateRefusalUi(engine.lateRefusalTitle(), engine.lateRefusalMessage()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun shown() = refusals.shown()
}

/** The alert over the app while a late refusal waits to be shown (not while the app lock covers it). */
@Composable
fun LateRefusalAlertHost(viewModel: LateRefusalViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val shown = ui ?: return
    if (LocalAppLockCovering.current) return
    LateRefusalAlert(shown, viewModel::shown)
}

@Composable
internal fun LateRefusalAlert(ui: LateRefusalUi, onOk: () -> Unit) {
    // No rulebook answer: "Couldn't load the rules — try again" in place of the words, never a guess.
    AlertDialog(
        onDismissRequest = onOk,
        title = { Text(ui.title ?: stringResource(R.string.engine_failed)) },
        text = ui.message?.let { { Text(it) } },
        confirmButton = { TextButton(onClick = onOk, modifier = Modifier.testTag("lateRefusal.ok")) { Text(stringResource(R.string.ok)) } },
        modifier = Modifier.testTag("lateRefusal"),
    )
}
