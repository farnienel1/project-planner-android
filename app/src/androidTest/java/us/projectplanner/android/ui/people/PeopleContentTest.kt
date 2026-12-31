package us.projectplanner.android.ui.people

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import org.junit.Before
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.rulebook.PeopleFilterField
import us.projectplanner.android.rulebook.PeopleFilterSheet
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsMatchIosLimit
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

@RunWith(AndroidJUnit4::class)
class PeopleContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val ollie = PersonRowUi("ollie", "Ollie Op", "OO", "", "", RosterSegment.Active, "Electrician", "07000 000000")
    private val gus = PersonRowUi("gus", "Gus Ghost", "GG", "", "No app login", RosterSegment.Active, null, null)
    private val counts = mapOf(RosterSegment.Active to 2, RosterSegment.Inactive to 0, RosterSegment.Pending to 1)

    private val segments = mutableListOf<RosterSegment>()
    private val tabs = mutableListOf<RoleTab>()
    private val opened = mutableListOf<String>()

    @Test fun theOperativesPageShowsTheRulebooksRows() {
        rule.setContent {
            RosterContent(PageState.Ready(RosterUi(counts, RosterSegment.Active, listOf(gus, ollie), listEmpty = false)), "operatives", {}, { segments += it }, { opened += it })
        }
        rule.onNodeWithText("Manage Operatives").assertIsDisplayed()
        rule.onNodeWithTag("operatives.stat.pending").assertIsDisplayed()
        rule.onNodeWithText("No app login").assertIsDisplayed()
        rule.onNodeWithTag("operatives.row.ollie").performClick()
        rule.onNodeWithTag("operatives.segment.pending").performClick()
        assertEquals(listOf("ollie"), opened)
        assertEquals(listOf(RosterSegment.Pending), segments)
    }

    /**
     * iOS `OperativeUserRowView` (OperativesView.swift:625–672): the name, the email and the ghost badge, a pill only for a
     * pending or inactive person, and no trade or phone; `ManagerUserRowView` has them and a pill for everybody.
     */
    @Test fun anOperativesRowHasNoTradePhoneOrActivePillAndAManagersRowHas() {
        val pat = ollie.copy(id = "pat", name = "Pat Pending", email = "pat@x.test", segment = RosterSegment.Pending)
        var kind by mutableStateOf("operatives")
        rule.setContent { RosterContent(PageState.Ready(RosterUi(counts, RosterSegment.Active, listOf(ollie, pat), listEmpty = false)), kind, {}, {}, {}) }
        rule.onNodeWithText("pat@x.test").assertIsDisplayed()
        rule.onNodeWithTag("operatives.row.pat.segment", useUnmergedTree = true).assertTextEquals("Pending")
        rule.onNodeWithTag("operatives.row.ollie.segment", useUnmergedTree = true).assertDoesNotExist()
        rule.onAllNodesWithText("Electrician", useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("07000 000000", useUnmergedTree = true).assertCountEquals(0)
        kind = "managers"
        rule.waitForIdle()
        rule.onNodeWithTag("managers.row.ollie.segment", useUnmergedTree = true).assertTextEquals("Active")
        rule.onAllNodesWithText("Electrician", useUnmergedTree = true).assertCountEquals(2)
        rule.onAllNodesWithText("07000 000000", useUnmergedTree = true).assertCountEquals(2)
    }

    /** iOS `user.isActive ? .people : .system` on both pages: purple, or grey for somebody not active. */
    @Test fun anAvatarIsPurpleAndGreyForSomebodyNotActive() {
        val off = ollie.copy(id = "off", isActive = false)
        var kind by mutableStateOf("operatives")
        rule.setContent { RosterContent(PageState.Ready(RosterUi(counts, RosterSegment.Active, listOf(ollie, off), listEmpty = false)), kind, {}, {}, {}) }
        fun top(tag: String): Color {
            val pixels = rule.onNodeWithTag(tag, useUnmergedTree = true).captureToImage().toPixelMap()
            return pixels[pixels.width / 2, pixels.height / 12]
        }
        listOf("operatives", "managers").forEach { page ->
            kind = page
            rule.waitForIdle()
            assertTrue("$page: not purple", top("$page.row.ollie.avatar").let { it.blue - it.green } > 0.3f)
            assertTrue("$page: not grey", top("$page.row.off.avatar").let { it.blue - it.green } in 0f..0.2f)
        }
    }

    @Test fun anEmptyManagersSegmentSaysSo() {
        rule.setContent {
            RosterContent(PageState.Ready(RosterUi(counts, RosterSegment.Inactive, emptyList(), listEmpty = false)), "managers", {}, {}, {})
        }
        rule.onNodeWithText("Managers").assertIsDisplayed()
        rule.onNodeWithText("No Inactive Managers").assertIsDisplayed()
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { RosterContent(PageState.RulesUnavailable, "managers", {}, {}, {}) }
        rule.onNodeWithTag("managers.rulesUnavailable").assertIsDisplayed()
    }

    private fun manage(admin: Boolean = true, rows: List<PersonRowUi> = listOf(gus, ollie)) = ManageUsersUi.Ready(
        admin = admin, tab = RoleTab.Operatives, segment = RosterSegment.Active, counts = counts, rows = rows,
        missingLineManager = if (admin) listOf(NoticePerson("mia", "Mia Manager")) else emptyList(), missingLevel = emptyList(), missingLevelMessage = "Has no user level",
    )

    @Test fun manageUsersShowsTabsCountsAndNotices() {
        rule.setContent { ManageUsersContent(PageState.Ready(manage()), {}, { tabs += it }, { segments += it }, { opened += it }) }
        rule.onNodeWithText("Manage Users").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.count").assertTextEquals("2")
        rule.onNodeWithTag("manageUsers.segment.pending.count", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("manageUsers.usersMissingLineManager").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.tab.admins").performClick()
        assertEquals(listOf(RoleTab.Admins), tabs)
        rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.ollie"))
        rule.onNodeWithTag("manageUsers.row.ollie").performClick()
        assertEquals(listOf("ollie"), opened)
    }

    /** iOS `ManageUserRowView`: "Verified" once somebody has set a password; a ghost's badge also stands where the email would. */
    @Test fun aRowSaysVerifiedPendingInviteOrInactive() {
        val rows = listOf(
            ollie.copy(passwordSet = true), ollie.copy(id = "new"), gus.copy(passwordSet = true),
            ollie.copy(id = "off", segment = RosterSegment.Inactive, passwordSet = true), ollie.copy(id = "pat", segment = RosterSegment.Pending),
        )
        rule.setContent { ManageUsersContent(PageState.Ready(manage(admin = false, rows = rows)), {}, {}, {}, {}) }
        fun badge(row: String, text: String, shown: Boolean) {
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.$row"))
            rule.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag("manageUsers.row.$row")), useUnmergedTree = true).assertCountEquals(if (shown) 1 else 0)
        }
        badge("ollie", "Verified", true)
        badge("new", "Verified", false)
        badge("gus", "Verified", false)
        rule.onNodeWithTag("manageUsers.row.gus.detail", useUnmergedTree = true).assertTextEquals("No app login")
        badge("off", "Inactive", true)
        badge("off", "Verified", false)
        badge("pat", "Pending invite", true)
    }

    /** As the website's list: the company's Super Admin is not called an administrator like the others. */
    @Test fun theSuperAdminsBadgeSaysSo() {
        val rows = listOf(ollie.copy(id = "sam", superAdmin = true), ollie.copy(id = "ada"))
        rule.setContent { ManageUsersContent(PageState.Ready(manage(rows = rows).copy(tab = RoleTab.Admins)), {}, {}, {}, {}) }
        for ((row, says) in listOf("sam" to "Super Admin", "ada" to "Administrator")) {
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.$row"))
            for (badge in listOf("Super Admin", "Administrator")) {
                rule.onAllNodes(hasText(badge) and hasAnyAncestor(hasTestTag("manageUsers.row.$row")), useUnmergedTree = true).assertCountEquals(if (badge == says) 1 else 0)
            }
        }
    }

    /**
     * iOS `keyActionButton`: the key only where it is offered, its own tap and not the row's; off offline or while one is sent.
     * One tap only asks (owner, 31 Dec 2026), in the iPhone's and the website's words.
     */
    @Test fun aRowsKeyAsksThenSendsTheResetEmailAndSaysWhatCameOfIt() {
        val touched = mutableListOf<String>()
        var sent = 0
        var reset by mutableStateOf(RowResetUi(offered = setOf("ollie")))
        var online by mutableStateOf(true)
        val rows = listOf(ollie.copy(email = "ollie@x.test", passwordSet = true), gus)
        rule.showUnderEachCondition(content = {
            ManageUsersContent(
                PageState.Ready(manage(admin = false, rows = rows)), {}, {}, {}, { opened += it },
                rowReset = RowResetBinding(
                    reset, online,
                    onKey = { row -> touched += "${row.id} ${row.email}"; reset = reset.copy(asking = RowResetAsk(row.id, row.email, row.name)) },
                    onYes = { sent++; reset = reset.copy(asking = null) }, onNo = { reset = reset.copy(asking = null) }, onSignUp = { error("not the envelope") },
                ) { reset = reset.copy(said = null) },
            )
        }) { _ ->
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.ollie"))
            rule.onNodeWithTag("manageUsers.row.ollie.reset").assertUsable().performClick()
            rule.onNodeWithText("Send a password reset email?").assertIsDisplayed()
            rule.onNodeWithTag("manageUsers.resetAsk").assertTextEquals("To ${rows[0].name} (ollie@x.test).")
            for (tag in listOf("manageUsers.resetAsk", "manageUsers.resetAskYes", "manageUsers.resetAskNo")) rule.assertTextsNotCut(tag)
            rule.onNodeWithTag("manageUsers.resetAskNo").assertUsable().performClick()
            rule.onNodeWithTag("manageUsers.resetAsk").assertDoesNotExist()
        }
        assertEquals(List(PhoneCondition.entries.size) { "ollie ollie@x.test" }, touched)
        assertEquals("Cancel sends nothing", 0, sent)
        rule.onNodeWithTag("manageUsers.row.ollie.reset").performClick()
        online = false
        rule.onNodeWithTag("manageUsers.resetAskYes").assertIsNotEnabled()
        online = true
        rule.onNodeWithTag("manageUsers.resetAskYes").assertTextEquals("Send email").performClick()
        assertEquals(1, sent)
        reset = reset.copy(asking = RowResetAsk("ollie", "ollie@x.test", ""))
        rule.onNodeWithTag("manageUsers.resetAsk").assertTextEquals("To ollie@x.test.")
        reset = reset.copy(asking = null)
        assertEquals("the tap is the key's, not the row's", emptyList<String>(), opened)
        rule.onNodeWithTag("manageUsers.row.gus.reset").assertDoesNotExist()
        reset = reset.copy(sending = "ollie")
        rule.onNodeWithTag("manageUsers.row.ollie.reset").assertIsNotEnabled()
        reset = reset.copy(sending = null, said = "Password reset email sent to ollie@x.test.")
        rule.onNodeWithTag("manageUsers.resetSaid").assertTextEquals("Password reset email sent to ollie@x.test.")
        rule.onNodeWithTag("manageUsers.resetSaidOk").performClick()
        rule.onNodeWithTag("manageUsers.resetSaid").assertDoesNotExist()
        online = false
        rule.onNodeWithTag("manageUsers.row.ollie.reset").assertIsNotEnabled()
    }

    /** iOS `signUpActionButton` (known issue #685): the envelope for somebody who has not set a password, never beside the key. */
    @Test fun aRowsEnvelopeSendsTheSignUpEmailAgain() {
        val sent = mutableListOf<String>()
        var emails by mutableStateOf(RowResetUi(offered = setOf("gus"), signUpOffered = setOf("ollie", "gus")))
        var online by mutableStateOf(true)
        val rows = listOf(ollie.copy(email = "ollie@x.test", passwordSet = false, segment = RosterSegment.Pending), gus)
        rule.showUnderEachCondition(content = {
            ManageUsersContent(
                PageState.Ready(manage(admin = false, rows = rows)), {}, {}, {}, { opened += it },
                rowReset = RowResetBinding(emails, online, { error("not the key") }, {}, {}, { row -> sent += "${row.id} ${row.email}" }) { emails = emails.copy(said = null) },
            )
        }) { _ ->
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.ollie"))
            rule.onNodeWithTag("manageUsers.row.ollie.resendSignUp").assertUsable().performClick()
            rule.onNodeWithTag("manageUsers.row.ollie.reset").assertDoesNotExist()
        }
        assertEquals(List(PhoneCondition.entries.size) { "ollie ollie@x.test" }, sent)
        assertEquals("the tap is the envelope's, not the row's", emptyList<String>(), opened)
        rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.gus"))
        rule.onNodeWithTag("manageUsers.row.gus.reset").assertExists()
        rule.onNodeWithTag("manageUsers.row.gus.resendSignUp").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.ollie"))
        rule.runOnIdle { emails = emails.copy(sending = "ollie") }
        rule.onNodeWithTag("manageUsers.row.ollie.resendSignUp").assertIsNotEnabled()
        rule.runOnIdle { emails = emails.copy(sending = null); online = false }
        rule.onNodeWithTag("manageUsers.row.ollie.resendSignUp").assertIsNotEnabled()
    }

    /** RULEBOOK §2: every Manage Users change is online only, said at the top of the list (iOS `offlinePolicy.onlineOnlyMessage`). */
    @Test fun offlineSaysSoAtTheTopOfTheList() {
        var message by mutableStateOf<String?>("You are offline. This needs a connection.")
        var asks = 0
        rule.showUnderEachCondition(content = {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) { ManageUsersContent(PageState.Ready(manage()), {}, {}, {}, {}, offlineMessage = message) }
        }) { condition ->
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("offlinePolicy.onlineOnlyMessage"))
            rule.assertTextsNotCut("offlinePolicy.onlineOnlyMessage")
            if (condition.dark) rule.textOf("offlinePolicy.onlineOnlyMessage").assertStandsOutInDark()
        }
        message = null
        rule.waitForIdle()
        rule.onNodeWithTag("offlinePolicy.onlineOnlyMessage").assertDoesNotExist()
        // The rules gave no words: the line says so, with its Try again (known issue #792).
        message = ""
        rule.waitForIdle()
        rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("offlinePolicy.onlineOnlyMessage"))
        rule.onNodeWithTag("offlinePolicy.onlineOnlyMessage").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("offlinePolicy.retry").performClick()
        assertEquals(1, asks)
    }

    /** iOS `emptyStateView`: "Add First User" for whoever may add, greyed out offline. */
    @Test fun anOrganisationWithNobodyOffersToAddTheFirstUser() {
        var added = 0
        var online by mutableStateOf(true)
        var mayAdd by mutableStateOf(true)
        rule.showUnderEachCondition(content = {
            ManageUsersContent(PageState.Ready(ManageUsersUi.NoUsers), {}, {}, {}, {}, onAdd = if (mayAdd) ({ added++ }) else null, addEnabled = online)
        }) { _ ->
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.addFirstUser"))
            rule.assertTextsNotCut("manageUsers.empty")
            rule.onNodeWithTag("manageUsers.addFirstUser").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, added)
        rule.onNodeWithText("Add your first user to get started").assertExists()
        online = false
        rule.onNodeWithTag("manageUsers.addFirstUser").assertIsNotEnabled()
        mayAdd = false
        rule.waitForIdle()
        rule.onNodeWithTag("manageUsers.addFirstUser").assertDoesNotExist()
    }

    // Parity A57: the ways into Add user (iOS `manageUsers.add`, disabled offline; `operatives.add`).
    @Test fun manageUsersAddOpensAddUserAndIsGreyedOutOffline() {
        var added = 0
        var online by mutableStateOf(true)
        rule.setContent { ManageUsersContent(PageState.Ready(manage()), {}, {}, {}, {}, onAdd = { added++ }, addEnabled = online) }
        rule.onNodeWithTag("manageUsers.add").performClick()
        assertEquals(1, added)
        online = false
        rule.onNodeWithTag("manageUsers.add").assertIsNotEnabled()
    }

    @Test fun manageOperativesModeHasNoAdd() {
        rule.setContent { ManageUsersContent(PageState.Ready(manage(admin = false)), {}, {}, {}, {}, onAdd = {}) }
        rule.onNodeWithTag("manageUsers.add").assertDoesNotExist()
    }

    @Test fun operativesHasAnAddButtonAndManagersDoesNot() {
        var added = 0
        var kind by mutableStateOf("operatives")
        rule.setContent { RosterContent(PageState.Ready(RosterUi(counts, RosterSegment.Active, listOf(gus, ollie), listEmpty = false)), kind, {}, {}, {}, onAdd = { added++ }) }
        rule.onNodeWithTag("operatives.add").performClick()
        assertEquals(1, added)
        kind = "managers"
        rule.onNodeWithTag("managers.add").assertDoesNotExist()
    }

    @Test fun manageOperativesModeHasNoRoleTabs() {
        rule.setContent { ManageUsersContent(PageState.Ready(manage(admin = false)), {}, {}, {}, {}) }
        rule.onNodeWithText("Manage Operatives").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.tab.admins").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.usersMissingLineManager").assertDoesNotExist()
    }

    // Parity A55: the partly saved user type notice (iOS `manageUsers.accountTypeOutOfSync`).
    private val syncMessage = "This person's user type was only partly saved. Press Save to finish it on every record."

    @Test fun aPartlySavedUserTypeIsListed() {
        val ui = manage().copy(accountTypeSync = AccountTypeSyncUi.Shown(syncMessage, listOf(NoticePerson("sam", "Sam Stale"), NoticePerson("una", "una@example.test"))))
        rule.setContent { ManageUsersContent(PageState.Ready(ui), {}, {}, {}, {}) }
        rule.onNodeWithTag("manageUsers.accountTypeOutOfSync").assertIsDisplayed()
        rule.onNodeWithText(syncMessage).assertIsDisplayed()
        rule.onNodeWithText("Sam Stale").assertIsDisplayed()
        rule.onNodeWithText("una@example.test").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.accountTypeOutOfSync.rulesUnavailable").assertDoesNotExist()
    }

    @Test fun noRulesForThePartlySavedNoticeSaysSo() {
        val ui = manage().copy(accountTypeSync = AccountTypeSyncUi.RulesUnavailable)
        rule.setContent { ManageUsersContent(PageState.Ready(ui), {}, {}, {}, {}) }
        rule.onNodeWithTag("manageUsers.accountTypeOutOfSync.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithText(syncMessage).assertDoesNotExist()
        // The rest of the page still shows.
        rule.onNodeWithTag("manageUsers.usersMissingLineManager").assertIsDisplayed()
    }

    @Test fun whileLoadingOrWithNobodyOutOfSyncThereIsNoNotice() {
        var sync by mutableStateOf<AccountTypeSyncUi>(AccountTypeSyncUi.Loading)
        rule.setContent { ManageUsersContent(PageState.Ready(manage().copy(accountTypeSync = sync)), {}, {}, {}, {}) }
        rule.onNodeWithTag("manageUsers.accountTypeOutOfSync").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.accountTypeOutOfSync.rulesUnavailable").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.usersMissingLineManager").assertIsDisplayed()
        sync = AccountTypeSyncUi.Hidden
        rule.waitForIdle()
        rule.onNodeWithTag("manageUsers.accountTypeOutOfSync").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.accountTypeOutOfSync.rulesUnavailable").assertDoesNotExist()
    }

    // Parity A55: the pay-rate notice (iOS `manageUsers.usersMissingPayRate`).
    private val payMessage = "Set a day rate or hourly rate — self-employed people are paid from it."

    @Test fun selfEmployedPeopleWithNoRateAreListed() {
        val ui = manage().copy(
            payRate = PayRateUi.Shown(payMessage, listOf(NoticePerson("sam", "Sam Self"), NoticePerson("una", "una@example.test"))),
            accountTypeSync = AccountTypeSyncUi.Shown(syncMessage, listOf(NoticePerson("stale", "Sam Stale"))),
        )
        rule.setContent { ManageUsersContent(PageState.Ready(ui), {}, {}, {}, {}) }
        rule.onNodeWithTag("manageUsers.usersMissingPayRate").assertIsDisplayed()
        rule.onNodeWithText("2 self-employed people need a pay rate").assertIsDisplayed()
        rule.onNodeWithText(payMessage).assertIsDisplayed()
        rule.onNodeWithText("Sam Self").assertIsDisplayed()
        rule.onNodeWithText("una@example.test").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.usersMissingPayRate.rulesUnavailable").assertDoesNotExist()
        // iOS order: line manager, pay rate, partly saved user type.
        val top = { tag: String -> rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top }
        assertTrue(top("manageUsers.usersMissingLineManager") < top("manageUsers.usersMissingPayRate"))
        assertTrue(top("manageUsers.usersMissingPayRate") < top("manageUsers.accountTypeOutOfSync"))
    }

    @Test fun onePersonWithNoRateIsSingular() {
        rule.setContent { ManageUsersContent(PageState.Ready(manage().copy(payRate = PayRateUi.Shown(payMessage, listOf(NoticePerson("sam", "Sam Self"))))), {}, {}, {}, {}) }
        rule.onNodeWithText("1 self-employed person needs a pay rate").assertIsDisplayed()
    }

    /** Web's title while nobody has chosen the type of one of them here: they are not called self-employed. */
    @Test fun somebodyWhoseTypeIsNotChosenIsNotCalledSelfEmployed() {
        var people by mutableStateOf(listOf(NoticePerson("vi", "Vi Visitor")))
        rule.setContent { ManageUsersContent(PageState.Ready(manage().copy(payRate = PayRateUi.Shown(payMessage, people, typeNotSet = true))), {}, {}, {}, {}) }
        rule.onNodeWithText("1 person needs a pay rate").assertIsDisplayed()
        people = people + NoticePerson("sam", "Sam Self")
        rule.waitForIdle()
        rule.onNodeWithText("2 people need a pay rate").assertIsDisplayed()
    }

    @Test fun noRulesForThePayRateNoticeSaysSo() {
        rule.setContent { ManageUsersContent(PageState.Ready(manage().copy(payRate = PayRateUi.RulesUnavailable)), {}, {}, {}, {}) }
        rule.onNodeWithTag("manageUsers.usersMissingPayRate.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithText(payMessage).assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.usersMissingLineManager").assertIsDisplayed()
    }

    @Test fun untilThePayIsKnownOrWithNobodyMissingThereIsNoPayRateNotice() {
        var pay by mutableStateOf<PayRateUi>(PayRateUi.Loading)
        rule.setContent { ManageUsersContent(PageState.Ready(manage().copy(payRate = pay)), {}, {}, {}, {}) }
        rule.onNodeWithTag("manageUsers.usersMissingPayRate").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.usersMissingPayRate.rulesUnavailable").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.usersMissingLineManager").assertIsDisplayed()
        pay = PayRateUi.Hidden
        rule.waitForIdle()
        rule.onNodeWithTag("manageUsers.usersMissingPayRate").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.usersMissingPayRate.rulesUnavailable").assertDoesNotExist()
    }

    // Parity A55: each name on an admin notice opens Edit user for that person (iOS `directEditUser`), a member from
    // another company included (known issue #734): nothing here tells them apart.
    @Test fun aNoticesNameOpensEditUser() {
        val edited = mutableListOf<String>()
        val ui = manage().copy(
            missingLevel = listOf(NoticePerson("lev", "Lee Level")),
            payRate = PayRateUi.Shown(payMessage, listOf(NoticePerson("sam", "Sam Self"))),
            accountTypeSync = AccountTypeSyncUi.Shown(syncMessage, listOf(NoticePerson("stale", "Sam Stale"), NoticePerson("", "no-id@example.test"))),
        )
        rule.setContent { ManageUsersContent(PageState.Ready(ui), {}, {}, {}, { opened += it }, onEditPerson = { edited += it }) }
        listOf(
            "manageUsers.usersMissingLineManager.person.mia",
            "manageUsers.usersMissingPayRate.person.sam",
            "manageUsers.accountTypeOutOfSync.person.stale",
            "manageUsers.usersMissingLevel.person.lev",
        ).forEach { tag ->
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag(tag))
            rule.onNodeWithTag(tag).assertHasClickAction().performClick()
        }
        assertEquals(listOf("mia", "sam", "stale", "lev"), edited)
        // A person with no stored id is listed but not opened; the profile page is not opened from a notice.
        rule.onNodeWithTag("manageUsers.accountTypeOutOfSync.person.").assertIsNotEnabled()
        assertTrue(opened.isEmpty())
    }

    @Test fun anEmptySegmentSaysWhatIsMissing() {
        rule.setContent { ManageUsersContent(PageState.Ready(manage(rows = emptyList())), {}, {}, {}, {}) }
        rule.onNodeWithText("No active operatives").assertIsDisplayed()
    }

    @Test fun someoneWhoMayNotManageUsersIsTurnedAway() {
        rule.setContent { ManageUsersContent(PageState.Ready(ManageUsersUi.AccessDenied), {}, {}, {}, {}) }
        rule.onNodeWithTag("manageUsers.accessDenied").assertIsDisplayed()
    }

    private fun profile(pay: ProfilePay, qualifications: List<QualificationUi>? = emptyList()) = PersonUi.Ready(
        name = "Ollie Op", initials = "OO", levelLabel = "Operative", ghostBadge = "", passwordSet = true, segment = RosterSegment.Active,
        ghost = false, email = "", mobile = "07000 000000", lastActive = "8 Dec 2026 at 10:00", trade = "Electrician", pay = pay,
        lineManager = "Mia Manager", qualifications = qualifications,
    )

    @Test fun aProfileShowsDetailsPayAndQualifications() {
        val quals = listOf(QualificationUi("cscs", "CSCS", "20 Dec 2026", "expiringSoon", null))
        rule.setContent { PersonContent(PageState.Ready(profile(ProfilePay.Shown("self_employed", "day", "£150.00"), quals)), {}) }
        rule.onNodeWithText("User profile").assertIsDisplayed()
        rule.onNodeWithTag("userProfile.name").assertTextEquals("Ollie Op")
        rule.onNodeWithText("Verified").assertIsDisplayed()
        rule.onNodeWithText("Mia Manager").assertIsDisplayed()
        rule.onNodeWithText("£150.00/day").assertIsDisplayed()
        rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.qualification.cscs"))
        rule.onNodeWithText("Expires 20 Dec 2026").assertIsDisplayed()
    }

    @Test fun aCertificateOpensInTheViewer() {
        val quals = listOf(QualificationUi("cscs", "CSCS", "20 Dec 2026", "expiringSoon", "https://files.test/cscs.pdf"))
        val opened = mutableListOf<String>()
        rule.setContent { PersonContent(PageState.Ready(profile(ProfilePay.Hidden, quals)), {}, onOpenCertificate = { opened += it }) }
        rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.qualification.cscs"))
        rule.onNodeWithTag("userProfile.viewCertificate", useUnmergedTree = true).performClick()
        // The screen opens iOS's document viewer ("Certificate" / "certificate") with this link (parity A24).
        assertEquals(listOf("https://files.test/cscs.pdf"), opened)
    }

    @Test fun withNoPhotoTheAvatarShowsTheInitials() {
        // iOS `ProfilePhotoAvatar`: the initials until a photo loads, and when there is none.
        rule.setContent { PersonContent(PageState.Ready(profile(ProfilePay.Hidden)), {}) }
        rule.onNodeWithTag("userProfile.avatar").assertIsDisplayed()
        rule.onNodeWithText("OO").assertIsDisplayed()
    }

    @Test fun hiddenPayIsNotShown() {
        rule.setContent { PersonContent(PageState.Ready(profile(ProfilePay.Hidden)), {}) }
        rule.onNodeWithTag("userProfile.detail.rate").assertDoesNotExist()
        rule.onNodeWithTag("userProfile.detail.employment").assertDoesNotExist()
    }

    /** 1.189.0: this company has chosen no type and set no rate for somebody of another one. Both are said, whole on every phone. */
    @Test fun payThisCompanyHasNotSetSaysSo() {
        rule.showUnderEachCondition(content = {
            PersonContent(PageState.Ready(profile(ProfilePay.Shown("self_employed", "day", null, typeNotSet = "Not set", rateNotSet = "Rate not set"))), {})
        }) {
            rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.detail.employment"))
            rule.onNodeWithText("Not set").assertTextNotCut()
            rule.onNodeWithText("Self-Employed").assertDoesNotExist()
            rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.detail.rate"))
            rule.onNodeWithText("Pay rate").assertExists()
            rule.onNodeWithText("Rate not set").assertTextNotCut()
        }
    }

    /** 1.195.0: the number and trade of somebody of another company are this company's own, or say why there is none. */
    @Test fun aDetailThisCompanyDoesNotHaveSaysWhy() {
        var words by mutableStateOf("Not set")
        rule.showUnderEachCondition(content = { PersonContent(PageState.Ready(profile(ProfilePay.Hidden).copy(mobile = words, trade = words)), {}) }) {
            for (shown in listOf("Not set", "…", "Not loaded")) {
                rule.runOnIdle { words = shown }
                for (row in listOf("mobile", "trade")) {
                    rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.detail.$row"))
                    rule.onNodeWithTag("userProfile.detail.$row").assert(hasText(shown) or hasAnyDescendant(hasText(shown)))
                }
            }
        }
    }

    @Test fun payThatCouldNotBeReadIsSaidNotLeftOut() {
        rule.setContent { PersonContent(PageState.Ready(profile(ProfilePay.NotLoaded)), {}) }
        rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.detail.pay"))
        rule.onNodeWithText("Pay details not loaded").assertIsDisplayed()
        rule.onNodeWithTag("userProfile.detail.rate").assertDoesNotExist()
    }

    /** Known issue #1678: their qualifications come from the Operatives list; not read, they were "No qualifications yet". */
    @Test fun qualificationsThatWereNotReadAreNotNone() {
        rule.setContent { WithSignal(online = false) { PersonContent(PageState.Ready(profile(ProfilePay.Hidden).copy(qualificationsUnread = NotRead.WAITING)), {}) } }
        rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.noQualifications"))
        rule.onNodeWithTag("userProfile.noQualifications").assertTextEquals("Not loaded yet")
    }

    @Test fun aRemovedPersonIsNotFound() {
        rule.setContent { PersonContent(PageState.Ready(PersonUi.NotFound), {}) }
        rule.onNodeWithText("User not found").assertIsDisplayed()
    }

    // MARK: Launch checklist 6.7: the largest text, dark mode and a small phone (`PhoneConditions.kt`)

    /**
     * The Operatives page (the Managers page is the same page): the title and Back, the three counts, the Active /
     * Inactive / Pending capsule and a person's card, each drawn whole and reachable, the capsule and card pressable.
     */
    @Test fun theOperativesPageStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            // Somebody not active: only a pending or inactive row has a pill on this page.
            val rows = listOf(gus, ollie.copy(segment = RosterSegment.Inactive))
            RosterContent(PageState.Ready(RosterUi(counts, RosterSegment.Inactive, rows, listEmpty = false)), "operatives", {}, { segments += it }, { opened += it })
        }) { condition ->
            rule.onNodeWithTag("operatives.back").assertUsable()
            rule.onNodeWithTag("operatives.title").assertUsable().assertTextNotCut()
            listOf("active", "inactive", "pending").forEach { key ->
                rule.onNodeWithTag("operatives.stat.$key").assertUsable()
                // The stat name: iOS `PPStat` `lineLimit(2)`, no scale (PPDesign/PPHomeComponents.swift:205–208, used at
                // OperativesView.swift:349–353).
                rule.onNodeWithTag("operatives.stat.$key.label", useUnmergedTree = true).assertTextMatchesIosLimit(lines = 2, ellipsis = true, iosBreaksLongWords = true)
                rule.assertTextsNotCut("operatives.stat.$key", except = hasTestTag("operatives.stat.$key.label"))
                // iOS segment: one line (`lineLimit(1)`, OperativesView.swift:1327–1330), then "…".
                rule.onNodeWithTag("operatives.segment.$key").assertUsable().assertTextMatchesIosLimit(lines = 1, ellipsis = true)
            }
            rule.onNodeWithTag("operatives.segment.pending").performClick()
            rule.onNodeWithTag("operatives.page").performScrollToNode(hasTestTag("operatives.row.ollie"))
            rule.onNodeWithTag("operatives.row.ollie").assertUsable().performClick()
            rule.assertTextsNotCut("operatives.row.ollie")
            if (condition.dark) rule.textOf("operatives.row.ollie.segment").assertStandsOutInDark()
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { RosterSegment.Pending }, segments)
        assertEquals(List(times) { "ollie" }, opened)
    }

    /**
     * Manage Users with its Admins / Managers / Operatives tabs: the tabs, the status chips with their counts, the
     * line manager notice and a person's row, each drawn whole and reachable, the tabs, chips and row pressable.
     */
    @Test fun manageUsersStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            ManageUsersContent(PageState.Ready(manage()), {}, { tabs += it }, { segments += it }, { opened += it })
        }) { condition ->
            rule.onNodeWithTag("manageUsers.back").assertUsable()
            rule.onNodeWithTag("manageUsers.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("manageUsers.count").assertUsable().assertTextNotCut()
            listOf("admins", "managers", "operatives").forEach { kind ->
                // iOS `manageUsersRoleButton`: no line limit, no scale (ManageUsersView.swift:514–517).
                rule.onNodeWithTag("manageUsers.tab.$kind").assertUsable().assertTextMatchesIosLimit(lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            }
            rule.onNodeWithTag("manageUsers.tab.managers").performClick()
            listOf("active", "inactive", "pending").forEach { key ->
                rule.onNodeWithTag("manageUsers.segment.$key").assertUsable()
                // iOS status chip: name and count with no line limit and no scale (ManageUsersView.swift:537–543).
                rule.assertTextsMatchIosLimit("manageUsers.segment.$key", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            }
            rule.onNodeWithTag("manageUsers.segment.inactive").performClick()
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.usersMissingLineManager"))
            rule.onNodeWithTag("manageUsers.usersMissingLineManager").assertUsable()
            rule.assertTextsNotCut("manageUsers.usersMissingLineManager")
            rule.onNodeWithTag("manageUsers.usersMissingLineManager.person.mia").assertUsable().assertHasClickAction()
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.ollie"))
            rule.onNodeWithTag("manageUsers.row.ollie").assertUsable().performClick()
            rule.assertTextsNotCut("manageUsers.row.ollie")
            if (condition.dark) rule.onNode(hasText("Ollie Op") and hasAnyAncestor(hasTestTag("manageUsers.row.ollie")), useUnmergedTree = true).assertStandsOutInDark()
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { RoleTab.Managers }, tabs)
        assertEquals(List(times) { RosterSegment.Inactive }, segments)
        assertEquals(List(times) { "ollie" }, opened)
    }

    /** A person's page: the name, the chips, each detail row and a qualification with its certificate button. */
    @Test fun aProfileStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val quals = listOf(QualificationUi("cscs", "CSCS", "20 Dec 2026", "expiringSoon", "https://files.test/cscs.pdf"))
        val certificates = mutableListOf<String>()
        rule.showUnderEachCondition(content = {
            PersonContent(PageState.Ready(profile(ProfilePay.Shown("self_employed", "day", "£150.00"), quals)), {}, onOpenCertificate = { certificates += it })
        }) { condition ->
            rule.onNodeWithTag("userProfile.back").assertUsable()
            rule.onNodeWithTag("userProfile.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("userProfile.name").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("userProfile.chips").assertUsable()
            // iOS chips: a fixed 11 pt, no line limit, no scale (UserProfileSummaryView.swift:150–157).
            rule.assertTextsMatchIosLimit("userProfile.chips", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            listOf("email", "mobile", "lastActive", "trade", "employment", "rate", "lineManager").forEach { key ->
                rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.detail.$key"))
                rule.onNodeWithTag("userProfile.detail.$key").assertUsable()
                rule.assertTextsNotCut("userProfile.detail.$key")
            }
            if (condition.dark) rule.onNode(hasText("Mia Manager") and hasAnyAncestor(hasTestTag("userProfile.detail.lineManager")), useUnmergedTree = true).assertStandsOutInDark()
            rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.qualification.cscs"))
            rule.onNodeWithTag("userProfile.qualification.cscs").assertUsable()
            rule.assertTextsNotCut("userProfile.qualification.cscs")
            rule.onNodeWithTag("userProfile.viewCertificate", useUnmergedTree = true).assertUsable().performClick()
        }
        assertEquals(List(PhoneCondition.entries.size) { "https://files.test/cscs.pdf" }, certificates)
    }

    /** As `deleteUserQuestion` answers for Ollie since 1.201.0 (the contract's own sentences). */
    private val question = DeleteUserQuestion(
        "Delete user?",
        "Delete Ollie Op? Their bookings from today on are removed; past ones stay. If they also work for another company on Project Planner, they lose their access there too. This cannot be undone.",
        "Cancel", "Delete",
    )

    /** A row Delete driven by the test, as [ManageUsersDeleteController] drives it. */
    private class DeleteDriver(val question: DeleteUserQuestion?) {
        var ui by mutableStateOf(RowDeleteUi())
        var online by mutableStateOf(true)
        val pressed = mutableListOf<String>()
        var confirmed = 0
        var askedAgain = 0
        fun binding() = RowDeleteBinding(
            ui = ui, online = online,
            onLongPress = { pressed += it; ui = ui.copy(menuFor = it) },
            onDismissMenu = { ui = ui.copy(menuFor = null) },
            onChoose = { ui = ui.copy(menuFor = null, confirm = RowDeleteTarget(ui.menuFor.orEmpty(), question)) },
            onCancel = { ui = ui.copy(confirm = null) },
            onConfirm = { confirmed++; ui = RowDeleteUi(error = "Cannot delete: they still line manage Sam Smith.") },
            onErrorShown = { ui = ui.copy(error = null) },
            onAskAgain = { askedAgain++ },
        )
    }

    /**
     * iOS `ManageUsersView` row `.contextMenu` "Delete": a long press offers Delete, which asks in the rulebook's words before
     * anything is sent; a refusal shows "Could not delete" with its message. A tap still opens the person.
     */
    @Test fun aLongPressOffersDeleteWhichAsksFirst() {
        val driver = DeleteDriver(question)
        rule.setContent { ManageUsersContent(PageState.Ready(manage()), {}, {}, {}, { opened += it }, rowDelete = driver.binding()) }
        rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.ollie"))
        rule.onNodeWithTag("manageUsers.row.ollie").performClick()
        assertEquals(listOf("ollie"), opened)
        rule.onNodeWithTag("manageUsers.row.ollie").performTouchInput { longClick() }
        assertEquals(listOf("ollie"), driver.pressed)
        rule.onNodeWithTag("manageUsers.row.ollie.delete").assertIsDisplayed().performClick()
        rule.onNodeWithTag("manageUsers.deleteTitle").assertTextEquals("Delete user?")
        rule.onNodeWithTag("manageUsers.deleteMessage").assertTextEquals(question.message)
        assertEquals(0, driver.confirmed)
        rule.onNodeWithTag("manageUsers.deleteConfirm").performClick()
        assertEquals(1, driver.confirmed)
        rule.onNodeWithText("Could not delete").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.deleteError").assertTextEquals("Cannot delete: they still line manage Sam Smith.")
        rule.onNodeWithTag("manageUsers.deleteErrorOk").performClick()
        rule.onNodeWithTag("manageUsers.deleteError").assertDoesNotExist()
    }

    /** Rulebook 1.186.0: it is not known yet whether they were deleted. The words stand alone, never under "Could not delete" or "Deleted". */
    @Test fun aDeleteNobodyKnowsTheEndOfIsNotCalledFailed() {
        val words = "It is not known yet whether Ollie Op was deleted. Check your connection, then press Delete again: it carries on where it stopped."
        var read = 0
        rule.showUnderEachCondition(content = { ManageUsersDeleteNotice(words, UserDeleteNotices.End.UNKNOWN) { read++ } }) { _ ->
            rule.onNodeWithTag("manageUsers.deleteNotice").assertTextEquals(words).assertUsable().assertTextNotCut()
            for (title in listOf("Could not delete", "Deleted")) rule.onNodeWithText(title).assertDoesNotExist()
            rule.onNodeWithTag("manageUsers.deleteNoticeOk").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, read)
    }

    /** The server refused it once the page had closed: iOS's "Could not delete", with who it was about. */
    @Test fun aLateRefusalIsTitledCouldNotDelete() {
        val words = "Ollie Op\nMissing or insufficient permissions."
        rule.showUnderEachCondition(content = { ManageUsersDeleteNotice(words, UserDeleteNotices.End.NOT_DELETED) {} }) { _ ->
            rule.onNodeWithText("Could not delete").assertIsDisplayed()
            rule.onNodeWithTag("manageUsers.deleteNotice").assertTextEquals(words).assertUsable().assertTextNotCut()
            rule.onNodeWithTag("manageUsers.deleteNoticeOk").assertUsable()
        }
    }

    /** The question while offline: Delete is greyed out, as iOS `.disabled(!smartCache.isOnline)`. */
    @Test fun theDeleteAlertsDeleteIsGreyedOutOffline() {
        val driver = DeleteDriver(question).apply { online = false; ui = RowDeleteUi(confirm = RowDeleteTarget("ollie", question)) }
        rule.setContent { ManageUsersContent(PageState.Ready(manage()), {}, {}, {}, {}, rowDelete = driver.binding()) }
        rule.onNodeWithTag("manageUsers.deleteConfirm").assertIsNotEnabled()
        rule.onNodeWithTag("manageUsers.deleteCancel").performClick()
        rule.onNodeWithTag("manageUsers.deleteDialog").assertDoesNotExist()
    }

    /** The row Delete's menu, drawn whole and pressable. */
    @Test fun theRowDeleteMenuStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            ManageUsersContent(PageState.Ready(manage()), {}, {}, {}, {}, rowDelete = DeleteDriver(question).apply { ui = RowDeleteUi(menuFor = "ollie") }.binding())
        }) { _ ->
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.ollie"))
            rule.onNodeWithTag("manageUsers.row.ollie.delete").assertUsable()
            rule.assertTextsNotCut("manageUsers.row.ollie.delete")
        }
    }

    /** The question, drawn whole with both buttons pressable. */
    @Test fun theDeleteAlertStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            ManageUsersContent(PageState.Ready(manage()), {}, {}, {}, {}, rowDelete = DeleteDriver(question).apply { ui = RowDeleteUi(confirm = RowDeleteTarget("ollie", question)) }.binding())
        }) { _ ->
            rule.onNodeWithTag("manageUsers.deleteMessage").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("manageUsers.deleteConfirm").assertUsable()
            rule.onNodeWithTag("manageUsers.deleteCancel").assertUsable()
        }
    }

    /** The words are the rulebook's, so they may be longer than today's: all of them can be read, and both buttons stay in reach. */
    @Test fun aLongDeleteQuestionStaysUsableUnderEachCondition() {
        val long = DeleteUserQuestion(
            "Delete Oliver Operative from this company?",
            List(3) { "Their bookings, timesheets and records stay in this company, and they can no longer sign in to it." }.joinToString(" "),
            "Keep this person", "Delete this person",
        )
        rule.showUnderEachCondition(content = { DeleteQuestionDialog(long, enabled = true, onConfirm = {}, onCancel = {}, onRetry = {}, tag = "editUser") }) { condition ->
            rule.onNodeWithTag("editUser.deleteConfirm").assertUsable()
            rule.onNodeWithTag("editUser.deleteCancel").assertUsable()
            for (tag in listOf("editUser.deleteTitle", "editUser.deleteMessage")) {
                rule.onNodeWithTag(tag).assertUsable().assertTextNotCut()
            }
            if (condition.dark) rule.onNodeWithTag("editUser.deleteTitle").performScrollTo().assertStandsOutInDark()
        }
    }

    /** The rulebook gave no words: that is said with Try again, and there is no Delete. */
    @Test fun withoutTheRulebooksQuestionThereIsTryAgainAndNoDelete() {
        val driver = DeleteDriver(null).apply { ui = RowDeleteUi(confirm = RowDeleteTarget("ollie", null)) }
        rule.showUnderEachCondition(content = { ManageUsersContent(PageState.Ready(manage()), {}, {}, {}, {}, rowDelete = driver.binding()) }) { _ ->
            rule.onNodeWithTag("manageUsers.deleteQuestion.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again").assertTextNotCut()
            rule.onNodeWithTag("manageUsers.deleteQuestion.retry").assertUsable().performClick()
            rule.onNodeWithTag("manageUsers.deleteCancel").assertUsable()
            rule.onNodeWithTag("manageUsers.deleteConfirm").assertDoesNotExist()
        }
        assertEquals(PhoneCondition.entries.size, driver.askedAgain)
        assertEquals(0, driver.confirmed)
    }

    /** "Could not delete" with a long refusal, drawn whole. */
    @Test fun couldNotDeleteStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val long = "Cannot delete Ollie Op: they still line manage Sam Smith, Pat Lee and Jo Bloggs. Choose a new line manager for each of them first."
        rule.showUnderEachCondition(content = {
            ManageUsersContent(PageState.Ready(manage()), {}, {}, {}, {}, rowDelete = DeleteDriver(question).apply { ui = RowDeleteUi(error = long) }.binding())
        }) { _ ->
            rule.onNodeWithTag("manageUsers.deleteError").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("manageUsers.deleteErrorOk").assertUsable()
        }
    }

    // MARK: Search and filter (A58, #251)

    private val operativeSheet = PeopleFilterSheet(
        "Filter", null, "Search text",
        listOf("firstName" to "First Name", "surname" to "Surname", "email" to "Email", "startDate" to "Start Date", "qualifications" to "Qualifications", "dayRate" to "Day Rate")
            .map { (field, label) -> PeopleFilterField(field, label, "Filter by $label") },
    )
    private val managerSheet = PeopleFilterSheet(
        "Filter Managers", "Filter By", "Search",
        listOf("firstName" to "First Name", "surname" to "Surname", "email" to "Email", "mobileNumber" to "Mobile Number").map { (field, label) -> PeopleFilterField(field, label, "Enter search term") },
    )

    private fun operatives(find: PeopleFindUi, rows: List<PersonRowUi> = listOf(gus, ollie)) =
        PageState.Ready(RosterUi(counts, RosterSegment.Active, rows, listEmpty = false, find = find))

    /** The page's answer never moves here, as while the engine is still working: every letter stays in the box all the same. */
    @Test fun theOperativesSearchKeepsEachLetterAndClears() {
        val find = PeopleFindState().apply { open("operatives", searches = true) }
        rule.setContentWithoutKeyboard { RosterContent(operatives(PeopleFindUi(sheet = operativeSheet)), "operatives", {}, {}, {}, find = find) }
        rule.onNodeWithTag("operatives.clearSearch").assertDoesNotExist()
        rule.onNodeWithText("Search operatives by name", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("operatives.searchOperativesByName").performTextInput("ol")
        rule.onNodeWithTag("operatives.searchOperativesByName").performTextInput("lie")
        rule.onNodeWithTag("operatives.searchOperativesByName").assertTextEquals("ollie")
        assertEquals("ollie", find.ask.value.search)
        rule.onNodeWithTag("operatives.clearSearch").performClick()
        assertEquals("" to "", find.search to find.ask.value.search)
    }

    @Test fun nobodyFoundSaysWhatWasSearchedFor() {
        val find = PeopleFindState()
        var page by mutableStateOf("operatives")
        rule.setContent {
            if (page == "operatives") RosterContent(operatives(PeopleFindUi(searched = "zz"), rows = emptyList()), page, {}, {}, {}, find = find)
            else ManageUsersContent(PageState.Ready(manage(rows = emptyList()).copy(find = PeopleFindUi(searched = "zz"))), {}, {}, {}, {}, find = find)
        }
        rule.onNodeWithText("No matches for “zz”").assertIsDisplayed()
        page = "manageUsers"
        rule.waitForIdle()
        rule.onNodeWithTag("manageUsers.count").assertTextEquals("0")
        rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.empty"))
        rule.onNodeWithText("No matches for “zz”", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Try another spelling, first name, surname, or email.", useUnmergedTree = true).assertExists()
    }

    /** The answer never moves here, as while the engine is still working: the tab pressed is the chosen one all the same, over the rows of the old one. */
    @Test fun theTabPressedIsChosenAtOnce() {
        val find = PeopleFindState().apply { open("operatives", searches = true) }
        var page by mutableStateOf("operatives")
        rule.setContent {
            if (page == "operatives") RosterContent(operatives(PeopleFindUi()), page, {}, find::showSegment, {}, find = find)
            else ManageUsersContent(PageState.Ready(manage()), {}, { find.showList(it.kind) }, find::showSegment, {}, find = find)
        }
        rule.onNodeWithTag("operatives.segment.active").assertIsSelected()
        // iOS `OperativeTabButton`: 34 high.
        rule.onNodeWithTag("operatives.segment.active").getUnclippedBoundsInRoot().let { assertEquals(34f, (it.bottom - it.top).value, 0.6f) }
        rule.onNodeWithTag("operatives.segment.pending").performClick()
        rule.onNodeWithTag("operatives.segment.pending").assertIsSelected()
        rule.onNodeWithTag("operatives.segment.active").assertIsNotSelected()
        rule.onNodeWithTag("operatives.row.ollie").assertExists()
        page = "manageUsers"
        rule.waitForIdle()
        rule.onNodeWithTag("manageUsers.segment.pending").assertIsSelected()
        // Another list starts on Active again.
        rule.onNodeWithTag("manageUsers.tab.managers").performClick()
        rule.onNodeWithTag("manageUsers.tab.managers").assertIsSelected()
        rule.onNodeWithTag("manageUsers.tab.operatives").assertIsNotSelected()
        rule.onNodeWithTag("manageUsers.segment.active").assertIsSelected()
        rule.onNodeWithText("Search managers by name", useUnmergedTree = true).assertIsDisplayed()
    }

    /** Back on the page with the filter sheet open: it waits for the list, and does not say the rules gave no answer meanwhile. */
    @Test fun theFilterSheetWaitsForThePage() {
        val find = PeopleFindState().apply { open("operatives", searches = true) }
        var state by mutableStateOf<PageState<RosterUi>>(operatives(PeopleFindUi(sheet = operativeSheet)))
        rule.setContent { RosterContent(state, "operatives", {}, {}, {}, find = find) }
        rule.onNodeWithTag("operatives.filter").performClick()
        rule.onNodeWithTag("operativeFilterOptions.done").assertIsDisplayed()
        state = PageState.Loading
        rule.waitForIdle()
        rule.onNodeWithTag("operativeFilterOptions.rulesUnavailable").assertDoesNotExist()
        state = operatives(PeopleFindUi(sheet = operativeSheet))
        rule.waitForIdle()
        rule.onNodeWithTag("operativeFilterOptions.done").assertIsDisplayed()
    }

    /** No answer from the rules: the box, the tabs and the counts stay, and the list says so. Never the whole list. */
    @Test fun noAnswerKeepsTheBoxAndSaysSo() {
        val find = PeopleFindState()
        var page by mutableStateOf("operatives")
        var state by mutableStateOf(PeopleListState.RulesUnavailable)
        rule.setContent {
            if (page == "operatives") RosterContent(operatives(PeopleFindUi(list = state), rows = emptyList()), page, {}, {}, {}, find = find)
            else ManageUsersContent(PageState.Ready(manage(rows = emptyList()).copy(find = PeopleFindUi(list = state))), {}, {}, {}, {}, find = find)
        }
        rule.onNodeWithTag("operatives.list.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("operatives.searchOperativesByName").assertIsDisplayed()
        rule.onNodeWithTag("operatives.empty").assertDoesNotExist()
        state = PeopleListState.Loading
        rule.waitForIdle()
        rule.onNodeWithTag("operatives.list.loading").assertIsDisplayed()
        page = "manageUsers"
        state = PeopleListState.RulesUnavailable
        rule.waitForIdle()
        rule.onNodeWithTag("manageUsers.search").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.count").assertTextEquals("—")
        rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.list.rulesUnavailable"))
        rule.onNodeWithTag("manageUsers.empty").assertDoesNotExist()
    }

    /** iOS: "Search managers by name" for the tab that is open, always operatives in Manage Operatives mode. Managers has the filter alone. */
    @Test fun eachPageHasItsOwnBoxes() {
        val find = PeopleFindState()
        var shown by mutableStateOf(manage().copy(tab = RoleTab.Managers))
        var managers by mutableStateOf(false)
        rule.setContent {
            if (managers) RosterContent(operatives(PeopleFindUi(sheet = managerSheet)), "managers", {}, {}, {}, find = find)
            else ManageUsersContent(PageState.Ready(shown), {}, {}, {}, {}, find = find)
        }
        rule.onNodeWithText("Search managers by name", useUnmergedTree = true).assertIsDisplayed()
        shown = manage(admin = false)
        rule.waitForIdle()
        rule.onNodeWithText("Search operatives by name", useUnmergedTree = true).assertIsDisplayed()
        managers = true
        rule.waitForIdle()
        rule.onNodeWithTag("managers.searchOperativesByName").assertDoesNotExist()
        rule.onNodeWithTag("managers.filter").performClick()
        rule.onNodeWithText("Filter Managers").assertIsDisplayed()
        rule.onNodeWithTag("managerFilterOptions.done").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("managerFilterOptions").assertDoesNotExist()
    }

    @Test fun theFilterLineClearsTheFilterOnly() {
        val find = PeopleFindState().apply { open("operatives", searches = true); searchFor("o"); filterField("surname"); filterText("op") }
        rule.showUnderEachCondition(content = {
            RosterContent(operatives(PeopleFindUi(filterLine = "Filter: Surname - op", sheet = operativeSheet)), "operatives", {}, {}, {}, find = find)
        }) { _ ->
            rule.onNodeWithTag("operatives.page").performScrollToNode(hasTestTag("operatives.filterLine"))
            rule.onNodeWithTag("operatives.filterLine.words", useUnmergedTree = true).assertTextEquals("Filter: Surname - op")
            rule.onNodeWithTag("operatives.clear").assertUsable()
        }
        rule.onNodeWithTag("operatives.clear").performClick()
        assertEquals(listOf("", "surname", "o"), listOf(find.text, find.field, find.search))
    }

    /** iOS `OperativeFilterOptionsView`: a tick on the field, and choosing one closes the sheet. */
    @Test fun theOperativesFilterChoosesAFieldAndStaysUsable() {
        val chosen = mutableListOf<String>()
        var closed = 0
        var text by mutableStateOf("")
        rule.showUnderEachCondition(content = { PeopleFilterOptionsContent(operativeSheet, managers = false, field = "surname", text = text, onField = { chosen += it }, onText = { text = it }, onDone = { closed++ }) }) { _ ->
            rule.onNodeWithTag("operativeFilterOptions.done").assertUsable()
            operativeSheet.fields.forEach { rule.onNodeWithTag("operativeFilterOptions.row.${it.field}").performScrollTo().assertUsable() }
            rule.onNodeWithTag("operativeFilterOptions.filterBy").performScrollTo().assertUsable()
            rule.assertTextsNotCut("operativeFilterOptions")
        }
        rule.onNodeWithTag("operativeFilterOptions.row.surname").assertIsSelected()
        rule.onNodeWithTag("operativeFilterOptions.filterBy").performScrollTo().performTextInput("op")
        assertEquals("op" to 0, text to closed)
        rule.onNodeWithTag("operativeFilterOptions.row.dayRate").performScrollTo().performClick()
        assertEquals(listOf("dayRate") to 1, chosen to closed)
    }

    /**
     * The Pending tab offers no start date, qualifications or rate (`pendingFields`, 1.188.0, point 116). A rate typed on
     * Active leaves everybody in there, so the sheet starts on its first field with nothing typed, and typing filters by that.
     */
    @Test fun pendingOffersOnlyWhatAnInvitationHolds() {
        val find = PeopleFindState().apply { open("operatives", searches = true); filterField("dayRate"); filterText("150") }
        val sheet = operativeSheet.copy(pendingFields = operativeSheet.fields.take(3))
        rule.setContentWithoutKeyboard { RosterContent(operatives(PeopleFindUi(sheet = sheet)), "operatives", {}, find::showSegment, {}, find = find) }
        rule.onNodeWithTag("operatives.filter").performClick()
        rule.onNodeWithTag("operativeFilterOptions.row.dayRate").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("operativeFilterOptions.filterBy").performScrollTo().assertTextEquals("150")
        rule.onNodeWithTag("operativeFilterOptions.done").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("operatives.segment.pending").performClick()
        rule.onNodeWithTag("operatives.filter").performClick()
        listOf("startDate", "qualifications", "dayRate").forEach { rule.onNodeWithTag("operativeFilterOptions.row.$it").assertDoesNotExist() }
        rule.onNodeWithTag("operativeFilterOptions.row.firstName").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("operativeFilterOptions.filterBy").performScrollTo().performTextInput("pa")
        assertEquals("firstName" to "pa", find.field to find.text)
        rule.onNodeWithTag("operativeFilterOptions.row.email").performScrollTo().performClick()
        assertEquals("a field offered here keeps what was typed", "email" to "pa", find.field to find.text)
    }

    /** iOS `ManagerFilterOptionsView`: the field is a picker, and choosing one leaves the sheet open. */
    @Test fun theManagersFilterIsAPickerAndStaysOpen() {
        var field by mutableStateOf<String?>(null)
        var closed = 0
        rule.showUnderEachCondition(content = { PeopleFilterOptionsContent(managerSheet, managers = true, field = field, text = "", onField = { field = it }, onText = {}, onDone = { closed++ }) }) { _ ->
            rule.onNodeWithTag("managerFilterOptions.done").assertUsable()
            rule.onNodeWithTag("managerFilterOptions.filterType").performScrollTo().assertUsable()
            rule.onNodeWithTag("managerFilterOptions.enterSearchTerm").performScrollTo().assertUsable()
            rule.assertTextsNotCut("managerFilterOptions")
        }
        rule.onNodeWithTag("managerFilterOptions.filterType").performScrollTo().assertTextEquals("First Name").performClick()
        rule.onNodeWithTag("managerFilterOptions.filterType.mobileNumber").performClick()
        rule.onNodeWithTag("managerFilterOptions.filterType").assertTextEquals("Mobile Number")
        assertEquals("mobileNumber" to 0, field to closed)
    }

    @Test fun aFilterWithNoRulesSaysSoAndStillCloses() {
        var closed = 0
        rule.setContent { PeopleFilterOptionsContent(null, managers = false, field = null, text = "", onField = {}, onText = {}, onDone = { closed++ }) }
        rule.onNodeWithTag("operativeFilterOptions.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("operativeFilterOptions.done").performClick()
        assertEquals(1, closed)
    }

    @Test fun theSearchBoxesStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val find = PeopleFindState().apply { open("operatives", searches = true); searchFor("ollie") }
        rule.showUnderEachCondition(content = { RosterContent(operatives(PeopleFindUi(searched = "ollie", sheet = operativeSheet)), "operatives", {}, {}, {}, onAdd = {}, find = find) }) { _ ->
            rule.onNodeWithTag("operatives.filter").assertUsable()
            rule.onNodeWithTag("operatives.add").assertUsable()
            rule.onNodeWithTag("operatives.searchOperativesByName").assertUsable()
            rule.onNodeWithTag("operatives.clearSearch").assertUsable()
        }
    }

    /** iOS `OperativesView` row "Delete", "Delete Operative" (#910): Active and Inactive rows on Operatives; none on Pending or on Managers. */
    @Test fun anOperativesRowOffersDeleteWhichAsksFirst() {
        val driver = DeleteDriver(question)
        var kind by mutableStateOf("operatives")
        var segment by mutableStateOf(RosterSegment.Active)
        rule.setContent {
            RosterContent(PageState.Ready(RosterUi(counts, segment, listOf(gus, ollie), listEmpty = false)), kind, {}, {}, { opened += it }, rowDelete = driver.binding())
        }
        rule.onNodeWithTag("operatives.row.ollie").performTouchInput { longClick() }
        rule.onNodeWithTag("operatives.row.ollie.delete").performClick()
        // The rulebook's question, as on Manage users.
        rule.onNodeWithTag("operatives.deleteTitle").assertTextEquals("Delete user?")
        rule.onNodeWithTag("operatives.deleteMessage").assertTextEquals(question.message)
        assertEquals("nothing is sent before the answer", 0, driver.confirmed)
        rule.onNodeWithTag("operatives.deleteConfirm").performClick()
        assertEquals(1, driver.confirmed)
        rule.onNodeWithTag("operatives.deleteErrorOk").performClick()
        segment = RosterSegment.Pending
        rule.waitForIdle()
        rule.onNodeWithTag("operatives.row.ollie").performTouchInput { longClick() }
        kind = "managers"
        segment = RosterSegment.Active
        rule.waitForIdle()
        rule.onNodeWithTag("managers.row.ollie").performTouchInput { longClick() }
        assertEquals("only the first long press asked", listOf("ollie"), driver.pressed)
    }

    @Test fun theOperativesDeleteStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            RosterContent(
                operatives(PeopleFindUi()), "operatives", {}, {}, {},
                rowDelete = DeleteDriver(question).apply { ui = RowDeleteUi(confirm = RowDeleteTarget("ollie", question)) }.binding(),
            )
        }) { _ ->
            rule.onNodeWithTag("operatives.deleteMessage").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("operatives.deleteConfirm").assertUsable()
            rule.onNodeWithTag("operatives.deleteCancel").assertUsable()
        }
    }

    /** The rulebook gave no words on Operatives either: Try again, and no Delete. */
    @Test fun withoutTheRulebooksQuestionOperativesHasTryAgainAndNoDelete() {
        val driver = DeleteDriver(null).apply { ui = RowDeleteUi(confirm = RowDeleteTarget("ollie", null)) }
        rule.setContent { RosterContent(operatives(PeopleFindUi()), "operatives", {}, {}, {}, rowDelete = driver.binding()) }
        rule.onNodeWithTag("operatives.deleteQuestion.retry").performClick()
        assertEquals(1, driver.askedAgain)
        rule.onNodeWithTag("operatives.deleteConfirm").assertDoesNotExist()
    }

    /** Known issue #1227: "0" and "Nobody yet" stood over people this phone had never read, without a signal. */
    @Test fun peopleWhoWereNotReadAreNotNobody() {
        val none = counts.mapValues { 0 }
        var users by mutableStateOf(false)
        rule.setContent {
            WithSignal(online = false) {
                if (users) ManageUsersContent(PageState.Ready(manage(rows = emptyList()).copy(counts = none), unread = NotRead.WAITING), {}, {}, {}, {})
                else RosterContent(PageState.Ready(RosterUi(none, RosterSegment.Active, emptyList(), listEmpty = true), unread = NotRead.WAITING), "managers", {}, {}, {})
            }
        }
        rule.onNodeWithTag("managers.notRead").assertIsDisplayed()
        rule.onNodeWithTag("managers.stat.active").assertDoesNotExist()
        rule.runOnIdle { users = true }
        rule.onNodeWithTag("manageUsers.notRead").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.count").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.segment.active").assertDoesNotExist()
    }
}
