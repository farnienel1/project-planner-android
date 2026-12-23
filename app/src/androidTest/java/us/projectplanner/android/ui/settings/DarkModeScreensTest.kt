package us.projectplanner.android.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.SettingsHub
import us.projectplanner.android.rulebook.SettingsHeaderText
import us.projectplanner.android.ui.applock.AppPrivacyCover
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

/**
 * Dark mode (known issue #21, parity A20; iOS `DarkModeThemeTokenTests`): the page colour of a screen follows
 * Settings → Appearance, and switching redraws the open screen at once. Device only (RULEBOOK §15).
 */
@RunWith(AndroidJUnit4::class)
class DarkModeScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val lightPage = Color(0xFFF2F4F8)
    /** iOS `PPColor.page` in dark mode, `systemGroupedBackground` (owner ruling 16 Dec; was #0B1220). */
    private val darkPage = Color.Black

    @After fun backToDefault() {
        PPAppearance.choice = ThemeChoice.DEFAULT
        PPAppearance.systemDark = false
    }

    /** The colour of the screen's bottom-left pixel, below every row: the page colour. */
    private fun pageColour(tag: String): Color {
        val image = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
        return image[1, image.height - 2]
    }

    private fun showAppearance() = rule.setContent {
        ProjectPlannerTheme {
            AppearanceContent(selected = PPAppearance.choice, onChoose = { PPAppearance.choice = it }, onBack = {})
        }
    }

    @Test fun lightModeDrawsTheLightPage() {
        PPAppearance.choice = ThemeChoice.Light
        PPAppearance.systemDark = true
        showAppearance()
        assertEquals(lightPage, pageColour("appearanceSettings.page"))
    }

    @Test fun darkModeDrawsTheDarkPage() {
        PPAppearance.choice = ThemeChoice.Dark
        showAppearance()
        assertEquals(darkPage, pageColour("appearanceSettings.page"))
    }

    @Test fun systemFollowsThePhone() {
        PPAppearance.choice = ThemeChoice.System
        PPAppearance.systemDark = true
        showAppearance()
        assertEquals(darkPage, pageColour("appearanceSettings.page"))
        rule.runOnIdle { PPAppearance.systemDark = false }
        rule.waitForIdle()
        assertEquals(lightPage, pageColour("appearanceSettings.page"))
    }

    @Test fun choosingARowRedrawsTheOpenScreen() {
        PPAppearance.choice = ThemeChoice.Light
        showAppearance()
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Dark.ordinal}").performClick()
        rule.waitForIdle()
        assertEquals(darkPage, pageColour("appearanceSettings.page"))
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Light.ordinal}").performClick()
        rule.waitForIdle()
        assertEquals(lightPage, pageColour("appearanceSettings.page"))
    }

    /** A17 (#101): the Settings "Sign out" card is drawn in the card colour of the app's mode. */
    @Test fun theSignOutCardFollowsTheMode() {
        PPAppearance.choice = ThemeChoice.Dark
        val hub = SettingsHub(
            header = SettingsHeaderText("Ada Admin", "Acme Build", "Operative", "AA"), organizationName = "Acme Build",
            photoUrl = null, companyWide = false,
            payeBanner = null, dataHealth = false, projectDocuments = 2, smallWorksDocuments = 1,
        )
        rule.setContent {
            ProjectPlannerTheme {
                SettingsContent(AccountLoad.Ready(hub), PPAppearance.choice, null, onOpen = { _, _ -> }, onSignOut = {}, onBack = {})
            }
        }
        rule.onNodeWithTag("settings.page").performScrollToNode(hasTestTag("settings.signOut"))
        // The card's left edge at half height: inside the card, clear of the rounded corners and the label.
        fun cardColour(): Color = rule.onNodeWithTag("settings.signOut").captureToImage().toPixelMap().let { it[2, it.height / 2] }
        // iOS `PPColor.card` in dark mode, `secondarySystemGroupedBackground` (owner ruling 16 Dec; was #131C2E).
        assertEquals(Color(0xFF1C1C1E), cardColour())
        rule.runOnIdle { PPAppearance.choice = ThemeChoice.Light }
        rule.waitForIdle()
        assertEquals(Color.White, cardColour())
    }

    @Test fun thePrivacyCoverFollowsTheMode() {
        PPAppearance.choice = ThemeChoice.Dark
        rule.setContent { ProjectPlannerTheme { AppPrivacyCover() } }
        // iOS `ProjectWorksRevampColors.canvas` in dark mode (`ProjectSmallWorksRevampTokens.swift:14`), not the page's black.
        assertEquals(Color(0xFF12141A), pageColour("appLock.privacyCover"))
        assertEquals(darkPage, PPInk.Page)
    }
}
