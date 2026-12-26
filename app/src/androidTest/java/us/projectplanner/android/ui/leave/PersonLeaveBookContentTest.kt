package us.projectplanner.android.ui.leave

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.data.LeaveDayColours

/**
 * Booking and changing a Team person's leave from their calendar (A63; iOS `OperativeAnnualLeaveCalendarView`
 * `bookPanel`, `changePanel`, the confirm, success and error alerts, and the weekend / bank holiday tooltip), from plain
 * UI state.
 */
@RunWith(AndroidJUnit4::class)
class PersonLeaveBookContentTest {
    private val noLeave = LeaveListUi("", "", emptyList())

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val days = (1..31).map { d ->
        val key = "2026-12-%02d".format(d)
        LeaveDayCell(
            key, d, if (d == 21) "approvedHalf" else "none", isToday = d == 8, isWeekend = d % 7 in setOf(5, 6),
            bankHoliday = if (d == 25) "Christmas Day" else null, recordId = if (d == 21) "h-am" else null,
            colours = LeaveDayColours(if (d == 25) "bankHoliday" else if (d == 21) "approvedHalf" else if (d % 7 in setOf(5, 6)) "weekend" else "none", "selected"),
        )
    }

    private fun page(panel: BookPanelUi? = BookPanelUi("Ollie Op", mayBook = true)) = PageState.Ready(
        PersonLeavePage.Shown(
            "ollie", "Ollie Op", "ollie@example.test", false, "December 2026", 1, days, noLeave, noLeave, noLeave, emptyList(),
            approvedDays = mapOf("2026-12-21" to ApprovedDayUi("2026-12-21", "h-am", "21 Dec 2026", "AM")),
            bookPanel = panel,
        ),
    )

    private val booked = mutableListOf<String>()
    private val changed = mutableListOf<String>()
    private var doneShown = 0

    private fun show(ui: PageState<PersonLeavePage>, done: BookDone? = null) = rule.setContent {
        PersonLeaveContent(
            ui, onBack = {}, onMonth = {}, onReport = {},
            book = PersonLeaveBookActions(onBook = { d, s -> booked += "$d:$s" }, onChange = { r, s -> changed += "$r:$s" }),
            bookDone = done, onBookDoneShown = { doneShown++ },
        )
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag(tag))

    private fun tapDay(day: String) {
        scrollTo("personLeave.day.$day")
        rule.onNodeWithTag("personLeave.day.$day").performClick()
    }

    @Test fun aFreeDayBooksLeaveAfterTheConfirm() {
        show(page())
        tapDay("2026-12-22")
        // TalkBack: the open day is "…, selected", with no slot (iOS `personDayAccessibility`).
        rule.onNode(hasTestTag("personLeave.day.2026-12-22") and hasContentDescription("2026-12-22, selected")).assertExists()
        scrollTo("personLeave.book")
        rule.onNodeWithText("Book annual leave for Ollie Op").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.book.day").assertTextEquals("22 Dec 2026")
        rule.onNodeWithTag("personLeave.book.notAllowed").assertDoesNotExist()
        rule.onNodeWithTag("personLeave.book.slot.PM").performClick()
        rule.onNodeWithTag("personLeave.book.confirm").assertIsEnabled().performClick()
        rule.onNodeWithTag("personLeave.confirm.text").assertTextEquals("Book PM annual leave for Ollie Op on 22 Dec 2026?")
        rule.onNodeWithTag("personLeave.confirm.yes").assertTextEquals("Book leave").performClick()
        assertEquals(listOf("2026-12-22:PM"), booked)
    }

    @Test fun cancelOnTheConfirmBooksNothing() {
        show(page())
        tapDay("2026-12-22")
        scrollTo("personLeave.book.confirm")
        rule.onNodeWithTag("personLeave.book.confirm").performClick()
        rule.onNodeWithTag("personLeave.confirm.cancel").performClick()
        rule.onNodeWithTag("personLeave.confirm").assertDoesNotExist()
        assertEquals(emptyList<String>(), booked)
    }

    /** Turning the phone draws the page anew: the open question stays, and books what it asked about. */
    @Test fun theConfirmStaysWhenThePhoneIsTurned() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            PersonLeaveContent(page(), onBack = {}, onMonth = {}, onReport = {}, book = PersonLeaveBookActions(onBook = { d, s -> booked += "$d:$s" }, onChange = { _, _ -> }))
        }
        tapDay("2026-12-22")
        scrollTo("personLeave.book")
        rule.onNodeWithTag("personLeave.book.slot.PM").performClick()
        rule.onNodeWithTag("personLeave.book.confirm").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("personLeave.confirm.text").assertTextEquals("Book PM annual leave for Ollie Op on 22 Dec 2026?")
        rule.onNodeWithTag("personLeave.confirm.yes").performClick()
        assertEquals(listOf("2026-12-22:PM"), booked)
    }

    /** Android closed the app meanwhile, so the page is read again: the question waits for it, or its "Book leave" would book nothing. */
    @Test fun theKeptConfirmWaitsForThePage() {
        var ui: PageState<PersonLeavePage> by mutableStateOf(page())
        rule.setContent {
            PersonLeaveContent(ui, onBack = {}, onMonth = {}, onReport = {}, book = PersonLeaveBookActions(onBook = { d, s -> booked += "$d:$s" }, onChange = { _, _ -> }))
        }
        tapDay("2026-12-22")
        scrollTo("personLeave.book")
        rule.onNodeWithTag("personLeave.book.slot.PM").performClick()
        rule.onNodeWithTag("personLeave.book.confirm").performClick()
        ui = PageState.Loading
        rule.onNodeWithTag("personLeave.confirm").assertDoesNotExist()
        ui = page()
        rule.onNodeWithTag("personLeave.confirm.text").assertTextEquals("Book PM annual leave for Ollie Op on 22 Dec 2026?")
        rule.onNodeWithTag("personLeave.confirm.yes").performClick()
        assertEquals(listOf("2026-12-22:PM"), booked)
    }

    @Test fun someoneTheRulebookDoesNotAllowSeesWhy() {
        show(page(BookPanelUi("Ollie Op", mayBook = false)))
        tapDay("2026-12-22")
        scrollTo("personLeave.book.notAllowed")
        rule.onNodeWithTag("personLeave.book.notAllowed")
            .assertTextEquals("Only this person's line manager or an admin can book their annual leave.")
        rule.onNodeWithTag("personLeave.book.confirm").assertIsNotEnabled()
    }

    @Test fun offlineTheButtonIsOffWithTheRulebooksWords() {
        show(page(BookPanelUi("Ollie Op", mayBook = true, onlineOnlyMessage = "Connect to the internet to change this")))
        tapDay("2026-12-22")
        scrollTo("personLeave.book.offline")
        rule.onNodeWithTag("personLeave.book.offline").assertTextEquals("Connect to the internet to change this")
        rule.onNodeWithTag("personLeave.book.confirm").assertIsNotEnabled()
    }

    @Test fun anApprovedDayChangesItsSlot() {
        show(page())
        tapDay("2026-12-21")
        scrollTo("personLeave.change")
        rule.onNodeWithText("Change approved booking").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.change.day").assertTextEquals("21 Dec 2026 · currently AM")
        // The stored slot: nothing to save, as iOS.
        rule.onNodeWithTag("personLeave.change.confirm").assertIsNotEnabled()
        rule.onNodeWithTag("personLeave.change.slot.FULL_DAY").performClick()
        rule.onNodeWithTag("personLeave.change.confirm").assertIsEnabled().performClick()
        rule.onNodeWithTag("personLeave.confirm.text").assertTextEquals("Change booking on 21 Dec 2026 to FULL DAY?")
        rule.onNodeWithTag("personLeave.confirm.yes").assertTextEquals("Save change").performClick()
        assertEquals(listOf("h-am:FULL DAY"), changed)
    }

    @Test fun aWeekendOrBankHolidaySaysWhy() {
        show(page())
        tapDay("2026-12-25")
        rule.onNodeWithTag("personLeave.blocked").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.blocked.text")
            .assertTextEquals("Christmas Day is a bank holiday. It cannot be booked as annual leave and it is not taken out of the allowance.")
        rule.onNodeWithTag("personLeave.blocked.ok").performClick()
        tapDay("2026-12-26")
        rule.onNodeWithTag("personLeave.blocked.text").assertTextEquals("Weekends cannot be booked as annual leave.")
        rule.onNodeWithTag("personLeave.blocked.ok").performClick()
        rule.onNodeWithTag("personLeave.book").assertDoesNotExist()
    }

    @Test fun theAlertsAfterASave() {
        show(page(), done = BookDone.Saved(changed = false))
        rule.onNodeWithText("Success").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.bookDone.text").assertTextEquals("Annual leave booked.")
        rule.onNodeWithTag("personLeave.bookDone.ok").performClick()
        assertEquals(1, doneShown)
    }

    @Test fun aChangeAndAnErrorSayWhatHappened() {
        var done: BookDone? by androidx.compose.runtime.mutableStateOf(BookDone.Saved(changed = true))
        rule.setContent { PersonLeaveContent(page(), onBack = {}, onMonth = {}, onReport = {}, bookDone = done) }
        rule.onNodeWithTag("personLeave.bookDone.text").assertTextEquals("Annual leave booking updated.")
        rule.runOnIdle { done = BookDone.Error("One or more selected days already have an annual leave booking or request.") }
        rule.onNodeWithText("Error").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.bookDone.text").assertTextEquals("One or more selected days already have an annual leave booking or request.")
        rule.runOnIdle { done = BookDone.RulesUnavailable }
        rule.onNodeWithTag("personLeave.bookDone.text").assertTextEquals("Couldn't load the rules — try again")
    }

    /**
     * Launch checklist 6.7: the book and change panels at the largest text, in dark mode, on a small phone and all
     * together: the title, the day, each slot, the button and the not-allowed line, drawn whole and pressable.
     */
    @Test fun thePanelsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            PersonLeaveContent(
                page(BookPanelUi("Ollie Op", mayBook = false)), onBack = {}, onMonth = {}, onReport = {},
                book = PersonLeaveBookActions(onBook = { d, s -> booked += "$d:$s" }, onChange = { r, s -> changed += "$r:$s" }),
            )
        }) { _ ->
            tapDay("2026-12-22")
            listOf("personLeave.book.title", "personLeave.book.day", "personLeave.book.notAllowed").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable().assertTextNotCut()
            }
            listOf("FULL_DAY", "AM", "PM").forEach { slot ->
                scrollTo("personLeave.book.slot.$slot")
                rule.onNodeWithTag("personLeave.book.slot.$slot").assertUsable().performClick()
            }
            scrollTo("personLeave.book.confirm")
            rule.assertTextsNotCut("personLeave.book")
            tapDay("2026-12-21")
            scrollTo("personLeave.change")
            rule.assertTextsNotCut("personLeave.change")
            scrollTo("personLeave.change.slot.PM")
            rule.onNodeWithTag("personLeave.change.slot.PM").assertUsable().performClick()
        }
        // Not allowed: nothing is ever saved.
        assertEquals(emptyList<String>(), booked)
        assertEquals(emptyList<String>(), changed)
        assertEquals(true, PhoneCondition.entries.isNotEmpty())
    }

    // MARK: - Removing the day (1.137.0, P411; iOS changePanel's "Remove this annual leave day")

    private val removeCopy = us.projectplanner.android.rulebook.OtherLeaveRemoveCopy(
        buttonLabel = "Remove this annual leave day",
        confirmTitle = "Remove annual leave?",
        confirmMessage = "Are you sure you want to remove this user's annual leave booking? It has already been approved and booked in.",
        confirmLabel = "Remove",
        keepLabel = "Keep it",
        removed = "Annual leave deleted.",
        successTitle = "Success",
    )

    private fun removablePage(panel: BookPanelUi = BookPanelUi("Ollie Op", mayBook = true, removeCopy = removeCopy), removable: Boolean = true) =
        PageState.Ready(
            PersonLeavePage.Shown(
                "ollie", "Ollie Op", "ollie@example.test", false, "December 2026", 1, days, noLeave, noLeave, noLeave, emptyList(),
                approvedDays = mapOf("2026-12-21" to ApprovedDayUi("2026-12-21", "h-am", "21 Dec 2026", "AM", removable = removable)),
                bookPanel = panel,
            ),
        )

    private val removed = mutableListOf<String>()

    private fun showRemovable(ui: PageState<PersonLeavePage>) = rule.setContent {
        PersonLeaveContent(
            ui, onBack = {}, onMonth = {}, onReport = {},
            book = PersonLeaveBookActions(onRemove = { removed += it }),
        )
    }

    @Test fun anApprovedDayIsRemovedAfterTheConfirm() {
        showRemovable(removablePage())
        tapDay("2026-12-21")
        scrollTo("personLeave.change.remove")
        rule.onNodeWithTag("personLeave.change.remove").assertIsEnabled()
        rule.onNodeWithText("Remove this annual leave day").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.change.remove").performClick()
        rule.onNodeWithTag("annualLeaveRemoveBookingConfirm.title").assertTextEquals("Remove annual leave?")
        rule.onNodeWithTag("annualLeaveRemoveBookingConfirm.message")
            .assertTextEquals("Are you sure you want to remove this user's annual leave booking? It has already been approved and booked in.")
        rule.onNodeWithTag("annualLeaveRemoveBookingConfirm.remove").assertTextEquals("Remove").performClick()
        rule.onNodeWithTag("annualLeaveRemoveBookingConfirm").assertDoesNotExist()
        assertEquals(listOf("h-am"), removed)
    }

    @Test fun keepItRemovesNothing() {
        showRemovable(removablePage())
        tapDay("2026-12-21")
        scrollTo("personLeave.change.remove")
        rule.onNodeWithTag("personLeave.change.remove").performClick()
        rule.onNodeWithTag("annualLeaveRemoveBookingConfirm.keepIt").assertTextEquals("Keep it").performClick()
        rule.onNodeWithTag("annualLeaveRemoveBookingConfirm").assertDoesNotExist()
        assertEquals(emptyList<String>(), removed)
    }

    @Test fun whoMayNotDecideItSeesNoRemoveButton() {
        showRemovable(removablePage(removable = false))
        tapDay("2026-12-21")
        scrollTo("personLeave.change.confirm")
        rule.onNodeWithTag("personLeave.change.remove").assertDoesNotExist()
    }

    @Test fun offlineRemoveIsOffWithTheRulebooksWords() {
        showRemovable(removablePage(BookPanelUi("Ollie Op", mayBook = true, removeCopy = removeCopy, removeOnlineOnlyMessage = "Connect to the internet to change this")))
        tapDay("2026-12-21")
        scrollTo("personLeave.change.remove.offline")
        rule.onNodeWithTag("personLeave.change.remove.offline").assertTextEquals("Connect to the internet to change this")
        rule.onNodeWithTag("personLeave.change.remove").assertIsNotEnabled()
    }

    private fun bookedRow(page: PageState.Ready<PersonLeavePage.Shown>, removable: Set<String>): PageState<PersonLeavePage> = PageState.Ready(
        page.value.copy(
            booked = LeaveListUi("Booked annual leave", "No booked annual leave.", listOf(LeaveListRow("h-am", "Mon 21 Dec · AM", "AM", "approved", "Approved", "green"))),
            removable = removable,
        ),
    )

    /** iOS `OnlineOnlyNotice` over the rows (24 Dec): why their ✕ is off; nothing when no row could be removed anyway. */
    @Test fun offlineAListWithRemoveSaysWhyItIsOff() {
        val offline = removablePage(BookPanelUi("Ollie Op", mayBook = true, removeCopy = removeCopy, removeOnlineOnlyMessage = "Connect to the internet to change this"))
        val page = mutableStateOf<PageState<PersonLeavePage>>(bookedRow(offline, setOf("h-am")))
        rule.setContent { PersonLeaveContent(page.value, onBack = {}, onMonth = {}, onReport = {}, book = PersonLeaveBookActions(onRemove = { removed += it })) }
        scrollTo("personLeave.booked.h-am.remove")
        rule.onNodeWithTag("personLeave.booked.offline").assertTextEquals("Connect to the internet to change this")
        rule.onNodeWithTag("personLeave.booked.h-am.remove").assertIsNotEnabled()
        rule.runOnIdle { page.value = bookedRow(offline, emptySet()) }
        rule.onNodeWithTag("personLeave.booked.offline").assertDoesNotExist()
        rule.runOnIdle { page.value = bookedRow(removablePage(), setOf("h-am")) }
        rule.onNodeWithTag("personLeave.booked.offline").assertDoesNotExist()
    }

    @Test fun withoutTheRulebooksWordsThePanelSaysSo() {
        showRemovable(removablePage(BookPanelUi("Ollie Op", mayBook = true, removeCopy = null, removeRulesUnavailable = true)))
        tapDay("2026-12-21")
        scrollTo("personLeave.change.remove.rulesMissing")
        rule.onNodeWithTag("personLeave.change.remove.rulesMissing").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("personLeave.change.remove").assertDoesNotExist()
    }

    @Test fun aRemovalSaysTheRulebooksWords() {
        show(page(), done = BookDone.Removed("Success", "Annual leave deleted."))
        rule.onNodeWithText("Success").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.bookDone.text").assertTextEquals("Annual leave deleted.")
        rule.onNodeWithTag("personLeave.bookDone.ok").performClick()
        assertEquals(1, doneShown)
    }

    /** The remove button and its confirm at the largest text, in dark mode and on a small phone: whole and pressable. */
    @Test fun removeStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            PersonLeaveContent(
                removablePage(), onBack = {}, onMonth = {}, onReport = {},
                book = PersonLeaveBookActions(onRemove = { removed += it }),
            )
        }) { _ ->
            tapDay("2026-12-21")
            scrollTo("personLeave.change.remove")
            rule.onNodeWithTag("personLeave.change.remove").assertUsable()
            rule.assertTextsNotCut("personLeave.change.remove")
            rule.onNodeWithTag("personLeave.change.remove").performClick()
            listOf("annualLeaveRemoveBookingConfirm.title", "annualLeaveRemoveBookingConfirm.message").forEach { tag ->
                rule.onNodeWithTag(tag).assertTextNotCut()
            }
            rule.onNodeWithTag("annualLeaveRemoveBookingConfirm.remove").assertUsable()
            rule.onNodeWithTag("annualLeaveRemoveBookingConfirm.keepIt").assertUsable().performClick()
        }
        assertEquals(emptyList<String>(), removed)
    }

    /** iOS `leaveListCard(allowsRemove: true)`: the booked and upcoming rows have the same Remove, with the same confirm. */
    @Test fun aBookedRowIsRemovedAfterTheConfirm() {
        val row = LeaveListRow("h-am", "Mon 21 Dec · AM", "AM", "approved", "Approved", "green")
        val other = LeaveListRow("h-old", "Mon 2 Jun · PM", "PM", "approved", "Approved", "green")
        val shown = removablePage().value
        showRemovable(PageState.Ready(shown.copy(booked = LeaveListUi("Booked annual leave", "No booked annual leave.", listOf(row, other)), removable = setOf("h-am"))))
        scrollTo("personLeave.booked.h-am.remove")
        rule.onNodeWithTag("personLeave.booked.h-am.remove").assertContentDescriptionEquals("Remove annual leave booking").performClick()
        rule.onNodeWithTag("annualLeaveRemoveBookingConfirm.title").assertIsDisplayed()
        assertEquals("nothing is removed before the confirm", emptyList<String>(), removed)
        rule.onNodeWithTag("annualLeaveRemoveBookingConfirm.remove").performClick()
        assertEquals(listOf("h-am"), removed)
        scrollTo("personLeave.booked.h-old")
        rule.onNodeWithTag("personLeave.booked.h-old.remove").assertDoesNotExist()
    }
}
