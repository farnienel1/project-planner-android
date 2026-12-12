package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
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
 * ([request]: a row on screen), at most [atOnce] at a time, then decoded small by [decode] and its file deleted. At most
 * [keep] decoded photos are held: the least recently asked for is let go and fetched again if its row comes back.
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

    /** Each asked-for reference's state, least recently asked first. */
    val photos: StateFlow<Map<String, AuditPhoto<T>>> = _photos

    /** A row showing [ref] is on screen: fetch it unless it is held, on its way, or failed. */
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
        scope.launch {
            val state: AuditPhoto<T> = turns.withPermit { fetchAndDecode(ref) }
            _photos.update { now ->
                if (!now.containsKey(ref)) return@update now
                val next = LinkedHashMap(now).apply { put(ref, state) }
                // Let go of the least recently asked decoded photos beyond [keep].
                val shown = next.filterValues { it is AuditPhoto.Shown }.keys.toList()
                shown.take((shown.size - keep).coerceAtLeast(0)).forEach { next.remove(it) }
                next
            }
        }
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
