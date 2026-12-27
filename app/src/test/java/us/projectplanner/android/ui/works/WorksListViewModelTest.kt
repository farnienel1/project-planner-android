package us.projectplanner.android.ui.works

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.MyWorksPicker
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.OwnSave
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WorksListState
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxReplayer
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.WorksCard
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackHaptic
import us.projectplanner.android.ui.feedback.FeedbackPlaying
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.ui.offline.ConnectionRefresh

/**
 * The lists' model with stand-in rulebook answers: a new visit to the tab starts again, and the ⚙ My list's Save
 * (iOS `MyWorksPickerSheet.save`) closes the sheet only once something holds the list.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorksListViewModelTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    /** Stand-in answers, enough for the ⚙ picker; [silent] names give no answer. */
    private class Engine : RulebookEngine {
        val silent = mutableSetOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        /** While set, `myWorksPicksAfterToggle` waits for it. */
        var holdToggles: CompletableDeferred<Unit>? = null
        /** While set, `myWorksPicksWriteFields` waits for it. */
        var holdFields: CompletableDeferred<Unit>? = null
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (function == "myWorksPicksAfterToggle") holdToggles?.await()
            if (function == "myWorksPicksWriteFields") holdFields?.await()
            return answer(function, args)
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent")
            val value: JsonElement = when (function) {
                "syncWriteAllowed" -> JsonPrimitive(true)
                // Not a missing document: the server's own refusal keeps its message (`FirestoreWriter.refusal` asks each time).
                "editOfMissingDocumentIsRefused" -> JsonPrimitive(false)
                "offlineAvailability" -> JsonPrimitive("allowedOffline")
                "OFFLINE_PENDING_SYNC_LABEL" -> JsonPrimitive("Pending sync")
                "myWorksPicksPath" -> JsonPrimitive("organizations/o1/worksListPicks/u1")
                "myWorksPicksWriteFields" -> JsonObject(mapOf(args[0].jsonPrimitive.content to args[1], "updatedAt" to JsonNull))
                "myWorksPicksAfterToggle" -> JsonArray((args[0] as JsonArray) + args[1])
                "worksListSearch" -> JsonArray((args[0] as JsonArray).filter { args[1].jsonPrimitive.content.isEmpty() })
                else -> return RuleAnswer.NoAnswer("not canned")
            }
            return RuleAnswer.Value(value)
        }
    }

    /** Takes every `set` and answers when the test says so. */
    private class Sink : WriteSink {
        val sets = mutableListOf<Pair<Map<String, Any?>, (Throwable?) -> Unit>>()
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) { sets += fields to onComplete }
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no update here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no transaction here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no batch here")
        override fun errorCode(error: Throwable): String? = null
    }

    private class MemoryFile(private val full: Boolean = false) : OutboxFile {
        private var text: String? = null
        override fun read(): String? = text
        override fun write(text: String) { if (full) throw java.io.IOException("No space left on device") else this.text = text }
        override fun keepAside(text: String) = Unit
    }

    private val session = Session(
        uid = "u1", email = "me@example.test", organizationId = "o1", organizationName = "Test", timeZone = "Europe/London",
        permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(mapOf("role" to JsonPrimitive("admin"))),
    )

    private fun job(id: String) = JsonObject(mapOf("id" to JsonPrimitive(id), "siteName" to JsonPrimitive("Site $id"), "jobNumber" to JsonPrimitive("P-$id")))

    private val list = WorksListState.Ready(
        visible = emptyList(), tabs = emptyMap(), counts = emptyMap(), statuses = emptyMap(), cards = emptyMap(), defaultTab = "mine",
        hasMine = true, mine = emptyList(), myTabLabel = "My Projects", myEmptyTitle = "Nothing yet", operativeMode = false,
        fromCache = false, failedSources = 0,
        picker = MyWorksPicker(
            rows = listOf(job("j1"), job("j2")).map { JsonObject(mapOf("job" to it, "picked" to JsonPrimitive(false))) },
            storedIds = listOf("j1"), startsFromPrefill = false,
        ),
    )

    private class Harness(val engine: Engine, val sink: Sink, val online: MutableStateFlow<Boolean>, val model: WorksListViewModel)

    private fun TestScope.harness(online: Boolean = true, list: Flow<WorksListState> = MutableStateFlow(this@WorksListViewModelTest.list), retries: ReadRetries? = null, fullPhone: Boolean = false): Harness {
        val engine = Engine()
        val sink = Sink()
        val isOnline = MutableStateFlow(online)
        val store = OutboxStore(engine, MemoryFile(fullPhone), Dispatchers.Unconfined)
        val writer = FirestoreWriter(engine, sink, PendingWrites())
        val model = WorksListViewModel(
            OwnAccountWriter(engine, writer, store, isOnline),
            OfflineGate(engine),
            object : Connectivity { override val isOnline = isOnline },
            OfflineSyncControl(store, OutboxReplayer(store, writer, engine, backgroundScope), isOnline, backgroundScope),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
        model.open(session, engine, list, "projects", asked = retries?.asked)
        return Harness(engine, sink, isOnline, model)
    }

    private fun played(body: () -> Unit): List<FeedbackEvent> {
        val events = mutableListOf<FeedbackEvent>()
        val before = Feedback.player
        Feedback.player = object : FeedbackPlaying {
            override fun play(event: FeedbackEvent) { events += event }
            override fun playHaptic(haptic: FeedbackHaptic) = Unit
            override fun soundsEnabled() = true
        }
        try { body() } finally { Feedback.player = before }
        return events
    }

    private val Harness.ready: WorksUi.Ready get() = model.ui.value as WorksUi.Ready

    /** iOS `save()`: `try onSave(ids)` hands the list to Firestore, then `dismiss()`; the server's answer is not awaited. */
    @Test fun theSheetClosesAsSoonAsFirestoreHoldsTheList() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.openPicker()
        h.model.togglePick("j2", picked = true)
        h.model.savePicker()
        assertEquals(1, h.sink.sets.size)
        assertEquals(listOf("j1", "j2"), h.sink.sets.single().first["projects"])
        assertNull(h.model.sheet.value)
        assertNull(h.ready.pickerNote)
        h.sink.sets.single().second(null)
        assertNull(h.ready.pickerNote)
    }

    /** Known issue #1870: the rulebook was still busy with a tick when Save was tapped, and the list was saved without it. */
    @Test fun aTickJustBeforeSaveIsSavedToo() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.openPicker()
        val answer = CompletableDeferred<Unit>()
        h.engine.holdToggles = answer
        h.model.togglePick("j2", picked = true)
        h.model.savePicker()
        assertTrue("not without the tick", h.sink.sets.isEmpty())
        h.model.togglePick("j3", picked = true) // after Save: not in the list that is saved, so never shown as ticked
        answer.complete(Unit)
        assertEquals(listOf("j1", "j2"), h.sink.sets.single().first["projects"])
        assertNull(h.model.sheet.value)
    }

    /** Cancel while Save still waits for a tick: nothing is saved. */
    @Test fun cancelBeforeTheTickIsAnsweredSavesNothing() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.openPicker()
        val answer = CompletableDeferred<Unit>()
        h.engine.holdToggles = answer
        h.model.togglePick("j2", picked = true)
        h.model.savePicker()
        h.model.closePicker()
        answer.complete(Unit)
        assertTrue(h.sink.sets.isEmpty())
        assertNull(h.model.sheet.value)
    }

    /** No answer to the tick Save waits for: the sheet stays, says so, and Save can be tapped again. */
    @Test fun aTickWithoutAnAnswerIsNotSavedWithoutAWord() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.openPicker()
        val answer = CompletableDeferred<Unit>()
        h.engine.holdToggles = answer
        h.model.togglePick("j2", picked = true)
        h.model.savePicker()
        h.engine.silent += "myWorksPicksAfterToggle"
        answer.complete(Unit)
        assertTrue(h.sink.sets.isEmpty())
        assertNull(h.model.sheet.value!!.shown)
        assertFalse(h.model.sheet.value!!.saving)
    }

    /** Known issue #1870: Save tapped once "Couldn't load the rules" already stood saved the list without that tick. */
    @Test fun saveAsksAgainForATickThatHadNoAnswer() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.openPicker()
        h.engine.silent += "myWorksPicksAfterToggle"
        h.model.togglePick("j2", picked = true)
        assertNull("the message stands", h.model.sheet.value!!.shown)
        // A search or a chip does not bring the rows back without the tick.
        h.model.pickerSearch("")
        assertNull(h.model.sheet.value!!.shown)
        assertEquals(listOf(FeedbackEvent.ACTION_REFUSED), played { h.model.savePicker() })
        assertTrue("not without the tick", h.sink.sets.isEmpty())
        assertNull(h.model.sheet.value!!.shown)
        assertFalse(h.model.sheet.value!!.saving)

        // The rules are back: one tap.
        h.engine.silent.clear()
        h.model.savePicker()
        assertEquals(listOf("j1", "j2"), h.sink.sets.single().first["projects"])
        assertNull(h.model.sheet.value)
    }

    /** Try again under the message asks for the tick too, and shows its row ticked. */
    @Test fun tryAgainAsksForATickThatHadNoAnswer() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        val h = harness(retries = retries)
        h.model.openPicker()
        h.engine.silent += "myWorksPicksAfterToggle"
        h.model.togglePick("j2", picked = true)
        retries.askAndWait()
        assertNull("still no answer", h.model.sheet.value!!.shown)
        h.engine.silent.clear()
        retries.askAndWait()
        assertEquals(listOf("j1", "j2"), h.model.sheet.value!!.shown!!.map { it.id })
        assertTrue(h.model.sheet.value!!.isPicked("j2"))
    }

    /** Only a tick holds Save back: a search the rulebook has no answer to changes nothing in the list. */
    @Test fun aSearchWithoutAnAnswerDoesNotHoldSaveBack() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.openPicker()
        h.model.togglePick("j2", picked = true)
        h.engine.silent += "worksListSearch"
        h.model.pickerSearch("acme")
        assertNull(h.model.sheet.value!!.shown)
        h.model.savePicker()
        assertEquals(listOf("j1", "j2"), h.sink.sets.single().first["projects"])
        assertNull(h.model.sheet.value)
    }

    /** The list was saved on another device and the ticks could not be laid over it: Save asks again, and never puts the older list back. */
    @Test fun ticksThatCouldNotBeLaidOverANewerListAreAskedForBySave() = runTest(UnconfinedTestDispatcher()) {
        val changed = MutableStateFlow<WorksListState>(list)
        val h = harness(list = changed)
        h.model.openPicker()
        h.model.togglePick("j2", picked = true)
        h.engine.silent += "myWorksPicksAfterToggle"
        changed.value = list.copy(picker = list.picker!!.copy(storedIds = listOf("j9")))
        assertNull(h.model.sheet.value!!.shown)
        h.engine.silent.clear()
        h.model.savePicker()
        assertEquals(listOf("j9", "j2"), h.sink.sets.single().first["projects"])
    }

    /** iOS `catch { errorMessage = … }`: nothing could be handed over, so the sheet stays with the ticks and says why. */
    @Test fun aSaveNobodyTookKeepsTheSheetOpenWithItsTicks() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.openPicker()
        h.model.togglePick("j2", picked = true)
        h.engine.silent += "myWorksPicksWriteFields"
        val events = played { h.model.savePicker() }
        val open = h.model.sheet.value!!
        assertEquals(OwnSave.RulesUnavailable, open.error)
        assertEquals(listOf("j1", "j2"), open.ids)
        assertFalse(open.saving)
        assertTrue(h.sink.sets.isEmpty())
        assertNull(h.ready.pickerNote)
        assertEquals(1, events.size)

        // The next Save clears the message and goes through.
        h.engine.silent.clear()
        h.model.savePicker()
        assertEquals(1, h.sink.sets.size)
        assertNull(h.model.sheet.value)
    }

    /** The server refusing it later shows on the list, as iOS (`MyWorksPicksModel.show(.refused)`): the sheet is gone. */
    @Test fun aRefusalFromTheServerShowsOnTheList() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.openPicker()
        h.model.savePicker()
        h.sink.sets.single().second(IllegalStateException("Missing or insufficient permissions."))
        assertNull(h.model.sheet.value)
        assertEquals(PickerNote.Failed("Please try again."), h.ready.pickerNote)
    }

    @Test fun offlineTheQueueTakesItAndTheSheetCloses() = runTest(UnconfinedTestDispatcher()) {
        val h = harness(online = false)
        h.model.openPicker()
        h.model.savePicker()
        assertNull(h.model.sheet.value)
        assertTrue(h.sink.sets.isEmpty())
        assertEquals(PickerNote.PendingSync("Pending sync"), h.ready.pickerNote)
    }

    /** Known issue #1727: a phone with no space left keeps the sheet open with its ticks, and says it was not saved. */
    @Test fun aListAFullPhoneCannotKeepStaysOnTheSheet() = runTest(UnconfinedTestDispatcher()) {
        val h = harness(online = false, fullPhone = true)
        h.model.openPicker()
        h.model.togglePick("j2", picked = true)
        val events = played { h.model.savePicker() }
        val open = h.model.sheet.value!!
        assertTrue(open.error is OwnSave.Failed)
        assertEquals(listOf("j1", "j2"), open.ids)
        assertFalse(open.saving)
        assertNull("nothing is said to wait", h.ready.pickerNote)
        assertEquals(listOf(FeedbackEvent.ACTION_REFUSED), events)
    }

    /** iOS builds the screen anew each time the tab is chosen: the rulebook's default tab, no search. */
    @Test fun aNewVisitStartsOnTheDefaultTabAndTheSameVisitKeepsTheTab() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.visited(1, 0, "")
        h.model.choose("active")
        h.model.search("acme")
        // Back from a job page: the same visit, the field still holding its text.
        h.model.visited(1, 0, "acme")
        assertEquals("active", h.ready.tab)
        assertEquals("acme", h.ready.query)
        // Another tab was open in between: the screen is new, its field empty.
        h.model.visited(3, 0, "")
        assertEquals("mine", h.ready.tab)
        assertEquals("", h.ready.query)
    }

    /** iOS `selectTab` while the list is already open (a menu row): the default filter again, the search kept. */
    @Test fun choosingTheListAgainFromAMenuGoesBackToTheDefaultTab() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.visited(1, 0, "")
        h.model.choose("active")
        h.model.search("acme")
        h.model.visited(1, 1, "acme")
        assertEquals("mine", h.ready.tab)
        assertEquals("acme", h.ready.query)
    }

    /** The saved list changes while a Save is closing the sheet: Save waits for its ticks on that list, and nothing opens the sheet again. */
    @Test fun aSaveDuringTheCheckOfAChangedListLeavesTheSheetClosed() = runTest(UnconfinedTestDispatcher()) {
        val changed = MutableStateFlow<WorksListState>(list)
        val h = harness(list = changed)
        h.model.openPicker()
        h.model.togglePick("j2", picked = true)
        val answer = CompletableDeferred<Unit>()
        h.engine.holdToggles = answer
        // The list was saved on another device: the ticks are replayed on it, and the rulebook has not answered yet.
        changed.value = list.copy(picker = list.picker!!.copy(storedIds = listOf("j9")))
        h.model.savePicker()
        assertTrue("never the older list", h.sink.sets.isEmpty())
        answer.complete(Unit)
        assertEquals(listOf("j9", "j2"), h.sink.sets.single().first["projects"])
        assertNull(h.model.sheet.value)
    }

    /** Cancel and ⚙ again while the rulebook still thinks about a tick, or lays one over a changed list: the new sheet starts without it. */
    @Test fun aTickOfACancelledSheetIsNotInTheNextOne() = runTest(UnconfinedTestDispatcher()) {
        for (listChanged in listOf(false, true)) for (answered in listOf(true, false)) {
            val stored = MutableStateFlow<WorksListState>(list)
            val h = harness(list = stored)
            h.model.openPicker()
            val answer = CompletableDeferred<Unit>()
            if (listChanged) h.model.togglePick("j2", picked = true)
            h.engine.holdToggles = answer
            if (listChanged) stored.value = list.copy(picker = list.picker!!.copy(storedIds = listOf("j9"))) else h.model.togglePick("j2", picked = true)
            h.model.closePicker()
            h.model.openPicker()
            if (!answered) h.engine.silent += "myWorksPicksAfterToggle"
            answer.complete(Unit)
            val open = h.model.sheet.value!!
            val case = "list changed: $listChanged, answered: $answered"
            assertEquals(case, listOf(if (listChanged) "j9" else "j1"), open.ids)
            assertEquals(case, emptyList<Pair<String, Boolean>>(), open.toggles + open.waiting)
            assertEquals(case, listOf("j1", "j2"), open.shown?.map { it.id })
        }
    }

    /** Save, Cancel while the rulebook is slow, ⚙ again, another tick and Save: the first save ends without closing the second sheet, whose list is saved too. */
    @Test fun aSaveOfACancelledSheetDoesNotCloseTheNextOne() = runTest(UnconfinedTestDispatcher()) {
        for (firstIsHandedOver in listOf(true, false)) {
            val h = harness()
            h.model.openPicker()
            h.model.togglePick("j2", picked = true)
            val first = CompletableDeferred<Unit>()
            h.engine.holdFields = first
            h.model.savePicker()
            h.model.closePicker()
            h.model.openPicker()
            val tick = CompletableDeferred<Unit>()
            h.engine.holdToggles = tick
            h.model.togglePick("j3", picked = true)
            h.model.savePicker()
            if (!firstIsHandedOver) h.engine.silent += "myWorksPicksWriteFields"
            first.complete(Unit)
            val open = h.model.sheet.value!!
            assertTrue("first handed over: $firstIsHandedOver", open.saving)
            assertNull(open.error)
            h.engine.silent.clear()
            tick.complete(Unit)
            assertEquals(listOf("j1", "j3"), h.sink.sets.last().first["projects"])
            assertNull(h.model.sheet.value)
        }
    }

    /** The tick got its answer from Save, but nothing took the list: only the red line stays, the rows are back. */
    @Test fun theRowsAreBackWhenOnlyTheSaveFailed() = runTest(UnconfinedTestDispatcher()) {
        val h = harness()
        h.model.openPicker()
        h.engine.silent += "myWorksPicksAfterToggle"
        h.model.togglePick("j2", picked = true)
        assertNull(h.model.sheet.value!!.shown)
        h.engine.silent.clear()
        h.engine.silent += "myWorksPicksWriteFields"
        h.model.savePicker()
        val open = h.model.sheet.value!!
        assertEquals(OwnSave.RulesUnavailable, open.error)
        assertEquals(listOf("j1", "j2"), open.shown?.map { it.id })
        assertTrue(open.isPicked("j2"))
    }

    /** The jobs could not be read: Retry asks for them again, "Loading projects..." shows meanwhile, then the jobs. */
    @Test fun aListThatFailedLoadsAgainOnRetryAndShowsItsJobs() = runTest(UnconfinedTestDispatcher()) {
        val state = MutableStateFlow<WorksListState>(list.copy(counts = mapOf("all" to 0), failedSources = 1))
        val h = harness(list = state)
        val retries = ReadRetries()
        val answer = CompletableDeferred<Unit>()
        retries.add {
            backgroundScope.launch {
                answer.await()
                state.value = list.copy(visible = listOf(job("j1")), counts = mapOf("all" to 1))
            }
        }
        val refresh = ConnectionRefresh(backgroundScope, retries::askAndWait) {}
        fun shown() = h.model.ui.value.whileAsking(refresh.refreshing.value)

        assertTrue((shown() as WorksUi.Ready).offline)
        refresh.refresh()
        assertEquals(WorksUi.Loading, shown())
        answer.complete(Unit)
        assertFalse(refresh.refreshing.value)
        val loaded = shown() as WorksUi.Ready
        assertFalse(loaded.offline)
        assertEquals(1, loaded.counts["all"])
    }

    /** A row's address is the list's `tidyUkPostcodesInText` answer (iOS `displaySiteAddress`), never the stored text. */
    @Test fun aRowShowsItsAddressAsTheJobsPageDoes() = runTest(UnconfinedTestDispatcher()) {
        val stored = JsonObject(job("j1") + ("siteAddress" to JsonPrimitive("1 High St, London SW1X9HR")))
        val card = WorksCard("active", 37, "12 days left", "soon", "CAT B", "blue", "Bo Boss")
        val h = harness(list = MutableStateFlow(list.copy(
            visible = listOf(stored, job("j2")), mine = listOf(stored, job("j2")), cards = mapOf("j1" to card, "j2" to card),
            addresses = mapOf("j1" to "1 High St, London SW1X 9HR"),
        )))
        assertEquals(listOf("1 High St, London SW1X 9HR", null), h.ready.rows?.map { it.address })
    }

    /** Jobs held from before stay on the page while a pull asks again; a list that failed once more says so again. */
    @Test fun jobsHeldStayWhileAPullAsksAgain() = runTest(UnconfinedTestDispatcher()) {
        val held = harness(list = MutableStateFlow(list.copy(counts = mapOf("all" to 2), failedSources = 1))).model.ui.value
        assertEquals(held, held.whileAsking(true))
        val none = harness(list = MutableStateFlow(list.copy(counts = mapOf("all" to 0), failedSources = 1))).model.ui.value
        assertEquals(WorksUi.Loading, none.whileAsking(true))
        assertEquals(none, none.whileAsking(false))
        // Nothing failed: an empty list stays an empty list.
        val empty = harness(list = MutableStateFlow(list.copy(counts = mapOf("all" to 0)))).model.ui.value
        assertEquals(empty, empty.whileAsking(true))
    }

    /** Known issue #1410: the ⚙ sheet said "none" and "All · 0" of jobs this phone had not read, and stayed empty once they came. */
    @Test fun aSheetOpenedBeforeTheJobsWereReadSaysSoAndStartsOnceTheyCome() = runTest(UnconfinedTestDispatcher()) {
        val jobs = MutableStateFlow<WorksListState>(list.copy(unread = NotRead.WAITING, picker = MyWorksPicker(emptyList(), emptyList(), startsFromPrefill = false, unread = NotRead.WAITING)))
        val h = harness(list = jobs)
        h.model.openPicker()
        assertEquals(NotRead.WAITING, h.model.sheet.value!!.unread)
        jobs.value = list
        val open = h.model.sheet.value!!
        assertNull(open.unread)
        assertEquals(listOf("j1", "j2"), open.shown!!.map { it.id })
        assertEquals("the saved list is ticked", listOf("j1"), open.ids)
    }

    /** Known issue #792: Try again on the ⚙ sheet's "Couldn't load the rules — try again" shows the list, the ticks kept. */
    @Test fun tryAgainOnTheSheetShowsItsList() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        val h = harness(retries = retries)
        h.model.openPicker()
        h.model.togglePick("j2", picked = true)
        h.engine.silent += "worksListSearch"
        h.model.pickerSearch("")
        assertNull(h.model.sheet.value!!.shown)
        retries.askAndWait()
        assertNull("still no answer", h.model.sheet.value!!.shown)
        h.engine.silent.clear()
        retries.askAndWait()
        assertEquals(listOf("j1", "j2"), h.model.sheet.value!!.shown!!.map { it.id })
        assertEquals(listOf("j1", "j2"), h.model.sheet.value!!.ids)
    }
}
