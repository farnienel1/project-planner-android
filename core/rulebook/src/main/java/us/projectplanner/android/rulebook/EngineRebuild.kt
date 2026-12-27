package us.projectplanner.android.rulebook

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.time.Duration

/**
 * Runs [connect], and when it fails once more after each of [pauses]: while Android System WebView is being updated the phone has no
 * WebView to connect to for a moment, and one failed connection closed the whole open app. The last failure is thrown, so it always
 * ends. No further try is begun once [enough] has gone by since the first: a phone whose connection hangs until its time limit
 * would otherwise keep every page waiting several times as long before it says so.
 *
 * [now] in milliseconds. Knows nothing of Android, so the JVM tests run it (`EngineRebuildTest`).
 */
internal suspend fun <T> withMoreTries(pauses: List<Duration>, enough: Duration, now: () -> Long, connect: suspend () -> T): T {
    val began = now()
    for (pause in pauses) {
        try {
            return connect()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (now() - began + pause.inWholeMilliseconds > enough.inWholeMilliseconds) throw e
        }
        delay(pause)
    }
    return connect()
}
