package us.projectplanner.android.ui.booklabour

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.BookLabourLeaveCover
import us.projectplanner.android.data.BookLabourLocation
import us.projectplanner.android.data.BookLabourPlace
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.rulebook.BookLabourQuickSlot
import us.projectplanner.android.rulebook.PersonDayHoursLine
import us.projectplanner.android.ui.assertCornerRadius
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.booking.BreakdownRow
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.schedule.ScheduleHoursPiece
import us.projectplanner.android.ui.schedulewizard.WizardBlock
import us.projectplanner.android.ui.schedulewizard.WizardSlotUi
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * Book labour's steps (S7; iOS BookLabourFlowView), hosted with hand-made content standing in for the rulebook's
 * answers. Each step is checked under every phone condition: large text, dark mode, a small phone.
 */
@RunWith(AndroidJUnit4::class)
class BookLabourContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun on(tag: String): SemanticsNodeInteraction {
        rule.onNodeWithTag("bookLabourFlow.page").performScrollToNode(hasTestTag(tag))
        return rule.onNodeWithTag(tag)
    }

    private val ann = BookLabourPersonUi("U-ANN", "Ann Ay", listOf("Operative"), "Joiner", labour = true, leaveCover = null, ticked = false)
    private val bea = BookLabourPersonUi(
        "U-BEA", "Bea Bee", listOf("Manager"), null, labour = false,
        leaveCover = BookLabourLeaveCover("AM annual leave · Not booked: 13:00–16:00", "13:00", "16:00"), ticked = false,
    )

    private fun ready(
        step: BookLabourStep = BookLabourStep.People,
        list: BookLabourList = BookLabourList.LIST,
        people: List<BookLabourPersonUi> = listOf(ann, bea),
        multiSelect: Boolean = false,
        selected: Int = 0,
        blocks: List<WizardBlock>? = emptyList(),
        otherEnabled: Boolean = true,
        otherNote: OtherNote? = null,
        jobs: List<BookLabourJobUi> = emptyList(),
        jobsTotal: Int = 0,
        clock: BookLabourClockUi? = null,
    ) = BookLabourUi.Ready(
        dayLine = "Wednesday 16 Dec",
        step = step,
        list = list,
        people = people,
        coverCount = people.count { it.leaveCover != null },
        multiSelect = multiSelect,
        selectedCount = selected,
        allSelected = selected == people.size,
        continueBlocks = blocks,
        removeLabel = "Remove",
        continueEnabled = selected > 0 && blocks?.isEmpty() == true,
        party = listOf(ann),
        otherEnabled = otherEnabled,
        otherNote = otherNote,
        locations = listOf(BookLabourLocation("office", "Office", "office", null), BookLabourLocation("wfh", "Working from home", "working_from_home", null)),
        jobs = jobs,
        jobsTotal = jobsTotal,
        search = "",
        slots = listOf(WizardSlotUi("FULL DAY", true), WizardSlotUi("AM", true), WizardSlotUi("PM", true)),
        placeTitle = "C1 One Riverside Walk",
        weekendNotes = emptyList(),
        saving = false,
        offline = false,
        clock = clock,
    )

    @Test fun theListBooksAPersonOnATap() {
        val tapped = mutableListOf<String>()
        rule.setContent { BookLabourContent(ready(), BookLabourActions(onPerson = { tapped += it })) }
        rule.onNodeWithText("Select a person").assertExists()
        rule.onNodeWithText("Wednesday 16 Dec · 2 unbooked").assertExists()
        // The rulebook's chips as given (`personRoleChips`), with the trade.
        rule.onNodeWithText("Operative", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Joiner", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Manager", useUnmergedTree = true).assertExists()
        // The leave-cover line is inside the tappable row, so it is found in the row's own (unmerged) tree.
        on("bookLabourFlow.row.U-BEA")
        rule.onNodeWithTag("bookLabourFlow.cover.U-BEA", useUnmergedTree = true).assertTextEquals("AM annual leave · Not booked: 13:00–16:00")
        on("bookLabourFlow.row.U-ANN").assertUsable().performClick()
        assertEquals(listOf("U-ANN"), tapped)
    }

    @Test fun multiSelectContinuesOnlyWhenNobodyIsAlreadyBooked() {
        val tapped = mutableListOf<String>()
        val blocked = listOf(WizardBlock("U-ANN", "Ann Ay", emptyList(), "Already booked that day"))
        rule.setContent {
            BookLabourContent(
                ready(multiSelect = true, selected = 2, blocks = blocked, people = listOf(ann.copy(ticked = true), bea.copy(ticked = true))),
                BookLabourActions(onContinue = { tapped += "continue" }, onSelectAll = { tapped += "all" }),
            )
        }
        rule.onNodeWithText("Select people").assertExists()
        on("bookLabourFlow.selectAll").assertUsable().assertTextEquals("Clear").performClick()
        rule.onNodeWithTag("bookLabourFlow.continue").assertIsNotEnabled()
        rule.onNodeWithText("Continue · 2").assertExists()
        assertEquals(listOf("all"), tapped)
    }

    @Test fun noAnswerOnWhoIsBookedSaysSo() {
        rule.setContent { BookLabourContent(ready(multiSelect = true, selected = 2, blocks = null), BookLabourActions()) }
        rule.onNodeWithTag("bookLabourFlow.blocksUnavailable").assertTextEquals("Couldn't check who is already booked — try again.")
        rule.onNodeWithTag("bookLabourFlow.continue").assertIsNotEnabled()
    }

    @Test fun aViewerWhoseScopeCannotListUnbookedLabourIsToldSo() {
        rule.setContent { BookLabourContent(BookLabourUi.NoAccess, BookLabourActions()) }
        rule.onNodeWithText("You can't see unbooked labour for the whole company").assertExists()
        rule.onNodeWithText("Unbooked labour is listed for people who can see every booking. Ask an admin to book this day.").assertExists()
        rule.onNodeWithText("Everyone is booked").assertDoesNotExist()
    }

    @Test fun noAccessUnderEachCondition() {
        rule.showUnderEachCondition(content = { BookLabourContent(BookLabourUi.NoAccess, BookLabourActions()) }) { _ ->
            rule.assertTextsNotCut("bookLabourFlow.noAccess")
        }
    }

    // MARK: - The clock page (one operative on a job; iOS `pickSlotOperativeView`)

    private val jobPlace = BookLabourPlace("project", "C1 One Riverside Walk", JsonObject(emptyMap()), "projects")

    private fun clock(
        openField: TimeField? = null,
        saveEnabled: Boolean = true,
        shortfall: String? = "Short of a full Wednesday (07:30–16:00): 1h",
        jobNumber: String = "C1",
        siteName: String = "One Riverside Walk",
    ) = BookLabourClockUi(
        jobNumber = jobNumber,
        siteName = siteName,
        quickSlots = listOf(BookLabourQuickSlot("full_day", "Full day", "07:30", "16:00")),
        start = "07:30",
        end = "15:00",
        startMinutes = 7 * 60 + 30,
        endMinutes = 15 * 60,
        openField = openField,
        showBreakToggle = true,
        breakRemoved = false,
        lines = listOf(
            PersonDayHoursLine("existing", "Existing booked", "0h"),
            PersonDayHoursLine("new", "New booking", "7h"),
            PersonDayHoursLine("total", "Total booked", "7h"),
        ),
        breakdown = null,
        shortfall = shortfall,
        saveEnabled = saveEnabled,
    )

    private fun clockReady(c: BookLabourClockUi = clock()) =
        ready(step = BookLabourStep.Clock(jobPlace, BookLabourStep.Jobs(false)), clock = c)

    @Test fun theClockPageShowsTheDraftAndSaves() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            BookLabourContent(
                clockReady(),
                BookLabourActions(
                    onClockQuick = { tapped += it },
                    onClockField = { tapped += it.name },
                    onClockBreak = { tapped += "break$it" },
                    onClockSave = { tapped += "save" },
                    onClockAdvanced = { tapped += "advanced" },
                ),
            )
        }
        on("bookLabourFlow.clock.job").assertExists()
        rule.onNodeWithText("C1").assertExists()
        on("bookLabourFlow.quick.full_day").assertUsable().assertTextEquals("Full day").performClick()
        on("bookLabourFlow.end").assertUsable().performClick()
        on("bookLabourFlow.noBreakOnThisBooking").assertUsable().performClick()
        on("bookLabourFlow.line.existing").assertTextEquals("Existing booked: 0h")
        on("bookLabourFlow.line.new").assertTextEquals("New booking: 7h")
        on("bookLabourFlow.line.total").assertTextEquals("Total booked: 7h")
        on("booking.shortfall").assertTextEquals("Short of a full Wednesday (07:30–16:00): 1h")
        on("bookLabourFlow.saveBooking").assertUsable().assertTextEquals("Save booking").performClick()
        on("bookLabourFlow.advancedEditor").assertUsable().assertTextEquals("Advanced editor").performClick()
        assertEquals(listOf("full_day", "END", "breaktrue", "save", "advanced"), tapped)
    }

    @Test fun theClockPageWheelMovesTheEnd() {
        val moved = mutableListOf<Int>()
        rule.setContent { BookLabourContent(clockReady(clock(openField = TimeField.END)), BookLabourActions(onClockEnd = { moved += it })) }
        on("bookingEditor.clockEnd.minute.45").assertUsable().performClick()
        assertEquals(listOf(15 * 60 + 45), moved)
    }

    /** 24:00 is on the End wheel only when the rulebook offers it (`midnightFinish`), on the hour only. */
    @Test fun midnightIsOfferedOnlyWhenItIsTheFinish() {
        var end by mutableStateOf(24 * 60)
        val moved = mutableListOf<Int>()
        rule.setContent {
            BookLabourContent(clockReady(clock(openField = TimeField.END).copy(end = "24:00", endMinutes = end, midnightFinish = end == 24 * 60)), BookLabourActions(onClockEnd = { moved += it }))
        }
        on("bookingEditor.clockEnd.hour.24").assertIsSelected()
        on("bookingEditor.clockEnd.minute.0").assertIsSelected()
        rule.onNodeWithTag("bookingEditor.clockEnd.minute.45").assertDoesNotExist()
        on("bookingEditor.clockEnd.hour.23").performClick()
        assertEquals(listOf(23 * 60), moved)
        end = 23 * 60 + 45
        rule.waitForIdle()
        on("bookingEditor.clockEnd.hour.23").assertIsSelected()
        rule.onNodeWithTag("bookingEditor.clockEnd.hour.24").assertDoesNotExist()
    }

    @Test fun timesTheRulebookRefusesCannotBeSaved() {
        val tapped = mutableListOf<String>()
        rule.setContent { BookLabourContent(clockReady(clock(saveEnabled = false)), BookLabourActions(onClockSave = { tapped += "save" })) }
        on("bookLabourFlow.saveBooking").assertIsNotEnabled()
        assertEquals(emptyList<String>(), tapped)
    }

    @Test fun theClockPageUnderEachCondition() {
        rule.showUnderEachCondition(content = { BookLabourContent(clockReady(clock(openField = TimeField.START)), BookLabourActions()) }) { condition ->
            on("bookLabourFlow.quick.full_day").assertUsable()
            on("bookLabourFlow.start").assertUsable()
            on("bookLabourFlow.end").assertUsable()
            on("bookLabourFlow.noBreakOnThisBooking").assertUsable()
            on("bookLabourFlow.saveBooking").assertUsable()
            on("bookLabourFlow.advancedEditor").assertUsable()
            rule.assertTextsNotCut("bookLabourFlow.clock")
            if (condition.dark) rule.textOf("booking.shortfall").assertStandsOutInDark()
        }
    }

    @Test fun aLongJobNumberOnTheClockPageUnderEachCondition() {
        val long = "C-2026-000123-EXT"
        val site = "Riverside Walk Apartments"
        rule.showUnderEachCondition(content = {
            BookLabourContent(clockReady(clock(jobNumber = long, siteName = site)), BookLabourActions())
        }) { _ ->
            rule.onNodeWithText(site, useUnmergedTree = true).assertExists()
            rule.assertTextsNotCut("bookLabourFlow.clock.job")
        }
    }

    @Test fun aLongJobNumberInTheJobListUnderEachCondition() {
        val long = "C-2026-000123-EXT"
        val site = "Riverside Walk Apartments"
        rule.showUnderEachCondition(content = {
            BookLabourContent(
                ready(step = BookLabourStep.Jobs(false), jobs = listOf(BookLabourJobUi("job-1", long, site, "Leeds")), jobsTotal = 1),
                BookLabourActions(),
            )
        }) { _ ->
            on("bookLabourFlow.job.job-1").assertUsable()
            rule.assertTextsNotCut("bookLabourFlow.job.job-1")
        }
    }

    @Test fun theBreakSwitchSaysOnOrOff() {
        rule.setContent { BookLabourContent(clockReady(clock()), BookLabourActions()) }
        on("bookLabourFlow.noBreakOnThisBooking").assertIsOff()
    }

    @Test fun theUnpaidBreakConfirmShowsTheRulebooksWords() {
        val tapped = mutableListOf<String>()
        rule.setContent { BreakWarningDialog("These hours cover the unpaid break.", onSave = { tapped += "save" }, onBack = { tapped += "back" }) }
        rule.onNodeWithText("Unpaid break").assertExists()
        rule.onNodeWithTag("bookLabourFlow.breakWarning.message").assertTextEquals("These hours cover the unpaid break.")
        rule.onNodeWithTag("bookLabourFlow.breakWarning.back").assertTextEquals("Go back").performClick()
        rule.onNodeWithTag("bookLabourFlow.breakWarning.save").assertTextEquals("Save anyway").performClick()
        assertEquals(listOf("back", "save"), tapped)
    }

    @Test fun theUnpaidBreakConfirmUnderEachCondition() {
        rule.showUnderEachCondition(content = { BreakWarningDialog("These hours cover the unpaid break.", onSave = {}, onBack = {}) }) { _ ->
            rule.onNodeWithTag("bookLabourFlow.breakWarning.save").assertUsable()
            rule.onNodeWithTag("bookLabourFlow.breakWarning.back").assertUsable()
            rule.assertTextsNotCut("bookLabourFlow.breakWarning")
        }
    }

    /** Known issue #1410. */
    @Test fun peopleThatWereNotReadAreNotEveryoneIsBooked() {
        val ui = ready(list = BookLabourList.EMPTY, people = emptyList()).copy(unread = NotRead.WAITING)
        rule.setContent { WithSignal(online = false) { BookLabourContent(ui, BookLabourActions()) } }
        rule.onNodeWithTag("bookLabourFlow.notRead").assertExists()
        rule.onNodeWithTag("bookLabourFlow.empty").assertDoesNotExist()
    }

    /** Known issue #1410. */
    @Test fun jobsThatWereNotReadAreNotNoLiveProjects() {
        val ui = ready(step = BookLabourStep.Jobs(smallWorks = false)).copy(jobsUnread = NotRead.WAITING)
        rule.setContent { WithSignal(online = false) { BookLabourContent(ui, BookLabourActions()) } }
        rule.onNodeWithTag("bookLabourFlow.jobs.notRead").assertExists()
        rule.onNodeWithTag("bookLabourFlow.noJobs").assertDoesNotExist()
    }

    @Test fun everyoneIsBooked() {
        rule.setContent { BookLabourContent(ready(list = BookLabourList.EMPTY, people = emptyList()), BookLabourActions()) }
        rule.onNodeWithText("Everyone is booked").assertExists()
        rule.onNodeWithText("No unbooked team members for this day.").assertExists()
    }

    @Test fun bookToOffersOtherOnlyWhenAllowed() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            BookLabourContent(
                ready(step = BookLabourStep.Destination, otherEnabled = false, otherNote = OtherNote.NOT_ALLOWED),
                BookLabourActions(onOther = { tapped += "other" }, onJobs = { tapped += "jobs$it" }),
            )
        }
        on("bookLabourFlow.other").assertIsNotEnabled()
        on("bookLabourFlow.otherNote").assertTextEquals("Other is only available when every selected person can be booked to office / WFH locations.")
        on("bookLabourFlow.small_works").assertIsEnabled().performClick()
        assertEquals(listOf("jobstrue"), tapped)
    }

    @Test fun theJobListShowsNoMatches() {
        rule.setContent { BookLabourContent(ready(step = BookLabourStep.Jobs(false), jobsTotal = 3), BookLabourActions()) }
        on("bookLabourFlow.projects").assertIsSelected()
        on("bookLabourFlow.noMatches").assertTextEquals("No matches")
        rule.onNodeWithText("ACTIVE PROJECTS · 0").assertExists()
    }

    @Test fun theSlotStepBooksANamedSlotOrOpensCustom() {
        val tapped = mutableListOf<String>()
        val place = BookLabourPlace("project", "C1 One Riverside Walk", JsonObject(emptyMap()), "projects")
        rule.setContent {
            BookLabourContent(
                ready(step = BookLabourStep.Slot(place, BookLabourStep.Jobs(false))),
                BookLabourActions(onSlot = { tapped += it }, onCustom = { tapped += "custom" }),
            )
        }
        on("bookLabourFlow.place").assertTextEquals("C1 One Riverside Walk")
        on("bookLabourFlow.row.AM.pickSlotManager").assertUsable().performClick()
        on("bookLabourFlow.custom").assertUsable().performClick()
        assertEquals(listOf("AM", "custom"), tapped)
    }

    @Test fun thePeopleStepUnderEachCondition() {
        rule.showUnderEachCondition(content = { BookLabourContent(ready(), BookLabourActions()) }) { condition ->
            on("bookLabourFlow.row.U-ANN").assertUsable()
            on("bookLabourFlow.row.U-BEA").assertUsable()
            on("bookLabourFlow.button").assertUsable()
            rule.assertTextsNotCut("bookLabourFlow.people")
            if (condition.dark) rule.textOf("bookLabourFlow.cover.U-BEA").assertStandsOutInDark()
        }
    }

    @Test fun theMultiSelectBarUnderEachCondition() {
        val blocked = listOf(WizardBlock("U-ANN", "Ann Ay", emptyList(), "Already booked that day"))
        rule.showUnderEachCondition(content = {
            BookLabourContent(ready(multiSelect = true, selected = 1, blocks = blocked, people = listOf(ann.copy(ticked = true), bea)), BookLabourActions())
        }) { _ ->
            rule.onNodeWithTag("bookLabourFlow.continue").assertUsable()
            rule.assertTextsNotCut("bookLabourFlow.continueBar")
        }
    }

    @Test fun theSlotStepUnderEachCondition() {
        val place = BookLabourPlace("office", "Office")
        rule.showUnderEachCondition(content = {
            BookLabourContent(ready(step = BookLabourStep.Slot(place, BookLabourStep.Other)), BookLabourActions())
        }) { condition ->
            on("bookLabourFlow.party").assertUsable()
            on("bookLabourFlow.row.FULL DAY.pickSlotManager").assertUsable()
            on("bookLabourFlow.custom").assertUsable()
            rule.assertTextsNotCut("bookLabourFlow.slots")
            if (condition.dark) rule.textOf("bookLabourFlow.place").assertStandsOutInDark()
        }
    }

    @Test fun theBookToStepUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            BookLabourContent(ready(step = BookLabourStep.Destination, otherNote = OtherNote.NO_LOCATIONS, otherEnabled = false), BookLabourActions())
        }) { _ ->
            on("bookLabourFlow.other").assertUsable()
            on("bookLabourFlow.small_works").assertUsable()
            rule.assertTextsNotCut("bookLabourFlow.bookTo")
        }
    }

    // MARK: - Book yourself in (My Schedule; iOS `ManagerSelfBookingLocationPickerSheet`)

    private val searchWords = "Search office, project, small works..."

    private fun selfReady(managed: List<BookYourselfJobUi> = listOf(BookYourselfJobUi("job-1", "C1 One Riverside Walk", "Acme Homes", smallWorks = false))) =
        ready(step = BookLabourStep.Destination).copy(
            selfBooking = true,
            managedJobs = managed,
            ownJobsMessage = if (managed.isEmpty()) "No projects or small works assigned to you." else null,
            placeSearchPlaceholder = searchWords,
            projectsCountText = "4 active",
            smallWorksCountText = "2 active",
        )

    @Test fun bookYourselfListsPlacesMyJobsAndJobs() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            BookLabourContent(
                selfReady(),
                BookLabourActions(onLocation = { tapped += it }, onManagedJob = { id, _ -> tapped += id }, onJobs = { tapped += "jobs$it" }),
                selfBooking = true,
            )
        }
        rule.onAllNodesWithText("Book yourself in").onFirst().assertExists()
        on("bookYourself.day").assertTextEquals("Wednesday 16 Dec")
        on("bookLabourFlow.row.0.pickOtherLocation").assertUsable().performClick()
        on("bookYourself.myJob.job-1").assertUsable().performClick()
        on("bookYourself.projects").assertUsable().performClick()
        on("bookYourself.smallWorks").assertUsable().performClick()
        rule.onNodeWithText("4 active").assertExists()
        rule.onNodeWithText("2 active").assertExists()
        // No Book labour figures or Book to tiles.
        rule.onNodeWithTag("bookLabourFlow.bookTo").assertDoesNotExist()
        rule.onNodeWithTag("bookLabourFlow.stat.unbooked").assertDoesNotExist()
        assertEquals(listOf("office", "job-1", "jobsfalse", "jobstrue"), tapped)
    }

    @Test fun bookYourselfWithNoJobsOfMyOwnSaysSo() {
        rule.setContent { BookLabourContent(selfReady(managed = emptyList()), BookLabourActions(), selfBooking = true) }
        on("bookYourself.noMyJobs").assertTextEquals("No projects or small works assigned to you.")
    }

    /** The page answers a moment after each letter: until then what was typed stays (as `lettersTypedBeforeTheListAnswersAreKept`). */
    @Test fun bookYourselfsSearchKeepsTheLettersTyped() {
        val heard = mutableListOf<String>()
        rule.setContent { BookLabourContent(selfReady(), BookLabourActions(onPlaceSearch = { heard += it }), selfBooking = true) }
        rule.onNodeWithText(searchWords, useUnmergedTree = true).assertExists()
        on("bookYourself.search").performTextInput("River")
        on("bookYourself.search").performTextInput("side")
        rule.waitForIdle()
        assertEquals("Riverside", heard.last())
        on("bookYourself.search").assertTextEquals("Riverside")
    }

    /** Nothing found: the box keeps its words, the three headings stay, and the rulebook's words stand under the middle one. */
    @Test fun bookYourselfWithNothingFoundKeepsItsHeadings() {
        val nothing = selfReady(managed = emptyList()).copy(locations = emptyList(), placeSearch = "zzz", projectsCountText = "0 active", smallWorksCountText = "0 active")
        rule.setContent { BookLabourContent(nothing, BookLabourActions(), selfBooking = true) }
        on("bookYourself.search").assertTextEquals("zzz")
        for (heading in listOf("Company locations", "My projects and small works", "Jobs")) rule.onNodeWithText(heading, ignoreCase = true).assertExists()
        rule.onNodeWithTag("bookLabourFlow.locations").assertDoesNotExist()
        on("bookYourself.noMyJobs").assertTextEquals("No projects or small works assigned to you.")
        on("bookYourself.jobs")
        rule.onAllNodesWithText("0 active", useUnmergedTree = true).assertCountEquals(2)
    }

    /** iOS `BookingTarget.subtitle`: "Custom location" under the company's own places only, never in Book labour. */
    @Test fun aPlaceOfTheCompanysOwnSaysCustomLocation() {
        val places = listOf(BookLabourLocation("office", "Office", "office", null), BookLabourLocation("custom:Yard", "Yard", "custom", "Yard"))
        var ui by mutableStateOf(selfReady().copy(locations = places))
        rule.setContent { BookLabourContent(ui, BookLabourActions(), selfBooking = ui.selfBooking) }
        on("bookLabourFlow.row.0.pickOtherLocation").assertTextEquals("Office")
        on("bookLabourFlow.row.1.pickOtherLocation").assertTextEquals("Yard", "Custom location")
        ui = ready(step = BookLabourStep.Other).copy(locations = places)
        on("bookLabourFlow.row.1.pickOtherLocation").assertTextEquals("Yard")
    }

    /** iOS `ManagerSelfBookingJobListView`: the client under the job, where Book labour has the place. */
    @Test fun bookYourselfsJobListNamesTheClient() {
        val job = BookLabourJobUi("job-1", "C1", "One Riverside Walk", locality = null, client = "Acme Homes")
        rule.setContent { BookLabourContent(ready(step = BookLabourStep.Jobs(false), jobs = listOf(job), jobsTotal = 1).copy(selfBooking = true), BookLabourActions(), selfBooking = true) }
        on("bookLabourFlow.job.job-1").assertTextEquals("C1", "One Riverside Walk", "Acme Homes")
    }

    /** iOS `ManagerSelfBookingJobListView`: each job on a card of its own, corners of 12; Book labour's list is one card. */
    @Test fun bookYourselfGivesEachJobACardOfItsOwn() {
        val tapped = mutableListOf<String>()
        var ui by mutableStateOf(selfJobs(ownJobs))
        rule.setContent { BookLabourContent(ui, BookLabourActions(onJob = { tapped += it }), selfBooking = ui.selfBooking) }
        for (job in ownJobs) {
            val row = on("bookLabourFlow.job.${job.id}").assertUsable()
            rule.assertCornerRadius("bookLabourFlow.jobCard.${job.id}", 12.dp)
            row.performClick()
        }
        assertEquals(listOf("job-1", "job-2"), tapped)
        ui = selfJobs(emptyList())
        rule.waitForIdle()
        on("bookLabourFlow.noMatches").assertTextEquals("No matches")
        ui = selfJobs(ownJobs).copy(selfBooking = false)
        rule.waitForIdle()
        on("bookLabourFlow.job.job-1").assertUsable()
        rule.onNodeWithTag("bookLabourFlow.jobCard.job-1").assertDoesNotExist()
    }

    @Test fun bookYourselfsJobsUnderEachCondition() {
        rule.showUnderEachCondition(content = { BookLabourContent(selfJobs(ownJobs), BookLabourActions(), selfBooking = true) }) { condition ->
            for (job in ownJobs) {
                on("bookLabourFlow.job.${job.id}").assertUsable()
                rule.assertTextsNotCut("bookLabourFlow.job.${job.id}")
            }
            if (condition.dark) rule.onNodeWithText("Mill Lane", useUnmergedTree = true).assertStandsOutInDark()
        }
    }

    private val ownJobs = listOf(BookLabourJobUi("job-1", "C1", "One Riverside Walk", "Leeds"), BookLabourJobUi("job-2", "C2", "Mill Lane", null))
    private fun selfJobs(jobs: List<BookLabourJobUi>) = ready(step = BookLabourStep.Jobs(false), jobs = jobs, jobsTotal = 2).copy(selfBooking = true)

    @Test fun bookYourselfUnderEachCondition() {
        rule.showUnderEachCondition(content = { BookLabourContent(selfReady(), BookLabourActions(), selfBooking = true) }) { condition ->
            val box = on("bookYourself.search").assertUsable().fetchSemanticsNode().size.height
            // The box grows with its words, over as many lines as they need.
            val words = rule.onNodeWithText(searchWords, useUnmergedTree = true).assertTextNotCut().fetchSemanticsNode().size.height
            assertTrue("$condition: words of $words in a box of $box", words <= box)
            on("bookYourself.myJob.job-1").assertUsable()
            on("bookYourself.projects").assertUsable()
            on("bookYourself.smallWorks").assertUsable()
            rule.assertTextsNotCut("bookYourself.jobs")
            if (condition.dark) {
                // The checks above scroll down to Small works, which takes the day line at the top off screen: scroll back to it.
                rule.onNodeWithTag("bookLabourFlow.page").performScrollToNode(hasTestTag("bookYourself.day"))
                rule.textOf("bookYourself.day").assertStandsOutInDark()
            }
        }
    }

    // MARK: - Book yourself in's hours page (iOS `ManagerSelfBookingEntryView`)

    private val fullDay = BookYourselfHoursUi(
        standardDay = "07:30" to "16:00",
        days = null,
        presets = listOf(BookYourselfPreset("FULL DAY", "07:30", "16:00"), BookYourselfPreset("AM", "07:30", "11:45"), BookYourselfPreset("PM", "11:45", "16:00")),
        slot = "FULL DAY",
        start = "07:30",
        end = "16:00",
        startMinutes = 450,
        endMinutes = 960,
        midnightFinish = false,
        openField = null,
        pieces = listOf(ScheduleHoursPiece(450, 960, overtime = false)),
        breakPiece = ScheduleHoursPiece(720, 750, overtime = false),
        breakdowns = emptyList(),
        rates = emptyList(),
        error = null,
    )

    private val customHours = fullDay.copy(
        slot = null,
        end = "18:00",
        endMinutes = 1080,
        pieces = listOf(ScheduleHoursPiece(450, 960, overtime = false), ScheduleHoursPiece(960, 1080, overtime = true)),
        breakdowns = listOf(Breakdown("Weds 16 Dec", listOf(
            BreakdownRow("normal", "Normal hours", listOf("07:30–16:00 less 30 mins break"), "8h"),
            BreakdownRow("overtime", "Overtime", listOf("16:00–18:00 · 2h × 1.5"), "3h"),
            BreakdownRow("total", "Total paid hours", emptyList(), "11h"),
        ))),
        rates = listOf(BookYourselfRate(1.0, "×1", false), BookYourselfRate(1.5, "×1.5 (organisation rate)", true), BookYourselfRate(2.0, "×2", false)),
    )

    private fun hoursPage(hours: BookYourselfHoursUi) = ready(
        step = BookLabourStep.Slot(BookLabourPlace("project", "C1 One Riverside Walk", JsonObject(emptyMap()), "projects"), BookLabourStep.Destination),
    ).copy(selfBooking = true, slots = emptyList(), hours = hours)

    @Test fun bookYourselfHasThePlaceTheSlotsAndTheTimesOnOnePage() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            BookLabourContent(
                hoursPage(fullDay),
                BookLabourActions(onHoursSlot = { tapped += it }, onHoursField = { tapped += it.name }, onHoursSave = { tapped += "save" }),
                selfBooking = true,
            )
        }
        on("bookLabourFlow.place").assertTextEquals("C1 One Riverside Walk")
        on("bookYourself.standardDay").assertTextEquals("Standard day set: 07:30–16:00")
        on("bookYourself.chosen").assertTextEquals("FULL DAY")
        on("managerSelfBookingEntry.FULL_DAY").assertIsSelected()
        on("managerSelfBookingEntry.AM").assertIsNotSelected()
        on("managerSelfBookingEntry.PM").assertUsable().performClick()
        on("managerSelfBookingEntry.startTime").assertUsable().performClick()
        on("managerSelfBookingEntry.endTime").assertUsable().performClick()
        // The rate and "How the hours add up" are custom hours' only.
        rule.onNodeWithTag("bookYourself.rate").assertDoesNotExist()
        rule.onNodeWithTag("booking.hoursBreakdownCard").assertDoesNotExist()
        // None of Book labour's slot step: no name card, no Select slot, no Custom button; one day is not named.
        rule.onNodeWithTag("bookLabourFlow.party").assertDoesNotExist()
        rule.onNodeWithTag("bookLabourFlow.slots").assertDoesNotExist()
        rule.onNodeWithTag("bookLabourFlow.custom").assertDoesNotExist()
        rule.onNodeWithTag("bookYourself.days").assertDoesNotExist()
        on("managerSelfBookingEntry.saveBooking").assertTextEquals("Save booking").assertUsable().performClick()
        assertEquals(listOf("PM", "START", "END", "save"), tapped)
    }

    @Test fun bookYourselfsWheelChangesTheTimeOnTheSamePage() {
        val ends = mutableListOf<Int>()
        rule.setContent { BookLabourContent(hoursPage(fullDay.copy(openField = TimeField.END)), BookLabourActions(onHoursEnd = { ends += it }), selfBooking = true) }
        on("bookingEditor.selfEnd.wheels").assertExists()
        rule.onNodeWithTag("bookingEditor.selfEnd.hour.17").performScrollTo().performClick()
        rule.onNodeWithTag("bookingEditor.selfEnd.hour.24").assertDoesNotExist()
        assertEquals(listOf(17 * 60), ends)
    }

    @Test fun bookYourselfsCustomHoursShowTheRateAndTheSum() {
        val rates = mutableListOf<Double>()
        rule.setContent {
            BookLabourContent(hoursPage(customHours.copy(error = "Choose an end time after the start time.")), BookLabourActions(onHoursRate = { rates += it }), selfBooking = true)
        }
        on("bookYourself.chosen").assertTextEquals("Custom hours")
        for (slot in listOf("FULL_DAY", "AM", "PM")) on("managerSelfBookingEntry.$slot").assertIsNotSelected()
        on("booking.hoursBreakdownCard").assertExists()
        on("bookingCreate.overtimeRate").assertTextEquals("×1.5 (organisation rate)").assertUsable().performClick()
        rule.onNodeWithTag("bookingCreate.overtimeRate.2.0").performClick()
        assertEquals(listOf(2.0), rates)
        on("bookYourself.error").assertTextEquals("Choose an end time after the start time.")
    }

    @Test fun bookYourselfAtAWeekendHasNoSlots() {
        rule.setContent {
            BookLabourContent(hoursPage(customHours.copy(presets = emptyList())).copy(weekendNotes = listOf("Saturday counts as 8 hours")), BookLabourActions(), selfBooking = true)
        }
        rule.onNodeWithTag("bookYourself.presets").assertDoesNotExist()
        on("bookLabourFlow.weekendNote").assertTextEquals("Saturday counts as 8 hours")
        on("managerSelfBookingEntry.saveBooking").assertUsable()
    }

    @Test fun bookYourselfNamesTheDaysWhenThereAreSeveral() {
        rule.setContent { BookLabourContent(hoursPage(fullDay.copy(days = "Tue 15 Dec, Wed 16 Dec")), BookLabourActions(), selfBooking = true) }
        on("bookYourself.days").assertTextEquals("Tue 15 Dec, Wed 16 Dec")
    }

    @Test fun bookYourselfsButtonsAreOffWhileItSaves() {
        rule.setContent { BookLabourContent(hoursPage(customHours).copy(saving = true), BookLabourActions(), selfBooking = true) }
        on("managerSelfBookingEntry.AM").assertIsNotEnabled()
        on("bookingCreate.overtimeRate").assertIsNotEnabled()
        on("managerSelfBookingEntry.saveBooking").assertIsNotEnabled()
    }

    @Test fun bookYourselfsHoursPageUnderEachCondition() {
        val hours = customHours.copy(slot = "PM", error = "Choose an end time after the start time.")
        rule.showUnderEachCondition(content = { BookLabourContent(hoursPage(hours), BookLabourActions(), selfBooking = true) }) { condition ->
            on("bookLabourFlow.place").assertTextNotCut()
            on("bookYourself.standardDay").assertTextNotCut()
            on("bookYourself.presets")
            rule.assertTextsNotCut("bookYourself.presets")
            for (slot in listOf("FULL_DAY", "AM", "PM")) on("managerSelfBookingEntry.$slot").assertUsable()
            on("managerSelfBookingEntry.startTime").assertUsable()
            on("managerSelfBookingEntry.endTime").assertUsable()
            rule.assertTextsNotCut("bookYourself.times")
            on("bookingCreate.overtimeRate").assertUsable()
            rule.assertTextsNotCut("bookYourself.rate")
            on("bookYourself.error").assertTextNotCut()
            if (condition.dark) rule.textOf("bookYourself.error").assertStandsOutInDark()
            on("managerSelfBookingEntry.saveBooking").assertUsable().assertTextNotCut()
            if (condition.dark) {
                on("bookYourself.standardDay")
                rule.textOf("bookYourself.standardDay").assertStandsOutInDark()
                on("managerSelfBookingEntry.AM")
                rule.textOf("managerSelfBookingEntry.AM").assertStandsOutInDark()
                // "PM" is the chosen one here: white on the blue fill, the same in both modes.
                rule.textOf("managerSelfBookingEntry.FULL_DAY").assertStandsOutInDark()
            }
        }
    }

    // MARK: - Another booking this day (iOS `MyScheduleView` `secondBookingDialog`, RULEBOOK 1.137.0 P370)

    private val second = SecondBookingAskUi(
        title = "Another booking this day",
        message = "You already have:\n• AM — C123 Station Rd\n• 07:00–09:00 · no break — Depot\n\nAdd: PM?",
        addLabel = "Add booking",
        cancelLabel = "Cancel",
    )

    @Test fun anotherBookingThisDayShowsTheRulebooksWordsAndItsTwoButtons() {
        val tapped = mutableListOf<String>()
        rule.setContent { SecondBookingDialog(second, onAdd = { tapped += "add" }, onCancel = { tapped += "cancel" }) }
        rule.onNodeWithText("Another booking this day").assertExists()
        rule.onNodeWithTag("managerScheduleContent.secondBookingMessage").assertTextEquals(second.message)
        rule.onNodeWithTag("managerScheduleContent.addBooking").assertTextEquals("Add booking").performClick()
        rule.onNodeWithTag("managerScheduleContent.cancel").assertTextEquals("Cancel").performClick()
        assertEquals(listOf("add", "cancel"), tapped)
    }

    @Test fun anotherBookingThisDayUnderEachCondition() {
        // As the save outcome alert's check (BookingSaveSheetsContentTest): a Material dialog in its own window.
        rule.showUnderEachCondition(content = { SecondBookingDialog(second, onAdd = {}, onCancel = {}) }) { _ ->
            rule.onNodeWithTag("managerScheduleContent.addBooking").assertUsable()
            rule.onNodeWithTag("managerScheduleContent.cancel").assertUsable()
            rule.assertTextsNotCut("managerScheduleContent.secondBooking")
        }
    }

    /** The list answers a moment after each letter: until then what was typed stays. */
    @Test fun lettersTypedBeforeTheListAnswersAreKept() {
        val heard = mutableListOf<String>()
        val job = BookLabourJobUi("job-1", "C1", "One Riverside Walk", "Acme Homes")
        rule.setContent { BookLabourContent(ready(step = BookLabourStep.Jobs(false), jobs = listOf(job), jobsTotal = 1), BookLabourActions(onSearch = { heard += it })) }
        on("bookLabourFlow.search").performTextInput("River")
        on("bookLabourFlow.search").performTextInput("side")
        rule.waitForIdle()
        assertEquals("Riverside", heard.last())
    }

    /** Projects to Small works before the list has answered: the other list starts with nothing typed, as the model's search. */
    @Test fun theOtherListStartsWithNothingTyped() {
        val job = BookLabourJobUi("job-1", "C1", "One Riverside Walk", "Acme Homes")
        var ui by mutableStateOf(ready(step = BookLabourStep.Jobs(false), jobs = listOf(job), jobsTotal = 1))
        rule.setContent { BookLabourContent(ui, BookLabourActions()) }
        on("bookLabourFlow.search").performTextInput("River")
        rule.onNodeWithText("River").assertExists()
        rule.runOnIdle { ui = ui.copy(step = BookLabourStep.Jobs(true)) }
        on("bookLabourFlow.search")
        rule.onNodeWithText("River").assertDoesNotExist()
    }

    /** Book yourself in's list opens with the first page's words in its box; the letters typed there before it answers are kept. */
    @Test fun bookYourselfsListOpensWithTheWordsTyped() {
        val heard = mutableListOf<String>()
        val job = BookLabourJobUi("job-1", "C1", "One Riverside Walk", null, "Acme Homes")
        rule.setContent { BookLabourContent(selfJobs(listOf(job)).copy(search = "River"), BookLabourActions(onSearch = { heard += it }), selfBooking = true) }
        rule.onNodeWithText("River").assertExists()
        on("bookLabourFlow.search").performTextReplacement("Rivers")
        on("bookLabourFlow.search").performTextReplacement("Riverside")
        rule.waitForIdle()
        assertEquals("Riverside", heard.last())
        rule.onNodeWithText("Riverside").assertExists()
    }
}
