package us.projectplanner.android.ui.materials

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.CatalogueEditing
import us.projectplanner.android.data.CatalogueItemInput
import us.projectplanner.android.data.CatalogueSave
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackHaptic
import us.projectplanner.android.ui.feedback.FeedbackPlaying
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.nav.LeftPage

/**
 * The catalogue editor sheet and Remove (parity A50). The units are the rulebook's (`MATERIAL_ORDER_UNITS`,
 * `MATERIAL_ORDER_UNIT_DETAILS` from `material-catalogue-canned.json`, produced with node from the packed
 * `canonical-business.js` 1.122.2); the writes are a fake [CatalogueEditing] answering each outcome, so these tests
 * check only what the sheet shows and when it closes. The writes themselves are `MaterialCatalogueEditorTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogueEditorControllerTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-catalogue-canned.json")!!.readText()).jsonObject

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private class FakeEditing : CatalogueEditing {
        override val connection: StateFlow<Boolean> = MutableStateFlow(true)
        val answers = ArrayDeque<CatalogueSave>()
        /** A slow connection: when set, a create or update answers with it, once it is completed. */
        var hold: CompletableDeferred<CatalogueSave>? = null
        /** Saves that ran to their answer. */
        var finished = 0
        val created = mutableListOf<CatalogueItemInput>()
        val updated = mutableListOf<Triple<String, CatalogueItemInput, CatalogueItemInput>>()
        val deleted = mutableListOf<String>()
        override suspend fun mayManage(session: Session): Boolean = true
        override suspend fun blocked(): CatalogueSave? = null
        val against = mutableListOf<Pair<List<JsonObject>?, Boolean>>()
        override suspend fun create(session: Session, input: CatalogueItemInput, catalogue: List<JsonObject>?, addAnyway: Boolean): CatalogueSave {
            created += input
            against += catalogue to addAnyway
            return (hold?.await() ?: answers.removeFirst()).also { finished++ }
        }
        override suspend fun update(session: Session, id: String, input: CatalogueItemInput, opened: CatalogueItemInput): CatalogueSave {
            updated += Triple(id, input, opened)
            return (hold?.await() ?: answers.removeFirst()).also { finished++ }
        }
        override suspend fun delete(session: Session, id: String): CatalogueSave {
            deleted += id
            return (hold?.await() ?: answers.removeFirst()).also { finished++ }
        }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun engine(silent: Set<String> = emptySet()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent)

    @Test fun aNewItemStartsAsEachWithTheRulebooksUnits() = runTest {
        val c = CatalogueEditorController(engine(), FakeEditing(), this, session)
        c.openNew()
        advanceUntilIdle()
        val ui = c.editor.value!!
        assertNull(ui.editingId)
        assertEquals("Each", ui.input.orderUnit)
        assertEquals(listOf("Each", "Box", "Pack", "Drum", "Reel", "Coil", "Pallet", "Length", "Metre"), ui.units!!.map { it.unit })
        val drum = ui.units!!.first { it.unit == "Drum" }
        assertEquals("Cable on a drum. Add the metres on one drum (50 m).", drum.hint)
        assertEquals(listOf("m"), drum.measures)
        assertEquals("only metres take a decimal point, so only they get that keyboard (iOS)", listOf("Metre"), ui.units!!.filter { it.decimalQuantity }.map { it.unit })
    }

    private val held = canned["refs"]!!.jsonObject["catalogue"]!!.jsonArray.map { it.jsonObject }

    /** The save is given the catalogue only as the server holds it: never this phone's copy or a failed read. */
    @Test fun aNewItemIsCheckedAgainstTheServersCatalogueOnly() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        val states = listOf(ReadState.Loading, ReadState.Ready(held, fromCache = true), ReadState.Ready(held, failedSources = 1), ReadState.Ready(held))
        for (state in states) {
            editing.answers += CatalogueSave.Failed("no")
            c.openNew()
            advanceUntilIdle()
            c.setCatalogue(state)
            c.change(c.editor.value!!.input.copy(name = "Cable"))
            c.save()
            advanceUntilIdle()
        }
        assertEquals(listOf(null, null, null, held), editing.against.map { it.first })
    }

    @Test fun aDuplicateAsksAndAddAnywaySaves() = runTest {
        val editing = FakeEditing().apply { answers += CatalogueSave.Duplicate("Add anyway?"); answers += CatalogueSave.Saved }
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.setCatalogue(ReadState.Ready(held))
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        c.save()
        advanceUntilIdle()
        assertEquals(CatalogueAlert.Duplicate("Add anyway?"), c.alert.value)
        assertEquals("the sheet stays", "Cable", c.editor.value!!.input.name)
        c.addAnyway()
        advanceUntilIdle()
        assertEquals(listOf(false, true), editing.against.map { it.second })
        assertNull(c.editor.value)
        assertNull(c.alert.value)
    }

    @Test fun theCategoriesAlreadyUsedAreSuggested() = runTest {
        val c = CatalogueEditorController(engine(), FakeEditing(), this, session)
        c.openNew()
        advanceUntilIdle()
        assertEquals(emptyList<String>(), c.editor.value!!.categoryChips)
        c.setCatalogue(ReadState.Ready(held))
        advanceUntilIdle()
        assertEquals(listOf("Electrical"), c.editor.value!!.categoryChips)
        c.change(c.editor.value!!.input.copy(category = "plum"))
        advanceUntilIdle()
        assertEquals("nothing that contains it", emptyList<String>(), c.editor.value!!.categoryChips)
    }

    @Test fun changingTheUnitFitsTheMeasureAsIos() = runTest {
        val c = CatalogueEditorController(engine(), FakeEditing(), this, session)
        c.openNew()
        advanceUntilIdle()
        c.selectUnit("Drum")
        assertEquals("m", c.editor.value!!.input.contentMeasure)
        c.change(c.editor.value!!.input.copy(contentAmount = "50"))
        c.selectUnit("Box")
        // Box offers pcs and m: the picked m is kept.
        assertEquals("m", c.editor.value!!.input.contentMeasure)
        c.selectUnit("Pallet")
        // Pallet offers only pcs.
        assertEquals("pcs", c.editor.value!!.input.contentMeasure)
        assertEquals("50", c.editor.value!!.input.contentAmount)
        c.selectUnit("Metre")
        // Metre offers no measure, so nothing is in one.
        assertEquals("", c.editor.value!!.input.contentAmount)
        assertNull(c.editor.value!!.input.contentMeasure)
    }

    /** A new item's id is made in the save: while the server has not answered, another tap would add it again. */
    @Test fun aTapWhileTheSaveWaitsForTheServerAddsNothingMore() = runTest {
        val editing = FakeEditing()
        val answer = CompletableDeferred<CatalogueSave>()
        editing.answers += CatalogueSave.WaitingForServer(ServerConfirmation { answer.await() })
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        c.save()
        runCurrent()
        assertEquals(ServerWaitState.WAITING, c.editor.value!!.serverWait)
        c.save()
        runCurrent()
        assertEquals(1, editing.created.size)
        answer.complete(CatalogueSave.Saved)
        advanceUntilIdle()
        assertNull(c.editor.value)
    }

    /**
     * Owner decision 17 Nov ("A save never sticks on Saving…") and iOS's Cancel, never greyed out: a slow save does not
     * hold the person in the sheet. It carries on, a sheet opened since is left alone, and a late answer that is not a save
     * says so (a duplicate has no sheet to "Add anyway" from, so its words with OK).
     */
    @Test fun cancelDuringASaveClosesTheSheetAndALateFailureStillSaysSo() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        for ((late, said) in listOf(
            CatalogueSave.Failed("permission-denied") to CatalogueAlert.SaveFailed("permission-denied", "Cable"),
            CatalogueSave.Duplicate("Already there.") to CatalogueAlert.SaveFailed("Already there.", "Cable"),
            // Nothing to repeat: the words with OK only, never a Try again that does nothing.
            CatalogueSave.RulesUnavailable to CatalogueAlert.RulesUnavailable(retry = null, "Cable"),
        )) {
            val slow = CompletableDeferred<CatalogueSave>()
            editing.hold = slow
            c.openNew()
            advanceUntilIdle()
            c.change(c.editor.value!!.input.copy(name = "Cable"))
            c.save()
            runCurrent()
            assertTrue(c.editor.value!!.busy)
            c.cancel()
            assertNull(c.editor.value)
            c.openNew()
            advanceUntilIdle()
            c.change(c.editor.value!!.input.copy(name = "Conduit"))
            slow.complete(late)
            runCurrent()
            assertEquals("names the material, whose sheet has closed", said, c.alert.value)
            assertEquals("Conduit" to false, c.editor.value!!.let { it.input.name to it.busy })
            c.dismissAlert()
            c.cancel()
        }
        assertEquals(listOf("Cable", "Cable", "Cable"), editing.created.map { it.name })
    }

    /** Cancel, then Back off the page: a save once started is not dropped half way. */
    @Test fun aSaveFinishesWhenThePageIsLeftMeanwhile() = runTest {
        val slow = CompletableDeferred<CatalogueSave>()
        val editing = FakeEditing().apply { hold = slow }
        val page = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val c = CatalogueEditorController(engine(), editing, page, session)
        c.openNew()
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        c.save()
        runCurrent()
        c.cancel()
        page.cancel()
        runCurrent()
        assertEquals(1 to 0, editing.created.size to editing.finished)
        slow.complete(CatalogueSave.Saved)
        runCurrent()
        assertEquals(1, editing.finished)
    }

    /** The same for "Remove from catalogue": a changed access or another company takes the page with it. */
    @Test fun aRemoveFinishesWhenThePageGoesMeanwhile() = runTest {
        val slow = CompletableDeferred<CatalogueSave>()
        val editing = FakeEditing().apply { hold = slow }
        val page = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        CatalogueEditorController(engine(), editing, page, session).remove("id1")
        runCurrent()
        page.cancel()
        runCurrent()
        assertEquals(listOf("id1") to 0, editing.deleted to editing.finished)
        slow.complete(CatalogueSave.Saved)
        runCurrent()
        assertEquals(1, editing.finished)
    }

    /** The sheet can be typed in while its units are still being read: they must not put back the item as opened. */
    @Test fun whatIsTypedWhileTheSheetOpensIsKept() = runTest {
        val c = CatalogueEditorController(engine(), FakeEditing(), this, session)
        c.openNew()
        assertEquals("still reading the units", emptyList<UnitOption>(), c.editor.value!!.units)
        c.change(c.editor.value!!.input.copy(name = "Cable", brand = "Prysmian"))
        advanceUntilIdle()
        assertEquals("Cable" to "Prysmian", c.editor.value!!.input.let { it.name to it.brand })
        assertTrue(c.editor.value!!.units!!.isNotEmpty())
        assertFalse(c.editor.value!!.busy)

        val stored = CatalogueItemInput(name = "Glue", category = "Fixings")
        c.openEdit("cat1", stored)
        c.change(c.editor.value!!.input.copy(name = "Glue 5L"))
        advanceUntilIdle()
        assertEquals("Glue 5L", c.editor.value!!.input.name)
        assertEquals("the save still compares with the item as stored", stored, c.editor.value!!.opened)
    }

    /** Try again under "Couldn't load the rules" keeps what was typed in an opened item, and the item as stored. */
    @Test fun tryAgainKeepsWhatWasTyped() = runTest {
        val c = CatalogueEditorController(engine(setOf("MATERIAL_ORDER_UNIT_DETAILS")), FakeEditing(), this, session)
        val stored = CatalogueItemInput(name = "Glue", category = "Fixings")
        c.openEdit("cat1", stored)
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Glue 5L"))
        c.retryUnits()
        advanceUntilIdle()
        assertEquals("Glue 5L", c.editor.value!!.input.name)
        assertEquals(stored, c.editor.value!!.opened)
    }

    /** Save looks pressable only when it does something: a name, the units, and no save on its way or waiting. */
    @Test fun saveIsGreyedOutWheneverItWouldDoNothing() {
        val ready = CatalogueEditorUi(null, CatalogueItemInput(name = "Cable"), opened = null, units = emptyList())
        assertTrue(ready.saveEnabled)
        assertFalse(ready.copy(input = CatalogueItemInput(name = " ")).saveEnabled)
        assertFalse(ready.copy(units = null).saveEnabled)
        assertFalse(ready.copy(busy = true).saveEnabled)
        assertFalse(ready.copy(serverWait = ServerWaitState.WAITING).saveEnabled)
    }

    /** Cancel while the units are still being read: the sheet does not come back once they are. */
    @Test fun cancelWhileTheSheetOpensKeepsItClosed() = runTest {
        val c = CatalogueEditorController(engine(), FakeEditing(), this, session)
        c.openNew()
        c.cancel()
        advanceUntilIdle()
        assertNull(c.editor.value)
    }

    /**
     * Known issue #128: a sheet whose save waits for the server can be cancelled and another opened and saved. The first
     * save's late answer must not clear or close the second sheet; a late refusal of the first still says so.
     */
    @Test fun aLateAnswerForAClosedSheetLeavesTheNewSheetAlone() = runTest {
        val editing = FakeEditing()
        val first = CompletableDeferred<CatalogueSave>()
        val second = CompletableDeferred<CatalogueSave>()
        editing.answers += CatalogueSave.WaitingForServer(ServerConfirmation { first.await() })
        editing.answers += CatalogueSave.WaitingForServer(ServerConfirmation { second.await() })
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        c.save()
        runCurrent()
        assertEquals(ServerWaitState.WAITING, c.editor.value!!.serverWait)
        c.cancel()
        assertNull(c.editor.value)
        c.openNew()
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Conduit"))
        c.save()
        runCurrent()
        assertEquals(ServerWaitState.WAITING, c.editor.value!!.serverWait)

        first.complete(CatalogueSave.Failed("permission-denied"))
        runCurrent()
        assertEquals("Conduit", c.editor.value!!.input.name)
        assertEquals("the second sheet still waits", ServerWaitState.WAITING, c.editor.value!!.serverWait)
        assertEquals(CatalogueAlert.SaveFailed("permission-denied", "Cable"), c.alert.value)

        second.complete(CatalogueSave.Saved)
        runCurrent()
        assertNull("the second sheet closes on its own answer", c.editor.value)
        advanceUntilIdle()
    }

    /** Known issue #128: a sheet closed while waiting still says when the late answer is not a save, not only a haptic. */
    @Test fun aLateAnswerThatIsNotSavedForAClosedSheetShowsAnAlert() = runTest {
        val editing = FakeEditing()
        val late = CompletableDeferred<CatalogueSave>()
        editing.answers += CatalogueSave.WaitingForServer(ServerConfirmation { late.await() })
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        c.save()
        runCurrent()
        c.cancel()
        late.complete(CatalogueSave.NotAllowed)
        runCurrent()
        assertTrue("a late NotAllowed is shown", c.alert.value != null)
        advanceUntilIdle()
    }

    /** Known issue #128: a late save for a sheet closed meanwhile shows nothing and plays nothing (as before; iOS too). */
    @Test fun aLateSaveForAClosedSheetPlaysNothing() = runTest {
        val played = mutableListOf<Any>()
        val before = Feedback.player
        val editing = FakeEditing()
        val late = CompletableDeferred<CatalogueSave>()
        editing.answers += CatalogueSave.WaitingForServer(ServerConfirmation { late.await() })
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        c.save()
        runCurrent()
        c.cancel()
        Feedback.player = object : FeedbackPlaying {
            override fun play(event: FeedbackEvent) { played += event }
            override fun playHaptic(haptic: FeedbackHaptic) { played += haptic }
            override fun soundsEnabled() = true
        }
        try {
            late.complete(CatalogueSave.Saved)
            runCurrent()
        } finally {
            Feedback.player = before
        }
        assertTrue("nothing played: $played", played.isEmpty())
        assertNull(c.alert.value)
        advanceUntilIdle()
    }

    @Test fun saveClosesTheSheetOnlyOnceTheSaveAnswers() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.save()
        assertTrue("a blank name is not saved", editing.created.isEmpty())
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        editing.answers += CatalogueSave.Saved
        c.save()
        assertTrue(c.editor.value!!.busy)
        advanceUntilIdle()
        assertNull(c.editor.value)
        assertEquals("Cable", editing.created.single().name)
    }

    @Test fun aRefusalLeavesWhatWasTyped() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        editing.answers += CatalogueSave.Invalid("Enter what is in one as a number above 0, or leave it blank.")
        c.save()
        advanceUntilIdle()
        assertEquals("Enter what is in one as a number above 0, or leave it blank.", c.editor.value!!.contentError)
        assertEquals("Cable", c.editor.value!!.input.name)
        // Being put right: the old reason goes.
        c.change(c.editor.value!!.input.copy(contentAmount = "50"))
        assertNull(c.editor.value!!.contentError)

        editing.answers += CatalogueSave.OnlineOnly("Connect to the internet to change this")
        c.save()
        advanceUntilIdle()
        assertEquals(CatalogueAlert.SaveFailed("Connect to the internet to change this"), c.alert.value)
        assertEquals("Cable", c.editor.value!!.input.name)

        c.dismissAlert()
        editing.answers += CatalogueSave.RulesUnavailable
        editing.answers += CatalogueSave.Saved
        c.save()
        advanceUntilIdle()
        assertTrue(c.alert.value is CatalogueAlert.RulesUnavailable)
        c.retryAlert()
        advanceUntilIdle()
        assertNull(c.alert.value)
        assertNull(c.editor.value)
        assertEquals(4, editing.created.size)
    }

    @Test fun anEditSendsTheItemAsOpened() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        val stored = CatalogueItemInput(name = "Cable", orderUnit = "Drum", contentAmount = "50", contentMeasure = "m")
        c.openEdit("id1", stored)
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable 2.5mm"))
        editing.answers += CatalogueSave.NothingToSave
        c.save()
        advanceUntilIdle()
        assertNull(c.editor.value)
        val (id, input, opened) = editing.updated.single()
        assertEquals("id1", id)
        assertEquals("Cable 2.5mm", input.name)
        assertEquals(stored, opened)
    }

    @Test fun withoutTheUnitsTheSheetSaysSoAndTriesAgain() = runTest {
        val c = CatalogueEditorController(engine(setOf("MATERIAL_ORDER_UNIT_DETAILS")), FakeEditing(), this, session)
        c.openNew()
        advanceUntilIdle()
        assertNull(c.editor.value!!.units)
        c.retryUnits()
        advanceUntilIdle()
        assertNull(c.editor.value!!.units)
    }

    /** Known issue #1341: Save or Remove, then Back, and only then the answer. The words on a sheet still open stay on it. */
    @Test fun anItemNotSavedOrRemovedAfterThePageWasLeftIsSaidOverTheApp() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, backgroundScope, session)
        c.setCatalogue(ReadState.Ready(held))
        val page = LeftPage(this, c.failed, c.unread, c::failedTold)
        val slow = CompletableDeferred<CatalogueSave>()
        editing.hold = slow
        c.openNew()
        runCurrent()
        c.change(c.editor.value!!.input.copy(name = "Glue"))
        c.save()
        page.leave()
        c.cancel()
        slow.complete(CatalogueSave.Failed("permission-denied"))
        runCurrent()
        assertEquals(listOf<LateReason>(LateReason.Words("permission-denied", "Glue")), page.said)
        assertNull("not a second time on the page", c.alert.value)

        editing.hold = null
        editing.answers += CatalogueSave.Failed("permission-denied")
        page.open()
        c.remove(held.first().text("id")!!)
        runCurrent()
        assertEquals("the page's own while it is open", emptyList<LateReason>(), page.said)
        page.leave()
        assertEquals("left before its OK", listOf<LateReason>(LateReason.Words("permission-denied", held.first().text("name"))), page.said)

        editing.answers += CatalogueSave.Invalid("Metres need a length.")
        page.open()
        c.openNew()
        runCurrent()
        c.change(c.editor.value!!.input.copy(name = "Glue"))
        c.save()
        runCurrent()
        page.leave()
        assertEquals("it stood on the sheet", emptyList<LateReason>(), page.said)
    }

    @Test fun removeAsksThenClosesTheDetailPage() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.askRemove()
        assertTrue(c.confirmRemove.value)
        editing.answers += CatalogueSave.Failed("Missing or insufficient permissions.")
        c.remove("id1")
        assertFalse(c.confirmRemove.value)
        advanceUntilIdle()
        assertEquals(CatalogueAlert.DeleteFailed("Missing or insufficient permissions."), c.alert.value)
        assertFalse(c.removed.value)
        c.dismissAlert()
        editing.answers += CatalogueSave.RulesUnavailable
        editing.answers += CatalogueSave.Saved
        c.remove("id1")
        advanceUntilIdle()
        assertTrue(c.alert.value is CatalogueAlert.RulesUnavailable)
        assertFalse(c.removed.value)
        // Try again repeats the remove; the page closes through [removed], no callback is kept.
        c.retryAlert()
        advanceUntilIdle()
        assertTrue(c.removed.value)
        assertEquals(listOf("id1", "id1", "id1"), editing.deleted)
    }

    @Test fun anEditKeepsWhatIsInOneAsStored() = runTest {
        // A stored Drum holding "100 pcs" (Drum offers only m): opened as stored, never fitted to "100 m".
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        val stored = CatalogueItemInput(name = "Cable", orderUnit = "Drum", contentAmount = "100", contentMeasure = "pcs")
        c.openEdit("id1", stored)
        advanceUntilIdle()
        assertEquals(stored, c.editor.value!!.input)
        assertEquals(stored, c.editor.value!!.opened)
        c.change(c.editor.value!!.input.copy(name = "Cable 2"))
        editing.answers += CatalogueSave.Saved
        c.save()
        advanceUntilIdle()
        val (_, input, opened) = editing.updated.single()
        assertEquals("pcs", input.contentMeasure)
        assertEquals("100", input.contentAmount)
        // Unit and what is in one unchanged, so `materialContentError` is not asked (MaterialCatalogueEditor) and nothing new is meant.
        assertEquals(Triple(opened.orderUnit, opened.contentAmount, opened.contentMeasure), Triple(input.orderUnit, input.contentAmount, input.contentMeasure))
    }

    @Test fun aRefusedPermissionSaysSoInTheRulebooksWords() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        editing.answers += CatalogueSave.NotAllowed
        c.save()
        advanceUntilIdle()
        assertEquals(CatalogueAlert.SaveFailed("you no longer have permission"), c.alert.value)
        c.dismissAlert()
        editing.answers += CatalogueSave.NotAllowed
        c.remove("id1")
        advanceUntilIdle()
        assertEquals(CatalogueAlert.DeleteFailed("you no longer have permission"), c.alert.value)
        // Without the rulebook's words: "Couldn't load the rules — try again", never a blank message.
        val silent = CatalogueEditorController(engine(setOf(CatalogueEditorController.PERMISSION_MESSAGE)), editing, this, session)
        editing.answers += CatalogueSave.NotAllowed
        silent.remove("id1")
        advanceUntilIdle()
        assertTrue(silent.alert.value is CatalogueAlert.RulesUnavailable)
    }

    @Test fun theSheetIsFilledFromTheRulebooksReader() {
        val row = canned["refs"]!!.jsonObject["apple"]!!.jsonObject
        val input = catalogueItemInput(row)
        assertEquals("apple box", input.name)
        assertEquals("Other", input.category)
        assertEquals(row["orderUnit"]!!.jsonPrimitive.content, input.orderUnit)
    }

    /** Known issue #1341: the save waits for the server, the person's access changes and the page's model goes; the refusal comes after. */
    @Test fun anItemRefusedOnceItsModelHasGoneIsSaidOverTheApp() = runTest {
        for (closed in listOf(false, true)) {
            val late = CompletableDeferred<CatalogueSave>()
            val model = CoroutineScope(coroutineContext + Job())
            // The real engine runs its script on another thread: nothing asked of it with a cancelled scope is answered.
            val canned = engine()
            val rules = object : RulebookEngine by canned {
                override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
                    currentCoroutineContext().ensureActive()
                    return calls.map { if (it.function == CatalogueEditorController.PERMISSION_MESSAGE) RuleAnswer.Value(JsonPrimitive("You don't have permission")) else canned.batch(listOf(it)).single() }
                }
            }
            val c = CatalogueEditorController(rules, FakeEditing().apply { answers += CatalogueSave.WaitingForServer(ServerConfirmation { late.await() }) }, model, session)
            val page = LeftPage(this, c.failed, c.unread, c::failedTold, model)
            c.openNew()
            runCurrent()
            c.change(c.editor.value!!.input.copy(name = "Glue"))
            c.save()
            runCurrent()
            if (closed) c.cancel()
            model.cancel()
            runCurrent()
            late.complete(CatalogueSave.NotAllowed)
            runCurrent()
            assertEquals("closed $closed", listOf<LateReason>(LateReason.Words("You don't have permission", "Glue")), page.said)
        }
    }

    // MARK: Android closed the app behind another one (known issue #1742)

    @Test fun afterAndroidClosedTheAppACatalogueItemIsBackAsItWas() = runTest {
        val first = CatalogueEditorController(engine(), FakeEditing(), this, session)
        assertNull("no sheet", first.filled())
        first.openNew()
        first.change(first.editor.value!!.input.copy(name = "Cable"))
        assertEquals("while its units are read as well", "Cable", CatalogueEditorController(engine(), FakeEditing(), this, session).also { it.reopen(first.filled()!!) }.editor.value!!.input.name)
        advanceUntilIdle()
        first.selectUnit("Drum")
        first.change(first.editor.value!!.input.copy(contentAmount = "50"))
        val editing = FakeEditing().apply { answers += CatalogueSave.Saved }
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.reopen(first.filled()!!)
        advanceUntilIdle()
        assertEquals(first.editor.value, c.editor.value)
        assertTrue("nothing is saved by itself", editing.created.isEmpty())
        c.save()
        advanceUntilIdle()
        assertEquals(listOf(first.editor.value!!.input), editing.created)
        assertNull("saved", c.filled())
    }

    /** A save is given the item as the sheet opened it, whatever somebody else saved while the app was closed. */
    @Test fun anEditedItemComesBackOverTheItemItWasOpenedOnAndToNobodyElse() = runTest {
        val stored = CatalogueItemInput(name = "Cable", orderUnit = "Drum", contentAmount = "100", contentMeasure = "pcs")
        fun again(kept: String, editing: FakeEditing = FakeEditing(), of: Session = session, record: String? = "id1") =
            CatalogueEditorController(engine(), editing, this, of, record).also { it.reopen(kept) }
        val first = again("")
        first.openEdit("id1", stored)
        advanceUntilIdle()
        first.change(stored.copy(name = "Cable 2.5mm"))
        val kept = first.filled()!!
        val editing = FakeEditing().apply { hold = CompletableDeferred() }
        val c = again(kept, editing)
        advanceUntilIdle()
        assertEquals("what is in one stays as stored", stored.copy(name = "Cable 2.5mm"), c.editor.value!!.input)
        c.save()
        advanceUntilIdle()
        assertEquals(Triple("id1", stored.copy(name = "Cable 2.5mm"), stored), editing.updated.single())
        assertNull("it could be saved twice", c.filled())
        editing.hold!!.complete(CatalogueSave.Failed("no"))
        advanceUntilIdle()
        assertEquals("not saved: it is still there to lose", kept, c.filled())
        c.change(stored.copy(name = "Other"))
        c.reopen(kept)
        assertEquals("the phone was only turned: the open sheet stays", "Other", c.editor.value!!.input.name)
        c.cancel()
        assertNull(c.filled())
        val others = listOf(again(kept, record = "id2"), again(kept, record = null), again(kept, of = session.copy(uid = "u2")), again(kept, of = session.copy(organizationId = "org2")))
        assertEquals(List(4) { null }, others.map { it.editor.value })
    }
}
