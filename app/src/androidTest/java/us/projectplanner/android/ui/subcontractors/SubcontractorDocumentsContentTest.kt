package us.projectplanner.android.ui.subcontractors

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FirmDocumentKind
import us.projectplanner.android.data.FirmDocumentRow
import us.projectplanner.android.data.FirmDocuments
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.SubcontractorDocument
import us.projectplanner.android.rulebook.SubcontractorDocumentExpiry
import us.projectplanner.android.ui.components.PageState

/** A firm's Insurance and RAMS documents (parity A46, wave 6 slice 4a), drawn from plain states. */
@RunWith(AndroidJUnit4::class)
class SubcontractorDocumentsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val firm = FirmUi("s1", "Sparks Ltd", "Electrical", null, null, emptyList())
    private val cover = SubcontractorDocument("d1", "organizations/o/subcontractors/s1/documents/u_1.pdf", "Cover.pdf", "application/pdf", 1, "u", "2027-01-01")
    private val documents = FirmDocuments(
        kinds = listOf(
            FirmDocumentKind("insurance", "Insurance", listOf(FirmDocumentRow(cover, SubcontractorDocumentExpiry("expiringSoon", "Expires in 21 days")))),
            FirmDocumentKind("rams", "RAMS", emptyList()),
        ),
        emptyText = "No documents uploaded yet.",
        expiryLabel = "Expiry date (optional)",
    )

    private val calls = mutableListOf<String>()

    private fun section(gate: ActionGate = ActionGate.Enabled, message: String? = null, docs: FirmDocumentsState = FirmDocumentsState.Ready(documents)) = DocumentsSectionUi(
        documents = docs,
        state = DocumentsUiState(gate = gate, message = message),
        onUpload = { kind, _ -> calls += "upload:$kind" },
        onView = { calls += "view:${it.id}" },
        onEditExpiry = { _, d -> calls += "expiry:${d.id}" },
        onRemove = { _, d -> calls += "remove:${d.id}" },
        onRetry = { calls += "retry" },
    )

    private fun scrollTo(tag: String) = rule.onNodeWithTag("firm.page").performScrollToNode(hasTestTag(tag))

    @Test fun documentsShowTheRulebooksWordsAndActions() {
        rule.setContent { FirmContent(PageState.Ready(firm), {}, section(message = "Not uploaded — a.pdf: This file is empty.")) }
        scrollTo("firm.documents.rams.empty")
        rule.onNodeWithText("INSURANCE · 1").assertIsDisplayed()
        rule.onNodeWithTag("firm.documents.row.d1.expiry", useUnmergedTree = true).assertTextEquals("Expires in 21 days")
        rule.onNodeWithTag("firm.documents.rams.empty").assertTextEquals("No documents uploaded yet.")
        rule.onNodeWithTag("firm.documents.upload.rams").performClick()
        rule.onNodeWithTag("firm.documents.row.d1.menu", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("firm.documents.row.d1.remove").performClick()
        assertEquals(listOf("upload:rams", "remove:d1"), calls)
        scrollTo("firm.documents.message")
        rule.onNodeWithTag("firm.documents.message").assertTextEquals("Not uploaded — a.pdf: This file is empty.")
    }

    @Test fun offlineTheActionsAreGreyedWithTheRulebooksMessage() {
        rule.setContent { FirmContent(PageState.Ready(firm), {}, section(gate = ActionGate.Disabled("Connect to the internet to change this"))) }
        scrollTo("firm.documents.offline")
        rule.onNodeWithTag("firm.documents.offline").assertTextEquals("Connect to the internet to change this")
        rule.onNodeWithTag("firm.documents.upload.insurance").assertIsNotEnabled()
    }

    @Test fun noRulebookAnswerOffersTryAgain() {
        rule.setContent { FirmContent(PageState.Ready(firm), {}, section(docs = FirmDocumentsState.RulesUnavailable)) }
        scrollTo("firm.documents.retry")
        rule.onNodeWithTag("firm.documents.retry").performClick()
        assertEquals(listOf("retry"), calls)
    }

    /** 1.188.0 (point 73): the company's creator with no admin mark reads them; nothing on the page changes one, nor says why not. */
    @Test fun whoMayOnlyReadThemSeesThemAndOpensThemAndChangesNothing() {
        var gate by mutableStateOf<ActionGate>(ActionGate.Enabled)
        rule.setContent { FirmContent(PageState.Ready(firm), {}, section(gate = gate, docs = FirmDocumentsState.Ready(documents, mayChange = false))) }
        scrollTo("firm.documents.rams.empty")
        rule.onNodeWithText("INSURANCE · 1").assertIsDisplayed()
        rule.onNodeWithTag("firm.documents.row.d1.expiry", useUnmergedTree = true).assertTextEquals("Expires in 21 days")
        listOf("insurance", "rams").forEach { rule.onNodeWithTag("firm.documents.upload.$it").assertDoesNotExist() }
        rule.onNodeWithTag("firm.documents.row.d1.menu", useUnmergedTree = true).performClick()
        listOf("editExpiry", "remove").forEach { rule.onNodeWithTag("firm.documents.row.d1.$it").assertDoesNotExist() }
        rule.onNodeWithTag("firm.documents.row.d1.view").performClick()
        assertEquals(listOf("view:d1"), calls)
        listOf(ActionGate.Disabled("Connect to the internet to change this"), ActionGate.RulesUnavailable).forEach {
            gate = it
            rule.waitForIdle()
            rule.onNodeWithTag("firm.documents.offline").assertDoesNotExist()
            rule.onNodeWithTag("firm.documents.gate.rulesUnavailable").assertDoesNotExist()
        }
    }

    @Test fun hiddenForPeopleWithoutThePage() {
        rule.setContent { FirmContent(PageState.Ready(firm), {}, section(docs = FirmDocumentsState.Hidden)) }
        rule.onNodeWithText("INSURANCE · 1").assertDoesNotExist()
    }
}
