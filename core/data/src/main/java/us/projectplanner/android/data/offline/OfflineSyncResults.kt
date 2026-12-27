package us.projectplanner.android.data.offline

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.OfflineSyncResultRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlineSyncResultNotificationText
import us.projectplanner.android.rulebook.offlineSyncResultRows

/**
 * One queued action the server refused when the phone came back online (RULEBOOK §2 "Not synced" summary), as kept
 * on this phone: the input of `offlineSyncResultRows`. The twin of iOS `OfflineSyncResultRecord`.
 *
 * @property organizationId the change's own company, which may not be the open one.
 * @property kind `create`, `replace`, `delete` or `edit` (`OFFLINE_SYNC_RESULT_KINDS`).
 * @property reason one of `OFFLINE_SYNC_RESULT_REASONS`.
 * @property live the changed booking as the server has it now; with [liveRead] true and [live] null it is gone; with
 *   [liveRead] false it was not read (the rule then says "Changed on another device").
 * @property timeZone that company's IANA zone; null when the change did not carry it (then the open company's is used).
 */
@Serializable
data class OfflineSyncResultRecord(
    val id: String,
    val organizationId: String,
    val userId: String,
    val kind: String,
    val reason: String,
    val attempted: SyncSummaryBooking? = null,
    val replaced: List<SyncSummaryBooking> = emptyList(),
    val live: SyncSummaryBooking? = null,
    val liveRead: Boolean = false,
    val atMs: Long,
    val announced: Boolean = false,
    val timeZone: String? = null,
) {
    /** As `offlineSyncResultRows` reads one result (iOS `ruleInput`): `live` only when it was read, null when gone. */
    fun ruleInput(): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        out["id"] = JsonPrimitive(id)
        out["kind"] = JsonPrimitive(kind)
        out["reason"] = JsonPrimitive(reason)
        out["atMs"] = JsonPrimitive(atMs)
        out["organizationId"] = JsonPrimitive(organizationId)
        timeZone?.let { out["timeZone"] = JsonPrimitive(it) }
        attempted?.let { out["attempted"] = it.json() }
        if (replaced.isNotEmpty()) out["replaced"] = JsonArray(replaced.map { it.json() })
        if (liveRead) out["live"] = live?.json() ?: JsonNull
        return JsonObject(out)
    }
}

/**
 * Shows the local notification about refused changes (iOS `UNUserNotificationCenter` in `announceNew`). Returns false
 * when it could not be shown (notifications are off, or posting failed): the app then shows the "Not synced" banner.
 */
fun interface SyncResultNotifier {
    fun notify(title: String, body: String): Boolean
}

@Serializable
private data class SavedResults(val records: List<OfflineSyncResultRecord> = emptyList(), val showsBanner: Boolean = false)

/**
 * The refused queued actions shown on "Not synced" (RULEBOOK §2, 1.86.0). The twin of iOS `OfflineSyncResultStore`:
 * kept on this phone only (never Firestore), per account, until the person taps "Got it". After a sync pass that
 * recorded new ones the phone shows ONE local notification (`offlineSyncResultNotificationText`); when notifications
 * are off it shows the banner (`OFFLINE_SYNC_RESULT_BANNER`) instead. Which rows show and every word on them are the
 * rulebook's (`offlineSyncResultRows`).
 */
class OfflineSyncResultStore(
    private val engine: RulebookEngine,
    private val file: OutboxFile,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()
    private val recordsState = MutableStateFlow<List<OfflineSyncResultRecord>>(emptyList())
    private val bannerState = MutableStateFlow(false)
    private var loaded = false

    /** Every record on this phone, every account's (screens use [visible]). */
    val records: StateFlow<List<OfflineSyncResultRecord>> = recordsState.asStateFlow()

    /** Notifications were off when results were recorded: the banner shows until the page is opened. */
    val showsBanner: StateFlow<Boolean> = bannerState.asStateFlow()

    suspend fun load() = lock.withLock { loadLocked() }

    /** The signed-in account's records: another account's never show on this phone (iOS `visibleRecords`). */
    fun visible(records: List<OfflineSyncResultRecord>, userId: String?): List<OfflineSyncResultRecord> {
        val uid = userId?.trim().orEmpty()
        return records.filter { it.userId.isEmpty() || it.userId == uid }
    }

    /**
     * The page's rows from the rulebook, every company's; null without an answer. [timeZone] and [openOrganizationId] are the
     * open organisation's.
     */
    suspend fun rows(records: List<OfflineSyncResultRecord>, userId: String?, timeZone: String, openOrganizationId: String): List<OfflineSyncResultRow>? =
        engine.offlineSyncResultRows(visible(records, userId).map { it.ruleInput() }, timeZone, openOrganizationId)

    suspend fun record(record: OfflineSyncResultRecord) = lock.withLock {
        loadLocked()
        save(recordsState.value.filterNot { it.id == record.id } + record, bannerState.value)
    }

    /** "Got it". */
    suspend fun dismiss(id: String) = lock.withLock {
        loadLocked()
        val left = recordsState.value.filterNot { it.id == id }
        save(left, bannerState.value && left.isNotEmpty())
    }

    /** The page was opened: the banner has done its job. */
    suspend fun markSeen() = lock.withLock {
        loadLocked()
        save(recordsState.value, false)
    }

    /**
     * After a sync pass: one local notification for [userId]'s records not announced yet, or the banner when it could
     * not be shown. Without the rulebook's text the banner shows (never a guessed text).
     */
    suspend fun announceNew(userId: String?, notifier: SyncResultNotifier) {
        val count = lock.withLock {
            loadLocked()
            val fresh = visible(recordsState.value, userId).filter { !it.announced }.map { it.id }.toSet()
            if (fresh.isEmpty()) return
            save(recordsState.value.map { if (it.id in fresh) it.copy(announced = true) else it }, bannerState.value)
            visible(recordsState.value, userId).size
        }
        val text = engine.offlineSyncResultNotificationText(count)
        val shown = text != null && runCatching { notifier.notify(text.title, text.body) }.getOrDefault(false)
        if (!shown) lock.withLock { save(recordsState.value, true) }
    }

    private suspend fun loadLocked() {
        if (loaded) return
        val text = withContext(io) { file.read() }
        loaded = true
        if (text == null) return
        val saved = runCatching { json.decodeFromString(SavedResults.serializer(), text) }.getOrNull()
        if (saved == null) {
            runCatching { withContext(io) { file.keepAside(text) } }
            return
        }
        recordsState.value = saved.records
        bannerState.value = saved.showsBanner && saved.records.isNotEmpty()
    }

    private suspend fun save(records: List<OfflineSyncResultRecord>, showsBanner: Boolean) {
        val banner = showsBanner && records.isNotEmpty()
        withContext(io) { file.write(json.encodeToString(SavedResults.serializer(), SavedResults(records, banner))) }
        recordsState.value = records
        bannerState.value = banner
    }
}
