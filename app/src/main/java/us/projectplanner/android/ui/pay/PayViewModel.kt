package us.projectplanner.android.ui.pay

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.PayData
import us.projectplanner.android.data.PayLoad
import us.projectplanner.android.data.PayeClaimEditor
import us.projectplanner.android.data.PayeClaims
import us.projectplanner.android.data.PersonalAuditsPage
import us.projectplanner.android.data.PersonalSiteAuditData
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.pay.claims.AuditCopyPdf
import us.projectplanner.android.ui.pay.claims.ClaimFormController
import us.projectplanner.android.ui.pay.claims.ClaimReportPdf
import us.projectplanner.android.ui.pay.claims.ClaimWords
import us.projectplanner.android.ui.pay.claims.ClaimsController
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.io.File
import javax.inject.Inject

/**
 * The pay pages' data for the session: one [PayData] (its listeners shared by every pay page) and one state per open
 * page. Every answer is the rulebook's; this only turns it into [PageState] for the shared page parts.
 */
@HiltViewModel
class PayViewModel @Inject constructor(
    private val editor: PayeClaimEditor,
    private val fetcher: StoredFileFetcher,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private var data: PayData? = null
    private var opened: String? = null
    private val states = HashMap<String, StateFlow<PageState<Any?>>>()
    private var engine: RulebookEngine? = null
    private var session: Session? = null
    private var audits: PersonalSiteAuditData? = null
    private val claimControllers = HashMap<String, ClaimsController>()

    fun open(session: Session, shared: SessionDataViewModel) {
        val key = "${session.uid}/${session.organizationId}"
        if (opened == key) return
        opened = key
        states.clear()
        claimControllers.clear()
        this.engine = shared.engine
        this.session = session
        data = PayData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope)
        audits = PersonalSiteAuditData(shared.engine, shared.listener, session, viewModelScope)
    }

    /** The viewer's temporary folder (`cache/viewer`, shared through `ViewerFileProvider`; swept hourly). */
    fun viewerFolder(): File = File(context.cacheDir, "viewer")

    /** The claim list's controller for [key] (a page and its arguments), kept while the pay pages are open. */
    fun claims(key: String): ClaimsController = claimControllers.getOrPut(key) {
        val session = session ?: error("PayViewModel.open first")
        val engine = engine ?: error("PayViewModel.open first")
        ClaimsController(engine, editor, session, viewModelScope, ClaimReportPdf(engine, fetcher, session.timeZone, ::viewerFolder))
    }

    /** A new Add / Edit form for [claims]. */
    fun claimForm(kind: String, claims: PayeClaims): ClaimFormController =
        ClaimFormController(engine ?: error("PayViewModel.open first"), editor, session ?: error("PayViewModel.open first"), viewModelScope, kind, claims)

    /** The rulebook's claim words for [kind]; null when the engine had no answer. */
    suspend fun claimWords(kind: String): ClaimWords? = engine?.let { ClaimWords.load(it, kind) }

    /** The signed-in person's personal site audits (for "Add site audit": only audits that already exist, owner Q36). */
    fun personalAudits(): Flow<SiteState<PersonalAuditsPage>> = audits?.page ?: error("PayViewModel.open first")

    /** Makes the frozen PDF copy of a personal site audit. */
    fun auditCopy(): AuditCopyPdf {
        val session = session ?: error("PayViewModel.open first")
        return AuditCopyPdf(engine ?: error("PayViewModel.open first"), fetcher, session.timeZone, ::viewerFolder)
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
