package us.projectplanner.android.ui.help

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
        rule.setContent { HelpContent(onBack = {}, onTopic = { opened += it }) }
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

    /** The Managers page has no "+", as on the iPhone, so Help names Add user, in the menu, which both pages' readers have. */
    @Test fun helpDoesNotSendAnybodyToAPlusThatIsNotThere() {
        var topic by mutableStateOf(HelpTopic.Operatives)
        rule.setContent { key(topic) { HelpTopicContent(topic, onDone = {}) } }
        for (shown in listOf(HelpTopic.Operatives, HelpTopic.Managers)) {
            rule.runOnIdle { topic = shown }
            scrollTo("categoryHelp.page", "categoryHelp.step.2")
            rule.onNodeWithText("Tap Add user in the main menu, then fill in their details.").assertExists()
            rule.onNodeWithText("Tap the +", substring = true).assertDoesNotExist()
        }
    }

    /** Known issue #1302: the iPhone's launch words for the two lists, with none about how they are stored. */
    @Test fun helpSpeaksOfListsNotOfHowTheyAreStored() {
        var topic by mutableStateOf<HelpTopic?>(null)
        rule.setContent { topic?.let { HelpTopicContent(it, onDone = {}) } ?: HelpContent(onBack = {}, onTopic = {}) }
        for ((question, answer) in listOf(
            1 to "Projects and Small Works are separate lists. Small Works are typically smaller jobs that you want to track separately. Both work in the same way.",
            6 to "Job types are optional. When creating or editing a project/small works, select a job type from the dropdown, or leave it empty to show 'N/A'. " +
                "Changing job type does not move the item between Projects and Small Works - those are determined by which list it was created in.",
        )) {
            scrollTo("help.page", "help.faq.$question")
            rule.onNodeWithTag("help.faq.$question").performClick()
            rule.onNodeWithTag("help.faq.$question.answer", useUnmergedTree = true).assertTextEquals(answer)
        }
        rule.runOnIdle { topic = HelpTopic.SmallWorks }
        scrollTo("categoryHelp.page", "categoryHelp.step.1")
        rule.onNodeWithText("Tap the + button to create a new small works job. These are separate from regular projects and have their own list.").assertExists()
    }

    /** No app has a button that deletes a job, so Help does not say it is only Android that can't. */
    @Test fun helpDoesNotSayAnotherAppDeletesJobs() {
        rule.setContent { HelpContent(onBack = {}, onTopic = {}) }
        scrollTo("help.page", "help.faq.5")
        rule.onNodeWithTag("help.faq.5").performClick()
        scrollTo("help.page", "help.faq.5")
        rule.onNodeWithText("Projects and small works can't be deleted. For operatives,", substring = true).assertExists()
        rule.onNodeWithText("on Android", substring = true).assertDoesNotExist()
    }

    @Test fun searchFiltersTopicsByTitleOrDescription() {
        rule.setContent { HelpContent(onBack = {}, onTopic = {}) }
        rule.onNodeWithTag("help.searchTopics").performTextInput("client information")
        rule.onNodeWithTag("help.row.clients").assertExists()
        rule.onNodeWithTag("help.row.projects").assertDoesNotExist()
        rule.onNodeWithTag("help.row.bookings").assertDoesNotExist()
    }

    /** Known issue #1911: a word taken from the keyboard's suggestions ends in a space, and "Clients " found no topic at all. */
    @Test fun aWordFromTheKeyboardsSuggestionsFindsItsTopic() {
        rule.setContent { HelpContent(onBack = {}, onTopic = {}) }
        rule.onNodeWithTag("help.searchTopics").performTextInput("Clients ")
        rule.onNodeWithTag("help.row.clients").assertExists()
        rule.onNodeWithTag("help.row.projects").assertDoesNotExist()
    }

    @Test fun topicShowsItsCardStepsAndTips() {
        rule.setContent { HelpTopicContent(HelpTopic.Clients, onDone = {}) }
        rule.onNodeWithTag("categoryHelp.title").assertTextEquals("Clients")
        rule.onNodeWithTag("categoryHelp.done").assertTextEquals("Done")
        rule.onNodeWithTag("categoryHelp.topic").assertIsDisplayed()
        scrollTo("categoryHelp.page", "categoryHelp.step.0")
        scrollTo("categoryHelp.page", "categoryHelp.tip.0")
    }

    /** iOS `.sheet(item: $selectedCategory)`: a topic row opens the topic over Help; Done closes it, back on Help. */
    @Test fun aTopicOpensAsASheetThatDoneCloses() {
        rule.setContent { HelpScreen(onBack = {}) }
        rule.onNodeWithTag("categoryHelp.done").assertDoesNotExist()
        scrollTo("help.page", "help.row.bookings")
        rule.onNodeWithTag("help.row.bookings").performClick()
        rule.onNodeWithTag("categoryHelp.title").assertTextEquals("Bookings")
        rule.onNodeWithTag("categoryHelp.topic").assertIsDisplayed()
        rule.onNodeWithTag("categoryHelp.done").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("categoryHelp.done").assertDoesNotExist()
        rule.onNodeWithTag("help.page").assertIsDisplayed()
    }

    /** iOS `HelpView`: "Help & support" inline in the navy bar; the glass back circle only as the More-menu tab. */
    @Test fun helpHasTheInlineTitleAndTheGlassBackAsTheTab() {
        var back = 0
        rule.setContent { HelpScreen(onBack = { back++ }, glassBack = true) }
        rule.onNodeWithTag("help.title").assertTextEquals("Help & support")
        rule.onNodeWithTag("help.back").performClick()
        assertEquals(1, back)
    }

    @Test fun privacyAndTermsHasTheWebLinksDisclaimerAndEveryDocument() {
        val pack = LegalPack.load(InstrumentationRegistry.getInstrumentation().targetContext)
        rule.setContent { PrivacyTermsScreen(pack, onBack = {}) }
        // iOS `.ppContentSheet()`: the body on the rounded page-colour sheet under the navy title block.
        rule.onNodeWithTag("privacyPolicy.contentSheet").assertExists()
        rule.onNodeWithTag("legalWeb.privacy").assertTextEquals("Privacy on web")
        rule.onNodeWithTag("legalWeb.terms").assertTextEquals("Terms on web")
        rule.onNodeWithTag("legalWeb.processors").assertTextEquals("Processors on web")
        scrollTo("privacyPolicy.page", "privacyPolicy.disclaimer")
        pack.documents.forEach { scrollTo("privacyPolicy.page", "privacyPolicy.document.${it.id}") }
    }
}
