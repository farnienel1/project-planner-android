package us.projectplanner.android.ui.warnings

import androidx.activity.ComponentActivity
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.WarningDismissCopy
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.dates.pressBackInDialog
import us.projectplanner.android.ui.showUnderEachCondition

/** The Dismiss question (iOS `WarningDismissConfirmationSheet`), with the rulebook's words (node, packed script). */
@RunWith(AndroidJUnit4::class)
class WarningDismissSheetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val question = DismissQuestion(
        "Unbooked labour", "Unbooked labour on Tue 15 Dec 2026: Ada Booked, Bob Free. 2 people are not booked.",
        WarningDismissCopy(
            title = "Dismiss this warning?",
            body = "Are you sure you would like to dismiss this warning? Any warnings that are dismissed will not reappear again.",
            notice = "All admins will get a notification with who dismissed it and what was dismissed. It also appears in the notification centre on Home.",
            confirm = "Dismiss permanently", confirming = "Dismissing…", cancel = "Keep warning", button = "Dismiss",
            failed = "Could not dismiss this warning. Try again.",
        ),
    )
    private val failed = WarningsMessage(1, WarningsMessageKind.DISMISS_FAILED, question.copy.failed)
    private var confirmed = 0
    private var kept = 0

    private fun show(question: DismissQuestion) = rule.setContent { DismissQuestionContent(question, onConfirm = { confirmed++ }, onKeep = { kept++ }) }

    @Test fun itAsksWithTheRulebooksWordsAndTheWarningsOwn() {
        show(question)
        rule.onNodeWithTag("warningDismiss.title").assertTextEquals("Dismiss this warning?")
        rule.onNodeWithTag("warningDismiss.body").assertTextEquals(question.copy.body)
        rule.onNodeWithTag("warningDismiss.warning.title").assertTextEquals("Unbooked labour")
        rule.onNodeWithTag("warningDismiss.warning.detail").assertTextEquals(question.detail)
        rule.onNodeWithTag("warningDismiss.notice").assertTextEquals(question.copy.notice)
        rule.onNodeWithTag("warningDismiss.problem").assertDoesNotExist()
        rule.onNodeWithTag("warningDismiss.confirm").performScrollTo().assertTextEquals("Dismiss permanently").performClick()
        rule.onNodeWithTag("warningDismiss.keep").performScrollTo().assertTextEquals("Keep warning").performClick()
        assertEquals(1 to 1, confirmed to kept)
    }

    @Test fun whileItRunsBothButtonsWait() {
        show(question.copy(busy = true))
        rule.onNodeWithTag("warningDismiss.confirm").performScrollTo().assertTextEquals("Dismissing…").assertIsNotEnabled()
        rule.onNodeWithTag("warningDismiss.keep").performScrollTo().assertIsNotEnabled()
    }

    @Test fun aFailureIsSaidAndCanBeTriedAgain() {
        show(question.copy(problem = failed))
        rule.onNodeWithTag("warningDismiss.problem").performScrollTo().assertTextEquals("Could not dismiss this warning. Try again.")
        rule.onNodeWithTag("warningDismiss.confirm").performScrollTo().assertIsEnabled()
    }

    /** The sheet itself, as Warnings opens it: each button reaches its own action. */
    @Test fun theSheetsButtonsDismissAndKeep() {
        rule.setContent { DismissQuestionSheet(question, onConfirm = { confirmed++ }, onKeep = { kept++ }) }
        rule.onNodeWithTag("warningDismiss.confirm").performScrollTo().performClick()
        assertEquals(1 to 0, confirmed to kept)
        rule.onNodeWithTag("warningDismiss.keep").performScrollTo().performClick()
        assertEquals(1 to 1, confirmed to kept)
    }

    /** Back keeps the warning, but not while the dismissal runs: the question waits for its answer. */
    @Test fun backKeepsTheWarningButNotWhileItRuns() {
        val shown = mutableStateOf(question.copy(busy = true))
        rule.setContent { DismissQuestionSheet(shown.value, onConfirm = { confirmed++ }, onKeep = { kept++ }) }
        rule.onNodeWithTag("warningDismiss.title").assertExists()
        rule.pressBackInDialog()
        assertEquals(0, kept)
        rule.onNodeWithTag("warningDismiss.title").assertIsDisplayed()
        shown.value = question
        rule.waitForIdle()
        rule.pressBackInDialog()
        assertEquals(1, kept)
    }

    /** Never above the app lock: the question waits, and is there again after the unlock. */
    @Test fun theQuestionWaitsForTheAppLock() {
        val covering = mutableStateOf(true)
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) { DismissQuestionSheet(question, onConfirm = {}, onKeep = {}) }
        }
        rule.onNodeWithTag("warningDismiss.title").assertDoesNotExist()
        covering.value = false
        rule.waitForIdle()
        rule.onNodeWithTag("warningDismiss.title").assertExists()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun theQuestionStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            Surface(color = BottomSheetDefaults.ContainerColor) { DismissQuestionContent(question.copy(problem = failed), onConfirm = { confirmed++ }, onKeep = { kept++ }) }
        }) { condition ->
            rule.assertTextsNotCut("warningDismiss")
            if (condition.dark) {
                rule.onNodeWithTag("warningDismiss.body").performScrollTo().assertStandsOutInDark()
                rule.onNodeWithTag("warningDismiss.problem").performScrollTo().assertStandsOutInDark()
            }
            rule.onNodeWithTag("warningDismiss.confirm").performScrollTo().assertUsable().performClick()
            rule.onNodeWithTag("warningDismiss.keep").performScrollTo().assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size to PhoneCondition.entries.size, confirmed to kept)
    }
}
