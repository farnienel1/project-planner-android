package us.projectplanner.android.ui.startup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AppForegrounds
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookEngine
import javax.inject.Inject

@HiltViewModel
class StartupViewModel @Inject constructor(private val engine: RulebookEngine, foregrounds: AppForegrounds, retries: ReadRetries) : ViewModel() {
    private val shown = MutableStateFlow(AppRules.of(engine.state.value))
    val rules: StateFlow<AppRules> = shown.asStateFlow()

    init {
        viewModelScope.launch {
            engine.state.collect { now ->
                val before = shown.value
                shown.value = before.after(now)
                // The rules are back under an app that stayed open: whatever they were asked meanwhile, and could not answer, is asked again.
                if (before.appOpen && now is EngineState.Ready && now != before.engine) retries.ask()
            }
        }
        // The app opened again while it was still running (Back closes its page on Android 10 and 11, not the app): the
        // phone's WebView may have been updated since the engine last looked, or be back after an update.
        if (engine.state.value is EngineState.Unsupported || engine.state.value is EngineState.Failed) retry()
        // Come back to: the rules that could not be loaded are tried again, also when they were lost while the app was away. Once
        // for each return, so rules that cannot load say so again. A phone too old for them too: its page asks as well
        // (`UnsupportedPhoneScreen`), but under the app lock's cover there is no page, back from the Play Store.
        viewModelScope.launch { foregrounds.returns.collect { if (engine.state.value.let { it is EngineState.Unsupported || it is EngineState.Failed }) engine.start() } }
    }

    fun retry() {
        viewModelScope.launch { engine.start() }
    }
}
