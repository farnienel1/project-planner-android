package us.projectplanner.android.ui.booking

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assert
import us.projectplanner.android.ui.AppEnded
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.data.BookingMoveChoices
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.data.SiteAuditJobChoice
import us.projectplanner.android.rulebook.EditSlotChip
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.assertNoUnnamedToggles
import us.projectplanner.android.ui.assertIsNamedSwitch
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.assertTextSize
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

/**
 * Edit booking for hand-made states. Every figure and label below stands in for a rulebook answer (the controller copies
 * them); the composable only shows them and calls back.
 */
@RunWith(AndroidJUnit4::class)
class BookingHoursEditorContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val presses = mutableListOf<String>()

    private val actions = BookingEditorActions(
        onCancel = { presses += "cancel" },
        onDelete = { presses += "delete" },
        onSave = { presses += "save" },
        onSlot = { presses += "slot:$it" },
        onToggleField = { presses += "field:$it" },
        onStart = { presses += "start:$it" },
        onEnd = { presses += "end:$it" },
        onBreak = { presses += "break:$it" },
        onRate = { presses += "rate:$it" },
        onMoreRates = { presses += "moreRates" },
        onRateSheetPick = { presses += "sheetPick:$it" },
        onRateSheetUse = { presses += "sheetUse" },
        onRateSheetClose = { presses += "sheetClose" },
        onKeepBooking = { presses += "keepBooking" },
        onConfirmDelete = { presses += "confirmDelete" },
        onKeepBreak = { presses += "keepBreak" },
        onPayFullDay = { presses += "payFullDay" },
        onGoBack = { presses += "goBack" },
        onJob = { presses += "job:${it.kind}/${it.id}" },
    )

    private val ready = BookingEditorUi(
        personName = "Ollie Op",
        initials = "OO",
        subtitle = "Wed 9 Dec · J100 High St",
        canDelete = true,
        startText = "07:30",
        endText = "18:00",
        startMinutes = 450,
        endMinutes = 1080,
        glance = Glance(
            primary = "11.75 hours",
            onSiteHours = "10.5h on site",
            tiles = listOf(Tile("8", "Standard", null, false), Tile("2.5", "Overtime", "×1.5 → 3.75h", true)),
        ),
        dayBreakLabel = "30 min unpaid break 12:00–12:30",
        timeline = Timeline(listOf(Segment(450, 960, false), Segment(960, 1080, true)), 720, 750),
        legendShowsBreak = true,
        // `editSlotChoices`' chips and words (`EDIT_BOOKING_SLOT_LABELS`).
        slotChips = listOf(
            EditSlotChip("AM", "Morning (AM)"), EditSlotChip("PM", "Afternoon (PM)"), EditSlotChip("FULL DAY", "Full day"),
            EditSlotChip(BookingEditRouting.CUSTOM, "Custom hours"),
        ),
        selectedSlot = BookingEditRouting.CUSTOM,
        breakCard = BreakCard(on = true, caption = "30 min deducted", removedNote = false),
        rateCard = RateCard(
            listOf(
                RateChip(1.0, "1", "2.5", false),
                RateChip(null, "1.5", "3.75", true),
                RateChip(2.0, "2", "5", false),
            ),
        ),
        breakdown = Breakdown("Wed 9 Dec", listOf(BreakdownRow("standard", "Standard", listOf("07:30–16:00"), "8h"), BreakdownRow("total", "Total", emptyList(), "11.75h"))),
        saveLabel = "Save · 11.75 hours",
    )

    private fun show(ui: BookingEditorUi) = rule.setContent { ProjectPlannerTheme { BookingHoursEditorContent(ui, actions) } }

    @Test fun theEditorShowsTheRulebooksFigures() {
        show(ready)
        rule.onNodeWithTag("bookingEditor.person").assertTextEquals("Ollie Op")
        rule.onNodeWithTag("bookingEditor.subtitle").assertTextEquals("Wed 9 Dec · J100 High St")
        rule.onNodeWithTag("bookingEditor.total").assertTextEquals("11.75 hours")
        rule.onNodeWithText("10.5h on site").assertIsDisplayed()
        rule.assertTextSize("bookingEditor.total", 22.sp)
        rule.onNodeWithTag("bookingEditor.dayTimes").assertTextEquals("07:30 – 18:00")
        rule.onNodeWithTag("bookingEditor.timeline").assertExists()
        rule.onNodeWithTag("bookingEditor.slot.CUSTOM").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("bookingEditor.breakCaption", useUnmergedTree = true).assertTextEquals("30 min deducted")
        rule.onNodeWithTag("bookingEditor.breakSwitch").assertIsOn()
        rule.onNodeWithTag("bookingEditor.rateCard").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.breakdown").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("11.75h").assertIsDisplayed()
        rule.onNodeWithText("Save · 11.75 hours").assertIsDisplayed()
        // The trash is in the header, which scrolls away with the page on a phone-sized screen: scroll back to it.
        rule.onNodeWithTag("bookingEditor.delete").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.saveTop").assertDoesNotExist()
    }

    @Test fun touchesStopAtTheEditorAndItsButtonsWork() {
        // The page underneath (Daily Overview, My Schedule, the job grid) gets no touch while the editor is open, and
        // a tap on the editor's own buttons (a down, a move and an up, as on a real screen) still reaches them.
        var underneath = 0
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().clickable { underneath++ })
                BookingHoursEditorContent(ready, actions)
            }
        }
        rule.onNodeWithTag("bookingEditor.person").performClick()
        rule.onNodeWithTag("bookingEditor").performTouchInput { swipeUp() }
        assertEquals(0, underneath)
        rule.onNodeWithTag("bookingEditor.save").performClick()
        rule.onNodeWithTag("bookingEditor.cancel").performScrollTo().performClick()
        assertEquals(0, underneath)
        assertEquals(listOf("save", "cancel"), presses)
    }

    @Test fun withoutDeleteTheBarHasSave() {
        show(ready.copy(canDelete = false, saveLabel = null))
        rule.onNodeWithTag("bookingEditor.delete").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.saveTop").performClick()
        rule.onNodeWithTag("bookingEditor.save").performClick()
        rule.onNodeWithText("Save · 11.75 hours").assertDoesNotExist()
        assertEquals(listOf("save", "save"), presses)
    }

    @Test fun theControlsCallBack() {
        show(ready.copy(openField = TimeField.END))
        rule.onNodeWithTag("bookingEditor.cancel").performClick()
        rule.onNodeWithTag("bookingEditor.delete").performClick()
        rule.onNodeWithTag("bookingEditor.slot.FULL_DAY").performScrollTo().performClick()
        // What TalkBack says a tap does (iOS `accessibilityHint`).
        for ((tag, hint) in listOf("startTile" to "Opens the start time picker", "endTile" to "Opens the end time picker")) {
            rule.onNodeWithTag("bookingEditor.$tag").assert(SemanticsMatcher("says \"$hint\"") { it.config.getOrNull(SemanticsActions.OnClick)?.label == hint })
        }
        rule.onNodeWithTag("bookingEditor.startTile").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.minute.45").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.breakSwitch").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.rate.2.0").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.rate.org").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.moreRates").performScrollTo().performClick()
        assertEquals(
            // The END wheel is open on 18:00: minute 45 is 18:45 (1125).
            listOf("cancel", "delete", "slot:FULL DAY", "field:START", "end:1125", "break:false", "rate:2.0", "rate:null", "moreRates"),
            presses,
        )
    }

    /** A start of 07:20 with its wheel on 07:15 (known issue #1707): the 15 is lit, and a tap on it is a start of 07:15. */
    @Test fun aTapOnTheLitQuarterTakesIt() {
        var ui by mutableStateOf(ready.copy(startText = "07:20", startMinutes = 435, openField = TimeField.START, selectedSlot = "FULL DAY"))
        val taken = actions.copy(onStart = { ui = ui.copy(startText = BookingEditorController.clock(it), startMinutes = it); presses += "start:$it" })
        rule.setContent { ProjectPlannerTheme { BookingHoursEditorContent(ui, taken) } }
        rule.onNodeWithTag("bookingEditor.startTile").assert(hasText("07:20"))
        rule.onNodeWithTag("bookingEditor.minute.15").performScrollTo().assertIsSelected().performClick()
        rule.onNodeWithTag("bookingEditor.startTile").assert(hasText("07:15"))
        rule.onNodeWithTag("bookingEditor.minute.15").assertIsSelected()
        assertEquals(listOf("start:435"), presses)
    }

    /** A 24:00 finish (`midnightFinish`): the finish wheel has 24 after 23 and stands on it, on the hour only; Start has none. */
    @Test fun midnightIsTheLastChoiceOfAMidnightFinishOnly() {
        val midnight = ready.copy(endText = "24:00", endMinutes = 24 * 60, midnightFinish = true)
        var ui by mutableStateOf(midnight.copy(openField = TimeField.END))
        rule.setContent { BookingHoursEditorContent(ui, actions) }
        // The page first, then the hour within its own small wheel: a tap on an hour below the edge of the screen reaches nothing.
        rule.onNodeWithTag("bookingEditor.wheels").performScrollTo()
        rule.onNodeWithTag("bookingEditor.hour.24").performScrollTo().assertTextEquals("24").assertIsSelected().performClick()
        rule.onNodeWithTag("bookingEditor.minute.0").assertIsSelected()
        rule.onNodeWithTag("bookingEditor.minute.15").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.hour.23").performScrollTo().performClick()
        assertEquals(listOf("end:1440", "end:1380"), presses)
        // Another finish picked: 24 is still there to go back to.
        ui = ui.copy(endText = "23:45", endMinutes = 23 * 60 + 45)
        rule.onNodeWithTag("bookingEditor.hour.24").performScrollTo().assertIsNotSelected()
        rule.onNodeWithTag("bookingEditor.minute.45").assertIsSelected()
        ui = midnight.copy(openField = TimeField.START)
        rule.onNodeWithTag("bookingEditor.hour.23").assertExists()
        rule.onNodeWithTag("bookingEditor.hour.24").assertDoesNotExist()
        ui = ready.copy(openField = TimeField.END)
        rule.onNodeWithTag("bookingEditor.hour.24").assertDoesNotExist()
    }

    /** The slot chips say the rulebook's words, one is chosen, and a tap hands back the rulebook's own value. */
    @Test fun theSlotChipsSayTheRulebooksWords() {
        show(ready.copy(slotChips = listOf(EditSlotChip("AM", "Morning (AM)"), EditSlotChip("FULL DAY", "Full day"), EditSlotChip("CUSTOM", "Custom hours")), selectedSlot = "AM"))
        rule.onNodeWithTag("bookingEditor.slot.AM").performScrollTo().assertIsSelected().assertTextEquals("Morning (AM)")
        rule.onNodeWithTag("bookingEditor.slot.FULL_DAY").assertIsNotSelected().assertTextEquals("Full day")
        rule.onNodeWithTag("bookingEditor.slot.PM").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.slot.CUSTOM").assertIsNotSelected().assertTextEquals("Custom hours").performClick()
        rule.onNodeWithTag("bookingEditor.slot.FULL_DAY").performClick()
        assertEquals(listOf("slot:CUSTOM", "slot:FULL DAY"), presses)
    }

    // MARK: - The job (iOS `BookingJobMoveCard`; the picker is the iPhone's SiteAuditProjectPickerView)

    private val jobs = BookingMoveChoices(
        projects = SiteAuditJobChoice(
            allowed = true,
            jobs = listOf(SiteAuditJob("p1", "projects", "J100", "High St", "1 High St"), SiteAuditJob("p2", "projects", "J200", "Low Rd", null)),
            tabs = mapOf("active" to setOf("p1", "p2"), "upcoming" to emptySet(), "completed" to emptySet()),
        ),
        smallWorks = SiteAuditJobChoice(allowed = true, jobs = listOf(SiteAuditJob("s1", "smallWorks", "S1", "Mill Ln", null)), tabs = mapOf("active" to setOf("s1"))),
    )
    private val withJob = ready.copy(job = EditorJob("J100 High St", PageState.Ready(jobs)))

    private val moved = ready.copy(job = EditorJob("J200 Low Rd", PageState.Ready(jobs), movedFrom = "J100 High St"))

    /** The iPhone's words: the heading "Job", the job, "Move to another job", and after a pick where the booking moves from. */
    @Test fun theJobCardSaysWhereTheBookingIsAndWhereItMovesFrom() {
        var ui by mutableStateOf(withJob)
        rule.setContent { ProjectPlannerTheme { BookingHoursEditorContent(ui, actions) } }
        rule.onNodeWithText("Job").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.job").performScrollTo().assertTextEquals("J100 High St")
        rule.onNodeWithTag("bookingEditor.changeJob").performScrollTo().assertTextEquals("Move to another job")
        ui = moved
        rule.onNodeWithTag("bookingEditor.job").performScrollTo().assertTextEquals("J200 Low Rd", "Moves here from J100 High St when you save.")
        rule.onNodeWithTag("bookingEditor.changeJob").performScrollTo().assertTextEquals("Move to another job")
    }

    @Test fun theJobRowOpensThePickerAndAPickCallsBack() {
        show(withJob)
        rule.onNodeWithTag("bookingEditor.changeJob").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.save").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.jobs.row.p1").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.jobs.row.p2").performClick()
        rule.onNodeWithTag("bookingEditor.jobs.row.p2").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.save").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.changeJob").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.jobs.smallWorks").performClick()
        rule.onNodeWithTag("bookingEditor.jobs.row.s1").performClick()
        assertEquals(listOf("job:projects/p2", "job:smallWorks/s1"), presses)
    }

    /** Known issue #1544: Android ended the app over one booking's list of jobs; the next booking opens on its hours. */
    @Test fun anotherBookingOpensOnItsHoursAfterAndroidEndedTheApp() {
        val app = AppEnded<String>(rule) { booking -> booking?.let { BookingHoursEditorContent(withJob, actions, it) } }
        app.open("b1")
        rule.onNodeWithTag("bookingEditor.changeJob").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.jobs.row.p1").assertExists()
        app.end()
        app.open("b2")
        rule.onNodeWithTag("bookingEditor.jobs.row.p1").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.save").assertIsDisplayed()
    }

    @Test fun leavingThePickerChangesNothing() {
        show(withJob)
        rule.onNodeWithTag("bookingEditor.changeJob").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.jobs.back").performClick()
        rule.onNodeWithTag("bookingEditor.changeJob").assertExists()
        assertEquals(emptyList<String>(), presses)
    }

    @Test fun noRulebookAnswerForTheJobsSaysSo() {
        show(ready.copy(job = EditorJob("J100 High St", PageState.RulesUnavailable)))
        rule.onNodeWithTag("bookingEditor.changeJob").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.jobs.rulesUnavailable").assertIsDisplayed()
    }

    /** Schedule and My Schedule offer no job, as on the website. */
    @Test fun noJobRowWhereNoneIsOffered() {
        show(ready)
        rule.onNodeWithTag("bookingEditor.changeJob").assertDoesNotExist()
        rule.onNodeWithText("Job").assertDoesNotExist()
    }

    @Test fun theJobRowIsWholeUnderEveryCondition() {
        rule.showUnderEachCondition(content = { BookingHoursEditorContent(moved, actions) }) {
            rule.onNodeWithTag("bookingEditor.job").assertUsable()
            rule.assertTextsNotCut("bookingEditor.job")
            rule.onNodeWithTag("bookingEditor.changeJob").assertUsable().assertHeightIsAtLeast(48.dp)
            rule.assertTextsNotCut("bookingEditor.changeJob")
        }
    }

    // MARK: - A firm's booking, saved with the editor open (iOS `SubcontractorBookingEditSheet.saveBooking`)

    /** On its way: a wheel on Save, and neither it nor the trash can be pressed. */
    @Test fun whileAFirmsBookingIsSavedItIsNotPressedAgain() {
        show(ready.copy(saving = true))
        rule.onNodeWithTag("bookingEditor.saving", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.save").assertIsNotEnabled().performClick()
        rule.onNodeWithTag("bookingEditor.delete").performScrollTo().assertIsNotEnabled()
        assertEquals(emptyList<String>(), presses)
    }

    /** Refused: "Booking not saved" and why, over the hours as they were typed; OK goes back to them. */
    @Test fun aFirmsBookingThatWasNotSavedSaysWhyOverTheHours() {
        var ui by mutableStateOf(ready.copy(notSaved = BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.TEXT, "Only the job's managers can change this.")))
        rule.setContent { ProjectPlannerTheme { BookingHoursEditorContent(ui, actions.copy(onCloseNotSaved = { ui = ui.copy(notSaved = null) })) } }
        rule.onNodeWithText("Booking not saved").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.notSaved").assertTextEquals("Only the job's managers can change this.")
        rule.onNodeWithTag("bookingEditor.notSaved.ok").performClick()
        rule.onNodeWithText("Booking not saved").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.dayTimes").assertTextEquals("07:30 – 18:00")
        rule.onNodeWithTag("bookingEditor.save").assertIsDisplayed()
    }

    private val note = "Bring keys. Gate 2 is locked until 08:00, ring Pat at the office first."

    /** The note is there to read, under the website's label, and nothing on it can be typed in or pressed. */
    @Test fun theBookingsNoteIsShownToRead() {
        show(ready.copy(bookingNote = note))
        rule.onNodeWithTag("bookingEditor.note").performScrollTo().assertIsDisplayed()
            .assertTextEquals("Notes", note)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetText)).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test fun aBookingWithNoNoteShowsNothing() {
        show(ready)
        rule.onNodeWithTag("bookingEditor.breakdown").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.note").assertDoesNotExist()
        rule.onNodeWithText("Notes").assertDoesNotExist()
    }

    @Test fun theNoteIsWholeUnderEveryCondition() {
        rule.showUnderEachCondition(content = { BookingHoursEditorContent(ready.copy(bookingNote = note), actions) }) {
            rule.onNodeWithTag("bookingEditor.note").assertUsable()
            rule.assertTextsNotCut("bookingEditor.note")
        }
    }

    /** Largest text, dark mode and a small phone: every chip can be reached and its words are whole. */
    @Test fun theSlotChipsAreWholeUnderEveryCondition() {
        rule.showUnderEachCondition(content = { BookingHoursEditorContent(ready, actions) }) {
            for (slot in listOf("AM", "PM", "FULL_DAY", "CUSTOM")) {
                rule.onNodeWithTag("bookingEditor.slot.$slot").assertUsable().assertHeightIsAtLeast(48.dp)
                rule.assertTextsNotCut("bookingEditor.slot.$slot")
            }
        }
    }

    /** The start and finish go one under the other when they can't be whole side by side, never "07:3" / "0". */
    @Test fun theTimesAreWholeUnderEveryCondition() {
        rule.showUnderEachCondition(content = { BookingHoursEditorContent(ready, actions) }) {
            for (tile in listOf("bookingEditor.startTile", "bookingEditor.endTile")) {
                rule.onNodeWithTag(tile).assertUsable()
                rule.assertTextsNotCut(tile)
            }
        }
    }

    @Test fun rateChipsAreNamedAsOnTheIPhone() {
        show(ready)
        rule.onNodeWithContentDescription("Organisation rate ×1.5").performScrollTo().assertIsSelected()
        rule.onNodeWithContentDescription("Rate ×2").assertExists()
    }

    @Test fun theBreakOffShowsTheRemovedNote() {
        show(ready.copy(breakCard = BreakCard(on = false, caption = "", removedNote = true)))
        rule.onNodeWithTag("bookingEditor.breakSwitch").performScrollTo().assertIsOff()
        rule.onNodeWithTag("bookingEditor.breakCaption", useUnmergedTree = true).assertTextEquals("Removed · full hours in total")
        rule.onNodeWithTag("bookingEditor.breakRemovedNote").performScrollTo().assertIsDisplayed()
    }

    @Test fun anEmptyCaptionSaysNoBreakIsTakenOff() {
        show(ready.copy(breakCard = BreakCard(on = true, caption = "", removedNote = false)))
        rule.onNodeWithTag("bookingEditor.breakCaption", useUnmergedTree = true).assertTextEquals("No unpaid break taken off")
    }

    @Test fun theRulebooksRefusalShowsItsText() {
        // `customHoursBookingFields`' refusal (`CUSTOM_HOURS_ORDER_MESSAGE`, 1.125.0).
        show(ready.copy(error = EditorMessage.Text("Choose an end time after the start time.")))
        // Beside Save, not at the end of the hours: seen without scrolling.
        rule.onNodeWithTag("bookingEditor.error").assertIsDisplayed()
        rule.onNodeWithText("Choose an end time after the start time.").assertIsDisplayed()
    }

    @Test fun aFirmsBookingThatWasNotDeletedSaysWhy() {
        show(ready.copy(error = EditorMessage.NotDeleted("No permission.")))
        rule.onNodeWithText("No permission.").assertIsDisplayed()
    }

    @Test fun aRefusalsOwnTextIsShown() {
        show(ready.copy(error = EditorMessage.Text("This booking is on a signed timesheet.")))
        rule.onNodeWithText("This booking is on a signed timesheet.").performScrollTo().assertIsDisplayed()
    }

    @Test fun noRulesSaysSoAndGuessesNothing() {
        // Even a booking the rulebook lets this person delete shows no trash without the rules: only the message and Cancel.
        show(BookingEditorUi(personName = "Ollie Op", initials = "OO", subtitle = "", canDelete = true, rulesUnavailable = true))
        rule.onNodeWithTag("bookingEditor.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.save").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.saveTop").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.delete").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.theDay").assertDoesNotExist()
        rule.onNodeWithTag("bookingEditor.cancel").performClick()
        assertEquals(listOf("cancel"), presses)
    }

    @Test fun weekendNotesShowAndNoChipsMeansNoSlotRow() {
        show(ready.copy(slotChips = emptyList(), weekendNotes = listOf("Sunday is paid on the hours you enter, every hour at 2×. Change it in Working hours.")))
        rule.onNodeWithTag("bookingEditor.weekendNote").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.slots").assertDoesNotExist()
    }

    @Test fun deleteAsksFirst() {
        show(ready.copy(confirmDelete = true))
        rule.onNodeWithText("Delete this booking?").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.keepBooking").performClick()
        rule.onNodeWithTag("bookingEditor.deleteConfirm").performClick()
        assertEquals(listOf("keepBooking", "confirmDelete"), presses)
    }

    // MARK: - More rates

    private val sheet = RateSheet(
        organizationLabel = "Organisation rate ×1.5",
        overtimeClockHours = "2.5",
        overtimeSpans = listOf("16:00" to "18:00"),
        organization = RateOption(null, "1.5", "2.5", "3.75"),
        custom = listOf(RateOption(1.25, "1.25", "2.5", "3.13"), RateOption(2.0, "2", "2.5", "5"), RateOption(3.0, "3", null, null)),
        picked = 2.0,
        useTotal = "13 hours",
        useTitle = "2",
    )

    @Test fun moreRatesShowsEachRatesFigures() {
        rule.setContent { RateSheetContent(sheet, actions) }
        rule.onNodeWithTag("bookingEditor.rateSummary").assertIsDisplayed()
        rule.onNodeWithText("Organisation rate ×1.5").assertIsDisplayed()
        rule.onNodeWithText("2.5h → 3.75h").assertIsDisplayed()
        rule.onNodeWithText("2.5h → 5h").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.rateSheet.2.0").assertIsSelected()
        rule.onNodeWithText("Use ×2 · 13 hours").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.rateSheet.org").performClick()
        rule.onNodeWithTag("bookingEditor.rateSheet.1.25").performClick()
        rule.onNodeWithTag("bookingEditor.rateSheet.use").performClick()
        rule.onNodeWithTag("bookingEditor.rateSheetClose").performClick()
        assertEquals(listOf("sheetPick:null", "sheetPick:1.25", "sheetUse", "sheetClose"), presses)
    }

    @Test fun moreRatesWithNoAnswerSaysRatesAreNotAvailable() {
        rule.setContent { RateSheetContent(sheet.copy(organizationLabel = null), actions) }
        rule.onNodeWithTag("bookingEditor.rateUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.rateSheet.use").assertDoesNotExist()
    }

    // MARK: - Unpaid break warning

    @Test fun theBreakWarningOffersItsThreeChoices() {
        val warning = BreakWarning(
            message = "You are booking custom hours that cover the unpaid lunch break. Turn off Unpaid break to make sure they are paid for this time.",
            deductedMinutes = 30,
            keepHours = "11.75",
            payHours = "12.5",
        )
        rule.setContent { BreakWarningContent(ready, warning, actions) }
        rule.onNodeWithTag("bookingEditor.breakWarning.message").assertTextEquals(warning.message)
        // iOS `UnpaidBreakWarningSheet` (BookingHoursEditSheet.swift:2120).
        rule.assertFamilyTile("bookingEditor.breakWarning.icon", PPFamily.Alert, 44.dp)
        rule.onNodeWithText("30 mins deducted, as set").assertIsDisplayed()
        rule.onNodeWithText("11.75h").assertIsDisplayed()
        rule.onNodeWithText("12.5h").assertIsDisplayed()
        rule.onNodeWithTag("bookingEditor.keepBreak").performClick()
        rule.onNodeWithTag("bookingEditor.payFullDay").performClick()
        rule.onNodeWithTag("bookingEditor.goBack").performClick()
        assertEquals(listOf("keepBreak", "payFullDay", "goBack"), presses)
    }

    /**
     * "Unpaid break" is one switch named by its title and caption (iOS `Toggle("Unpaid break", isOn:)` in
     * `BookingHoursEditSheet`): TalkBack never reads a bare "Switch, on", and a tap on the words turns it off.
     */
    @Test fun theBreakSwitchIsNamedAndItsWordsFlipIt() {
        show(ready)
        rule.onNodeWithTag("bookingEditor.breakSwitch").performScrollTo().assertIsNamedSwitch("Unpaid break")
            .assert(hasText("30 min deducted", substring = true))
        rule.onNodeWithTag("bookingEditor.breakCaption", useUnmergedTree = true).performClick()
        assertEquals(listOf("break:false"), presses)
        rule.assertNoUnnamedToggles()
    }

    /** Known issue #792: the words have a Try again under them. */
    @Test fun anEditorWithNoRulesAnswerHasATryAgain() {
        var asks = 0
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) {
                BookingHoursEditorContent(BookingEditorUi(personName = "Ollie Op", initials = "OO", subtitle = "", canDelete = true, rulesUnavailable = true), actions)
            }
        }
        rule.onNodeWithTag("bookingEditor.retry").assertIsDisplayed().performClick()
        assertEquals(1, asks)
    }
}
