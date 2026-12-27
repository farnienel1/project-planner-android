package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest

/** How long a page waits for the server's bookings before it goes by the ones this phone has saved, as every list does. */
internal const val BOOKINGS_WAIT_MS = 10_000L

/**
 * Whether a booking download is still waited for before a page says that somebody is free. When a chosen day is before the
 * loaded bookings the download starts again further back, and Firestore first hands over what this phone has saved of it:
 * for a day it never had, nothing, which must not read as no clash. Without a signal there is nobody to wait for (RULEBOOK
 * §2: the phone goes by what it holds), nor once a download has been silent for [BOOKINGS_WAIT_MS] ([over]).
 */
internal data class BookingsWait(val online: Boolean, val over: Set<DownloadStart.From>) {
    fun awaits(vararg lists: Live.Rows): Boolean = online && lists.any { !it.serverAnswered && it.window != null && it.window !in over }
}

/** The [BookingsWait] of these booking [lists], as it changes. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun bookingsWait(online: Flow<Boolean>, lists: List<Flow<Live?>>): Flow<BookingsWait> {
    val silent = combine(lists) { all -> all.mapNotNull { live -> (live as? Live.Rows)?.takeIf { !it.serverAnswered }?.window }.toSet() }.distinctUntilChanged()
    val over = flow {
        var given = emptySet<DownloadStart.From>()
        emitAll(silent.transformLatest { windows ->
            given = given intersect windows
            emit(given)
            if (given != windows) {
                delay(BOOKINGS_WAIT_MS)
                given = windows
                emit(given)
            }
        })
    }
    return combine(online, over, ::BookingsWait).distinctUntilChanged()
}
