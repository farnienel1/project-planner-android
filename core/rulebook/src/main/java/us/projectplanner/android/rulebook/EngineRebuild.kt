package us.projectplanner.android.rulebook

import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resumeWithException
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

/**
 * [check] (the packed script is the right one) and [connect] side by side: neither needs the other, and one after the other they were
 * two waits at every opening of the app. Nothing is given back unless both are done, so nothing is loaded into a connection before the
 * script has passed. When the check fails, that is the reason told, whatever the connection did, and the connection is closed: also
 * one that comes in at that very moment, or later ([awaitOrClose]), since the phone gives an app one at a time.
 */
internal suspend fun <P, C : AutoCloseable> checkedWhileConnecting(check: suspend () -> P, connect: suspend () -> C): Pair<P, C> = supervisorScope {
    var connected: C? = null
    val connecting = async { connect().also { connected = it } }
    try {
        val checked = check()
        checked to connecting.await()
    } catch (e: Throwable) {
        withContext(NonCancellable) { connecting.cancelAndJoin() }
        closeQuietly(connected)
        throw e
    }
}

/**
 * What [this] comes to. When nobody waits any more (the script's check failed, or the time is up) a connection that comes in all the same
 * is closed. It is never cancelled: `JavaScriptSandbox` 1.1.1 then lets go of the phone's service but goes on refusing every later
 * connection of this app as "already bound"; only closing one, or its failing by itself, makes room for the next.
 */
internal suspend fun <C : AutoCloseable> ListenableFuture<C>.awaitOrClose(): C = suspendCancellableCoroutine { waiting ->
    addListener({
        try {
            waiting.resume(get()) { _, unwanted, _ -> closeQuietly(unwanted) }
        } catch (e: ExecutionException) {
            waiting.resumeWithException(e.cause ?: e)
        }
    }, Runnable::run)
}

/** Closing a dead isolate or sandbox can itself throw; there is nothing more to do with it then. */
internal fun closeQuietly(target: AutoCloseable?) {
    try {
        target?.close()
    } catch (_: Exception) {
        // already dead
    }
}
