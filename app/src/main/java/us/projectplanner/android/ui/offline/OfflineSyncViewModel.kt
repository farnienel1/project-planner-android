package us.projectplanner.android.ui.offline

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.ReplaceQuestions
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.LastSynced
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.data.offline.OfflineSyncResultRecord
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.data.offline.watch
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.OfflineSyncResultRow
import us.projectplanner.android.rulebook.OfflineSyncResultTexts
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.claimEvidencePhotoStampTextEach
import us.projectplanner.android.rulebook.lateRefusalTitle
import us.projectplanner.android.rulebook.offlineLastUpdatedLabel
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.offlineSyncResultTexts
import us.projectplanner.android.ui.session.OneSignOut
import javax.inject.Inject
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.offlineSyncBookingText
import java.time.Instant

/**
 * One queued change as the sync list shows it. [operation] and [collection] name a booking change (iOS
 * `displayTitle` by operation) and say which can be undone ([undoable]).
 */
data class QueuedChange(
    val id: String,
    val actionId: String,
    val lastError: String?,
    val stuck: Boolean,
    val operation: String = OutboxOperation.PARTIAL_UPDATE,
    val collection: String? = null,
    /** When it was queued (iOS `createdAt`), epoch milliseconds. */
    val queuedAtMs: Long? = null,
    /** [queuedAtMs] in the rulebook's words and the organisation's zone ([withQueuedTexts]); null without an answer. */
    val queuedText: String? = null,
    /**
     * The booking a queued booking change is about, as it will be ([SyncSummaryBooking]): after an edit, the new one, the
     * one deleted. [bookingText] is it in the rulebook's words (`offlineSyncBookingText`); null without an answer.
     */
    val booking: SyncSummaryBooking? = null,
    val bookingText: String? = null,
) {
    /** The line under the title (iOS `displayDetail`): why the last try failed, else when it was queued. */
    val detail: String? get() = lastError ?: queuedText

    /** iOS: "Undo delete" on a queued booking delete, "Undo replace" on a queued Replace (RULEBOOK §2). */
    val undoable: Boolean
        get() = operation == OutboxOperation.BOOKING_DELETE || operation == OutboxOperation.BOOKING_REPLACE
}

/** What the offline banner and the sync list show (iOS `OfflineStatusBanner`, `OfflineSyncQueueSheet`). */
data class OfflineSyncUi(
    val online: Boolean = true,
    val syncing: Boolean = false,
    val changes: List<QueuedChange> = emptyList(),
    val refused: List<RefusedReplay> = emptyList(),
    /** The signed-in account's "Not synced" records (iOS sync list "Not synced (N)"). */
    val notSyncedCount: Int = 0,
    /** The rulebook's page title (`OFFLINE_SYNC_RESULT_TITLE`); null until it answers, and then no row shows. */
    val notSyncedTitle: String? = null,
    /** The red banner's text (`OFFLINE_SYNC_RESULT_BANNER`) while it shows; null when it does not. */
    val notSyncedBanner: String? = null,
    /** The person's submitted site audits not saved yet (iOS `SiteAuditOfflineStore.pendingCount`). */
    val siteAudits: Int = 0,
    /** What a refused change is headed (`LATE_REFUSAL_TITLE`, "Change not saved"); null without an answer. */
    val refusedTitle: String? = null,
    /** [refusedTitle] is still on its way. */
    val refusedTitleAwaited: Boolean = false,
) {
    /** The refused change the alert tells now: it waits for its title, so it never opens on "Couldn't load the rules" first. */
    val refusalToTell: RefusedReplay? get() = if (refusedTitleAwaited) null else refused.firstOrNull()

    /** [title]: null while it is still on its way. */
    internal fun withRefusalTitle(title: RefusalTitle?): OfflineSyncUi = copy(refusedTitle = title?.words, refusedTitleAwaited = title == null)

    /** Every queued change and site audit (iOS `SmartCacheService.pendingSyncCount`). */
    val pendingCount: Int get() = changes.size + siteAudits

    /** Changes whose last try failed (iOS `OfflineOutboxStore.failedCount`: a last error is set). */
    val failedCount: Int get() = changes.count { it.lastError != null }

    /** iOS `showOfflineBanner`. */
    val showsBanner: Boolean get() = !online || syncing || pendingCount > 0 || failedCount > 0
}

/**
 * [changes] with when each was queued, for those with no error to show instead (iOS `displayDetail`):
 * `claimEvidencePhotoStampText` in [timeZone], the organisation's. No answer, or no account yet: no line.
 */
internal suspend fun RulebookEngine.withQueuedTexts(changes: List<QueuedChange>, timeZone: String?): List<QueuedChange> {
    val dated = changes.filter { it.lastError == null && it.queuedAtMs != null }
    if (timeZone == null || dated.isEmpty()) return changes
    val texts = claimEvidencePhotoStampTextEach(dated.mapNotNull { it.queuedAtMs }, timeZone) ?: return changes
    val byId = dated.map { it.id }.zip(texts).toMap()
    return changes.map { change -> byId[change.id]?.let { change.copy(queuedText = it) } ?: change }
}

/** The answer for [OfflineSyncUi.refusedTitle]; [words] null: asked, and there was none. */
internal data class RefusalTitle(val words: String?)

private val summaryJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

/** [changes] with each booking in the rulebook's words (`offlineSyncBookingText`, as the "Not synced" page words it). */
internal suspend fun RulebookEngine.withBookingTexts(changes: List<QueuedChange>): List<QueuedChange> =
    changes.map { change -> change.booking?.let { offlineSyncBookingText(it.json()) }?.takeIf(String::isNotBlank)?.let { change.copy(bookingText = it) } ?: change }

/** [gone] each time the person signed in is gone: signed out, or somebody else in their place. Nobody signed in yet is no change. */
internal suspend fun Flow<String?>.whenPersonGoes(gone: () -> Unit) {
    var before: String? = null
    collect { uid ->
        if (before != null && uid != before) gone()
        before = uid
    }
}

/** The signed-in account and its organisation's zone, for "Not synced" and for when each change was queued. */
private data class NotSyncedAccount(val uid: String, val timeZone: String, val organizationId: String)

/**
 * "Last updated 24 Oct 2026, 14:05" (`offlineLastUpdatedLabel`) of the moment [at], in the organisation's [timeZone]. Null while
 * the phone is online (iOS `LastUpdatedOfflineLabel` shows only offline), before any moment, and without an answer.
 */
internal suspend fun RulebookEngine.lastUpdatedText(online: Boolean, at: Long?, timeZone: String): String? =
    if (online || at == null) null else offlineLastUpdatedLabel(Instant.ofEpochMilli(at).toString(), timeZone)

/** The "Not synced" page (iOS `NotSyncedView`): rows and words are the rulebook's. */
sealed interface NotSyncedUi {
    data object Loading : NotSyncedUi

    /** "Couldn't load the rules — try again". */
    data object NoRules : NotSyncedUi

    data class Ready(val texts: OfflineSyncResultTexts, val rows: List<OfflineSyncResultRow>) : NotSyncedUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class OfflineSyncViewModel @Inject constructor(
    private val connectivity: Connectivity,
    private val control: OfflineSyncControl,
    private val auth: AuthRepository,
    @param:ForPages private val engine: RulebookEngine,
    private val opener: NotSyncedOpener,
    lateRefusals: LateRefusals,
    replaceQuestions: ReplaceQuestions,
    private val retries: ReadRetries,
    lastSynced: LastSynced,
    oneSignOut: OneSignOut,
) : ViewModel() {
    private val account = MutableStateFlow<NotSyncedAccount?>(null)

    init {
        // The next person to sign in never starts on "Not synced", or with "Change not saved", because of the one before.
        viewModelScope.launch {
            auth.user.map { it?.uid }.whenPersonGoes {
                account.value = null
                opener.opened()
                lateRefusals.shown()
                replaceQuestions.giveUp()
            }
        }
    }

    /** The page's words, asked each time the engine is ready; null without an answer (nothing is guessed). */
    private val texts: StateFlow<OfflineSyncResultTexts?> = engine.state.filterIsInstance<EngineState.Ready>()
        .map { engine.offlineSyncResultTexts() }
        .startedAgain(retries.asked) { it == null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Null while it is still on its way. */
    private val refusalTitle: StateFlow<RefusalTitle?> = engine.state.filterIsInstance<EngineState.Ready>()
        .map { RefusalTitle(engine.lateRefusalTitle()) }
        .startedAgain(retries.asked) { it.words == null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * When each change was queued and its booking in words, by its id. On its own, so a slow engine never holds back the banner or "Change not
     * saved". Asked again once [texts] answer, so an engine that starts late still dates the rows.
     */
    private val queuedTexts: StateFlow<Map<String, QueuedTexts>> = combine(control.entries, account, texts) { entries, who, _ ->
        engine.withBookingTexts(engine.withQueuedTexts(entries.map(::row), who?.timeZone)).associate { it.id to QueuedTexts(it.queuedText, it.bookingText) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val queue = combine(
        connectivity.isOnline, control.syncing, control.entries, control.refused, queuedTexts,
    ) { online, syncing, entries, refused, queuedAt ->
        val changes = entries.map { entry -> row(entry).let { it.copy(queuedText = queuedAt[it.id]?.queued, bookingText = queuedAt[it.id]?.booking) } }
        // A refused My list is told on the list itself ("Your list was not saved.", WorksListViewModel), as iOS: no alert.
        OfflineSyncUi(online, syncing, changes, refused.filterNot { it.entry.actionId == OwnAccountWriter.MY_LIST_ACTION })
    }

    val ui: StateFlow<OfflineSyncUi> = combine(
        queue, control.notSynced, control.showsNotSyncedBanner, account, texts,
    ) { base, records, banner, who, words ->
        val mine = if (who == null) emptyList() else control.visibleNotSynced(records, who.uid)
        base.copy(
            notSyncedCount = mine.size,
            notSyncedTitle = words?.title,
            notSyncedBanner = words?.banner?.takeIf { banner && mine.isNotEmpty() },
        )
    }.combine(control.siteAuditsWaiting) { base, audits -> base.copy(siteAudits = audits) }
        .combine(refusalTitle) { base, title -> base.withRefusalTitle(title) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, OfflineSyncUi())

    /** A tap on the notification, the red banner or the sync list's row asked to open "Not synced". */
    val notSyncedOpen: StateFlow<Boolean> = opener.requested

    /** The page's rows from `offlineSyncResultRows`, for the signed-in account in its organisation's zone. */
    val notSynced: StateFlow<NotSyncedUi> = combine(control.notSynced, account, texts, engine.state) { records, who, words, _ ->
        // The engine's state is heard too, so rows that had no answer are asked again after "Try again".
        notSyncedPage(records, who, words)
    }.startedAgain(retries.asked) { it == NotSyncedUi.NoRules }.stateIn(viewModelScope, SharingStarted.Eagerly, NotSyncedUi.Loading)

    private suspend fun notSyncedPage(
        records: List<OfflineSyncResultRecord>,
        who: NotSyncedAccount?,
        words: OfflineSyncResultTexts?,
    ): NotSyncedUi {
        if (who == null) return NotSyncedUi.Loading
        val rows = control.notSyncedRows(records, who.uid, who.timeZone, who.organizationId)
        return if (words == null || rows == null) NotSyncedUi.NoRules else NotSyncedUi.Ready(words, rows)
    }

    /** The signed-in screens opened for [uid] in the organisation [organizationId], whose zone is [timeZone]. */
    fun showAccount(uid: String, timeZone: String, organizationId: String) {
        account.value = NotSyncedAccount(uid, timeZone, organizationId)
    }

    /** [lastUpdatedText] for the open organisation, for the pages that show saved rows offline. Asked again once [texts] answer. */
    val lastUpdated: StateFlow<String?> = account.flatMapLatest { who ->
        if (who == null) flowOf(null)
        else combine(connectivity.isOnline, lastSynced.at(who.organizationId), texts) { online, at, _ -> engine.lastUpdatedText(online, at, who.timeZone) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val gate = OfflineGate(engine)

    /** Whether [actionId] may be saved now, for a form that says so before anything is typed ([onlineOnlyReason]). */
    fun onlineOnly(actionId: String): Flow<ActionGate> = gate.watch(actionId, connectivity.isOnline, retries.asked)

    fun openNotSynced() = opener.request()

    /** The page opened (iOS `onAppear`: `markSeen`, the banner goes). */
    fun notSyncedShown() = control.notSyncedSeen()

    fun closeNotSynced() = opener.opened()

    /** "Got it". */
    fun dismissNotSynced(id: String) = control.dismissNotSynced(id)

    /** "Undo delete" / "Undo replace". */
    fun undo(id: String) = control.undo(id)

    /**
     * The rulebook's "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`), asked each time the engine is ready (so a restart
     * after "Try again" is heard); null until it answers, and no badge is guessed.
     */
    val pendingSyncLabel: StateFlow<String?> = engine.state.filterIsInstance<EngineState.Ready>()
        .map { engine.offlinePendingSyncLabel() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun row(entry: OutboxEntry) = QueuedChange(
        entry.id, entry.actionId, entry.lastError?.ifBlank { null }, control.reachedAttemptLimit(entry),
        operation = entry.operation,
        collection = bookingCollection(entry),
        queuedAtMs = entry.createdAtMs,
        booking = summary(entry),
    )

    private class QueuedTexts(val queued: String?, val booking: String?)

    /** The booking collection a booking item names (`collection`, or the new booking's for a Replace). */
    private fun bookingCollection(entry: OutboxEntry): String? {
        val payload = when (entry.operation) {
            OutboxOperation.BOOKING_SAVE, OutboxOperation.BOOKING_DELETE -> entry.payload
            OutboxOperation.BOOKING_REPLACE -> entry.payload["booking"] as? kotlinx.serialization.json.JsonObject
            else -> null
        }
        return (payload?.get("collection") as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    }

    /** The booking a booking item is about, as the screen that queued it described it (a Replace's is its new booking). */
    private fun summary(entry: OutboxEntry): SyncSummaryBooking? {
        val payload = when (entry.operation) {
            OutboxOperation.BOOKING_SAVE, OutboxOperation.BOOKING_DELETE -> entry.payload
            OutboxOperation.BOOKING_REPLACE -> entry.payload["booking"] as? kotlinx.serialization.json.JsonObject
            else -> null
        }
        val summary = payload?.get("summary") as? kotlinx.serialization.json.JsonObject ?: return null
        return runCatching { summaryJson.decodeFromJsonElement(SyncSummaryBooking.serializer(), summary) }.getOrNull()
    }

    fun retryNow() {
        viewModelScope.launch { control.retryNow(auth.user.first()?.uid) }
    }

    fun retry(id: String) = control.retry(id)

    fun discard(id: String) = control.discard(id)

    fun acknowledge(ids: Set<String>) = control.acknowledge(ids)

    /**
     * The sign-out flow with changes waiting (iOS `SignOutConfirmation`). It runs in this view model, which lives as
     * long as the signed-in screens, so turning the phone during "Finishing sync…" never drops it.
     */
    val signOutQueue: SignOutQueue = SignOutFlow(
        scope = viewModelScope,
        waiting = control.waitingCount.stateIn(viewModelScope, SharingStarted.Eagerly, 0),
        syncFirst = { control.syncBeforeSignOut(auth.user.first()?.uid) },
        waitUntilIdle = control::waitUntilIdle,
        who = { auth.user.first()?.uid },
        out = oneSignOut,
    )
}

/** What the sign-out button needs from the queue (iOS `PendingSyncCount`, `SignOutConfirmation`). */
interface SignOutQueue {
    /** Changes a sign-out would discard. */
    val waiting: StateFlow<Int>

    /** True while Sync now or Sign out anyway waits ("Finishing sync…"). */
    val finishing: StateFlow<Boolean>

    /** Sync now ended with changes still waiting: the warning opens again. */
    val askAgain: Flow<Unit>

    /** Sends what is waiting (at most the iOS limit), then signs out, or asks again if changes are left. */
    fun syncNow()

    /** Lets a send in progress finish (at most the iOS limit), then signs out, discarding what is waiting. */
    fun signOutAnyway()
}

/**
 * iOS `SignOutConfirmationModifier`'s two buttons with changes waiting, one at a time (iOS `guard !isSyncing`):
 * "Sync now" sends what is waiting ([syncFirst], how many are left), then signs out, or asks again when some are left
 * (offline or refused); "Sign out anyway" lets a send in progress finish ([waitUntilIdle]), then signs out. Both through the
 * app's one sign-out ([out]), so the app lock knows of it from the press on. They are for the person who pressed ([who]): when
 * the app signed them out by itself meanwhile, whoever is signed in by then is neither signed out nor asked.
 */
internal class SignOutFlow(
    private val scope: CoroutineScope,
    override val waiting: StateFlow<Int>,
    private val syncFirst: suspend () -> Int,
    private val waitUntilIdle: suspend () -> Unit,
    private val who: suspend () -> String?,
    private val out: OneSignOut,
) : SignOutQueue {
    private val busy = MutableStateFlow(false)
    override val finishing: StateFlow<Boolean> = busy.asStateFlow()

    private val askAgainEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val askAgain: Flow<Unit> = askAgainEvents

    override fun syncNow() = finish { syncFirst() }

    override fun signOutAnyway() = finish {
        waitUntilIdle()
        0
    }

    /** [first]: what is waited for, and how many changes keep them signed in. */
    private fun finish(first: suspend () -> Int) {
        if (busy.value) return
        busy.value = true
        scope.launch {
            try {
                out.finishAfter {
                    val pressed = who()
                    val left = first()
                    val theirs = who() == pressed
                    // Still waiting (offline or refused): ask again with the new count.
                    if (theirs && left > 0) askAgainEvents.tryEmit(Unit)
                    theirs && left == 0
                }
            } finally {
                busy.value = false
            }
        }
    }
}

/** Nothing queued: screens shown before the queue exists (and tests) sign out as before. */
object NoSignOutQueue : SignOutQueue {
    override val waiting: StateFlow<Int> = MutableStateFlow(0)
    override val finishing: StateFlow<Boolean> = MutableStateFlow(false)
    override val askAgain: Flow<Unit> = emptyFlow()
    override fun syncNow() = Unit
    override fun signOutAnyway() = Unit
}

val LocalSignOutQueue = staticCompositionLocalOf<SignOutQueue> { NoSignOutQueue }
