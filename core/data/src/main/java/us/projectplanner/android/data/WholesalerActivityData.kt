package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.calendarDaysBetween
import us.projectplanner.android.rulebook.canSendMaterialOrders
import us.projectplanner.android.rulebook.canViewMaterialOrderHistory
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.jobRecordRowsOfEach
import us.projectplanner.android.rulebook.materialSendLineTexts
import us.projectplanner.android.rulebook.parseMaterialSendRecords
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.taskViewerRoles
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.wholesalerActivity
import us.projectplanner.android.rulebook.wholesalerHistoryMatches
import us.projectplanner.android.rulebook.wholesalerSendWords

/** A moment something was sent: the organisation's day of it and how many calendar days before its today that was. */
data class SentMoment(val atMs: Long, val dayKey: String, val daysAgo: Int)

/** One quote or order sent to a wholesaler, with the rulebook's words. */
data class WholesalerSend(
    /** `parseMaterialSendRecordDocument`'s row. */
    val record: JsonObject,
    val sent: SentMoment,
    /** `wholesalerSendSummary`: "Order · 2 items" and "Cable × 2 · Pipe × 1". */
    val title: String,
    val summary: String,
    /** `formatMaterialDeliveryRequired` for an order ("Monday 14 December at 08:00"), '' for none. */
    val delivery: String,
    /** The organisation's day of the materials list, else of the send. */
    val materialsDayKey: String,
    /** `materialSendLineText` of each line, in the record's order. */
    val lineTexts: List<String>,
    /** "J-1 · Site" of the job it was for; null when this person's lists do not hold it (iOS `jobLabel(for:)`). */
    val job: String?,
)

/** What was sent to one wholesaler (`wholesalerActivity`). */
data class WholesalerSends(
    val totalOrders: Int,
    val lastOrder: SentMoment?,
    /** "Recent activity": the first few of [history]. */
    val recent: List<WholesalerSend>,
    /** Every quote and order, newest first. */
    val history: List<WholesalerSend>,
    /** The history's Job menu: every job this person's lists hold, "J-1 · Site" (iOS `jobOptions`). */
    val jobs: List<String> = emptyList(),
    /** Its Ordered by menu: who sent something to this wholesaler and everyone who may order now (iOS `orderedByOptions`). */
    val senders: List<String> = emptyList(),
)

sealed interface WholesalerSendsAccess {
    /** `canViewMaterialOrderHistory` says no (as the Firestore rules do): nothing is read, and no figures show. */
    data object NotAllowed : WholesalerSendsAccess
    data class Allowed(val sends: WholesalerSends) : WholesalerSendsAccess
}

/** The history's filters (iOS `WholesalerSendHistoryView`). [job] and [sender] are picked from [WholesalerSends.jobs] and [WholesalerSends.senders]. */
data class WholesalerHistoryFilter(
    val requestType: String = QUOTE,
    val job: String? = null,
    val sender: String? = null,
    val dayKey: String? = null,
    val query: String = "",
) {
    /** iOS: "Clear" shows when any filter is set (the kind is not one). */
    val isSet: Boolean get() = job != null || sender != null || dayKey != null || query.isNotEmpty()

    companion object {
        const val QUOTE = "quote"
        const val ORDER = "order"
    }
}

/**
 * What the organisation sent to one wholesaler (parity A51; iOS `WholesalerDetailView`'s stats, "Recent activity" and
 * `WholesalerSendHistoryView`), read only: every `materialSendRecords` document (iOS `loadAllMaterialSendRecords`)
 * through `parseMaterialSendRecordDocument`, then `wholesalerActivity`. Read only for whom `canViewMaterialOrderHistory`
 * allows, which is who the Firestore rules let read them. Days are the organisation's, never the phone's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WholesalerActivityData(
    private val engine: RulebookEngine,
    viewer: Flow<ViewerState>,
    jobs: Flow<Live?>,
    users: Flow<Live>,
    listener: PlannedListener,
    private val session: Session,
    wholesaler: Flow<ReadState<JsonObject?>>,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    /** Bumped by [retry]: the rulebook's questions run again over what is held. */
    private val retries = MutableStateFlow(0)

    /** "Try again" after "Couldn't load the rules — try again". */
    fun retry() {
        retries.value += 1
    }

    private val allowed: Flow<ReadState<Boolean>> = combine(viewer, retries) { state, _ -> state }.mapLatest { state ->
        when (state) {
            ViewerState.Loading -> ReadState.Loading
            ViewerState.RulesUnavailable -> ReadState.RulesUnavailable
            is ViewerState.Ready -> (state.viewer.viewer["role"] as? JsonObject)?.let { engine.canViewMaterialOrderHistory(it) }
                ?.let { ReadState.Ready(it) } ?: ReadState.RulesUnavailable
        }
    }.distinctUntilChanged()

    private val records: Flow<Live> = listener.readRows(session.organizationId, flowOf(listOf(PlannedQuery.All("materialSendRecords"))), retries) {
        engine.parseMaterialSendRecords(it, session.timeZone)
    }

    /** [mayOrder] of the organisation's people; null without a rulebook answer. */
    private val orderers: Flow<List<String>?> = combine(users, retries) { people, _ -> people }.mapLatest { people ->
        (people as? Live.Rows)?.let { mayOrder(it.items) }
    }.distinctUntilChanged()

    private val sends: Flow<ReadState<WholesalerSendsAccess>> =
        combine(wholesaler, records, combine(jobs, orderers, ::Pair), organizationMidnights(engine, session.timeZone, nowMs), retries) { w, r, (j, o), now, _ -> Sources(w, r, j, o, now) }
            .mapLatest { build(it) }

    val state: Flow<ReadState<WholesalerSendsAccess>> = allowed.flatMapLatest { allowed ->
        when (allowed) {
            ReadState.Loading -> flowOf(ReadState.Loading)
            ReadState.RulesUnavailable -> flowOf(ReadState.RulesUnavailable)
            is ReadState.Ready -> if (allowed.value) sends else flowOf(ReadState.Ready(WholesalerSendsAccess.NotAllowed))
        }
    }.distinctUntilChanged().shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /**
     * [WholesalerSends.history] through [filter]: the kind, the materials day and the search by `wholesalerHistoryMatches`;
     * the job and the sender are the ones the person picked from the two menus.
     */
    fun history(filter: WholesalerHistoryFilter): Flow<ReadState<List<WholesalerSend>>> = state.mapLatest { state ->
        state.then { access ->
            val all = (access as? WholesalerSendsAccess.Allowed)?.sends?.history.orEmpty()
            val matches = engine.wholesalerHistoryMatches(all.map { it.record }, filter.requestType, filter.dayKey, filter.query, session.timeZone)
                ?: return@then null
            all.zip(matches).filter { (send, matches) ->
                matches && (filter.job == null || send.job == filter.job) && (filter.sender == null || send.record.text("sentBy") == filter.sender)
            }.map { it.first }
        }
    }.distinctUntilChanged()

    private class Sources(val wholesaler: ReadState<JsonObject?>, val records: Live, val jobs: Live?, val orderers: List<String>?, val now: Long)

    private suspend fun build(s: Sources): ReadState<WholesalerSendsAccess> {
        val unavailable = ReadState.RulesUnavailable
        if (s.wholesaler is ReadState.RulesUnavailable || s.records is Live.RulesUnavailable) return unavailable
        if (s.wholesaler !is ReadState.Ready) return ReadState.Loading
        val records = s.records as Live.Rows
        val firm = s.wholesaler.value
            ?: return ReadState.Ready(WholesalerSendsAccess.Allowed(WholesalerSends(0, null, emptyList(), emptyList())), s.wholesaler.fromCache)
        val activity = engine.wholesalerActivity(firm, records.items) ?: return unavailable
        val byId = records.items.associateBy { it.text("id") }
        val sent = activity.recordIds.map { byId[it] ?: return unavailable }
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(s.now), session.timeZone) ?: return unavailable
        val moments = moments(sent.map { it.ms("sentAtMs") ?: return unavailable } + listOfNotNull(activity.lastOrderMs), today) ?: return unavailable
        val words = engine.wholesalerSendWords(sent, session.timeZone) ?: return unavailable
        val lines = sent.map { r -> (r["lines"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty() }
        val texts = ArrayDeque(engine.materialSendLineTexts(lines.flatten()) ?: return unavailable)
        val jobRows = (s.jobs as? Live.Rows)?.items.orEmpty()
        val jobs = jobsOfRecords(engine, sent.mapNotNull { it.text("projectId") }.distinct(), jobRows)?.mapValues { jobLabel(it.value) } ?: return unavailable
        val orderers = s.orderers ?: return unavailable
        val history = sent.mapIndexed { i, record ->
            WholesalerSend(
                record = record,
                sent = moments[i],
                title = words[i].title,
                summary = words[i].lines,
                delivery = words[i].delivery,
                materialsDayKey = record.text("materialsDayKey")?.ifEmpty { null } ?: moments[i].dayKey,
                lineTexts = lines[i].map { texts.removeFirst() },
                job = record.text("projectId")?.let(jobs::get),
            )
        }
        val sends = WholesalerSends(
            totalOrders = activity.totalOrders,
            lastOrder = if (activity.lastOrderMs == null) null else moments.last(),
            recent = history.take(activity.recentRecordIds.size),
            history = history,
            jobs = jobRows.map(::jobLabel).distinct().sorted(),
            senders = (sent.mapNotNull { it.text("sentBy")?.takeIf(String::isNotBlank) } + orderers).distinct().sorted(),
        )
        // Nothing sent to them among the records this phone has: "none" only if the server said so. Other pages keep the records of
        // single jobs here, so some records on this phone are not all of them.
        return ReadState.Ready(
            WholesalerSendsAccess.Allowed(sends), records.fromCache, records.failedSources, unread = if (history.isEmpty()) records.missingNotRead() else null,
        )
    }

    private suspend fun moments(times: List<Long>, today: String): List<SentMoment>? {
        val days = engine.dayKeysInOrganizationZone(times.map(DailyOverviewInput::iso), session.timeZone) ?: return null
        val ago = days.distinct().associateWith { engine.calendarDaysBetween(it, today) ?: return null }
        return times.zip(days) { at, day -> SentMoment(at, day, ago.getValue(day)) }
    }

    /** "J-1 · Site". */
    private fun jobLabel(job: JsonObject) = "${job.text("jobNumber").orEmpty()} · ${job.text("siteName").orEmpty()}"

    /**
     * Everybody active who may order (`canSendMaterialOrders` of their `taskViewerRole`, iOS `canPlaceMaterialOrders`), by
     * the name a send carries (`personSignatureName`). Null without an answer.
     */
    private suspend fun mayOrder(people: List<JsonObject>): List<String>? {
        val active = people.filter { it.flag("isActive") != false }
        if (active.isEmpty()) return emptyList()
        val roles = engine.taskViewerRoles(active) ?: return null
        val may = roles.distinct().associateWith { engine.canSendMaterialOrders(it) ?: return null }
        return active.zip(roles).filter { (_, role) -> may.getValue(role) }
            .map { (person, _) -> engine.personSignatureName(person) ?: return null }.filter(String::isNotBlank)
    }

    private fun JsonObject.ms(name: String): Long? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toLong()
}

/**
 * The job behind each of [ids], the `projectId`s stored on orders: the job with that very id, else the one whose record it is
 * (`jobRecordRows`: any spelling of its id, and the id an older iPhone worked out for it). An id of no job is left out. Null
 * when the engine had no answer.
 */
internal suspend fun jobsOfRecords(engine: RulebookEngine, ids: List<String>, jobs: List<JsonObject>): Map<String, JsonObject>? {
    val byId = jobs.associateBy { it.text("id") }
    val found = HashMap<String, JsonObject>()
    ids.forEach { id -> byId[id]?.let { found[id] = it } }
    val left = ids.filterNot(found::containsKey)
    if (left.isEmpty() || jobs.isEmpty()) return found
    val rows = engine.jobRecordRowsOfEach(left.map { JsonObject(mapOf("projectId" to JsonPrimitive(it))) }, jobs.map { it.text("id").orEmpty() }) ?: return null
    jobs.zip(rows).forEach { (job, mine) -> mine.forEach { row -> row.text("projectId")?.let { found.putIfAbsent(it, job) } } }
    return found
}
