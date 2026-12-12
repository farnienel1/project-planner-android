package us.projectplanner.android.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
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
    private val darkPage = Color(0xFF0B1220)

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

    @Test fun thePrivacyCoverFollowsTheMode() {
        PPAppearance.choice = ThemeChoice.Dark
        rule.setContent { ProjectPlannerTheme { AppPrivacyCover() } }
        assertEquals(darkPage, pageColour("appLock.privacyCover"))
        assertEquals(darkPage, PPInk.Page)
    }
}
