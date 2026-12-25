package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull

/** How long a page waits for its list to hold what the saves before its own have just kept. */
const val KEPT_HEARD_WITHIN_MS = 5_000L

/**
 * A page's newest stored bookings, once they hold every one of [kept], the ids the saves before have just kept
 * ([BookingSaving.waitForEarlierSaves]). The page's list hears of a booking a moment after it is written, and a plan made before
 * then would book it twice. After [KEPT_HEARD_WITHIN_MS] the newest as they are: a booking deleted since, or one of a day this
 * phone has not downloaded, never comes. [rows]: the lists of bookings in one of them. Null: nothing read yet.
 */
suspend fun <S : Any> Flow<S?>.holding(kept: Set<String>, rows: (S) -> List<Live.Rows>): S? {
    var newest: S? = null
    withTimeoutOrNull(KEPT_HEARD_WITHIN_MS) {
        firstOrNull { stored ->
            if (stored != null) newest = stored
            stored != null && (kept.isEmpty() || rows(stored).flatMapTo(HashSet()) { list -> list.stored.map { it.id } }.containsAll(kept))
        }
    }
    return newest
}
