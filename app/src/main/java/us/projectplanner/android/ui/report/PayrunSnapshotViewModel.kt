package us.projectplanner.android.ui.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.PayData
import us.projectplanner.android.data.PayrunSnapshotData
import us.projectplanner.android.data.PayrunSnapshotLoad
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserDeleteReads
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * Weekly report → Payrun Snapshot (A36, read only). iOS `PayrunSnapshotView`. The data is [PayrunSnapshotData]; this
 * holds the period picked and turns the rulebook's answers into the page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PayrunSnapshotViewModel @Inject constructor(private val reads: UserDeleteReads) : ViewModel(), StartsAgain {
    private data class Source(val engine: RulebookEngine, val data: PayrunSnapshotData)

    private var opened: Pair<Session, SessionDataViewModel>? = null
    private val source = MutableStateFlow<Source?>(null)
    private val kind = MutableStateFlow<String?>(null)
    private val custom = MutableStateFlow<Pair<String, String>?>(null)

    val ui: StateFlow<PayrunSnapshotUiState> = source
        .flatMapLatest { s -> s?.let { s.data.load.mapLatest { s to it } } ?: flowOf(null) }
        .let { flow -> combine(flow, kind, custom) { loaded, k, c -> Triple(loaded, k, c) } }
        .mapLatest { (loaded, k, c) ->
            val (s, load) = loaded ?: return@mapLatest PayrunSnapshotUiState.Loading
            when (load) {
                PayrunSnapshotLoad.Loading -> PayrunSnapshotUiState.Loading
                PayrunSnapshotLoad.RulesUnavailable -> PayrunSnapshotUiState.RulesUnavailable
                PayrunSnapshotLoad.Locked -> PayrunSnapshotUiState.Locked
                is PayrunSnapshotLoad.Stopped -> PayrunSnapshotUiState.Stopped(load.message)
                is PayrunSnapshotLoad.Ready -> PayrunSnapshotPresent.present(s.engine, s.data.builder, load.snapshot, k, c)
                    ?.let { page ->
                        page.bookingsNeededFrom?.let(s.data::need)
                        PayrunSnapshotUiState.Ready(page, load.offline)
                    } ?: PayrunSnapshotUiState.RulesUnavailable
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PayrunSnapshotUiState.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (opened?.first == session && source.value != null) return
        opened = session to shared
        startAgain()
        start(session, shared)
    }

    /** iOS `PayrunSnapshotView`: `kind` and the custom days are the view's own; each visit picks the first period again. */
    override fun startAgain() {
        kind.value = null
        custom.value = null
    }

    private fun start(session: Session, shared: SessionDataViewModel) {
        val org = shared.organization(session)
        val pay = PayData(shared.engine, org, shared.listener, session, viewModelScope)
        source.value = Source(shared.engine, PayrunSnapshotData(shared.engine, pay, org, shared.listener, session, shared.platformConfigSnapshots, reads, needDays = { shared.need(NEEDED_DAYS, it) }, online = shared.isOnline))
    }

    /** "Try again": everything is read and asked again, also where the booking download starts. The period picked stays. */
    fun retry() {
        val (session, shared) = opened ?: return
        shared.organization(session).retryDownloadStart()
        start(session, shared)
    }

    fun pick(next: String) {
        kind.value = next
    }

    /** The custom range's days from the date pickers (`YYYY-MM-DD`); the rulebook puts them in order. */
    fun pickCustom(startDayKey: String, endDayKey: String) {
        custom.value = startDayKey to endDayKey
        kind.value = "custom"
    }

    private companion object {
        /** This page's name for the days it asks the booking download to hold. */
        const val NEEDED_DAYS = "payrunSnapshot"
    }
}
