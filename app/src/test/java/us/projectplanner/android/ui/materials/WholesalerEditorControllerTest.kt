package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WholesalerContactInput
import us.projectplanner.android.data.WholesalerEditing
import us.projectplanner.android.data.WholesalerInput
import us.projectplanner.android.data.WholesalerSave
import us.projectplanner.android.data.write.ServerConfirmation

/**
 * The wholesaler editor sheet and Delete (parity A51). The writes are a fake [WholesalerEditing] answering each outcome
 * (the primary contact after a remove is the rulebook's answer there, `parseWholesalerDocument`), so these tests check
 * only what the sheet shows and when it closes. The writes themselves are `WholesalerEditorTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WholesalerEditorControllerTest {
    private class FakeEditing : WholesalerEditing {
        override val connection = MutableStateFlow(true)
        var blockedAnswer: WholesalerSave? = null
        val answers = ArrayDeque<WholesalerSave>()
        val saved = mutableListOf<Pair<String?, WholesalerInput>>()
        val deleted = mutableListOf<String>()
        /** The rulebook's pick after a remove (the first contact), or null for no answer. */
        var primary: ((List<WholesalerContactInput>) -> String?) = { it.firstOrNull()?.id }
        private var ids = 0
        override suspend fun blocked(): WholesalerSave? = blockedAnswer
        override fun newContactId(): String = "new${++ids}"
        override suspend fun save(session: Session, id: String?, input: WholesalerInput): WholesalerSave {
            saved += id to input
            return answers.removeFirst()
        }
        override suspend fun delete(session: Session, id: String): WholesalerSave {
            deleted += id
            return answers.removeFirst()
        }
        override suspend fun primaryContactId(contacts: List<WholesalerContactInput>): String? = primary(contacts)
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    /**
     * Bolt Trade as `parseWholesalerDocument` (1.125.0) reads it: C1 stored with its id, C2 without one (the reader
     * derived it, `idStored` false). The page's row is made from it by the page's own [wholesaler].
     */
    private val boltRow = Json.parseToJsonElement(
        """{"id":"w2","name":"Bolt Trade","address":"1 High Street","trade":"Fixings","accountNumber":null,"primaryContactId":"C1",
           "contacts":[{"id":"C1","idStored":true,"name":"Al","email":"al@bolt.test","phone":"07700 900001","isPrimary":true,"createdAtMs":1700000100123},
                       {"id":"C2","idStored":false,"name":"Bea","email":"bea@bolt.test","phone":null,"isPrimary":false,"createdAtMs":null}],
           "createdAtMs":null,"updatedAtMs":null}""",
    ).jsonObject
    private val bolt = wholesaler(boltRow)

    private fun TestScope.controller(editing: FakeEditing) = WholesalerEditorController(editing, backgroundScope, session)

    private fun WholesalerEditorController.ui() = editor.value!!

    @Test fun addStartsWithOneEmptyPrimaryContactAndSaveGreyedOut() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        c.openNew()
        val ui = c.ui()
        assertNull(ui.editingId)
        assertEquals(listOf(WholesalerContactInput("new1", isPrimary = true)), ui.input.contacts)
        assertFalse(ui.saveEnabled)
        c.change(ui.input.copy(name = "Acme"))
        assertFalse("a contact needs a name and an email", c.ui().saveEnabled)
        c.changeContact(c.ui().input.contacts[0].copy(name = "Sam", email = "sam@acme.test"))
        assertTrue(c.ui().saveEnabled)
    }

    @Test fun aSavedFirmClosesTheSheet() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += WholesalerSave.Saved }
        val c = controller(editing)
        c.openNew()
        c.change(c.ui().input.copy(name = "Acme"))
        c.changeContact(c.ui().input.contacts[0].copy(name = "Sam", email = "sam@acme.test"))
        c.save()
        assertEquals(null, editing.saved.single().first)
        assertEquals("Acme", editing.saved.single().second.name)
        assertNull(c.editor.value)
        assertNull(c.alert.value)
    }

    @Test fun aRefusedSaveKeepsWhatWasTypedAndSaysWhy() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += WholesalerSave.Failed("Missing or insufficient permissions.") }
        val c = controller(editing)
        c.openEdit(bolt)
        c.change(c.ui().input.copy(trade = "Electrical"))
        c.save()
        assertEquals("w2", editing.saved.single().first)
        assertEquals("Electrical", c.ui().input.trade)
        assertFalse(c.ui().busy)
        assertEquals(WholesalerAlert.SaveFailed("Missing or insufficient permissions."), c.alert.value)
    }

    @Test fun withoutRulesTryAgainRepeatsTheSave() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += WholesalerSave.RulesUnavailable; answers += WholesalerSave.Saved }
        val c = controller(editing)
        c.openEdit(bolt)
        c.save()
        assertTrue(c.alert.value is WholesalerAlert.RulesUnavailable)
        c.retryAlert()
        assertEquals(2, editing.saved.size)
        assertNull(c.editor.value)
    }

    @Test fun editIsFilledAsReadAndKeepsTheReadersFields() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        c.openEdit(bolt)
        val input = c.ui().input
        assertEquals("w2", c.ui().editingId)
        assertEquals("", input.accountNumber)
        assertEquals(
            listOf(
                WholesalerContactInput("C1", "Al", "al@bolt.test", "07700 900001", isPrimary = true, idStored = true, createdAtMs = 1_700_000_100_123),
                WholesalerContactInput("C2", "Bea", "bea@bolt.test", "", isPrimary = false, idStored = false, createdAtMs = null),
            ),
            input.contacts,
        )
    }

    /** The sheet starts from the reader's row, so the page's display values (its trimmed email) never reach a write. */
    @Test fun editStartsFromTheReadersRowNotThePagesDisplayRow() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        val shown = bolt.copy(contacts = bolt.contacts.map { it.copy(email = "changed by the page") })
        c.openEdit(shown)
        assertEquals(listOf("al@bolt.test", "bea@bolt.test"), c.ui().input.contacts.map { it.email })
        // Without the reader's row there is nothing to start from: no sheet.
        val d = controller(FakeEditing())
        d.openEdit(bolt.copy(row = null))
        assertNull(d.editor.value)
    }

    /** The form check and the contacts saved are not in the rulebook yet (web P68(a)): every way in stays off. */
    @Test fun theWaysInAreOffUntilTheRulebookBuildsTheWholesaler() {
        assertFalse(WholesalerEditFlags.ENABLED)
    }

    @Test fun anIncompleteFirmSaysWhatIsMissing() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += WholesalerSave.Incomplete }
        val c = controller(editing)
        c.openEdit(bolt)
        c.save()
        assertEquals(WholesalerAlert.Incomplete, c.alert.value)
        assertEquals("w2", c.ui().editingId)
    }

    @Test fun withoutRulesDeleteIsNotOffered() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { blockedAnswer = WholesalerSave.RulesUnavailable }
        val c = controller(editing)
        c.openEdit(bolt)
        assertTrue(c.ui().rulesUnavailable)
        c.askDelete()
        assertFalse(c.confirmDelete.value)
    }

    /** A late "no rules" for a sheet closed meanwhile has nothing to repeat: the alert has no Try again. */
    @Test fun aLateNoRulesAnswerOnAClosedSheetOffersNoRetry() = runTest(UnconfinedTestDispatcher()) {
        val late = CompletableDeferred<WholesalerSave>()
        val editing = FakeEditing().apply { answers += WholesalerSave.WaitingForServer(ServerConfirmation { late.await() }) }
        val c = controller(editing)
        c.openEdit(bolt)
        c.save()
        c.cancel()
        assertNull(c.editor.value)
        late.complete(WholesalerSave.RulesUnavailable)
        assertEquals(WholesalerAlert.RulesUnavailable(retry = null), c.alert.value)
        c.retryAlert()
        assertNull(c.alert.value)
        assertEquals(1, editing.saved.size)
    }

    @Test fun removingThePrimaryAsksTheRulebookAndTheLastContactStays() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        c.openEdit(bolt)
        c.removeContact("C1")
        assertEquals(listOf("C2"), c.ui().input.contacts.map { it.id })
        assertTrue("the rulebook's pick is primary", c.ui().input.contacts.single().isPrimary)
        c.removeContact("C2")
        assertEquals("the last contact cannot be removed", listOf("C2"), c.ui().input.contacts.map { it.id })
    }

    @Test fun makePrimaryAndAddContact() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        c.openEdit(bolt)
        c.makePrimary("C2")
        assertEquals(listOf(false, true), c.ui().input.contacts.map { it.isPrimary })
        c.addContact()
        assertEquals(WholesalerContactInput("new1"), c.ui().input.contacts.last())
    }

    @Test fun offlineSaveAndDeleteAreGreyedOutWithTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { blockedAnswer = WholesalerSave.OnlineOnly("Connect to the internet to change this") }
        val c = controller(editing)
        c.openEdit(bolt)
        assertEquals("Connect to the internet to change this", c.ui().blocked)
        assertFalse(c.ui().saveEnabled)
        c.askDelete()
        assertFalse(c.confirmDelete.value)
        // Back online: asked again.
        editing.blockedAnswer = null
        editing.connection.value = false
        editing.connection.value = true
        assertNull(c.ui().blocked)
        assertTrue(c.ui().saveEnabled)
    }

    @Test fun deleteAsksFirstThenClosesAndLeavesThePage() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += WholesalerSave.Saved }
        val c = controller(editing)
        c.openEdit(bolt)
        c.askDelete()
        assertTrue(c.confirmDelete.value)
        c.cancelDelete()
        assertTrue(editing.deleted.isEmpty())
        c.askDelete()
        c.delete()
        assertEquals(listOf("w2"), editing.deleted)
        assertNull(c.editor.value)
        assertTrue(c.deleted.value)
    }

    @Test fun aRefusedDeleteKeepsTheSheet() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += WholesalerSave.Failed("Missing or insufficient permissions.") }
        val c = controller(editing)
        c.openEdit(bolt)
        c.askDelete()
        c.delete()
        assertEquals(WholesalerAlert.DeleteFailed("Missing or insufficient permissions."), c.alert.value)
        assertFalse(c.deleted.value)
        assertEquals("w2", c.ui().editingId)
    }
}
