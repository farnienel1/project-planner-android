package us.projectplanner.android.ui.applock

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS `AppLockPolicyTests`, case for case, then the Android additions (overlay, Settings row, checks). */
@OptIn(ExperimentalCoroutinesApi::class)
class AppLockPolicyTest {
    private class MapStore : AppLockStore {
        val values = mutableMapOf<String, Boolean>()
        override fun get(key: String) = values[key] ?: false
        override fun set(key: String, value: Boolean) {
            values[key] = value
        }
    }

    private class FakeDevice(var biometry: Biometry = Biometry.Fingerprint) : DeviceLock {
        val asked = mutableListOf<AuthReason>()
        var answer: DeviceAuthResult = DeviceAuthResult.Success
        var gate: CompletableDeferred<Unit>? = null
        override fun biometry() = biometry
        override suspend fun authenticate(reason: AuthReason): DeviceAuthResult {
            asked += reason
            gate?.await()
            return answer
        }
    }

    private var clock = 10_000_000L
    private val store = MapStore()
    private val device = FakeDevice()
    private fun service() = AppLockService(store, device) { clock }

    // iOS testGracePeriodIsThirtyMinutes
    @Test fun gracePeriodIsThirtyMinutes() {
        val left = 1_000_000L
        assertEquals(1_800_000L, AppLockPolicy.GRACE_PERIOD_MS)
        assertFalse(AppLockPolicy.shouldLockOnReturn(true, left, left + 1_799_000))
        assertTrue(AppLockPolicy.shouldLockOnReturn(true, left, left + 1_800_000))
        assertFalse(AppLockPolicy.shouldLockOnReturn(false, left, left + 600_000))
        assertFalse(AppLockPolicy.shouldLockOnReturn(true, null, left))
    }

    // iOS testRestoredSessionLocksButPasswordSignInDoesNot
    @Test fun restoredSessionLocksButPasswordSignInDoesNot() {
        assertTrue(AppLockPolicy.shouldLockOnActivate(enabled = true, isInteractiveSignIn = false))
        assertFalse(AppLockPolicy.shouldLockOnActivate(enabled = true, isInteractiveSignIn = true))
        assertFalse(AppLockPolicy.shouldLockOnActivate(enabled = false, isInteractiveSignIn = false))
    }

    // iOS testOfferOnlyOnceAfterPasswordSignInOnALockableDevice
    @Test fun offerOnlyOnceAfterPasswordSignInOnALockableDevice() {
        assertTrue(AppLockPolicy.shouldOfferAfterSignIn(enabled = false, alreadyOffered = false, isInteractiveSignIn = true, deviceCanLock = true))
        assertFalse(AppLockPolicy.shouldOfferAfterSignIn(enabled = false, alreadyOffered = true, isInteractiveSignIn = true, deviceCanLock = true))
        assertFalse(AppLockPolicy.shouldOfferAfterSignIn(enabled = true, alreadyOffered = false, isInteractiveSignIn = true, deviceCanLock = true))
        assertFalse(AppLockPolicy.shouldOfferAfterSignIn(enabled = false, alreadyOffered = false, isInteractiveSignIn = false, deviceCanLock = true))
        assertFalse(AppLockPolicy.shouldOfferAfterSignIn(enabled = false, alreadyOffered = false, isInteractiveSignIn = true, deviceCanLock = false))
    }

    @Test fun keysAreTheIosKeys() {
        assertEquals("appLock.enabled.alice", AppLockPolicy.enabledKey("alice"))
        assertEquals("appLock.offered.alice", AppLockPolicy.offeredKey("alice"))
    }

    // iOS testPreferenceIsPerUserAndSurvivesSignOut
    @Test fun preferenceIsPerUserAndSurvivesSignOut() {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.activate("alice")
        assertTrue(lock.state.value.enabled)
        assertTrue("A restored session with the lock on starts locked", lock.state.value.locked)

        lock.deactivate()
        assertFalse(lock.state.value.locked)
        assertTrue("Sign-out keeps the choice", store.get(AppLockPolicy.enabledKey("alice")))

        lock.activate("bob")
        assertFalse(lock.state.value.enabled)
        assertFalse(lock.state.value.locked)
    }

    // iOS testPasswordSignInIsNotLockedStraightAway
    @Test fun passwordSignInIsNotLockedStraightAway() {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.noteInteractiveSignIn()
        lock.activate("alice")
        assertTrue(lock.state.value.enabled)
        assertFalse(lock.state.value.locked)
    }

    @Test fun aFailedSignInIsNotTakenAsInteractive() {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.noteInteractiveSignIn()
        lock.cancelInteractiveSignIn()
        lock.activate("alice")
        assertTrue(lock.state.value.locked)
    }

    // iOS testBackgroundShorterThanGraceStaysUnlocked
    @Test fun backgroundShorterThanGraceStaysUnlocked() {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.noteInteractiveSignIn()
        lock.activate("alice")

        lock.appDidEnterBackground()
        clock += 29 * 60_000L
        lock.appDidBecomeActive()
        assertFalse(lock.state.value.locked)

        lock.appDidEnterBackground()
        clock += 31 * 60_000L
        lock.appDidBecomeActive()
        assertTrue(lock.state.value.locked)
    }

    // iOS testLockOffNeverLocks
    @Test fun lockOffNeverLocks() {
        val lock = service()
        lock.activate("alice")
        lock.appDidEnterBackground()
        clock += 3_600_000L
        lock.appDidBecomeActive()
        assertFalse(lock.state.value.locked)
    }

    // iOS testDismissingOfferIsRemembered
    @Test fun dismissingOfferIsRemembered() {
        val lock = service()
        lock.activate("alice")
        lock.dismissSignInOffer()
        assertTrue(store.get(AppLockPolicy.offeredKey("alice")))
        assertFalse(lock.state.value.showSignInOffer)
    }

    @Test fun theOfferShowsOnceAfterAPasswordSignIn() {
        val lock = service()
        lock.noteInteractiveSignIn()
        lock.activate("alice")
        assertTrue(lock.state.value.showSignInOffer)
        lock.dismissSignInOffer()
        lock.deactivate()
        lock.noteInteractiveSignIn()
        lock.activate("alice")
        assertFalse(lock.state.value.showSignInOffer)
    }

    @Test fun noOfferWithoutAScreenLock() {
        device.biometry = Biometry.Unavailable
        val lock = service()
        lock.noteInteractiveSignIn()
        lock.activate("alice")
        assertFalse(lock.state.value.showSignInOffer)
    }

    @Test fun theSameAccountAgainChangesNothing() {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.noteInteractiveSignIn()
        lock.activate("alice")
        assertFalse(lock.state.value.locked)
        // A session reopened for the same person (a "Try again", a switch of organisation) does not lock it.
        lock.activate("alice")
        assertFalse(lock.state.value.locked)
    }

    @Test fun turningOnAsksThePhoneAndSavesBothFlags() = runTest {
        val lock = service()
        lock.activate("alice")
        assertTrue(lock.setEnabled(true))
        assertEquals(listOf(AuthReason.TurnOn), device.asked)
        assertTrue(store.get(AppLockPolicy.enabledKey("alice")))
        assertTrue(store.get(AppLockPolicy.offeredKey("alice")))
        assertTrue(lock.state.value.enabled)
        assertFalse(lock.state.value.authenticating)
    }

    @Test fun aCancelledCheckChangesNothingAndSaysNothing() = runTest {
        val lock = service()
        lock.activate("alice")
        device.answer = DeviceAuthResult.Cancelled
        assertFalse(lock.setEnabled(true))
        assertFalse(store.get(AppLockPolicy.enabledKey("alice")))
        assertNull(lock.state.value.lastError)
    }

    @Test fun aFailedCheckSaysCouldntConfirm() = runTest {
        val lock = service()
        lock.activate("alice")
        device.answer = DeviceAuthResult.Failed
        assertFalse(lock.setEnabled(true))
        assertEquals(AppLockError.NotConfirmed, lock.state.value.lastError)
        assertEquals(AppLockSubtitle.Error, AppLockPolicy.settingsSubtitle(lock.state.value))
    }

    @Test fun turningOnWithoutAScreenLockAsksForOneFirst() = runTest {
        device.biometry = Biometry.Unavailable
        val lock = service()
        lock.activate("alice")
        assertFalse(lock.setEnabled(true))
        assertTrue(device.asked.isEmpty())
        assertEquals(AppLockError.NoScreenLockToTurnOn, lock.state.value.lastError)
    }

    @Test fun turningOffAsksThePhoneUnlessItsScreenLockWasRemoved() = runTest {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.noteInteractiveSignIn()
        lock.activate("alice")
        device.answer = DeviceAuthResult.Cancelled
        assertTrue("Cancelled: still on", lock.setEnabled(false))
        assertEquals(listOf(AuthReason.TurnOff), device.asked)

        device.biometry = Biometry.Unavailable
        assertFalse(lock.setEnabled(false))
        assertEquals("No second prompt without a screen lock", 1, device.asked.size)
        assertFalse(store.get(AppLockPolicy.enabledKey("alice")))
    }

    @Test fun unlockOpensOnlyAfterTheCheck() = runTest {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.activate("alice")
        device.answer = DeviceAuthResult.NoScreenLock
        lock.unlock()
        assertTrue(lock.state.value.locked)
        assertEquals(AppLockError.NoScreenLock, lock.state.value.lastError)
        device.answer = DeviceAuthResult.Success
        lock.unlock()
        assertFalse(lock.state.value.locked)
        assertNull(lock.state.value.lastError)
        assertEquals(listOf(AuthReason.Unlock, AuthReason.Unlock), device.asked)
    }

    @Test fun onlyOneCheckAtATime() = runTest {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.activate("alice")
        device.gate = CompletableDeferred()
        launch { lock.unlock() }
        runCurrent()
        assertTrue(lock.state.value.authenticating)
        lock.unlock()
        assertTrue(lock.setEnabled(false))
        assertEquals(1, device.asked.size)
        device.gate!!.complete(Unit)
        runCurrent()
        assertFalse(lock.state.value.locked)
        assertFalse(lock.state.value.authenticating)
    }

    @Test fun aSignOutDuringTheCheckSavesNothing() = runTest {
        val lock = service()
        lock.activate("alice")
        device.gate = CompletableDeferred()
        val turnedOn = CompletableDeferred<Boolean>()
        launch { turnedOn.complete(lock.setEnabled(true)) }
        runCurrent()
        lock.deactivate()
        device.gate!!.complete(Unit)
        runCurrent()
        assertFalse(turnedOn.await())
        assertFalse(store.get(AppLockPolicy.enabledKey("alice")))
    }

    @Test fun acceptingTheOfferClosesItOnceOn() = runTest {
        val lock = service()
        lock.noteInteractiveSignIn()
        lock.activate("alice")
        device.answer = DeviceAuthResult.Cancelled
        lock.acceptSignInOffer()
        assertTrue(lock.state.value.showSignInOffer)
        device.answer = DeviceAuthResult.Success
        lock.acceptSignInOffer()
        assertFalse(lock.state.value.showSignInOffer)
        assertTrue(lock.state.value.enabled)
    }

    @Test fun backgroundWhileLockedDoesNotRestartTheClock() {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.activate("alice")
        assertTrue(lock.state.value.locked)
        lock.appDidEnterBackground()
        lock.appDidBecomeActive()
        assertTrue(lock.state.value.locked)
    }

    @Test fun theOverlayFollowsIosLockOverlay() {
        assertEquals(AppLockOverlay.None, AppLockPolicy.overlay(signedIn = false, locked = true, enabled = true, authenticating = false, active = false))
        assertEquals(AppLockOverlay.Locked, AppLockPolicy.overlay(signedIn = true, locked = true, enabled = true, authenticating = true, active = true))
        assertEquals(AppLockOverlay.Privacy, AppLockPolicy.overlay(signedIn = true, locked = false, enabled = true, authenticating = false, active = false))
        assertEquals(AppLockOverlay.None, AppLockPolicy.overlay(signedIn = true, locked = false, enabled = true, authenticating = true, active = false))
        assertEquals(AppLockOverlay.None, AppLockPolicy.overlay(signedIn = true, locked = false, enabled = false, authenticating = false, active = false))
        assertEquals(AppLockOverlay.None, AppLockPolicy.overlay(signedIn = true, locked = false, enabled = true, authenticating = false, active = true))
    }

    @Test fun thePrivacyCoverShowsWhileTheAppIsNotInFront() {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.noteInteractiveSignIn()
        lock.activate("alice")
        assertEquals(AppLockOverlay.None, lock.state.value.overlay)
        lock.appWillResignActive()
        assertEquals(AppLockOverlay.Privacy, lock.state.value.overlay)
        lock.appDidBecomeActive()
        assertEquals(AppLockOverlay.None, lock.state.value.overlay)
    }

    @Test fun dialogsWaitWhileTheLockOrTheCoverIsUp() {
        store.values[AppLockPolicy.enabledKey("alice")] = true
        val lock = service()
        lock.activate("alice")
        assertTrue("Locked", lock.state.value.covering)
        lock.deactivate()
        lock.noteInteractiveSignIn()
        lock.activate("alice")
        assertFalse("Unlocked and in front", lock.state.value.covering)
        lock.appWillResignActive()
        assertTrue("Privacy cover", lock.state.value.covering)
        lock.appDidBecomeActive()
        assertFalse(lock.state.value.covering)
        lock.deactivate()
        lock.appWillResignActive()
        assertFalse("Signed out: nothing waits", lock.state.value.covering)
    }

    @Test fun theSettingsRowFollowsIos() {
        val on = AppLockState(uid = "a", enabled = true, biometry = Biometry.Fingerprint)
        assertEquals(AppLockSubtitle.AsksAfterAway, AppLockPolicy.settingsSubtitle(on))
        assertEquals(AppLockSubtitle.AsksWhenOpening, AppLockPolicy.settingsSubtitle(on.copy(enabled = false)))
        assertEquals(AppLockSubtitle.NeedsScreenLock, AppLockPolicy.settingsSubtitle(on.copy(enabled = false, biometry = Biometry.Unavailable)))
        assertEquals(AppLockSubtitle.AsksAfterAway, AppLockPolicy.settingsSubtitle(on.copy(biometry = Biometry.Unavailable)))
        assertTrue(AppLockPolicy.settingsToggleEnabled(on))
        assertFalse(AppLockPolicy.settingsToggleEnabled(on.copy(authenticating = true)))
        assertFalse(AppLockPolicy.settingsToggleEnabled(on.copy(enabled = false, biometry = Biometry.Unavailable)))
        assertTrue("A lock left on with no screen lock can still be switched off", AppLockPolicy.settingsToggleEnabled(on.copy(biometry = Biometry.Unavailable)))
    }
}
