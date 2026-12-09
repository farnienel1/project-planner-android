package us.projectplanner.android.ui.applock

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Why the phone is asked to confirm it's the owner (iOS `authenticate(reason:)`'s three reasons). */
enum class AuthReason { Unlock, TurnOn, TurnOff }

/** How the phone's check ended (iOS `LAContext.evaluatePolicy` and its `LAError` codes, grouped as iOS treats them). */
enum class DeviceAuthResult {
    Success,

    /** iOS `.userCancel`, `.appCancel`, `.systemCancel`: no message. */
    Cancelled,

    /** iOS `.passcodeNotSet`, `.biometryNotEnrolled`, `.biometryNotAvailable`. */
    NoScreenLock,

    /** Anything else. */
    Failed,
}

/** The phone's own lock: what it can unlock with, and the system prompt. Faked in tests. */
interface DeviceLock {
    fun biometry(): Biometry
    suspend fun authenticate(reason: AuthReason): DeviceAuthResult
}

/** Where the two per-person flags are kept on this phone (iOS `UserDefaults.standard`). */
interface AppLockStore {
    fun get(key: String): Boolean
    fun set(key: String, value: Boolean)
}

/**
 * The optional lock over the signed-in app (parity A6), iOS `AppLockService` (`Core/AppLockService.swift`) method for
 * method. A per-person, per-phone preference: nothing is written to Firestore and web is unaffected, so there is no
 * rulebook function for it (iOS's own file header). Decisions are [AppLockPolicy]'s.
 *
 * Call from the main thread. [nowMs] is the phone's elapsed-time clock (never the wall clock or its time zone).
 */
class AppLockService(
    private val store: AppLockStore,
    private val device: DeviceLock,
    private val nowMs: () -> Long,
) {
    private val _state = MutableStateFlow(AppLockState(biometry = device.biometry()))
    val state: StateFlow<AppLockState> = _state.asStateFlow()

    private var backgroundedAtMs: Long? = null
    private var interactiveSignInPending = false

    /** iOS `refreshBiometry`. */
    fun refreshBiometry() {
        val biometry = device.biometry()
        _state.update { it.copy(biometry = biometry) }
    }

    // Session

    /** iOS `noteInteractiveSignIn`: called just before a password sign-in, so the next [activate] does not lock. */
    fun noteInteractiveSignIn() {
        interactiveSignInPending = true
    }

    /**
     * The sign-in failed, so no [activate] follows it. Android only: Firebase reports the new account before the
     * sign-in call returns, so [noteInteractiveSignIn] has to come first, and a failure takes it back.
     */
    fun cancelInteractiveSignIn() {
        interactiveSignInPending = false
    }

    /** iOS `activate(uid:)`: the signed-in person is known. Safe to call again with the same [uid]. */
    fun activate(uid: String) {
        val isInteractive = interactiveSignInPending
        interactiveSignInPending = false
        if (uid == _state.value.uid) return
        val biometry = device.biometry()
        val enabled = store.get(AppLockPolicy.enabledKey(uid))
        backgroundedAtMs = null
        _state.update {
            it.copy(
                uid = uid,
                biometry = biometry,
                enabled = enabled,
                locked = AppLockPolicy.shouldLockOnActivate(enabled, isInteractive),
                showSignInOffer = AppLockPolicy.shouldOfferAfterSignIn(
                    enabled = enabled,
                    alreadyOffered = store.get(AppLockPolicy.offeredKey(uid)),
                    isInteractiveSignIn = isInteractive,
                    deviceCanLock = biometry != Biometry.Unavailable,
                ),
            )
        }
    }

    /** iOS `deactivate`: sign-out clears the lock; the person's on/off choice stays saved for their next sign-in. */
    fun deactivate() {
        backgroundedAtMs = null
        _state.update { it.copy(uid = null, enabled = false, locked = false, showSignInOffer = false, lastError = null) }
    }

    // Lifecycle

    /** The activity is no longer in front (iOS `scenePhase` leaving `.active`): the privacy cover may show. */
    fun appWillResignActive() {
        _state.update { it.copy(active = false) }
    }

    /** iOS `appDidEnterBackground`. */
    fun appDidEnterBackground() {
        _state.update { it.copy(active = false) }
        val s = _state.value
        if (!s.enabled || s.locked) return
        backgroundedAtMs = nowMs()
    }

    /** iOS `appDidBecomeActive`. */
    fun appDidBecomeActive() {
        refreshBiometry()
        val lock = AppLockPolicy.shouldLockOnReturn(_state.value.enabled, backgroundedAtMs, nowMs())
        _state.update { if (lock) it.copy(active = true, locked = true, lastError = null) else it.copy(active = true) }
        backgroundedAtMs = null
    }

    // Unlock and toggle

    /** iOS `unlock`. */
    suspend fun unlock() {
        val s = _state.value
        if (!s.locked || s.authenticating) return
        if (authenticate(AuthReason.Unlock)) _state.update { it.copy(locked = false, lastError = null) }
    }

    /**
     * iOS `setEnabled`: turning the lock on or off both need a successful check, so a borrowed unlocked phone cannot
     * switch it off and nobody turns on a lock they cannot open. With the screen lock removed since, it may be switched
     * off without a check. Returns the saved state.
     */
    suspend fun setEnabled(enabled: Boolean): Boolean {
        val uid = _state.value.uid
        // Android also refuses a second press while a check is running (iOS greys the switch out; a fast double tap
        // could still reach here before the screen redraws).
        if (uid == null || enabled == _state.value.enabled || _state.value.authenticating) return _state.value.enabled
        refreshBiometry()
        val canLock = _state.value.deviceCanLock
        if (enabled && !canLock) {
            _state.update { it.copy(lastError = AppLockError.NoScreenLockToTurnOn) }
            return _state.value.enabled
        }
        val allowed = if (!enabled && !canLock) true else authenticate(if (enabled) AuthReason.TurnOn else AuthReason.TurnOff)
        if (!allowed || uid != _state.value.uid) return _state.value.enabled
        store.set(AppLockPolicy.enabledKey(uid), enabled)
        store.set(AppLockPolicy.offeredKey(uid), true)
        _state.update { it.copy(enabled = enabled, lastError = null) }
        return enabled
    }

    /** The offer's "Turn on" (iOS `AppLockSignInOfferView`): the offer closes once the lock is on. */
    suspend fun acceptSignInOffer() {
        if (setEnabled(true)) _state.update { it.copy(showSignInOffer = false) }
    }

    /** iOS `dismissSignInOffer` ("Not now", or the sheet swiped away): never offered again to this person here. */
    fun dismissSignInOffer() {
        _state.value.uid?.let { store.set(AppLockPolicy.offeredKey(it), true) }
        _state.update { it.copy(showSignInOffer = false) }
    }

    private suspend fun authenticate(reason: AuthReason): Boolean {
        _state.update { it.copy(authenticating = true) }
        try {
            return when (device.authenticate(reason)) {
                DeviceAuthResult.Success -> true
                DeviceAuthResult.Cancelled -> {
                    _state.update { it.copy(lastError = null) }
                    false
                }
                DeviceAuthResult.NoScreenLock -> {
                    refreshBiometry()
                    _state.update { it.copy(lastError = AppLockError.NoScreenLock) }
                    false
                }
                DeviceAuthResult.Failed -> {
                    _state.update { it.copy(lastError = AppLockError.NotConfirmed) }
                    false
                }
            }
        } finally {
            _state.update { it.copy(authenticating = false) }
        }
    }
}
