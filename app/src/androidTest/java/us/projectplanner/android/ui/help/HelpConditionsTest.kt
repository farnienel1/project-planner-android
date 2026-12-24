package us.projectplanner.android.ui.help

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsDrawnAt
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.legal.LegalPack
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * Parity A23 under the phone conditions (largest text, dark mode, small phone): Help's inline title and glass back, and
 * the topic sheet's bar (inline title and Done at UIKit's fixed 17, never growing with the text size), card, steps and
 * tips stay whole and usable.
 */
@RunWith(AndroidJUnit4::class)
class HelpConditionsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun helpStaysUsableUnderEachCondition() = rule.showUnderEachCondition(content = { HelpContent(onBack = {}, glassBack = true, onTopic = {}) }) { condition ->
        rule.onNodeWithTag("help.back").assertUsable()
        rule.onNodeWithTag("help.title").assertUsable().assertTextEquals("Help & support").assertTextNotCut()
        rule.assertTextsDrawnAt("help.title", 17.dp)
        if (condition.dark) rule.textOf("help.title").assertStandsOutInDark()
        rule.onNodeWithTag("help.page").performScrollToNode(hasTestTag("help.row.settings"))
        rule.onNodeWithTag("help.row.settings").assertUsable()
    }

    @Test fun theTopicSheetStaysUsableUnderEachCondition() = rule.showUnderEachCondition(content = {
        // The sheet's own colour (HelpTopicSheet's containerColor), as the sheet draws it.
        Surface(color = PPInk.Page) { HelpTopicContent(HelpTopic.SmallWorks, onDone = {}) }
    }) { condition ->
        rule.onNodeWithTag("categoryHelp.done").assertUsable()
        rule.onNodeWithTag("categoryHelp.title").assertUsable().assertTextEquals("Small Works")
        rule.assertTextsDrawnAt("categoryHelp.title", 17.dp)
        rule.assertTextsDrawnAt("categoryHelp.done", 17.dp)
        rule.textOf("categoryHelp.done").assertTextNotCut()
        if (condition.dark) {
            rule.textOf("categoryHelp.title").assertStandsOutInDark()
            rule.textOf("categoryHelp.done").assertStandsOutInDark()
        }
        rule.onNodeWithTag("categoryHelp.topic").assertUsable()
        rule.onNodeWithTag("categoryHelp.page").performScrollToNode(hasTestTag("categoryHelp.step.0"))
        rule.onNodeWithTag("categoryHelp.step.0").assertUsable()
        rule.onNodeWithTag("categoryHelp.page").performScrollToNode(hasTestTag("categoryHelp.tip.0"))
        rule.onNodeWithTag("categoryHelp.tip.0").assertUsable()
    }

    /** iOS `StepView`: the number in its fixed 24 circle, whole at every text size. */
    @Test fun aStepsNumberIsWholeInItsCircleUnderEachCondition() = rule.showUnderEachCondition(content = {
        Surface(color = PPInk.Page) { HelpTopicContent(HelpTopic.Projects, onDone = {}) }
    }) {
        rule.onNodeWithTag("categoryHelp.page").performScrollToNode(hasTestTag("categoryHelp.step.0"))
        rule.onNodeWithText("1", useUnmergedTree = true).assertTextNotCut()
    }

    @Test fun privacyAndTermsStaysUsableUnderEachCondition() {
        val pack = LegalPack.load(InstrumentationRegistry.getInstrumentation().targetContext)
        rule.showUnderEachCondition(content = { PrivacyTermsScreen(pack, onBack = {}) }) { condition ->
            rule.onNodeWithTag("privacyPolicy.back").assertUsable()
            rule.onNodeWithTag("privacyPolicy.title").assertUsable().assertTextEquals("Privacy & terms").assertTextNotCut()
            if (condition.dark) rule.textOf("privacyPolicy.title").assertStandsOutInDark()
            rule.onNodeWithTag("privacyPolicy.contentSheet").assertExists()
            rule.onNodeWithTag("privacyPolicy.page").performScrollToNode(hasTestTag("privacyPolicy.disclaimer"))
            rule.onNodeWithTag("privacyPolicy.disclaimer").assertUsable()
        }
    }
}
