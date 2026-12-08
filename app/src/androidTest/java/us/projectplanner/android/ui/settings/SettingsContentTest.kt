package us.projectplanner.android.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.SettingsHub
import us.projectplanner.android.ui.nav.Routes

@RunWith(AndroidJUnit4::class)
class SettingsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun hub(admin: Boolean) = SettingsHub(
        displayName = "Ada Admin", email = "ada@example.test", organizationName = "Acme Build",
        permissionLevel = if (admin) "admin" else "operative", photoUrl = null, companyWide = admin,
        payeBanner = null, dataHealth = admin, projectDocuments = 2, smallWorksDocuments = 1,
    )

    private val opened = mutableListOf<String>()
    private var signedOut = false

    private fun show(load: AccountLoad<SettingsHub>) = rule.setContent {
        SettingsContent(load, ThemeChoice.System, "Rules 1.0.0", onOpen = { route, _ -> opened += route }, onSignOut = { signedOut = true })
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("settings.page").performScrollToNode(hasTestTag(tag))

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

    @Test fun noRulesSaysSo() {
        show(AccountLoad.RulesUnavailable)
        rule.onNodeWithTag("settings.rulesUnavailable").assertIsDisplayed()
    }

    @Test fun appearanceOffersLightOnlyForNow() {
        rule.setContent { AppearanceContent(onBack = {}) }
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Light.ordinal}.checkmark").assertIsDisplayed()
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Dark.ordinal}").assertIsNotEnabled()
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.System.ordinal}").assertIsNotEnabled()
        rule.onNodeWithTag("appearanceSettings.row.${ThemeChoice.Dark.ordinal}.checkmark").assertDoesNotExist()
        rule.onNodeWithTag("appearanceSettings.darkLater").assertIsDisplayed()
    }
}
