package us.projectplanner.android.ui.clients

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.data.JobTypesList
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * What the owner taps on Clients and Job types (parity A45): New Client, Edit, Delete, and a job type added and deleted.
 * Words as iOS `CreateClientView`, `EditClientView`, `JobTypesManagementView` and `AddJobTypeView`.
 */
@RunWith(AndroidJUnit4::class)
class ClientEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val offline = "Connect to the internet to change this"
    private val row = JsonObject(mapOf("id" to JsonPrimitive("c1"), "name" to JsonPrimitive("Acme Homes")))
    private val acme = ClientUi("c1", "Acme Homes", null, null, null, row)
    private val types = PageState.Ready(JobTypesList(listOf("CAT A", "Heritage"), setOf("Heritage")))
    private val editing = ClientEditorUi("c1", row, ClientInput("Acme Homes", "office@acme.test", "020", "1 High St"))

    @Test fun newClientOpensFromTheBarAndFromAnEmptyList() {
        var opened = 0
        var clients by mutableStateOf(listOf(acme))
        rule.setContent { ClientsContent(PageState.Ready(clients), {}, {}, onNew = { opened++ }) }
        rule.onNodeWithTag("clients.new").performClick()
        rule.onNodeWithTag("clients.createFirst").assertDoesNotExist()
        rule.runOnIdle { clients = emptyList() }
        rule.onNodeWithTag("clients.createFirst").performClick()
        assertEquals(2, opened)
    }

    @Test fun editOpensWithTheClientsRow() {
        val opened = mutableListOf<JsonObject>()
        rule.setContent { ClientDetailContent(PageState.Ready(ClientDetailUi(acme, emptyList())), {}, {}, onEdit = { opened += it }) }
        rule.onNodeWithTag("clientDetails.edit").performClick()
        assertEquals(listOf(row), opened)
    }

    @Test fun aNewClientIsTypedAndCreated() {
        var ui by mutableStateOf(ClientEditorUi("NEW", null, ClientInput()))
        var saves = 0
        rule.setContent { ClientEditorContent(ui, onSave = { saves++ }, onChange = { ui = ui.copy(input = it) }) }
        rule.onNodeWithText("New Client").assertIsDisplayed()
        rule.onNodeWithTag("clientEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("clientEditor.name").performTextInput("Bolt Retail")
        rule.onNodeWithTag("clientEditor.phone").performTextInput("020")
        rule.onNodeWithTag("clientEditor.save").assertIsEnabled().performClick()
        assertEquals(ClientInput(name = "Bolt Retail", phone = "020"), ui.input)
        assertEquals(1, saves)
        rule.onNodeWithTag("clientEditor.delete").assertDoesNotExist()
    }

    @Test fun deleteIsThereOnlyForSomebodyWhoMay() {
        var may by mutableStateOf(true)
        var deletes = 0
        rule.setContent { ClientEditorContent(editing, onDelete = if (may) ({ deletes++ }) else null) }
        rule.onNodeWithText("Edit Client").assertIsDisplayed()
        rule.onNodeWithTag("clientEditor.page").performScrollToNode(hasTestTag("clientEditor.delete"))
        rule.onNodeWithTag("clientEditor.delete").performClick()
        assertEquals(1, deletes)
        rule.runOnIdle { may = false }
        rule.onNodeWithTag("clientEditor.delete").assertDoesNotExist()
        rule.onNodeWithText("Save Changes").assertExists()
    }

    @Test fun offlineTheFormSaysWhy() {
        rule.setContent { ClientEditorContent(editing.copy(blocked = offline), onDelete = {}) }
        rule.onNodeWithText(offline).assertIsDisplayed()
        rule.onNodeWithTag("clientEditor.page").performScrollToNode(hasTestTag("clientEditor.save"))
        rule.onNodeWithTag("clientEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("clientEditor.page").performScrollToNode(hasTestTag("clientEditor.delete"))
        rule.onNodeWithTag("clientEditor.delete").assertIsNotEnabled()
    }

    @Test fun deleteAsksInTheIPhonesWords() {
        var deleted = 0
        rule.setContent { ClientDeleteConfirm("Acme Homes", onDelete = { deleted++ }, onCancel = {}) }
        rule.onNodeWithText("Are you sure you want to delete Acme Homes? This action cannot be undone.").assertIsDisplayed()
        rule.onNodeWithTag("clientEditor.deleteConfirm.delete").performClick()
        assertEquals(1, deleted)
    }

    @Test fun theAlertsSayWhatHappened() {
        var alert by mutableStateOf<ClientAlert>(ClientAlert.Created("Acme Homes"))
        var retries = 0
        rule.setContent { ClientAlertDialog(alert, onDismiss = {}, onRetry = { retries++ }) }
        rule.onNodeWithTag("client.alert.message").assertTextEquals("Client 'Acme Homes' has been created successfully!")
        rule.runOnIdle { alert = ClientAlert.NotSaved("This was deleted on another device.") }
        rule.onNodeWithTag("client.alert.title").assertTextEquals("Could not save client")
        rule.runOnIdle { alert = ClientAlert.RulesUnavailable {} }
        rule.onNodeWithTag("client.alert.message").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("client.alert.retry").performClick()
        assertEquals(1, retries)
    }

    /** iOS: swipe and Delete, no question. A name that would come back (a default, or one on a job) has no "…". */
    @Test fun aJobTypeIsDeletedFromItsRow() {
        val removed = mutableListOf<String>()
        rule.setContent { JobTypesContent(types, {}, onRemove = { removed += it }) }
        rule.onNodeWithTag("jobTypes.more.CAT A").assertDoesNotExist()
        rule.onNodeWithTag("jobTypes.more.Heritage").performClick()
        rule.onNodeWithTag("jobTypes.delete.Heritage").performClick()
        assertEquals(listOf("Heritage"), removed)
    }

    @Test fun offlineJobTypesSayWhyAndStayGrey() {
        rule.setContent { JobTypesContent(types, {}, JobTypesEditUi(blocked = offline)) }
        rule.onNodeWithText(offline).assertIsDisplayed()
        rule.onNodeWithTag("jobTypes.add").assertIsNotEnabled()
        rule.onNodeWithTag("jobTypes.more.Heritage").assertIsNotEnabled()
    }

    @Test fun aJobTypeIsTypedAndAdded() {
        var ui by mutableStateOf(JobTypesEditUi(adding = ""))
        var created = 0
        rule.setContent { AddJobTypeContent(ui, onType = { ui = ui.copy(adding = it) }, onCreate = { created++ }) }
        rule.onNodeWithTag("addJobType.create").assertIsNotEnabled()
        rule.onNodeWithTag("addJobType.name").performTextInput("Roofing")
        rule.onNodeWithTag("addJobType.create").assertIsEnabled().performClick()
        assertEquals("Roofing" to 1, ui.adding to created)
        rule.runOnIdle { ui = ui.copy(addProblem = JobTypeProblem.AlreadyThere) }
        rule.onNodeWithTag("addJobType.error").assertTextEquals("This job type already exists")
    }

    @Test fun theFormsUnderEachCondition() {
        var page by mutableStateOf("edit")
        rule.showUnderEachCondition(content = {
            when (page) {
                "edit" -> ClientEditorContent(editing.copy(blocked = offline), onDelete = {})
                "add" -> AddJobTypeContent(JobTypesEditUi(adding = "Roofing", addProblem = JobTypeProblem.AlreadyThere))
                else -> JobTypesContent(types, {})
            }
        }) {
            rule.onNodeWithTag("clientEditor.cancel").assertUsable()
            for (tag in listOf("name", "email", "phone", "address", "save", "delete")) {
                rule.onNodeWithTag("clientEditor.page").performScrollToNode(hasTestTag("clientEditor.$tag"))
                rule.onNodeWithTag("clientEditor.$tag").assertUsable()
            }
            rule.textOf("clientEditor.delete").assertTextNotCut()
            rule.runOnIdle { page = "add" }
            rule.onNodeWithTag("addJobType.done").assertUsable()
            for (tag in listOf("name", "error", "create")) rule.onNodeWithTag("addJobType.$tag").assertUsable()
            rule.textOf("addJobType.create").assertTextNotCut()
            rule.runOnIdle { page = "types" }
            rule.onNodeWithTag("jobTypes.add").assertUsable()
            rule.onNodeWithTag("jobTypes.more.Heritage").assertUsable()
            rule.runOnIdle { page = "edit" }
        }
    }
}
