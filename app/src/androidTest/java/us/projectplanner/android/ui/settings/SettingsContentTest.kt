package us.projectplanner.android.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.ui.gates.waitForSignOutQuestion
import us.projectplanner.android.data.SettingsHub
import us.projectplanner.android.rulebook.SettingsHeaderText
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.textOf

@RunWith(AndroidJUnit4::class)
class SettingsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun hub(admin: Boolean) = SettingsHub(
        header = SettingsHeaderText("Ada Admin", "Acme Build", if (admin) "Admin" else "Operative", "AA"), organizationName = "Acme Build",
        photoUrl = null, companyWide = admin,
        payeBanner = null, dataHealth = admin, projectDocuments = 2, smallWorksDocuments = 1,
    )

    private val opened = mutableListOf<String>()
    private var signedOut = false

    private fun show(load: AccountLoad<SettingsHub>) = rule.setContent {
        SettingsContent(load, ThemeChoice.System, "Rules 1.0.0", onOpen = { route, _ -> opened += route }, onSignOut = { signedOut = true })
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("settings.page").performScrollToNode(hasTestTag(tag))

    /**
     * A12, A17: Back is iOS's 36-point glass chevron (`PPOnNavyCircleButtonStyle(size: 36)`), labelled "Back". The
     * screen passes it on both ways in: the pushed page closes, the tab shows Home (`SettingsScreen`).
     */
    @Test fun backIsTheGlassChevron() {
        var back = 0
        rule.setContent {
            SettingsContent(AccountLoad.Ready(hub(admin = false)), ThemeChoice.System, null, onOpen = { _, _ -> }, onSignOut = {}, onBack = { back++ })
        }
        rule.onNodeWithTag("settings.back").assertWidthIsEqualTo(36.dp).assertHeightIsEqualTo(36.dp)
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
        rule.onNodeWithTag("settings.back").performClick()
        assertEquals(1, back)
    }

    @Test fun withoutABackActionThereIsNoChevron() {
        show(AccountLoad.Ready(hub(admin = false)))
        rule.onNodeWithTag("settings.back").assertDoesNotExist()
    }

    /** A17: iOS `ppContentSheet()` under the profile header. */
    @Test fun theRowsSitOnTheContentSheet() {
        show(AccountLoad.Ready(hub(admin = false)))
        rule.onNodeWithTag("settings.contentSheet").assertExists()
    }

    /** A17: iOS `PPSignOutButtonStyle` ("Sign out", 52 tall at least); a tap asks first (A7). */
    @Test fun signOutIsTheRedCardAndAsksFirst() {
        show(AccountLoad.Ready(hub(admin = false)))
        scrollTo("settings.signOut")
        rule.onNodeWithTag("settings.signOut").assertTextEquals("Sign out")
        rule.onNodeWithTag("settings.signOut").assertHeightIsAtLeast(52.dp).performClick()
        assertTrue(!signedOut)
        rule.waitForSignOutQuestion("settings")
        rule.onNodeWithTag("settings.signOutConfirm").performClick()
        assertTrue(signedOut)
    }

    @Test fun personalRowsOpenTheirPages() {
        show(AccountLoad.Ready(hub(admin = false)))
        rule.onNodeWithTag("settings.name").assertIsDisplayed()
        scrollTo("settings.personFill")
        rule.onNodeWithTag("settings.personFill").performClick()
        scrollTo("settings.circleLefthalfFilled")
        rule.onNodeWithTag("settings.circleLefthalfFilled").performClick()
        scrollTo("settings.navigationLink")
        rule.onNodeWithTag("settings.navigationLink").performClick()
        assertEquals(listOf(Routes.MY_PROFILE, Routes.APPEARANCE, Routes.MY_NOTIFICATIONS), opened)
    }

    @Test fun companyWideIsForAnAdminOnly() {
        show(AccountLoad.Ready(hub(admin = true)))
        scrollTo("settings.building2Fill2")
        rule.onNodeWithTag("settings.building2Fill2").performClick()
        assertTrue(Routes.ORGANISATION_SETTINGS in opened)
    }

    @Test fun signOutAndFootersStay() {
        show(AccountLoad.Ready(hub(admin = false)))
        scrollTo("settings.rulesVersion")
        rule.onNodeWithTag("settings.rulesVersion").assertIsDisplayed()
    }

    @Test fun headerIsTheIphoneProfileCard() {
        show(AccountLoad.Ready(hub(admin = true)))
        // iOS: inline "Settings" in the bar; the navy header carries the name, the organisation and the role pill.
        rule.onNodeWithTag("settings.title").assertTextEquals("Settings")
        rule.onNodeWithTag("settings.name").assertTextEquals("Ada Admin")
        rule.onNodeWithTag("settings.organisation").assertTextEquals("Acme Build")
        rule.onNodeWithTag("settings.role", useUnmergedTree = true).assertIsDisplayed()
    }

    /** iOS `PPNavyPageTitle`: a long name grows smaller, down to 60 %, before it is cut. */
    @Test fun aLongNameShrinksToFitItsLine() {
        val header = SettingsHeaderText("Christopher Williams", "Acme Build", null, "CW")
        rule.setContent {
            OnPhone(1f, dark = false, size = DpSize(360.dp, 740.dp)) {
                SettingsContent(
                    AccountLoad.Ready(hub(admin = false).copy(header = header)), ThemeChoice.System, "Rules 1.0.0",
                    onOpen = { _, _ -> }, onSignOut = {}, onBack = {},
                )
            }
        }
        rule.onNodeWithTag("settings.name").assertTextNotCut()
    }

    /** P43: the header shows `settingsHeaderText`'s answer as given; no badge, no pill (iOS `settingsHubRoleBadge` nil). */
    @Test fun headerShowsTheRulebookAnswerAndNoPillWithoutABadge() {
        val header = SettingsHeaderText("Jo.smith", "No organisation linked", null, "JO")
        show(AccountLoad.Ready(hub(admin = false).copy(header = header)))
        rule.onNodeWithTag("settings.name").assertTextEquals("Jo.smith")
        rule.onNodeWithTag("settings.organisation").assertTextEquals("No organisation linked")
        rule.onNodeWithTag("settings.role", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun companyWideCaptionNamesTheOrganisation() {
        show(AccountLoad.Ready(hub(admin = true)))
        scrollTo("settings.orgHubCaption")
        rule.onNodeWithTag("settings.orgHubCaption")
            .assertTextEquals("Tap to manage how Acme Build runs — affects everyone in your team.")
    }

    @Test fun footersAreVersionRulesAndDocumentCounts() {
        show(AccountLoad.Ready(hub(admin = false)))
        scrollTo("settings.jobDocumentCounts")
        rule.onNodeWithTag("settings.version").assertIsDisplayed()
        rule.onNodeWithTag("settings.rulesVersion").assertTextEquals("Rules 1.0.0")
        rule.onNodeWithTag("settings.jobDocumentCounts").assertTextEquals("Projects 2 · Small works 1")
    }

    @Test fun noRulesSaysSo() {
        show(AccountLoad.RulesUnavailable)
        rule.onNodeWithTag("settings.rulesUnavailable").assertIsDisplayed()
    }

    @Test fun appearanceOffersLightDarkAndSystem() {
        var selected by mutableStateOf(ThemeChoice.Light)
        val chosen = mutableListOf<ThemeChoice>()
        rule.setContent { AppearanceContent(selected = selected, onChoose = { chosen += it; selected = it }, onBack = {}) }
        // The checkmark is inside the row's selectable, which merges it: its tag is only in the unmerged tree.
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Light.ordinal}.checkmark", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Dark.ordinal}.checkmark", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Dark.ordinal}").assertIsEnabled().performClick()
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Dark.ordinal}.checkmark", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Light.ordinal}.checkmark", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.System.ordinal}").assertIsEnabled().performClick()
        assertEquals(listOf(ThemeChoice.Dark, ThemeChoice.System), chosen)
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.System.ordinal}").assertTextEquals("System")
        rule.onNodeWithTag("appearanceSettings.footer").assertTextEquals(
            "Light keeps the usual white screens. Dark uses black and white. Match system follows your phone appearance setting.",
        )
    }

    /**
     * Launch checklist 6.7: the Settings hub at the largest text, in dark mode, on a small phone and all together: Back,
     * the title and the person's name, the rows, and Sign out with its question can be reached and pressed.
     */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var backs = 0
        var signOuts = 0
        rule.showUnderEachCondition(content = {
            SettingsContent(
                AccountLoad.Ready(hub(admin = true)), ThemeChoice.System, "Rules 1.0.0",
                onOpen = { route, _ -> opened += route }, onSignOut = { signOuts++ }, onBack = { backs++ },
            )
        }) { condition ->
            rule.onNodeWithTag("settings.back").assertUsable().performClick()
            rule.onNodeWithTag("settings.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("settings.name").assertUsable()
            rule.textOf("settings.role").assertTextNotCut()
            scrollTo("settings.personFill")
            rule.onNodeWithTag("settings.personFill").assertUsable().performClick()
            if (condition.dark) rule.textOf("settings.personFill").assertStandsOutInDark()
            scrollTo("settings.building2Fill2")
            rule.onNodeWithTag("settings.building2Fill2").assertUsable().performClick()
            scrollTo("settings.signOut")
            rule.onNodeWithTag("settings.signOut").assertUsable().performClick()
            rule.textOf("settings.signOut").assertTextNotCut()
            rule.waitForSignOutQuestion("settings")
            rule.onNodeWithTag("settings.signOutConfirm").assertUsable().performClick()
        }
        val times = PhoneCondition.entries.size
        assertEquals(times, backs)
        assertEquals(times, signOuts)
        assertEquals(List(times) { listOf(Routes.MY_PROFILE, Routes.ORGANISATION_SETTINGS) }.flatten(), opened)
    }
}
