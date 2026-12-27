package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.SiteMapJobDay
import us.projectplanner.android.data.SiteMapJobView
import us.projectplanner.android.data.SiteMapPage
import us.projectplanner.android.data.SiteMapPerson
import us.projectplanner.android.data.SiteMapUnplacedJob
import us.projectplanner.android.data.UNTITLED_SITE
import us.projectplanner.android.data.WeekBookings
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition

/** The site map (iOS `OrgSitesMapView`). No map pictures are asked for: the page is shown without a tile source. */
@RunWith(AndroidJUnit4::class)
class SiteMapContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val office = MapPoint(51.5074, -0.1278)
    private val placed = SiteMapJobView("p1", "projects", "P1", "High Street", "Acme", MapPoint(51.51, -0.12), 3)
    private val small = SiteMapJobView("s1", "smallWorks", "S1", "Mews", "", MapPoint(51.49, -0.16), 0)
    private val waiting = SiteMapUnplacedJob("u1", "projects", "P2", "Dock Road", "Dock Road", "No postcode in the address", lookupFailed = false, canSetPin = true)
    private val page = SiteMapPage(
        "2026-12-08", "Tue 8 Dec 2026", listOf(placed, small),
        unplaced = listOf(
            waiting,
            waiting.copy(id = "u2", kind = "smallWorks", siteName = "", jobNumber = "", address = "", reason = "No address", canSetPin = false),
            waiting.copy(id = "u3", siteName = "Quay", reason = "Couldn’t reach the postcode lookup — retry", lookupFailed = true),
        ),
        unplacedText = "2 jobs could not be placed on the map. 1 job is waiting for the postcode lookup — retry.",
        office = office,
        bookings = WeekBookings.Arrived,
    )
    private val day = SiteMapJobDay(
        "p1", "2026-12-08", "Mo Manager", "24", "2", "1.5", listOf("Al Away", "Unknown person"),
        listOf(SiteMapPerson("Ola Op", "Full standard day · 07:30–16:00")),
    )

    private var ui by mutableStateOf(SiteMapUi(PageState.Ready(page)))
    private val selections = mutableListOf<String?>()
    private val moves = mutableListOf<Int>()
    private val asked = mutableListOf<String>()
    private var retries = 0
    private var triedAgain = 0
    private val pins = mutableListOf<MapPoint>()
    private val actions = SiteMapActions(
        onShift = { moves += it },
        onCompleted = { ui = ui.copy(completed = it) },
        onSelect = { selections += it; ui = ui.copy(selected = it) },
        onRetryLookups = { retries++ },
        onAskPin = { asked += it.id; ui = ui.copy(pin = SiteMapPinDraft(it)) },
        onClosePin = { ui = ui.copy(pin = null) },
        onUsePin = { pins += it },
        onRetry = { triedAgain++ },
    )

    private fun show(state: SiteMapUi = ui) {
        ui = state
        rule.setContent { SiteMapContent(ui, actions) }
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("siteMap.page").performScrollToNode(hasTestTag(tag))

    @Test fun eachJobHasItsPinAndTheMapItsCredit() {
        show()
        rule.onNodeWithText("Site Map").assertIsDisplayed()
        scrollTo("siteMap.map.pin.p1")
        rule.onNodeWithContentDescription("P1 High Street, Project").assertIsDisplayed()
        rule.onNodeWithContentDescription("S1 Mews, Small Works").assertIsDisplayed()
        // Under each pin, as the iPhone's markers.
        rule.onNodeWithTag("siteMap.map.name.p1", useUnmergedTree = true).assertTextEquals("P1 High Street").assertIsDisplayed()
        rule.onNodeWithTag("siteMap.map.name.s1", useUnmergedTree = true).assertTextEquals("S1 Mews").assertIsDisplayed()
        rule.onNodeWithTag("siteMap.map.credit").assertExists()
        rule.onNodeWithText("© OpenStreetMap contributors", useUnmergedTree = true).assertExists()
        scrollTo("siteMap.hint")
        rule.onNodeWithText("Tap a pin to view job info").assertIsDisplayed()
    }

    /** Previous or Next with no answer from the rulebook: the day and its figures stay, and a short message says so (#1031). */
    @Test fun aMoveTheRulesDidNotAnswerSaysSo() {
        val seen = mutableListOf<Long>()
        var notice by mutableStateOf<BookingEditRouting.Notice?>(null)
        ui = ui.copy(selected = "p1", jobDay = PageState.Ready(day))
        rule.setContent { SiteMapContent(ui, actions, notice) { id -> seen += id; notice = null } }
        rule.onNodeWithText("Couldn't load the rules — try again").assertDoesNotExist()
        rule.runOnIdle { notice = BookingEditRouting.Notice(7, BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE)) }
        rule.waitUntil { rule.onAllNodesWithText("Couldn't load the rules — try again").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        scrollTo("siteMap.card")
        rule.onNodeWithTag("siteMap.day").assertTextEquals("Tue 8 Dec 2026")
        rule.waitUntil(15_000) { seen.isNotEmpty() }
        assertEquals("shown once", listOf(7L), seen)
    }

    @Test fun tappingAPinShowsItsCard() {
        show(ui.copy(jobDay = PageState.Ready(day)))
        scrollTo("siteMap.map.pin.p1")
        rule.onNodeWithTag("siteMap.map.pin.p1").performClick()
        assertEquals("p1", selections.last())
        scrollTo("siteMap.card")
        rule.onNodeWithTag("siteMap.card.name").assertTextEquals("High Street")
        rule.onNodeWithText("Acme").assertExists()
        rule.onNodeWithText("Mo Manager").assertExists()
        rule.onNodeWithText("3").assertExists()
        rule.onNodeWithText("24h").assertExists()
        rule.onNodeWithText("2h × 1.5").assertExists()
        rule.onNodeWithTag("siteMap.card.leave").assertTextEquals("On annual leave: Al Away, Unknown person")
        rule.onNodeWithTag("siteMap.day").assertTextEquals("Tue 8 Dec 2026")
        rule.onNodeWithText("Ola Op").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Full standard day · 07:30–16:00").assertExists()
        rule.onNodeWithTag("siteMap.previous").performScrollTo().performClick()
        rule.onNodeWithTag("siteMap.next").performScrollTo().performClick()
        assertEquals(listOf(-1, 1), moves)
    }

    /** Two jobs at one postcode: their pins are exactly on top of each other, so only the last drawn can be tapped. */
    @Test fun twoJobsAtOnePlaceAreEachOpenedFromTheList() {
        val under = placed.copy(id = "p9", jobNumber = "P9", siteName = "High Street flat")
        val waitingForItsPostcode = placed.copy(id = "p8", siteName = "Not placed yet", point = null)
        show(ui.copy(page = PageState.Ready(page.copy(jobs = listOf(under, placed, waitingForItsPostcode, small)))))
        scrollTo("siteMap.map")
        assertEquals(rule.onNodeWithTag("siteMap.map.pin.p1").getUnclippedBoundsInRoot(), rule.onNodeWithTag("siteMap.map.pin.p9").getUnclippedBoundsInRoot())
        // The name of the pin on top: two names are never written over each other.
        rule.onNodeWithTag("siteMap.map.name.p1", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("siteMap.map.name.p9", useUnmergedTree = true).assertIsNotDisplayed()
        rule.onNodeWithTag("siteMap.map.pin.p9").performClick()
        assertEquals("a tap reaches the pin on top only", "p1", selections.last())
        rule.runOnIdle { ui = ui.copy(selected = null) }

        // Only the jobs that have a pin.
        scrollTo("siteMap.job.s1")
        rule.onNodeWithTag("siteMap.job.p8").assertDoesNotExist()
        rule.onNodeWithTag("siteMap.job.s1").assertTextEquals("Mews", "S1 · Small Works").assertIsNotSelected()
        scrollTo("siteMap.job.p9")
        rule.onNodeWithTag("siteMap.job.p9").assertTextEquals("High Street flat", "P9 · Project").performClick()
        assertEquals("p9", selections.last())
        scrollTo("siteMap.card")
        rule.onNodeWithTag("siteMap.card.name").assertTextEquals("High Street flat")
        scrollTo("siteMap.job.p1")
        rule.onNodeWithTag("siteMap.job.p9").assertIsSelected()
        rule.onNodeWithTag("siteMap.job.p1").assertIsNotSelected().performClick()
        scrollTo("siteMap.card")
        rule.onNodeWithTag("siteMap.card.name").assertTextEquals("High Street")
    }

    /** From far down a long list the page goes back to the map, with the job's card open under it. */
    @Test fun aJobOpenedFromTheListIsBroughtIntoView() {
        val jobs = (1..30).map { placed.copy(id = "j$it", siteName = "Job $it") }
        ui = SiteMapUi(PageState.Ready(page.copy(jobs = jobs)))
        rule.setContent { OnPhone(PhoneCondition.SmallScreen) { SiteMapContent(ui, actions) } }
        for ((id, offline) in listOf("30" to false, "29" to true)) {
            rule.runOnIdle { ui = SiteMapUi(PageState.Ready(page.copy(jobs = jobs), offline)) }
            scrollTo("siteMap.job.j$id")
            rule.onNodeWithTag("siteMap.map").assertDoesNotExist()
            rule.onNodeWithTag("siteMap.job.j$id").performClick()
            // The map itself, from its top: not a row before it or after it.
            val (top, map) = listOf("siteMap.page", "siteMap.map").map { rule.onNodeWithTag(it).assertIsDisplayed().getUnclippedBoundsInRoot().top.value }
            assertEquals("offline $offline", top, map, 1f)
            rule.onNodeWithTag("siteMap.card.name").assertIsDisplayed().assertTextEquals("Job $id")
        }
    }

    /** TalkBack goes to the card a row opened higher up, each time: another job, and the same one again. Not from a pin. */
    @Test fun aRowMovesTheFocusToItsCard() {
        show()
        scrollTo("siteMap.map.pin.p1")
        rule.onNodeWithTag("siteMap.map.pin.p1").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        scrollTo("siteMap.card")
        rule.onNodeWithTag("siteMap.card.name").assertIsNotFocused()
        for ((id, name) in listOf("s1" to "Mews", "p1" to "High Street", "p1" to "High Street")) {
            scrollTo("siteMap.job.$id")
            val before = rule.onAllNodesWithTag("siteMap.card.name").fetchSemanticsNodes().singleOrNull()?.id
            rule.onNodeWithTag("siteMap.job.$id").performClick()
            rule.mainClock.advanceTimeBy(1_000)
            rule.onNodeWithTag("siteMap.card.name").assertTextEquals(name).assertIsFocused().assertIsDisplayed()
            assertNotEquals("a new name each time, so the focus moves", before, rule.onNodeWithTag("siteMap.card.name").fetchSemanticsNode().id)
        }
    }

    /** A swipe just after a row was tapped: the page is the person's to move, and the focus never pulls it back. */
    @Test fun theFocusNeverPullsThePageBack() {
        val jobs = (1..30).map { placed.copy(id = "j$it", siteName = "Job $it") }
        ui = SiteMapUi(PageState.Ready(page.copy(jobs = jobs)))
        rule.setContent { OnPhone(PhoneCondition.SmallScreen) { SiteMapContent(ui, actions) } }
        fun openThen(id: String, swipe: TouchInjectionScope.() -> Unit) {
            scrollTo("siteMap.job.$id")
            rule.onNodeWithTag("siteMap.job.$id").performClick()
            rule.waitForIdle()
            rule.onNodeWithTag("siteMap.card.name").assertIsDisplayed()
            rule.onNodeWithTag("siteMap.page").performTouchInput(swipe)
        }
        // Still moving when the wait is over.
        openThen("j30") {
            down(bottomCenter - Offset(0f, 40f))
            moveBy(Offset(0f, -120f))
        }
        val top = rule.onNodeWithTag("siteMap.card.name").getUnclippedBoundsInRoot().top
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithTag("siteMap.card.name").assertIsNotFocused()
        assertEquals(top, rule.onNodeWithTag("siteMap.card.name").getUnclippedBoundsInRoot().top)
        rule.onNodeWithTag("siteMap.page").performTouchInput { up() }

        // At rest again, with the card's name above the top of the page.
        openThen("j29") {
            down(bottomCenter - Offset(0f, 40f))
            moveBy(Offset(0f, -0.65f * height))
            moveBy(Offset.Zero, delayMillis = 100)
            up()
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithTag("siteMap.card.name").assertIsNotDisplayed().assertIsNotFocused()
    }

    /** The word a job with no name is put in order by is the word its row shows. */
    @Test fun aJobWithNoNameReadsAsItIsSorted() {
        show(ui.copy(page = PageState.Ready(page.copy(jobs = listOf(small.copy(siteName = ""))))))
        scrollTo("siteMap.job.s1")
        rule.onNodeWithTag("siteMap.job.s1").assertTextEquals(UNTITLED_SITE, "S1 · Small Works")
    }

    /** The rulebook keeps each job once. Should a row ever come twice all the same, the page shows both and does not stop. */
    @Test fun oneJobTwiceDoesNotStopTheApp() {
        show(ui.copy(page = PageState.Ready(page.copy(jobs = listOf(placed, placed.copy(), small)))))
        scrollTo("siteMap.job.s1")
        val rows = rule.onAllNodesWithTag("siteMap.job.p1")
        rows.assertCountEquals(2)
        rows[1].performClick()
        assertEquals("p1", selections.last())
        scrollTo("siteMap.card")
        rule.onNodeWithTag("siteMap.card.name").assertTextEquals("High Street")
    }

    @Test fun noListWithoutAJobOnTheMap() {
        show(ui.copy(page = PageState.Ready(page.copy(jobs = listOf(placed.copy(point = null)), locating = true), offline = true)))
        scrollTo("siteMap.hint")
        rule.onNodeWithTag("siteMap.jobs").assertDoesNotExist()
    }

    /** The day's bookings are not on the phone yet, so nothing is counted. */
    @Test fun noFigureIsShownUntilTheDaysBookingsAreHere() {
        val nobody = small.copy(peopleOnSite = 0)
        val empty = day.copy(jobId = "s1", hours = "0", overtimeHours = "0", overtimeRate = null, people = emptyList())
        show(ui.copy(page = PageState.Ready(page.copy(jobs = listOf(nobody), bookings = WeekBookings.Loading)), selected = "s1", jobDay = PageState.Ready(empty)))
        scrollTo("siteMap.card")
        rule.onAllNodesWithText("…").assertCountEquals(4)
        rule.onNodeWithTag("siteMap.card.noBookings").assertDoesNotExist()

        rule.runOnIdle { ui = ui.copy(page = PageState.Ready(page.copy(jobs = listOf(nobody), bookings = WeekBookings.RulesUnavailable))) }
        rule.onAllNodesWithText("…").assertCountEquals(4)
        rule.onNodeWithTag("siteMap.card.mayBeMissing").assertDoesNotExist()
        rule.onNodeWithTag("siteMap.card.rulesUnavailable").performScrollTo().assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("siteMap.card.rulesUnavailable.retry").performScrollTo().performClick()
        assertEquals(1, triedAgain)

        for (here in listOf(WeekBookings.Arrived, WeekBookings.MayBeMissing)) {
            rule.runOnIdle { ui = ui.copy(page = PageState.Ready(page.copy(jobs = listOf(nobody), bookings = here))) }
            rule.onAllNodesWithText("…").assertCountEquals(0)
            rule.onNodeWithTag("siteMap.card.noBookings").performScrollTo().assertIsDisplayed()
        }
    }

    /** The day's bookings are here, but Daily Overview has not worked the card's figures out from them yet. */
    @Test fun figuresFromTheRowsBeforeAreNotShown() {
        val before = day.copy(jobId = "s1", hours = "0", overtimeHours = "0", overtimeRate = null, people = emptyList(), bookings = WeekBookings.Loading)
        show(ui.copy(selected = "s1", jobDay = PageState.Ready(before)))
        scrollTo("siteMap.card")
        rule.onAllNodesWithText("…").assertCountEquals(3)
        rule.onNodeWithTag("siteMap.card.noBookings").assertDoesNotExist()
        rule.runOnIdle { ui = ui.copy(jobDay = PageState.Ready(before.copy(hours = "8", bookings = WeekBookings.Arrived))) }
        rule.onAllNodesWithText("…").assertCountEquals(0)
        rule.onNodeWithText("8h").assertExists()
    }

    /** Offline, or no answer in time: what the phone has, and that it may not be everything. */
    @Test fun aCountThatMayNotBeCompleteSaysSo() {
        show(ui.copy(selected = "p1", jobDay = PageState.Ready(day.copy(bookings = WeekBookings.Loading))))
        scrollTo("siteMap.card")
        rule.onNodeWithTag("siteMap.card.mayBeMissing").assertDoesNotExist()
        rule.runOnIdle { ui = ui.copy(page = PageState.Ready(page.copy(bookings = WeekBookings.MayBeMissing), offline = true)) }
        rule.onNodeWithText("24h").assertExists()
        rule.onNodeWithTag("siteMap.card.mayBeMissing").performScrollTo()
            .assertTextEquals("This day's bookings could not all be loaded, so some may be missing. Check your connection and try again.")
        rule.onNodeWithTag("siteMap.card.mayBeMissing.retry").performScrollTo().performClick()
        assertEquals(1, triedAgain)
    }

    /** The figures of another job, or of the day before a move, are never shown as this one's. */
    @Test fun figuresOfAnotherDayAreNotShown() {
        show(ui.copy(selected = "s1", jobDay = PageState.Ready(day)))
        scrollTo("siteMap.card")
        rule.onNodeWithText("24h").assertDoesNotExist()
        rule.onNodeWithTag("siteMap.card.noBookings").assertDoesNotExist()
        rule.onNodeWithText("N/A").assertExists()
        rule.runOnIdle { ui = ui.copy(jobDay = PageState.Ready(day.copy(jobId = "s1", people = emptyList(), onLeave = emptyList(), overtimeRate = null, overtimeHours = "0"))) }
        rule.onNodeWithText("0h").assertExists()
        rule.onNodeWithTag("siteMap.card.noBookings").performScrollTo().assertTextEquals("No bookings for this day.")
    }

    @Test fun aJobThatLeavesTheMapTakesItsCardWithIt() {
        show(ui.copy(selected = "p1"))
        rule.runOnIdle { ui = ui.copy(page = PageState.Ready(page.copy(jobs = listOf(small)))) }
        rule.waitForIdle()
        assertEquals(listOf<String?>(null), selections)
        rule.onNodeWithTag("siteMap.card").assertDoesNotExist()
    }

    @Test fun completedJobsAreOffUntilAskedFor() {
        show()
        rule.onNodeWithTag("siteMap.completed").assertIsOff().performClick()
        assertEquals(true, ui.completed)
    }

    @Test fun theJobsThatCouldNotBePlaced() {
        show()
        rule.onNodeWithTag("siteMap.unplacedText", useUnmergedTree = true).assertTextEquals(page.unplacedText!!)
        rule.onNodeWithTag("siteMap.seeWhich").performClick()
        rule.onNodeWithTag("siteMap.unplaced.u1.detail").assertTextEquals("P2 · Project · Dock Road · No postcode in the address")
        rule.onNodeWithTag("siteMap.unplaced.u2.detail").assertTextEquals("— · Small works · No address · No address")
        rule.onNodeWithTag("siteMap.unplaced.u2.askAdmin").assertTextEquals("Ask an admin to set the pin")
        rule.onNodeWithTag("siteMap.unplaced.u2.setPin").assertDoesNotExist()
        rule.onNodeWithTag("siteMap.unplaced.u3.retry").performScrollTo().performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("siteMap.unplaced.u1.setPin").performScrollTo().performClick()
        assertEquals(listOf("u1"), asked)
        rule.onNodeWithTag("pinPicker").assertExists()
        rule.runOnIdle { ui = ui.copy(pin = SiteMapPinDraft(waiting, error = SiteMapPinError.NotUsable)) }
        rule.onNodeWithTag("pinPicker.message").assertTextEquals("That pin could not be used. Try again.")
        rule.onNodeWithTag("pinPicker.cancel").performClick()
        assertEquals(null, ui.pin)
        // A pin refused once its page had closed says which job it was for.
        rule.runOnIdle { ui = ui.copy(pinNotSaved = SiteMapPinNotSaved(waiting, SiteMapPinError.Message("This was deleted on another device."))) }
        rule.onNodeWithTag("siteMap.pinNotSaved.title").assertTextEquals(waiting.siteName)
        rule.onNodeWithTag("siteMap.pinNotSaved").assertTextEquals("This was deleted on another device.")
    }

    /**
     * Known issue #1541: Android ended the app over one job's dropped pin; "Set pin" on the next job starts with none. The activity
     * is made again for real: the map is a dialog, and what a dialog keeps is not in Compose's own restoration tester.
     */
    @Test fun aPinDroppedForOneJobIsNotTheNextJobsAfterAndroidEndedTheApp() {
        var pin by mutableStateOf<SiteMapPinDraft?>(SiteMapPinDraft(waiting))
        // The very same content both times, or Compose would not know it again.
        val page: @Composable () -> Unit = { SiteMapContent(ui.copy(pin = pin), actions) }
        rule.activityRule.scenario.onActivity { it.setContent(content = page) }
        rule.waitForIdle()
        rule.onNodeWithTag("pinPicker.use").assertIsNotEnabled()
        rule.onNodeWithTag("pinPicker.map").performTouchInput { click(center) }
        // The map waits a moment to tell a tap from a double tap.
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithTag("pinPicker.use").assertIsEnabled()
        // The page keeps what it kept; the view model's open job is gone.
        rule.activityRule.scenario.recreate()
        pin = null
        rule.activityRule.scenario.onActivity { it.setContent(content = page) }
        rule.waitForIdle()
        rule.onNodeWithTag("pinPicker.map").assertDoesNotExist()
        rule.runOnIdle { pin = SiteMapPinDraft(waiting.copy(id = "u3", siteName = "Quay")) }
        rule.onNodeWithTag("pinPicker.map.pin.site").assertDoesNotExist()
        rule.onNodeWithTag("pinPicker.use").assertIsNotEnabled()
    }

    @Test fun everyJobPlacedHasNoLineAboutIt() {
        show(ui.copy(page = PageState.Ready(page.copy(unplaced = emptyList(), unplacedText = null))))
        rule.onNodeWithTag("siteMap.seeWhich").assertDoesNotExist()
    }

    @Test fun noJobs() {
        show(ui.copy(page = PageState.Ready(page.copy(jobs = emptyList(), unplaced = emptyList(), unplacedText = null))))
        scrollTo("siteMap.empty")
        rule.onNodeWithTag("siteMap.empty").assertIsDisplayed()
        // A finished job booked that day may still come with the day's bookings.
        rule.runOnIdle { ui = ui.copy(page = PageState.Ready(page.copy(jobs = emptyList(), unplaced = emptyList(), unplacedText = null, bookings = WeekBookings.Loading))) }
        rule.onNodeWithTag("siteMap.empty").assertDoesNotExist()
        rule.onNodeWithTag("siteMap.jobs.loading").assertExists()
        // The rules had no answer for the day's bookings: not "No jobs to show" either.
        rule.runOnIdle { ui = ui.copy(page = PageState.Ready(page.copy(jobs = emptyList(), unplaced = emptyList(), unplacedText = null, bookings = WeekBookings.RulesUnavailable))) }
        rule.onNodeWithTag("siteMap.empty").assertDoesNotExist()
        rule.onNodeWithTag("siteMap.jobs.rulesUnavailable").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("siteMap.jobs.rulesUnavailable.retry").performScrollTo().performClick()
        assertEquals(1, triedAgain)
    }

    /** Known issue #1678: jobs nobody had read were "No jobs to show". The map still shows. */
    @Test fun jobsThatWereNotReadAreNotNone() {
        show(ui.copy(page = PageState.Ready(page.copy(jobs = emptyList(), unplaced = emptyList(), unplacedText = null), unread = NotRead.FAILED)))
        rule.onNodeWithTag("siteMap.map").assertExists()
        scrollTo("siteMap.jobs.notRead")
        rule.onNodeWithTag("siteMap.empty").assertDoesNotExist()
    }

    @Test fun loadingIsNeverEmpty() {
        show(SiteMapUi(PageState.Loading))
        rule.onNodeWithTag("siteMap.loading").assertIsDisplayed()
        rule.onNodeWithTag("siteMap.empty").assertDoesNotExist()
    }

    @Test fun noRulesSaysSo() {
        show(SiteMapUi(PageState.RulesUnavailable))
        rule.onNodeWithTag("siteMap.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("siteMap.map").assertDoesNotExist()
        rule.onNodeWithTag("siteMap.rulesUnavailable.retry").performClick()
        assertEquals(1, triedAgain)
    }

    @Test fun theMapUnderEachCondition() {
        val mayBeMissing = page.copy(bookings = WeekBookings.MayBeMissing)
        rule.showUnderEachCondition(content = { SiteMapContent(SiteMapUi(PageState.Ready(mayBeMissing), selected = "p1", jobDay = PageState.Ready(day))) }) { condition ->
            rule.onNodeWithTag("siteMap.completed").assertUsable()
            scrollTo("siteMap.map")
            rule.onNodeWithTag("siteMap.map.zoomIn").assertUsable()
            scrollTo("siteMap.card")
            rule.onNodeWithTag("siteMap.card.name").assertUsable().assertTextNotCut()
            if (condition.dark) rule.onNodeWithTag("siteMap.card.name").assertStandsOutInDark()
            listOf("onSite", "hours", "overtime", "onLeave").forEach { rule.onNodeWithTag("siteMap.tile.$it").assertUsable() }
            rule.onNodeWithText("Overtime", useUnmergedTree = true).assertTextNotCut()
            rule.onNodeWithTag("siteMap.card.mayBeMissing").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("siteMap.card.mayBeMissing.retry").assertUsable()
            rule.onNodeWithTag("siteMap.previous").assertUsable()
            rule.onNodeWithTag("siteMap.next").assertUsable()
            scrollTo("siteMap.job.s1")
            rule.onNodeWithTag("siteMap.job.s1").assertUsable()
            rule.assertTextsNotCut("siteMap.job.s1")
            if (condition.dark) rule.onNodeWithText("Mews").assertStandsOutInDark()
        }
    }

    /** A long name keeps its room beside "Small Works", or has the whole width above it. */
    @Test fun aLongNameUnderEachCondition() {
        val long = small.copy(siteName = "Knightsbridge Apartments refurbishment, second floor")
        rule.showUnderEachCondition(content = {
            SiteMapContent(SiteMapUi(PageState.Ready(page.copy(jobs = listOf(long))), selected = "s1", jobDay = PageState.Loading))
        }) { condition ->
            scrollTo("siteMap.card")
            rule.onNodeWithTag("siteMap.card.name").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("siteMap.card.kind").assertUsable().assertTextNotCut()
            val card = rule.onNodeWithTag("siteMap.card").getUnclippedBoundsInRoot()
            val name = rule.onNodeWithTag("siteMap.card.name").getUnclippedBoundsInRoot()
            val kind = rule.onNodeWithTag("siteMap.card.kind").getUnclippedBoundsInRoot()
            assertTrue("the name has ${name.width} of ${card.width}", name.width > card.width * 0.35f)
            val beside = name.right <= kind.left
            assertTrue("$name and $kind overlap", beside || name.bottom <= kind.top)
            if (condition.fontScale == 1f) assertTrue("beside each other, as the iPhone", beside)
            if (condition.fontScale == 2f && condition.small) assertTrue("one above the other", !beside)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun theUnplacedListUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            Surface(color = BottomSheetDefaults.ContainerColor) { UnplacedList(page.unplaced, SiteMapActions(), onClose = {}) }
        }) {
            rule.onNodeWithTag("siteMap.unplaced.done").assertUsable()
            rule.onNodeWithTag("siteMap.unplaced.u1.detail").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("siteMap.unplaced.u1.setPin").assertUsable()
            rule.onNodeWithTag("siteMap.unplaced.u2.askAdmin").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("siteMap.unplaced.u3.retry").assertUsable()
        }
    }
}
