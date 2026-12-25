package us.projectplanner.android.ui.materials

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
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
import us.projectplanner.android.rulebook.ResendReviewCopy
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * The "Review materials" sheet (parity A49, iOS `MaterialsResendIncludeExcludeSheet`), drawn from fixed states. Its
 * words are the rulebook's in the app (`resendHeadline`, `resendSubheadline`, `MATERIAL_RESEND_REVIEW_COPY`, as
 * `MaterialSendReviewRulesTest` checks them on the real engine); here they are those answers, fixed.
 */
@RunWith(AndroidJUnit4::class)
class MaterialResendReviewContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val copy = ResendReviewCopy(
        title = "Review materials", alreadyQuotedTitle = "Already sent for quote", alreadyOrderedTitle = "Already ordered",
        newItemsTitle = "New items", excludeHint = "Tap the red \u00D7 to exclude an item from this send.", cancelLabel = "Cancel", continueLabel = "Continue",
    )
    private val review = ResendReviewUi(
        type = MaterialRequestType.Order,
        headline = "Some items have been quoted and some have been ordered",
        subheadline = "Choose which previously sent items to include in this order.",
        copy = copy,
        alreadyQuoted = listOf(ReviewLine("m3", "Cable tray", "4no lengths", "Sent for quote")),
        alreadyOrdered = listOf(ReviewLine("m2", "Back box", "10no", "Ordered")),
        fresh = listOf(ReviewLine("m1", "Pipe", "2no lengths", "Draft")),
    )

    private val toggled = mutableListOf<String>()
    private var cancels = 0
    private var continues = 0

    @Composable
    private fun Sheet(ui: ResendReviewUi) = Surface(color = PPInk.Page) {
        ResendReviewContent(ui, onToggle = { toggled += it }, onCancel = { cancels++ }, onContinue = { continues++ })
    }

    @Test fun theReviewShowsTheRulebooksWordsAndEachSection() {
        rule.setContent { Sheet(review) }
        rule.onNodeWithTag("materialsResendIncludeExclude.title").assertTextEquals("Review materials")
        rule.onNodeWithTag("materialsResendIncludeExclude.headline").assertTextEquals("Some items have been quoted and some have been ordered")
        rule.onNodeWithTag("materialsResendIncludeExclude.subheadline").assertTextEquals("Choose which previously sent items to include in this order.")
        rule.onNodeWithTag("materialsResendIncludeExclude.alreadyQuoted").assertExists()
        rule.onNodeWithTag("materialsResendIncludeExclude.alreadyOrdered").assertExists()
        rule.onNodeWithTag("materialsResendIncludeExclude.line.m2.status").assertTextEquals("Ordered")
        rule.onNodeWithTag("materialsResendIncludeExclude.line.m3.status").assertTextEquals("Sent for quote")
        // New items always go: no red × on them.
        rule.onNodeWithTag("materialsResendIncludeExclude.line.m1.toggle").assertDoesNotExist()
        rule.onNodeWithTag("materialsResendIncludeExclude.line.m2.toggle").assertContentDescriptionEquals("Exclude Back box").performClick()
        assertEquals(listOf("m2"), toggled)
        rule.onNodeWithTag("materialsResendIncludeExclude.continue").assertIsEnabled().performClick()
        rule.onNodeWithTag("materialsResendIncludeExclude.cancel").performClick()
        assertEquals(1, continues)
        assertEquals(1, cancels)
    }

    @Test fun aLineLeftOutOffersThePlusAndContinueNeedsOneLine() {
        var ui by mutableStateOf(review.copy(alreadyQuoted = emptyList(), fresh = emptyList(), headline = "Some items on this list have already been ordered"))
        rule.setContent { Sheet(ui) }
        rule.onNodeWithTag("materialsResendIncludeExclude.alreadyQuoted").assertDoesNotExist()
        rule.onNodeWithTag("materialsResendIncludeExclude.newItems").assertDoesNotExist()
        ui = ui.copy(excluded = setOf("m2"))
        rule.onNodeWithTag("materialsResendIncludeExclude.line.m2.toggle").assertContentDescriptionEquals("Include Back box")
        rule.onNodeWithTag("materialsResendIncludeExclude.continue").assertIsNotEnabled()
    }

    @Test fun theSendListOpensTheReviewSheet() {
        val list = SendListUi(
            jobNumber = "P-104", siteName = "Acme House", siteAddress = "",
            lines = listOf(SendListLineUi("m1", "Pipe", "2no lengths", "draft", "Draft", null)), wholesalers = emptyList(),
        )
        rule.setContent {
            MaterialSendListContent(
                PageState.Ready(list), SendListSelection(lineIds = setOf("m1")), needsRecipient = false,
                onBack = {}, onRetry = {}, onToggleLine = {}, onToggleContact = {}, onWhatsApp = {}, onDismissNeedsRecipient = {},
                email = SendEmailUi(review = review), actions = SendEmailActions(onReviewCancel = { cancels++ }),
            )
        }
        rule.onNodeWithTag("materialsResendIncludeExclude.sheet").assertExists()
        rule.onNodeWithTag("materialsResendIncludeExclude.cancel").performClick()
        assertEquals(1, cancels)
    }

    /** Launch checklist 6.7: at the largest text, in dark mode and on a small phone, the review can be read and used. */
    @Test fun theReviewStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { Sheet(review) }) { condition ->
            rule.onNodeWithTag("materialsResendIncludeExclude.cancel").assertUsable()
            rule.onNodeWithTag("materialsResendIncludeExclude.continue").assertUsable()
            rule.textOf("materialsResendIncludeExclude.title").assertTextNotCut()
            rule.onNodeWithTag("materialsResendIncludeExclude.headline").assertUsable().assertTextNotCut()
            if (condition.dark) rule.textOf("materialsResendIncludeExclude.headline").assertStandsOutInDark()
            rule.onNodeWithTag("materialsResendIncludeExclude.line.m2.toggle").performScrollTo().assertUsable()
            rule.onNodeWithTag("materialsResendIncludeExclude.line.m1.name").performScrollTo().assertUsable().assertTextNotCut()
        }
    }
}
