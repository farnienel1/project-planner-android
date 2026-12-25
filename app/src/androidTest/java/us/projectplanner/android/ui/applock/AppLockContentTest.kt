package us.projectplanner.android.ui.applock

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import androidx.compose.ui.test.assert
import us.projectplanner.android.ui.assertNoUnnamedToggles
import us.projectplanner.android.ui.assertIsNamedSwitch
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.SettingsHub
import us.projectplanner.android.rulebook.SettingsHeaderText
import us.projectplanner.android.ui.settings.SettingsContent
import us.projectplanner.android.ui.settings.ThemeChoice

/** The app lock's screens (parity A6) against iOS `AppLockViews.swift` and the Settings row; the phone's prompt is faked. */
@RunWith(AndroidJUnit4::class)
class AppLockContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val fingerprint = AppLockState(uid = "alice", enabled = true, locked = true, biometry = Biometry.Fingerprint)

    @Test fun lockScreenIsTheIphoneOne() {
        var unlocks = 0
        rule.setContent { AppLockContent(fingerprint, onUnlock = { unlocks++ }, onSignOut = {}) }
        rule.onNodeWithTag("appLock.title").assertTextEquals("Project Planner is locked")
        rule.onNodeWithText("Unlock with fingerprint").assertIsDisplayed()
        rule.onNodeWithTag("appLock.unlock").assertIsEnabled().performClick()
        assertEquals(1, unlocks)
        rule.onNodeWithTag("appLock.error").assertDoesNotExist()
    }

    @Test fun lockScreenShowsTheLastErrorAndGreysOutWithoutAScreenLock() {
        rule.setContent {
            AppLockContent(fingerprint.copy(biometry = Biometry.Unavailable, lastError = AppLockError.NoScreenLock), onUnlock = {}, onSignOut = {})
        }
        rule.onNodeWithTag("appLock.error")
            .assertTextEquals("This phone has no screen lock set, so it can't be unlocked here. Sign out and sign in with your password.")
        rule.onNodeWithText("Unlock with screen lock").assertIsDisplayed()
        rule.onNodeWithTag("appLock.unlock").assertIsNotEnabled()
    }

    @Test fun lockScreenSignOutAsksFirst() {
        var signedOut = false
        rule.setContent { AppLockContent(fingerprint, onUnlock = {}, onSignOut = { signedOut = true }) }
        rule.onNodeWithTag("appLock.signOut").performClick()
        rule.onNodeWithText("You'll need your email and password to sign back in.").assertIsDisplayed()
        rule.onNodeWithTag("appLock.signOutCancel").performClick()
        assertFalse(signedOut)
        rule.onNodeWithTag("appLock.signOut").performClick()
        rule.onNodeWithTag("appLock.signOutConfirm").performClick()
        assertTrue(signedOut)
    }

    /** Known issue 1080: without a signal it takes seconds, and the lock is up for them. A second press would do nothing. */
    @Test fun whileSigningOutTheLockSaysSoAndOffersNothingToPress() {
        var signingOut by mutableStateOf(false)
        rule.setContent { AppLockContent(fingerprint, onUnlock = {}, onSignOut = { signingOut = true }, signingOut = signingOut) }
        rule.onNodeWithTag("appLock.signingOut").assertDoesNotExist()
        val title = rule.onNodeWithTag("appLock.title").getUnclippedBoundsInRoot()
        rule.onNodeWithTag("appLock.signOut").performClick()
        rule.onNodeWithTag("appLock.signOutConfirm").performClick()
        rule.onNodeWithTag("appLock.signingOut").assertIsDisplayed().assertContentDescriptionEquals("Sign Out")
        rule.onNodeWithTag("appLock.signOut").assertDoesNotExist()
        rule.onNodeWithTag("appLock.unlock").assertIsNotEnabled()
        assertEquals("the page stands still", title, rule.onNodeWithTag("appLock.title").getUnclippedBoundsInRoot())
        // It came to nothing: both can be pressed again.
        rule.runOnIdle { signingOut = false }
        rule.onNodeWithTag("appLock.signOut").assertIsDisplayed()
        rule.onNodeWithTag("appLock.unlock").assertIsEnabled()
    }

    /** iOS `.frame(maxWidth: 280)`: the blue fill itself is 280 wide (it was 248). */
    @Test fun theUnlockButtonIsAsWideAsTheIphones() {
        rule.setContent { AppLockContent(fingerprint, onUnlock = {}, onSignOut = {}) }
        rule.onNodeWithTag("appLock.unlock").assertWidthIsEqualTo(280.dp)
    }

    /** The longest error too: at the largest text on a small phone the page scrolls and Sign out stays on screen. */
    @Test fun theLockScreenUnderEachCondition() {
        val state = fingerprint.copy(lastError = AppLockError.NoScreenLock)
        rule.showUnderEachCondition(content = { AppLockContent(state, onUnlock = {}, onSignOut = {}) }) { condition ->
            // Sign out never needs a scroll (a phone whose screen lock was removed gets back in with it).
            rule.onNodeWithTag("appLock.signOut").assertIsDisplayed()
            // Each text is looked at while it is scrolled into view.
            for (tag in listOf("appLock.title", "appLock.error", "appLock.signOut")) {
                rule.onNodeWithTag(tag).assertUsable()
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
            rule.onNodeWithTag("appLock.unlock").assertUsable()
            rule.assertTextsNotCut("appLock")
            rule.onNodeWithTag("appLock.signOut").performClick()
            rule.assertTextsNotCut("appLock.signOutQuestion")
            rule.onNodeWithTag("appLock.signOutConfirm").assertUsable()
            rule.onNodeWithTag("appLock.signOutCancel").assertUsable().performClick()
        }
    }

    @Test fun theSignInOfferUnderEachCondition() {
        val offer = AppLockState(uid = "alice", biometry = Biometry.Fingerprint, showSignInOffer = true, lastError = AppLockError.NotConfirmed)
        rule.showUnderEachCondition(content = {
            // The sheet's own colour behind it, as `AppLockSignInOfferHost` draws it.
            Box(Modifier.fillMaxSize().background(RevampColors.Canvas)) { AppLockSignInOfferContent(offer, onTurnOn = {}, onNotNow = {}) }
        }) { condition ->
            for (tag in listOf("appLockOffer.title", "appLockOffer.body", "appLockOffer.error")) {
                rule.onNodeWithTag(tag).assertUsable()
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
            rule.onNodeWithTag("appLockOffer.turnOn").assertUsable()
            rule.onNodeWithTag("appLockOffer.notNow").assertUsable()
            rule.assertTextsNotCut("appLockOffer")
        }
    }

    @Test fun thePrivacyCoverUnderEachCondition() {
        rule.showUnderEachCondition(content = { AppPrivacyCover() }) {
            rule.onNodeWithTag("appLock.privacyCover").assertIsDisplayed()
        }
    }

    @Test fun privacyCoverIsTheLogoOnly() {
        rule.setContent { AppPrivacyCover() }
        rule.onNodeWithTag("appLock.privacyCover").assertIsDisplayed()
        rule.onNodeWithTag("appLock.title").assertDoesNotExist()
    }

    @Test fun signInOfferIsTheIphoneSheet() {
        var turnOn = 0
        var notNow = 0
        val offer = AppLockState(uid = "alice", biometry = Biometry.Fingerprint, showSignInOffer = true)
        rule.setContent { AppLockSignInOfferContent(offer, onTurnOn = { turnOn++ }, onNotNow = { notNow++ }) }
        rule.onNodeWithTag("appLockOffer.title").assertTextEquals("Lock the app with fingerprint?")
        rule.onNodeWithTag("appLockOffer.body").assertTextEquals(
            "Project Planner will ask for fingerprint when you open it, or come back after 30 minutes away. You can change this any time in Settings.",
        )
        rule.onNodeWithText("Turn on fingerprint").assertIsDisplayed()
        rule.onNodeWithTag("appLockOffer.turnOn").performClick()
        rule.onNodeWithTag("appLockOffer.notNow").performClick()
        assertEquals(1, turnOn)
        assertEquals(1, notNow)
    }

    @Test fun signInOfferButtonIsOffWhileChecking() {
        val offer = AppLockState(uid = "alice", biometry = Biometry.Face, showSignInOffer = true, authenticating = true, lastError = AppLockError.NotConfirmed)
        rule.setContent { AppLockSignInOfferContent(offer, onTurnOn = {}, onNotNow = {}) }
        rule.onNodeWithTag("appLockOffer.turnOn").assertIsNotEnabled()
        rule.onNodeWithTag("appLockOffer.error").assertTextEquals("Couldn't confirm it's you. Try again.")
        rule.onNodeWithTag("appLockOffer.title").assertTextEquals("Lock the app with face unlock?")
    }

    private fun hub() = SettingsHub(
        header = SettingsHeaderText("Ada Admin", "Acme Build", "Operative", "AA"), organizationName = "Acme Build",
        photoUrl = null, companyWide = false,
        payeBanner = null, dataHealth = false, projectDocuments = 2, smallWorksDocuments = 1,
    )

    private fun showSettings(state: AppLockState, onChange: (Boolean) -> Unit = {}) = rule.setContent {
        SettingsContent(AccountLoad.Ready(hub()), ThemeChoice.System, null, onOpen = { _, _ -> }, onSignOut = {}, appLock = state, onAppLockChange = onChange)
    }

    private fun scrollToRow() = rule.onNodeWithTag("settings.page").performScrollToNode(hasTestTag("settings.appLock"))

    @Test fun settingsRowOffAsksWhenOpening() {
        val changes = mutableListOf<Boolean>()
        showSettings(AppLockState(uid = "alice", biometry = Biometry.Fingerprint)) { changes += it }
        scrollToRow()
        rule.onNodeWithTag("settings.appLockTitle", useUnmergedTree = true).assertTextEquals("Lock with fingerprint")
        rule.onNodeWithTag("settings.appLockSubtitle", useUnmergedTree = true).assertTextEquals("Ask for fingerprint when opening the app")
        rule.onNodeWithTag("settings.appLockToggle").assertIsOff().assertIsEnabled().performClick()
        assertEquals(listOf(true), changes)
    }

    @Test fun settingsRowOnAsksAfterThirtyMinutes() {
        showSettings(AppLockState(uid = "alice", enabled = true, biometry = Biometry.Fingerprint))
        scrollToRow()
        rule.onNodeWithTag("settings.appLockSubtitle", useUnmergedTree = true).assertTextEquals("Asks for fingerprint after 30 minutes away")
        rule.onNodeWithTag("settings.appLockToggle").assertIsOn()
    }

    @Test fun settingsRowWithoutAScreenLockIsOff() {
        showSettings(AppLockState(uid = "alice", biometry = Biometry.Unavailable))
        scrollToRow()
        rule.onNodeWithTag("settings.appLockTitle", useUnmergedTree = true).assertTextEquals("Lock with screen lock")
        rule.onNodeWithTag("settings.appLockSubtitle", useUnmergedTree = true).assertTextEquals("Set a screen lock on this phone to use this")
        rule.onNodeWithTag("settings.appLockToggle").assertIsNotEnabled()
    }

    @Test fun settingsRowShowsTheLastError() {
        showSettings(AppLockState(uid = "alice", biometry = Biometry.Unavailable, lastError = AppLockError.NoScreenLockToTurnOn))
        scrollToRow()
        rule.onNodeWithTag("settings.appLockSubtitle", useUnmergedTree = true)
            .assertTextEquals("Set a screen lock on this phone first (Settings → Security).")
    }

    /** The real service behind the switch, with the phone's prompt faked: a yes turns it on and saves it; a no springs back. */
    @Test fun settingsToggleGoesThroughThePhonesCheck() {
        val saved = mutableMapOf<String, Boolean>()
        val store = object : AppLockStore {
            override fun get(key: String) = saved[key] ?: false
            override fun set(key: String, value: Boolean) {
                saved[key] = value
            }
        }
        var answer = DeviceAuthResult.Cancelled
        val asked = mutableListOf<AuthReason>()
        val device = object : DeviceLock {
            override fun biometry() = Biometry.Fingerprint
            override suspend fun authenticate(reason: AuthReason): DeviceAuthResult {
                asked += reason
                return answer
            }
        }
        val lock = AppLockService(store, device) { 0L }
        lock.activate("alice")
        rule.setContent {
            val state by lock.state.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()
            SettingsContent(
                AccountLoad.Ready(hub()), ThemeChoice.System, null, onOpen = { _, _ -> }, onSignOut = {},
                appLock = state, onAppLockChange = { wanted -> scope.launch { lock.setEnabled(wanted) } },
            )
        }
        scrollToRow()
        rule.onNodeWithTag("settings.appLockToggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings.appLockToggle").assertIsOff()
        assertEquals(listOf(AuthReason.TurnOn), asked)

        answer = DeviceAuthResult.Success
        rule.onNodeWithTag("settings.appLockToggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings.appLockToggle").assertIsOn()
        rule.onNodeWithTag("settings.appLockSubtitle", useUnmergedTree = true).assertTextEquals("Asks for fingerprint after 30 minutes away")
        assertEquals(true, saved["appLock.enabled.alice"])
        assertEquals(true, saved["appLock.offered.alice"])
    }

    /**
     * The row is one switch named by its title and subtitle (iOS `Toggle("Lock with …", isOn:)`): TalkBack never reads a
     * bare "Switch, off", and a tap anywhere on the row, the words included, flips it.
     */
    @Test fun theSettingsRowIsOneNamedSwitch() {
        val changes = mutableListOf<Boolean>()
        showSettings(AppLockState(uid = "alice", biometry = Biometry.Fingerprint)) { changes += it }
        scrollToRow()
        rule.onNodeWithTag("settings.appLockToggle").assertIsNamedSwitch("Lock with fingerprint")
            .assert(hasText("Ask for fingerprint when opening the app", substring = true))
        rule.onNodeWithTag("settings.appLockTitle", useUnmergedTree = true).performClick()
        assertEquals(listOf(true), changes)
        rule.assertNoUnnamedToggles()
    }

    /**
     * `settingsToggleEnabled` false (no screen lock and the lock off, or a check already running): the row is a disabled
     * switch that still says what it is, and a tap on it or its words changes nothing.
     */
    @Test fun aDisabledSettingsRowIgnoresTaps() {
        val noScreenLock = AppLockState(uid = "alice", biometry = Biometry.Unavailable)
        val checking = AppLockState(uid = "alice", enabled = true, authenticating = true, biometry = Biometry.Fingerprint)
        assertFalse(AppLockPolicy.settingsToggleEnabled(noScreenLock))
        assertFalse(AppLockPolicy.settingsToggleEnabled(checking))
        val changes = mutableListOf<Boolean>()
        var state by mutableStateOf(noScreenLock)
        rule.setContent {
            SettingsContent(AccountLoad.Ready(hub()), ThemeChoice.System, null, onOpen = { _, _ -> }, onSignOut = {}, appLock = state, onAppLockChange = { changes += it })
        }
        scrollToRow()
        rule.onNodeWithTag("settings.appLockToggle").assertIsNamedSwitch("Lock with screen lock").assertIsNotEnabled().assertIsOff().performClick()
        rule.onNodeWithTag("settings.appLockTitle", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("settings.appLockToggle").assertIsOff()
        // A check under way: the lock is on and greyed out until the phone answers.
        state = checking
        rule.waitForIdle()
        rule.onNodeWithTag("settings.appLockToggle").assertIsNamedSwitch("Lock with fingerprint").assertIsNotEnabled().assertIsOn().performClick()
        rule.onNodeWithTag("settings.appLockToggle").assertIsOn()
        assertEquals(emptyList<Boolean>(), changes)
    }
}
