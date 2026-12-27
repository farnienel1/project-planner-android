package us.projectplanner.android.ui.clients

import kotlinx.coroutines.launch
import us.projectplanner.android.ui.nav.LeftPage
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.ClientEditing
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.data.ClientSave
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.ui.components.ServerWaitState

/** New Client, Edit Client and Delete Client: what the form shows for each answer and when it closes. The writes are `ClientEditorTest`'s. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClientEditorControllerTest {
    private class FakeEditing : ClientEditing {
        override val connection = MutableStateFlow(true)
        var blockedAnswer: ClientSave? = null
        val answers = ArrayDeque<ClientSave>()
        val calls = mutableListOf<String>()
        var hold: CompletableDeferred<Unit>? = null
        private var ids = 0
        override suspend fun blocked(): ClientSave? = blockedAnswer
        override fun newClientId(): String = "NEW-${++ids}"
        private suspend fun answer(call: String): ClientSave {
            calls += call
            hold?.await()
            finished++
            return answers.removeFirst()
        }
        /** Writes that ran to their answer. */
        var finished = 0
        override suspend fun create(session: Session, user: JsonObject, id: String, input: ClientInput) = answer("create $id ${input.name}")
        override suspend fun edit(session: Session, user: JsonObject, opened: JsonObject, input: ClientInput) = answer("edit ${opened["phone"]} -> ${input.phone}")
        override suspend fun delete(session: Session, user: JsonObject, id: String) = answer("delete $id")
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val acme = JsonObject(mapOf("id" to "C1", "name" to "Acme Ltd", "phone" to "020").mapValues { JsonPrimitive(it.value) })
    private val created = mutableListOf<String>()
    private var person: JsonObject? = JsonObject(emptyMap())

    private fun TestScope.controller(editing: FakeEditing) =
        ClientEditorController(editing, backgroundScope, session, user = { person }, onCreated = { created += it })

    private fun ClientEditorController.ui() = editor.value!!

    @Test fun aNewClientNeedsANameThenSaysItWasCreated() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += ClientSave.Saved("NEW-1") }
        val c = controller(editing)
        c.openNew()
        assertFalse(c.ui().saveEnabled)
        c.change(ClientInput(name = "  "))
        assertFalse("a blank name is no name", c.ui().saveEnabled)
        c.change(ClientInput(name = " Acme Ltd "))
        c.save()
        assertEquals(listOf("create NEW-1  Acme Ltd "), editing.calls)
        assertEquals(ClientAlert.Created("Acme Ltd"), c.alert.value)
        assertEquals("the job form chooses it", listOf("NEW-1"), created)
        c.dismissAlert()
        assertNull("OK closes the form", c.editor.value)
    }

    @Test fun anEditStartsFromTheClientAndClosesOnceSaved() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += ClientSave.Saved("C1") }
        val c = controller(editing)
        c.openEdit(acme)
        assertEquals(ClientInput("Acme Ltd", "", "020", ""), c.ui().input)
        c.change(c.ui().input.copy(phone = "021"))
        c.save()
        assertEquals(listOf("edit \"020\" -> 021"), editing.calls)
        assertNull(c.editor.value)
        assertNull("no message, as the iPhone", c.alert.value)
        assertTrue(created.isEmpty())
    }

    @Test fun savingNoChangeClosesTheForm() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing().apply { answers += ClientSave.NothingToSave })
        c.openEdit(acme)
        c.save()
        assertNull(c.editor.value)
    }

    @Test fun aFailedSaveKeepsWhatWasTyped() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing().apply { answers += ClientSave.Failed("This was deleted on another device.") })
        c.openEdit(acme)
        c.change(c.ui().input.copy(phone = "021"))
        c.save()
        assertEquals(ClientAlert.NotSaved("This was deleted on another device."), c.alert.value)
        c.dismissAlert()
        assertEquals("021", c.ui().input.phone)
        assertTrue(c.ui().saveEnabled)
    }

    /** The same client's id on the second try, so a save that did arrive is not a second client. */
    @Test fun tryAgainRepeatsTheSave() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += ClientSave.Saved("NEW-1") }
        val c = controller(editing)
        person = null
        c.openNew()
        c.change(ClientInput(name = "Acme"))
        c.save()
        assertTrue("nothing is saved for somebody the rulebook does not know", editing.calls.isEmpty())
        assertTrue(c.alert.value is ClientAlert.RulesUnavailable)
        person = JsonObject(emptyMap())
        c.retryAlert()
        assertEquals(listOf("create NEW-1 Acme"), editing.calls)
        assertEquals(ClientAlert.Created("Acme"), c.alert.value)
    }

    @Test fun offlineTheFormSaysWhyAndNothingCanBePressed() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { blockedAnswer = ClientSave.OnlineOnly("Connect to the internet to change this") }
        val c = controller(editing)
        c.openEdit(acme)
        assertEquals("Connect to the internet to change this", c.ui().blocked)
        c.save()
        c.askDelete()
        assertFalse(c.confirmDelete.value)
        assertTrue(editing.calls.isEmpty())
        editing.blockedAnswer = null
        editing.connection.value = false
        editing.connection.value = true
        assertNull("asked again when the connection changes", c.ui().blocked)
        assertTrue(c.ui().saveEnabled)
    }

    /** New, Create Client and Edit on the pages, before any form is open: grey only while the phone knows it is offline. */
    @Test fun thePagesKnowThatNothingCanBeSavedOffline() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing()
        val said = mutableListOf<String?>()
        backgroundScope.launch { controller(editing).offline.collect { said += it } }
        editing.blockedAnswer = ClientSave.OnlineOnly("Connect to the internet to change this")
        editing.connection.value = false
        editing.blockedAnswer = null
        editing.connection.value = true
        // No answer from the rulebook: the form says so, with its Try again.
        editing.blockedAnswer = ClientSave.RulesUnavailable
        editing.connection.value = false
        assertEquals(listOf(null, "Connect to the internet to change this", null, null), said)
    }

    @Test fun deleteAsksFirstThenClosesThePage() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += ClientSave.Saved("C1") }
        val c = controller(editing)
        c.openEdit(acme)
        c.askDelete()
        assertTrue(c.confirmDelete.value)
        c.cancelDelete()
        assertTrue(editing.calls.isEmpty())
        c.askDelete()
        c.delete()
        assertEquals(listOf("delete C1"), editing.calls)
        assertNull(c.editor.value)
        assertTrue(c.deleted.value)
    }

    @Test fun aRefusedDeleteKeepsTheClient() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing().apply { answers += ClientSave.Failed("You don't have permission") })
        c.openEdit(acme)
        c.askDelete()
        c.delete()
        assertEquals(ClientAlert.NotDeleted("You don't have permission"), c.alert.value)
        assertFalse(c.deleted.value)
        assertEquals("C1", c.ui().id)
    }

    /** Two taps are one save. */
    @Test fun oneSaveAtATime() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { hold = CompletableDeferred(); answers += ClientSave.Saved("NEW-1") }
        val c = controller(editing)
        c.openNew()
        c.change(ClientInput(name = "Acme"))
        c.save()
        c.save()
        assertTrue(c.ui().busy)
        editing.hold!!.complete(Unit)
        assertEquals(1, editing.calls.size)
    }

    /**
     * Owner decision 17 Nov ("A save never sticks on Saving…") and iOS's Cancel, never greyed out: a slow save does not
     * hold the person in the form. It carries on, a form opened since is left alone, and a late refusal still says so.
     */
    @Test fun cancelDuringASaveClosesTheFormAndALateFailureStillSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<Unit>()
        val editing = FakeEditing().apply { hold = slow; answers += ClientSave.Failed("You don't have permission") }
        val c = controller(editing)
        c.openEdit(acme)
        c.change(c.ui().input.copy(phone = "0161"))
        c.save()
        c.cancel()
        assertNull(c.editor.value)
        assertNull(c.alert.value)
        c.openNew()
        slow.complete(Unit)
        assertEquals("names the client, whose form has closed", ClientAlert.NotSaved("You don't have permission", "Acme Ltd"), c.alert.value)
        assertEquals(LateReason.Words("You don't have permission", "Acme Ltd"), c.failed.first())
        assertEquals("the form opened since stays, and is free", null to false, c.ui().opened to c.ui().busy)
    }

    /** The iPhone's Cancel does not wait for a delete either; the client's page closes once they are gone. */
    @Test fun cancelDuringADeleteClosesTheFormAndTheDeleteCarriesOn() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<Unit>()
        val editing = FakeEditing().apply { hold = slow; answers += ClientSave.Saved("C1") }
        val c = controller(editing)
        c.openEdit(acme)
        c.askDelete()
        c.delete()
        c.cancel()
        assertNull(c.editor.value)
        assertFalse(c.deleted.value)
        slow.complete(Unit)
        assertTrue(c.deleted.value)
    }

    /** What a late delete or a late "no rules" says names the stored client, and there is nothing left to try again. */
    @Test fun aLateDeleteOrNoRulesNamesTheClientWithNothingToTryAgain() = runTest(UnconfinedTestDispatcher()) {
        for ((answer, said) in listOf(
            ClientSave.Failed("You don't have permission") to ClientAlert.NotDeleted("You don't have permission", "Acme Ltd"),
            ClientSave.RulesUnavailable to ClientAlert.RulesUnavailable(retry = null, "Acme Ltd"),
        )) {
            val slow = CompletableDeferred<Unit>()
            val c = controller(FakeEditing().apply { hold = slow; answers += answer })
            c.openEdit(acme)
            c.change(c.ui().input.copy(name = "Half typed"))
            c.askDelete()
            c.delete()
            c.cancel()
            slow.complete(Unit)
            assertEquals(said, c.alert.value)
        }
    }

    /** Cancel, then Back off the page: a save once started is not dropped half way. */
    @Test fun aSaveFinishesWhenThePageIsLeftMeanwhile() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<Unit>()
        val editing = FakeEditing().apply { hold = slow; answers += ClientSave.Saved("C1") }
        val page = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = ClientEditorController(editing, page, session, user = { person }, onCreated = { created += it })
        c.openEdit(acme)
        c.save()
        c.cancel()
        page.cancel()
        assertEquals(1 to 0, editing.calls.size to editing.finished)
        slow.complete(Unit)
        assertEquals(1, editing.finished)
    }

    @Test fun aSlowServerIsWaitedForOnTheForm() = runTest(UnconfinedTestDispatcher()) {
        val late = CompletableDeferred<ClientSave>()
        val c = controller(FakeEditing().apply { answers += ClientSave.WaitingForServer(ServerConfirmation { late.await() }) })
        c.openNew()
        c.change(ClientInput(name = "Acme"))
        c.save()
        assertEquals(ServerWaitState.WAITING, c.ui().serverWait)
        assertFalse(c.ui().saveEnabled)
        late.complete(ClientSave.Saved("NEW-1"))
        assertEquals(ClientAlert.Created("Acme"), c.alert.value)
    }

    /** The form was closed while it waited: a client saved late says nothing on the next form, a refusal still says so. */
    @Test fun aLateAnswerNeverTouchesTheNextForm() = runTest(UnconfinedTestDispatcher()) {
        val late = CompletableDeferred<ClientSave>()
        val refused = CompletableDeferred<ClientSave>()
        val c = controller(FakeEditing().apply {
            answers += ClientSave.WaitingForServer(ServerConfirmation { late.await() })
            answers += ClientSave.WaitingForServer(ServerConfirmation { refused.await() })
        })
        c.openNew()
        c.change(ClientInput(name = "Acme"))
        c.save()
        c.cancel()
        c.openEdit(acme)
        late.complete(ClientSave.Saved("NEW-1"))
        assertNull(c.alert.value)
        assertTrue(created.isEmpty())
        assertEquals("C1", c.ui().id)
        c.save()
        c.cancel()
        refused.complete(ClientSave.Failed("You don't have permission"))
        assertEquals("names the client, whose form has closed", ClientAlert.NotSaved("You don't have permission", "Acme Ltd"), c.alert.value)
    }

    /** Known issue #1341: the save waits for the server, the person's access changes and the page's model goes; the refusal comes after. */
    @Test fun aClientRefusedOnceTheModelHasGoneIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        for (closed in listOf(true, false)) {
            val late = CompletableDeferred<ClientSave>()
            val model = CoroutineScope(coroutineContext + Job())
            val editing = FakeEditing().apply { answers += ClientSave.WaitingForServer(ServerConfirmation { late.await() }) }
            val c = ClientEditorController(editing, model, session, user = { person }, onCreated = { created += it })
            val page = LeftPage(this, c.failed, modelScope = model, told = c::failedTold)
            c.openEdit(acme)
            c.save()
            if (closed) c.cancel()
            model.cancel()
            late.complete(ClientSave.Failed("You don't have permission"))
            runCurrent()
            assertEquals("the form closed first: $closed", listOf<LateReason>(LateReason.Words("You don't have permission", "Acme Ltd")), page.said)
        }
    }

    // MARK: Android closed the app behind another one (known issue #1742)

    /** The page opened again, which gives [kept] back as it is drawn. */
    private fun TestScope.again(kept: String, editing: FakeEditing = FakeEditing(), of: Session = session, record: String? = null) =
        ClientEditorController(editing, backgroundScope, of, user = { person }, onCreated = { created += it }, record = record).also { it.reopen(kept) }

    @Test fun afterAndroidClosedTheAppANewClientIsBackAsItWas() = runTest(UnconfinedTestDispatcher()) {
        val first = controller(FakeEditing())
        assertNull("no form", first.filled())
        first.openNew()
        first.change(ClientInput("Acme", "a@acme.test", "020", "1 High Street"))
        val kept = first.filled()!!
        val editing = FakeEditing().apply { blockedAnswer = ClientSave.OnlineOnly("Connect to the internet to change this"); answers += ClientSave.Saved("NEW-1") }
        val c = again(kept, editing)
        assertEquals(first.ui().copy(blocked = "Connect to the internet to change this"), c.ui())
        assertTrue("nothing is saved by itself", editing.calls.isEmpty())
        assertEquals("and once more", kept, c.filled())
        editing.blockedAnswer = null
        c.retryBlocked()
        c.save()
        assertEquals("the same client, not a second one", listOf("create NEW-1 Acme"), editing.calls)
        assertEquals("the job form chooses it", listOf("NEW-1"), created)
        assertEquals(ClientAlert.Created("Acme"), c.alert.value)
        assertNull("saved, with its message still open", c.filled())
    }

    /** What a save compares with is the client as the form opened it, whatever somebody else saved while the app was closed. */
    @Test fun anEditComesBackOverTheClientItWasOpenedOnAndToNobodyElse() = runTest(UnconfinedTestDispatcher()) {
        val first = again("", record = "C1")
        first.openEdit(acme)
        first.change(first.ui().input.copy(phone = "021"))
        val kept = first.filled()!!
        val editing = FakeEditing().apply { hold = CompletableDeferred(); answers += ClientSave.Failed("no") }
        val c = again(kept, editing, record = "C1")
        c.save()
        assertEquals(listOf("edit \"020\" -> 021"), editing.calls)
        assertNull("it could be saved twice", c.filled())
        editing.hold!!.complete(Unit)
        assertEquals("not saved: it is still there to lose", kept, c.filled())
        c.reopen(again(kept, record = "C1").also { it.change(ClientInput("Other")) }.filled()!!)
        assertEquals("the phone was only turned: the open form stays", "021", c.ui().input.phone)
        c.cancel()
        assertNull(c.filled())
        val others = listOf(again(kept, record = "C2"), again(kept), again(kept, of = session.copy(uid = "u2"), record = "C1"), again(kept, of = session.copy(organizationId = "org2"), record = "C1"))
        assertEquals(List(4) { null }, others.map { it.editor.value })
    }
}
