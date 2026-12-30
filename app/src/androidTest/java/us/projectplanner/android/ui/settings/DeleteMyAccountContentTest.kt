package us.projectplanner.android.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.data.CompanyToDelete
import us.projectplanner.android.data.DeletionOutcome
import us.projectplanner.android.data.DeletionStart
import us.projectplanner.android.data.SuperAdminChange
import us.projectplanner.android.data.SuperAdminSuccessor
import us.projectplanner.android.rulebook.SuperAdminQuestion
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertIsSaidAsItAppears
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.people.SuperAdminChoosing
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition

/** Delete my account (A22) for fixed states: iOS `DeleteMyAccountView`'s fields, messages and button. */
@RunWith(AndroidJUnit4::class)
class DeleteMyAccountContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private fun text(id: Int) = rule.activity.getString(id)
    private val ready = DeleteAccountForm().withStart(DeletionStart.Delete)
    private val handover = "You are the super admin. Make another admin the super admin before you delete your account."

    private fun scrollTo(tag: String) = rule.onNodeWithTag("deleteMyAccount.page").performScrollToNode(hasTestTag(tag))

    @Test fun theConsequencesFieldsAndButton() {
        val typed = mutableListOf<String>()
        var pressed = 0
        rule.setContentWithoutKeyboard {
            DeleteMyAccountContent(ready, blocked = null, onBack = {}, actions = DeleteAccountActions(onConfirmation = { typed += it }, onDelete = { pressed++ }))
        }
        rule.onNodeWithText(text(R.string.delete_account_title)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.delete_account_consequence_1)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.delete_account_consequence_3)).assertIsDisplayed()
        scrollTo("deleteMyAccount.confirmation")
        rule.onNodeWithTag("deleteMyAccount.confirmation").performTextInput("DELETE")
        assertEquals(listOf("DELETE"), typed)
        scrollTo("deleteMyAccount.submit")
        rule.onNodeWithTag("deleteMyAccount.submit").assertIsEnabled().performClick()
        assertEquals(1, pressed)
    }

    @Test fun whileLoadingTheButtonWaits() {
        rule.setContent { DeleteMyAccountContent(DeleteAccountForm(), blocked = null, onBack = {}) }
        scrollTo("deleteMyAccount.submit")
        rule.onNodeWithTag("deleteMyAccount.submit").assertIsNotEnabled()
    }

    /** Opened offline: what the page waits for cannot come, and it says why the button is grey. */
    @Test fun openedOfflineNothingSpins() {
        var blocked by mutableStateOf<String?>("Connect to the internet to change this")
        rule.setContent { DeleteMyAccountContent(DeleteAccountForm(), blocked = blocked, onBack = {}) }
        scrollTo("deleteMyAccount.offline")
        rule.onNodeWithTag("deleteMyAccount.loading").assertDoesNotExist()
        rule.runOnIdle { blocked = null }
        scrollTo("deleteMyAccount.loading")
        rule.onNodeWithTag("deleteMyAccount.loading").assertIsDisplayed()
    }

    @Test fun offlineTheButtonIsGreyWithTheRulebooksMessage() {
        rule.setContent { DeleteMyAccountContent(ready, blocked = "Connect to the internet to change this", onBack = {}) }
        scrollTo("deleteMyAccount.submit")
        rule.onNodeWithTag("deleteMyAccount.offline").assertIsDisplayed()
        rule.onNodeWithTag("deleteMyAccount.submit").assertIsNotEnabled()
    }

    @Test fun aHandoverHidesTheButton() {
        rule.setContent { DeleteMyAccountContent(DeleteAccountForm().withStart(DeletionStart.Handover(handover)), blocked = null, onBack = {}) }
        scrollTo("deleteMyAccount.handoverRequired")
        rule.onNodeWithTag("deleteMyAccount.handoverRequired").assertIsDisplayed()
        rule.onNodeWithTag("deleteMyAccount.submit").assertDoesNotExist()
    }

    private val bea = SuperAdminSuccessor("b1", "Bea Boss", "bea@x.test")
    private val choosing = DeleteAccountForm().withStart(DeletionStart.Handover(handover, SuperAdminChange(listOf(bea, SuperAdminSuccessor("c1", "", "cal@x.test")), "You need another administrator first.", "The rulebook's line.")))

    /** `superAdminChangeQuestion` of Bea, which the page's data puts on each person ([SuperAdminSuccessor.question]). */
    private val beasQuestion = SuperAdminQuestion(
        "Change Super Admin?", "Bea Boss will become the Super Admin. You will stay an administrator. Other permission toggles stay as they are.", "Cancel", "Change Super Admin",
    )

    /** A Super Admin chooses the next one here: the same list and question as Edit user, then the button comes. */
    @Test fun theNextSuperAdminIsChosenHere() {
        var form by mutableStateOf(choosing)
        val calls = mutableListOf<String>()
        val actions = object : SuperAdminChoosing {
            override fun openSuperAdminPicker() { form = form.copy(passing = PassingOn(picking = true)) }
            override fun pickSuperAdmin(successor: SuperAdminSuccessor) { form = form.copy(passing = PassingOn(next = successor.copy(question = beasQuestion))) }
            override fun changeSuperAdmin() { calls += form.passing.next!!.id }
        }
        rule.setContent { DeleteMyAccountContent(form, blocked = null, onBack = {}, actions = DeleteAccountActions(superAdmin = actions)) }
        scrollTo("deleteMyAccount.changeSuperAdminRow")
        rule.onNodeWithTag("deleteMyAccount.changeSuperAdminRow").assertTextEquals("Change Super Admin", "The rulebook's line.").performClick()
        rule.onNodeWithTag("deleteMyAccount.superAdminPicker.person.c1").assertTextEquals("cal@x.test")
        rule.onNodeWithTag("deleteMyAccount.superAdminPicker.person.b1").assertTextEquals("Bea Boss", "bea@x.test").performClick()
        rule.onNodeWithTag("deleteMyAccount.changeSuperAdmin.message").assertTextEquals("Bea Boss will become the Super Admin. You will stay an administrator. Other permission toggles stay as they are.")
        rule.onNodeWithTag("deleteMyAccount.changeSuperAdmin").performClick()
        assertEquals(listOf("b1"), calls)

        rule.runOnIdle { form = choosing.copy(passing = PassingOn(busy = true)) }
        scrollTo("deleteMyAccount.changeSuperAdminRow")
        rule.onNodeWithTag("deleteMyAccount.changeSuperAdminRow").assertIsNotEnabled()
        rule.onNodeWithTag("deleteMyAccount.submit").assertDoesNotExist()

        rule.runOnIdle { form = choosing.withStart(DeletionStart.Delete).copy(passing = PassingOn(note = PassingOn.Note.PassedOn("Bea Boss", checked = true))) }
        scrollTo("deleteMyAccount.handoverNote")
        rule.onNodeWithTag("deleteMyAccount.handoverNote").assertTextEquals("Bea Boss is now the Super Admin. You can delete your account now.")
        rule.onNodeWithTag("deleteMyAccount.handoverRequired").assertDoesNotExist()
        rule.onNodeWithTag("deleteMyAccount.changeSuperAdminRow").assertDoesNotExist()
        scrollTo("deleteMyAccount.submit")
        rule.onNodeWithTag("deleteMyAccount.submit").assertIsEnabled()
    }

    /** 1.196.0: the members who can be made an administrator stand under their own words, and each has the question of its own. */
    @Test fun aMemberCanBeMadeTheNextSuperAdmin() {
        val question = SuperAdminQuestion("Change Super Admin?", "Mel Crew will become an administrator and the Super Admin.", "Cancel", "Change Super Admin")
        val mel = SuperAdminSuccessor("m1", "Mel Crew", "mel@x.test", question, makeAdmin = true)
        val words = "You need another administrator first."
        var form by mutableStateOf(DeleteAccountForm().withStart(DeletionStart.Handover(handover, SuperAdminChange(listOf(bea), words, "The rulebook's line.", listOf(mel)))))
        val passed = mutableListOf<SuperAdminSuccessor>()
        val actions = object : SuperAdminChoosing {
            override fun openSuperAdminPicker() { form = form.copy(passing = PassingOn(picking = true)) }
            override fun pickSuperAdmin(successor: SuperAdminSuccessor) { form = form.copy(passing = PassingOn(next = successor)) }
            override fun changeSuperAdmin() { passed += form.passing.next!! }
        }
        val picker = "deleteMyAccount.superAdminPicker"
        rule.setContent { DeleteMyAccountContent(form, blocked = null, onBack = {}, actions = DeleteAccountActions(superAdmin = actions)) }
        scrollTo("deleteMyAccount.changeSuperAdminRow")
        rule.onNodeWithTag("deleteMyAccount.changeSuperAdminRow").performClick()
        rule.onNodeWithText("MAKE ONE OF THESE ADMINS THE SUPER ADMIN").assertIsDisplayed()
        rule.onNodeWithTag("$picker.person.b1").assertIsDisplayed()
        rule.onNodeWithText("OR MAKE A MEMBER AN ADMIN AND THE SUPER ADMIN").assertIsDisplayed()
        rule.onNodeWithTag("$picker.person.m1").assertTextEquals("Mel Crew", "mel@x.test").performClick()
        rule.onNodeWithTag("deleteMyAccount.changeSuperAdmin.message").assertTextEquals(question.message)
        rule.onNodeWithTag("deleteMyAccount.changeSuperAdmin").performClick()
        rule.runOnIdle { assertEquals(listOf(mel), passed) }

        // No administrator: it says so, and the members are still there. Nobody at all: the sentence alone, as before.
        rule.runOnIdle { form = DeleteAccountForm().withStart(DeletionStart.Handover(handover, SuperAdminChange(emptyList(), words, "", listOf(mel)))).copy(passing = PassingOn(picking = true)) }
        rule.onNodeWithTag("$picker.empty").assertTextEquals(words)
        rule.onNodeWithTag("$picker.person.m1").assertIsDisplayed()
        rule.runOnIdle { form = DeleteAccountForm().withStart(DeletionStart.Handover(handover, SuperAdminChange(emptyList(), words, ""))).copy(passing = PassingOn(picking = true)) }
        rule.onNodeWithTag("$picker.empty").assertTextEquals(words)
        rule.onNodeWithText("OR MAKE A MEMBER AN ADMIN AND THE SUPER ADMIN").assertDoesNotExist()

        // Made an administrator, and no more than that: said beside the choices.
        fun administrator(known: Boolean, then: PassingOn.Note? = null) = PassingOn.Note.Administrator("Mel Crew", known, then)
        for ((note, said) in listOf(
            administrator(known = true) to "Mel Crew is now an administrator, but the Super Admin did not change.",
            administrator(known = true, PassingOn.Note.NotPassedOn("denied")) to "Mel Crew is now an administrator, but the Super Admin did not change. Failed to transfer ownership: denied",
            administrator(known = true, PassingOn.Note.Unconfirmed) to
                "Mel Crew is now an administrator. The connection dropped while this was being sent, so the Super Admin may already be changed. Check again before you delete your account.",
            administrator(known = false) to "The connection dropped while this was being sent, so Mel Crew may already be an administrator. The Super Admin did not change.",
        )) {
            rule.runOnIdle { form = form.copy(passing = PassingOn(note = note)) }
            scrollTo("deleteMyAccount.handoverNote")
            rule.onNodeWithTag("deleteMyAccount.handoverNote").assertTextEquals(said)
        }
        // Refused by the rulebook: nothing was changed, and it says so.
        rule.runOnIdle { form = form.copy(passing = PassingOn(note = PassingOn.Note.Refused)) }
        scrollTo("deleteMyAccount.handoverNote")
        rule.onNodeWithTag("deleteMyAccount.handoverNote").assertTextEquals("Could not change super admin. You are still the Super Admin.")
    }

    /** Another of their companies has to be handed over first: it is named, and nothing is chosen for it here. */
    @Test fun anotherCompanyToHandOverIsNamed() {
        var form by mutableStateOf(DeleteAccountForm("o1").withStart(DeletionStart.Delete).after(DeletionOutcome.Handover(handover, "o2", "Second Co")))
        rule.showUnderEachCondition(content = { DeleteMyAccountContent(form, blocked = null, onBack = {}) }) {
            scrollTo("deleteMyAccount.handoverElsewhere")
            rule.onNodeWithTag("deleteMyAccount.handoverElsewhere").assertIsDisplayed()
                .assertTextEquals("Open Second Co, then hand over super admin in Manage Users (Change Super Admin) before you delete your account.")
            rule.onNodeWithTag("deleteMyAccount.handoverNote").assertDoesNotExist()
            rule.onNodeWithTag("deleteMyAccount.changeSuperAdminRow").assertDoesNotExist()
            rule.onNodeWithTag("deleteMyAccount.submit").assertDoesNotExist()
        }
        rule.runOnIdle { form = DeleteAccountForm("o1").withStart(DeletionStart.Delete).after(DeletionOutcome.Handover(handover, "o2")) }
        scrollTo("deleteMyAccount.handoverElsewhere")
        rule.onNodeWithTag("deleteMyAccount.handoverElsewhere").assertTextEquals("Open that organisation, then hand over super admin in Manage Users (Change Super Admin) before you delete your account.")
    }

    @Test fun nobodyToTakeOverSaysSoAndOfflineItCannotBeOpened() {
        var form by mutableStateOf(DeleteAccountForm().withStart(DeletionStart.Handover(handover, SuperAdminChange(emptyList(), "You need another administrator first.", "The rulebook's line."))).copy(passing = PassingOn(picking = true)))
        var blocked by mutableStateOf<String?>(null)
        rule.setContent { DeleteMyAccountContent(form, blocked = blocked, onBack = {}) }
        rule.onNodeWithTag("deleteMyAccount.superAdminPicker.empty").assertTextEquals("You need another administrator first.")
        rule.runOnIdle { form = choosing; blocked = "Connect to the internet to change this" }
        scrollTo("deleteMyAccount.changeSuperAdminRow")
        rule.onNodeWithTag("deleteMyAccount.changeSuperAdminRow").assertIsNotEnabled()
    }

    /** The answer was lost and could not be looked up: no Delete, no second choice, only the look. */
    @Test fun aLostAnswerIsLookedUpBeforeAnythingElse() {
        var checks = 0
        rule.showUnderEachCondition(content = {
            DeleteMyAccountContent(
                choosing.copy(passing = PassingOn(unsure = true, note = PassingOn.Note.Unconfirmed)), blocked = null, onBack = {},
                actions = DeleteAccountActions(onCheckHandover = { checks++ }),
            )
        }) {
            scrollTo("deleteMyAccount.handoverNote")
            rule.onNodeWithTag("deleteMyAccount.handoverNote").assertTextEquals("The connection dropped while this was being sent, so the Super Admin may already be changed. Check again before you delete your account.")
            scrollTo("deleteMyAccount.checkHandover")
            rule.onNodeWithTag("deleteMyAccount.checkHandover").assertUsable().performClick()
            rule.onNodeWithTag("deleteMyAccount.changeSuperAdminRow").assertDoesNotExist()
            rule.onNodeWithTag("deleteMyAccount.submit").assertDoesNotExist()
        }
        assertEquals(PhoneCondition.entries.size, checks)
    }

    @Test fun choosingStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { DeleteMyAccountContent(choosing.copy(passing = PassingOn(note = PassingOn.Note.NotPassedOn("Refused."))), blocked = null, onBack = {}) }) {
            scrollTo("deleteMyAccount.handoverNote")
            rule.onNodeWithTag("deleteMyAccount.handoverNote").assertTextEquals("Failed to transfer ownership: Refused.")
            scrollTo("deleteMyAccount.changeSuperAdminRow")
            rule.onNodeWithTag("deleteMyAccount.changeSuperAdminRow").assertUsable()
        }
    }

    @Test fun theOnlyMemberTypesTheCompanyName() {
        val names = mutableListOf<Pair<String, String>>()
        val form = DeleteAccountForm().withStart(DeletionStart.WithCompany("Deleting your account also deletes the organisation.", CompanyToDelete("o1", "Acme Build")))
        rule.setContentWithoutKeyboard { DeleteMyAccountContent(form, blocked = null, onBack = {}, actions = DeleteAccountActions(onCompanyName = { id, t -> names += id to t })) }
        scrollTo("deleteMyAccount.deleteWithCompany")
        rule.onNodeWithTag("deleteMyAccount.deleteWithCompany").assertIsDisplayed()
        scrollTo("deleteMyAccount.companyName.o1")
        rule.onNodeWithText("Type the company name: Acme Build").assertIsDisplayed()
        rule.onNodeWithTag("deleteMyAccount.companyName.o1").performTextInput("Acme Build")
        assertEquals(listOf("o1" to "Acme Build"), names)
    }

    @Test fun noRulesMeansNoButton() {
        rule.setContent { DeleteMyAccountContent(DeleteAccountForm().withStart(DeletionStart.RulesUnavailable), blocked = null, onBack = {}) }
        scrollTo("deleteMyAccount.rulesUnavailable")
        rule.onNodeWithTag("deleteMyAccount.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText(text(R.string.engine_failed)).assertIsDisplayed()
        rule.onNodeWithTag("deleteMyAccount.submit").assertDoesNotExist()
    }

    /** Known issue #792: Try again under the words asks again; the answer takes them away and brings the button. */
    @Test fun theWordsGoOnceTryAgainIsAnswered() {
        var form by mutableStateOf(DeleteAccountForm().withStart(DeletionStart.RulesUnavailable))
        var asks = 0
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) { DeleteMyAccountContent(form, blocked = null, onBack = {}) }
        }
        scrollTo("deleteMyAccount.retry")
        rule.onNodeWithTag("deleteMyAccount.rulesUnavailable").assertExists()
        rule.onNodeWithTag("deleteMyAccount.retry").performClick()
        assertEquals(1, asks)
        rule.runOnIdle { form = form.withStart(DeletionStart.Delete) }
        rule.onNodeWithTag("deleteMyAccount.rulesUnavailable").assertDoesNotExist()
        scrollTo("deleteMyAccount.submit")
        rule.onNodeWithTag("deleteMyAccount.submit").assertIsEnabled()
    }

    @Test fun aRefusalIsRedUnderTheForm() {
        val form = ready.after(DeletionOutcome.Refused("That password was not accepted."))
        rule.setContent { DeleteMyAccountContent(form, blocked = null, onBack = {}) }
        scrollTo("deleteMyAccount.message")
        rule.onNodeWithText("That password was not accepted.").assertIsDisplayed()
    }

    /** Row 1881: "Deleting…" went back to the button, and why nothing was deleted stood there in silence for somebody who hears the page. */
    @Test fun talkBackSaysWhatDeleteCameTo() {
        var form by mutableStateOf(ready.after(DeletionOutcome.Refused("That password was not accepted.")))
        rule.setContent { DeleteMyAccountContent(form, blocked = null, onBack = {}) }
        scrollTo("deleteMyAccount.message")
        rule.onNodeWithTag("deleteMyAccount.message").assertIsSaidAsItAppears()
        rule.runOnIdle { form = ready.copy(passing = PassingOn(note = PassingOn.Note.PassedOn("Mia Manager", checked = true))) }
        scrollTo("deleteMyAccount.handoverNote")
        rule.onNodeWithTag("deleteMyAccount.handoverNote").assertIsSaidAsItAppears()
    }

    @Test fun whileDeletingTheButtonSaysSo() {
        rule.setContent { DeleteMyAccountContent(ready.copy(deleting = true), blocked = null, onBack = {}) }
        scrollTo("deleteMyAccount.submit")
        rule.onNodeWithText(text(R.string.delete_account_deleting)).assertIsDisplayed()
        rule.onNodeWithTag("deleteMyAccount.submit").assertIsNotEnabled()
    }

    /** On a gate (iOS `GateAccountActions`' sheet): "Close" in the bar, no back chevron; Settings keeps the chevron. */
    @Test fun onAGateCloseReplacesTheBackChevron() {
        var closed = 0
        rule.setContent { DeleteMyAccountContent(ready, blocked = null, onBack = { closed++ }, closeButton = true) }
        rule.onNodeWithTag("deleteMyAccount.back").assertDoesNotExist()
        // iOS `.cancellationAction`: Close at the start of the bar, the title centred on the page.
        val close = rule.onNodeWithTag("deleteMyAccount.close").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val title = rule.onNodeWithTag("deleteMyAccount.title").fetchSemanticsNode().boundsInRoot
        val page = rule.onNodeWithTag("deleteMyAccount.page").fetchSemanticsNode().boundsInRoot
        assertTrue(close.right <= title.left)
        assertTrue(kotlin.math.abs(title.center.x - page.center.x) < 2f)
        rule.onNodeWithTag("deleteMyAccount.close").performClick()
        assertEquals(1, closed)
    }

    @Test fun fromSettingsTheBackChevronStaysAndThereIsNoClose() {
        rule.setContent { DeleteMyAccountContent(ready, blocked = null, onBack = {}) }
        rule.onNodeWithTag("deleteMyAccount.back").assertIsDisplayed()
        rule.onNodeWithTag("deleteMyAccount.close").assertDoesNotExist()
    }

    @Test fun theFieldsAndTheButtonStayUsableUnderEachCondition() {
        var pressed = 0
        rule.showUnderEachCondition(content = {
            DeleteMyAccountContent(ready, blocked = null, onBack = {}, actions = DeleteAccountActions(onDelete = { pressed++ }))
        }) {
            scrollTo("deleteMyAccount.confirmation")
            rule.onNodeWithTag("deleteMyAccount.confirmation").assertUsable()
            scrollTo("deleteMyAccount.submit")
            rule.onNodeWithTag("deleteMyAccount.submit").assertUsable().performClick()
            rule.assertTextsNotCut("deleteMyAccount.submit")
        }
        assertEquals(PhoneCondition.entries.size, pressed)
    }
}
