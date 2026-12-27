package us.projectplanner.android.data

import kotlin.coroutines.cancellation.CancellationException

/**
 * One read of the signed-in person's own account while the rules engine starts, its answer thrown away. Nothing else asks the server
 * before the engine is up, so opening this phone's saved copy of the data, the connection, the sign-in token and the app's own check
 * token were a second wait after the first, at every opening of the app. The session then reads the same document for itself, as ever,
 * and decides on what it read ([SessionRepository]). The server's copy is saved on the phone as any read of it is, so a later read of
 * the saved copy can only be as new or newer.
 *
 * Nobody signed in ([uid] null): nothing is read, and [reader] is not made. Whatever goes wrong is left to the session's own read.
 */
suspend fun headStart(uid: String?, reader: () -> DocumentReader) {
    if (uid == null) return
    try {
        reader().serverOnly("users/$uid")
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // The session asks again and says what is wrong.
    }
}
