package us.projectplanner.android.ui.nav

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.navigationPages
import javax.inject.Inject

/** Which More sheet rows a person gets. */
sealed interface MenuState {
    data object Loading : MenuState

    /** The engine had no answer: the sheet says "Couldn't load the rules — try again", never a guessed menu. */
    data object RulesUnavailable : MenuState

    /** `navigationPages`' page keys for the signed-in person. */
    data class Ready(val pages: Set<String>) : MenuState
}

/**
 * The signed-in person's main pages, from the rulebook (`navigationPages(user, { profileLoading })`, RULEBOOK §35). iOS:
 * `CanonicalBusinessEngine.navigationPages` behind `UserStore.canViewOperatives` and the other page checks. The user is
 * the stored users document; the session exists only once it was read, so the profile is never "loading" here.
 */
@HiltViewModel
class MenuViewModel @Inject constructor(private val engine: RulebookEngine) : ViewModel() {
    private val _state = MutableStateFlow<MenuState>(MenuState.Loading)
    val state: StateFlow<MenuState> = _state.asStateFlow()
    private var session: Session? = null
    private var asking: Job? = null

    fun open(session: Session) {
        if (this.session == session && _state.value != MenuState.RulesUnavailable) return
        this.session = session
        ask(session)
    }

    /** Asks again after "Couldn't load the rules — try again". */
    fun retry() {
        session?.let(::ask)
    }

    private fun ask(session: Session) {
        asking?.cancel()
        _state.value = MenuState.Loading
        asking = viewModelScope.launch {
            val pages = engine.navigationPages(session.userDocument, profileLoading = false)
            _state.value = pages?.let { MenuState.Ready(it.toSet()) } ?: MenuState.RulesUnavailable
        }
    }
}
