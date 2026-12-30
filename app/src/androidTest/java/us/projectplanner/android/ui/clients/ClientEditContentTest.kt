package us.projectplanner.android.ui.clients

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ClientEditing
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.data.ClientSave
import us.projectplanner.android.data.JobTypeSave
import us.projectplanner.android.data.JobTypesEditing
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.works.WorkRow
import us.projectplanner.android.ui.works.WorksKind

/**
 * What the owner taps on Clients and Job types (parity A45): New Client, Edit, Delete, and a job type added and deleted.
 * Words as iOS `CreateClientView`, `EditClientView`, `JobTypesManagementView` and `AddJobTypeView`.
 */
@RunWith(AndroidJUnit4::class)
class ClientEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val offline = "Connect to the internet to change this"
    private val row = JsonObject(mapOf("id" to JsonPrimitive("c1"), "name" to JsonPrimitive("Acme Homes")))
    private val acme = ClientUi("c1", "Acme Homes", null, null, null, row)
    private val types = PageState.Ready(listOf("CAT A", "Heritage"))
    private val editing = ClientEditorUi("c1", row, ClientInput("Acme Homes", "office@acme.test", "020", "1 High St"))

    /** Every delete goes through and is noted. */
    private class Deleting : ClientEditing {
        val deleted = mutableListOf<String>()
        override val connection = MutableStateFlow(true)
        override suspend fun blocked(): ClientSave? = null
        override fun newClientId() = "NEW"
        override suspend fun create(session: Session, user: JsonObject, id: String, input: ClientInput) = error("not here")
        override suspend fun edit(session: Session, user: JsonObject, opened: JsonObject, input: ClientInput) = error("not here")
        override suspend fun delete(session: Session, user: JsonObject, id: String): ClientSave { deleted += id; return ClientSave.Saved(id) }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test", timeZone = "Europe/London",
        permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun controller(editing: ClientEditing) =
        ClientEditorController(editing, CoroutineScope(Dispatchers.Unconfined), session, user = { JsonObject(emptyMap()) })

    private fun scrollTo(tag: String) = rule.onNodeWithTag("clientEditor.page").performScrollToNode(hasTestTag(tag))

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

    /** iOS `canSave`: without a signal New, Create Client and Edit are grey, and the page says why; with one they work again. */
    @Test fun offlineTheButtonsOnThePagesAreGreyAndSayWhy() {
        val deleting = Deleting()
        var answer: ClientSave? = ClientSave.OnlineOnly(offline)
        val signal = MutableStateFlow(false)
        val c = controller(object : ClientEditing by deleting {
            override val connection = signal
            override suspend fun blocked() = answer
        })
        var page by mutableStateOf(0)
        rule.setContent {
            when (page) {
                0 -> ClientsPage(PageState.Ready(listOf(acme)), c, onBack = {}, onClient = {})
                1 -> ClientsPage(PageState.Ready(emptyList()), c, onBack = {}, onClient = {})
                2 -> ClientDetailPage(PageState.Ready(ClientDetailUi(acme, emptyList())), c, PageGate.Open, onBack = {}, onJob = {})
                // Clients that were not read: New is grey there too, so the page says why.
                else -> ClientsPage(PageState.Ready(emptyList(), offline = true, unread = NotRead.WAITING), c, onBack = {}, onClient = {})
            }
        }
        val grey = listOf(listOf("clients.new"), listOf("clients.new", "clients.createFirst"), listOf("clientDetails.edit"), listOf("clients.new"))
        grey.forEachIndexed { index, buttons ->
            rule.runOnIdle { page = index }
            rule.onNodeWithText(offline).assertIsDisplayed()
            buttons.forEach { rule.onNodeWithTag(it).assertIsNotEnabled() }
        }
        rule.runOnIdle { answer = null; signal.value = true }
        grey.forEachIndexed { index, buttons ->
            rule.runOnIdle { page = index }
            rule.onNodeWithText(offline).assertDoesNotExist()
            buttons.forEach { rule.onNodeWithTag(it).assertIsEnabled() }
        }
    }

    @Test fun aNewClientIsTypedAndCreated() {
        var ui by mutableStateOf(ClientEditorUi("NEW", null, ClientInput()))
        var saves = 0
        rule.setContentWithoutKeyboard { ClientEditorContent(ui, onSave = { saves++ }, onChange = { ui = ui.copy(input = it) }) }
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
        var gate by mutableStateOf(PageGate.Open)
        var deletes = 0
        rule.setContent { ClientEditorContent(editing, deleteGate = gate, onDelete = { deletes++ }) }
        rule.onNodeWithText("Edit Client").assertIsDisplayed()
        scrollTo("clientEditor.delete")
        rule.onNodeWithTag("clientEditor.delete").performClick()
        assertEquals(1, deletes)
        for (closed in listOf(PageGate.Locked, PageGate.Asking)) {
            rule.runOnIdle { gate = closed }
            rule.onNodeWithTag("clientEditor.delete").assertDoesNotExist()
            rule.onNodeWithTag("clientEditor.delete.rulesUnavailable").assertDoesNotExist()
            rule.onNodeWithText("Save Changes").assertExists()
        }
    }

    /** No answer from `canDeleteClient`: the form says so where Delete would be, then has Delete once it answers. */
    @Test fun noAnswerAboutDeleteSaysSo() {
        val c = controller(Deleting()).apply { openEdit(row) }
        var gate by mutableStateOf(PageGate.Unanswered)
        rule.setContent { ClientDetailPage(PageState.Loading, c, gate, onBack = {}, onJob = {}) }
        scrollTo("clientEditor.delete.rulesUnavailable")
        rule.onNodeWithTag("clientEditor.delete.rulesUnavailable").assertIsDisplayed().assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("clientEditor.delete").assertDoesNotExist()
        rule.runOnIdle { gate = PageGate.Open }
        rule.onNodeWithTag("clientEditor.delete.rulesUnavailable").assertDoesNotExist()
        scrollTo("clientEditor.delete")
        rule.runOnIdle { c.cancel(); c.openNew() }
        rule.onNodeWithTag("clientEditor.delete").assertDoesNotExist()
    }

    /** Edit, type another name, Delete: the question names the stored client (iOS `client.name`), and their page closes. */
    @Test fun deleteAsksAboutTheStoredClientAndClosesThePage() {
        val deleting = Deleting()
        val c = controller(deleting)
        var closed = 0
        rule.setContentWithoutKeyboard { ClientDetailPage(PageState.Ready(ClientDetailUi(acme, emptyList())), c, PageGate.Open, onBack = { closed++ }, onJob = {}) }
        rule.onNodeWithTag("clientDetails.edit").performClick()
        rule.onNodeWithTag("clientEditor.name").performTextReplacement("Somebody Else")
        scrollTo("clientEditor.delete")
        rule.onNodeWithTag("clientEditor.delete").performClick()
        assertEquals("not before the answer", emptyList<String>(), deleting.deleted)
        rule.onNodeWithText("Are you sure you want to delete Acme Homes? This action cannot be undone.").assertIsDisplayed()
        rule.onNodeWithTag("clientEditor.deleteConfirm.delete").performClick()
        rule.runOnIdle { assertEquals(listOf("c1") to 1, deleting.deleted to closed) }
    }

    /** iOS presents New Client over the list, which stays where it was scrolled to. */
    @Test fun theClientsListComesBackWhereItWasAfterTheForm() {
        val c = controller(Deleting())
        rule.setContent { ClientsPage(PageState.Ready(List(40) { ClientUi("c$it", "Client $it", null, null, null) }), c, onBack = {}, onClient = {}) }
        rule.onNodeWithTag("clients.page").performScrollToNode(hasTestTag("clients.row.c30"))
        rule.runOnIdle { c.openNew() }
        rule.onNodeWithTag("clients.page").assertDoesNotExist()
        rule.onNodeWithTag("clientEditor.cancel").performClick()
        rule.onNodeWithTag("clients.row.c30").assertIsDisplayed()
    }

    /** iOS presents Edit Client over the page, which stays where it was scrolled to. */
    @Test fun theClientsPageComesBackWhereItWasAfterTheForm() {
        val c = controller(Deleting())
        val jobs = List(40) {
            ClientJobUi(WorksKind.Projects, WorkRow(
                id = "p$it", jobNumber = "P$it", type = "CAT B", swatch = "blue", siteName = "Mill $it", client = "Acme Homes", address = "2 Mill Lane",
                manager = null, dates = "1 Dec 2026 – 20 Dec 2026", status = "active", progress = 37, deadline = "12 days left", deadlineTone = "soon",
            ))
        }
        rule.setContent { ClientDetailPage(PageState.Ready(ClientDetailUi(acme, jobs)), c, PageGate.Open, onBack = {}, onJob = {}) }
        rule.onNodeWithTag("clientDetails.page").performScrollToNode(hasTestTag("clientDetails.job.p30"))
        rule.runOnIdle { c.openEdit(row) }
        rule.onNodeWithTag("clientDetails.page").assertDoesNotExist()
        rule.onNodeWithTag("clientEditor.cancel").performClick()
        rule.onNodeWithTag("clientDetails.job.p30").assertIsDisplayed()
    }

    /** iOS presents New Job Type over the list, which stays where it was scrolled to. */
    @Test fun theJobTypesComeBackWhereTheyWereAfterTheForm() {
        val names = List(40) { "Type $it" }
        val nothingSaved = object : JobTypesEditing {
            override val connection = MutableStateFlow(true)
            override suspend fun blocked(): JobTypeSave? = null
            override suspend fun add(session: Session, name: String, shown: List<String>): JobTypeSave = error("not here")
            override suspend fun remove(session: Session, name: String, jobs: Live?): JobTypeSave = error("not here")
        }
        val c = JobTypesController(nothingSaved, CoroutineScope(Dispatchers.Unconfined), session, shown = { names }, jobs = { null })
        rule.setContent { JobTypesPage(PageState.Ready(names), c, onBack = {}) }
        rule.onNodeWithTag("jobTypes.page").performScrollToNode(hasTestTag("jobTypes.more.Type 30"))
        rule.onNodeWithTag("jobTypes.add").performClick()
        rule.onNodeWithTag("jobTypes.page").assertDoesNotExist()
        rule.onNodeWithTag("addJobType.done").performClick()
        rule.onNodeWithTag("jobTypes.more.Type 30").assertIsDisplayed()
    }

    @Test fun offlineTheFormSaysWhy() {
        rule.setContent { ClientEditorContent(editing.copy(blocked = offline), deleteGate = PageGate.Open) }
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
        rule.onNodeWithTag("client.alert.title").assertTextEquals("Not saved")
        rule.runOnIdle { alert = ClientAlert.RulesUnavailable({}) }
        rule.onNodeWithTag("client.alert.message").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("client.alert.retry").performClick()
        assertEquals(1, retries)
        // Their form has closed: the alert names the client and there is nothing to try again.
        rule.runOnIdle { alert = ClientAlert.NotSaved("This was deleted on another device.", "Acme Homes") }
        rule.onNodeWithTag("client.alert.title").assertTextEquals("Not saved: Acme Homes")
        rule.runOnIdle { alert = ClientAlert.NotDeleted("Missing permissions.") }
        rule.onNodeWithTag("client.alert.title").assertTextEquals("Not deleted")
        rule.runOnIdle { alert = ClientAlert.RulesUnavailable(retry = null, "Acme Homes") }
        rule.onNodeWithTag("client.alert.title").assertTextEquals("Acme Homes")
        rule.onNodeWithTag("client.alert.retry").assertDoesNotExist()
        rule.onNodeWithTag("client.alert.ok").assertExists()
    }

    /** Web `JobTypesScreen`: "Delete" on a row asks; Cancel leaves the name, the question's Delete takes it off. */
    @Test fun aJobTypeIsDeletedOnlyOnceTheQuestionIsAnswered() {
        val removed = mutableListOf<String>()
        val editing = object : JobTypesEditing {
            override val connection = MutableStateFlow(true)
            override suspend fun blocked(): JobTypeSave? = null
            override suspend fun add(session: Session, name: String, shown: List<String>): JobTypeSave = error("nothing is added here")
            override suspend fun remove(session: Session, name: String, jobs: Live?): JobTypeSave {
                if (name == "CAT A") return JobTypeSave.Stays("\"CAT A\" was not deleted", "This is a standard job type. It always stays in the list.")
                removed += name
                return JobTypeSave.Saved
            }
        }
        val c = JobTypesController(editing, CoroutineScope(Dispatchers.Unconfined), session, shown = { listOf("CAT A", "Heritage") }, jobs = { null })
        rule.setContent { JobTypesPage(types, c, onBack = {}) }
        fun askToDelete(name: String = "Heritage") {
            rule.onNodeWithTag("jobTypes.more.$name").performClick()
            rule.onNodeWithTag("jobTypes.delete.$name").performClick()
            rule.onNodeWithTag("jobTypes.deleteConfirm").assertTextEquals("Delete “$name”?")
        }
        askToDelete()
        rule.onNodeWithTag("jobTypes.deleteConfirm.cancel").performClick()
        rule.onNodeWithTag("jobTypes.deleteConfirm").assertDoesNotExist()
        assertEquals(emptyList<String>(), removed)
        askToDelete()
        rule.onNodeWithTag("jobTypes.deleteConfirm.delete").performClick()
        rule.onNodeWithTag("jobTypes.deleteConfirm").assertDoesNotExist()
        assertEquals(listOf("Heritage"), removed)
        // Point 132: one that would only come back stays, and an alert says why until OK.
        askToDelete("CAT A")
        rule.onNodeWithTag("jobTypes.deleteConfirm.delete").performClick()
        rule.onNodeWithText("\"CAT A\" was not deleted").assertIsDisplayed()
        rule.onNodeWithTag("jobTypes.alert.message").assertTextEquals("This is a standard job type. It always stays in the list.")
        rule.onNodeWithTag("jobTypes.alert.ok").performClick()
        rule.onNodeWithTag("jobTypes.alert.message").assertDoesNotExist()
        assertEquals(listOf("Heritage"), removed)
    }

    /** Delete is on every row: a default or a name on a job too, which then stays and says why (point 132). */
    @Test fun aJobTypeIsDeletedFromItsRow() {
        val removed = mutableListOf<String>()
        rule.setContent { JobTypesContent(types, {}, onRemove = { removed += it }) }
        for (name in listOf("CAT A", "Heritage")) {
            rule.onNodeWithTag("jobTypes.more.$name").performClick()
            rule.onNodeWithTag("jobTypes.delete.$name").performClick()
        }
        assertEquals(listOf("CAT A", "Heritage"), removed)
    }

    /** The iPhone's header and bar are over the list: down a long one "Add Job Type" is still there. */
    @Test fun addStaysInSightDownTheJobTypes() {
        var adds = 0
        val many = PageState.Ready((1..30).map { "Type $it" })
        rule.setContent { Box(Modifier.height(400.dp)) { JobTypesContent(many, {}, onAdd = { adds++ }) } }
        rule.onNodeWithTag("jobTypes.page").performScrollToNode(hasTestTag("jobTypes.more.Type 30"))
        rule.onNodeWithTag("jobTypes.more.Type 30").assertIsDisplayed()
        rule.onNodeWithTag("jobTypes.count").assertIsDisplayed()
        rule.onNodeWithTag("jobTypes.add").assertIsDisplayed().performClick()
        assertEquals(1, adds)
    }

    /** iOS `AddJobTypeView`'s Done is in the bar, which stays. */
    @Test fun doneStaysInSightDownTheNewJobType() {
        var done = 0
        rule.setContent { Box(Modifier.height(200.dp)) { AddJobTypeContent(JobTypesEditUi(adding = "Roofing"), onDone = { done++ }) } }
        rule.onNodeWithTag("addJobType.page").performScrollToNode(hasTestTag("addJobType.create"))
        rule.onNodeWithTag("addJobType.create").assertIsDisplayed()
        rule.onNodeWithTag("addJobType.done").assertIsDisplayed().performClick()
        assertEquals(1, done)
    }

    @Test fun offlineJobTypesSayWhyAndStayGrey() {
        rule.setContent { JobTypesContent(types, {}, JobTypesEditUi(blocked = offline)) }
        rule.onNodeWithText(offline).assertIsDisplayed()
        rule.onNodeWithTag("jobTypes.add").assertIsNotEnabled()
        rule.onNodeWithTag("jobTypes.more.Heritage").assertIsNotEnabled()
    }

    /** Not added once its form had closed: the alert names the job type. */
    @Test fun aJobTypeNotAddedLateIsNamed() {
        var closed = 0
        rule.setContent { JobTypeNotAddedDialog(JobTypeNotAdded("Roofing", JobTypeProblem.AlreadyThere)) { closed++ } }
        rule.onNodeWithText("Could not add job type: Roofing").assertIsDisplayed()
        rule.onNodeWithTag("jobTypes.alert.message").assertTextEquals("This job type already exists")
        rule.onNodeWithTag("jobTypes.alert.ok").performClick()
        assertEquals(1, closed)
    }

    @Test fun aJobTypeIsTypedAndAdded() {
        var ui by mutableStateOf(JobTypesEditUi(adding = ""))
        var created = 0
        rule.setContentWithoutKeyboard { AddJobTypeContent(ui, onType = { ui = ui.copy(adding = it) }, onCreate = { created++ }) }
        rule.onNodeWithTag("addJobType.create").assertIsNotEnabled()
        rule.onNodeWithTag("addJobType.name").performTextInput("Roofing")
        rule.onNodeWithTag("addJobType.create").assertIsEnabled().performClick()
        assertEquals("Roofing" to 1, ui.adding to created)
        rule.runOnIdle { ui = ui.copy(addProblem = JobTypeProblem.AlreadyThere) }
        rule.onNodeWithTag("addJobType.error").assertTextEquals("This job type already exists")
        rule.runOnIdle { ui = ui.copy(addProblem = JobTypeProblem.Message("Job type name cannot be empty")) }
        rule.onNodeWithTag("addJobType.error").assertTextEquals("Job type name cannot be empty")
        rule.runOnIdle { ui = ui.copy(addProblem = JobTypeProblem.Message("The server refused it.", "Could not add job type. The server refused it.")) }
        rule.onNodeWithTag("addJobType.error").assertTextEquals("Could not add job type. The server refused it.")
    }

    @Test fun theFormsUnderEachCondition() {
        var page by mutableStateOf("edit")
        rule.showUnderEachCondition(content = {
            when (page) {
                "edit" -> ClientEditorContent(editing.copy(blocked = offline), deleteGate = PageGate.Open)
                "unanswered" -> ClientEditorContent(editing, deleteGate = PageGate.Unanswered)
                "add" -> AddJobTypeContent(JobTypesEditUi(adding = "Roofing", addProblem = JobTypeProblem.Message("This job type already exists")))
                else -> JobTypesContent(types, {})
            }
        }) {
            rule.onNodeWithTag("clientEditor.cancel").assertUsable()
            for (tag in listOf("name", "email", "phone", "address", "save", "delete")) {
                rule.onNodeWithTag("clientEditor.page").performScrollToNode(hasTestTag("clientEditor.$tag"))
                rule.onNodeWithTag("clientEditor.$tag").assertUsable()
            }
            rule.textOf("clientEditor.delete").assertTextNotCut()
            rule.runOnIdle { page = "unanswered" }
            scrollTo("clientEditor.delete.rulesUnavailable")
            rule.onNodeWithTag("clientEditor.delete.rulesUnavailable").assertUsable().assertTextNotCut()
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
