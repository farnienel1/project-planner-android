package us.projectplanner.android.ui.shell

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.InboxRow
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * [BookingToastTracker] against iOS `NotificationService.processBookingToasts`, `primeLocalAlertDedup` and
 * `advanceLastProcessedNotificationDate`. The booking type is the rulebook's `BOOKING_CREATED_NOTICE_TYPE` answer
 * ("booking_created", the fixture value); no rule is worked out here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookingToastTrackerTest {
    private val booked = "booking_created"

    private fun row(id: String, at: Long?, type: String = booked, read: Boolean = false, message: String = "Booked $id") =
        InboxRow(id = id, type = type, title = "You've Been Booked", message = message, detail = null, createdAtMs = at, isRead = read, destination = null)

    @Test fun aBacklogRaisesNoToastWhenNothingWasKeptOnThePhone() {
        val tracker = BookingToastTracker(null)
        assertNull(tracker.onRows(listOf(row("a", 100), row("b", 200)), operativeMode = true, bookingType = booked))
        assertEquals(200L, tracker.cutoffMs)
    }

    @Test fun theFirstListRaisesTheNewestUnreadBookingSinceTheKeptTime() {
        val tracker = BookingToastTracker(150)
        val toast = tracker.onRows(
            listOf(row("old", 100), row("new1", 200), row("new2", 300), row("read", 400, read = true), row("other", 500, type = "task_assigned")),
            operativeMode = true, bookingType = booked,
        )
        assertEquals("Booked new2", toast)
        assertEquals(500L, tracker.cutoffMs)
    }

    @Test fun aBacklogRowIsNeverRaisedLater() {
        val tracker = BookingToastTracker(null)
        tracker.onRows(listOf(row("a", 100)), operativeMode = true, bookingType = booked)
        // The same row again (a cache list, then the server's) raises nothing.
        assertNull(tracker.onRows(listOf(row("a", 100)), operativeMode = true, bookingType = booked))
    }

    @Test fun aNewRowAfterTheFirstListRaisesItsToastOnce() {
        val tracker = BookingToastTracker(null)
        tracker.onRows(listOf(row("a", 100)), operativeMode = true, bookingType = booked)
        assertEquals("Booked b", tracker.onRows(listOf(row("b", 200), row("a", 100)), operativeMode = true, bookingType = booked))
        assertNull(tracker.onRows(listOf(row("b", 200), row("a", 100)), operativeMode = true, bookingType = booked))
        assertEquals(200L, tracker.cutoffMs)
    }

    @Test fun severalNewRowsRaiseOnlyTheNewest() {
        val tracker = BookingToastTracker(null)
        tracker.onRows(emptyList(), operativeMode = true, bookingType = booked)
        assertEquals("Booked c", tracker.onRows(listOf(row("b", 200), row("c", 300)), operativeMode = true, bookingType = booked))
    }

    @Test fun aReadOrOtherNewRowRaisesNothing() {
        val tracker = BookingToastTracker(null)
        tracker.onRows(emptyList(), operativeMode = true, bookingType = booked)
        assertNull(tracker.onRows(listOf(row("r", 200, read = true), row("t", 300, type = "task_assigned")), operativeMode = true, bookingType = booked))
    }

    @Test fun outsideOperativeModeNothingIsRaised() {
        val tracker = BookingToastTracker(50)
        assertNull(tracker.onRows(listOf(row("a", 100)), operativeMode = false, bookingType = booked))
        assertNull(tracker.onRows(listOf(row("a", 100), row("b", 200)), operativeMode = false, bookingType = booked))
        assertEquals(200L, tracker.cutoffMs)
    }

    @Test fun theKeptTimeNeverMovesBack() {
        val tracker = BookingToastTracker(1_000)
        tracker.onRows(listOf(row("a", 100), row("b", null)), operativeMode = true, bookingType = booked)
        assertEquals(1_000L, tracker.cutoffMs)
    }

    /** Operative mode is read at every list, not fixed when the feed starts: a role change takes effect at once. */
    @Test fun aRoleChangeIsReadAtTheNextList() = runTest {
        val inbox = MutableStateFlow<AccountLoad<List<InboxRow>>>(AccountLoad.Ready(emptyList()))
        var operative = false
        val toasts = mutableListOf<String>()
        val kept = mutableListOf<Long>()
        backgroundScope.launch {
            collectBookingToasts(inbox, { operative }, BookingToastTracker(null), booked, onCutoff = { kept += it }, onToast = { toasts += it })
        }
        runCurrent()
        operative = true
        inbox.value = AccountLoad.Ready(listOf(row("a", 100)))
        runCurrent()
        assertEquals(listOf("Booked a"), toasts)
        assertEquals(listOf(100L), kept)
        // Back out of operative mode: the next booking raises nothing.
        operative = false
        inbox.value = AccountLoad.Ready(listOf(row("b", 200), row("a", 100)))
        runCurrent()
        assertEquals(listOf("Booked a"), toasts)
    }

    /** Known issue #1722: the engine was being rebuilt when the app opened, and no booking was said until it was opened again. */
    @Test fun anEngineSilentTheFirstTimeIsAskedAgainAndTheBookingIsStillSaid() = runTest {
        val engine = SilentOnce()
        val inbox = MutableStateFlow<AccountLoad<List<InboxRow>>>(AccountLoad.Ready(listOf(row("old", 100))))
        val toasts = mutableListOf<String>()
        val kept = mutableListOf<Long>()
        backgroundScope.launch {
            raiseBookingToasts(engine, asked = null, inbox, { true }, BookingToastTracker(100), onCutoff = { kept += it }, onToast = { toasts += it })
        }
        runCurrent()
        assertEquals(1, engine.asked)
        // The booking comes while there is still no answer: nothing is said on a guess.
        inbox.value = AccountLoad.Ready(listOf(row("new", 200), row("old", 100)))
        runCurrent()
        assertEquals(emptyList<String>(), toasts)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(2, engine.asked)
        assertEquals(listOf("Booked new"), toasts)
        assertEquals(listOf(200L), kept)
        // It has its answer: it is not asked any more, and the next booking is said as ever.
        advanceTimeBy(120_000)
        inbox.value = AccountLoad.Ready(listOf(row("next", 300), row("new", 200), row("old", 100)))
        runCurrent()
        assertEquals(2, engine.asked)
        assertEquals(listOf("Booked new", "Booked next"), toasts)
    }

    @Test fun aTryAgainAsksForTheBookingsTypeAtOnce() = runTest {
        val engine = SilentOnce()
        val tryAgain = MutableSharedFlow<Unit>()
        val toasts = mutableListOf<String>()
        backgroundScope.launch {
            raiseBookingToasts(engine, tryAgain, MutableStateFlow(AccountLoad.Ready(listOf(row("new", 200)))), { true }, BookingToastTracker(100), onCutoff = {}, onToast = { toasts += it })
        }
        runCurrent()
        assertEquals(emptyList<String>(), toasts)
        tryAgain.emit(Unit)
        runCurrent()
        assertEquals(listOf("Booked new"), toasts)
    }

    /** Has no answer the first time it is asked, then the rulebook's `BOOKING_CREATED_NOTICE_TYPE`. */
    private inner class SilentOnce : RulebookEngine {
        var asked = 0
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            assertEquals("BOOKING_CREATED_NOTICE_TYPE", function)
            return if (++asked == 1) RuleAnswer.NoAnswer("restarting") else RuleAnswer.Value(JsonPrimitive(booked))
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }
}
