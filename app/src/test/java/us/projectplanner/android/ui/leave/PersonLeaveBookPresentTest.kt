package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.data.LeaveRecordRow
import us.projectplanner.android.data.LeaveRecordWords
import us.projectplanner.android.data.PersonLeaveBookBasis
import us.projectplanner.android.data.PersonLeaveBookResult
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.rulebook.LeavePageList
import us.projectplanner.android.rulebook.LeavePersonPageLists
import us.projectplanner.android.rulebook.LeaveRowStatusAnswer
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.SaveFeedback

/**
 * Booking and changing a Team person's leave from their calendar (parity A63; iOS `bookPanel` / `changePanel`): the
 * page's panels from [PersonLeaveState.Ready.book], the approved days from `leaveDayKind`'s answer, and the alerts.
 */
class PersonLeaveBookPresentTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    private val approved = obj("id" to "h-am", "startDayKey" to "2026-12-21", "endDayKey" to "2026-12-21", "timeSlot" to "AM", "status" to "approved")

    private fun basis(may: Boolean) = PersonLeaveBookBasis(
        organizationId = "o1", uid = "boss", timeZone = "Europe/London", viewer = obj("id" to "boss"), person = obj("id" to "ollie"),
        roster = emptyList(), userId = "ollie", operativeId = null, records = listOf(approved), nonWorkingDayKeys = emptyList(), mayBook = may,
    )

    private fun state(book: PersonLeaveBookBasis? = basis(true)) = PersonLeaveState.Ready(
        person = obj("id" to "ollie", "displayName" to "Ollie Op"),
        canOpenReport = false,
        todayKey = "2026-12-08",
        monthKey = "2026-12",
        dayKinds = (1..31).associate { d ->
            val key = "2026-12-%02d".format(d)
            key to if (d == 21) obj("kind" to "approvedHalf", "recordId" to "h-am") else obj("kind" to "none")
        },
        records = listOf(LeaveRecordRow(approved, 0.5)),
        fromCache = false,
        failedSources = 0,
        book = book,
        dayColours = (1..31).associate { d -> "2026-12-%02d".format(d) to LeaveDayColours(if (d == 21) "approvedHalf" else "none", "selected") },
        lists = LeavePageList("", "", emptyList()).let { LeavePersonPageLists(it, it, it) },
        recordWords = mapOf("h-am" to LeaveRecordWords("Mon 21 Dec", "0.5 days", "AM", LeaveRowStatusAnswer("approved", "Approved", "green"), 0.5)),
    )

    private fun page(state: PersonLeaveState, saving: Boolean = false, availability: BookAvailability = BookAvailability(loaded = true)) =
        (PersonLeaveViewModel.withBook(PersonLeaveViewModel.present(state), state, saving, availability) as PageState.Ready).value as PersonLeavePage.Shown

    @Test fun anApprovedDayOpensTheChangePanelWithItsSlot() {
        val day = page(state()).approvedDays.getValue("2026-12-21")
        assertEquals(ApprovedDayUi("2026-12-21", "h-am", "21 Dec 2026", "AM"), day)
        // Days without leave are not change days.
        assertNull(page(state()).approvedDays["2026-12-22"])
    }

    @Test fun thePanelFollowsTheRulebooksAnswers() {
        val may = page(state()).bookPanel!!
        assertEquals(BookPanelUi("Ollie Op", mayBook = true), may)
        assertEquals(true, may.enabled)
        // `canBookLeaveFor` says no: the line and the button off, as iOS.
        assertEquals(false, page(state(basis(false))).bookPanel!!.enabled)
        // Offline (`annual_leave.book_for_other` is online only): the rulebook's words, the button off.
        val offline = page(state(), availability = BookAvailability(loaded = true, message = "Connect to the internet to change this")).bookPanel!!
        assertEquals("Connect to the internet to change this", offline.onlineOnlyMessage)
        assertEquals(false, offline.enabled)
        // Until the offline answer is in, and while saving: off.
        assertEquals(false, page(state(), availability = BookAvailability()).bookPanel!!.enabled)
        assertEquals(false, page(state(), saving = true).bookPanel!!.enabled)
        // No answer: the rules' failure.
        assertEquals(true, page(state(), availability = BookAvailability(loaded = true, rulesUnavailable = true)).bookPanel!!.rulesUnavailable)
        // Nobody to book for: no panel.
        assertNull(page(state(book = null)).bookPanel)
    }

    @Test fun eachResultHasItsAlert() {
        assertEquals(BookDone.Saved(changed = false), PersonLeaveViewModel.bookDoneOf(PersonLeaveBookResult.Saved(false), changed = false))
        assertEquals(BookDone.Saved(changed = true), PersonLeaveViewModel.bookDoneOf(PersonLeaveBookResult.Saved(true), changed = true))
        assertEquals(BookDone.NotAllowed, PersonLeaveViewModel.bookDoneOf(PersonLeaveBookResult.NotAllowed, changed = false))
        assertEquals(BookDone.Error("Taken"), PersonLeaveViewModel.bookDoneOf(PersonLeaveBookResult.Refused("Taken"), changed = false))
        assertEquals(BookDone.Error("Offline"), PersonLeaveViewModel.bookDoneOf(PersonLeaveBookResult.OnlineOnly("Offline"), changed = false))
        assertEquals(BookDone.Error(null), PersonLeaveViewModel.bookDoneOf(PersonLeaveBookResult.Failed(null), changed = true))
        assertEquals(BookDone.RulesUnavailable, PersonLeaveViewModel.bookDoneOf(PersonLeaveBookResult.RulesUnavailable, changed = false))
        // The slot stored: nothing to say (iOS disables Save then).
        assertNull(PersonLeaveViewModel.bookDoneOf(PersonLeaveBookResult.NothingToChange, changed = true))
    }

    @Test fun theFeedbackMatchesTheResult() {
        assertEquals(SaveFeedback.SavedHaptic, PersonLeaveViewModel.bookFeedbackFor(PersonLeaveBookResult.Saved(pendingSync = false)))
        assertEquals(SaveFeedback.Event(FeedbackEvent.SAVED_OFFLINE), PersonLeaveViewModel.bookFeedbackFor(PersonLeaveBookResult.Saved(pendingSync = true)))
        assertEquals(SaveFeedback.Event(FeedbackEvent.ACTION_REFUSED), PersonLeaveViewModel.bookFeedbackFor(PersonLeaveBookResult.NotAllowed))
        assertNull(PersonLeaveViewModel.bookFeedbackFor(PersonLeaveBookResult.NothingToChange))
    }

    @Test fun aBlockedDaySaysWhyBankHolidayFirst() {
        val weekendHoliday = LeaveDayCell("2026-12-26", 26, "none", isToday = false, isWeekend = true, bankHoliday = "Boxing Day", colours = LeaveDayColours("bankHoliday", "selected"))
        assertEquals(PersonDayBlocked.BankHoliday("Boxing Day"), PersonDayBlocked.of(weekendHoliday))
        assertEquals(PersonDayBlocked.Weekend, PersonDayBlocked.of(weekendHoliday.copy(bankHoliday = null)))
        assertNull(PersonDayBlocked.of(weekendHoliday.copy(bankHoliday = null, isWeekend = false)))
    }

    // MARK: - Removing the day (1.137.0, P411)

    private val copy = us.projectplanner.android.rulebook.OtherLeaveRemoveCopy("b", "t", "m", "Remove", "Keep it", "Annual leave deleted.", "Success")

    @Test fun onlyARecordTheViewerMayDecideIsRemovable() {
        assertEquals(false, page(state()).approvedDays.getValue("2026-12-21").removable)
        val may = state(basis(true).copy(removable = setOf("h-am")))
        assertEquals(true, page(may).approvedDays.getValue("2026-12-21").removable)
    }

    @Test fun theRemoveButtonFollowsTheRulebooksAnswers() {
        val on = page(state(), availability = BookAvailability(loaded = true, removeCopy = copy)).bookPanel!!
        assertEquals(copy, on.removeCopy)
        assertEquals(true, on.removeEnabled)
        // Offline (`annual_leave.remove_for_other` is online only): the words, the button off; booking unaffected.
        val offline = page(state(), availability = BookAvailability(loaded = true, removeCopy = copy, removeMessage = "Connect")).bookPanel!!
        assertEquals("Connect", offline.removeOnlineOnlyMessage)
        assertEquals(false, offline.removeEnabled)
        assertEquals(true, offline.enabled)
        // No words or no offline answer: off, and the rules' failure.
        assertEquals(false, page(state(), availability = BookAvailability(loaded = true)).bookPanel!!.removeEnabled)
        val missing = page(state(), availability = BookAvailability(loaded = true, removeCopy = copy, removeRulesUnavailable = true)).bookPanel!!
        assertEquals(true, missing.removeRulesUnavailable)
        assertEquals(false, missing.removeEnabled)
        // While saving: off.
        assertEquals(false, page(state(), saving = true, availability = BookAvailability(loaded = true, removeCopy = copy)).bookPanel!!.removeEnabled)
    }

    @Test fun aRemovalPlaysTheRemovedSound() {
        assertEquals(FeedbackEvent.LEAVE_REMOVED, PersonLeaveViewModel.removalFeedbackFor(PersonLeaveBookResult.Saved(false)))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, PersonLeaveViewModel.removalFeedbackFor(PersonLeaveBookResult.Saved(true)))
        assertEquals(FeedbackEvent.ACTION_REFUSED, PersonLeaveViewModel.removalFeedbackFor(PersonLeaveBookResult.NotAllowed))
        assertEquals(FeedbackEvent.ACTION_REFUSED, PersonLeaveViewModel.removalFeedbackFor(PersonLeaveBookResult.OnlineOnly("Offline")))
        assertNull(PersonLeaveViewModel.removalFeedbackFor(PersonLeaveBookResult.NothingToChange))
    }
}
