package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import us.projectplanner.android.data.FetchOutcome
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** One photo on a personal site audit's page. */
sealed interface AuditPhoto<out T> {
    /** Being fetched (or waiting its turn). Nothing is drawn, as iOS draws nothing until the image arrives. */
    data object Loading : AuditPhoto<Nothing>

    data class Shown<T>(val image: T) : AuditPhoto<T>

    /** It could not be fetched or decoded: iOS's words "This photo could not be read." */
    data object Failed : AuditPhoto<Nothing>

    /** The rulebook had no answer while it was fetched: "Couldn't load the rules — try again" with Try again. */
    data object RulesUnavailable : AuditPhoto<Nothing>
}

/**
 * The photos on a personal site audit's page (iOS `PersonalSiteAuditDetailView.loadPhotos`, known issue #78 (8)). Each
 * photo is fetched by [fetch] (`fetchAuditPhoto`, the same fetch the shared PDF uses) only when its row asks
 * ([show] when the row is composed, [request] if its photo was let go), at most [atOnce] at a time, then decoded small
 * by [decode] and its file deleted. A row that leaves the screen calls [release]: a fetch still waiting its turn or under
 * way is cancelled (the fetcher and [fetchAndDecode] delete its file) and asked again if the row comes back. At most
 * [keep] decoded photos are held: the least recently asked for whose row is gone is let go first; a photo whose row is
 * still on screen is never let go (so more than [keep] are held only while more than [keep] rows are on screen).
 * Which reference may be fetched was decided by the rulebook in the data layer (`openableStoredFileRefs`); nothing here
 * decides it.
 */
class PersonalAuditPhotos<T : Any>(
    private val scope: CoroutineScope,
    private val fetch: suspend (ref: String) -> FetchOutcome,
    private val decode: suspend (File) -> T?,
    atOnce: Int = AT_ONCE,
    private val keep: Int = KEEP,
) {
    private val turns = Semaphore(atOnce)
    private val _photos = MutableStateFlow<Map<String, AuditPhoto<T>>>(emptyMap())
    private val lock = Any()

    /** How many composed rows show each reference (a reference here is never let go). */
    private val onScreen = HashMap<String, Int>()

    /** The fetch under way (or waiting its turn) for each reference. */
    private val jobs = HashMap<String, Job>()

    /** Each asked-for reference's state, least recently asked first. */
    val photos: StateFlow<Map<String, AuditPhoto<T>>> = _photos

    /** A row showing [ref] was composed: hold its photo while the row stays, and fetch it as [request] does. */
    fun show(ref: String) {
        synchronized(lock) { onScreen[ref] = (onScreen[ref] ?: 0) + 1 }
        request(ref)
    }

    /**
     * A row showing [ref] left the screen. When no other row shows it, a fetch still waiting or under way is cancelled
     * (asked again if the row comes back) and a decoded photo may be let go.
     */
    fun release(ref: String) {
        val job = synchronized(lock) {
            val rows = (onScreen[ref] ?: return) - 1
            if (rows > 0) {
                onScreen[ref] = rows
                return
            }
            onScreen.remove(ref)
            jobs.remove(ref)
        }
        job?.cancel()
        _photos.update { now ->
            val next = LinkedHashMap(now)
            if (next[ref] == AuditPhoto.Loading) next.remove(ref)
            trim(next)
        }
    }

    /** [ref]'s photo is wanted: fetch it unless it is held, on its way, or failed. */
    fun request(ref: String) {
        var start = false
        _photos.update { now ->
            val held = now[ref]
            start = held == null
            // Move it to the end (most recently asked) so it is the last to be let go.
            LinkedHashMap(now).apply {
                remove(ref)
                put(ref, held ?: AuditPhoto.Loading)
            }
        }
        if (start) load(ref)
    }

    /** Try again after "Couldn't load the rules". */
    fun retry(ref: String) {
        var start = false
        _photos.update { now ->
            start = now[ref] == AuditPhoto.RulesUnavailable
            if (start) LinkedHashMap(now).apply { remove(ref); put(ref, AuditPhoto.Loading) } else now
        }
        if (start) load(ref)
    }

    private fun load(ref: String) {
        synchronized(lock) {
            jobs[ref]?.cancel()
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val state: AuditPhoto<T> = turns.withPermit { fetchAndDecode(ref) }
                val mine = coroutineContext[Job]
                // Released meanwhile (or fetched again): this answer is not the row's any more.
                if (synchronized(lock) { jobs[ref] !== mine }) return@launch
                _photos.update { now ->
                    if (!now.containsKey(ref)) return@update now
                    trim(LinkedHashMap(now).apply { put(ref, state) })
                }
                synchronized(lock) { if (jobs[ref] === mine) jobs.remove(ref) }
            }
            jobs[ref] = job
            job.start()
        }
    }

    /** Lets go of the least recently asked decoded photos beyond [keep], never one whose row is on screen. */
    private fun trim(next: LinkedHashMap<String, AuditPhoto<T>>): Map<String, AuditPhoto<T>> {
        val shown = next.filterValues { it is AuditPhoto.Shown }.keys.toList()
        var over = shown.size - keep
        if (over <= 0) return next
        val pinned = synchronized(lock) { onScreen.keys.toSet() }
        for (ref in shown) {
            if (over <= 0) break
            if (ref in pinned) continue
            next.remove(ref)
            over--
        }
        return next
    }

    private suspend fun fetchAndDecode(ref: String): AuditPhoto<T> {
        val outcome = try {
            fetch(ref)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return AuditPhoto.Failed
        }
        return when (outcome) {
            is FetchOutcome.Fetched -> try {
                decode(outcome.file)?.let { AuditPhoto.Shown(it) } ?: AuditPhoto.Failed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AuditPhoto.Failed
            } finally {
                outcome.file.delete()
            }
            FetchOutcome.RulesUnavailable -> AuditPhoto.RulesUnavailable
            is FetchOutcome.HttpStatus, FetchOutcome.Unreachable, FetchOutcome.CannotOpen -> AuditPhoto.Failed
        }
    }

    companion object {
        /** Photos fetched at once (iOS fetches one after another). */
        const val AT_ONCE = 2

        /** Decoded photos held at once (each at most [PHOTO_EDGE_PX] * 2 on its longer side, about 3 MB). */
        const val KEEP = 8

        /** `PdfPages.decode`'s target for a photo on the page: drawn at most 240 dp high, as iOS. */
        const val PHOTO_EDGE_PX = 512
    }
}
