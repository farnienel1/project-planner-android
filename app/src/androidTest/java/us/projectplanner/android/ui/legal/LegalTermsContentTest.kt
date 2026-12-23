package us.projectplanner.android.ui.legal

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.gates.waitForSignOutQuestion

/**
 * The customer terms page (iOS `PolicyAcceptanceView`) for fixed states, with a made-up two-document pack: no view
 * model and no Firestore. The pack is bundled with the app, so the page has no loading state of its own; the states
 * are: to accept, accepted, saving, a failed save, and the rules not loading (the save's "Couldn't load the rules").
 */
@RunWith(AndroidJUnit4::class)
class LegalTermsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val pack = LegalPack(
        source = "test",
        entityName = "Example Software Ltd",
        tradingName = "Project Planner",
        version = "2026-11",
        effectiveDate = "1 November 2026",
        documents = listOf(
            LegalDocument(
                id = "terms",
                title = "Customer terms of service",
                intro = "These terms govern your organisation's use of Project Planner.",
                acceptLabel = "I accept the terms of service",
                acknowledgeOnly = false,
                sections = listOf(LegalSection("1. Use", listOf("Use the service lawfully."), bullets = listOf("No sharing passwords"))),
            ),
            LegalDocument(
                id = "privacy",
                title = "Privacy notice",
                intro = "How we handle personal data.",
                acceptLabel = "I acknowledge the privacy notice",
                acknowledgeOnly = true,
                sections = listOf(
                    LegalSection(
                        "2. Toolbox Talks",
                        listOf("The Toolbox Talks provided within this app are general guidance only."),
                    ),
                ),
            ),
        ),
    )
    private val bothAccepted = setOf("terms", "privacy")

    private class Calls {
        val accepted = mutableListOf<String>()
        val authorised = mutableListOf<Boolean>()
        var welcomes = 0
        var dismissed = 0
        var signOuts = 0
        var deletes = 0
        var switches = 0
    }

    private fun show(ui: LegalTermsUi, isSuperAdmin: Boolean = false, withDelete: Boolean = false, largeFont: Boolean = false, withSwitch: Boolean = false): Calls {
        val calls = Calls()
        val actions = LegalTermsActions(
            onAccept = { calls.accepted += it },
            onAuthorised = { calls.authorised += it },
            onWelcome = { calls.welcomes++ },
            onDismissError = { calls.dismissed++ },
            onSignOut = { calls.signOuts++ },
            onDeleteAccount = if (withDelete) ({ calls.deletes++ }) else null,
            onSwitchOrganisation = if (withSwitch) ({ calls.switches++ }) else null,
        )
        rule.setContent {
            if (largeFont) {
                SmallPhoneLargeFont { LegalTermsContent(pack, "Acme Build", isSuperAdmin, ui, actions) }
            } else {
                LegalTermsContent(pack, "Acme Build", isSuperAdmin, ui, actions)
            }
        }
        return calls
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("policyAcceptance.page").performScrollToNode(hasTestTag(tag))

    @Test fun thePageShowsTheTitlesThePackAndEachDocument() {
        show(LegalTermsUi(userId = "u1"))
        rule.onNodeWithTag("policyAcceptance.title").assertIsDisplayed().assertTextContains("Customer terms")
        rule.onNodeWithText("Welcome — please review the customer terms").assertIsDisplayed()
        rule.onNodeWithText("Before you enter Acme Build", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Example Software Ltd · Project Planner · Version 2026-11 · Effective 1 November 2026").assertIsDisplayed()
        rule.onNodeWithTag("legalWeb.privacy").assertIsDisplayed().assert(hasRole(Role.Button))
        rule.onNodeWithTag("legalWeb.terms").assert(hasRole(Role.Button))
        rule.onNodeWithTag("legalWeb.processors").assert(hasRole(Role.Button))
        scrollTo("policyAcceptance.disclaimer")
        rule.onNodeWithTag("policyAcceptance.disclaimer").assertIsDisplayed()
            .assertTextContains("The Toolbox Talks provided within this app", substring = true)
        scrollTo("legalDocumentCard.card.terms")
        rule.onNodeWithText("Customer terms of service").assertIsDisplayed()
        rule.onNodeWithText("Agreement").assertIsDisplayed()
        scrollTo("legalDocumentCard.card.privacy")
        rule.onNodeWithText("Privacy notice").assertIsDisplayed()
        rule.onNodeWithText("Acknowledgement").assertIsDisplayed()
    }

    @Test fun eachDocumentsButtonAcceptsThatDocument() {
        val calls = show(LegalTermsUi(userId = "u1"))
        scrollTo("legalDocumentCard.terms")
        rule.onNodeWithTag("legalDocumentCard.terms").assert(hasRole(Role.Button))
            .assertTextContains("I accept the terms of service").performClick()
        scrollTo("legalDocumentCard.privacy")
        rule.onNodeWithTag("legalDocumentCard.privacy").performClick()
        assertEquals(listOf("terms", "privacy"), calls.accepted)
    }

    @Test fun welcomeStaysOffUntilEveryDocumentIsAccepted() {
        val calls = show(LegalTermsUi(userId = "u1", accepted = setOf("terms")))
        scrollTo("legalDocumentCard.accepted.terms")
        // A plain row (not merged): its words are on its child.
        rule.onNodeWithTag("legalDocumentCard.accepted.terms").assertIsDisplayed().assert(hasAnyDescendant(hasText("Accepted")))
        scrollTo("policyAcceptance.saving")
        rule.onNodeWithTag("policyAcceptance.saving").assertIsNotEnabled().assertTextContains("Welcome to Project Planner").performClick()
        assertEquals(0, calls.welcomes)
    }

    @Test fun withEveryDocumentAcceptedWelcomeSaves() {
        val calls = show(LegalTermsUi(userId = "u1", accepted = bothAccepted))
        scrollTo("legalDocumentCard.accepted.privacy")
        rule.onNodeWithTag("legalDocumentCard.accepted.privacy").assertIsDisplayed()
        scrollTo("policyAcceptance.saving")
        rule.onNodeWithTag("policyAcceptance.saving").assertIsEnabled().assert(hasRole(Role.Button)).performClick()
        assertEquals(1, calls.welcomes)
    }

    @Test fun aSuperAdminAlsoTicksTheAuthoritySwitch() {
        val calls = show(LegalTermsUi(userId = "u1", accepted = bothAccepted), isSuperAdmin = true)
        scrollTo("policyAcceptance.saving")
        rule.onNodeWithTag("policyAcceptance.saving").assertIsNotEnabled()
        scrollTo("policyAcceptance.iConfirmThatIAmAuthorised")
        // iOS `Toggle(isOn:) { Text("I confirm…") }`: one switch, named by its sentence, so TalkBack reads what it is.
        rule.onNodeWithTag("policyAcceptance.iConfirmThatIAmAuthorised")
            .assert(hasRole(Role.Switch))
            .assertIsOff()
            .assertTextContains("I confirm that I am authorised to accept these terms", substring = true)
            .performClick()
        assertEquals(listOf(true), calls.authorised)
    }

    @Test fun aSuperAdminWithTheSwitchOnCanSave() {
        val calls = show(LegalTermsUi(userId = "u1", accepted = bothAccepted, authorisedToBind = true), isSuperAdmin = true)
        scrollTo("policyAcceptance.saving")
        rule.onNodeWithTag("policyAcceptance.saving").assertIsEnabled().performClick()
        assertEquals(1, calls.welcomes)
    }

    @Test fun someoneWhoIsNotASuperAdminHasNoAuthoritySwitch() {
        show(LegalTermsUi(userId = "u1", accepted = bothAccepted))
        rule.onNodeWithTag("policyAcceptance.iConfirmThatIAmAuthorised").assertDoesNotExist()
    }

    @Test fun whileSavingTheButtonSaysSoAndCantBePressedAgain() {
        val calls = show(LegalTermsUi(userId = "u1", accepted = bothAccepted, saving = true))
        rule.onNodeWithTag("policyAcceptance.savingToast").assertIsDisplayed().assert(hasAnyDescendant(hasText("Saving acceptance…")))
        scrollTo("policyAcceptance.saving")
        rule.onNodeWithTag("policyAcceptance.saving").assertIsNotEnabled().assertTextContains("Saving…").performClick()
        assertEquals(0, calls.welcomes)
    }

    @Test fun aFailedSaveShowsItsMessageAndOkDismissesIt() {
        val calls = show(LegalTermsUi(userId = "u1", accepted = bothAccepted, error = "The network connection was lost."))
        rule.onNodeWithText("Could not save acceptance").assertIsDisplayed()
        rule.onNodeWithText("The network connection was lost.").assertIsDisplayed()
        rule.onNodeWithTag("policyAcceptance.ok").assertIsDisplayed().performClick()
        assertEquals(1, calls.dismissed)
    }

    @Test fun whenTheRulesDontLoadTheSaveSaysSoAndNeverGuesses() {
        // LegalTermsViewModel's answer to LegalPackWriter.Result.RulesUnavailable.
        show(LegalTermsUi(userId = "u1", accepted = bothAccepted, error = "Couldn't load the rules — try again"))
        rule.onNodeWithText("Could not save acceptance").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("policyAcceptance.ok").assertIsDisplayed()
    }

    @Test fun signOutAsksFirstThenSignsOut() {
        val calls = show(LegalTermsUi(userId = "u1"))
        scrollTo("policyAcceptance.signOut")
        rule.onNodeWithTag("policyAcceptance.signOut").assertIsDisplayed().performClick()
        assertEquals(0, calls.signOuts)
        rule.waitForSignOutQuestion("policyAcceptance")
        rule.onNodeWithText("Are you sure you want to sign out?").assertIsDisplayed()
        rule.onNodeWithTag("policyAcceptance.signOutConfirm").performClick()
        assertEquals(1, calls.signOuts)
    }

    @Test fun deleteMyAccountIsOfferedOnlyWhenGiven() {
        val calls = show(LegalTermsUi(userId = "u1"), withDelete = true)
        scrollTo("policyAcceptance.deleteMyAccount")
        rule.onNodeWithTag("policyAcceptance.deleteMyAccount").assertIsDisplayed().assertTextContains("Delete my account").performClick()
        assertEquals(1, calls.deletes)
    }

    @Test fun deleteMyAccountIsHiddenWithoutIt() {
        show(LegalTermsUi(userId = "u1"))
        scrollTo("policyAcceptance.signOut")
        rule.onNodeWithTag("policyAcceptance.deleteMyAccount").assertDoesNotExist()
    }

    /** iOS `GateAccountActions(idPrefix: "policyAcceptance")`: Switch organisation above Sign Out, opening the switch page. */
    @Test fun switchOrganisationIsOfferedAboveSignOutAndOpensTheSwitch() {
        val calls = show(LegalTermsUi(userId = "u1"), withDelete = true, withSwitch = true)
        scrollTo("policyAcceptance.signOut")
        // The same item holds both: Switch organisation is drawn above Sign Out.
        val switchTop = rule.onNodeWithTag("policyAcceptance.switchOrganisation").assertTextContains("Switch organisation")
            .fetchSemanticsNode().boundsInRoot.top
        assertTrue(switchTop < rule.onNodeWithTag("policyAcceptance.signOut").fetchSemanticsNode().boundsInRoot.top)
        scrollTo("policyAcceptance.switchOrganisation")
        rule.onNodeWithTag("policyAcceptance.switchOrganisation").assertIsDisplayed()
        rule.onNodeWithTag("policyAcceptance.switchOrganisation").performClick()
        assertEquals(1, calls.switches)
        assertEquals(0, calls.signOuts)
    }

    @Test fun switchOrganisationIsHiddenWithoutIt() {
        show(LegalTermsUi(userId = "u1"))
        scrollTo("policyAcceptance.signOut")
        rule.onNodeWithTag("policyAcceptance.switchOrganisation").assertDoesNotExist()
    }

    @Test fun aDocumentsHeaderIsAButtonThatFoldsItsText() {
        show(LegalTermsUi(userId = "u1"))
        scrollTo("legalDocumentCard.header.terms")
        rule.onNodeWithText("These terms govern your organisation's use of Project Planner.").assertIsDisplayed()
        rule.onNodeWithTag("legalDocumentCard.header.terms").assert(hasRole(Role.Button))
            .assertTextContains("Customer terms of service").performClick()
        rule.onNodeWithText("These terms govern your organisation's use of Project Planner.").assertDoesNotExist()
        rule.onNodeWithTag("legalDocumentCard.header.terms").performClick()
        rule.onNodeWithText("These terms govern your organisation's use of Project Planner.").assertIsDisplayed()
    }

    @Test fun atTwiceTheFontSizeWelcomeAndSignOutCanStillBeReachedAndPressed() {
        val calls = show(LegalTermsUi(userId = "u1", accepted = bothAccepted, authorisedToBind = true), isSuperAdmin = true, largeFont = true)
        scrollTo("policyAcceptance.iConfirmThatIAmAuthorised")
        rule.onNodeWithTag("policyAcceptance.iConfirmThatIAmAuthorised").assertIsDisplayed()
        scrollTo("policyAcceptance.saving")
        rule.onNodeWithTag("policyAcceptance.saving").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(1, calls.welcomes)
        scrollTo("policyAcceptance.signOut")
        rule.onNodeWithTag("policyAcceptance.signOut").assertIsDisplayed()
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
