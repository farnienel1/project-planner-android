package us.projectplanner.android.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.rulebookVersionLabel
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(private val engine: RulebookEngine) : ViewModel() {
    /** "Rules x.y.z" from the rulebook (§15, `rulebookVersionLabel`), or null while loading or if it had no answer. */
    private val label = MutableStateFlow<String?>(null)
    val rulesLabel: StateFlow<String?> = label.asStateFlow()

    init {
        viewModelScope.launch {
            val ready = engine.state.value as? EngineState.Ready ?: return@launch
            label.value = engine.rulebookVersionLabel(ready.stamp.version)
        }
    }
}
