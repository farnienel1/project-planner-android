package us.projectplanner.android.ui.leave

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.AnnualLeaveAdjuster
import us.projectplanner.android.data.AnnualLeaveAdjustedNotices
import us.projectplanner.android.data.AnnualLeaveReads
import us.projectplanner.android.data.AnnualLeaveState
import us.projectplanner.android.data.DeferredLeaveNotice
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeaveAdjustBasis
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.data.LeaveRecordRow
import us.projectplanner.android.data.LeaveRequestBasis
import us.projectplanner.android.data.LeaveRequestNotices
import us.projectplanner.android.data.LeaveRequester
import us.projectplanner.android.data.NoticeReport
import us.projectplanner.android.data.OwnLeaveChanger
import us.projectplanner.android.data.PersonLeaveBooker
import us.projectplanner.android.data.PersonLeaveReads
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.TeamFigures
import us.projectplanner.android.data.TeamHeroCounts
import us.projectplanner.android.data.TeamLeaveBasis
import us.projectplanner.android.data.TeamListPerson
import us.projectplanner.android.data.TeamListQuery
import us.projectplanner.android.data.TeamListing
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LeavePageList
import us.projectplanner.android.rulebook.LeavePersonPageLists
import us.projectplanner.android.rulebook.LeavePhoneList
import us.projectplanner.android.rulebook.LeavePhoneLists
import us.projectplanner.android.rulebook.LeavePhoneRow
import us.projectplanner.android.rulebook.LeaveTeamRow
import us.projectplanner.android.rulebook.OwnLeaveRowAction
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TeamLeaveHero
import us.projectplanner.android.rulebook.TeamLeaveSoon
import us.projectplanner.android.ui.components.PageState
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertNull
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.nav.OpenPages

/**
 * Known issue #792: the tap on Try again really asks the rulebook again on Annual leave and on a person's leave page, for
 * each part that had no answer, and leaves the parts that have theirs alone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LeaveTryAgainTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    /** Counts what it is asked; answers only what [answers] holds. */
    private class Engine : RulebookEngine {
        val asked = mutableListOf<String>()
        val answers = mutableMapOf<String, JsonElement>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        /** While not completed, a request for leave waits for its check. */
        var check: CompletableDeferred<Unit>? = null
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function
            if (function == "leaveRequestCheck") check?.await()
            return answers[function]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
        fun times(function: String) = asked.count { it == function }
    }

    private object NoWrites : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun errorCode(error: Throwable): String? = null
    }

    private object NoFile : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private object NoNotices : LeaveRequestNotices {
        override suspend fun leaveRequested(notice: DeferredLeaveNotice, pendingSync: Boolean): NoticeReport = error("nothing is saved here")
        override fun settled(entityId: String, organizationId: String, confirmed: Boolean) = error("nothing is saved here")
    }

    private val retries = ReadRetries()
    private val engine = Engine()
    private val writer = FirestoreWriter(engine, NoWrites, PendingWrites())
    private val none = JsonObject(emptyMap())

    /** `annualLeaveBalance`'s answer; without its figures the balance says "Couldn't load the rules — try again". */
    private val figures = JsonObject(mapOf(
        "hasAllowance" to JsonPrimitive(true), "remaining" to JsonPrimitive(20), "shownTaken" to JsonPrimitive(5), "shownPending" to JsonPrimitive(0), "carriedForward" to JsonPrimitive(0),
        "allowance" to JsonPrimitive(25), "startDayKey" to JsonPrimitive("2026-01-01"), "endDayKey" to JsonPrimitive("2026-12-31"),
    ))

    // MARK: - Annual leave

    private val team = TeamLeaveBasis(
        viewer = none, people = listOf(TeamListPerson("ann", LeaveTeamRow("Ann Lee", "Operative", "Electrician", "Ann", "Lee"))), users = emptyList(), defaults = none, todayKey = "2026-12-24",
        records = emptyMap(), waiting = emptyMap(), hero = TeamLeaveHero("TEAM", "0", "Away today", 0.0, "0 soon", emptyList()),
        heroCounts = TeamHeroCounts(awayToday = 0, soon = 0, waiting = 0, people = 1, yearLabel = ""),
    )
    private val request = LeaveRequestBasis(
        organizationId = "o1", uid = "u1", timeZone = "Europe/London", todayKey = "2026-12-24", person = none, roster = emptyList(),
        records = emptyList(), nonWorkingDayKeys = emptyList(), balance = null, selfBooks = false, submitLabel = "", noLineManagerNotice = false, requesterName = null,
    )
    private val noLeave = LeavePhoneList(title = "", note = "", emptyText = "", rows = emptyList())
    private fun leave(balance: JsonObject) = AnnualLeaveState.Ready(
        todayKey = "2026-12-24", yearStartKey = "2026-01-01", yearEndKey = "2026-12-31", mine = emptyList(),
        monthKey = "2026-12", dayKinds = emptyMap(), teamVisible = true, teamPeople = emptyList(), waiting = emptyList(), teamEmptyMessage = "", teamMonthKey = "2026-12",
        teamDays = emptyMap(), teamDayColours = emptyMap(), teamDayTitles = emptyMap(), teamSoon = TeamLeaveSoon(emptyList(), emptyList(), 0, 0, ""), yearLabel = "",
        waitingWords = emptyMap(), alsoOff = emptyMap(), users = emptyList(), balance = shownBalance(balance), bankHolidays = emptyMap(), bankHolidayStatus = HolidayStatus.Loaded,
        fromCache = false, failedSources = 0, lists = LeavePhoneLists(noLeave, noLeave), dayColours = emptyMap(), request = request, team = team,
    )

    private inner class Reads(var balance: JsonObject) : AnnualLeaveReads {
        var states = 0
        var listings = 0
        var figureReads = 0
        var listing: TeamListing? = null
        var teamFigures: TeamFigures = TeamFigures.RulesUnavailable
        override val asked: Flow<Unit> = retries.asked
        override fun state(monthOffset: Int, teamMonthOffset: Int): Flow<AnnualLeaveState> = flow { states++; emit(leave(balance)); awaitCancellation() }
        override suspend fun teamListing(people: List<TeamListPerson>, query: TeamListQuery): TeamListing? { listings++; return listing }
        override fun teamFigures(basis: Flow<TeamLeaveBasis?>): Flow<TeamFigures> = flow { figureReads++; emit(teamFigures); awaitCancellation() }
        override fun askBankHolidaysAgain() = Unit
    }

    private fun TestScope.annualLeave(reads: AnnualLeaveReads): AnnualLeaveViewModel {
        val online = MutableStateFlow(true)
        val model = AnnualLeaveViewModel(
            LeaveRequester(engine, writer, OutboxStore(engine, NoFile, Dispatchers.Unconfined), online, NoNotices, backgroundScope),
            OutboxStore(engine, NoFile, Dispatchers.Unconfined), PendingWrites(), OwnLeaveChanger(engine, writer, online, NoNotices, backgroundScope),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
        model.open(reads)
        return model
    }

    private fun AnnualLeaveViewModel.ready() = ui.value as LeaveUi.Ready

    /** Known issue #1163 (2): a day tapped on the Team calendar is open until the tab is left (iOS `teamSummaryDay`, the view's own). */
    @Test fun aTeamDayIsNotOpenWhenTheTabIsVisitedAgain() = runTest(UnconfinedTestDispatcher()) {
        val model = annualLeave(Reads(none))
        model.show(LeavePage.Team)
        model.teamDay.tap("2026-12-11")
        assertEquals("2026-12-11", model.teamDay.day.value)
        model.show(LeavePage.Mine)
        model.show(LeavePage.Team)
        assertEquals("the same visit: still open, as on the iPhone", "2026-12-11", model.teamDay.day.value)
        model.startAgain()
        assertEquals(null, model.teamDay.day.value)
        model.teamDay.tap("2026-12-14")
        model.teamDay.tap("2026-12-14")
        assertEquals("tapped again it closes", null, model.teamDay.day.value)
    }

    @Test fun annualLeaveAsksForItsBalanceAgain() = runTest(UnconfinedTestDispatcher()) {
        val reads = Reads(none)
        val model = annualLeave(reads)
        assertEquals(BalanceUi.RulesUnavailable, model.ready().balance)
        val before = reads.states
        reads.balance = figures
        retries.askAndWait()
        assertEquals(before + 1, reads.states)
        assertTrue("${model.ready().balance}", model.ready().balance is BalanceUi.Shown)
        retries.askAndWait()
        assertEquals("it has its answer", before + 1, reads.states)
    }

    /** 1.198.0 (P956): a request approved while its half day editor is open may not be changed any more; Save answers as a tap on that day does. */
    @Test fun aHalfDayApprovedWhileItsEditorIsOpenSaysAlreadyBookedAndIsNotSent() = runTest(UnconfinedTestDispatcher()) {
        val record = JsonObject(mapOf("id" to JsonPrimitive("H1"), "timeSlot" to JsonPrimitive("AM")))
        val waiting = leave(figures).copy(mine = listOf(LeaveRecordRow(record, 0.5)))
        val shown = MutableStateFlow<AnnualLeaveState>(waiting)
        val model = annualLeave(object : AnnualLeaveReads by Reads(figures) {
            override fun state(monthOffset: Int, teamMonthOffset: Int): Flow<AnnualLeaveState> = shown
        })
        model.tapDay(LeaveDayCell("2026-12-29", 29, "pendingHalf", isToday = false, isWeekend = false, recordId = "H1", colours = LeaveDayColours("", "")))
        model.changes.pickSlot("PM")
        assertEquals(SlotEditorUi("H1", "PM"), model.changes.ui.value.editor)
        shown.value = waiting.copy(fixedSlotRecordIds = setOf("H1"))
        engine.asked.clear()
        model.changes.saveSlot()
        assertEquals(DayTooltip.AlreadyBooked, model.tooltip.value)
        assertEquals(LeaveChangesUi(), model.changes.ui.value)
        assertEquals("nothing is asked or sent", emptyList<String>(), engine.asked)
    }

    /** Known issue 1341: a request that was not sent waited on Annual leave's tab until it was opened next. */
    @Test fun aRequestNotSentIsSaidOverTheAppWhileAnotherTabIsOpen() = runTest(UnconfinedTestDispatcher()) {
        val refusal = "You have already booked this day."
        engine.answers["leaveRequestCheck"] = JsonObject(mapOf("refusal" to JsonPrimitive(refusal), "warning" to JsonNull))
        for (leaves in listOf(true, false)) {
            val answer = CompletableDeferred<Unit>()
            val model = annualLeave(Reads(figures))
            val pages = OpenPages()
            val said = mutableListOf<LateReason>()
            pages.nowOnTab("AnnualLeave")
            pages.sayWhatFailedOnTab(model, backgroundScope, "AnnualLeave") { said += it }
            engine.check = null
            model.tapDay(LeaveDayCell("2027-01-05", 5, "none", isToday = false, isWeekend = false, colours = LeaveDayColours("", "")))
            engine.check = answer
            model.submit()
            if (leaves) pages.nowOnTab("Home")
            assertNull(model.message.value)
            answer.complete(Unit)
            assertEquals("left $leaves", if (leaves) listOf<LateReason>(LateReason.Words(refusal)) else emptyList(), said)
            assertEquals("left $leaves: not a second time on the tab", if (leaves) null else BookMessage.Error(refusal), model.message.value)
        }
    }

    @Test fun annualLeaveAsksForTheTeamListAndItsBalancesAgain() = runTest(UnconfinedTestDispatcher()) {
        val reads = Reads(figures)
        val model = annualLeave(reads)
        model.show(LeavePage.Team)
        assertTrue(model.ready().team.rulesUnavailable)
        assertTrue(model.ready().team.balancesUnavailable)
        reads.listing = TeamListing(listOf("ann"), listOf("Electrician"))
        reads.teamFigures = TeamFigures.Loading
        val states = reads.states
        retries.askAndWait()
        assertFalse(model.ready().team.rulesUnavailable)
        assertEquals(listOf("Ann Lee"), model.ready().team.people!!.map { it.name })
        assertFalse(model.ready().team.balancesUnavailable)
        assertEquals("the page itself is not read again", states, reads.states)
        val asked = reads.listings to reads.figureReads
        retries.askAndWait()
        assertEquals("they have their answers", asked, reads.listings to reads.figureReads)
    }

    @Test fun annualLeaveAsksForThePicksSummaryAgain() = runTest(UnconfinedTestDispatcher()) {
        val model = annualLeave(Reads(figures))
        model.tapDay(LeaveDayCell("2026-12-29", 29, "none", isToday = false, isWeekend = false, colours = LeaveDayColours("none", "selected")))
        assertEquals(BookPreviewUi.Unavailable, model.ready().book!!.preview)
        val before = engine.times("leaveRequestCheck")
        retries.askAndWait()
        assertTrue(engine.times("leaveRequestCheck") > before)
        assertEquals("the pick stays", listOf("2026-12-29"), model.ready().book!!.chips.map { it.dayKey })
    }

    /** Known issue #1722: the "Pending sync" word was asked for once as the app opened; missed then, a queued request's row never said it. */
    @Test fun thePendingSyncWordIsAskedForUntilItIsAnswered() = runTest(UnconfinedTestDispatcher()) {
        val record = JsonObject(mapOf("id" to JsonPrimitive("H1")))
        val row = LeavePhoneRow("H1", "Tue 29 Dec", "Full day", "pending", "Pending approval", "amber", OwnLeaveRowAction.NONE, "", "")
        val queued = leave(figures).copy(mine = listOf(LeaveRecordRow(record, 1.0, pendingSync = true)), lists = LeavePhoneLists(noLeave, noLeave.copy(rows = listOf(row))))
        fun model() = annualLeave(object : AnnualLeaveReads by Reads(figures) {
            override fun state(monthOffset: Int, teamMonthOffset: Int): Flow<AnnualLeaveState> = MutableStateFlow(queued)
        }).also { it.askPendingLabel(engine) }
        val label = "OFFLINE_PENDING_SYNC_LABEL"
        val waits = model()
        assertEquals(1, engine.times(label))
        assertNull("no word is guessed", waits.ready().requests.single().pendingSync)
        engine.answers[label] = JsonPrimitive("Pending sync")
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals("Pending sync", waits.ready().requests.single().pendingSync)
        val asked = engine.times(label)
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals("it has its answer", asked, engine.times(label))
        // A Try again asks at once.
        engine.answers.remove(label)
        val again = model()
        assertNull(again.ready().requests.single().pendingSync)
        engine.answers[label] = JsonPrimitive("Pending sync")
        retries.askAndWait()
        assertEquals("Pending sync", again.ready().requests.single().pendingSync)
    }

    // MARK: - A person's leave

    private fun person(balance: JsonObject): PersonLeaveState = PersonLeaveState.Ready(
        person = JsonObject(mapOf("id" to JsonPrimitive("ollie"), "displayName" to JsonPrimitive("Ollie Op"))), canOpenReport = false, todayKey = "2026-12-24", monthKey = "2026-12",
        dayKinds = emptyMap(), records = emptyList(), bankHolidays = emptyMap(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0,
        balance = shownBalance(balance), adjust = LeaveAdjustBasis("o1", "lee", "ollie", "2026-01-01", none, "Lee Manager", "", none), dayColours = emptyMap(),
        lists = LeavePageList("", "", emptyList()).let { LeavePersonPageLists(booked = it, pending = it, upcomingBooked = it) }, recordWords = emptyMap(),
    )

    private inner class PersonReads(var balance: JsonObject) : PersonLeaveReads {
        var states = 0
        var month = 0
        override val asked: Flow<Unit> = retries.asked
        override fun state(personId: String, monthOffset: Int): Flow<PersonLeaveState> = flow { states++; month = monthOffset; emit(person(balance)); awaitCancellation() }
    }

    private fun TestScope.personLeave(reads: PersonLeaveReads): PersonLeaveViewModel {
        val online = MutableStateFlow(true)
        val model = PersonLeaveViewModel(
            AnnualLeaveAdjuster(engine, NewRecordSaver(engine, writer, backgroundScope), online, AnnualLeaveAdjustedNotices { NoticeReport() }, backgroundScope),
            PersonLeaveBooker(engine, writer, online, scope = backgroundScope),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
        model.open(reads, "ollie")
        return model
    }

    private fun PersonLeaveViewModel.shown() = (ui.value as PageState.Ready).value as PersonLeavePage.Shown

    @Test fun aPersonsPageAsksForTheirBalanceAgain() = runTest(UnconfinedTestDispatcher()) {
        val reads = PersonReads(none)
        val model = personLeave(reads)
        assertEquals(BalanceUi.RulesUnavailable, model.shown().balance)
        val before = reads.states
        reads.balance = figures
        retries.askAndWait()
        assertEquals(before + 1, reads.states)
        assertTrue("${model.shown().balance}", model.shown().balance is BalanceUi.Shown)
    }

    /** "Adjust leave for this year": its words, its preview and whether it may be saved, each asked for once more. */
    @Test fun aPersonsPageAsksForTheAdjustFormAgain() = runTest(UnconfinedTestDispatcher()) {
        val reads = PersonReads(figures)
        val model = personLeave(reads)
        model.openAdjust()
        val form = model.shown().adjust!!
        assertEquals(listOf(true, true, true), listOf(form.wordsMissing, form.previewMissing, form.availabilityMissing))
        val states = reads.states
        val copies = engine.times("ANNUAL_LEAVE_ADJUSTMENT_COPY")
        val labels = engine.times("annualLeaveAdjustmentLabel")
        engine.answers["offlineAvailability"] = JsonPrimitive("allowedOffline")
        retries.askAndWait()
        assertFalse("it may be saved now", model.shown().adjust!!.availabilityMissing)
        assertTrue("its words", engine.times("ANNUAL_LEAVE_ADJUSTMENT_COPY") > copies)
        assertTrue("its preview", engine.times("annualLeaveAdjustmentLabel") > labels)
        assertEquals("the page itself is not read again", states, reads.states)
        assertTrue("the form stays open", model.shown().adjust!!.open)
    }

    /** Known issue #1161: the page's model outlives it, so the next visit has to start on this month with no form half filled, as the iPhone's. */
    @Test fun aPersonsPageStartsAgainAfterItsVisit() = runTest(UnconfinedTestDispatcher()) {
        val reads = PersonReads(figures)
        val model = personLeave(reads)
        model.moveMonth(2)
        model.openAdjust()
        model.adjustAdds(false)
        model.adjustReason("Worked the bank holiday")
        assertEquals(2, reads.month)
        assertTrue(model.shown().adjust!!.open)
        model.startAgain()
        assertEquals("this month", 0, reads.month)
        val form = model.shown().adjust!!
        assertEquals("closed, and adding days", listOf(false, true), listOf(form.open, form.adds))
        assertEquals("", model.reason)
    }
}
