package us.projectplanner.android.ui.help

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.legal.LegalPack

/** Help (iOS `HelpView`, `CategoryHelpView`) and Privacy & terms (iOS `PrivacyPolicyView`): the iPhone's sections and words. */
@RunWith(AndroidJUnit4::class)
class HelpContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun scrollTo(page: String, tag: String) = rule.onNodeWithTag(page).performScrollToNode(hasTestTag(tag))

    @Test fun helpShowsIntroSevenTopicsAndTheFaq() {
        val opened = mutableListOf<HelpTopic>()
        rule.setContent { HelpScreen(onBack = {}, onTopic = { opened += it }) }
        rule.onNodeWithTag("help.intro").assertIsDisplayed()
        HelpTopic.entries.forEach { topic -> scrollTo("help.page", "help.row.${topic.id}") }
        rule.onNodeWithTag("help.row.bookings").performClick()
        assertEquals(listOf(HelpTopic.Bookings), opened)
        scrollTo("help.page", "help.faq.9")
        scrollTo("help.page", "help.faq.0")
        rule.onNodeWithTag("help.faq.0.answer", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("help.faq.0").performClick()
        rule.onNodeWithTag("help.faq.0.answer", useUnmergedTree = true).assertExists()
    }

    @Test fun searchFiltersTopicsByTitleOrDescription() {
        rule.setContent { HelpScreen(onBack = {}, onTopic = {}) }
        rule.onNodeWithTag("help.searchTopics").performTextInput("client information")
        rule.onNodeWithTag("help.row.clients").assertExists()
        rule.onNodeWithTag("help.row.projects").assertDoesNotExist()
        rule.onNodeWithTag("help.row.bookings").assertDoesNotExist()
    }

    @Test fun topicShowsItsCardStepsAndTips() {
        rule.setContent { HelpTopicScreen(HelpTopic.Clients, onBack = {}) }
        rule.onNodeWithTag("categoryHelp.title").assertTextEquals("Clients")
        rule.onNodeWithTag("categoryHelp.topic").assertIsDisplayed()
        scrollTo("categoryHelp.page", "categoryHelp.step.0")
        scrollTo("categoryHelp.page", "categoryHelp.tip.0")
    }

    @Test fun privacyAndTermsHasTheWebLinksDisclaimerAndEveryDocument() {
        val pack = LegalPack.load(InstrumentationRegistry.getInstrumentation().targetContext)
        rule.setContent { PrivacyTermsScreen(pack, onBack = {}) }
        rule.onNodeWithTag("legalWeb.privacy").assertTextEquals("Privacy on web")
        rule.onNodeWithTag("legalWeb.terms").assertTextEquals("Terms on web")
        rule.onNodeWithTag("legalWeb.processors").assertTextEquals("Processors on web")
        scrollTo("privacyPolicy.page", "privacyPolicy.disclaimer")
        pack.documents.forEach { scrollTo("privacyPolicy.page", "privacyPolicy.document.${it.id}") }
    }
}
