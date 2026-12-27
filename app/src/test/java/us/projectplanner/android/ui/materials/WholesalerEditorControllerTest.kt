package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WholesalerContactInput
import us.projectplanner.android.data.WholesalerEditing
import us.projectplanner.android.data.WholesalerInput
import us.projectplanner.android.data.WholesalerOpened
import us.projectplanner.android.data.WholesalerSave
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.ui.nav.LeftPage

/**
 * The wholesaler editor sheet and Delete (parity A51). The writes are a fake [WholesalerEditing] answering each outcome
 * (the primary contact after a remove is the rulebook's answer there, `parseWholesalerDocument`; the form check is
 * `wholesalerFields`' answer, canned here with its two refusals), so these tests check only what the sheet shows and
 * when it closes. The writes themselves are `WholesalerEditorTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WholesalerEditorControllerTest {
    private class FakeEditing : WholesalerEditing {
        override val connection = MutableStateFlow(true)
        var blockedAnswer: WholesalerSave? = null
        val answers = ArrayDeque<WholesalerSave>()
        /** A slow connection: when set, a save or delete answers with it, once it is completed. */
        var hold: CompletableDeferred<WholesalerSave>? = null
        /** Saves that ran to their answer. */
        var finished = 0
        val saved = mutableListOf<Pair<WholesalerOpened?, WholesalerInput>>()
        val deleted = mutableListOf<String>()
        /** The rulebook's pick after a remove (the first contact), or null for no answer. */
        var primary: ((List<WholesalerContactInput>) -> String?) = { it.firstOrNull()?.id }
        /** `canManageWholesalers`' canned answer (null: no answer). */
        var may: Boolean? = true
        /** `wholesalerFields`' canned form check: its two refusals in its own words, as 1.128.0 answers them. */
        var form: (WholesalerInput) -> WholesalerSave? = { input ->
            when {
                input.name.isBlank() -> WholesalerSave.Incomplete(NAME_REQUIRED)
                input.contacts.none { it.name.isNotBlank() && it.email.isNotBlank() } -> WholesalerSave.Incomplete(CONTACT_REQUIRED)
                else -> null
            }
        }
        val checkedStored = mutableListOf<JsonElement?>()
        val checkedOpened = mutableListOf<WholesalerOpened?>()
        /** The firm's contacts exactly as stored (null: the document could not be read). */
        var raw: JsonElement? = RAW_CONTACTS
        val loaded = mutableListOf<String>()
        override suspend fun storedContacts(session: Session, id: String): JsonElement? {
            loaded += id
            return raw
        }
        private var ids = 0
        override suspend fun mayManage(session: Session): Boolean? = may
        override suspend fun formCheck(opened: WholesalerOpened?, input: WholesalerInput, storedContacts: JsonElement?): WholesalerSave? {
            checkedOpened += opened
            checkedStored += storedContacts
            return form(input)
        }
        override suspend fun blocked(): WholesalerSave? = blockedAnswer
        override fun newContactId(): String = "new${++ids}"
        /** `WHOLESALER_CONTACT_REQUIRED_MESSAGE` as canned (null: no answer). */
        var contactRequired: String? = CONTACT_REQUIRED
        /** When set, that answer comes once this is completed. */
        var holdContactRequired: CompletableDeferred<Unit>? = null
        override suspend fun contactRequiredMessage(): String? {
            holdContactRequired?.await()
            return contactRequired
        }
        override suspend fun save(session: Session, opened: WholesalerOpened?, input: WholesalerInput): WholesalerSave {
            saved += opened to input
            val answer = hold?.await() ?: answers.removeFirst()
            finished++
            return answer
        }
        override suspend fun delete(session: Session, id: String): WholesalerSave {
            deleted += id
            return (hold?.await() ?: answers.removeFirst()).also { finished++ }
        }
        override suspend fun primaryContactId(contacts: List<WholesalerContactInput>): String? = primary(contacts)
    }

    private companion object {
        const val NAME_REQUIRED = "Add the wholesaler’s name."
        const val CONTACT_REQUIRED = "Add at least one contact with name and email."
        /** Bolt Trade's contacts as stored: C2 without an id, as the reader's derived id says. */
        val RAW_CONTACTS: JsonElement = Json.parseToJsonElement(
            """[{"id":"C1","name":"Al","email":"al@bolt.test","isPrimary":true,"phone":"07700 900001"},
               {"name":"Bea","email":"bea@bolt.test","isPrimary":false}]""",
        )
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

    /** The sheet's line while it has no contact is the rulebook's; "Couldn't load the rules" only once there was no answer, and Try again asks again. */
    @Test fun whatAFirmWithoutContactsNeedsIsTheRulebooksSentence() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        c.openNew()
        assertEquals(CONTACT_REQUIRED to false, c.ui().needContact to c.ui().needContactUnavailable)
        val answer = CompletableDeferred<Unit>()
        val editing = FakeEditing().apply { contactRequired = null; holdContactRequired = answer }
        val silent = controller(editing)
        silent.openNew()
        assertEquals("still on its way", null to false, silent.ui().needContact to silent.ui().needContactUnavailable)
        answer.complete(Unit)
        assertEquals("no answer", null to true, silent.ui().needContact to silent.ui().needContactUnavailable)
        editing.contactRequired = CONTACT_REQUIRED
        silent.retryBlocked()
        assertEquals(CONTACT_REQUIRED to false, silent.ui().needContact to silent.ui().needContactUnavailable)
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
        assertEquals("w2", editing.saved.single().first?.id)
        assertEquals("Electrical", c.ui().input.trade)
        assertFalse(c.ui().busy)
        assertEquals(WholesalerAlert.SaveFailed("Missing or insufficient permissions."), c.alert.value)
    }

    /**
     * RULEBOOK §1 "Two people edit one document": Save hands over the firm as the sheet opened it beside what is typed,
     * also on a second try, and so does the form check; a new firm has none.
     */
    @Test fun theFirmAsOpenedGoesWithEverySaveAndCheck() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += WholesalerSave.Failed("Please try again."); answers += WholesalerSave.Saved; answers += WholesalerSave.Saved }
        val c = controller(editing)
        val opened = WholesalerOpened("w2", wholesalerInput(boltRow))
        c.openEdit(bolt)
        c.change(c.ui().input.copy(address = "2 High Street"))
        c.changeContact(c.ui().input.contacts[0].copy(phone = "07700 900009"))
        c.removeContact("C2")
        c.save()
        c.dismissAlert()
        c.change(c.ui().input.copy(trade = "Electrical"))
        c.save()
        assertEquals(listOf(opened, opened), editing.saved.map { it.first })
        assertEquals("2 High Street", editing.saved.last().second.address)
        assertEquals(setOf<WholesalerOpened?>(opened), editing.checkedOpened.toSet())
        c.openNew()
        c.change(c.ui().input.copy(name = "Acme"))
        c.changeContact(c.ui().input.contacts[0].copy(name = "Sam", email = "sam@acme.test"))
        c.save()
        assertNull(editing.saved.last().first)
        assertNull(editing.checkedOpened.last())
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
                WholesalerContactInput("C1", "Al", "al@bolt.test", "07700 900001", isPrimary = true),
                WholesalerContactInput("C2", "Bea", "bea@bolt.test", "", isPrimary = false),
            ),
            input.contacts,
        )
    }

    /**
     * The form check is asked with the stored contacts exactly as stored (the rows Save gives `wholesalerFields`), never
     * the reader's view, and with none for a new firm.
     */
    @Test fun theFormCheckIsGivenTheStoredContactsAsStored() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing()
        val c = controller(editing)
        c.openEdit(bolt)
        assertEquals(listOf("w2"), editing.loaded)
        assertEquals(RAW_CONTACTS, editing.checkedStored.last())
        assertTrue(editing.checkedStored.none { it == boltRow["contacts"] })
        assertTrue(c.ui().saveEnabled)
        c.cancel()
        c.openNew()
        assertNull(editing.checkedStored.last())
    }

    @Test fun storedContactsNotReadKeepSaveOffUntilTryAgainReadsThem() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { raw = null }
        val c = controller(editing)
        c.openEdit(bolt)
        assertTrue(c.ui().formUnavailable)
        assertFalse(c.ui().saveEnabled)
        assertTrue("nothing asked without the stored rows", editing.checkedStored.isEmpty())
        editing.raw = RAW_CONTACTS
        c.retryBlocked()
        assertEquals(listOf("w2", "w2"), editing.loaded)
        assertFalse(c.ui().formUnavailable)
        assertTrue(c.ui().saveEnabled)
    }

    @Test fun withoutAFormAnswerSaveIsOffAndTryAgainAsksAgain() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { form = { WholesalerSave.RulesUnavailable } }
        val c = controller(editing)
        c.openEdit(bolt)
        assertTrue(c.ui().formUnavailable)
        assertFalse(c.ui().saveEnabled)
        editing.form = { null }
        c.retryBlocked()
        assertFalse(c.ui().formUnavailable)
        assertTrue(c.ui().saveEnabled)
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

    /** Rulebook 1.128.0 has `wholesalerFields` and `canManageWholesalers` (P68 a, P256): the ways in are on. */
    @Test fun theWaysInAreOnSinceTheRulebookBuildsTheWholesaler() {
        assertTrue(WholesalerEditFlags.ENABLED)
    }

    @Test fun anIncompleteFirmSaysWhatIsMissingInTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += WholesalerSave.Incomplete(CONTACT_REQUIRED) }
        val c = controller(editing)
        c.openEdit(bolt)
        c.save()
        assertEquals(WholesalerAlert.Incomplete(CONTACT_REQUIRED), c.alert.value)
        assertEquals("w2", c.ui().editingId)
    }

    /** Bea's email cleared: Save is refused for her, everything stays on the sheet and her row says why until she is changed. */
    @Test fun aContactSaveWouldLeaveOutIsMarkedAndNothingIsLost() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += WholesalerSave.Incomplete(CONTACT_REQUIRED, "C2"); answers += WholesalerSave.Saved }
        val c = controller(editing)
        c.openEdit(bolt)
        c.change(c.ui().input.copy(trade = "Electrical"))
        c.changeContact(c.ui().input.contacts[1].copy(email = ""))
        val typed = c.ui().input
        fun marked() = c.ui().input.contacts.map { c.ui().refusedWords(it) }
        assertEquals("nothing before Save is pressed", listOf(null, null), marked())
        c.save()
        assertEquals(WholesalerAlert.Incomplete(CONTACT_REQUIRED), c.alert.value)
        assertEquals(typed, c.ui().input)
        assertFalse(c.ui().busy)
        assertEquals(listOf(null, CONTACT_REQUIRED), marked())
        c.dismissAlert()
        c.makePrimary("C2")
        assertEquals("still lacks it", listOf(null, CONTACT_REQUIRED), marked())
        c.changeContact(c.ui().input.contacts[1].copy(email = "bea@bolt.test"))
        assertEquals(listOf(null, null), marked())
        c.save()
        assertEquals("the second Save closes the sheet", null, c.editor.value)
    }

    @Test fun saveFollowsTheRulebooksFormCheck() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        c.openEdit(bolt)
        assertTrue(c.ui().saveEnabled)
        c.change(c.ui().input.copy(name = " "))
        assertEquals(NAME_REQUIRED, c.ui().formError)
        assertFalse(c.ui().saveEnabled)
        c.change(c.ui().input.copy(name = "Bolt"))
        assertNull(c.ui().formError)
        assertTrue(c.ui().saveEnabled)
    }

    @Test fun whoMayManageIsTheRulebooks() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing()
        val retries = MutableStateFlow(0)
        assertEquals(WholesalerManage.Allowed, wholesalerManage(editing, session, retries).first())
        editing.may = false
        assertEquals(WholesalerManage.ReadOnly, wholesalerManage(editing, session, retries).first())
        editing.may = null
        assertEquals(WholesalerManage.RulesUnavailable, wholesalerManage(editing, session, retries).first())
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

    /**
     * Owner decision 17 Nov ("A save never sticks on Saving…") and iOS's Cancel, never greyed out: a slow save does not
     * hold the person in the sheet. It carries on, and a late refusal still says so.
     */
    @Test fun cancelDuringASaveClosesTheSheetAndALateFailureStillSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<WholesalerSave>()
        val editing = FakeEditing().apply { hold = slow }
        val c = controller(editing)
        c.openEdit(bolt)
        c.change(c.ui().input.copy(trade = "Electrical"))
        c.save()
        assertTrue(c.ui().busy)
        c.cancel()
        assertNull(c.editor.value)
        assertNull(c.alert.value)
        slow.complete(WholesalerSave.Failed("Missing or insufficient permissions."))
        val sent = editing.saved.single().second
        assertEquals("the save carried on", "Electrical", sent.trade)
        assertTrue(sent.name.isNotBlank())
        assertEquals("it names the firm, as its sheet has closed", WholesalerAlert.SaveFailed("Missing or insufficient permissions.", sent.name), c.alert.value)
        assertNull(c.editor.value)
    }

    /** A contact refused once the sheet has closed: over the page the firm is named, as for every other late refusal. */
    @Test fun aContactRefusedAfterTheSheetWasClosedNamesTheFirm() = runTest(UnconfinedTestDispatcher()) {
        val refused = WholesalerSave.Incomplete(CONTACT_REQUIRED, "C2")
        for (waits in listOf(false, true)) {
            val slow = CompletableDeferred<WholesalerSave>()
            val editing = FakeEditing().apply { if (waits) answers += WholesalerSave.WaitingForServer(ServerConfirmation { slow.await() }) else hold = slow }
            val c = controller(editing)
            c.openEdit(bolt)
            c.save()
            c.cancel()
            slow.complete(refused)
            assertEquals("waits: $waits", WholesalerAlert.SaveFailed(CONTACT_REQUIRED, "Bolt Trade"), c.alert.value)
            assertNull(c.editor.value)
        }
    }

    /** Known issue #1341: Save or Delete, then Back, and only then the answer. The alert of a page left before its OK is said too. */
    @Test fun aFirmNotSavedOrDeletedAfterThePageWasLeftIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing()
        val c = controller(editing)
        val page = LeftPage(this, c.failed, c.failed, c::dismissAlert)
        for ((late, said) in listOf(
            WholesalerSave.Failed("permission-denied") to LateReason.Words("permission-denied", "Bolt Trade"),
            WholesalerSave.RulesUnavailable to LateReason.NoRules("Bolt Trade"),
        )) {
            val slow = CompletableDeferred<WholesalerSave>()
            editing.hold = slow
            page.open()
            c.openEdit(bolt)
            c.change(c.ui().input.copy(trade = "Electrical"))
            c.save()
            page.leave()
            c.cancel()
            slow.complete(late)
            runCurrent()
            assertEquals(listOf<LateReason>(said), page.said)
            assertNull("not a second time on the page", c.alert.value)
        }
        editing.hold = null
        editing.answers += WholesalerSave.Failed("permission-denied")
        page.open()
        c.openEdit(bolt)
        c.askDelete()
        c.delete()
        runCurrent()
        assertEquals("the page's own while it is open", emptyList<LateReason>(), page.said)
        page.leave()
        assertEquals(listOf<LateReason>(LateReason.Words("permission-denied", "Bolt Trade")), page.said)
    }

    @Test fun aLateNoRulesAnswerAfterCancelDuringASaveOffersNoRetry() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<WholesalerSave>()
        val editing = FakeEditing().apply { hold = slow }
        val c = controller(editing)
        c.openEdit(bolt)
        c.save()
        c.cancel()
        c.openNew()
        slow.complete(WholesalerSave.RulesUnavailable)
        assertEquals(WholesalerAlert.RulesUnavailable(retry = null), c.alert.value)
        assertNull("the sheet opened since stays", c.ui().editingId)
    }

    /** The first save's answer neither closes nor frees a sheet opened since, which is saving its own. */
    @Test fun aLateAnswerChangesOnlyTheSheetThatSaved() = runTest(UnconfinedTestDispatcher()) {
        val first = CompletableDeferred<WholesalerSave>()
        val second = CompletableDeferred<WholesalerSave>()
        val editing = FakeEditing().apply { hold = first }
        val c = controller(editing)
        c.openEdit(bolt)
        c.save()
        c.cancel()
        editing.hold = second
        c.openEdit(bolt)
        c.change(c.ui().input.copy(trade = "Roofing"))
        c.save()
        first.complete(WholesalerSave.Saved)
        assertTrue("still saving its own", c.ui().busy)
        assertEquals("Roofing", c.ui().input.trade)
        second.complete(WholesalerSave.Saved)
        assertNull(c.editor.value)
        assertEquals(2, editing.saved.size)
    }

    /** Cancel, then Back off the page: a save once started is not dropped half way. */
    @Test fun aSaveFinishesWhenThePageIsLeftMeanwhile() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<WholesalerSave>()
        val editing = FakeEditing().apply { hold = slow }
        val page = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = WholesalerEditorController(editing, page, session)
        c.openEdit(bolt)
        c.save()
        c.cancel()
        page.cancel()
        assertEquals(0, editing.finished)
        slow.complete(WholesalerSave.Saved)
        assertEquals(1, editing.finished)
    }

    /** The same for Delete: a changed access or another company takes the page with it. */
    @Test fun aDeleteFinishesWhenThePageGoesMeanwhile() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<WholesalerSave>()
        val editing = FakeEditing().apply { hold = slow }
        val page = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = WholesalerEditorController(editing, page, session)
        c.openEdit(bolt)
        c.askDelete()
        c.delete()
        page.cancel()
        assertEquals(listOf(bolt.id) to 0, editing.deleted to editing.finished)
        slow.complete(WholesalerSave.Saved)
        assertEquals(1, editing.finished)
    }

    @Test fun cancelWaitsForADelete() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<WholesalerSave>()
        val editing = FakeEditing().apply { hold = slow }
        val c = controller(editing)
        c.openEdit(bolt)
        c.askDelete()
        c.delete()
        assertTrue(c.ui().deleting)
        c.cancel()
        assertEquals("w2", c.ui().editingId)
        slow.complete(WholesalerSave.Failed("Missing or insufficient permissions."))
        assertFalse(c.ui().deleting)
        c.cancel()
        assertNull(c.editor.value)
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

    /** Known issue #1341: the save waits for the server, the person's access changes and the page's model goes; the refusal comes after. */
    @Test fun aFirmRefusedOnceItsModelHasGoneIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val late = CompletableDeferred<WholesalerSave>()
        val model = CoroutineScope(coroutineContext + Job())
        val c = WholesalerEditorController(FakeEditing().apply { answers += WholesalerSave.WaitingForServer(ServerConfirmation { late.await() }) }, model, session)
        val page = LeftPage(this, c.failed, c.failed, c::dismissAlert, model)
        c.openEdit(bolt)
        c.change(c.ui().input.copy(trade = "Electrical"))
        c.save()
        model.cancel()
        late.complete(WholesalerSave.Failed("permission-denied"))
        runCurrent()
        assertEquals(listOf<LateReason>(LateReason.Words("permission-denied", "Bolt Trade")), page.said)
        assertNull("once", c.alert.value)
    }

    // MARK: Android closed the app behind another one (known issue #1742)

    /** The page opened again, which gives [kept] back as it is drawn. */
    private fun TestScope.again(kept: String, editing: FakeEditing = FakeEditing(), of: Session = session, record: String? = null) =
        WholesalerEditorController(editing, backgroundScope, of, record).also { it.reopen(kept) }

    @Test fun afterAndroidClosedTheAppAWholesalerIsBackAsItWas() = runTest(UnconfinedTestDispatcher()) {
        val first = controller(FakeEditing())
        assertNull("no sheet", first.filled())
        first.openNew()
        first.change(first.ui().input.copy(name = "Acme"))
        first.changeContact(first.ui().input.contacts.single().copy(name = "Al", email = "al@acme.test"))
        val editing = FakeEditing().apply { answers += WholesalerSave.Saved }
        val c = again(first.filled()!!, editing)
        assertEquals(first.ui(), c.ui())
        assertTrue("nothing is saved by itself", editing.saved.isEmpty())
        c.save()
        assertEquals(listOf<Pair<WholesalerOpened?, WholesalerInput>>(null to first.ui().input), editing.saved)
        assertNull("saved", c.filled())
    }

    /** A save is judged against the firm as the sheet opened it, whatever somebody else saved while the app was closed. */
    @Test fun anEditedWholesalerComesBackOverTheFirmItWasOpenedOnAndToNobodyElse() = runTest(UnconfinedTestDispatcher()) {
        val first = again("", record = "w2")
        first.openEdit(bolt)
        first.change(first.ui().input.copy(name = "Bolt Trade Ltd"))
        val kept = first.filled()!!
        val editing = FakeEditing().apply { raw = Json.parseToJsonElement("[]"); hold = CompletableDeferred() }
        val c = again(kept, editing, record = "w2")
        assertEquals(first.ui(), c.ui())
        assertEquals("the contacts it was opened with", listOf<JsonElement?>(RAW_CONTACTS), editing.checkedStored)
        c.save()
        assertNull("it could be saved twice", c.filled())
        assertEquals(WholesalerOpened("w2", wholesalerInput(boltRow)) to first.ui().input, editing.saved.single())
        editing.hold!!.complete(WholesalerSave.Failed("no"))
        assertEquals("not saved: it is still there to lose", kept, c.filled())
        val turned = again(kept, record = "w2").also { it.change(it.ui().input.copy(name = "Other")) }
        turned.reopen(kept)
        assertEquals("the phone was only turned: the open sheet stays", "Other", turned.ui().input.name)
        c.cancel()
        assertNull(c.filled())
        val others = listOf(again(kept, record = "w1"), again(kept), again(kept, of = session.copy(uid = "u2"), record = "w2"), again(kept, of = session.copy(organizationId = "org2"), record = "w2"))
        assertEquals(List(4) { null }, others.map { it.editor.value })
    }

    /** Android closed it before the firm's stored contacts were read: they are read now. */
    @Test fun aWholesalerKeptBeforeItsContactsWereReadReadsThem() = runTest(UnconfinedTestDispatcher()) {
        val first = again("", FakeEditing().apply { raw = null }, record = "w2")
        first.openEdit(bolt)
        val editing = FakeEditing()
        val c = again(first.filled()!!, editing, record = "w2")
        assertEquals(listOf("w2"), editing.loaded)
        assertEquals(RAW_CONTACTS, c.ui().storedContacts)
        assertTrue(c.ui().saveEnabled)
    }
}
