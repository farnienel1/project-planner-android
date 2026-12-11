package us.projectplanner.android.data

import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.DataParityCheckDefinition
import us.projectplanner.android.rulebook.DataParityListInput
import us.projectplanner.android.rulebook.DataParityResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dataParityCheck
import us.projectplanner.android.rulebook.dataParityCheckDue
import us.projectplanner.android.rulebook.dataParityChecks
import us.projectplanner.android.rulebook.dataParityConfirm
import us.projectplanner.android.rulebook.dataParityConfirmDelayMs
import us.projectplanner.android.rulebook.dataParityLogAppend
import us.projectplanner.android.rulebook.dataParityLogEntry
import us.projectplanner.android.rulebook.dataParityMinIntervalMs
import us.projectplanner.android.rulebook.dataParitySumCounts
import us.projectplanner.android.rulebook.isLegacyPlaceholderDocumentIds

/** The server side of the data check. Firestore: [FirestoreDataParityServer]. */
interface DataParityServer {
    /**
     * The server's `count()` (server source, never the cache) of each query of [query], in order, exactly as the listener
     * runs them; null for a count that could not be read. Empty when the listener has no query. Never asked for a plan
     * that reads single documents.
     */
    suspend fun counts(query: ParityQuery): List<Long?>

    /**
     * True when every write this phone has queued was confirmed by the server within [timeoutMs] (then no list has
     * unconfirmed writes, whatever its last snapshot said); false offline or while a write is on its way. iOS
     * `DataParityMonitor.pendingWritesSettled`.
     */
    suspend fun pendingWritesSettled(timeoutMs: Long): Boolean
}

/**
 * This phone's data-check log for one organisation (never Firestore). iOS: `UserDefaults` `pp.dataParity.v1.{orgId}`.
 * Called off the main thread (disk and JSON).
 */
interface DataParityLogStore {
    fun load(organizationId: String): List<JsonObject>
    fun save(organizationId: String, log: List<JsonObject>)
}

/**
 * The data check (RULEBOOK §27, parity A25), read only and silent. The twin of iOS `Core/DataParityMonitor.swift`.
 *
 * For each list in `DATA_PARITY_CHECKS` this phone listens to ([DataParityLedger]), the server's `count()` of exactly the
 * listener's query ([DataParityServer]) is compared with the documents that listener holds, through `dataParityCheck`.
 * A list with this phone's unconfirmed writes (unless every write is confirmed within 5 s), with no server answer yet,
 * that reads single documents, or that no screen listens to now, is passed as skipped and the rulebook records why.
 * Projects and small works pass the jobs their reader kept plus the legacy placeholder document it drops
 * (`isLegacyPlaceholderDocumentId`) as `readerDroppedCount`, as iOS passes its store's list.
 *
 * A difference is acted on only when a second look `DATA_PARITY_CONFIRM_DELAY_MS` later finds it again
 * (`dataParityConfirm`). Then those lists' listeners are removed and attached again (self-heal, iOS `heal` :333), the
 * lists are compared again, and `dataParityLogEntry` records the result with `healed`. The log is kept on this phone only
 * (`dataParityLogAppend`). Nothing is written to Firestore.
 *
 * While a check runs it subscribes to [holdLists] itself (every list the session listens to), so a list whose screen is
 * closed is listening again, as iOS stores stay attached. It compares once each held list has had a server answer, or
 * after [listWaitMs], and lets them go afterwards. A list re-attached within 30 minutes of its last listen resumes from
 * Firestore's resume token, so holding it costs only the changes since (known issue #74).
 *
 * Runs on open (once the listeners have had [openDelayMs] to load), on return to the foreground (after the same wait,
 * while the listeners re-attach), every
 * `DATA_PARITY_MIN_INTERVAL_MS` while the app is in the foreground, and on "Check now"; whether each runs is
 * `dataParityCheckDue` (never offline). When the rulebook has no answer, nothing is compared, reloaded or recorded.
 *
 * One per session: a switch of organisation or a sign-out cancels [scope], so a check never reloads another company's
 * listener (iOS `healAllowed`).
 */
class DataParityMonitor(
    private val engine: RulebookEngine,
    private val ledger: DataParityLedger,
    private val server: DataParityServer,
    private val logStore: DataParityLogStore,
    private val online: StateFlow<Boolean>,
    private val organizationId: String,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** iOS `openDelayNanoseconds`: listeners usually deliver their first snapshot well within this. */
    private val openDelayMs: Long = 20_000,
    /** iOS `healSettleNanoseconds`: time for a re-attached listener to deliver its fresh snapshot. */
    private val healSettleMs: Long = 3_000,
    /** iOS `pendingWritesSettled(timeoutSeconds: 5)`. */
    private val writesSettleMs: Long = 5_000,
    /** The shortest wait between two timer checks (iOS `max(60_000, interval)`). */
    private val minTimerMs: Long = 60_000,
    /** The session's list flows; each check collects them while it runs. */
    private val holdLists: List<Flow<*>> = emptyList(),
    /** The longest a check waits for the held lists' server answers (the same wait as [openDelayMs] on iOS). */
    private val listWaitMs: Long = 20_000,
    /** Where the log is loaded and saved. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _log = MutableStateFlow<List<JsonObject>>(emptyList())

    /** This phone's results for the organisation, newest last (`dataParityLogEntry` rows). */
    val log: StateFlow<List<JsonObject>> = _log.asStateFlow()

    private val _running = MutableStateFlow(false)

    /** A check is under way ("Checking…"). */
    val isRunning: StateFlow<Boolean> = _running.asStateFlow()

    private val oneAtATime = Mutex()
    private var started = false
    @Volatile private var foreground = true

    /** This phone's log, read once off the main thread; every check waits for it, so none saves over an unread log. */
    private val loading: Deferred<Unit> = scope.async(io, start = CoroutineStart.LAZY) {
        _log.value = logStore.load(organizationId)
    }

    /** Loads this phone's log, then the "open" check and the timer. Once per session. */
    fun start() {
        synchronized(this) {
            if (started) return
            started = true
        }
        loading.start()
        scope.launch {
            delay(openDelayMs)
            run("open")
        }
        scope.launch {
            while (true) {
                val interval = engine.dataParityMinIntervalMs()
                delay(maxOf(minTimerMs, interval ?: minTimerMs))
                if (interval != null && foreground) run("timer")
            }
        }
    }

    /**
     * The app came to the foreground ([inForeground] true) or left it. A return runs the "foreground" check after
     * [openDelayMs], as "open", so the listeners re-attaching on the return have answered first; not when the app left
     * again meanwhile.
     */
    fun foregroundChanged(inForeground: Boolean) {
        val returned = inForeground && !foreground
        foreground = inForeground
        if (returned) scope.launch {
            delay(openDelayMs)
            if (foreground) run("foreground")
        }
    }

    /** "Check now" (`manual`). */
    fun checkNow() {
        scope.launch { run("manual") }
    }

    /** One check for [trigger] (`open`, `foreground`, `timer` or `manual`). Nothing when one is already running. */
    suspend fun run(trigger: String) {
        if (!oneAtATime.tryLock()) return
        try {
            loading.await()
            val due = engine.dataParityCheckDue(trigger, lastCheckedMs(), nowMs(), online.value) ?: return
            if (!due) return
            _running.value = true
            check(trigger)
        } finally {
            _running.value = false
            oneAtATime.unlock()
        }
    }

    private fun lastCheckedMs(): Long? =
        (_log.value.lastOrNull()?.get("atMs") as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong()

    private suspend fun check(trigger: String) {
        val checks = engine.dataParityChecks()?.takeIf { it.isNotEmpty() } ?: return
        coroutineScope {
            val holding = holdLists.map { list -> launch { list.collect { } } }
            try {
                awaitServerAnswers(checks)
                compareAndRecord(trigger, checks)
            } finally {
                holding.forEach { it.cancel() }
            }
        }
    }

    /**
     * Until every list of [checks] is live with a server answer (or failed), at most [listWaitMs]. A list still waiting
     * then is compared as it is: the rulebook skips it as `awaitingServerSnapshot` or `notListening`.
     */
    private suspend fun awaitServerAnswers(checks: List<DataParityCheckDefinition>) {
        withTimeoutOrNull(listWaitMs) {
            while (!checks.all { ledger.snapshot(it.collection)?.serverAnswered == true }) delay(LIST_POLL_MS)
        }
    }

    private suspend fun compareAndRecord(trigger: String, checks: List<DataParityCheckDefinition>) {
        val byKey = checks.associateBy { it.key }
        val first = compare(checks.map { it.key }, byKey) ?: return
        // The two-look rule: act only on a list a second look still finds different (a save in flight or a snapshot on
        // its way is not a lost record).
        var confirmed = first
        if (first.reloadKeys.isNotEmpty()) {
            delay(engine.dataParityConfirmDelayMs() ?: return)
            val second = compare(first.reloadKeys, byKey)
            confirmed = engine.dataParityConfirm(first, second) ?: return
        }
        var recheck: DataParityResult? = null
        if (confirmed.reloadKeys.isNotEmpty()) {
            confirmed.reloadKeys.forEach { key -> byKey[key]?.let { ledger.reload(it.collection) } }
            delay(healSettleMs)
            recheck = compare(confirmed.reloadKeys, byKey)
        }
        val entry = engine.dataParityLogEntry(nowMs(), trigger, confirmed, recheck) ?: return
        val next = engine.dataParityLogAppend(_log.value, entry) ?: return
        _log.value = next
        withContext(io) { logStore.save(organizationId, next) }
    }

    /**
     * A check's first look at every list of `DATA_PARITY_CHECKS`, exactly as [check] makes it, without the waits, the
     * second look, a reload or a log entry. Null when the rulebook had no answer. For `DataParityFixtureTest` (A82),
     * which feeds the mirrored fixture through the data layer and compares this with `expectedParityMismatches`.
     */
    @VisibleForTesting
    internal suspend fun firstLook(): DataParityResult? {
        val checks = engine.dataParityChecks()?.takeIf { it.isNotEmpty() } ?: return null
        return compare(checks.map { it.key }, checks.associateBy { it.key })
    }

    /** `dataParityCheck` of [keys]; null when the rulebook had no answer. */
    private suspend fun compare(keys: List<String>, byKey: Map<String, DataParityCheckDefinition>): DataParityResult? {
        val settled = server.pendingWritesSettled(writesSettleMs)
        val lists = keys.map { key -> probe(key, byKey[key], settled) ?: return null }
        return engine.dataParityCheck(lists)
    }

    /** What the listener for [key] holds and the server's count of its query, or why it is skipped. Null: no rule answer. */
    private suspend fun probe(key: String, definition: DataParityCheckDefinition?, writesSettled: Boolean): DataParityListInput? {
        val held = definition?.let { ledger.snapshot(it.collection) } ?: return DataParityListInput(key, skipped = "notListening")
        if (held.query.readsDocuments) return DataParityListInput(key, skipped = "documentReads")
        if (held.pendingWrites && !writesSettled) return DataParityListInput(key, skipped = "pendingWrites")
        if (!held.serverAnswered) return DataParityListInput(key, skipped = "awaitingServerSnapshot")
        val counts = server.counts(held.query)
        // No query at all (an empty plan) has no server count, as iOS `countPlan`.
        val serverCount = if (counts.isEmpty()) null else engine.dataParitySumCounts(counts)
        val kept = held.readerKeptIds ?: return DataParityListInput(key, serverCount = serverCount, localIds = held.ids)
        val placeholders = engine.isLegacyPlaceholderDocumentIds(held.ids) ?: return null
        return DataParityListInput(key, serverCount = serverCount, localIds = kept, readerDroppedCount = placeholders.count { it })
    }

    private companion object {
        /** How often a check looks whether the held lists have answered. */
        const val LIST_POLL_MS = 250L
    }
}
