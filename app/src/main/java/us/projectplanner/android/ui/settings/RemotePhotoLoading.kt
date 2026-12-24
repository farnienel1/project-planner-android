package us.projectplanner.android.ui.settings

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** iOS `ProfilePhotoAvatarRetry.delays` (as web `AVATAR_RETRY_DELAYS_MS`): the waits after the 1st, 2nd and 3rd failure. */
private val PHOTO_RETRY_MILLIS = listOf(5_000L, 30_000L, 120_000L)

/**
 * The photo [load] gives, tried again after each failure as iOS `ProfilePhotoAvatar`: after 5, 30 and 120 seconds, and
 * whenever the app comes to the front, whichever is first. After the third wait only the app coming to the front tries
 * again. Display only.
 *
 * @param appInFront waits until the app comes to the front again (never answers at once while it stays there).
 */
internal suspend fun <T : Any> loadPhotoWithRetries(appInFront: suspend () -> Unit, load: suspend () -> T?): T {
    var failures = 0
    while (true) {
        load()?.let { return it }
        val wait = PHOTO_RETRY_MILLIS.getOrNull(failures)
        failures += 1
        if (wait == null) appInFront() else withTimeoutOrNull(wait) { appInFront() }
    }
}

/** Suspends until the page has left the front and is back (iOS `didBecomeActiveNotification`). */
internal suspend fun StateFlow<Lifecycle.State>.awaitBackInFront() {
    first { !it.isAtLeast(Lifecycle.State.RESUMED) }
    first { it.isAtLeast(Lifecycle.State.RESUMED) }
}

/**
 * The last [max] pictures shown since the app started, so a page opened again shows its photo at once and not the
 * initials first (iOS `ProfilePhotoAvatarCache`). In memory only. Held by link: every upload stores a fresh link
 * (RULEBOOK "A photo upload stores a fresh download URL"), so an older picture is never shown for a new one.
 */
internal class RecentPhotos<T : Any>(private val max: Int) {
    private val held = object : LinkedHashMap<String, T>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, T>): Boolean = size > max
    }

    @Synchronized
    operator fun get(key: String): T? = held[key]

    @Synchronized
    operator fun set(key: String, photo: T) {
        held[key] = photo
    }
}
