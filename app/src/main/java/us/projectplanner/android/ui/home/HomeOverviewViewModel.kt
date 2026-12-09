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
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.HomeOverviewData
import us.projectplanner.android.data.HomeOverviewState
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * Home's date line, "N active projects", Up next and the Site map / Maintenance cards ([HomeOverviewData]), on the
 * session's shared listeners. iOS: `HomeView` (`homeGreetingHeader`, `todayOverviewCard`, `upNextSection`,
 * `siteMapHomeCard`, `maintenanceTeaserCompact`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeOverviewViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<HomeOverviewData?>(null)

    val state: StateFlow<HomeOverviewState> = data
        .flatMapLatest { it?.state ?: flowOf(HomeOverviewState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeOverviewState.Loading)

    /** `homeHeaderDayLabel`: "Wednesday 9 Dec" on the organisation's day. Null until (or without) an answer. */
    val dayLabel: StateFlow<String?> = data
        .flatMapLatest { it?.dayLabel ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = HomeOverviewData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope)
    }

    /** "Try again" under "Couldn't load the rules": the rulebook is asked again. */
    fun retry() {
        data.value?.retry()
    }
}
