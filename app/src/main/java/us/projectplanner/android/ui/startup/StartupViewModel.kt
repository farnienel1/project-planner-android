package us.projectplanner.android.ui.startup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AppForegrounds
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookEngine
import javax.inject.Inject

@HiltViewModel
class StartupViewModel @Inject constructor(private val engine: RulebookEngine, foregrounds: AppForegrounds) : ViewModel() {
    val engineState: StateFlow<EngineState> = engine.state

    init {
        // The app opened again while it was still running (Back closes its page on Android 10 and 11, not the app): the
        // phone's WebView may have been updated since the engine last looked, or be back after an update.
        if (engine.state.value is EngineState.Unsupported || engine.state.value is EngineState.Failed) retry()
        // Come back to: the rules that could not be loaded are tried again, also when they were lost while the app was away. Once
        // for each return, so rules that cannot load say so again. (Unsupported: its page asks, `UnsupportedPhoneScreen`.)
        viewModelScope.launch { foregrounds.returns.collect { if (engine.state.value is EngineState.Failed) engine.start() } }
    }

    fun retry() {
        viewModelScope.launch { engine.start() }
    }
}
