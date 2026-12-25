package us.projectplanner.android.ui.people

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsMatchIosLimit
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

@RunWith(AndroidJUnit4::class)
class PeopleContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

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

    /** iOS `keyActionButton`: the key only where it is offered, its own tap and not the row's; off offline or while one is sent. */
    @Test fun aRowsKeySendsTheResetEmailAndSaysWhatCameOfIt() {
        val sent = mutableListOf<String>()
        var reset by mutableStateOf(RowResetUi(offered = setOf("ollie")))
        var online by mutableStateOf(true)
        val rows = listOf(ollie.copy(email = "ollie@x.test", passwordSet = true), gus)
        rule.showUnderEachCondition(content = {
            ManageUsersContent(
                PageState.Ready(manage(admin = false, rows = rows)), {}, {}, {}, { opened += it },
                rowReset = RowResetBinding(reset, online, { id, email -> sent += "$id $email" }, { _, _ -> error("not the envelope") }) { reset = reset.copy(said = null) },
            )
        }) { _ ->
            rule.onNodeWithTag("manageUsers.page").performScrollToNode(hasTestTag("manageUsers.row.ollie"))
            rule.onNodeWithTag("manageUsers.row.ollie.reset").assertUsable().performClick()
        }
        assertEquals(List(PhoneCondition.entries.size) { "ollie ollie@x.test" }, sent)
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
                rowReset = RowResetBinding(emails, online, { _, _ -> error("not the key") }, { id, email -> sent += "$id $email" }) { emails = emails.copy(said = null) },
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

    @Test fun payThatCouldNotBeReadIsSaidNotLeftOut() {
        rule.setContent { PersonContent(PageState.Ready(profile(ProfilePay.NotLoaded)), {}) }
        rule.onNodeWithTag("userProfile.page").performScrollToNode(hasTestTag("userProfile.detail.pay"))
        rule.onNodeWithText("Pay details not loaded").assertIsDisplayed()
        rule.onNodeWithTag("userProfile.detail.rate").assertDoesNotExist()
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

    /** As `deleteUserQuestion` answers for Ollie (the contract's own sentence). */
    private val question = DeleteUserQuestion("Delete user?", "Are you sure you want to delete Ollie Op? This action cannot be undone.", "Cancel", "Delete")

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
        rule.onNodeWithTag("manageUsers.deleteMessage").assertTextEquals("Are you sure you want to delete Ollie Op? This action cannot be undone.")
        assertEquals(0, driver.confirmed)
        rule.onNodeWithTag("manageUsers.deleteConfirm").performClick()
        assertEquals(1, driver.confirmed)
        rule.onNodeWithText("Could not delete").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.deleteError").assertTextEquals("Cannot delete: they still line manage Sam Smith.")
        rule.onNodeWithTag("manageUsers.deleteErrorOk").performClick()
        rule.onNodeWithTag("manageUsers.deleteError").assertDoesNotExist()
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
}
