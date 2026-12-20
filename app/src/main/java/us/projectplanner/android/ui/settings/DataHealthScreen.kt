package us.projectplanner.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.DataHealth
import us.projectplanner.android.data.DataHealthData
import us.projectplanner.android.data.DataParityMonitor
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * Settings › Data health (A25). The answers are [DataHealthData]'s; "Check now" runs the session's data check
 * ([DataParityMonitor], iOS `DataParityMonitor.run(trigger: "manual")`). Read only: nothing is written to Firestore.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DataHealthViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<DataHealthData?>(null)
    private var monitor: DataParityMonitor? = null

    val state: StateFlow<AccountLoad<DataHealth>> = data
        .flatMapLatest { it?.state ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        val check = shared.dataCheck(session)
        monitor = check
        data.value = DataHealthData(
            shared.engine, shared.listener, shared.platformConfigSnapshots, session,
            latestEntry = check.log.map { it.lastOrNull() },
            checking = check.isRunning,
        )
    }

    fun checkNow() {
        monitor?.checkNow()
    }
}

@Composable
fun DataHealthScreen(session: Session, shared: SessionDataViewModel, viewModel: DataHealthViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    DataHealthContent(state, onBack, onCheckNow = viewModel::checkNow)
}

/**
 * iOS `DataHealthView`: the "Data check" panel while `dataCheckPanelVisible` is true, else nothing (no gap). The title
 * (red when the tone is `warning`) and lines are `dataParitySummary`'s. "Check now" ("Checking…" and off while a check
 * runs) runs the data check (iOS `DataParityPanel`, `dataCheck.checkNow`).
 */
@Composable
internal fun DataHealthContent(state: AccountLoad<DataHealth>, onBack: () -> Unit, onCheckNow: () -> Unit = {}) {
    // iOS `DataHealthView` has only an inline `.navigationTitle` and no navy (`DataParityPanel.swift` :26–27): the system bar.
    PPPage(systemBar = true, title = stringResource(R.string.data_health_title), tag = "dataHealth", onBack = onBack) {
        stateItems(state.asPageState(), "dataHealth") { health ->
            val summary = health.summary
            if (health.panelVisible && summary != null) {
                item {
                    Column(
                        Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PPInk.Ink3.copy(alpha = 0.08f))
                            .padding(12.dp).testTag("dataHealth.dataCheck"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Checklist, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.data_health_check), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = onCheckNow,
                                enabled = !health.checking,
                                modifier = Modifier.testTag("dataCheck.checkNow"),
                            ) {
                                Text(
                                    stringResource(if (health.checking) R.string.data_health_checking else R.string.data_health_check_now),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Text(
                            summary.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (summary.tone == "warning") PPInk.RedText else PPInk.Ink,
                            modifier = Modifier.testTag("dataHealth.dataCheck.title"),
                        )
                        summary.lines.forEachIndexed { i, line ->
                            Text(line, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2, modifier = Modifier.testTag("dataHealth.dataCheck.line.$i"))
                        }
                    }
                }
            }
        }
    }
}
