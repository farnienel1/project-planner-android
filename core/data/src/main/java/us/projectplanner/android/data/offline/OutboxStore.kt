package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import us.projectplanner.android.rulebook.BookingRef
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.OfflineDeleteDecision
import us.projectplanner.android.rulebook.OfflineReplaceDecision
import us.projectplanner.android.rulebook.QueuedBookingDelete
import us.projectplanner.android.rulebook.QueuedReplaceTarget
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingDeleteOfflineAction
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineDeleteReplayDecision
import us.projectplanner.android.rulebook.offlineReplaceReplayDecision
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream

/** Where the queue is kept between launches. [AtomicOutboxFile] on the phone; in memory in tests. */
interface OutboxFile {
    fun read(): String?

    /** Throws when the text could not be kept (no space left on the phone, say): the file then still holds what it held. */
    fun write(text: String)

    /** Keeps an unreadable queue's text beside the queue, for support; the queue then starts empty. */
    fun keepAside(text: String)
}

/**
 * [text] as this file's whole content, on the disk itself when it returns ([sync]): a file renamed into place before that can
 * be empty or short after a flat battery. When it cannot be (no space left, say) it throws and leaves no half copy behind,
 * which would only take up the space that is missing.
 */
internal fun File.writeTextToDisk(text: String, sync: (FileDescriptor) -> Unit) = try {
    FileOutputStream(this).use {
        it.write(text.toByteArray())
        sync(it.fd)
    }
} catch (e: java.io.IOException) {
    delete()
    throw e
}

/** The queue in one file in the app's private storage, replaced whole on each change so a crash never half-writes it. */
class AtomicOutboxFile internal constructor(private val file: File, private val sync: (FileDescriptor) -> Unit) : OutboxFile {
    constructor(file: File) : this(file, FileDescriptor::sync)

    override fun read(): String? = file.takeIf { it.exists() }?.readText()

    override fun write(text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeTextToDisk(text, sync)
        if (!tmp.renameTo(file)) {
            // The old copy is never deleted to make way: if the new one could not take its place then either, both would be gone.
            tmp.delete()
            throw java.io.IOException("Couldn't save the offline queue")
        }
    }

    override fun keepAside(text: String) {
        File(file.parentFile, file.name + ".unreadable").writeText(text)
    }
}

/**
 * A queued change of one booking that is being sent right now ([OutboxStore.bookingChangesInFlight]).
 *
 * @property entryId the queued entry, for [OutboxStore.wasSent] once it is no longer in flight.
 * @property after the stored booking once it lands; null when it deletes the booking.
 */
data class InFlightBookingChange(val entryId: String, val after: JsonObject?)

/** What queuing a booking change did ([OutboxStore.enqueueBookingSave], `enqueueBookingDelete`, `enqueueBookingReplace`). */
sealed interface BookingEnqueueResult {
    data object Queued : BookingEnqueueResult

    /**
     * RULEBOOK §2 `dropLocal`: the booking was created offline (or is the new booking of a queued Replace) and is
     * deleted before it was sent. Nothing is queued and nothing will be sent.
     */
    data object DroppedLocal : BookingEnqueueResult

    /** The rulebook does not allow this action offline: nothing was queued. */
    data object OnlineOnly : BookingEnqueueResult

    /** No rulebook answer: nothing was queued ("Couldn't load the rules — try again"). */
    data object RulesUnavailable : BookingEnqueueResult

    /**
     * A Replace that would remove the unsent new booking of another queued Replace: not queued
     * (`OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE`).
     */
    data object Conflict : BookingEnqueueResult

    /**
     * A Replace of a booking whose own save or delete is being sent at this moment: not queued
     * (`OFFLINE_REPLACE_WHILE_SENDING_MESSAGE`).
     */
    data object BeingSent : BookingEnqueueResult

    /** The entry's payload is not the operation's shape (a programming mistake): nothing was queued. */
    data object Unreadable : BookingEnqueueResult

    /** The phone could not keep it (no space left, say): nothing was queued, and the queue is as it was. */
    data object NotKept : BookingEnqueueResult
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
    private val claimedState = MutableStateFlow<Set<String>>(emptySet())
    // The last entries [remove] took out after they were sent (the replayer's `Sent`), for [wasSent]. In memory, bounded.
    private val sent = ArrayDeque<String>()
    private var loaded = false
    /** The file still holds a queue from before the last [settle], as it could not be written then. */
    private var fileIsBehind = false

    private val shown = MutableStateFlow<List<OutboxEntry>>(emptyList())
    /** Who may see the queue: null until [showOnly] is told (then every entry shows), blank for nobody. */
    private var viewer: String? = null

    /**
     * What the signed-in person may see of the queue ([showOnly]), oldest first. A change kept for somebody else is never in
     * it: nobody else sees, counts, sends or removes it (RULEBOOK §2 "Signed out by the app").
     */
    val entries: StateFlow<List<OutboxEntry>> = shown.asStateFlow()

    /** Every entry on this phone, whoever's: for [OutboxReplayer] alone, never a screen. */
    internal val everyEntry: StateFlow<List<OutboxEntry>> = state.asStateFlow()

    /** The person signed in now ([OutboxEntry.userId]); null: nobody. */
    fun showOnly(userId: String?) = synchronized(shown) {
        viewer = userId?.trim().orEmpty()
        shown.value = visible(state.value)
    }

    private fun visible(list: List<OutboxEntry>): List<OutboxEntry> =
        viewer?.let { who -> list.filter { who.isNotEmpty() && it.userId.trim() == who } } ?: list

    private fun publish(list: List<OutboxEntry>) = synchronized(shown) {
        state.value = list
        shown.value = visible(list)
    }

    /** Goes up when there is something new to send (a change queued, a Retry), so [OutboxSync] starts a pass. */
    val changes: StateFlow<Int> = changeCount.asStateFlow()

    sealed interface EnqueueResult {
        data object Queued : EnqueueResult

        /** The rulebook does not allow this action offline: nothing was queued. */
        data object OnlineOnly : EnqueueResult

        /** No rulebook answer: nothing was queued ("Couldn't load the rules — try again"). */
        data object RulesUnavailable : EnqueueResult

        /** The phone could not keep it (no space left, say): nothing was queued, and the queue is as it was. */
        data object NotKept : EnqueueResult
    }

    /**
     * Reads the saved queue once. An unreadable file is kept aside, never silently dropped. When the file could not follow the
     * queue before ([settle]), it is written now if it can be.
     */
    suspend fun load() = lock.withLock {
        loadLocked()
        if (fileIsBehind) kept(state.value)
    }

    /**
     * Queues [entry] if the rulebook allows its action offline. A [OutboxOperation.PARTIAL_UPDATE] of a document that
     * already has one waiting (same account, same document, not being sent, not stopped at the try limit) joins it:
     * the later value of a field wins, as iOS merges a queued partial update; a later whole document
     * ([PartialUpdatePayload.replacesDocument]) replaces the queued one.
     */
    suspend fun enqueue(entry: OutboxEntry): EnqueueResult = enqueueWithId(entry).first

    /**
     * [enqueue], with the id the change now waits under: [entry]'s own, or that of the queued change it joined. The id
     * is null when nothing was queued. Plumbing: lets a caller follow the change until it leaves the queue ([wasSent]).
     */
    suspend fun enqueueWithId(entry: OutboxEntry): Pair<EnqueueResult, String?> {
        val availability = engine.offlineAvailability(entry.actionId) ?: return EnqueueResult.RulesUnavailable to null
        if (availability != OfflineAvailability.ALLOWED_OFFLINE) return EnqueueResult.OnlineOnly to null
        val id = lock.withLock {
            if (!isLoaded()) return EnqueueResult.NotKept to null
            val list = state.value
            // Not when one waiting behind that writes the same: sent after it, that would be written over the newest value.
            val joinIndex = list.indexOfLast { it.id !in claimed && joins(it, entry) }
                .takeIf { at -> list.drop(at + 1).none { writesTheSame(it, entry) } } ?: -1
            val next = if (joinIndex >= 0) {
                list.toMutableList().also { it[joinIndex] = joined(it[joinIndex], entry) }
            } else list + entry
            if (!kept(next)) return EnqueueResult.NotKept to null
            changeCount.value++
            if (joinIndex >= 0) list[joinIndex].id else entry.id
        }
        return EnqueueResult.Queued to id
    }

    /**
     * Takes [id] out of the queue because it was sent (the replayer's `Sent`), also while the file cannot be written ([settle]):
     * it is never sent again in this run.
     */
    suspend fun remove(id: String) = lock.withLock {
        loadLocked()
        settle(state.value.filterNot { it.id == id })
        sent.addLast(id)
        while (sent.size > SENT_KEPT) sent.removeFirst()
    }

    /** True when [id] left the queue because it was sent ([remove]), as far as this run of the app knows. */
    suspend fun wasSent(id: String): Boolean = lock.withLock { id in sent }

    /**
     * True when [id] is no longer in the queue and was not sent: refused, also after Firestore had held it, or discarded. One that a
     * queued Replace has taken in is still in the queue, inside that Replace, which gives it back when it is not carried out.
     */
    suspend fun leftUnsent(id: String): Boolean = lock.withLock {
        loadLocked()
        id !in sent && state.value.none { it.id == id || replacePayload(it)?.replaced?.any { row -> row.allTaken().any { taken -> taken.id == id } } == true }
    }

    /**
     * Removes [id] unsent. A Replace's taken changes go back in the queue (iOS `postReplaceUndone`: a replaced booking's
     * queued create or edit is queued again), so nothing the person did offline is lost. For any other entry this is
     * [remove]. Used for Discard, Undo, a refusal and a Replace the rulebook drops (`dropLocal`).
     *
     * [settled]: a pass has its answer for it, so it goes also while the file cannot be written ([settle]). Without that (the
     * person's own Discard) such a file throws, and it stays: gone from the list, it would come back after a restart. A delete
     * the person discards gives back the create it had taken; one that has its answer does not (the server has the booking).
     *
     * [withEdits]: the edits waiting behind a new booking ([enqueueBookingSave]), a Replace's too, go with it: they change a
     * booking that will not be there. Not for one that only went to "Not synced": the server may hold it.
     */
    suspend fun removeAndRestore(id: String, settled: Boolean = false, withEdits: Boolean = true) = lock.withLock {
        loadLocked()
        // Taken for sent while Firestore held it, and refused since.
        sent.remove(id)
        val entry = state.value.firstOrNull { it.id == id } ?: return@withLock
        val others = state.value.filterNot { it.id == id }.let { if (withEdits) withoutEditsOf(entry, it) else it }
        val left = restoreTaken(others, entry, undone = !settled)
        if (settled) settle(left) else save(left)
    }

    /**
     * Undo from the sync list (RULEBOOK §2: "the sync list offers undo until it is sent"): a queued booking delete or
     * Replace leaves the queue unsent, its taken changes restored. False when [id] is not one, or it is being sent now.
     */
    suspend fun undo(id: String): Boolean = lock.withLock {
        loadLocked()
        val entry = state.value.firstOrNull { it.id == id } ?: return@withLock false
        if (id in claimed) return@withLock false
        if (entry.operation != OutboxOperation.BOOKING_DELETE && entry.operation != OutboxOperation.BOOKING_REPLACE) {
            return@withLock false
        }
        save(restoreTaken(withoutEditsOf(entry, state.value.filterNot { it.id == id }), entry, undone = true))
        true
    }

    /** [removeAndRestore]'s edits of a new booking that had left the queue (Firestore was holding it) and was refused then. */
    suspend fun dropEditsOf(entry: OutboxEntry) = lock.withLock {
        loadLocked()
        settle(withoutEditsOf(entry, state.value))
    }

    private fun withoutEditsOf(entry: OutboxEntry, list: List<OutboxEntry>): List<OutboxEntry> {
        val new = bookingSave(entry)?.takeIf { it.isCreate } ?: replacePayload(entry)?.booking ?: return list
        return list.filterNot { other ->
            other.id !in claimed && sameAccount(other, entry) &&
                bookingSave(other)?.let { !it.isCreate && sameBooking(it.collection, it.documentId, new) } == true
        }
    }

    /**
     * Queues a booking create or edit ([OutboxOperation.BOOKING_SAVE], action `booking.create` / `booking.edit`) if
     * the rulebook allows it offline. Joins as RULEBOOK §2 and iOS `enqueueSaveBooking` do: an edit of the new booking
     * of a queued Replace goes into that item; a later edit of a queued create stays a create with the newer values;
     * two edits become one (the later value of a field wins; the first edit's baseline and copy are kept). An edit of a
     * create that was handed to Firestore ([OutboxEntry.handedOver]) waits behind it as an edit: a create the server turns
     * out to hold already is not written again, and the edit inside it would be lost.
     */
    suspend fun enqueueBookingSave(entry: OutboxEntry): BookingEnqueueResult {
        allowedOffline(entry.actionId)?.let { return it }
        val later = bookingSave(entry) ?: return BookingEnqueueResult.Unreadable
        lock.withLock {
            if (!isLoaded()) return BookingEnqueueResult.NotKept
            val list = state.value.toMutableList()
            // Only the last change of this booking can take it in: one sent after that would be written over it.
            val lastIndex = list.indexOfLast { queued ->
                sameAccount(queued, entry) &&
                    (bookingSave(queued) ?: replacePayload(queued)?.booking)?.let { sameBooking(it.collection, it.documentId, later) } == true
            }
            val last = list.getOrNull(lastIndex)?.takeIf { it.id !in claimed }
            val replace = last?.let(::replacePayload)
            val save = last?.takeIf { it.attemptCount < OutboxReplayer.MAX_ATTEMPTS && !it.kept && !it.handedOver }?.let(::bookingSave)
            val joined = replace?.let { joinedSave(it.booking, later) }?.let { encode(replace.copy(booking = it)) }
                ?: save?.let { joinedSave(it, later) }?.let { encode(it) }
            if (joined != null) list[lastIndex] = last!!.copy(payload = joined) else list.add(entry)
            if (!kept(list)) return BookingEnqueueResult.NotKept
            changeCount.value++
        }
        return BookingEnqueueResult.Queued
    }

    /**
     * Queues a booking delete with its tombstone ([OutboxOperation.BOOKING_DELETE]). The action id is the rulebook's
     * (`bookingDeleteOfflineAction(collection)`: a subcontractor booking is online only). As RULEBOOK §2 and iOS
     * `enqueueDeleteBooking`: deleting the new booking of a queued Replace drops that whole item when the rulebook
     * says so (`offlineReplaceReplayDecision` with `newBookingDeleted` → `dropLocal`); deleting a booking whose create
     * is still queued sends nothing (`offlineDeleteReplayDecision` with `createdOffline` → `dropLocal`; the create and
     * every edit queued after it go); every queued edit is replaced by the delete, which keeps the oldest edit's
     * baseline fingerprint ([baselineOf]). A create that was handed to Firestore ([OutboxEntry.handedOver]) is not "still
     * queued" to the rule: Firestore may send it yet, so its delete waits as a stored booking's does ([BookingDeletePayload.taken]).
     */
    suspend fun enqueueBookingDelete(entry: OutboxEntry): BookingEnqueueResult {
        val payload = decode<BookingDeletePayload>(entry) ?: return BookingEnqueueResult.Unreadable
        val actionId = engine.bookingDeleteOfflineAction(payload.collection) ?: return BookingEnqueueResult.RulesUnavailable
        allowedOffline(actionId)?.let { return it }
        lock.withLock {
            if (!isLoaded()) return BookingEnqueueResult.NotKept
            val list = state.value.toMutableList()
            val replace = list.firstOrNull { queued ->
                queued.id !in claimed && sameAccount(queued, entry) &&
                    replacePayload(queued)?.booking?.let { sameIds(it.collection, it.documentId, payload.collection, payload.documentId) } == true
            }
            if (replace != null) {
                val item = replacePayload(replace)!!
                val decision = engine.offlineReplaceReplayDecision(
                    booking = BookingRef(item.booking.collection, item.booking.documentId),
                    queuedReplaced = item.replaced.map { QueuedReplaceTarget(it.collection, it.documentId, it.fingerprint, it.createdOffline) },
                    newBookingDeleted = true,
                    newBookingExists = false,
                    newBookingTombstoned = false,
                    replaced = emptyList(),
                    mayCreate = null,
                    timeZone = item.booking.timeZone,
                ) ?: return BookingEnqueueResult.RulesUnavailable
                if (decision.decision == OfflineReplaceDecision.DROP_LOCAL) {
                    val dropped = kept(restoreTaken(list.filterNot { it.id == replace.id }, replace))
                    return if (dropped) BookingEnqueueResult.DroppedLocal else BookingEnqueueResult.NotKept
                }
            }
            var fingerprint = payload.fingerprint
            var taken = emptyList<OutboxEntry>()
            // Every unsent save of this booking, oldest first: RULEBOOK §2 "A queued delete replaces any queued edit"
            // (two edits that could not join are both replaced, never one left to replay after the delete).
            val queuedSaves = list.filter { queued ->
                queued.id !in claimed && sameAccount(queued, entry) &&
                    bookingSave(queued)?.let { sameIds(it.collection, it.documentId, payload.collection, payload.documentId) } == true
            }
            if (queuedSaves.isNotEmpty()) {
                val savedIds = queuedSaves.map { it.id }.toSet()
                val payloads = queuedSaves.map { bookingSave(it)!! }
                if (queuedSaves.any { isUnsentCreate(it) }) {
                    val decision = engine.offlineDeleteReplayDecision(
                        queued = QueuedBookingDelete(payload.documentId, payload.collection, payload.fingerprint, createdOffline = true),
                        live = null,
                        tombstoned = false,
                        mayDelete = null,
                        timeZone = payload.timeZone,
                    ) ?: return BookingEnqueueResult.RulesUnavailable
                    if (decision == OfflineDeleteDecision.DROP_LOCAL) {
                        // The create and every edit queued after it: nothing of this booking is sent.
                        return if (kept(list.filterNot { it.id in savedIds })) BookingEnqueueResult.DroppedLocal else BookingEnqueueResult.NotKept
                    }
                } else {
                    fingerprint = baselineOf(queuedSaves) ?: fingerprint
                    if (payloads.any { it.isCreate }) taken = queuedSaves
                }
                list.removeAll { it.id in savedIds }
            }
            // One queued delete per booking.
            val earlier = list.filter { queued ->
                queued.id !in claimed && sameAccount(queued, entry) &&
                    deletePayload(queued)?.let { sameIds(it.collection, it.documentId, payload.collection, payload.documentId) } == true
            }
            list.removeAll(earlier)
            taken = earlier.flatMap { deletePayload(it)!!.taken } + taken
            list.add(entry.copy(actionId = actionId, payload = encode(payload.copy(fingerprint = fingerprint, taken = taken))))
            if (!kept(list)) return BookingEnqueueResult.NotKept
            changeCount.value++
        }
        return BookingEnqueueResult.Queued
    }

    /**
     * Queues a Replace as one item ([OutboxOperation.BOOKING_REPLACE], action `booking.replace`). As RULEBOOK §2 and
     * iOS `enqueueReplaceBooking`: a replaced booking whose create is still queued is marked `createdOffline` and its
     * create taken into the item (one handed to Firestore is replaced as a stored booking is, see [enqueueBookingDelete]);
     * every queued edit of a replaced booking is taken into the item and the oldest one's baseline becomes the fingerprint kept.
     *
     * Two are refused before anything is queued (RULEBOOK §2, 1.175.0, P60), each booking in turn and in this order, as
     * iOS: one that is the new booking of an earlier Replace not yet sent ([BookingEnqueueResult.Conflict]), then one
     * whose own save or delete is being sent at this moment ([BookingEnqueueResult.BeingSent]: the change is already on
     * its way, so the copy the booker saw would no longer match).
     */
    suspend fun enqueueBookingReplace(entry: OutboxEntry): BookingEnqueueResult {
        allowedOffline(entry.actionId)?.let { return it }
        val payload = decode<BookingReplacePayload>(entry) ?: return BookingEnqueueResult.Unreadable
        lock.withLock {
            if (!isLoaded()) return BookingEnqueueResult.NotKept
            val list = state.value.toMutableList()
            val mine = list.filter { sameAccount(it, entry) }
            for (row in payload.replaced) {
                if (mine.any { q -> replacePayload(q)?.booking?.let { sameBooking(row.collection, row.documentId, it) } == true }) {
                    return BookingEnqueueResult.Conflict
                }
                val sending = mine.any { q ->
                    q.id in claimed && q.operation != OutboxOperation.BOOKING_REPLACE && touchesBooking(q, row.collection, row.documentId)
                }
                if (sending) return BookingEnqueueResult.BeingSent
            }
            val taken = mutableSetOf<String>()
            val rows = payload.replaced.map { row ->
                // Every unsent save of this booking, oldest first (as a delete takes them all).
                val queued = list.filter { q ->
                    q.id !in claimed && q.id !in taken && sameAccount(q, entry) &&
                        bookingSave(q)?.let { sameIds(it.collection, it.documentId, row.collection, row.documentId) } == true
                }
                if (queued.isEmpty()) return@map row
                taken += queued.map { it.id }
                val first = queued.first()
                val later = queued.drop(1)
                if (queued.any { isUnsentCreate(it) }) row.copy(createdOffline = true, taken = first, alsoTaken = later)
                else row.copy(fingerprint = baselineOf(queued) ?: row.fingerprint, taken = first, alsoTaken = later)
            }
            val next = list.filterNot { it.id in taken } + entry.copy(payload = encode(payload.copy(replaced = rows)))
            if (!kept(next)) return BookingEnqueueResult.NotKept
            changeCount.value++
        }
        return BookingEnqueueResult.Queued
    }

    private suspend fun allowedOffline(actionId: String): BookingEnqueueResult? {
        val availability = engine.offlineAvailability(actionId) ?: return BookingEnqueueResult.RulesUnavailable
        return if (availability == OfflineAvailability.ALLOWED_OFFLINE) null else BookingEnqueueResult.OnlineOnly
    }

    private fun sameAccount(a: OutboxEntry, b: OutboxEntry) = a.userId == b.userId && a.organizationId == b.organizationId

    /** Document ids are compared without case, as iOS compares booking ids. */
    private fun sameIds(collectionA: String, idA: String, collectionB: String, idB: String) =
        collectionA == collectionB && idA.equals(idB, ignoreCase = true)

    private fun sameBooking(collection: String, documentId: String, save: BookingSavePayload) =
        sameIds(collection, documentId, save.collection, save.documentId)

    private fun bookingSave(entry: OutboxEntry): BookingSavePayload? =
        if (entry.operation == OutboxOperation.BOOKING_SAVE) decode<BookingSavePayload>(entry) else null

    /** A queued new booking nothing of which ever left the phone. */
    private fun isUnsentCreate(entry: OutboxEntry) = !entry.handedOver && bookingSave(entry)?.isCreate == true

    /**
     * The fingerprint a delete or Replace of the booking keeps: of the copy before its OLDEST queued edit (RULEBOOK §2), so
     * the copy last synced, or as last given to Firestore when that is newer: a create or edit handed to it
     * ([OutboxEntry.handedOver]) will have landed. Null when there is no other edit: the booking as the person saw it.
     */
    private fun baselineOf(saves: List<OutboxEntry>): String? =
        saves.firstOrNull { !it.handedOver && bookingSave(it)?.isCreate == false }?.let { bookingSave(it)!!.baselineFingerprint }

    private fun deletePayload(entry: OutboxEntry): BookingDeletePayload? =
        if (entry.operation == OutboxOperation.BOOKING_DELETE) decode<BookingDeletePayload>(entry) else null

    private fun replacePayload(entry: OutboxEntry): BookingReplacePayload? =
        if (entry.operation == OutboxOperation.BOOKING_REPLACE) decode<BookingReplacePayload>(entry) else null

    private inline fun <reified T> decode(entry: OutboxEntry): T? =
        runCatching { json.decodeFromJsonElement<T>(entry.payload) }.getOrNull()

    private inline fun <reified T> encode(value: T): JsonObject = json.encodeToJsonElement(value) as JsonObject

    /**
     * [later] joined onto [queued], or null when they do not join (then [later] is queued after it). A create stays a
     * create with the newer values; two edits add up, the first edit's baseline, copy and zone kept. A dotted field
     * never joins a create, and a field never joins one inside it (Firestore refuses `a` with `a.b`).
     */
    private fun joinedSave(queued: BookingSavePayload, later: BookingSavePayload): BookingSavePayload? {
        if (later.isCreate) return null
        val laterKeys = later.set.keys + later.remove
        if (queued.isCreate) {
            if (laterKeys.any { '.' in it }) return null
            // A field the later edit removes or sets to the server time is no longer a Timestamp field of the create.
            val set = LinkedHashMap(queued.set).apply { later.remove.forEach { remove(it) }; putAll(later.set); later.serverTimeFields.forEach { remove(it) } }
            val serverTime = (queued.serverTimeFields.filterNot { it in laterKeys } + later.serverTimeFields).distinct()
            val timestamps = queued.timestampFields.filterNot { it in later.remove || it in later.serverTimeFields }
            return queued.copy(set = JsonObject(set), serverTimeFields = serverTime, timestampFields = timestamps, summary = later.summary ?: queued.summary)
        }
        val first = queued.set.keys + queued.remove
        if (first.any { x -> laterKeys.any { y -> x != y && (x.startsWith("$y.") || y.startsWith("$x.")) } }) return null
        val set = LinkedHashMap(queued.set).apply { later.remove.forEach { remove(it) }; putAll(later.set) }
        val remove = (queued.remove.filterNot { it in later.set } + later.remove).distinct()
        val serverTime = (queued.serverTimeFields.filterNot { it in laterKeys } + later.serverTimeFields).distinct()
        return queued.copy(
            set = JsonObject(set),
            remove = remove,
            serverTimeFields = serverTime,
            baselineFingerprint = queued.baselineFingerprint ?: later.baselineFingerprint,
            previous = queued.previous ?: later.previous,
            summary = later.summary ?: queued.summary,
        )
    }

    /** [list] with [removed]'s taken changes back in it (a Replace's, and an [undone] delete's; else nothing), oldest first. */
    private fun restoreTaken(list: List<OutboxEntry>, removed: OutboxEntry, undone: Boolean = false): List<OutboxEntry> {
        val back = (replacePayload(removed)?.replaced?.flatMap { it.allTaken() } ?: deletePayload(removed)?.taken?.takeIf { undone }).orEmpty()
            .filter { taken -> list.none { it.id == taken.id } }
            // What a kept Replace had taken in was put aside with it.
            .map { if (removed.kept) it.copy(keptSinceMs = removed.keptSinceMs, kept = true) else it }
        if (back.isEmpty()) return list
        val out = list.toMutableList()
        for (entry in back.sortedBy { it.createdAtMs }) {
            val at = out.indexOfFirst { it.createdAtMs > entry.createdAtMs }
            if (at < 0) out += entry else out.add(at, entry)
        }
        return out
    }

    /** A replay failed and will be tried again. [countsAsAttempt] false for a failure that was not the server's answer. */
    suspend fun markFailed(id: String, error: String, countsAsAttempt: Boolean) = lock.withLock {
        loadLocked()
        settle(state.value.map {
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
        settle(listOf(entry) + state.value.filterNot { it.id == entry.id })
    }

    /**
     * Marks [id] as being sent and returns it as it is now, so two passes never send it at once and a later change
     * does not join it. Null when it is gone or already being sent, and for a leave request that could not be marked as handed
     * over in the file: it waits for the next pass.
     */
    suspend fun claim(id: String): OutboxEntry? = lock.withLock {
        loadLocked()
        var entry = state.value.firstOrNull { it.id == id } ?: return@withLock null
        if (id in claimed) return@withLock null
        // Saved before it is sent: after this a request the person takes back may already be with the server.
        if (entry.operation == OutboxOperation.LEAVE_CREATE && !entry.handedOver) {
            entry = entry.copy(handedOver = true)
            if (!kept(state.value.map { if (it.id == id) entry else it })) return@withLock null
        }
        claimed.add(id)
        claimedState.value = claimed.toSet()
        entry
    }

    /**
     * The booking's create or edit [id] is about to be given to Firestore, whose own queue is kept when the app is closed: from
     * here on it may be sent whatever this queue says. [with] false: it is not with Firestore after all. A full phone does not
     * hold it back: the mark is then only in memory.
     */
    suspend fun handedOver(id: String, with: Boolean) = lock.withLock {
        loadLocked()
        settle(state.value.map { if (it.id == id) it.copy(handedOver = with) else it })
    }

    /** What [takeOutLeave] found. */
    sealed interface TakenLeave {
        /** Not in the queue (never queued, or already sent). */
        data object NotQueued : TakenLeave

        /** A pass is sending it right now. */
        data object BeingSent : TakenLeave

        /** Still in the queue, but a pass has started to send it before: the server may hold it ([OutboxEntry.handedOver]). */
        data class MaybeStored(val entry: OutboxEntry) : TakenLeave

        /** Taken out of the queue; nothing of it will be sent. */
        data class TakenOut(val entry: OutboxEntry) : TakenLeave

        /** Still in the queue: the file could not be written, so it would be sent after a restart all the same. */
        data object NotTakenOut : TakenLeave
    }

    /**
     * Takes this account's queued leave request [documentId] out of the queue unsent (the person removes their own leave
     * before it was sent, known issue #382). One a pass has started to send is left in unless [evenIfHandedOver] (the
     * caller has looked at the server), so a request that may be stored is never just forgotten.
     */
    suspend fun takeOutLeave(userId: String, organizationId: String, documentId: String, evenIfHandedOver: Boolean = false): TakenLeave =
        lock.withLock {
            loadLocked()
            val entry = state.value.firstOrNull { it.isLeave(userId, organizationId, documentId) } ?: return@withLock TakenLeave.NotQueued
            if (entry.id in claimed) return@withLock TakenLeave.BeingSent
            if (entry.handedOver && !evenIfHandedOver) return@withLock TakenLeave.MaybeStored(entry)
            if (kept(state.value.filterNot { it.id == entry.id })) TakenLeave.TakenOut(entry) else TakenLeave.NotTakenOut
        }

    /** Waits until no pass is sending this account's leave request [documentId], for at most [timeoutMillis]; false when the wait ran out. */
    suspend fun awaitLeaveNotInFlight(userId: String, organizationId: String, documentId: String, timeoutMillis: Long): Boolean =
        withTimeoutOrNull(timeoutMillis) {
            claimedState.first { ids -> state.value.none { it.id in ids && it.isLeave(userId, organizationId, documentId) } }
            true
        } ?: false

    private fun OutboxEntry.isLeave(userId: String, organizationId: String, documentId: String) =
        operation == OutboxOperation.LEAVE_CREATE && this.userId.trim() == userId.trim() &&
            this.organizationId.trim().equals(organizationId.trim(), ignoreCase = true) &&
            entityId.trim().equals(documentId.trim(), ignoreCase = true)

    /** A sign-out the person chose: what `waitingChangesPlan` removes goes, unsent. They were told first how many. */
    suspend fun removeAll(ids: Collection<String>) = lock.withLock {
        loadLocked()
        val gone = ids.toSet()
        if (state.value.any { it.id in gone }) save(state.value.filterNot { it.id in gone })
    }

    /**
     * Puts aside every change that is not [signedInUserId]'s and is not put aside yet: nothing is removed, and each waits
     * for the account it was made with ([OutboxEntry.keptSinceMs]).
     */
    suspend fun putAside(signedInUserId: String?, nowMs: Long) = lock.withLock {
        loadLocked()
        val here = signedInUserId?.trim().orEmpty()
        fun left(entry: OutboxEntry) = entry.keptSinceMs == null && (here.isEmpty() || entry.userId.trim() != here)
        if (state.value.any(::left)) save(state.value.map { if (left(it)) it.copy(keptSinceMs = nowMs, kept = true) else it })
    }

    /** These may be sent again: they are not waiting for anybody any more. Each stays [OutboxEntry.kept] until it is sent. */
    suspend fun nobodyIsWaitedFor(ids: Collection<String>) = lock.withLock {
        loadLocked()
        val back = ids.toSet()
        if (state.value.any { it.id in back && it.keptSinceMs != null }) {
            settle(state.value.map { if (it.id in back) it.copy(keptSinceMs = null) else it })
        }
    }

    suspend fun release(id: String) = lock.withLock {
        claimed.remove(id)
        claimedState.value = claimed.toSet()
    }

    /**
     * True when a queued change of the booking [collection]/[documentId] is being sent right now: its save, its
     * delete, or a Replace that creates or removes it (iOS `OfflineOutboxStore.isInFlight(bookingId:)`). Ids compare
     * without case, as iOS compares booking ids.
     */
    fun bookingInFlight(collection: String, documentId: String): Boolean =
        inFlight(claimedState.value, collection, documentId)

    /**
     * The queued changes of the booking [collection]/[documentId] being sent right now, oldest first, each with the
     * stored booking as it is once that change lands ([InFlightBookingChange.after]): the save's `previous` copy with
     * its `set` and `remove` applied (a create's `set`), or null when the change deletes the booking (a delete, or a
     * Replace that removes it). No rule is applied: these are the fields the queued write sends.
     */
    fun bookingChangesInFlight(collection: String, documentId: String): List<InFlightBookingChange> {
        val ids = claimedState.value
        if (ids.isEmpty()) return emptyList()
        return state.value.filter { it.id in ids && touchesBooking(it, collection, documentId) }.map { entry ->
            val save = bookingSave(entry) ?: replacePayload(entry)?.booking?.takeIf { sameBooking(collection, documentId, it) }
            InFlightBookingChange(entry.id, save?.landed())
        }
    }

    /**
     * Waits until no queued change of the booking is being sent, for at most [timeoutMillis] (iOS
     * `waitUntilNotInFlight(bookingId:timeoutSeconds:)`). True when none is in flight; false when the wait ran out.
     */
    suspend fun awaitBookingNotInFlight(collection: String, documentId: String, timeoutMillis: Long): Boolean =
        withTimeoutOrNull(timeoutMillis) {
            claimedState.first { ids -> !inFlight(ids, collection, documentId) }
            true
        } ?: false

    /**
     * True when this account's queue still holds an unsent change of the booking (a save, a delete, or a Replace that
     * creates or removes it), so a new change of it goes through the queue after it and never overtakes it.
     */
    suspend fun hasUnsentBookingChange(userId: String, organizationId: String, collection: String, documentId: String): Boolean =
        lock.withLock {
            loadLocked()
            state.value.any { it.userId == userId && it.organizationId == organizationId && touchesBooking(it, collection, documentId) }
        }

    /** [stored] with this account's unsent edits of the booking in it ([withUnsentEdits]), read from the saved queue. */
    suspend fun bookingWithUnsentEdits(userId: String, organizationId: String, collection: String, documentId: String, stored: JsonObject): JsonObject =
        lock.withLock {
            loadLocked()
            state.value.withUnsentEdits(organizationId, userId, collection, documentId, stored)
        }

    companion object {
        /** How many sent entry ids [wasSent] remembers. */
        private const val SENT_KEPT = 1_000
    }

    private fun inFlight(ids: Set<String>, collection: String, documentId: String): Boolean {
        if (ids.isEmpty()) return false
        return state.value.any { it.id in ids && touchesBooking(it, collection, documentId) }
    }

    /** Whether [entry] creates, changes or deletes the booking [collection]/[documentId]. */
    private fun touchesBooking(entry: OutboxEntry, collection: String, documentId: String): Boolean = when (entry.operation) {
        OutboxOperation.BOOKING_SAVE -> bookingSave(entry)?.let { sameIds(it.collection, it.documentId, collection, documentId) } == true
        OutboxOperation.BOOKING_DELETE ->
            decode<BookingDeletePayload>(entry)?.let { sameIds(it.collection, it.documentId, collection, documentId) } == true
        OutboxOperation.BOOKING_REPLACE -> replacePayload(entry)?.let { r ->
            sameIds(r.booking.collection, r.booking.documentId, collection, documentId) ||
                r.replaced.any { sameIds(it.collection, it.documentId, collection, documentId) }
        } == true
        else -> false
    }

    private fun partial(entry: OutboxEntry): PartialUpdatePayload? =
        if (entry.operation != OutboxOperation.PARTIAL_UPDATE) null
        else runCatching { json.decodeFromJsonElement<PartialUpdatePayload>(entry.payload) }.getOrNull()

    /**
     * Same account, company, action and document, both partial updates with the same metadata choice, the queued one
     * still being tried, and no field of one inside a field of the other (Firestore refuses `a` with `a.b`).
     */
    private fun joins(queued: OutboxEntry, later: OutboxEntry): Boolean {
        // A change kept through a sign-out is checked on its own before it is sent, against what the phone had then.
        if (queued.attemptCount >= OutboxReplayer.MAX_ATTEMPTS || queued.kept) return false
        val a = partial(queued) ?: return false
        val b = partial(later) ?: return false
        if (queued.userId != later.userId || queued.organizationId != later.organizationId) return false
        if (queued.actionId != later.actionId || a.documentPath != b.documentPath || a.withMetadata != b.withMetadata) return false
        if (a.replacesDocument != b.replacesDocument || a.mergesDocument != b.mergesDocument) return false
        // A later whole document replaces the queued one.
        if (b.replacesDocument) return true
        val first = a.set.keys + a.remove
        val second = b.set.keys + b.remove
        return first.none { x -> second.any { y -> x != y && (x.startsWith("$y.") || y.startsWith("$x.")) } }
    }

    /** Whether both change the same field of one document, or one inside the other's, or one of them writes it whole. */
    private fun writesTheSame(queued: OutboxEntry, later: OutboxEntry): Boolean {
        val a = partial(queued) ?: return false
        val b = partial(later) ?: return false
        if (queued.userId != later.userId || a.documentPath != b.documentPath) return false
        if (a.replacesDocument || b.replacesDocument) return true
        val second = b.set.keys + b.remove
        return (a.set.keys + a.remove).any { x -> second.any { y -> x == y || x.startsWith("$y.") || y.startsWith("$x.") } }
    }

    /** What the phone had before both changes: the first one's values, and the later one's of the fields only it changes. Null: not known of one. */
    private fun beforeBoth(first: PartialUpdatePayload, later: PartialUpdatePayload): JsonObject? {
        val known = later.before ?: return null
        return first.before?.let { JsonObject(known.filterKeys { key -> key !in first.set && key !in first.remove } + it) }
    }

    /** [later]'s fields over [queued]'s: a field set later wins, a field removed later is removed. */
    private fun joined(queued: OutboxEntry, later: OutboxEntry): OutboxEntry {
        val a = partial(queued)!!
        val b = partial(later)!!
        // Each typed tax number over what waits already; a whole one an older build queued stays whole.
        if (b.taxNumbersOnly) return queued.copy(payload = encode(a.copy(set = JsonObject(a.set + b.set), before = beforeBoth(a, b))))
        if (b.replacesDocument) return queued.copy(payload = later.payload)
        val set = LinkedHashMap(a.set).apply { b.remove.forEach { remove(it) }; putAll(b.set) }
        val remove = (a.remove.filterNot { it in b.set } + b.remove).distinct()
        val serverTime = (a.serverTimeFields.filterNot { it in b.set || it in b.remove } + b.serverTimeFields).distinct()
        val merged = PartialUpdatePayload(
            a.documentPath, JsonObject(set), remove, a.withMetadata, serverTimeFields = serverTime, mergesDocument = a.mergesDocument,
            before = beforeBoth(a, b),
        )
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
        publish(list)
    }

    /**
     * Saved to the file first: if that fails, the queue on screen still matches the queue on disk. The two are never parted by a
     * page that closes meanwhile either.
     */
    private suspend fun save(list: List<OutboxEntry>) = withContext(NonCancellable) {
        val text = json.encodeToString(ListSerializer(OutboxEntry.serializer()), list)
        withContext(io) { file.write(text) }
        fileIsBehind = false
        publish(list)
    }

    /** [save]; false when the file could not be written (no space left, say): the queue is then as it was. */
    private suspend fun kept(list: List<OutboxEntry>): Boolean = worked { save(list) }

    /** [loadLocked]; false when the file could not be read: nothing may then be added, as it would be saved over the real queue. */
    private suspend fun isLoaded(): Boolean = worked { loadLocked() }

    /**
     * What a pass has already done to the queue (sent, refused, failed): [list] stands for this run also when the file cannot be
     * written, so nothing is sent twice. The file keeps what it had until the next change, or the next [load], can be written.
     */
    private suspend fun settle(list: List<OutboxEntry>) {
        if (kept(list)) return
        fileIsBehind = true
        publish(list)
    }

    private inline fun worked(fileWork: () -> Unit): Boolean = try {
        fileWork()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}
