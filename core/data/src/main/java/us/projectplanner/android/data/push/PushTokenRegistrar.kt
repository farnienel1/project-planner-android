package us.projectplanner.android.data.push

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.cancellation.CancellationException
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.FirestoreJson
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.isPushTokenPlaceholderUserId
import us.projectplanner.android.rulebook.nextStoredPushTokens
import us.projectplanner.android.rulebook.pushTokenList
import us.projectplanner.android.rulebook.pushTokensReplacedBy
import us.projectplanner.android.rulebook.pushTokensToRemoveOnSignOut
import us.projectplanner.android.rulebook.signOutCleanupSeconds

/**
 * The token this phone last wrote for each account (iOS `PushTokenDeviceMemory`). Device-only: never synced, never in a
 * backup or a move to a new phone (iOS keeps it in the Keychain, this device only), because a remembered token restored
 * onto another phone would make that phone remove the old phone's live token.
 */
interface PushTokenMemory {
    fun lastWrittenToken(uid: String): String?
    fun recordWritten(token: String, uid: String)
}

/**
 * What this phone knows about its own push set-up, for My notifications › Notifications check (iOS
 * `PushRegistrationStatus`). Device-only state, never synced. [latestToken] is the latest FCM token Firebase gave this
 * phone (kept so it can be saved after sign-in); [lastSavedAtMs] and [lastSaveError] are this session's last save.
 */
data class PushRegistrationState(
    val latestToken: String? = null,
    val lastSavedAtMs: Long? = null,
    val lastSaveError: String? = null,
)

/** iOS `PushRegistrationStatus.shared`, one per app. */
class PushRegistrationStatus {
    private val mutable = MutableStateFlow(PushRegistrationState())
    val state: StateFlow<PushRegistrationState> = mutable.asStateFlow()

    fun recordToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isNotEmpty()) mutable.update { it.copy(latestToken = trimmed) }
    }

    fun recordSaved(atMs: Long) = mutable.update { it.copy(lastSavedAtMs = atMs, lastSaveError = null) }

    fun recordSaveFailure(message: String) = mutable.update { it.copy(lastSaveError = message) }

    /** Sign-out: the next account starts with no saved-token state (the FCM token itself stays; it belongs to the phone). */
    fun resetForSignOut() = mutable.update { it.copy(lastSavedAtMs = null, lastSaveError = null) }

    companion object {
        /** The last 6 characters, for display (iOS `tokenSuffix`). The full token is never shown or logged. */
        fun tokenSuffix(token: String?): String {
            val trimmed = token?.trim().orEmpty()
            return if (trimmed.isEmpty()) "" else "…" + trimmed.takeLast(6)
        }
    }
}

/** What one [PushTokenRegistrar.register] came to. */
sealed interface PushRegistration {
    /** No account is signed in: the token is kept ([PushRegistrationStatus]) and saved after sign-in. */
    data object HeldUntilSignIn : PushRegistration

    /** The signed-in id is an invite placeholder (`isPushTokenPlaceholderUserId`): nothing is written. */
    data object PlaceholderRefused : PushRegistration

    /** The stored list already was the rulebook's (`nextStoredPushTokens`): nothing was written. */
    data object Unchanged : PushRegistration

    /** `pushTokens` and `pushTokenUpdatedAt` were written. */
    data object Saved : PushRegistration

    /** The rulebook did not answer, or the server refused or could not be reached; [message] for the check card. */
    data class Failed(val message: String) : PushRegistration
}

/**
 * Saves this phone's FCM token to the signed-in account and removes it on sign-out (parity A15; RULEBOOK §13 "Device
 * push tokens belong to exactly one account", §36 "Push tokens (P41)", rulebook 1.124.0). The twin of iOS
 * `FirebaseBackend.registerPushToken` / `reregisterPushTokenIfAvailable` / `writePushTokens` /
 * `signOutRemovingPushToken` / `pushTokenSavedOnOwnAccount`. Every decision is the rulebook's
 * (`isPushTokenPlaceholderUserId`, `pushTokensReplacedBy`, `nextStoredPushTokens`, `pushTokensToRemoveOnSignOut`,
 * `pushTokenList`, `WRITE_TIMINGS.signOutCleanupSeconds`); every write goes through [FirestoreWriter]'s device-owned
 * entry points (RULEBOOK §1: this device's push token is a field the device owns, so a launch may write it).
 *
 * @param currentUid the Firebase Auth uid signed in now (the token goes only to that users document).
 * @param deviceToken asks Firebase Messaging for this phone's token; null when it has none (or could not say).
 * @param clock the device clock in epoch milliseconds, for `pushTokenUpdatedAt` (iOS `Timestamp(date: Date())`; the
 *   rulebook is silent on which clock).
 */
class PushTokenRegistrar(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val memory: PushTokenMemory,
    val status: PushRegistrationStatus,
    private val currentUid: () -> String?,
    private val deviceToken: suspend () -> String?,
    private val reader: DocumentReader? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** One registration at a time: a sign-in and Firebase's new-token callback can arrive together. */
    private val lock = Mutex()

    /** The token this session saved (iOS `registeredPushToken`), removed first on sign-out. */
    @Volatile private var registeredToken: String? = null

    /**
     * Saves [token] to the signed-in account's own `users/{uid}` (iOS `registerPushToken` + `writePushTokens`). Kept
     * before sign-in; never written to a placeholder id. One transaction: a server read of the document, then
     * `nextStoredPushTokens(stored, token, pushTokensReplacedBy(token, lastWritten))` (after this phone's queued writes
     * reached the server, at most `WRITE_TIMINGS.signOutCleanupSeconds`), written with
     * `pushTokenUpdatedAt` only when it differs from the stored list. Then this phone remembers [token] as its last
     * written one for the account.
     */
    suspend fun register(token: String): PushRegistration = lock.withLock {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return@withLock PushRegistration.Unchanged
        status.recordToken(trimmed)
        val uid = currentUid()?.trim()?.takeIf { it.isNotEmpty() } ?: return@withLock PushRegistration.HeldUntilSignIn
        val outcome = write(uid, trimmed)
        when (outcome) {
            PushRegistration.Saved, PushRegistration.Unchanged -> {
                registeredToken = trimmed
                status.recordSaved(clock())
            }
            is PushRegistration.Failed -> status.recordSaveFailure(outcome.message)
            else -> Unit
        }
        outcome
    }

    /**
     * Saves this phone's token again on sign-in, at launch with an account signed in, and before the check card reads
     * it (iOS `reregisterPushTokenIfAvailable`; RULEBOOK §1 / §13: a device-owned field, written at launch too). A write
     * that changes nothing is skipped. Null when nobody is signed in or the phone has no token yet.
     */
    suspend fun reregisterIfAvailable(): PushRegistration? {
        if (currentUid().isNullOrBlank()) return null
        val token = status.state.value.latestToken ?: freshDeviceToken() ?: return null
        return register(token)
    }

    /**
     * "Check again" on the Notifications check: asks Firebase for this phone's token afresh, then saves it as [register]
     * does (iOS `forceRefreshAndRegisterPushToken`). Null when nobody is signed in or Firebase gives no token.
     */
    suspend fun refreshAndRegister(): PushRegistration? {
        if (currentUid().isNullOrBlank()) return null
        val token = freshDeviceToken() ?: return null
        return register(token)
    }

    /**
     * Before any sign-out (RULEBOOK §13 "Every iOS sign-out goes through one path", iOS `signOutRemovingPushToken` with
     * `SignOutSequence`): removes `pushTokensToRemoveOnSignOut(current, previous)` from `users/{uid}`, waiting at most
     * `WRITE_TIMINGS.signOutCleanupSeconds` (with no rulebook answer for it, nothing is removed: no guessed wait).
     * Never throws and never stops the sign-out: a slow or failed removal (or no
     * rulebook answer) is left to the server's single-owner rule (`pushTokenSingleOwner`). Android only ever wrote the
     * token to the auth uid's document, so only that document is cleaned (iOS also cleans same-email copies older
     * builds wrote). Then the session's saved-token state is cleared.
     */
    suspend fun removeBeforeSignOut(uid: String) {
        try {
            val seconds = engine.signOutCleanupSeconds()
            if (seconds != null && seconds > 0) {
                // Under the registration lock, so a save still running cannot put the token back after it is removed;
                // the limit covers the wait for the lock too, so the sign-out is never held longer.
                withTimeoutOrNull((seconds * 1000).toLong()) { lock.withLock { remove(uid) } }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A failed clean-up never stops the sign-out (iOS `SignOutSequence`).
        } finally {
            registeredToken = null
            status.resetForSignOut()
        }
    }

    /**
     * Whether this phone's token is in `pushTokens` on the signed-in account's own users document, read from the server
     * and read by the rulebook (`pushTokenList`). Null when it cannot be told: nobody signed in, no token, offline, the
     * read failed or the rulebook did not answer (iOS `pushTokenSavedOnOwnAccount`).
     */
    suspend fun savedOnOwnAccount(): Boolean? {
        val uid = currentUid()?.takeIf { it.isNotBlank() } ?: return null
        val token = status.state.value.latestToken ?: return null
        val read = reader?.serverOnly("users/$uid") ?: return null
        val raw = when (read) {
            is DocumentRead.Found -> FirestoreJson.document(read.data)["pushTokens"] ?: JsonNull
            DocumentRead.Missing -> JsonNull
            is DocumentRead.Failed -> return null
        }
        if (read is DocumentRead.Found && read.fromCache) return null
        return engine.pushTokenList(raw)?.contains(token)
    }

    private suspend fun write(uid: String, token: String): PushRegistration {
        val placeholder = engine.isPushTokenPlaceholderUserId(uid) ?: return PushRegistration.Failed(RULES_UNAVAILABLE)
        if (placeholder) return PushRegistration.PlaceholderRefused
        // An earlier sign-out of this account may have left its token removal queued (offline, or past its wait). It
        // must reach the server before the stored list is read, or it would land after this save and take the token
        // away again. Waited for at most the sign-out clean-up time; past that the save goes on.
        engine.signOutCleanupSeconds()?.takeIf { it > 0 }?.let { writer.awaitPendingWrites((it * 1000).toLong()) }
        val replaced = engine.pushTokensReplacedBy(token, memory.lastWrittenToken(uid))
            ?: return PushRegistration.Failed(RULES_UNAVAILABLE)
        val result = writer.deviceOwnedTransaction(uid) {
            // As iOS (`snap.data()?["pushTokens"] as? [String] ?? []`): a stored list of texts, anything else is empty.
            val stored = (read()?.get("pushTokens") as? JsonArray)
                ?.takeIf { list -> list.all { it is JsonPrimitive && it.isString } }
                ?: JsonArray(emptyList())
            val next = engine.nextStoredPushTokens(stored, token, replaced) ?: noAnswer()
            if (next == stored.map { (it as JsonPrimitive).content }) return@deviceOwnedTransaction false
            setMerge(
                fields = JsonObject(mapOf("pushTokens" to JsonArray(next.map(::JsonPrimitive)))),
                timestampFields = mapOf("pushTokenUpdatedAt" to clock()),
            )
            true
        }
        return when (result) {
            is TransactionResult.Committed -> {
                memory.recordWritten(token, uid)
                if (result.value) PushRegistration.Saved else PushRegistration.Unchanged
            }
            TransactionResult.RulesUnavailable -> PushRegistration.Failed(RULES_UNAVAILABLE)
            TransactionResult.NotAllowed -> PushRegistration.Failed(NOT_SAVED)
            is TransactionResult.Failed -> PushRegistration.Failed(result.message)
        }
    }

    private suspend fun remove(uid: String) {
        val current = (registeredToken ?: status.state.value.latestToken ?: freshDeviceToken())
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val tokens = engine.pushTokensToRemoveOnSignOut(current, memory.lastWrittenToken(uid)) ?: return
        if (tokens.isEmpty()) return
        // Whatever it comes to, the sign-out goes on; a token left behind is the server's single-owner rule's to remove.
        writer.deviceOwnedArrayRemove(uid, "pushTokens", tokens)
    }

    private suspend fun freshDeviceToken(): String? = try {
        deviceToken()?.trim()?.takeIf { it.isNotEmpty() }?.also(status::recordToken)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        /** The app's "no rulebook answer" words (AGENTS.md rule 3). */
        const val RULES_UNAVAILABLE = "Couldn't load the rules — try again"

        /** The writer refused the write (a programming mistake): nothing was written. */
        const val NOT_SAVED = "Not saved."
    }
}
