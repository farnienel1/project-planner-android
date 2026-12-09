package us.projectplanner.android.ui.pay

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.PayData
import us.projectplanner.android.data.PayLoad
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * The pay pages' data for the session: one [PayData] (its listeners shared by every pay page) and one state per open
 * page. Every answer is the rulebook's; this only turns it into [PageState] for the shared page parts.
 */
@HiltViewModel
class PayViewModel @Inject constructor() : ViewModel() {
    private var data: PayData? = null
    private var opened: String? = null
    private val states = HashMap<String, StateFlow<PageState<Any?>>>()

    fun open(session: Session, shared: SessionDataViewModel) {
        val key = "${session.uid}/${session.organizationId}"
        if (opened == key) return
        opened = key
        states.clear()
        data = PayData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope)
    }

    /** The live state of one page, made once per [key] (a page and its arguments). */
    @Suppress("UNCHECKED_CAST")
    fun <T> state(key: String, make: (PayData) -> Flow<PayLoad<T>>): StateFlow<PageState<T>> =
        states.getOrPut(key) {
            val source = data ?: error("PayViewModel.open first")
            make(source).map { it.page() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)
        } as StateFlow<PageState<T>>
}

/** A rulebook load as the shared page state. */
fun <T> PayLoad<T>.page(): PageState<T> = when (this) {
    PayLoad.Loading -> PageState.Loading
    PayLoad.RulesUnavailable -> PageState.RulesUnavailable
    is PayLoad.Ready -> PageState.Ready(value, offline)
}
