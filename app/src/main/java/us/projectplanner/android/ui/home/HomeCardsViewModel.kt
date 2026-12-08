package us.projectplanner.android.ui.home

import androidx.lifecycle.ViewModel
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
import us.projectplanner.android.data.AccountData
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.HomeCardsData
import us.projectplanner.android.data.HomeCardsState
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.accountData
import javax.inject.Inject

/** The Home avatar: the person's name (for initials) and safe photo URL, from the Settings hub's answers. */
data class HomeAvatar(val name: String, val photoUrl: String?)

/**
 * Home's admin cards ([HomeCardsData]) and the avatar that opens the profile page. iOS: `HomeView` with
 * `GettingStartedHomeCard`, `OrgComplianceHomeReminderCard` and the header's `ProfilePhotoAvatar`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeCardsViewModel @Inject constructor(private val config: PlatformConfigRepository) : ViewModel() {
    private val data = MutableStateFlow<Pair<HomeCardsData, AccountData>?>(null)

    val cards: StateFlow<HomeCardsState> = data
        .flatMapLatest { it?.first?.state ?: flowOf(HomeCardsState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeCardsState.Loading)

    val avatar: StateFlow<HomeAvatar?> = data
        .flatMapLatest { it?.second?.hub ?: flowOf(AccountLoad.Loading) }
        .map { load ->
            (load as? AccountLoad.Ready)?.value?.let { hub ->
                // As the Settings header: the stored name, else the email's first part.
                val name = hub.displayName ?: hub.email?.substringBefore('@')?.replaceFirstChar { it.uppercase() } ?: ""
                HomeAvatar(name, hub.photoUrl)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        val cards = HomeCardsData(shared.engine, shared.organization(session), shared.listener, session)
        data.value = cards to accountData(session, shared, config, viewModelScope)
    }
}
