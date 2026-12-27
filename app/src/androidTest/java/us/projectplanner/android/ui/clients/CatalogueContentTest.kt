package us.projectplanner.android.ui.clients

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.assertLiftedTile
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.subcontractors.FirmContent
import us.projectplanner.android.ui.subcontractors.FirmPersonUi
import us.projectplanner.android.ui.subcontractors.FirmUi
import us.projectplanner.android.ui.subcontractors.SubcontractorsContent
import us.projectplanner.android.ui.subcontractors.SubcontractorsUi
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.works.WorkRow
import us.projectplanner.android.ui.works.WorksKind

/** Clients, Job types and Sub contractors, drawn from plain states. */
@RunWith(AndroidJUnit4::class)
class CatalogueContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<String>()

    @Test fun clientsShowTheirCountAndCards() {
        val clients = listOf(ClientUi("c1", "Acme Homes", "01234 567890", null, "1 High Street"), ClientUi("c2", "Bolt Retail", null, null, null))
        rule.setContent { ClientsContent(PageState.Ready(clients), {}, { opened += it }) }
        rule.onNodeWithTag("clients.count").assertTextEquals("2")
        rule.onNodeWithText("01234 567890").assertIsDisplayed()
        rule.onNodeWithTag("clients.row.c2").performClick()
        assertEquals(listOf("c2"), opened)
    }

    @Test fun noClientsSaysSo() {
        rule.setContent { ClientsContent(PageState.Ready(emptyList()), {}, {}) }
        rule.onNodeWithText("No Clients Added Yet").assertIsDisplayed()
    }

    /** Known issue #1410: the rulebook's defaults stood there, counted, as the company's whole list. */
    @Test fun jobTypesThatWereNotReadAreNotTheWholeList() {
        rule.setContent { WithSignal(online = false) { JobTypesContent(PageState.Ready(listOf("CAT A", "Fit out"), unread = NotRead.WAITING), {}) } }
        rule.onNodeWithTag("jobTypes.notRead").assertIsDisplayed()
        rule.onNodeWithTag("jobTypes.row.CAT A").assertDoesNotExist()
        rule.onNodeWithTag("jobTypes.count").assertTextEquals("–")
    }

    /** Known issue #1221: a list this phone never read said "No Clients Added Yet" and 0. */
    @Test fun clientsThatWereNotReadAreNotNone() {
        rule.setContent { WithSignal(online = false) { ClientsContent(PageState.Ready(emptyList(), unread = NotRead.WAITING), {}, {}) } }
        rule.onNodeWithTag("clients.notRead").assertIsDisplayed()
        rule.onNodeWithTag("clients.notRead.title").assertTextEquals("Couldn’t load clients")
        rule.onNodeWithTag("clients.notRead.message").assertTextEquals("Check your connection and try again.")
        rule.onNodeWithTag("clients.empty").assertDoesNotExist()
        rule.onNodeWithTag("clients.count").assertTextEquals("–")
    }

    @Test fun firmsThatWereNotReadAreNotNone() {
        val none = PageState.Ready(SubcontractorsUi(emptyList(), canManage = true), unread = NotRead.FAILED)
        rule.setContent { SubcontractorsContent(none, {}, {}) }
        rule.onNodeWithTag("subcontractors.notRead").assertIsDisplayed()
        rule.onNodeWithTag("subcontractors.notRead.title").assertTextEquals("Couldn’t load sub contractors")
        rule.onNodeWithTag("subcontractors.empty").assertDoesNotExist()
        rule.onNodeWithTag("subcontractors.stat.firms.value", useUnmergedTree = true).assertTextEquals("–")
    }

    private val project = ClientJobUi(WorksKind.Projects, WorkRow(
        id = "p1", jobNumber = "P100", type = "CAT B", swatch = "blue", siteName = "Mill", client = "Acme Homes",
        address = "2 Mill Lane, LS1 2AB", manager = "Pat Lee", dates = "1 Dec 2026 – 20 Dec 2026", status = "active",
        progress = 37, deadline = "12 days left", deadlineTone = "soon",
    ))
    private val smallWork = ClientJobUi(WorksKind.SmallWorks, project.row.copy(id = "s1", jobNumber = "S7", manager = null))
    private val acme = PageState.Ready(ClientDetailUi(ClientUi("c1", "Acme", null, null, "1 High Street, SW1X 9HR"), listOf(project, smallWork)))

    /** Each job is the Projects list's card: number, type, site, client, address, managers, dates, progress and status. */
    @Test fun aClientListsTheirProjects() {
        val jobs = mutableListOf<ClientJobUi>()
        rule.setContent { ClientDetailContent(acme, {}, { jobs += it }) }
        rule.onNodeWithTag("clientDetails.name").assertTextEquals("Acme")
        rule.onNodeWithText("1 High Street, SW1X 9HR").assertIsDisplayed()
        rule.onNodeWithText("Projects and small works (2)").assertIsDisplayed()
        val card = "clientDetails.job.p1"
        rule.onNodeWithTag("clientDetails.page").performScrollToNode(hasTestTag(card))
        rule.onNodeWithTag(card).assertContentDescriptionContains("P100, Mill, CAT B", substring = true)
        for (text in listOf("P100", "CAT B", "Mill", "Acme Homes", "2 Mill Lane, LS1 2AB", "Pat Lee", "1 Dec 2026 – 20 Dec 2026", "37%", "Active")) {
            rule.onNode(hasText(text) and hasAnyAncestor(hasTestTag(card)), useUnmergedTree = true).assertExists()
        }
        rule.onNodeWithTag(card).performClick()
        rule.onNodeWithTag("clientDetails.page").performScrollToNode(hasTestTag("clientDetails.job.s1"))
        rule.onNodeWithTag("clientDetails.job.s1").performClick()
        assertEquals(listOf(project, smallWork), jobs)
    }

    /** A long name keeps its words whole beside the number, and all of the email shows (iOS `ClientCardView`). */
    @Test fun aClientsCardIsWholeUnderEachCondition() {
        val client = ClientUi("c1", "Example Construction", "020 7946 0001", "office@construction.example", "1 Sample Street, Exampleton")
        rule.showUnderEachCondition(content = { ClientsContent(PageState.Ready(listOf(client)), {}, {}) }) { condition ->
            rule.onNodeWithTag("clients.page").performScrollToNode(hasTestTag("clients.row.c1"))
            rule.onNodeWithTag("clients.row.c1").assertUsable()
            for (text in listOf("Example Construction", "020 7946 0001")) rule.onNodeWithText(text, useUnmergedTree = true).assertTextNotCut()
            fun layoutOf(text: String) = mutableListOf<TextLayoutResult>().also {
                rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(it)
            }.first()
            // One word with no space may take two lines, but every line of it is there.
            assertFalse("the email is cut", layoutOf("office@construction.example").multiParagraph.didExceedMaxLines)
            // Its light-mode green is 3.4:1 on the dark card.
            if (condition.dark) assertEquals(PPInk.GreenText, layoutOf("020 7946 0001").layoutInput.style.color)
        }
    }

    /** iOS `.lineLimit(2)`: an address too long for its two lines ends in "…", so nobody takes it for the whole of it. */
    @Test fun aLongAddressEndsInDots() {
        val address = "Ground Floor Reception, Unit 14, The Example Business Park, 100 Sample Street, Upper Exampleton, West Sampleshire, EX1 1AA"
        val client = ClientUi("c1", "Example Construction", null, null, address)
        rule.showUnderEachCondition(content = { ClientsContent(PageState.Ready(listOf(client)), {}, {}) }) {
            rule.onNodeWithTag("clients.page").performScrollToNode(hasTestTag("clients.row.c1"))
            rule.onNodeWithText(address, useUnmergedTree = true).assertTextMatchesIosLimit(2, ellipsis = true)
        }
    }

    @Test fun aClientsPageUnderEachCondition() {
        rule.showUnderEachCondition(content = { ClientDetailContent(acme, {}, {}) }) {
            rule.onNodeWithTag("clientDetails.edit").assertDoesNotExist()
            for (tag in listOf("name", "projects", "job.p1", "job.s1")) {
                rule.onNodeWithTag("clientDetails.page").performScrollToNode(hasTestTag("clientDetails.$tag"))
                rule.onNodeWithTag("clientDetails.$tag").assertUsable()
            }
        }
    }

    @Test fun jobTypesAreListed() {
        rule.setContent { JobTypesContent(PageState.Ready(listOf("CAT A", "Fit out")), {}) }
        rule.onNodeWithText("Job Types Management").assertIsDisplayed()
        rule.onNodeWithTag("jobTypes.count").assertTextEquals("2")
        rule.onNodeWithTag("jobTypes.row.Fit out").assertIsDisplayed()
    }

    /** A page the rulebook refuses (`canOpenClients` / `canOpenJobTypes` false) closes once, and draws nothing of its own. */
    @Test fun aRefusedPageClosesOnce() {
        var locked by mutableStateOf(false)
        var closed = 0
        rule.setContent { ClosesWhenLocked(locked) { closed++ } }
        rule.runOnIdle { assertEquals(0, closed) }
        locked = true
        rule.runOnIdle { assertEquals(1, closed) }
    }

    /** No rulebook answer for who may open the page: it says so, under each phone condition. */
    @Test fun noGateAnswerSaysSoUnderEachCondition() {
        var page by mutableStateOf("clients")
        rule.showUnderEachCondition(content = {
            when (page) {
                "clients" -> ClientsContent(PageState.RulesUnavailable, {}, {})
                "clientDetails" -> ClientDetailContent(PageState.RulesUnavailable, {}, {})
                else -> JobTypesContent(PageState.RulesUnavailable, {})
            }
        }) {
            listOf("clients", "clientDetails", "jobTypes").forEach { tag ->
                rule.runOnIdle { page = tag }
                rule.onNodeWithTag("$tag.rulesUnavailable").assertUsable().assertTextNotCut()
                rule.onNodeWithText("Couldn't load the rules", substring = true).assertIsDisplayed()
                rule.onNodeWithTag("$tag.count").assertDoesNotExist()
            }
            rule.runOnIdle { page = "clients" }
        }
    }

    private val firm = FirmUi("s1", "Sparks Ltd", "Electrical", null, "2 Low Road", listOf(FirmPersonUi("p1", "Bob Bee", "Electrician", null)))

    @Test fun firmsShowTheirOperatives() {
        rule.setContent { SubcontractorsContent(PageState.Ready(SubcontractorsUi(listOf(firm), canManage = true)), {}, { opened += it }) }
        rule.onNodeWithText("YOUR SUB CONTRACTORS").assertIsDisplayed()
        rule.onNodeWithText("Bob Bee").assertIsDisplayed()
        rule.onNodeWithTag("subcontractors.row.s1").performClick()
        assertEquals(listOf("s1"), opened)
    }

    /** iOS `emptyState` (SubcontractorsView.swift:194): the big lifted tile over the words. */
    @Test fun anEmptyFirmListHasTheIphonesTile() {
        rule.setContent { SubcontractorsContent(PageState.Ready(SubcontractorsUi(emptyList(), canManage = true)), {}, {}) }
        rule.assertLiftedTile("subcontractors.empty", PPFamily.Trade, on = PPInk.Card)
    }

    /** Known issue #1678: a search or a trade without a match said "No sub contractors yet". The iPhone's words (`ListNotRead`). */
    @Test fun aSearchWithoutAFirmIsNotAnEmptyList() {
        rule.setContent { SubcontractorsContent(PageState.Ready(SubcontractorsUi(listOf(firm), canManage = true, shown = emptyList())), {}, {}, query = "zz") }
        rule.onNodeWithTag("subcontractors.noMatch").assertIsDisplayed()
        rule.onNodeWithText("No sub contractors match your search.").assertIsDisplayed()
        rule.onNodeWithText("Try another word.").assertIsDisplayed()
        rule.onNodeWithTag("subcontractors.empty").assertDoesNotExist()
    }

    @Test fun aFirmShowsItsContact() {
        rule.setContent { FirmContent(PageState.Ready(firm), {}) }
        rule.onNodeWithTag("firm.name").assertTextEquals("Sparks Ltd")
        rule.onNodeWithText("Not set").assertIsDisplayed()
        rule.onNodeWithText("2 Low Road").assertIsDisplayed()
    }
}
