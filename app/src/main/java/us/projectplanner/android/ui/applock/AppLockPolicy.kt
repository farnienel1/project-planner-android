package us.projectplanner.android.ui.applock

/**
 * The app lock's decisions (parity A6), a line-for-line copy of iOS `AppLockPolicy` (`Core/AppLockService.swift`).
 *
 * Device-only, not a shared business rule: the lock is a per-person, per-phone choice that is never written to
 * Firestore, web has nothing like it, and iOS says so in its file header ("there is no rulebook function for it").
 * So Kotlin may decide it, as with sounds and haptics (docs/ANDROID_DECISIONS.md, 9 Dec 2026). Each constant and
 * decision names its iOS source.
 */
object AppLockPolicy {
    /** iOS `AppLockPolicy.gracePeriod` (30 × 60 seconds): back within this long after leaving, the app stays unlocked. */
    const val GRACE_PERIOD_MS: Long = 30L * 60L * 1000L

    /**
     * iOS `shouldLockOnReturn`. [backgroundedAtMs] and [nowMs] are the phone's elapsed-time clock
     * (`SystemClock.elapsedRealtime`), so a change of the phone's clock or time zone cannot shorten or stretch it.
     */
    fun shouldLockOnReturn(enabled: Boolean, backgroundedAtMs: Long?, nowMs: Long, gracePeriodMs: Long = GRACE_PERIOD_MS): Boolean {
        if (!enabled || backgroundedAtMs == null) return false
        return nowMs - backgroundedAtMs >= gracePeriodMs
    }

    /** iOS `shouldLockOnActivate`: a restored session (cold launch) locks; a password sign-in just typed does not. */
    fun shouldLockOnActivate(enabled: Boolean, isInteractiveSignIn: Boolean): Boolean = enabled && !isInteractiveSignIn

    /** iOS `shouldOfferAfterSignIn`: offered once per person on this phone, right after a password sign-in. */
    fun shouldOfferAfterSignIn(enabled: Boolean, alreadyOffered: Boolean, isInteractiveSignIn: Boolean, deviceCanLock: Boolean): Boolean =
        isInteractiveSignIn && deviceCanLock && !enabled && !alreadyOffered

    /** iOS `enabledKey(uid:)`, the same key name. */
    fun enabledKey(uid: String): String = "appLock.enabled.$uid"

    /** iOS `offeredKey(uid:)`, the same key name. */
    fun offeredKey(uid: String): String = "appLock.offered.$uid"

    /**
     * What sits over the app (iOS `ProjectPlannerRootView.lockOverlay`): nothing when signed out; the lock screen
     * while locked; the privacy cover while the lock is on and the app is not in front (Recents, a system dialog),
     * except while the app's own unlock prompt is showing.
     */
    fun overlay(signedIn: Boolean, locked: Boolean, enabled: Boolean, authenticating: Boolean, active: Boolean): AppLockOverlay = when {
        !signedIn -> AppLockOverlay.None
        locked -> AppLockOverlay.Locked
        enabled && !authenticating && !active -> AppLockOverlay.Privacy
        else -> AppLockOverlay.None
    }

    /** Which subtitle the Settings row shows (iOS `SettingsView.settingsHubAppLockRow`). */
    fun settingsSubtitle(state: AppLockState): AppLockSubtitle = when {
        state.lastError != null -> AppLockSubtitle.Error
        !state.deviceCanLock && !state.enabled -> AppLockSubtitle.NeedsScreenLock
        state.enabled -> AppLockSubtitle.AsksAfterAway
        else -> AppLockSubtitle.AsksWhenOpening
    }

    /** iOS: the switch is greyed out while a check runs, and when the phone has no screen lock and the lock is off. */
    fun settingsToggleEnabled(state: AppLockState): Boolean = !state.authenticating && (state.deviceCanLock || state.enabled)
}

/** iOS `AppLockOverlay`. */
enum class AppLockOverlay { None, Locked, Privacy }

/** The Settings row's subtitle (iOS `settingsHubAppLockRow`). */
enum class AppLockSubtitle {
    /** The last error's sentence. */
    Error,

    /** iOS "Set a passcode on this iPhone to use this". */
    NeedsScreenLock,

    /** iOS "Asks for {name} after 30 minutes away". */
    AsksAfterAway,

    /** iOS "Ask for {name} when opening the app". */
    AsksWhenOpening,
}

/**
 * How the phone can be unlocked (iOS `AppLockService.Biometry`). Android has no Face ID / Touch ID names, so the
 * kinds are the phone's: a fingerprint, face unlock, more than one kind, or only the screen lock (PIN, pattern or
 * password; iOS `passcodeOnly`). [Unavailable]: no screen lock at all, so there is nothing to unlock with.
 */
enum class Biometry { Fingerprint, Face, Biometrics, ScreenLockOnly, Unavailable }

/** The errors iOS `AppLockService` sets in `lastError`; the screens show their sentences. */
enum class AppLockError {
    /** iOS "Set a passcode on this iPhone first (Settings → Face ID & Passcode)." */
    NoScreenLockToTurnOn,

    /** iOS "This iPhone has no passcode set, so it can't be unlocked here. Sign out and sign in with your password." */
    NoScreenLock,

    /** iOS "Couldn't confirm it's you. Try again." */
    NotConfirmed,
}

/** What the lock looks like now (iOS `AppLockService`'s published properties, plus whether the app is in front). */
data class AppLockState(
    val uid: String? = null,
    val enabled: Boolean = false,
    val locked: Boolean = false,
    val authenticating: Boolean = false,
    val biometry: Biometry = Biometry.Unavailable,
    val showSignInOffer: Boolean = false,
    val lastError: AppLockError? = null,
    /** iOS `scenePhase == .active`: the activity is resumed. */
    val active: Boolean = true,
) {
    /** iOS `deviceCanLock`: the phone has a screen lock (a fingerprint or face is optional). */
    val deviceCanLock: Boolean get() = biometry != Biometry.Unavailable

    val overlay: AppLockOverlay get() = AppLockPolicy.overlay(uid != null, locked, enabled, authenticating, active)

    /** The lock or the privacy cover is over the app: dialogs that open by themselves wait ([LocalAppLockCovering]). */
    val covering: Boolean get() = overlay != AppLockOverlay.None
}
