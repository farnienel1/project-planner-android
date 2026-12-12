package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.authClaimsMarkerPath
import us.projectplanner.android.rulebook.authClaimsTokenIsStale
import kotlin.coroutines.cancellation.CancellationException

/*
 * RULEBOOK 1.32.4 (§16): the security rules read role and company facts from the ID token's custom claim `pp`. A token
 * carries the claims it was issued with, so after an admin changes someone's role, toggles, membership or active state
 * the phone must fetch a new token, or it is refused (or keeps the old access) until the SDK's hourly refresh. The Cloud
 * Function writes `users/{uid}/private/authClaims` `{ v }` after every change. While a person is signed in the app keeps
 * ONE listener on that marker; on each new `v` it asks the rulebook (`authClaimsTokenIsStale`) whether the current
 * token is older and, if so, forces a token refresh and says so ([AuthClaimsRefreshes]), so every listener that dropped
 * is attached again at once with the new access.
 *
 * iOS: `Core/FirebaseBackend+AuthClaims.swift` (`AuthClaimsMarkerCoordinator`, `AuthClaimsMarkerWatch`,
 * `watchAuthClaimsMarker`). Web: `lib/auth/authClaimsRefresh.ts` `watchAuthClaims`. Read only: nothing is written, and
 * nothing here decides access from the claims.
 */

/** The signed-in person's ID token. Plumbing only; iOS `auth.currentUser` in `watchAuthClaimsMarker`. */
interface IdTokenSource {
    /**
     * The current token's claims without forcing a refresh (iOS `getIDTokenResult(forcingRefresh: false).claims`), or
     * null when they could not be read or [uid] is no longer the signed-in person.
     */
    suspend fun claims(uid: String): JsonObject?

    /** A forced token refresh for [uid] (iOS `getIDToken(forcingRefresh: true)`). Throws when it failed or [uid] is not signed in. */
    suspend fun forceRefresh(uid: String)
}

/** A token refresh the marker caused: whose, and the marker's `v` as stored. */
data class AuthClaimsRefresh(val uid: String, val version: JsonElement)

/**
 * Says when the ID token was refreshed because the marker named newer claims: the Android twin of iOS
 * `Notification.Name.authClaimsDidRefresh` (web `AUTH_CLAIMS_REFRESHED_EVENT`). [FirestorePlannedListener] answers it by
 * attaching every source that failed again at once (iOS `reloadOpenOrganizationData(claimsRefreshed: true)` →
 * `startOrgLiveListeners`, which re-attaches the listeners that dropped).
 */
class AuthClaimsRefreshes {
    private val events = MutableSharedFlow<AuthClaimsRefresh>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val refreshes: SharedFlow<AuthClaimsRefresh> = events.asSharedFlow()

    fun post(refresh: AuthClaimsRefresh) {
        events.tryEmit(refresh)
    }
}

/**
 * The decision for one marker snapshot, without Firebase, so it can be tested: iOS `AuthClaimsMarkerCoordinator`. Owns
 * the "last version handled", so the same `v` delivered twice (cache then server, or a re-listen) refreshes at most
 * once, and a marker that stays newer than every token the server gives never makes a refresh loop.
 *
 * One difference from iOS, on purpose: iOS reads `v` in Swift (`markerVersion(from:)`: a finite number, not a Bool) and,
 * when the token's claims cannot be read, refreshes without asking the rulebook. Android passes `v` as stored and the
 * claims (or null) to `authClaimsTokenIsStale`, which answers false for a `v` that is not a finite number and true for
 * unreadable claims, so the decision is the rulebook's alone (AGENTS.md rule 3). The outcome is the same, except that
 * with unreadable claims AND no engine answer Android leaves the token alone (the SDK still refreshes it hourly).
 */
class AuthClaimsMarkerCoordinator(
    private val engine: RulebookEngine,
    private val readClaims: suspend () -> JsonObject?,
    private val forceRefresh: suspend () -> Unit,
    private val didRefresh: (JsonElement) -> Unit,
) {
    /** The last marker `v` handled; null before the first. */
    var lastMarkerVersion: JsonElement? = null
        private set

    /**
     * One marker snapshot's `v` (null or [JsonNull]: no document, or no `v`). Returns true when the token was refreshed
     * (and `didRefresh` called). Snapshots are handed over one at a time, in order.
     */
    suspend fun markerChanged(version: JsonElement?): Boolean {
        if (version == null || version is JsonNull || version == lastMarkerVersion) return false
        lastMarkerVersion = version
        val claims = readClaims()
        // A script that did not answer leaves the token alone (iOS: `isStale` nil is not true).
        if (engine.authClaimsTokenIsStale(version, claims) != true) return false
        try {
            forceRefresh()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline, or the account went: as iOS, no reload, and this `v` is not tried again (the SDK refreshes hourly).
            return false
        }
        didRefresh(version)
        return true
    }
}

/**
 * The one marker listener for the signed-in person: iOS `AuthClaimsMarkerWatch` and `watchAuthClaimsMarker(for:)`,
 * called from the auth state listener. It is keyed by the account only, never the organisation: the marker and the
 * claims are the person's, covering every organisation they belong to, so a switch of organisation keeps it (as iOS).
 * Sign-out stops it; another account replaces it (the old one is removed first).
 *
 * The listener is the app's own layer ([PlannedListener.listenDocument]), at the path the rulebook gives
 * (`authClaimsMarkerPath`). Offline, Firestore answers from this phone's cache; a cached `v` is handled like any other
 * (a refresh that fails offline is not retried for that `v`, as iOS). A refused or failed read is ignored (no sign-out,
 * no message) and the listener is dropped until the next sign-in, as iOS `authClaimsMarkerReadFailed` (before the
 * 1.32.4 rules were published the rules refused it).
 */
class AuthClaimsMarker(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val tokens: IdTokenSource,
    private val refreshes: AuthClaimsRefreshes,
) {
    /**
     * Follows the marker of whoever [uids] names (null: signed out) for as long as [scope] lives. A new uid cancels the
     * previous listener before the next one starts.
     */
    fun start(scope: CoroutineScope, uids: Flow<String?>): Job = scope.launch {
        uids.distinctUntilChanged().collectLatest { uid -> if (!uid.isNullOrBlank()) follow(uid) }
    }

    /**
     * Listens to [uid]'s marker until cancelled (sign-out, another account) or a read fails. Without a rulebook path
     * nothing is followed (iOS: "rulebook gave no marker path; token refreshes hourly").
     */
    suspend fun follow(uid: String) {
        val path = engine.authClaimsMarkerPath(uid) ?: return
        val coordinator = AuthClaimsMarkerCoordinator(
            engine = engine,
            readClaims = { tokens.claims(uid) },
            forceRefresh = { tokens.forceRefresh(uid) },
            didRefresh = { version -> refreshes.post(AuthClaimsRefresh(uid, version)) },
        )
        listener.listenDocument(path)
            // A failed read ends the follow: the listener is removed (iOS drops it until the next sign-in).
            .takeWhile { it.failedSources == 0 }
            .collect { rows -> coordinator.markerChanged(rows.documents.firstOrNull()?.data?.get("v")) }
    }
}
