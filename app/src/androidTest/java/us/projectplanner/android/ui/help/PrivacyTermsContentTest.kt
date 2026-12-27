package us.projectplanner.android.ui.help

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.isRole
import us.projectplanner.android.ui.legal.LegalDocument
import us.projectplanner.android.ui.legal.LegalPack
import us.projectplanner.android.ui.legal.LegalSection
import us.projectplanner.android.ui.scrollIntoReach

/**
 * Privacy & terms (iOS `PrivacyPolicyView` with `isAcceptanceRequired` false) with a made-up legal pack: the summary,
 * the three web links (`CustomerLegalWebLinks`), the Toolbox Talks box and each document's text as
 * `LegalDocumentBody` lays it out. The real pack is web's words, carried as an asset; nothing here is a rule.
 */
@RunWith(AndroidJUnit4::class)
class PrivacyTermsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val disclaimer = "The Toolbox Talks provided within this app are general guidance only."

    private val pack = LegalPack(
        source = "test", entityName = "Example Ltd", tradingName = "Project Planner", version = "3.1", effectiveDate = "1 December 2026",
        documents = listOf(
            LegalDocument(
                id = "privacy", title = "Privacy notice", intro = "How we use your data.", acceptLabel = "Accept", acknowledgeOnly = true,
                sections = listOf(
                    LegalSection("1. Who we are", listOf("We run Project Planner.", "Contact us by email.")),
                    LegalSection("2. What we keep", listOf("Your bookings."), bullets = listOf("Name", "Email")),
                ),
            ),
            LegalDocument(
                id = "terms", title = "Customer terms", intro = "The agreement.", acceptLabel = "Accept", acknowledgeOnly = false,
                sections = listOf(LegalSection("Toolbox Talks", listOf(disclaimer))),
            ),
        ),
    )

    private val opened = mutableListOf<String>()
    private var backs = 0

    private fun show(largeFont: Boolean = false) = rule.setContent {
        val uri = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        CompositionLocalProvider(LocalUriHandler provides uri) {
            if (largeFont) SmallPhoneLargeFont { PrivacyTermsScreen(pack, onBack = { backs++ }) }
            else PrivacyTermsScreen(pack, onBack = { backs++ })
        }
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("privacyPolicy.page").performScrollToNode(hasTestTag(tag))

    @Test fun thePageShowsTheTitleAndThePacksSummary() {
        show()
        rule.onNodeWithTag("privacyPolicy.title").assertTextEquals("Privacy & terms")
        rule.onNodeWithText("Example Ltd · Project Planner · Version 3.1 · Effective 1 December 2026").assertIsDisplayed()
    }

    /** Each web link is a named button that opens its page (iOS `CustomerLegalWebLinks`). */
    @Test fun eachWebLinkIsANamedButtonThatOpensItsPage() {
        show()
        rule.onNodeWithTag("legalWeb.privacy").assert(isRole(Role.Button)).assertTextEquals("Privacy on web").performClick()
        rule.onNodeWithTag("legalWeb.terms").assert(isRole(Role.Button)).assertTextEquals("Terms on web").performClick()
        rule.onNodeWithTag("legalWeb.processors").assert(isRole(Role.Button)).assertTextEquals("Processors on web").performClick()
        assertEquals(
            listOf("https://www.projectplanner.us/in-app/privacy", "https://www.projectplanner.us/in-app/terms", "https://www.projectplanner.us/in-app/processors"),
            opened,
        )
    }

    @Test fun theToolboxTalksParagraphShowsInItsOwnBox() {
        show()
        scrollTo("privacyPolicy.disclaimer")
        rule.onNodeWithTag("privacyPolicy.disclaimer").assertTextEquals(disclaimer)
    }

    /**
     * `LegalDocumentBody`: each section's title on its own line over its paragraphs, then its bullets ("• "), sections a
     * blank line apart, as iOS `CustomerLegalPack.Document.body`.
     */
    @Test fun eachDocumentShowsItsTitleIntroAndBody() {
        show()
        scrollTo("privacyPolicy.document.privacy")
        rule.onNodeWithText("Privacy notice").assertIsDisplayed()
        rule.onNodeWithText("How we use your data.").assertIsDisplayed()
        val body = "1. Who we are\nWe run Project Planner.\n\nContact us by email.\n\n2. What we keep\nYour bookings.\n\n• Name\n• Email"
        rule.onNodeWithText(body, useUnmergedTree = true).assertIsDisplayed()
        scrollTo("privacyPolicy.document.terms")
        rule.onNodeWithText("Customer terms").assertIsDisplayed()
        rule.onNodeWithText("Toolbox Talks\n$disclaimer").assertIsDisplayed()
    }

    @Test fun backLeavesThePage() {
        show()
        rule.onNodeWithTag("privacyPolicy.back").performClick()
        assertEquals(1, backs)
    }

    /** At twice the font size on a small phone the links can still be reached and pressed, and the text wraps inside it. */
    @Test fun atTwiceTheFontSizeTheLinksCanStillBeReachedAndTheTextWraps() {
        show(largeFont = true)
        rule.onNodeWithTag("legalWeb.processors").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(listOf("https://www.projectplanner.us/in-app/processors"), opened)
        scrollTo("privacyPolicy.document.privacy")
        val card = rule.onNodeWithTag("privacyPolicy.document.privacy").getUnclippedBoundsInRoot()
        assertTrue("card right edge ${card.right}", card.right <= 360.dp)
    }
}
