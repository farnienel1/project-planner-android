package us.projectplanner.android.ui.notifications

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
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
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountData
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.NotificationToggle
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.ReadOnlySwitchRow
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.settings.accountData
import us.projectplanner.android.ui.settings.asPageState
import javax.inject.Inject

/** My notifications, read only (A19): each toggle with its current value. Saving comes with the writes (wave 3). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MyNotificationsViewModel @Inject constructor(private val config: PlatformConfigRepository) : ViewModel() {
    private val data = MutableStateFlow<AccountData?>(null)

    val toggles: StateFlow<AccountLoad<List<NotificationToggle>>> = data
        .flatMapLatest { it?.notificationToggles ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = accountData(session, shared, config, viewModelScope)
    }
}

@Composable
fun MyNotificationsScreen(session: Session, shared: SessionDataViewModel, viewModel: MyNotificationsViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val toggles by viewModel.toggles.collectAsStateWithLifecycle()
    MyNotificationsContent(toggles, onBack)
}

/** iOS `SettingsNotificationsHubView` for one state (tests). */
@Composable
internal fun MyNotificationsContent(toggles: AccountLoad<List<NotificationToggle>>, onBack: () -> Unit) {
    PPPage(title = stringResource(R.string.account_my_notifications), tag = "settingsNotificationsHub", onBack = onBack) {
        stateItems(toggles.asPageState(), "settingsNotificationsHub") { rows ->
            item { GroupTitle(stringResource(R.string.my_notifications_section)) }
            if (rows.isEmpty()) {
                item {
                    SettingsCard(tag = "settingsNotificationsHub.empty") {
                        Text(stringResource(R.string.my_notifications_empty), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink3, modifier = Modifier.padding(16.dp))
                    }
                }
            } else {
                item {
                    SettingsCard {
                        rows.forEachIndexed { index, row ->
                            if (index > 0) CardDivider(16.dp)
                            ReadOnlySwitchRow(row.label, row.on, "settingsNotificationsHub.row.${row.key}.toggle", row.description)
                        }
                    }
                }
                item { SettingsFooter(stringResource(R.string.my_notifications_footer)) }
            }
        }
    }
}
