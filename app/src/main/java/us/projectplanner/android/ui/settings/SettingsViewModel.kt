package us.projectplanner.android.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AccountData
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SettingsHub
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.rulebookVersionLabel
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** The Settings hub (iOS `SettingsView`): the person's header and rows from [AccountData], and the footers. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SettingsViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val config: PlatformConfigRepository,
) : ViewModel() {
    /** "Rules x.y.z" from the rulebook (§15, `rulebookVersionLabel`), or null while loading or if it had no answer. */
    private val label = MutableStateFlow<String?>(null)
    val rulesLabel: StateFlow<String?> = label.asStateFlow()

    private val data = MutableStateFlow<AccountData?>(null)

    val hub: StateFlow<AccountLoad<SettingsHub>> = data
        .flatMapLatest { it?.hub ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    init {
        viewModelScope.launch {
            val ready = engine.state.filterIsInstance<EngineState.Ready>().first()
            label.value = engine.rulebookVersionLabel(ready.stamp.version)
        }
    }

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = accountData(session, shared, config, viewModelScope)
    }
}
