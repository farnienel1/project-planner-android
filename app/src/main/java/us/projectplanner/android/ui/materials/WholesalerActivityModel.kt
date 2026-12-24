package us.projectplanner.android.ui.materials

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.SentMoment
import us.projectplanner.android.data.WholesalerHistoryFilter
import us.projectplanner.android.data.WholesalerSend
import us.projectplanner.android.data.WholesalerSendsAccess
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PageState

// What a wholesaler's page shows of the quotes and orders sent to it (parity A51). Every word, day and figure comes from
// `WholesalerActivityData` (the rulebook); only the layout of the dates is chosen here.

/** One quote or order. */
data class WholesalerSendUi(
    val id: String,
    val isQuote: Boolean,
    /** "Order · 2 items" and "Cable × 2 · Pipe × 1" (`wholesalerSendSummary`). */
    val title: String,
    val summary: String,
    /** "Monday 14 December at 08:00" on an order, '' for none. */
    val delivery: String,
    val ago: SentAgo,
    /** "5 Dec 2026 at 09:00", in the organisation's zone. */
    val sentAt: String,
    val job: String?,
    /** "7 Dec 2026". */
    val materialsDay: String,
    val sentBy: String,
    val lines: List<SendLineUi>,
)

/** The figures and recent sends of a wholesaler's page. */
sealed interface WholesalerActivityUi {
    data object Loading : WholesalerActivityUi
    /** `canViewMaterialOrderHistory` says no: no figures, no recent activity and no history row. */
    data object Hidden : WholesalerActivityUi
    data object RulesUnavailable : WholesalerActivityUi
    data class Shown(
        /** Null ("—") while nothing sent to it is held and the server has not said so: a failed read, or only this phone's copy. */
        val totalOrders: Int?,
        val lastOrder: SentAgo?,
        val recent: List<WholesalerSendUi>,
        /** The history's Job and Ordered by menus ([us.projectplanner.android.data.WholesalerSends]). */
        val jobs: List<String>,
        val senders: List<String>,
    ) : WholesalerActivityUi
}

/** The history page: its filters and the sends that match. */
data class WholesalerHistoryUi(val filter: WholesalerHistoryFilter, val sends: PageState<List<WholesalerSendUi>>)

internal fun sentAgo(moment: SentMoment, nowMs: Long): SentAgo = MaterialsFormat.sentAgo(moment.atMs, nowMs, moment.dayKey, moment.daysAgo)

internal fun wholesalerSend(send: WholesalerSend, zone: String, nowMs: Long): WholesalerSendUi {
    val lines = (send.record["lines"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    return WholesalerSendUi(
        id = send.record.text("id").orEmpty(),
        // The reader's `requestType` is `quote` or `order`.
        isQuote = send.record.text("requestType") == WholesalerHistoryFilter.QUOTE,
        title = send.title,
        summary = send.summary,
        delivery = send.delivery,
        ago = sentAgo(send.sent, nowMs),
        sentAt = MaterialsFormat.moment(send.sent.atMs.toDouble(), zone),
        job = send.job,
        materialsDay = MaterialsFormat.medium(send.materialsDayKey),
        sentBy = send.record.text("sentBy").orEmpty(),
        lines = lines.zip(send.lineTexts) { line, text -> SendLineUi(line.text("name").orEmpty(), text) },
    )
}

internal fun wholesalerActivityUi(state: ReadState<WholesalerSendsAccess>, zone: String, nowMs: Long): WholesalerActivityUi = when (state) {
    ReadState.Loading -> WholesalerActivityUi.Loading
    ReadState.RulesUnavailable -> WholesalerActivityUi.RulesUnavailable
    is ReadState.Ready -> when (val access = state.value) {
        WholesalerSendsAccess.NotAllowed -> WholesalerActivityUi.Hidden
        is WholesalerSendsAccess.Allowed -> WholesalerActivityUi.Shown(
            totalOrders = access.sends.totalOrders.takeUnless { access.sends.history.isEmpty() && (state.fromCache || state.failedSources > 0) },
            lastOrder = access.sends.lastOrder?.let { sentAgo(it, nowMs) },
            recent = access.sends.recent.map { wholesalerSend(it, zone, nowMs) },
            jobs = access.sends.jobs,
            senders = access.sends.senders,
        )
    }
}
