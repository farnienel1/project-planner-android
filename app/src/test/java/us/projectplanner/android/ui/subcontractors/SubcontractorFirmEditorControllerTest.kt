package us.projectplanner.android.ui.subcontractors

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorFirmEditing
import us.projectplanner.android.data.SubcontractorFirmInput
import us.projectplanner.android.data.SubcontractorFirmSave
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SubcontractorContactForm
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.nav.LeftPage

/**
 * The sub contractor firm and operative sheets' state (parity A46). The trades, positions and name parts are the packed
 * rulebook's answers (`subcontractor-firm-canned.json`, 1.164.0 run with node); the saves are a fake's (their own test:
 * `SubcontractorFirmEditorTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubcontractorFirmEditorControllerTest {
    private val canned = Json.parseToJsonElement(javaClass.getResource("/subcontractor-firm-canned.json")!!.readText()).jsonObject
    private val firm = canned["refs"]!!.jsonObject["opened"]!!.jsonObject
    private val al = firm["contacts"]!!.jsonArray[0].jsonObject

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }?.takeUnless { function in silent }
            return hit?.let { RuleAnswer.Value(it["answer"]!!) } ?: RuleAnswer.NoAnswer("no answer: $function $args")
        }
    }

    /** `subcontractorFirmReady` and `subcontractorContactReady` as 1.164.0 answers them, and an operative as `subcontractorContactFields` names them. */
    private class FakeEditing(vararg answers: SubcontractorFirmSave) : SubcontractorFirmEditing {
        val answers = ArrayDeque(answers.toList())
        /** A slow connection: when set, a save answers with it, once it is completed. */
        var hold: CompletableDeferred<SubcontractorFirmSave>? = null
        /** Saves that ran to their answer. */
        var finished = 0
        val saved = mutableListOf<Pair<JsonObject?, SubcontractorFirmInput>>()
        var blockedAnswer: SubcontractorFirmSave? = null
        var hasRules = true
        override val connection = MutableStateFlow(true)
        override suspend fun blocked() = blockedAnswer
        override suspend fun firmReady(input: SubcontractorFirmInput): Boolean? = if (hasRules) input.name.isNotBlank() && input.trade.isNotBlank() else null
        override suspend fun contactReady(form: SubcontractorContactForm): Boolean? = form.firstName.isNotBlank() && form.lastName.isNotBlank()
        override fun newContactId() = "new"
        override suspend fun contactsWith(contacts: List<JsonObject>, form: SubcontractorContactForm): List<JsonObject> {
            val row = JsonObject(mapOf("id" to JsonPrimitive(form.id), "name" to JsonPrimitive("${form.firstName} ${form.lastName}"), "position" to JsonPrimitive(form.position), "tradeType" to JsonPrimitive(form.tradeType)))
            return if (contacts.any { it.text("id") == form.id }) contacts.map { if (it.text("id") == form.id) row else it } else contacts + row
        }
        var trades: List<String>? = null
        override suspend fun companyTrades(session: Session) = trades
        override suspend fun save(session: Session, opened: JsonObject?, input: SubcontractorFirmInput): SubcontractorFirmSave {
            saved += opened to input
            val answer = hold?.await() ?: answers.removeFirst()
            finished++
            return answer
        }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun TestScope.controller(editing: FakeEditing, firms: List<JsonObject> = listOf(firm), vararg silent: String, scope: CoroutineScope = backgroundScope, of: Session = session, record: String? = null) =
        SubcontractorFirmEditorController(Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent.toSet()), editing, scope, of, record).also { it.firms = firms }

    @Test fun aNewFirmIsSavedWithItsOperatives() = runTest {
        val editing = FakeEditing(SubcontractorFirmSave.Saved)
        val c = controller(editing)
        c.openNew()
        runCurrent()
        assertEquals("the company's trades to pick from", listOf("Electrical"), c.firm.value!!.trades)
        assertFalse(c.firm.value!!.ready)
        c.saveFirm()
        runCurrent()
        assertTrue("no name or trade: nothing sent", editing.saved.isEmpty())
        c.change(SubcontractorFirmInput(name = "Acme Ltd", trade = "Roofing"))
        runCurrent()
        assertTrue(c.firm.value!!.ready)

        c.openNewOperative(null)
        runCurrent()
        val sheet = c.operative.value!!
        assertEquals("Acme Ltd", sheet.firmName)
        assertEquals("Installer", sheet.form.position)
        assertEquals("the rulebook's positions, then the company's trades", "Finance" to "Electrical", sheet.suggestions.first() to sheet.suggestions.last())
        c.changeOperative(sheet.form.copy(firstName = "Dee", lastName = "Dale"))
        c.pickTrade("Supervisor")
        runCurrent()
        assertEquals("a position picked is the position too", "Supervisor", c.operative.value!!.form.position)
        c.pickTrade("Electrical")
        assertEquals("a trade is not", "Supervisor" to "Electrical", c.operative.value!!.form.let { it.position to it.tradeType })
        c.saveOperative()
        runCurrent()
        assertNull("back to the firm sheet, nothing written yet", c.operative.value)
        assertTrue(editing.saved.isEmpty())

        c.saveFirm()
        runCurrent()
        val (opened, input) = editing.saved.single()
        assertNull(opened)
        assertEquals(listOf("Dee Dale"), input.contacts.map { it.text("name") })
        assertNull("saved: the sheet closes", c.firm.value)
    }

    /** Known issue #682 (2), iOS `SubcontractorsView.task`: a colleague's trades are kept on this phone, under this company alone. */
    @Test fun theCompanysTradesAreKeptUnderItsId() = runTest {
        val kept = mutableListOf<Pair<String, List<String>>>()
        val editing = FakeEditing()
        val c = SubcontractorFirmEditorController(Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, emptySet()), editing, backgroundScope, session) { company, trades -> kept += company to trades }
        c.pageOpened()
        runCurrent()
        assertTrue("not read: nothing kept", kept.isEmpty())
        editing.trades = listOf("Thatching")
        c.pageOpened()
        runCurrent()
        assertEquals(listOf("org1" to listOf("Thatching")), kept)
        c.openNew()
        runCurrent()
        assertEquals("the sheets suggest that company's", "org1", c.firm.value!!.company)
        c.openNewOperative(null)
        runCurrent()
        assertEquals("org1", c.operative.value!!.company)
    }

    @Test fun anOperativesRowIsSavedWithTheFirmAsOpened() = runTest {
        val editing = FakeEditing(SubcontractorFirmSave.Failed("Missing or insufficient permissions."), SubcontractorFirmSave.Saved)
        val c = controller(editing)
        c.openOperative(firm, al)
        runCurrent()
        val form = c.operative.value!!.form
        assertTrue(c.operative.value!!.editing)
        assertEquals("Al" to "Ash", form.firstName to form.lastName)
        assertEquals("the stored time goes back", al["createdAtMs"], form.createdAtMs)
        c.changeOperative(form.copy(lastName = "Ashe"))
        runCurrent()
        c.saveOperative()
        runCurrent()
        assertEquals(FirmNotSaved("Missing or insufficient permissions.", "Al Ashe"), c.notSaved.value)
        assertEquals("what was typed stays", "Ashe", c.operative.value!!.form.lastName)
        c.dismissNotSaved()
        c.saveOperative()
        runCurrent()
        assertNull(c.operative.value)
        val (opened, input) = editing.saved.last()
        assertEquals(firm, opened)
        assertEquals(listOf("Al Ashe", "Bea Birch"), input.contacts.map { it.text("name") })
        assertEquals("the firm's own fields as read", "Bolt Ltd" to "1 High Street", input.name to input.address)
    }

    @Test fun anOperativeTakenOffTheFirmSheetGoesWithTheSave() = runTest {
        val editing = FakeEditing(SubcontractorFirmSave.Saved)
        val c = controller(editing)
        c.openFirm(firm)
        runCurrent()
        c.removeContact("c1")
        c.change(c.firm.value!!.input.copy(address = ""))
        runCurrent()
        c.saveFirm()
        runCurrent()
        assertEquals(listOf("c2"), editing.saved.single().second.contacts.map { it.text("id") })
    }

    @Test fun offlineAndWithoutRulesNothingIsSaved() = runTest {
        val editing = FakeEditing().apply { blockedAnswer = SubcontractorFirmSave.OnlineOnly("Connect to the internet to change this") }
        val c = controller(editing)
        c.openFirm(firm)
        runCurrent()
        assertEquals("Connect to the internet to change this", c.save.value.blocked)
        c.saveFirm()
        runCurrent()
        assertTrue(editing.saved.isEmpty())
        c.cancel()

        editing.blockedAnswer = null
        editing.hasRules = false
        c.openFirm(firm)
        runCurrent()
        assertFalse(c.firm.value!!.ready)
        assertTrue(c.save.value.rulesUnavailable)
        editing.hasRules = true
        c.retry()
        runCurrent()
        assertTrue(c.firm.value!!.ready)
        assertFalse(c.save.value.rulesUnavailable)

        val silent = controller(FakeEditing(), listOf(firm), "SUBCONTRACTOR_CONTACT_POSITIONS")
        silent.openNewOperative(firm)
        runCurrent()
        assertNull(silent.operative.value)
        assertEquals("Couldn't load the rules — try again", FirmNotSaved(null), silent.notSaved.value)
    }

    /**
     * Owner decision 17 Nov ("A save never sticks on Saving…") and iOS's Cancel, never greyed out: a slow save does not
     * hold the person in the firm sheet. It carries on, a late refusal still says so, and a sheet opened since is left alone.
     */
    @Test fun cancelDuringAFirmsSaveClosesTheSheetAndALateFailureStillSaysSo() = runTest {
        val first = CompletableDeferred<SubcontractorFirmSave>()
        val second = CompletableDeferred<SubcontractorFirmSave>()
        val editing = FakeEditing().apply { hold = first }
        val c = controller(editing)
        c.openFirm(firm)
        runCurrent()
        c.saveFirm()
        runCurrent()
        assertTrue(c.save.value.busy)
        c.cancel()
        assertNull(c.firm.value)

        editing.hold = second
        c.openFirm(firm)
        c.change(c.firm.value!!.input.copy(address = "2 High Street"))
        runCurrent()
        assertFalse("a new sheet is not held by the old save", c.save.value.busy)
        c.saveFirm()
        runCurrent()
        first.complete(SubcontractorFirmSave.Failed("Missing or insufficient permissions."))
        runCurrent()
        assertEquals(FirmNotSaved("Missing or insufficient permissions."), c.notSaved.value)
        assertTrue("still saving its own", c.save.value.busy)
        assertEquals("2 High Street", c.firm.value!!.input.address)
        second.complete(SubcontractorFirmSave.Saved)
        runCurrent()
        assertNull(c.firm.value)
        assertEquals(2, editing.finished)
    }

    @Test fun cancelDuringAnOperativesSaveClosesTheSheetAndALateFailureNamesThem() = runTest {
        val slow = CompletableDeferred<SubcontractorFirmSave>()
        val editing = FakeEditing().apply { hold = slow }
        val c = controller(editing)
        c.openOperative(firm, al)
        runCurrent()
        c.changeOperative(c.operative.value!!.form.copy(lastName = "Ashe"))
        runCurrent()
        c.saveOperative()
        runCurrent()
        assertTrue(c.save.value.busy)
        c.cancel()
        assertNull(c.operative.value)
        assertNull(c.notSaved.value)
        slow.complete(SubcontractorFirmSave.Failed("Missing or insufficient permissions."))
        runCurrent()
        assertEquals("the save carried on", listOf("Al Ashe", "Bea Birch"), editing.saved.single().second.contacts.map { it.text("name") })
        assertEquals(FirmNotSaved("Missing or insufficient permissions.", "Al Ashe"), c.notSaved.value)
        assertNull(c.operative.value)
    }

    /** Cancel, then Back off the page: a save once started is not dropped half way. */
    @Test fun aSaveFinishesWhenThePageIsLeftMeanwhile() = runTest {
        val slow = CompletableDeferred<SubcontractorFirmSave>()
        val editing = FakeEditing().apply { hold = slow }
        val page = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val c = controller(editing, scope = page)
        c.openFirm(firm)
        runCurrent()
        c.saveFirm()
        runCurrent()
        c.cancel()
        page.cancel()
        runCurrent()
        assertEquals(0, editing.finished)
        slow.complete(SubcontractorFirmSave.Saved)
        runCurrent()
        assertEquals(1, editing.finished)
    }

    @Test fun aSaveWaitingForTheServerKeepsTheSheetUntilItAnswers() = runTest {
        val answer = CompletableDeferred<SubcontractorFirmSave>()
        val editing = FakeEditing(SubcontractorFirmSave.WaitingForServer(ServerConfirmation { answer.await() }))
        val c = controller(editing)
        c.openFirm(firm)
        runCurrent()
        c.saveFirm()
        runCurrent()
        assertEquals(ServerWaitState.WAITING, c.save.value.serverWait)
        assertNotNull(c.firm.value)
        c.saveFirm()
        runCurrent()
        assertEquals("not twice", 1, editing.saved.size)
        answer.complete(SubcontractorFirmSave.Saved)
        runCurrent()
        assertNull(c.firm.value)
    }

    /** Known issue #1341: Save, then Back, and only then the answer. The alert of a page left before its OK is said too. */
    @Test fun aFirmNotSavedAfterThePageWasLeftIsSaidOverTheApp() = runTest {
        val editing = FakeEditing()
        val c = controller(editing)
        val page = LeftPage(this, c.failed, c.failed, c::dismissNotSaved)
        for ((late, said) in listOf(
            SubcontractorFirmSave.Failed("permission-denied") to LateReason.Words("permission-denied", "Acme Ltd"),
            SubcontractorFirmSave.RulesUnavailable to LateReason.NoRules("Acme Ltd"),
        )) {
            val slow = CompletableDeferred<SubcontractorFirmSave>()
            editing.hold = slow
            page.open()
            c.openNew()
            runCurrent()
            c.change(SubcontractorFirmInput(name = "Acme Ltd", trade = "Roofing"))
            runCurrent()
            c.saveFirm()
            runCurrent()
            page.leave()
            c.cancel()
            slow.complete(late)
            runCurrent()
            assertEquals(listOf<LateReason>(said), page.said)
            assertNull("not a second time on the page", c.notSaved.value)
        }
        val slow = CompletableDeferred<SubcontractorFirmSave>()
        editing.hold = slow
        page.open()
        c.openNew()
        runCurrent()
        c.change(SubcontractorFirmInput(name = "Acme Ltd", trade = "Roofing"))
        runCurrent()
        c.saveFirm()
        slow.complete(SubcontractorFirmSave.Failed("permission-denied"))
        runCurrent()
        assertEquals("the page's own while it is open", emptyList<LateReason>(), page.said)
        page.leave()
        assertEquals(listOf<LateReason>(LateReason.Words("permission-denied", "Acme Ltd")), page.said)
    }

    /** Known issue #1341: the save waits for the server, the person's access changes and the page's model goes; the refusal comes after. */
    @Test fun aFirmRefusedOnceItsModelHasGoneIsSaidOverTheApp() = runTest {
        val late = CompletableDeferred<SubcontractorFirmSave>()
        val model = CoroutineScope(coroutineContext + Job())
        val c = controller(FakeEditing(SubcontractorFirmSave.WaitingForServer(ServerConfirmation { late.await() })), scope = model)
        val page = LeftPage(this, c.failed, c.failed, c::dismissNotSaved, model)
        c.openNew()
        runCurrent()
        c.change(SubcontractorFirmInput(name = "Acme Ltd", trade = "Roofing"))
        runCurrent()
        c.saveFirm()
        runCurrent()
        model.cancel()
        runCurrent()
        late.complete(SubcontractorFirmSave.Failed("permission-denied"))
        runCurrent()
        assertEquals(listOf<LateReason>(LateReason.Words("permission-denied", "Acme Ltd")), page.said)
    }

    // MARK: Android closed the app behind another one (known issue #1742)

    /** An operative's sheet over a new firm's: both are back, and the operative joins the firm that was being typed. */
    @Test fun afterAndroidClosedTheAppAFirmAndItsOperativeAreBackAsTheyWere() = runTest {
        val first = controller(FakeEditing())
        assertNull("no sheet", first.filled())
        first.openNew()
        first.change(SubcontractorFirmInput(name = "Acme Ltd", trade = "Roofing", website = "acme.test"))
        first.openNewOperative(null)
        runCurrent()
        first.changeOperative(first.operative.value!!.form.copy(firstName = "Dee", lastName = "Dale"))
        runCurrent()
        val editing = FakeEditing(SubcontractorFirmSave.Saved)
        // The firms are not read yet when the page is drawn again.
        val c = controller(editing, firms = emptyList())
        c.reopen(first.filled()!!)
        runCurrent()
        assertEquals(first.firm.value to first.operative.value, c.firm.value to c.operative.value)
        assertTrue("nothing is saved by itself", editing.saved.isEmpty())
        c.saveOperative()
        runCurrent()
        c.saveFirm()
        runCurrent()
        val (opened, input) = editing.saved.single()
        assertNull(opened)
        assertEquals("acme.test" to listOf("Dee Dale"), input.website to input.contacts.map { it.text("name") })
        assertNull("saved", c.filled())
    }

    /** A save is judged against the firm as the sheet opened it, whatever somebody else saved while the app was closed. */
    @Test fun anEditedFirmComesBackOverTheFirmItWasOpenedOnAndToNobodyElse() = runTest {
        val id = firm.text("id")
        val first = controller(FakeEditing(), record = id)
        first.openFirm(firm)
        first.change(first.firm.value!!.input.copy(address = "2 High Street"))
        runCurrent()
        val kept = first.filled()!!
        val editing = FakeEditing().apply { hold = CompletableDeferred() }
        val c = controller(editing, record = id)
        c.reopen(kept)
        runCurrent()
        c.saveFirm()
        runCurrent()
        assertEquals(firm to first.firm.value!!.input, editing.saved.single())
        assertNull("it could be saved twice", c.filled())
        editing.hold!!.complete(SubcontractorFirmSave.Failed("no"))
        runCurrent()
        assertEquals("not saved: it is still there to lose", kept, c.filled())
        c.change(c.firm.value!!.input.copy(address = "3 High Street"))
        c.reopen(kept)
        assertEquals("the phone was only turned: the open sheet stays", "3 High Street", c.firm.value!!.input.address)
        c.cancel()
        assertNull(c.filled())
        val others = listOf(
            controller(FakeEditing(), record = "another"), controller(FakeEditing()),
            controller(FakeEditing(), of = session.copy(uid = "u2"), record = id), controller(FakeEditing(), of = session.copy(organizationId = "org2"), record = id),
        ).onEach { it.reopen(kept) }
        runCurrent()
        assertEquals(List(4) { null }, others.map { it.firm.value })
    }

    /** An operative's sheet on the firm's own page: saved with the firm as it was then. */
    @Test fun anOperativeOnTheFirmsPageIsBackAsItWas() = runTest {
        val first = controller(FakeEditing(), record = firm.text("id"))
        first.openOperative(firm, al)
        runCurrent()
        first.changeOperative(first.operative.value!!.form.copy(lastName = "Ashe"))
        runCurrent()
        val editing = FakeEditing(SubcontractorFirmSave.Saved)
        val c = controller(editing, record = firm.text("id"))
        c.reopen(first.filled()!!)
        runCurrent()
        assertNull(c.firm.value)
        assertEquals(first.operative.value, c.operative.value)
        c.saveOperative()
        runCurrent()
        assertEquals(firm, editing.saved.single().first)
        assertNull("saved", c.filled())
    }
}
