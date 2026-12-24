package us.projectplanner.android.ui.clients

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.JobTypesList
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.subcontractors.FirmContent
import us.projectplanner.android.ui.subcontractors.FirmPersonUi
import us.projectplanner.android.ui.subcontractors.FirmUi
import us.projectplanner.android.ui.subcontractors.SubcontractorsContent
import us.projectplanner.android.ui.subcontractors.SubcontractorsUi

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

    @Test fun aClientListsTheirProjects() {
        val jobs = mutableListOf<ClientJobUi>()
        val job = ClientJobUi("p1", "projects", "P1 · Mill", null)
        rule.setContent { ClientDetailContent(PageState.Ready(ClientDetailUi(ClientUi("c1", "Acme Homes", null, null, null), listOf(job))), {}, { jobs += it }) }
        rule.onNodeWithTag("clientDetails.name").assertTextEquals("Acme Homes")
        rule.onNodeWithText("Projects (1)").assertIsDisplayed()
        rule.onNodeWithTag("clientDetails.job.p1").performClick()
        assertEquals(listOf(job), jobs)
    }

    @Test fun jobTypesAreListed() {
        rule.setContent { JobTypesContent(PageState.Ready(JobTypesList(listOf("CAT A", "Fit out"), emptySet())), {}) }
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

    @Test fun aFirmShowsItsContact() {
        rule.setContent { FirmContent(PageState.Ready(firm), {}) }
        rule.onNodeWithTag("firm.name").assertTextEquals("Sparks Ltd")
        rule.onNodeWithText("Not set").assertIsDisplayed()
        rule.onNodeWithText("2 Low Road").assertIsDisplayed()
    }
}
