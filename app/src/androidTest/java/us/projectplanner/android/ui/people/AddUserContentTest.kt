package us.projectplanner.android.ui.people

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.data.AddUserContext
import us.projectplanner.android.data.AddUserData
import us.projectplanner.android.data.AddUserResult
import us.projectplanner.android.data.LeaveDefaults
import us.projectplanner.android.data.UnlinkedRecords
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.rulebook.DuplicateNameWords
import us.projectplanner.android.rulebook.GhostWords
import us.projectplanner.android.rulebook.LineManagerCandidate
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.rulebook.FormerPersonOffer
import us.projectplanner.android.rulebook.SameNamePerson
import us.projectplanner.android.rulebook.StaffTradeType
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * The Add user wizard (parity A57) for fixed states: each step, the ghost form, the duplicate-name warning and the
 * success page, and that every control stays whole and usable at the largest text, in dark mode and on a small phone.
 * The words and answers are canned stand-ins for the rulebook's; nothing here decides a rule.
 */
@RunWith(AndroidJUnit4::class)
class AddUserContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val context = AddUserContext(
        roster = emptyList(), claimedEmails = emptyList(), viewerIsAdmin = true, canManageOperatives = true, canCreateGhost = true,
        ghostAccountsEnabled = true,
        privatePay = false, canEnterTaxIds = true, canSetOperativePay = true, canSetOtherPay = true,
        leaveDefaults = LeaveDefaults(25.0, 1, 12, false), sensitiveMax = 20,
    )

    private val ghostWords = GhostWords(
        toggleLabel = "Ghost account", toggleHelp = "No app login; can be booked straight away.",
        explanation = "A ghost is a person with no login.", rateRequired = "A ghost needs a day or hourly rate.",
        lineManagerRequired = "Choose a line manager.", lineManagerInvalid = "Choose an active manager.", createRefused = "Only admins can add ghosts.",
    )

    private fun ui(
        form: AddUserForm,
        ghost: Boolean = false,
        canProceed: Boolean = true,
        online: Boolean = true,
        operativeOnly: Boolean = false,
        sameNameLines: List<String> = emptyList(),
        maySetPay: Boolean = true,
        invitesOn: Boolean = true,
        currency: String = "",
    ) = AddUserUi(
        form = form, context = context.copy(currencySymbol = currency), operativeOnly = operativeOnly, ghostToggleShown = true, ghostMode = ghost,
        visible = if (ghost) emptySet() else setOf("accountType", "email", "mobileNumber", "permissions", "taxIds"),
        ghostWords = ghostWords,
        duplicateWords = DuplicateNameWords("Someone has this name", "Check it is not the same person.", "Add anyway", "Cancel"),
        sameNameLines = sameNameLines,
        permissionRows = listOf(
            PermissionToggleRow("materials", "Materials", "Request materials for their jobs.", true, true, true, null),
            PermissionToggleRow("siteAudit", "Site audit", "Complete site audits.", true, true, false, null),
        ),
        summary = listOf(AccessChip("Materials", true), AccessChip("Site audit", false)),
        candidates = listOf(LineManagerCandidate("m1", "Mia Manager", "manager")),
        lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "No line manager", noLineManagerHelp = "For directors."),
        lineManagerLabel = "Mia Manager", mayChangeLineManager = true, lineManagerRequired = true, lineManagerMessage = null,
        maySetPay = maySetPay, rateRequired = false, rateRequiredMessage = "", allowanceTitle = "Annual leave allowance",
        allowanceDescription = "Turn off annual leave allowances using this toggle.", allowanceNote = "When off, this person can still book and see annual leave.",
        canProceed = canProceed, onlineOnlyMessage = "You're offline. This needs an internet connection.",
        disabledTitle = if (canProceed) null else "Fill in the required fields to continue", online = online,
        invitesOn = invitesOn,
        tradeTypes = listOf(StaffTradeType("Electrician", "Electrician"), StaffTradeType("Other", "Other")),
        tradeShown = true,
    )

    private val filled = AddUserForm(
        step = 2, level = AddUserData.OPERATIVE, firstName = "Olly", surname = "Operative", email = "olly@x.test", mobile = "07700 900123",
        lineManagerIds = listOf("m1"), operativeRate = "180", leaveDays = "25", seeded = true,
    )

    private class Recorder : AddUserActions by NoAddUserActions {
        val calls = mutableListOf<String>()
        override fun selectLevel(level: String) { calls += "level $level" }
        override fun setGhost(on: Boolean) { calls += "ghost $on" }
        override fun setToggle(field: String, on: Boolean) { calls += "toggle $field $on" }
        override fun next(from: Int) { calls += "next $from" }
        override fun back() { calls += "back" }
        override fun create(nameConfirmed: Boolean) { calls += "create $nameConfirmed" }
        override fun dismissSameName() { calls += "dismiss" }
        override fun sendEmailAgain() { calls += "send again" }
        override fun answerFormer(link: Boolean) { calls += "link $link" }
        override fun dismissFormer() { calls += "dismiss former" }
        override fun linkAgain() { calls += "link again" }
        val updates = mutableListOf<(AddUserForm) -> AddUserForm>()
        override fun update(change: (AddUserForm) -> AddUserForm) { updates += change }
    }

    @Test fun stepOneChoosesTheTypeAndTheGhostToggle() {
        val actions = Recorder()
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = 1))), actions, onClose = {}) }
        rule.onNodeWithTag("addUser.stepTracker").assertUsable()
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.ghostToggle"))
        rule.onNodeWithTag("addUser.ghostToggle").performClick()
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.accountType.manager"))
        rule.onNodeWithTag("addUser.accountType.manager").performClick()
        // The step stays drawn until the rules have answered: a second quick tap is on from the same step, never the next.
        repeat(2) { rule.onNodeWithTag("addUser.next").performClick() }
        assertEquals(listOf("ghost true", "level manager", "next 1", "next 1"), actions.calls)
    }

    /** The phone's Back closed the whole page from any step, with everything typed; it is the wizard's own Back, as on Book labour. */
    @Test fun thePhonesBackGoesBackAStep() {
        val actions = Recorder()
        var left = 0
        var form by mutableStateOf(filled.copy(step = 3))
        rule.setContent {
            // Where the app's own Back stands (`PageHost`).
            BackHandler { left++ }
            AddUserContent(PageState.Ready(ui(form)), actions, onClose = {})
        }
        rule.pressBack()
        assertEquals(listOf("back") to 0, actions.calls to left)
        // The first step has none before it, and a person being added is not stopped: the page closes, as Cancel.
        form = filled.copy(step = 1)
        rule.pressBack()
        form = filled.copy(step = 4, saving = true)
        rule.pressBack()
        assertEquals(listOf("back") to 2, actions.calls to left)
    }

    /** All steps are one list: Next at the foot of a long one opened the next part way down, past its title. */
    @Test fun eachStepOpensAtItsTop() {
        var form by mutableStateOf(filled)
        // Long enough that the place in the step before would hide the title.
        val rows = List(20) { PermissionToggleRow("module$it", "Module $it", "What it does.", true, true, true, null) }
        rule.setContent { AddUserContent(PageState.Ready(ui(form).copy(permissionRows = rows)), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performTouchInput { swipeUp(); swipeUp() }
        form = filled.copy(step = 3)
        rule.waitForIdle()
        rule.onNodeWithTag("addUser.stepTitle").assertIsDisplayed()
        rule.onNodeWithTag("addUser.stepTracker").assertIsDisplayed()
    }

    /** "What is a ghost account?" stays open when the phone is turned. */
    @Test fun theGhostExplanationStaysOpenOverATurn() {
        val tester = StateRestorationTester(rule)
        tester.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = 1))), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.ghostExplanation"))
        rule.onNodeWithTag("addUser.ghostExplanation").performClick()
        rule.onNodeWithText("A ghost is a person with no login.").assertExists()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("A ghost is a person with no login.").assertExists()
    }

    /** iOS `accountTypeCard` (AddUserView.swift:619–636): each type's icon in its family's colours. */
    @Test fun eachTypeHasItsFamilysIcon() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = 1))), NoAddUserActions, onClose = {}) }
        listOf("admin" to PPFamily.Plan, "manager" to PPFamily.People, "operative" to PPFamily.Trade).forEach { (type, family) ->
            rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.accountType.$type"))
            rule.assertFamilyTile("addUser.accountType.$type", family, 44.dp)
        }
    }

    @Test fun anOperativeOnlyAddShowsTheOperativeTypeOnly() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = 1), operativeOnly = true)), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.accountType.operative").assertUsable()
        rule.onNodeWithTag("addUser.accountType.admin").assertDoesNotExist()
        rule.onNodeWithTag("addUser.accountType.manager").assertDoesNotExist()
    }

    /** The page is worked out again after each letter and answers later: until then what was typed stays, and is what is kept. */
    @Test fun lettersTypedBeforeThePageAnswersAreKept() {
        val actions = Recorder()
        val form = filled.copy(firstName = "")
        rule.setContent { AddUserContent(PageState.Ready(ui(form)), actions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.enterFirstName"))
        rule.onNodeWithTag("addUser.enterFirstName").performTextInput("Jo")
        rule.onNodeWithTag("addUser.enterFirstName").performTextInput("anna")
        rule.waitForIdle()
        assertEquals("Joanna", actions.updates.last()(form).firstName)
    }

    @Test fun nextIsGreyedOutUntilTheRulebookIsSatisfied() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(firstName = ""), canProceed = false)), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.next").assertIsNotEnabled()
        rule.onNodeWithText("Fill in the required fields to continue").assertUsable()
    }

    @Test fun theGhostFormAsksForARateAndHasNoEmail() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(ghost = true, email = ""), ghost = true)), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.enterEmailAddress").assertDoesNotExist()
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.ghostPayBasis.hourly"))
        rule.onNodeWithTag("addUser.ghostPayBasis.hourly").assertUsable()
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.tradeType"))
        rule.onNodeWithTag("addUser.tradeType").assertUsable()
        rule.onNodeWithTag("addUser.tradeNote").assertUsable()
    }

    /** Day rate or Hourly rate, for somebody with an email too. */
    @Test fun anInvitationMayBeByTheHour() {
        val actions = Recorder()
        var form by mutableStateOf(filled)
        rule.setContent { AddUserContent(PageState.Ready(ui(form, currency = "£")), actions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.payBasis.hourly"))
        rule.onNodeWithTag("addUser.eG250").assertExists()
        rule.onNodeWithTag("addUser.payBasis.hourly").assertUsable().performClick()
        form = actions.updates.last()(form)
        rule.waitForIdle()
        rule.onNodeWithTag("addUser.eG250").assertDoesNotExist()
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.hourlyRate"))
        rule.onNodeWithTag("addUser.hourlyRate").performTextInput("30")
        rule.waitForIdle()
        form = actions.updates.last()(form)
        assertEquals(listOf("30", "180"), listOf(form.hourlyRate, form.operativeRate))
        form = form.copy(step = 4)
        rule.waitForIdle()
        rule.onNodeWithText("Hourly rate").assertExists()
        rule.onNodeWithText("Day rate").assertDoesNotExist()
    }

    /** Said on the first step already, so nobody fills in the whole form to be refused at the end. */
    @Test fun withoutASignalTheFirstStepSaysSo() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = 1), online = false)), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("offlinePolicy.onlineOnlyMessage").assertUsable()
        rule.onNodeWithTag("addUser.next").assertIsEnabled()
    }

    @Test fun reviewIsOnlineOnly() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = 4), online = false)), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("offlinePolicy.onlineOnlyMessage").assertUsable()
        rule.onNodeWithTag("addUser.next").assertIsNotEnabled()
    }

    @Test fun theDuplicateNameWarningAddsAnywayOrGoesBack() {
        val actions = Recorder()
        val person = SameNamePerson("u9", "Olly Operative", "other@x.test", false, "active")
        rule.setContent {
            AddUserContent(PageState.Ready(ui(filled.copy(step = 4, sameName = listOf(person)), sameNameLines = listOf("Olly Operative · other@x.test"))), actions, onClose = {})
        }
        rule.onNodeWithTag("addUser.duplicateName.message").assertUsable()
        rule.onNodeWithTag("addUser.duplicateName.confirm").performClick()
        assertEquals(listOf("create true"), actions.calls)
    }

    private val offer = FormerPersonOffer(
        listOf(JsonObject(emptyMap())), "This email belonged to a former person",
        "Jane Smith used this email before they were deleted. Link their old bookings, leave and history to this person?", "Link their old records", "Keep separate",
    )

    /** The iPhone's three buttons, one under the other: both answers can be read and pressed, and Cancel adds nobody. */
    @Test fun aFormerPersonsQuestionCanBeCancelledUnderEachCondition() {
        val actions = Recorder()
        rule.showUnderEachCondition(content = { AddUserContent(PageState.Ready(ui(filled.copy(step = 4, former = offer))), actions, onClose = {}) }) { condition ->
            actions.calls.clear()
            val buttons = listOf("separate" to "Keep separate", "link" to "Link their old records", "cancel" to "Cancel")
            for ((button, words) in buttons) {
                val tag = "addUser.formerPerson.$button"
                rule.onNodeWithTag(tag).assertUsable().performClick()
                rule.textOf(tag).assertTextEquals(words).assertTextNotCut()
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
            assertEquals(listOf("link false", "link true", "dismiss former"), actions.calls)
            val tops = buttons.map { rule.onNodeWithTag("addUser.formerPerson.${it.first}").getUnclippedBoundsInRoot().top }
            assertEquals("in the iPhone's order", tops.sorted(), tops)
            rule.onNodeWithTag("addUser.formerPerson.message").assertUsable()
        }
    }

    /** A deleted person had this email (§11, 1.59.0): the rulebook's question and both answers. */
    @Test fun aFormerPersonsEmailIsAskedAbout() {
        val actions = Recorder()
        var form by mutableStateOf(filled.copy(step = 4, former = offer))
        rule.setContent { AddUserContent(PageState.Ready(ui(form)), actions, onClose = {}) }
        rule.onNodeWithTag("addUser.formerPerson.message").assertUsable().assertTextEquals(offer.message)
        rule.onNodeWithText("Link their old records").assertIsDisplayed()
        rule.onNodeWithTag("addUser.formerPerson.link").performClick()
        rule.onNodeWithTag("addUser.formerPerson.separate").performClick()
        assertEquals(listOf("link true", "link false"), actions.calls)
        form = form.copy(former = null)
        rule.onNodeWithTag("addUser.formerPerson.message").assertDoesNotExist()
    }

    @Test fun oldRecordsThatWereNotLinkedAreSaidAndLinkedAgain() {
        val actions = Recorder()
        var form by mutableStateOf(filled.copy(step = 4, created = AddUserResult.Created(null, notLinked = UnlinkedRecords("n1", offer, "Their old records could not be linked — link them in Settings → Data health."))))
        rule.setContent { AddUserContent(PageState.Ready(ui(form)), actions, onClose = {}) }
        rule.onNodeWithTag("addUser.success.notLinked").assertUsable()
            .assertTextEquals("Their old records could not be linked — link them in Settings → Data health.")
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.success.linkAgain"))
        rule.onNodeWithTag("addUser.success.linkAgain").assertUsable().performClick()
        assertEquals(listOf("link again"), actions.calls)
        form = form.copy(linking = true)
        rule.onNodeWithTag("addUser.success.linkAgain").assertIsNotEnabled()
        form = form.copy(linking = false, created = AddUserResult.Created(null))
        rule.onNodeWithTag("addUser.success.notLinked").assertDoesNotExist()
        rule.onNodeWithTag("addUser.success.linkAgain").assertDoesNotExist()
    }

    @Test fun theSuccessPageSaysWhenTheEmailWasNotSent() {
        var closed = false
        rule.setContent {
            AddUserContent(PageState.Ready(ui(filled.copy(step = 4, created = AddUserResult.Created("The email service did not answer")))), NoAddUserActions, onClose = { closed = true })
        }
        rule.onNodeWithTag("addUser.success.emailNotSent").assertUsable().assertTextEquals(
            "The invitation was created, but the email to olly@x.test was not sent: The email service did not answer. Use Resend on their profile in Manage Users.",
        )
        rule.onNodeWithTag("addUser.success.sendAgain").assertDoesNotExist()
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.done"))
        rule.onNodeWithTag("addUser.done").performClick()
        assertEquals(true, closed)
    }

    @Test fun aSetupEmailThatDidNotGoIsSentAgainFromTheSuccessPage() {
        val failed = AddUserResult.Created("no connection", unsent = UnsentInvite("org1", "mia@x.test", "inv1", "a1"))
        var form by mutableStateOf(filled.copy(step = 4, created = failed))
        val actions = Recorder()
        rule.setContent { AddUserContent(PageState.Ready(ui(form)), actions, onClose = {}) }
        rule.onNodeWithTag("addUser.success.sendAgain").assertUsable().performClick()
        assertEquals(listOf("send again"), actions.calls)
        form = form.copy(resending = true)
        rule.onNodeWithTag("addUser.success.sendAgain").assertIsNotEnabled()
        form = form.copy(resending = false, created = AddUserResult.Created(null))
        rule.onNodeWithTag("addUser.success.sendAgain").assertDoesNotExist()
        rule.onNodeWithTag("addUser.success.emailNotSent").assertDoesNotExist()
    }

    /** iOS `reviewRow("Trade")` (known issue #151): where the picker showed, a ghost's empty one included. */
    @Test fun reviewNamesTheTrade() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = 4)).copy(tradeReview = "Roofer")), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasText("Roofer"))
        rule.onNodeWithText("Trade").assertIsDisplayed()
    }

    /** iOS's gradient tiles (AddUserView.swift:194, :1056; StaffTradeTypeFormSection.swift:78), not pale squares. */
    @Test fun theGhostTheTradeAndTheLeaveSwitchHaveTheIphonesIcons() {
        var step by mutableStateOf(1)
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = step)).copy(tradeShown = true)), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.ghostToggle"))
        rule.assertFamilyTile("addUser.ghostToggle", PPFamily.Trade, 30.dp)
        rule.runOnIdle { step = 2 }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.tradeType"))
        rule.assertFamilyTile("addUser.tradeType", PPFamily.Trade, 32.dp)
        rule.runOnIdle { step = 3 }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.annualLeaveAllowance"))
        rule.assertFamilyTile("addUser.annualLeaveAllowance", PPFamily.Trade, 30.dp)
    }

    /** iOS `TradeTypeInventory.suggestions`: six at most, and a tap fills the box. */
    @Test fun typingAnOtherTradeOffersTheOnesThatMatch() {
        val actions = Recorder()
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(tradePreset = "Other", tradeCustom = "engin")).copy(tradeShown = true, tradeCustomShown = true)), actions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.tradeCustom.suggestions"))
        rule.onNodeWithTag("addUser.tradeCustom.suggestion.Gas Engineer").assertUsable().performClick()
        assertEquals("Gas Engineer", actions.updates.last()(filled).tradeCustom)
        rule.onNodeWithTag("addUser.tradeCustom.suggestion.Plumber").assertDoesNotExist()
    }

    /** The owner: nothing of one company is shown in another. What is typed in the box is offered again in that company only. */
    @Test fun aTradeTypedInOneCompanyIsNotOfferedInAnother() {
        val prefs = rule.activity.getSharedPreferences("trade_type_inventory", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        fun typing(trade: String, company: String) =
            ui(filled.copy(tradePreset = "Other", tradeCustom = trade)).copy(tradeShown = true, tradeCustomShown = true, organizationId = company)
        var shown by mutableStateOf<AddUserUi?>(typing("Thatching", "org1"))
        rule.setContent { shown?.let { AddUserContent(PageState.Ready(it), Recorder(), onClose = {}) } }
        fun toTheTrade() = rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.tradeNote"))
        toTheTrade()
        for ((company, offered) in listOf("org2" to false, "org1" to true)) {
            rule.runOnIdle { shown = null }
            rule.waitForIdle()
            shown = typing("that", company)
            toTheTrade()
            rule.onNodeWithTag("addUser.tradeCustom").assertExists()
            rule.onNodeWithTag("addUser.tradeCustom.suggestion.Thatching").run { if (offered) assertExists() else assertDoesNotExist() }
        }
        prefs.edit().clear().commit()
    }

    /** iOS `PPToggleRow`: the description opens on a tap, and a module locked on says "Included" in place of a switch. */
    @Test fun aLockedModuleSaysIncludedAndANameOpensItsDescription() {
        val actions = Recorder()
        val state = ui(filled.copy(step = 3)).let {
            it.copy(permissionRows = listOf(it.permissionRows[0], it.permissionRows[1].copy(editable = false, value = true)))
        }
        rule.setContent { AddUserContent(PageState.Ready(state), actions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.permission.siteAudit.included"))
        rule.onNodeWithTag("addUser.permission.siteAudit").assertDoesNotExist()
        rule.onNodeWithText("Request materials for their jobs.").assertDoesNotExist()
        rule.onNodeWithTag("addUser.permission.materials.text").performClick()
        rule.onNodeWithText("Request materials for their jobs.").assertIsDisplayed()
        rule.onNodeWithTag("addUser.permission.materials").performClick()
        assertEquals(listOf("toggle materials ${!state.permissionRows[0].value}"), actions.calls)
    }

    /** 1.188.0 (point 136): more days than a year has are refused under the box, before Next can be pressed. */
    @Test fun daysOfLeaveThatAreRefusedSayWhyUnderTheBox() {
        val words = "Enter a valid annual leave allowance (a positive number of days, up to 365)."
        var refused by mutableStateOf(true)
        rule.setContent {
            val state = ui(filled.copy(step = 3, leaveDays = if (refused) "400" else "0"), canProceed = !refused)
            AddUserContent(PageState.Ready(state.copy(leaveDaysError = words.takeIf { refused })), NoAddUserActions, onClose = {})
        }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.leaveDaysError"))
        rule.onNodeWithTag("addUser.leaveDaysError").performScrollTo().assertIsDisplayed().assertTextEquals(words)
        refused = false
        rule.onNodeWithTag("addUser.leaveDaysError").assertDoesNotExist()
    }

    /** iOS `stepReview`: an administrator has no Trade and no Annual leave row; the months are short. */
    @Test fun reviewShowsTheLeaveYearOnlyWhereTheIPhoneDoes() {
        var admin by mutableStateOf(false)
        rule.setContent {
            val state = ui(filled.copy(step = 4, level = if (admin) AddUserData.ADMIN else AddUserData.OPERATIVE, leaveStart = 4, leaveEnd = 3))
            AddUserContent(PageState.Ready(state.copy(leaveDaysReview = "25", tradeShown = !admin)), NoAddUserActions, onClose = {})
        }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasText("Apr → Mar"))
        rule.onNodeWithText("25 days / year").assertIsDisplayed()
        admin = true
        rule.onNodeWithText("25 days / year").assertDoesNotExist()
        rule.onNodeWithText("Apr → Mar").assertDoesNotExist()
    }

    @Test fun theHeaderNamesTheTradeOnceItIsChosen() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(tradePreset = "Electrician")).copy(tradeReview = "Electrician")), NoAddUserActions, onClose = {}) }
        rule.onNode(hasText("Electrician") and hasAnyAncestor(hasTestTag("addUser.headerChips"))).assertIsDisplayed()
    }

    @Test fun theRateIsHiddenFromAnAdderWhoMayNotSetPay() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled, maySetPay = false)), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.employmentType.paye").assertExists()
        rule.onNodeWithTag("addUser.eG250").assertDoesNotExist()
    }

    @Test fun theRateShowsTheOrganisationsCurrencySign() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled, currency = "€")), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.eG250"))
        rule.onNodeWithTag("addUser.eG250.currency").assertTextEquals("€")
        rule.onNodeWithText("£").assertDoesNotExist()
    }

    @Test fun aGhostsRateShowsTheOrganisationsCurrencySign() {
        rule.setContent {
            AddUserContent(PageState.Ready(ui(filled.copy(ghost = true, email = "", payBasis = AddUserForm.HOURLY), ghost = true, currency = "$")), NoAddUserActions, onClose = {})
        }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.ghostHourlyRate"))
        rule.onNodeWithTag("addUser.ghostHourlyRate.currency").assertTextEquals("$")
    }

    @Test fun noAnswerFromTheRulebookShowsNoSignRatherThanAGuess() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled)), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.eG250"))
        rule.onNodeWithTag("addUser.eG250").assertExists()
        rule.onNodeWithTag("addUser.eG250.currency").assertDoesNotExist()
        rule.onNodeWithText("£").assertDoesNotExist()
    }

    @Test fun withInvitesOffTheGhostToggleCannotBeTurnedOff() {
        val actions = Recorder()
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = 1, ghost = true), ghost = true, invitesOn = false)), actions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.ghostToggle"))
        rule.onNodeWithTag("addUser.ghostToggle").performClick()
        assertEquals(emptyList<String>(), actions.calls)
    }

    @Test fun theSuccessPageSaysWhatWasNotSaved() {
        rule.setContent {
            AddUserContent(PageState.Ready(ui(filled.copy(step = 4, ghost = true, created = AddUserResult.Created(null, "Pay was not saved")), ghost = true)), NoAddUserActions, onClose = {})
        }
        rule.onNodeWithTag("addUser.success.notSaved").assertUsable()
    }

    /** The first press stored them after all, and the name was changed before the second: the page names who was added. */
    @Test fun theSuccessPageNamesTheGhostThatWasStored() {
        rule.setContent {
            AddUserContent(PageState.Ready(ui(filled.copy(step = 4, ghost = true, created = AddUserResult.Created(null, "Check them.", savedAs = "Gus Goose")), ghost = true)), NoAddUserActions, onClose = {})
        }
        rule.onNodeWithTag("addUser.success.notSaved").assertTextEquals("Gus Goose was added. Check them.")
    }

    /** Launch checklist 6.7: one Add user step at the largest text, in dark mode, on a small phone and all together. */
    private fun stepStaysUsable(step: Int, tags: List<String>) {
        rule.showUnderEachCondition(content = {
            AddUserContent(PageState.Ready(ui(filled.copy(step = step))), NoAddUserActions, onClose = {})
        }) { condition ->
            rule.onNodeWithTag("addUser.cancel").assertUsable()
            tags.forEach { tag ->
                rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
            }
            // iOS `PPWizardBottomBar`: always there, wherever the page is scrolled to.
            listOf("addUser.back", "addUser.next").forEach { rule.onNodeWithTag(it).assertUsable() }
            if (condition.dark) {
                rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.stepTitle"))
                rule.textOf("addUser.stepTitle").assertStandsOutInDark()
            }
        }
    }

    /** Why a rate was refused, under its box. */
    @Test fun aRefusedRateIsReadUnderEachCondition() {
        val why = "Enter a day rate for this person before you send the invitation."
        rule.showUnderEachCondition(content = {
            AddUserContent(PageState.Ready(ui(filled.copy(rateFieldError = why))), NoAddUserActions, onClose = {})
        }) { condition ->
            rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.payRateRequired"))
            rule.onNodeWithTag("addUser.payRateRequired").assertUsable().assertTextEquals(why)
            rule.textOf("addUser.payRateRequired").assertTextNotCut()
            if (condition.dark) rule.textOf("addUser.payRateRequired").assertStandsOutInDark()
        }
    }

    /** The same under a ghost's two boxes, said while typing (`typedMoney`, 1.181.0, P778). */
    @Test fun aGhostsUnclearDayRateIsReadUnderEachCondition() = aGhostsUnclearRateIsRead(AddUserForm.DAY)

    @Test fun aGhostsUnclearHourlyRateIsReadUnderEachCondition() = aGhostsUnclearRateIsRead(AddUserForm.HOURLY)

    private fun aGhostsUnclearRateIsRead(basis: String) {
        val why = "Type the amount like 1250, 1,250 or 1,250.50."
        val form = filled.copy(ghost = true, email = "", payBasis = basis, operativeRate = "1,25", hourlyRate = "1,25")
        rule.showUnderEachCondition(content = {
            AddUserContent(PageState.Ready(ui(form, ghost = true, canProceed = false).copy(rateUnclear = why, disabledTitle = why)), NoAddUserActions, onClose = {})
        }) { condition ->
            rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.payRateRequired"))
            rule.onNodeWithTag("addUser.payRateRequired").assertUsable().assertTextEquals(why)
            rule.textOf("addUser.payRateRequired").assertTextNotCut()
            if (condition.dark) rule.textOf("addUser.payRateRequired").assertStandsOutInDark()
        }
    }

    /** iOS `wizardHeader`: a `Spacer` always parts the title from "Step 1 of 4". */
    @Test fun theTitleKeepsClearOfTheStepUnderEachCondition() = rule.showUnderEachCondition(content = {
        AddUserContent(PageState.Ready(ui(filled.copy(step = 1))), NoAddUserActions, onClose = {})
    }) {
        val title = rule.onNodeWithTag("addUser.title", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val step = rule.onNodeWithTag("addUser.stepOf", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("$title touches $step", step.left - title.right >= 8.dp)
    }

    @Test fun theTypeStepStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() =
        stepStaysUsable(1, listOf("addUser.ghostToggle", "addUser.accountType.admin", "addUser.accountType.operative"))

    @Test fun theDetailsStepStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() =
        stepStaysUsable(2, listOf("addUser.enterFirstName", "addUser.enterEmailAddress", "addUser.employmentType.paye", "addUser.eG250", "addUser.chevronRight"))

    @Test fun theAccessStepStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() =
        stepStaysUsable(3, listOf("addUser.permission.materials", "addUser.permission.siteAudit", "addUser.annualLeaveAllowance", "addUser.leaveStart", "addUser.carriesOver"))

    /** Known issue #1861: the pills said "From month" and "To month" and never which (iOS `accessibilityValue`). */
    @Test fun aScreenReaderHearsTheMonthsOfTheLeaveYear() {
        rule.setContent { AddUserContent(PageState.Ready(ui(filled.copy(step = 3, leaveStart = 4, leaveEnd = 3))), NoAddUserActions, onClose = {}) }
        rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.leaveStart"))
        rule.onNodeWithTag("addUser.leaveStart").assertContentDescriptionContains("From month").assert(hasStateDescription("Apr"))
        rule.onNodeWithTag("addUser.leaveEnd").assertContentDescriptionContains("To month").assert(hasStateDescription("Mar"))
    }

    @Test fun theReviewStepStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() =
        stepStaysUsable(4, listOf("addUser.reviewStats"))

    /** Android closed the app over the form: what is private is asked for again by name, and neither employment type stands chosen. */
    @Test fun whatWasNotKeptIsNamedOnEveryPhone() {
        val actions = Recorder()
        val state = ui(filled.copy(operativeRate = ""), canProceed = false)
            .copy(enterAgain = PrivateEntries(employmentType = true, payBasis = true, rate = true, vat = true, utr = true))
        rule.showUnderEachCondition(content = { AddUserContent(PageState.Ready(state), actions, onClose = {}) }) { condition ->
            rule.onNodeWithTag("addUser.page").performScrollToNode(hasTestTag("addUser.notKept"))
            rule.onNodeWithTag("addUser.notKept").assertTextContains("was not kept: Employment Type, Day or hourly, Rate, VAT number, UTR number. Everything else is still here.", substring = true)
            rule.textOf("addUser.notKept").assertTextNotCut()
            if (condition.dark) rule.textOf("addUser.notKept").assertStandsOutInDark()
            for (pill in listOf("employmentType.paye", "employmentType.self_employed", "payBasis.day", "payBasis.hourly")) {
                rule.onNodeWithTag("addUser.$pill").performScrollTo().assertIsNotSelected()
            }
            rule.onNodeWithTag("addUser.next").assertIsNotEnabled()
            actions.updates.clear()
            // The one the form starts on is a choice too.
            rule.onNodeWithTag("addUser.employmentType.self_employed").performScrollTo().performClick()
            assertEquals(PrivateEntries(employmentType = true), actions.updates.single()(AddUserForm()).entered)
        }
    }
}
