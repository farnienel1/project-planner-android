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
import java.time.LocalDate
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import us.projectplanner.android.data.ClashApprovals
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.DecisionsState
import us.projectplanner.android.data.NoticeCards
import us.projectplanner.android.data.NoticeDismiss
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.WarningDismissals
import us.projectplanner.android.data.WarningsState
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.WarningDismissCopy
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.warnings.WarningsMessage
import us.projectplanner.android.ui.warnings.WarningsMessageKind
import us.projectplanner.android.ui.warnings.WarningsSortStore
import us.projectplanner.android.ui.warnings.WarningsViewModel

/**
 * Known issue 1341: Edit booking's save and delete once their page has been left. The change goes on to its end, also when the
 * page is opened again meanwhile, and what was refused is said over the app; an open page says it itself. On a job's Scheduling
 * grid, My Schedule, Daily Overview and Warnings, through their own view models. Stand-in rulebook answers: nobody may change
 * the booking, unless a test says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChangeAfterLeavingTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    /** Whether the person may change the booking is answered ([may]) only once [slow] is completed. [silent]: what has no answer. */
    private class Engine(private val may: Boolean, private val silent: Set<String>) : RulebookEngine {
        val slow = CompletableDeferred<Unit>()

        /** The days whose week was asked for: each week the grid was told to show. */
        val weeks = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.Value(when (function) {
            in silent -> return RuleAnswer.NoAnswer("silent: $function")
            "parseBookingDocument" -> JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject(mapOf("id" to JsonPrimitive("b1"), "dateMs" to JsonPrimitive(1_796_774_400_000L)))))
            "parseSubcontractorBookingDocument" -> JsonObject(mapOf("id" to JsonPrimitive("s1")))
            "bookingJobId" -> JsonPrimitive("j1")
            "canWriteBooking", "canDeleteBooking", "canViewStaffWarnings" -> { slow.await(); JsonPrimitive(may) }
            // staffAccess.ts `isStaffAccount`, and what the rulebook says to an account that changes bookings, on other jobs.
            "isStaffAccount" -> (args[0] as JsonObject).let { role ->
                fun on(name: String) = role.getValue(name) == JsonPrimitive(true)
                JsonPrimitive(!on("isOperativeMode") && (on("isSuperAdmin") || on("isAdmin") || on("isManager")))
            }
            "BOOKING_JOB_NOT_MANAGED_MESSAGE" -> JsonPrimitive(NOT_MANAGED)
            "BOOKING_ADMINS_AND_MANAGERS_ONLY_MESSAGE" -> JsonPrimitive("Only admins and the job's managers can change bookings.")
            "taskViewerRole" -> JsonObject(emptyMap())
            // A delete that waits on this phone, on a day of a signed timesheet.
            "bookingDeleteOfflineAction" -> JsonPrimitive("booking.delete")
            "offlineAvailability" -> JsonPrimitive(OfflineAvailability.ALLOWED_OFFLINE)
            "bookingDeleteFingerprint" -> JsonPrimitive("bookings|b1")
            "dayKeyInOrganizationZone" -> JsonPrimitive("2026-12-09")
            "addCalendarDayKeys" -> { slow.await(); JsonPrimitive(LocalDate.parse((args[0] as JsonPrimitive).content).plusDays((args[1] as JsonPrimitive).content.toLong()).toString()) }
            "organizationWeekDayKeys" -> { weeks += (args[0] as JsonPrimitive).content; return RuleAnswer.NoAnswer("not needed here") }
            "bookingDeleteSignedTimesheetWarning" -> JsonPrimitive("This day is on a signed timesheet.")
            // bookingSaveText.ts: the refused one's own message, else the plain one.
            "bookingSaveOutcome" -> JsonObject(mapOf<String, JsonElement>(
                "kind" to JsonPrimitive(BookingSaveOutcomeText.NOT_SAVED), "title" to JsonPrimitive("Booking not saved"),
                "message" to (((args[0] as JsonObject).getValue("results") as JsonArray).firstNotNullOfOrNull { (it as JsonObject)["message"] } ?: JsonPrimitive("Not saved.")),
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

    /** A manager, on a job somebody else manages. */
    private val access = BookingAccess(
        JsonObject(mapOf("role" to JsonObject(listOf("isSuperAdmin", "isAdmin", "isManager", "isOperativeMode").associateWith { JsonPrimitive(it == "isManager") }))), null, emptyList(),
    )

    private fun target(collection: String = BookingCollection.LABOUR) = BookingEditTarget(
        booking = EditableBooking(collection, "b1", JsonObject(emptyMap())),
        access = access,
        dayKey = "2026-12-09", personName = "Sam Lee", initials = "SL", subtitle = "", place = "J100 High St",
        policy = JsonObject(emptyMap()), organization = JsonObject(emptyMap()), canDelete = true, dayLabel = "Wed 9 Dec",
    )

    /** Only the break changes, so leave is not asked about. */
    private val save = BookingEditRequest.Save(
        JsonObject(mapOf("isBreakRemoved" to JsonPrimitive(true))), null,
        SyncSummaryBooking(dayKey = "2026-12-09", place = "", startTime = null, endTime = null, timeSlot = "FULL DAY"),
        timesChanged = false,
    )

    private inner class Rig(test: TestScope, may: Boolean = false, onLine: Boolean = true, silent: Set<String> = emptySet()) {
        val engine = Engine(may, silent)
        private val online = object : Connectivity { override val isOnline = MutableStateFlow(onLine) }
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
        val mine by lazy { MyScheduleViewModel(engine, editor, sheets, outbox, { name, _ -> File(name) }, online, refusals) }
        val overview by lazy { DailyOverviewViewModel(engine, editor, OfflineGate(engine), online, sheets, pay, outbox, PendingWrites(), refusals) }
        val warnings by lazy {
            val dismissals = WarningDismissals(engine, writer, online.isOnline, { null }, { _, _ -> error("nobody is told here") }, CoroutineScope(Dispatchers.Unconfined))
            WarningsViewModel(engine, ClashApprovals(engine, writer, online.isOnline), dismissals, OfflineGate(engine), online, NoSort, editor, sheets, ReadRetries(), refusals)
                .also { it.session = session }
        }
    }

    private object NoSort : WarningsSortStore {
        override fun get(key: String): String? = null
        override fun set(key: String, value: String) = Unit
    }

    /** What happens before the answer. [CLEARED]: a changed access, or another company, ends the page's view model. */
    private enum class Then { STAYS, CLOSES, OPENS_AGAIN, CLEARED }

    // MARK: - A job's Scheduling grid

    private fun TestScope.onTheGrid(then: Then, silent: Set<String> = emptySet(), change: JobSchedulingViewModel.() -> Unit): Rig {
        val rig = Rig(this, silent = silent)
        val open = MutableStateFlow(true)
        rig.grid.startVisit(session, "1", open)
        rig.grid.change()
        assertNull(rig.grid.notice.value)
        when (then) {
            Then.STAYS -> Unit
            Then.CLOSES -> open.value = false
            Then.OPENS_AGAIN -> rig.grid.startVisit(session, "2", MutableStateFlow(true))
            Then.CLEARED -> rig.grid.viewModelScope.cancel()
        }
        rig.engine.slow.complete(Unit)
        runCurrent()
        return rig
    }

    /** Known issue #1718: the arrows, with a rulebook that answers late. */
    @Test fun twoQuickTapsOnTheGridsArrowMoveTwoWeeks() = runTest {
        val rig = Rig(this)
        rig.grid.startVisit(session, "1", MutableStateFlow(true))
        rig.grid.showWeekOf("2026-12-09")
        rig.grid.shift(1)
        rig.grid.shift(1)
        rig.engine.slow.complete(Unit)
        runCurrent()
        assertEquals(listOf("2026-12-09", "2026-12-16", "2026-12-23"), rig.engine.weeks)
    }

    @Test fun aSaveRefusedOnTheGridIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        for (then in Then.entries) {
            val rig = onTheGrid(then) { change(session, target(), save) }
            val here = then == Then.STAYS
            assertEquals("$then", if (here) emptyList() else listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec")), rig.said)
            assertEquals("$then: the grid's own alert, as before", if (here) "Booking not saved" else null, rig.grid.notice.value?.words?.title)
        }
    }

    @Test fun aDeleteRefusedOnTheGridIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        for (then in Then.entries) {
            val rig = onTheGrid(then) { change(session, target(), BookingEditRequest.Delete) }
            val here = then == Then.STAYS
            assertEquals("$then", if (here) emptyList() else listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec")), rig.said)
            assertEquals("$then", if (here) GridEditRouting.Outcome.Deleted(Outcome.NotDeleted(NOT_MANAGED)) else null, rig.grid.notice.value?.outcome)
        }
    }

    /** A firm's booking is deleted with its editor open: the editor stays, so the open page has no alert of its own. */
    @Test fun aFirmsBookingNotDeletedOnTheGridIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        for (then in Then.entries) {
            val rig = onTheGrid(then) { backgroundScope.launch(Dispatchers.Main) { deleteFirmBooking(session, target(BookingCollection.SUBCONTRACTOR)) { true } } }
            assertEquals("$then", if (then == Then.STAYS) emptyList() else listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec")), rig.said)
            assertNull("$then", rig.grid.notice.value)
        }
    }

    /** The same for its save: the open editor says why, a closed one leaves it to the grid, and a page that was left to the app. */
    @Test fun aFirmsBookingNotSavedOnTheGridIsSaidWhereItCanBeRead() = runTest {
        for (then in Then.entries) for (editorOpen in listOf(true, false)) {
            val rig = onTheGrid(then) { backgroundScope.launch(Dispatchers.Main) { saveFirmBooking(session, target(BookingCollection.SUBCONTRACTOR), save) { editorOpen } } }
            val here = then == Then.STAYS
            assertEquals("$then, $editorOpen", if (here) emptyList() else listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec")), rig.said)
            assertEquals("$then, $editorOpen", if (here && !editorOpen) "Booking not saved" else null, rig.grid.notice.value?.words?.title)
        }
    }

    /** Cancel pressed while it was on its way: the editor cannot say it any more, so the page does. */
    @Test fun aFirmsBookingNotDeletedIsSaidOnTheGridOnceItsEditorIsClosed() = runTest {
        val rig = onTheGrid(Then.STAYS) { backgroundScope.launch(Dispatchers.Main) { deleteFirmBooking(session, target(BookingCollection.SUBCONTRACTOR)) { false } } }
        assertEquals(emptyList<LateReason>(), rig.said)
        // The kind the page shows as "Booking not deleted" (`GridNoticeHost`); a plain message it would pass over.
        assertEquals(GridEditRouting.Outcome.Deleted(Outcome.NotDeleted(NOT_MANAGED)), rig.grid.notice.value?.outcome)
    }

    /** A notification opened over the grid's alert closes its page, or opens it afresh: nobody had read it. */
    @Test fun anAlertOfTheGridLeftUnreadIsSaidOverTheApp() = runTest {
        val refused = listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec"))
        for (then in listOf(Then.CLOSES, Then.OPENS_AGAIN)) for (read in listOf(false, true)) {
            val rig = Rig(this)
            val open = MutableStateFlow(true)
            rig.grid.startVisit(session, "1", open)
            rig.engine.slow.complete(Unit)
            rig.grid.change(session, target(), save)
            assertEquals(emptyList<LateReason>(), rig.said)
            if (read) rig.grid.noticeShown(rig.grid.notice.value!!.id)
            if (then == Then.CLOSES) open.value = false else rig.grid.startVisit(session, "2", MutableStateFlow(true))
            assertEquals("$then, read $read", if (read) emptyList() else refused, rig.said)
            assertNull("$then, read $read", rig.grid.notice.value)
        }
    }

    /** Two bookings answered one after the other: the second waits for the first one's OK, and a page that closes leaves neither unsaid. */
    @Test fun aSecondAnswerOnTheGridWaitsForTheOkOfTheFirst() = runTest {
        for (read in listOf(false, true)) {
            val rig = Rig(this)
            val open = MutableStateFlow(true)
            rig.grid.startVisit(session, "1", open)
            rig.engine.slow.complete(Unit)
            rig.grid.change(session, target(), save)
            rig.grid.change(session, target().copy(personName = "Pat Lee"), save)
            assertEquals("Sam Lee, Wed 9 Dec", rig.grid.notice.value?.about)
            if (read) {
                rig.grid.noticeShown(rig.grid.notice.value!!.id)
                assertEquals("Pat Lee, Wed 9 Dec", rig.grid.notice.value?.about)
                rig.grid.noticeShown(rig.grid.notice.value!!.id)
                assertNull(rig.grid.notice.value)
            }
            open.value = false
            assertEquals("read $read", if (read) emptyList() else listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec"), LateReason.Words(NOT_MANAGED, "Pat Lee, Wed 9 Dec")), rig.said)
            assertNull("read $read", rig.grid.notice.value)
        }
    }

    /** The answer is no and only its words are missing: refused, in Android's own words, never "Couldn't load the rules". */
    @Test fun aRefusalWithoutTheRulebooksWordsIsStillARefusal() = runTest {
        for (silent in listOf("isStaffAccount", "BOOKING_JOB_NOT_MANAGED_MESSAGE")) {
            val about = "Sam Lee, Wed 9 Dec"
            assertEquals(silent, listOf<LateReason>(LateReason.Own(R.string.booking_not_allowed, about)), onTheGrid(Then.CLOSES, setOf(silent)) { change(session, target(), save) }.said)
            assertEquals(silent, listOf<LateReason>(LateReason.Own(R.string.booking_not_deleted_fallback, about)), onTheGrid(Then.CLOSES, setOf(silent)) { change(session, target(), BookingEditRequest.Delete) }.said)
            val open = onTheGrid(Then.STAYS, setOf(silent)) { change(session, target(), BookingEditRequest.Delete) }
            assertEquals(silent, GridEditRouting.Outcome.Deleted(Outcome.NotDeleted(null)), open.grid.notice.value?.outcome)
            val rig = Rig(this, silent = setOf(silent))
            assertEquals(silent, listOf<LateReason>(LateReason.Own(R.string.booking_not_deleted_fallback, "Pat Lee, Tue 17 Nov")), said(rig, rig.warnings, Routes.WARNINGS, Then.CLOSES) { rig.warnings.deleteClashBooking() })
        }
    }

    // MARK: - My Schedule and Daily Overview

    /** [model]'s page of [route] opened, [change] made on it, and then left (or not) before the answer: what the app said. */
    private fun <M> TestScope.said(rig: Rig, model: M, route: String, then: Then, change: () -> Unit): List<LateReason> where M : ViewModel, M : SaysWhatFailed {
        val pages = OpenPages()
        val first = Page(route, mapOf("dayKey" to "2026-12-09"))
        pages.now(listOf(first))
        pages.sayWhatFailed(model, model.viewModelScope, { it.route == route }) { rig.refusals.refusedFor(session, it) }
        runCurrent()
        change()
        when (then) {
            Then.STAYS -> Unit
            Then.CLOSES -> pages.now(emptyList())
            // Another day's page is the same view model's.
            Then.OPENS_AGAIN -> { pages.now(emptyList()); pages.now(listOf(Page(route))) }
            Then.CLEARED -> model.viewModelScope.cancel()
        }
        rig.engine.slow.complete(Unit)
        runCurrent()
        return rig.said
    }

    /** These pages' view model is one for all their visits: opened again, the page says it itself. */
    private val Then.isLate get() = this == Then.CLOSES || this == Then.CLEARED

    @Test fun aSaveRefusedOnMyScheduleOrDailyOverviewIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        val refused = Outcome.NotSaved("Sam Lee, Wed 9 Dec", Outcome.Message(MessageKind.TEXT, NOT_MANAGED))
        for (then in Then.entries) {
            val late = if (then.isLate) listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec")) else emptyList()
            val onPage = refused.takeIf { !then.isLate }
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
        val words = listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec"))
        for (then in Then.entries) {
            val late = if (then.isLate) words else emptyList()
            Rig(this).let { rig ->
                assertEquals("My Schedule, $then", late, said(rig, rig.mine, Routes.MY_SCHEDULE, then) { rig.mine.change(session, target(), BookingEditRequest.Delete) })
            }
            Rig(this).let { rig ->
                assertEquals("Daily Overview, $then", late, said(rig, rig.overview, Routes.DAILY_OVERVIEW, then) {
                    rig.overview.change(session, target(), BookingEditRequest.Delete, historic = false)
                })
            }
            Rig(this).let { rig ->
                val firm = if (then.isLate) listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec")) else emptyList()
                assertEquals("a firm's booking, $then", firm, said(rig, rig.overview, Routes.DAILY_OVERVIEW, then) {
                    backgroundScope.launch(Dispatchers.Main) { rig.overview.deleteFirmBooking(session, target(BookingCollection.SUBCONTRACTOR)) { then != Then.OPENS_AGAIN } }
                })
                // Opened again, its editor has gone with the last visit: the page says it, where an open editor says it itself.
                val onPage = when (then) {
                    Then.STAYS -> Outcome.NotDeletedInEditor(Outcome.Message(MessageKind.TEXT, NOT_MANAGED))
                    Then.OPENS_AGAIN -> Outcome.NotDeleted(NOT_MANAGED)
                    else -> null
                }
                assertEquals("a firm's booking, $then", onPage, rig.overview.notice.value?.outcome)
            }
        }
    }

    /** A firm's booking not saved on Daily Overview: said by its open editor, else by the page, else over the app. */
    @Test fun aFirmsBookingNotSavedOnDailyOverviewIsSaidWhereItCanBeRead() = runTest {
        for (then in Then.entries) {
            val rig = Rig(this)
            val late = if (then.isLate) listOf<LateReason>(LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec")) else emptyList()
            assertEquals("$then", late, said(rig, rig.overview, Routes.DAILY_OVERVIEW, then) {
                backgroundScope.launch(Dispatchers.Main) { rig.overview.saveFirmBooking(session, target(BookingCollection.SUBCONTRACTOR), save, historic = false) { then != Then.OPENS_AGAIN } }
            })
            val why = Outcome.Message(MessageKind.TEXT, NOT_MANAGED)
            val onPage = when (then) {
                Then.STAYS -> Outcome.NotSavedInEditor(why)
                Then.OPENS_AGAIN -> Outcome.NotSaved("Sam Lee, Wed 9 Dec", why)
                else -> null
            }
            assertEquals("$then", onPage, rig.overview.notice.value?.outcome)
        }
        // With no words of its own: "This change couldn't be saved.", not the words of a delete.
        assertEquals(LateReason.Own(R.string.booking_not_saved, "Sam Lee"), Outcome.NotSavedInEditor(Outcome.Message(MessageKind.NOT_SAVED)).lateReason("Sam Lee"))
    }

    /** Two alerts on a page that a notification then closed: both are said, not the first one alone at the next opening. */
    @Test fun alertsLeftUnreadAreSaidWhenTheirPageCloses() = runTest {
        val rig = Rig(this)
        rig.engine.slow.complete(Unit)
        val pages = OpenPages()
        pages.now(listOf(Page(Routes.MY_SCHEDULE)))
        pages.sayWhatFailed(rig.mine, rig.mine.viewModelScope, { it.route == Routes.MY_SCHEDULE }) { rig.refusals.refusedFor(session, it) }
        rig.mine.change(session, target(), save)
        rig.mine.change(session, target().copy(personName = "Ann Ay"), save)
        runCurrent()
        assertEquals(emptyList<LateReason>(), rig.said)
        pages.now(emptyList())
        runCurrent()
        assertEquals(listOf("Sam Lee, Wed 9 Dec", "Ann Ay, Wed 9 Dec").map { LateReason.Words(NOT_MANAGED, it) }, rig.said)
        assertNull(rig.mine.notice.value)
    }

    /** The same on the other two pages with alerts. */
    @Test fun anAlertLeftUnreadOnDailyOverviewOrWarningsIsSaidWhenItsPageCloses() = runTest {
        suspend fun <M> unread(name: String, rig: Rig, model: M, route: String, why: LateReason, change: () -> Unit) where M : ViewModel, M : SaysWhatFailed {
            rig.engine.slow.complete(Unit)
            val pages = OpenPages()
            pages.now(listOf(Page(route)))
            pages.sayWhatFailed(model, model.viewModelScope, { it.route == route }) { rig.refusals.refusedFor(session, it) }
            change()
            runCurrent()
            assertEquals(name, emptyList<LateReason>(), rig.said)
            pages.now(emptyList())
            runCurrent()
            assertEquals(name, listOf(why), rig.said)
        }
        val overview = Rig(this)
        unread("Daily Overview", overview, overview.overview, Routes.DAILY_OVERVIEW, LateReason.Words(NOT_MANAGED, "Sam Lee, Wed 9 Dec")) { overview.overview.change(session, target(), save, historic = false) }
        val warnings = Rig(this)
        unread("Warnings", warnings, warnings.warnings, Routes.WARNINGS, LateReason.Own(R.string.warnings_approve_refused, "Pat Lee, Tue 17 Nov")) { warnings.warnings.approve(session, clash, 0) }
    }

    /** "Check these days" still up when its page closes goes with it, and nothing is said, as on the iPhone. */
    @Test fun aQuestionLeftUpWhenItsPageClosesIsNotSaidOverTheApp() = runTest {
        val rig = Rig(this)
        val pages = OpenPages()
        pages.now(listOf(Page(Routes.MY_SCHEDULE)))
        pages.sayWhatFailed(rig.mine, rig.mine.viewModelScope, { it.route == Routes.MY_SCHEDULE }) { rig.refusals.refusedFor(session, it) }
        rig.mine.leaveGate.ask("Check these days", emptyList(), "Already booked") {}
        runCurrent()
        pages.now(emptyList())
        runCurrent()
        assertEquals(emptyList<LateReason>(), rig.said)
    }

    // MARK: - Warnings

    private val ask = NoticeDismiss.Ask(JsonObject(emptyMap()), listOf("b1|b2"), "Operative booking clash", "Pat Lee on Tue 17 Nov: Operative booking clash.")
    private val clash = ClashCard("b1|b2", "operative", "2026-11-17", "Pat Lee", emptyList(), dayText = "Tue 17 Nov", dismiss = ask)
    private val copy = WarningDismissCopy("Dismiss this warning?", "Are you sure?", "All admins are told.", "Dismiss permanently", "Dismissing…", "Keep warning", "Dismiss", "Could not dismiss this warning. Try again.")
    private val decisions = DecisionsState.Ready(JsonObject(mapOf("resolvedKeys" to JsonArray(emptyList()))))
    private val list = WarningsState.Ready(
        active = listOf(clash), approved = emptyList(), fallbackNotice = null, fromCache = false, failedSources = 0, decisions = decisions, cards = NoticeCards(emptyMap(), copy),
    )

    private fun WarningsViewModel.deleteClashBooking(id: String = "b1") = deleteBooking(
        this@ChangeAfterLeavingTest.session, clash, EditableBooking(BookingCollection.LABOUR, id, JsonObject(emptyMap())), access,
        "J100 High St", FeedbackEvent.BOOKING_DELETED,
    ) { listOf(JsonObject(emptyMap())) }

    @Test fun whatWarningsCouldNotDoIsSaidOverTheAppOnceItsPageIsLeft() = runTest {
        val about = "Pat Lee, Tue 17 Nov"
        val changes = listOf<Triple<String, WarningsViewModel.() -> Unit, LateReason>>(
            Triple("approve", { approve(this@ChangeAfterLeavingTest.session, clash, 0) }, LateReason.Own(R.string.warnings_approve_refused, about)),
            Triple("un-approve", { unapprove(this@ChangeAfterLeavingTest.session, clash, decisions) }, LateReason.Own(R.string.warnings_unapprove_refused, about)),
            Triple("the trash", { deleteClashBooking() }, LateReason.Words(NOT_MANAGED, about)),
            Triple("dismiss", { dismissModel.press(list, clash.cardId); confirmDismiss() }, LateReason.Words(copy.failed, ask.detail)),
        )
        for ((name, change, why) in changes) for (then in Then.entries) {
            val rig = Rig(this)
            val late = if (then.isLate) listOf(why) else emptyList()
            assertEquals("$name, $then", late, said(rig, rig.warnings, Routes.WARNINGS, then) { rig.warnings.change() })
            // The page itself, as before: the message at its foot, or the question that stays open with its reason.
            val onPage = rig.warnings.message.value ?: rig.warnings.question.value?.problem
            assertEquals("$name, $then", !then.isLate, onPage != null)
            if (then == Then.CLOSES) assertNull("$name: not again at the next visit", rig.warnings.question.value)
        }
    }

    /** What went through, waits to sync, or is only about the list is not. */
    @Test fun whatWarningsHasOnlyToTellIsNotSaidOverTheApp() {
        for (kind in listOf(WarningsMessageKind.PENDING_SYNC, WarningsMessageKind.UPDATED, WarningsMessageKind.STILL_LOADING)) assertNull("$kind", WarningsMessage(1, kind).lateReason())
        assertNull("Refresh's", WarningsMessage(1, WarningsMessageKind.ONLINE_ONLY, "Connect to the internet to change this", ofRefresh = true).lateReason())
        assertEquals(LateReason.Words("Connect to the internet to change this", "Pat"), WarningsMessage(1, WarningsMessageKind.ONLINE_ONLY, "Connect to the internet to change this", about = "Pat").lateReason())
        assertEquals(LateReason.NoRules(), WarningsMessage(1, WarningsMessageKind.RULES_UNAVAILABLE).lateReason())
    }

    /** Two bookings deleted, each on a day of a signed timesheet: the second alert took the first one's place. */
    @Test fun aSecondSignedTimesheetWarningOnWarningsWaitsForTheFirst() = runTest {
        val rig = Rig(this, may = true, onLine = false)
        rig.engine.slow.complete(Unit)
        rig.warnings.deleteClashBooking("b1")
        rig.warnings.deleteClashBooking("b2")
        runCurrent()
        val first = rig.warnings.bookingNotice.value!!
        assertEquals(Outcome.DeletedWithWarning("This day is on a signed timesheet."), first.outcome)
        rig.warnings.bookingNoticeShown(first.id)
        val second = rig.warnings.bookingNotice.value!!
        assertEquals(first.outcome, second.outcome)
        rig.warnings.bookingNoticeShown(second.id)
        assertNull(rig.warnings.bookingNotice.value)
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
            override fun failedTold() { notices.failedTold(gate) }
        }
        repeat(2) { notices.post(sam, "Sam Lee, Wed 9 Dec") }
        notices.post(ann, "Ann Ay, Thu 10 Dec")
        pages.sayWhatFailed(model, backgroundScope, { true }) { said += it }
        runCurrent()
        assertEquals(listOf(LateReason.Own(R.string.booking_not_allowed, "Sam Lee, Wed 9 Dec"), LateReason.Words("Only admins.", "Ann Ay, Thu 10 Dec")), said)
        assertNull(notices.shown.value)
    }

    private companion object {
        /** `BOOKING_JOB_NOT_MANAGED_MESSAGE`. */
        const val NOT_MANAGED = "You can only change bookings on jobs you manage."
    }
}
