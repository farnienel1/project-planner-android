package us.projectplanner.android.ui.booking

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.BookingPersonPay
import us.projectplanner.android.data.BookingSaver
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.PersonTimesheetReads
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind
import us.projectplanner.android.ui.booking.BookingEditRouting.Outcome
import us.projectplanner.android.ui.nav.OpenPages
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.overview.DailyOverviewViewModel
import us.projectplanner.android.ui.schedule.GridEditRouting
import us.projectplanner.android.ui.schedule.JobSchedulingViewModel
import us.projectplanner.android.ui.schedule.MyScheduleViewModel
import java.io.File

/**
 * Known issue 1341: Edit booking's save and delete once their page has been left. The change goes on to its end, also when the
 * page is opened again meanwhile, and what was refused is said over the app; an open page says it itself. On a job's Scheduling
 * grid, My Schedule and Daily Overview, through their own view models. Stand-in rulebook answers: nobody may change the booking.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChangeAfterLeavingTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    /** Whether the person may change the booking is answered (no) only once [slow] is completed. */
    private class Engine : RulebookEngine {
        val slow = CompletableDeferred<Unit>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.Value(when (function) {
            "parseBookingDocument" -> JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject(mapOf("id" to JsonPrimitive("b1")))))
            "parseSubcontractorBookingDocument" -> JsonObject(mapOf("id" to JsonPrimitive("s1")))
            "bookingJobId" -> JsonPrimitive("j1")
            "canWriteBooking", "canDeleteBooking" -> { slow.await(); JsonPrimitive(false) }
            "bookingSaveOutcome" -> JsonObject(mapOf<String, JsonElement>(
                "kind" to JsonPrimitive(BookingSaveOutcomeText.NOT_SAVED), "title" to JsonPrimitive("Booking not saved"), "message" to JsonPrimitive("Not saved."),
                "clearsSelection" to JsonPrimitive(false), "closesScreen" to JsonPrimitive(false),
            ))
            else -> return RuleAnswer.NoAnswer("not canned: $function")
        })
    }

    private object NoSink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun errorCode(error: Throwable): String? = null
    }

    private object NoFile : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private object NoReads : PersonTimesheetReads, DocumentReader {
        override suspend fun documents(organizationId: String, userIds: List<String>, prefix: String): List<StoredDocument> = emptyList()
        override suspend fun serverThenCache(path: String): DocumentRead = error("nothing is read here")
        override suspend fun serverOnly(path: String): DocumentRead = error("nothing is read here")
    }

    private val session = Session(
        uid = "u1", email = "me@example.test", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun target(collection: String = BookingCollection.LABOUR) = BookingEditTarget(
        booking = EditableBooking(collection, "b1", JsonObject(emptyMap())),
        access = BookingAccess(JsonObject(emptyMap()), null, emptyList()),
        dayKey = "2026-12-09", personName = "Sam Lee", initials = "SL", subtitle = "", place = "J100 High St",
        policy = JsonObject(emptyMap()), organization = JsonObject(emptyMap()), canDelete = true, dayLabel = "Wed 9 Dec",
    )

    /** Only the break changes, so leave is not asked about. */
    private val save = BookingEditRequest.Save(
        JsonObject(mapOf("isBreakRemoved" to JsonPrimitive(true))), null,
        SyncSummaryBooking(dayKey = "2026-12-09", place = "", startTime = null, endTime = null, timeSlot = "FULL DAY"),
    )

    private inner class Rig(test: TestScope) {
        val engine = Engine()
        private val online = object : Connectivity { override val isOnline = MutableStateFlow(true) }
        private val outbox = OutboxStore(engine, NoFile, Dispatchers.Unconfined)
        private val writer = FirestoreWriter(engine, NoSink, PendingWrites())
        private val editor = BookingEditor(engine, writer, outbox, online.isOnline)
        private val sheets = SignedTimesheetSheets(engine, NoReads)
        private val pay = BookingPersonPay(engine, NoReads)
        val refusals = LateRefusals()
        val said get() = refusals.pending.value

        val grid by lazy {
            val saver = BookingSaver(engine, writer, outbox, { error("nothing is booked here") }, online.isOnline, test.backgroundScope)
            JobSchedulingViewModel(engine, editor, OfflineGate(engine), online, sheets, pay, saver, outbox, PendingWrites(), refusals)
        }
        val mine by lazy { MyScheduleViewModel(engine, editor, sheets, outbox, { name, _ -> File(name) }, online) }
        val overview by lazy { DailyOverviewViewModel(engine, editor, OfflineGate(engine), online, sheets, pay, outbox, PendingWrites()) }
    }

    /** How a page can be left before the answer. */
    private enum class Then { STAYS, CLOSES, OPENS_AGAIN }

    // MARK: - A job's Scheduling grid

    private fun TestScope.onTheGrid(then: Then, change: JobSchedulingViewModel.() -> Unit): Rig {
        val rig = Rig(this)
        val open = MutableStateFlow(true)
        rig.grid.startVisit("1", open)
        rig.grid.change()
        assertNull(rig.grid.notice.value)
        when (then) {
            Then.STAYS -> Unit
            Then.CLOSES -> open.value = false
            Then.OPENS_AGAIN -> rig.grid.startVisit("2", MutableStateFlow(true))
        }
        rig.engine.slow.complete(Unit)
        runCurrent()
        return rig
    }

    @Test fun aSaveRefusedOnTheGridIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        for (then in Then.entries) {
            val rig = onTheGrid(then) { change(session, target(), save) }
            val here = then == Then.STAYS
            assertEquals("$then", if (here) emptyList() else listOf<LateReason>(LateReason.Own(R.string.booking_not_allowed, "Sam Lee, Wed 9 Dec")), rig.said)
            assertEquals("$then: the grid's own alert, as before", if (here) "Booking not saved" else null, rig.grid.notice.value?.words?.title)
        }
    }

    @Test fun aDeleteRefusedOnTheGridIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        for (then in Then.entries) {
            val rig = onTheGrid(then) { change(session, target(), BookingEditRequest.Delete) }
            val here = then == Then.STAYS
            assertEquals("$then", if (here) emptyList() else listOf<LateReason>(LateReason.Own(R.string.booking_not_deleted_fallback, "Sam Lee, Wed 9 Dec")), rig.said)
            assertEquals("$then", if (here) GridEditRouting.Outcome.Deleted(Outcome.NotDeleted(null)) else null, rig.grid.notice.value?.outcome)
        }
    }

    /** A firm's booking is deleted with its editor open: the editor stays, so the open page has no alert of its own. */
    @Test fun aFirmsBookingNotDeletedOnTheGridIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        for (then in Then.entries) {
            val rig = onTheGrid(then) { backgroundScope.launch(Dispatchers.Main) { deleteFirmBooking(session, target(BookingCollection.SUBCONTRACTOR)) } }
            assertEquals("$then", if (then == Then.STAYS) emptyList() else listOf<LateReason>(LateReason.Own(R.string.booking_not_allowed, "Sam Lee, Wed 9 Dec")), rig.said)
            assertNull("$then", rig.grid.notice.value)
        }
    }

    // MARK: - My Schedule and Daily Overview

    /** [model]'s page of [route] opened, [change] made on it, and then left (or not) before the answer: what the app said. */
    private fun TestScope.said(rig: Rig, model: SaysWhatFailed, route: String, then: Then, change: () -> Unit): List<LateReason> {
        val pages = OpenPages()
        val first = Page(route, mapOf("dayKey" to "2026-12-09"))
        pages.now(listOf(first))
        pages.sayWhatFailed(model, backgroundScope, { it.route == route }) { rig.refusals.refusedFor(session.uid, it) }
        runCurrent()
        change()
        when (then) {
            Then.STAYS -> Unit
            Then.CLOSES -> pages.now(emptyList())
            // Another day's page is the same view model's.
            Then.OPENS_AGAIN -> { pages.now(emptyList()); pages.now(listOf(Page(route))) }
        }
        rig.engine.slow.complete(Unit)
        runCurrent()
        return rig.said
    }

    @Test fun aSaveRefusedOnMyScheduleOrDailyOverviewIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        val refused = Outcome.NotSaved("Sam Lee, Wed 9 Dec", Outcome.Message(MessageKind.NOT_ALLOWED))
        for (then in Then.entries) {
            val late = if (then == Then.CLOSES) listOf<LateReason>(LateReason.Own(R.string.booking_not_allowed, "Sam Lee, Wed 9 Dec")) else emptyList()
            val onPage = refused.takeIf { then != Then.CLOSES }
            Rig(this).let { rig ->
                assertEquals("My Schedule, $then", late, said(rig, rig.mine, Routes.MY_SCHEDULE, then) { rig.mine.change(session, target(), save) })
                assertEquals("My Schedule, $then", onPage, rig.mine.notice.value?.outcome)
            }
            Rig(this).let { rig ->
                assertEquals("Daily Overview, $then", late, said(rig, rig.overview, Routes.DAILY_OVERVIEW, then) { rig.overview.change(session, target(), save, historic = false) })
                assertEquals("Daily Overview, $then", onPage, rig.overview.notice.value?.outcome)
            }
        }
    }

    @Test fun aDeleteRefusedOnMyScheduleOrDailyOverviewIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        val words = listOf<LateReason>(LateReason.Own(R.string.booking_not_deleted_fallback, "Sam Lee, Wed 9 Dec"))
        for (then in listOf(Then.STAYS, Then.CLOSES)) {
            val late = if (then == Then.CLOSES) words else emptyList()
            Rig(this).let { rig ->
                assertEquals("My Schedule, $then", late, said(rig, rig.mine, Routes.MY_SCHEDULE, then) { rig.mine.change(session, target(), BookingEditRequest.Delete) })
            }
            Rig(this).let { rig ->
                assertEquals("Daily Overview, $then", late, said(rig, rig.overview, Routes.DAILY_OVERVIEW, then) {
                    rig.overview.change(session, target(), BookingEditRequest.Delete, historic = false)
                })
            }
            Rig(this).let { rig ->
                val firm = if (then == Then.CLOSES) listOf<LateReason>(LateReason.Own(R.string.booking_not_allowed, "Sam Lee, Wed 9 Dec")) else emptyList()
                assertEquals("a firm's booking, $then", firm, said(rig, rig.overview, Routes.DAILY_OVERVIEW, then) {
                    backgroundScope.launch(Dispatchers.Main) { rig.overview.deleteFirmBooking(session, target(BookingCollection.SUBCONTRACTOR)) }
                })
            }
        }
    }

    // MARK: - Words

    @Test fun onlyWhatFailedOrWarnsIsSaidOverTheApp() {
        val about = "Sam Lee, Wed 9 Dec"
        for (fine in listOf(Outcome.Silent, Outcome.Message(MessageKind.SAVED), Outcome.Message(MessageKind.DELETED), Outcome.Message(MessageKind.PENDING_SYNC))) {
            assertNull("$fine", fine.lateReason(about))
        }
        assertEquals(LateReason.Words("Only admins.", about), Outcome.NotDeleted("Only admins.").lateReason(about))
        assertEquals(LateReason.NoRules(about), Outcome.Message(MessageKind.RULES_UNAVAILABLE).lateReason(about))
        assertEquals("under the page's own title", LateReason.Warning(R.string.booking_deleted, "Inside a signed timesheet."), Outcome.DeletedWithWarning("Inside a signed timesheet.").lateReason(about))
        val refused = GridEditRouting.Outcome.NotSaved(Outcome.Message(MessageKind.TEXT, "Offline."))
        val words = BookingSaveOutcomeText(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Offline.", clearsSelection = false, closesScreen = false)
        assertEquals(LateReason.Words("Offline.", about), GridEditRouting.lateReason(refused, words, about))
        assertEquals("no answer for the words", LateReason.NoRules(about), GridEditRouting.lateReason(refused, null, about))
        assertNull(GridEditRouting.lateReason(GridEditRouting.Outcome.Saved, words, about))
        assertNull(GridEditRouting.lateReason(GridEditRouting.Outcome.PendingSync, words, about))
    }

    /** "Couldn't load the rules" for something that changes nothing (a day that was not opened) is the page's own business. */
    @Test fun whatWasNoChangeIsNotSaidOverTheApp() = runTest {
        val notices = BookingNotices()
        val gate = BookingLeaveGate()
        val seen = mutableListOf<LateReason?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { notices.failed(gate).collect { seen += it } }
        notices.post(Outcome.Message(MessageKind.RULES_UNAVAILABLE))
        assertEquals(listOf(null, null), seen)
        notices.post(Outcome.Message(MessageKind.RULES_UNAVAILABLE), "Sam Lee, Wed 9 Dec")
        assertEquals(LateReason.NoRules("Sam Lee, Wed 9 Dec"), seen.last())
    }

    /** "Check these days" asked once the page has closed: nobody can answer it, so it goes, and that nothing was saved is said. */
    @Test fun aQuestionWithNobodyToAnswerItIsSaidOverTheApp() = runTest {
        val notices = BookingNotices()
        val gate = BookingLeaveGate()
        val seen = mutableListOf<LateReason?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { notices.failed(gate).collect { seen += it } }
        var saved = 0
        gate.ask("Check these days", emptyList(), "Already booked") { saved++ }
        assertEquals(LateReason.Booking, seen.last())
        notices.failedTold(gate)
        assertNull(gate.ui.value)
        assertNull(seen.last())
        assertEquals(0, saved)
    }

    /** What is told once is not told again, and does not hold back what waits behind it. */
    @Test fun eachRefusalIsHandedOnOnceAndTheNextOneAfterIt() = runTest {
        val notices = BookingNotices()
        val gate = BookingLeaveGate()
        val sam = Outcome.NotSaved("Sam Lee, Wed 9 Dec", Outcome.Message(MessageKind.NOT_ALLOWED))
        val ann = Outcome.NotDeleted("Only admins.")
        val pages = OpenPages()
        val said = mutableListOf<LateReason>()
        val model = object : SaysWhatFailed {
            override val failed = notices.failed(gate)
            override fun failedTold() = notices.failedTold(gate)
        }
        repeat(2) { notices.post(sam, "Sam Lee, Wed 9 Dec") }
        notices.post(ann, "Ann Ay, Thu 10 Dec")
        pages.sayWhatFailed(model, backgroundScope, { true }) { said += it }
        runCurrent()
        assertEquals(listOf(LateReason.Own(R.string.booking_not_allowed, "Sam Lee, Wed 9 Dec"), LateReason.Words("Only admins.", "Ann Ay, Thu 10 Dec")), said)
        assertNull(notices.shown.value)
    }
}
