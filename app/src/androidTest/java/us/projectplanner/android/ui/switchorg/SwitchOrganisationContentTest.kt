package us.projectplanner.android.ui.switchorg

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.R
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.MembershipQueries
import us.projectplanner.android.data.MembershipRow
import us.projectplanner.android.data.OrganizationMemberships
import us.projectplanner.android.data.QueryRead
import us.projectplanner.android.data.SessionRepository.SwitchCheck
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.OrganizationSwitcherText
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** The Switch organisation page as iOS `SwitchOrganisationView` draws it, from made-up rows (the rows are rulebook answers). */
@RunWith(AndroidJUnit4::class)
class SwitchOrganisationContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    // The rows and words as the rulebook gives them (`organizationSwitcherRows`, `ORGANIZATION_SWITCHER_TEXT`).
    private val words = OrganizationSwitcherText(
        title = "Work across teams", intro = "Choose which organisation…", sectionHeader = "Your organisations",
        empty = "No organisations found", emptyHelp = "If you were invited…",
        newOrganizationsNote = "New organisations are set up by your company administrator.", loading = "Loading organisations…",
        trialPill = "Trial", lockedPill = "Locked", current = "Active", subscriptionInactive = "subscription is not active",
    )
    private val home = MembershipRow("orgA", "Acme Build", "Admin", subscriptionHasAccess = true, canEnter = true, isOpen = true)
    private val other = MembershipRow("orgB", "Bob's Co", "Operative", subscriptionHasAccess = true, canEnter = true)
    private val lapsed = MembershipRow("orgC", "Closed Ltd", "Member", subscriptionHasAccess = false, canEnter = false, note = "subscription is not active")
    private val homeElsewhere = MembershipRow("orgD", "Dee Homes", "Manager", subscriptionHasAccess = true, canEnter = true)
    private val trial = MembershipRow("orgE", "Eve Trial", "Member", subscriptionHasAccess = true, canEnter = true, isTrial = true)
    private val locked = MembershipRow("orgF", "Fay Trial", "Member", subscriptionHasAccess = true, canEnter = false, isTrial = true, trialAccessBlocked = true)

    private val chosen = mutableListOf<String>()
    private var closed = false

    private fun show(ui: SwitchOrganisationUi, close: Boolean = false) = rule.setContent {
        SwitchOrganisationContent(ui, onChoose = { chosen += it.id }, onRefresh = {}, onClose = if (close) ({ closed = true }) else null)
    }

    private fun text(id: Int) = rule.activity.getString(id)

    private fun scrollTo(tag: String) = rule.onNodeWithTag("switchOrganisation.page").performScrollToNode(hasTestTag(tag))

    @Test fun theOpenCompanyIsActiveAndOthersSayWhy() {
        show(SwitchOrganisationUi(rows = listOf(home, other, lapsed), text = words))
        rule.onNodeWithText(text(R.string.switch_org_intro_title)).assertIsDisplayed()
        scrollTo("switchOrganisation.list")
        rule.onNodeWithTag("switchOrganisation.row.orgA.active", useUnmergedTree = true).assertIsDisplayed()
        // Another company the rulebook lets in opens on Android too (P46): no "Not available on Android yet", no lock.
        rule.onNodeWithTag("switchOrganisation.row.orgB.notOnAndroid", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("switchOrganisation.row.orgB.lock", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("switchOrganisation.row.orgC.lapsed", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Operative", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun everyCompanyTheRulebookLetsInIsChosen() {
        show(SwitchOrganisationUi(rows = listOf(home, other, lapsed, homeElsewhere, trial, locked), text = words))
        scrollTo("switchOrganisation.list")
        for (id in listOf("orgA", "orgB", "orgC", "orgD", "orgE", "orgF")) {
            scrollTo("switchOrganisation.row.$id")
            rule.onNodeWithTag("switchOrganisation.row.$id").performClick()
        }
        // orgA: already open. orgC: subscription not active. orgF: Locked. orgB, not the home company, opens (P46).
        assertEquals(listOf("orgB", "orgD", "orgE"), chosen)
    }

    @Test fun offlineNothingIsChosenAndTheRulebookSaysWhy() {
        show(SwitchOrganisationUi(rows = listOf(home, homeElsewhere), text = words, offlineMessage = "You're offline."))
        scrollTo("switchOrganisation.offline")
        rule.onNodeWithTag("switchOrganisation.row.orgD").performClick()
        assertTrue(chosen.isEmpty())
    }

    @Test fun trialAndLockedPillsAsTheIphone() {
        show(SwitchOrganisationUi(rows = listOf(home, trial, locked), text = words))
        scrollTo("switchOrganisation.row.orgF")
        rule.onNodeWithTag("switchOrganisation.row.orgE.trial", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("switchOrganisation.row.orgF.trial", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("switchOrganisation.row.orgF.locked", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("switchOrganisation.row.orgF.lock", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("switchOrganisation.row.orgE.locked", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("switchOrganisation.row.orgA.trial", useUnmergedTree = true).assertDoesNotExist()
    }

    /** Known issue #1191: the page itself tells its view model that it was left, so a refusal that comes later is kept to be said over the app. */
    @Test fun aRefusalIsKeptForTheAppOnlyOnceThePageIsLeft() {
        val locked = SwitchCheck.Refused("This company is locked.")
        val unread = UnreadSwitchRefusal()
        var answer = CompletableDeferred<SwitchCheck>()
        val online = object : Connectivity { override val isOnline = MutableStateFlow(true) }
        val model = SwitchOrganisationViewModel(OrganizationMemberships(NoRules, NoDocuments, NoDocuments, { null }), { _, _ -> answer.await() }, OfflineGate(NoRules), online, unread)
        var open by mutableStateOf(true)
        rule.setContent { if (open) SwitchOrganisationScreen(model, "u1", "orgA", "Acme Build") }
        rule.runOnIdle { model.choose(other) }
        rule.runOnIdle { answer.complete(locked) }
        rule.runOnIdle { assertEquals("read on the page", null to locked.message, unread.refusal.value to model.ui.value.refusal) }

        answer = CompletableDeferred()
        rule.runOnIdle { model.choose(other) }
        open = false
        rule.waitForIdle()
        rule.runOnIdle { answer.complete(locked) }
        rule.runOnIdle { assertEquals(UnreadSwitchRefusal.Refusal("u1", locked), unread.refusal.value) }
    }

    private object NoRules : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("not here")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private object NoDocuments : DocumentReader, MembershipQueries {
        override suspend fun serverThenCache(path: String): DocumentRead = DocumentRead.Missing
        override suspend fun serverOnly(path: String): DocumentRead = DocumentRead.Missing
        override suspend fun listedIn(uid: String): QueryRead = QueryRead.Found(emptyList())
        override suspend fun createdBy(uid: String): QueryRead = QueryRead.Found(emptyList())
        override suspend fun memberships(uid: String): QueryRead = QueryRead.Found(emptyList())
    }

    @Test fun whileLoadingASpinner() {
        show(SwitchOrganisationUi(rows = null))
        rule.onNodeWithTag("switchOrganisation.loading").assertIsDisplayed()
    }

    @Test fun noCompaniesFound() {
        show(SwitchOrganisationUi(rows = emptyList(), text = words, error = R.string.switch_org_not_a_member))
        rule.onNodeWithText(text(R.string.switch_org_empty_title)).assertIsDisplayed()
        scrollTo("switchOrganisation.error")
        rule.onNodeWithText(text(R.string.switch_org_not_a_member)).assertIsDisplayed()
    }

    @Test fun aListThatWasNotReadIsNotNoCompanies() {
        show(SwitchOrganisationUi(rows = emptyList(), text = words, notRead = true))
        rule.onNodeWithText(text(R.string.list_not_read_failed)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.switch_org_empty_title)).assertDoesNotExist()
    }

    @Test fun aRefusedSwitchSaysTheRulebooksWords() {
        show(SwitchOrganisationUi(rows = listOf(home), text = words, refusal = "Email info@projectplanner.us to unlock this organisation."))
        scrollTo("switchOrganisation.error")
        rule.onNodeWithText("Email info@projectplanner.us to unlock this organisation.").assertIsDisplayed()
    }

    @Test fun fromAGateItClosesWithClose() {
        show(SwitchOrganisationUi(rows = listOf(home), text = words), close = true)
        // iOS `.cancellationAction`: Close at the start of the bar, where Back would be (there is none).
        val close = rule.onNodeWithTag("switchOrganisation.close").fetchSemanticsNode().boundsInRoot
        val page = rule.onNodeWithTag("switchOrganisation.page").fetchSemanticsNode().boundsInRoot
        assertTrue(close.center.x < page.center.x)
        rule.onNodeWithTag("switchOrganisation.back").assertDoesNotExist()
        rule.onNodeWithTag("switchOrganisation.close").performClick()
        assertTrue(closed)
    }

    /** A gate's Close (17, growing up to 1.3× with the text) stays whole and pressable at the largest text, dark, small phone. */
    @Test fun fromAGateCloseStaysWholeUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            SwitchOrganisationContent(SwitchOrganisationUi(rows = listOf(home), text = words), onChoose = {}, onRefresh = {}, onClose = {})
        }) {
            rule.onNodeWithTag("switchOrganisation.close").assertUsable()
            rule.textOf("switchOrganisation.close").assertTextNotCut()
        }
    }

    /** The role, "Trial" and "Locked" beside each other where there is room, else under each other: each stays whole. */
    @Test fun trialAndLockedStayWholeUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            SwitchOrganisationContent(SwitchOrganisationUi(rows = listOf(locked.copy(role = "Administrator")), text = words), onChoose = {}, onRefresh = {})
        }) {
            scrollTo("switchOrganisation.row.orgF")
            rule.onNodeWithTag("switchOrganisation.row.orgF.trial", useUnmergedTree = true).assertTextNotCut()
            rule.onNodeWithTag("switchOrganisation.row.orgF.locked", useUnmergedTree = true).assertTextNotCut()
        }
    }
}
