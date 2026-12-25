package us.projectplanner.android.ui.startup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookEngine
import javax.inject.Inject

@HiltViewModel
class StartupViewModel @Inject constructor(private val engine: RulebookEngine) : ViewModel() {
    val engineState: StateFlow<EngineState> = engine.state

    init {
        // The app opened again while it was still running (Back closes its page on Android 10 and 11, not the app): the
        // phone's WebView may have been updated since the engine last looked.
        if (engine.state.value is EngineState.Unsupported) retry()
    }

    fun retry() {
        viewModelScope.launch { engine.start() }
    }
}
