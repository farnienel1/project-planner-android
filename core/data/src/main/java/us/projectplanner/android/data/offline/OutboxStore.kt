package us.projectplanner.android.data.offline

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlineAvailability
import java.io.File

/** Where the queue is kept between launches. [AtomicOutboxFile] on the phone; in memory in tests. */
interface OutboxFile {
    fun read(): String?
    fun write(text: String)

    /** Keeps an unreadable queue's text beside the queue, for support; the queue then starts empty. */
    fun keepAside(text: String)
}

/** The queue in one file in the app's private storage, replaced whole on each change so a crash never half-writes it. */
class AtomicOutboxFile(private val file: File) : OutboxFile {
    override fun read(): String? = file.takeIf { it.exists() }?.readText()

    override fun write(text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw java.io.IOException("Couldn't save the offline queue")
        }
    }

    override fun keepAside(text: String) {
        File(file.parentFile, file.name + ".unreadable").writeText(text)
    }
}

/**
 * The phone's queue of changes made offline (parity A81), kept across app restarts. The twin of iOS
 * `OfflineOutboxStore`. It decides nothing about the changes: it keeps them in order until [OutboxReplayer] sends them.
 *
 * @param io where the file is read and written, so a screen never waits on the disk.
 */
class OutboxStore(
    private val engine: RulebookEngine,
    private val file: OutboxFile,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()
    private val state = MutableStateFlow<List<OutboxEntry>>(emptyList())
    private val changeCount = MutableStateFlow(0)
    private val claimed = mutableSetOf<String>()
    private var loaded = false

    /** Every queued entry, oldest first. */
    val entries: StateFlow<List<OutboxEntry>> = state.asStateFlow()

    /** Goes up when there is something new to send (a change queued, a Retry), so [OutboxSync] starts a pass. */
    val changes: StateFlow<Int> = changeCount.asStateFlow()

    sealed interface EnqueueResult {
        data object Queued : EnqueueResult

        /** The rulebook does not allow this action offline: nothing was queued. */
        data object OnlineOnly : EnqueueResult

        /** No rulebook answer: nothing was queued ("Couldn't load the rules — try again"). */
        data object RulesUnavailable : EnqueueResult
    }

    /** Reads the saved queue once. An unreadable file is kept aside, never silently dropped. */
    suspend fun load() = lock.withLock { loadLocked() }

    /**
     * Queues [entry] if the rulebook allows its action offline. A [OutboxOperation.PARTIAL_UPDATE] of a document that
     * already has one waiting (same account, same document, not being sent, not stopped at the try limit) joins it:
     * the later value of a field wins, as iOS merges a queued partial update; a later whole document
     * ([PartialUpdatePayload.replacesDocument]) replaces the queued one.
     */
    suspend fun enqueue(entry: OutboxEntry): EnqueueResult {
        val availability = engine.offlineAvailability(entry.actionId) ?: return EnqueueResult.RulesUnavailable
        if (availability != OfflineAvailability.ALLOWED_OFFLINE) return EnqueueResult.OnlineOnly
        lock.withLock {
            loadLocked()
            val list = state.value
            val joinIndex = list.indexOfFirst { it.id !in claimed && joins(it, entry) }
            val next = if (joinIndex >= 0) {
                list.toMutableList().also { it[joinIndex] = joined(it[joinIndex], entry) }
            } else list + entry
            save(next)
            changeCount.value++
        }
        return EnqueueResult.Queued
    }

    suspend fun remove(id: String) = lock.withLock {
        loadLocked()
        save(state.value.filterNot { it.id == id })
    }

    /** A replay failed and will be tried again. [countsAsAttempt] false for a failure that was not the server's answer. */
    suspend fun markFailed(id: String, error: String, countsAsAttempt: Boolean) = lock.withLock {
        loadLocked()
        save(state.value.map {
            if (it.id != id) it else it.copy(attemptCount = it.attemptCount + if (countsAsAttempt) 1 else 0, lastError = error)
        })
    }

    /** Retry from the sync list: the entry starts its attempts again. */
    suspend fun resetAttempts(id: String) = lock.withLock {
        loadLocked()
        save(state.value.map { if (it.id == id) it.copy(attemptCount = 0, lastError = null) else it })
        changeCount.value++
    }

    /**
     * Puts back a change that had left the queue (Firestore was holding it) when the server later failed it without
     * a final refusal. It goes first: it is older than anything queued since.
     */
    suspend fun putBack(entry: OutboxEntry) = lock.withLock {
        loadLocked()
        save(listOf(entry) + state.value.filterNot { it.id == entry.id })
    }

    /**
     * Marks [id] as being sent and returns it as it is now, so two passes never send it at once and a later change
     * does not join it. Null when it is gone or already being sent.
     */
    suspend fun claim(id: String): OutboxEntry? = lock.withLock {
        loadLocked()
        state.value.firstOrNull { it.id == id }?.takeIf { claimed.add(id) }
    }

    /**
     * Sign-out: everything queued on this phone goes, so nothing replays as the next account (iOS
     * `clearDeviceQueuesOnSignOut`). The person was told first how many changes this discards.
     */
    suspend fun clearAll() = lock.withLock {
        loadLocked()
        save(emptyList())
    }

    suspend fun release(id: String) = lock.withLock { claimed.remove(id); Unit }

    private fun partial(entry: OutboxEntry): PartialUpdatePayload? =
        if (entry.operation != OutboxOperation.PARTIAL_UPDATE) null
        else runCatching { json.decodeFromJsonElement<PartialUpdatePayload>(entry.payload) }.getOrNull()

    /**
     * Same account, company, action and document, both partial updates with the same metadata choice, the queued one
     * still being tried, and no field of one inside a field of the other (Firestore refuses `a` with `a.b`).
     */
    private fun joins(queued: OutboxEntry, later: OutboxEntry): Boolean {
        if (queued.attemptCount >= OutboxReplayer.MAX_ATTEMPTS) return false
        val a = partial(queued) ?: return false
        val b = partial(later) ?: return false
        if (queued.userId != later.userId || queued.organizationId != later.organizationId) return false
        if (queued.actionId != later.actionId || a.documentPath != b.documentPath || a.withMetadata != b.withMetadata) return false
        if (a.replacesDocument != b.replacesDocument) return false
        // A later whole document replaces the queued one.
        if (b.replacesDocument) return true
        val first = a.set.keys + a.remove
        val second = b.set.keys + b.remove
        return first.none { x -> second.any { y -> x != y && (x.startsWith("$y.") || y.startsWith("$x.")) } }
    }

    /** [later]'s fields over [queued]'s: a field set later wins, a field removed later is removed. */
    private fun joined(queued: OutboxEntry, later: OutboxEntry): OutboxEntry {
        val a = partial(queued)!!
        val b = partial(later)!!
        if (b.replacesDocument) return queued.copy(payload = later.payload)
        val set = LinkedHashMap(a.set).apply { b.remove.forEach { remove(it) }; putAll(b.set) }
        val remove = (a.remove.filterNot { it in b.set } + b.remove).distinct()
        val serverTime = (a.serverTimeFields.filterNot { it in b.set || it in b.remove } + b.serverTimeFields).distinct()
        val merged = PartialUpdatePayload(a.documentPath, JsonObject(set), remove, a.withMetadata, serverTimeFields = serverTime)
        return queued.copy(payload = json.encodeToJsonElement(merged) as JsonObject)
    }

    private suspend fun loadLocked() {
        if (loaded) return
        // A read that throws leaves the queue unloaded, so nothing is saved over the real file.
        val text = withContext(io) { file.read() }
        loaded = true
        if (text == null) return
        val list = runCatching { json.decodeFromString(ListSerializer(OutboxEntry.serializer()), text) }.getOrNull()
        if (list == null) {
            // Unreadable (a newer build's format, or damage): kept beside the queue for support, never sent as a
            // guess; the queue starts empty.
            runCatching { withContext(io) { file.keepAside(text) } }
            return
        }
        state.value = list
    }

    /** Saved to the file first: if that fails, the queue on screen still matches the queue on disk. */
    private suspend fun save(list: List<OutboxEntry>) {
        val text = json.encodeToString(ListSerializer(OutboxEntry.serializer()), list)
        withContext(io) { file.write(text) }
        state.value = list
    }
}
