package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

// What the Warnings page says while its scan has not finished (RULEBOOK §5, 1.196.0, Android P465; web
// `lib/canonical/warningsWait.ts`). iOS has the same words and times in Swift (`WarningsWeakSignal`). What counts as waiting for
// the server is the app's.

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private suspend fun RulebookEngine.seconds(name: String): Int? =
    (constant(name).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 }

/** `WARNINGS_WEAK_SIGNAL_SECONDS`: how long the first scan may wait for the server. iOS `WarningsWeakSignal.waitSeconds`. */
suspend fun RulebookEngine.warningsWeakSignalSeconds(): Int? = seconds("WARNINGS_WEAK_SIGNAL_SECONDS")

/** `WARNINGS_WAIT_RECHECK_SECONDS`: how often the note is asked for again after that. iOS `WarningsWeakSignal.recheckSeconds`. */
suspend fun RulebookEngine.warningsWaitRecheckSeconds(): Int? = seconds("WARNINGS_WAIT_RECHECK_SECONDS")

/** `WARNINGS_LOADING_COPY`: [loading] on opening the page, [refreshing] after a tap on Refresh, and [body] under either. */
data class WarningsLoadingCopy(val loading: String, val refreshing: String, val body: String)

/** `WARNINGS_LOADING_COPY`. iOS: `WarningsDetailView.emptyState`, in Swift. */
suspend fun RulebookEngine.warningsLoadingCopy(): WarningsLoadingCopy? {
    val copy = constant("WARNINGS_LOADING_COPY").valueOrNull() as? JsonObject ?: return null
    return WarningsLoadingCopy(
        loading = copy["loading"].asText() ?: return null, refreshing = copy["refreshing"].asText() ?: return null, body = copy["body"].asText() ?: return null,
    )
}

/** `warningsWaitNote`'s answer: [kind] is "none", "updating" or "weakSignal"; [text] is empty when there is nothing to say. */
data class WarningsWaitNote(val kind: String, val text: String)

/**
 * `warningsWaitNote({ online, liveScanDone, waitingForServer, waitedSeconds, refreshing, savedAt, timeZone })`: the note on the
 * page until its first live scan is done. [savedAt]: when the list on screen was saved, null when none is shown; one that is not
 * a moment (it is not known) leaves the time out of the words. iOS: `WarningsWeakSignal.note` in Swift.
 */
suspend fun RulebookEngine.warningsWaitNote(
    online: Boolean, liveScanDone: Boolean, waitingForServer: Boolean, waitedSeconds: Long, refreshing: Boolean, savedAt: String?, timeZone: String,
): WarningsWaitNote? {
    val input = JsonObject(mapOf(
        "online" to JsonPrimitive(online), "liveScanDone" to JsonPrimitive(liveScanDone), "waitingForServer" to JsonPrimitive(waitingForServer),
        "waitedSeconds" to JsonPrimitive(waitedSeconds), "refreshing" to JsonPrimitive(refreshing),
        "savedAt" to (savedAt?.let(::JsonPrimitive) ?: JsonNull), "timeZone" to JsonPrimitive(timeZone),
    ))
    val answer = call("warningsWaitNote", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    return WarningsWaitNote(answer["kind"].asText() ?: return null, answer["text"].asText() ?: return null)
}
