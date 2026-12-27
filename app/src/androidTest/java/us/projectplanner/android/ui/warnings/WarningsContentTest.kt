package us.projectplanner.android.ui.warnings

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import us.projectplanner.android.data.WarningsNotChecked
import us.projectplanner.android.data.WarningsScanDays
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import us.projectplanner.android.data.LeavePageTarget
import us.projectplanner.android.data.WarningLinks
import us.projectplanner.android.rulebook.WarningsLoadingCopy
import us.projectplanner.android.rulebook.WarningsWaitNote
import us.projectplanner.android.rulebook.ClashLane
import us.projectplanner.android.rulebook.ClashRegion
import us.projectplanner.android.rulebook.ClashTimeline
import us.projectplanner.android.rulebook.WarningActionLabels
import us.projectplanner.android.ui.booking.BookingEditRouting
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ClashBooking
import us.projectplanner.android.data.CardPerson
import us.projectplanner.android.data.CardWords
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.ClashOverlap
import us.projectplanner.android.data.NoticeCard
import us.projectplanner.android.data.NoticeCards
import us.projectplanner.android.data.NoticeDismiss
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.WarningsWords
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.WarningDismissCopy
import us.projectplanner.android.rulebook.WarningSeverityCounts
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertBeside
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsMatchIosLimit
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.showAtNormalTextOn
import us.projectplanner.android.ui.offline.assertSaysLastUpdatedOffline
import us.projectplanner.android.ui.showUnderEachCondition

@RunWith(AndroidJUnit4::class)
class WarningsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    // The rulebook's own card (`operativeClashCards`, node, packed 1.161.0; `clash-cards-canned.json`).
    private val clash = ClashCard(
        "b1|b2", "operative", "2026-12-08", "Ollie Op",
        listOf(ClashBooking("b1", "C1", "One", "All day", "8.5h clashing"), ClashBooking("b2", "C2", "Two", "All day", "8.5h clashing")),
        severity = "high", title = "Operative booking clash",
        sentence = listOf(CardWords("Ollie Op", true), CardWords(" is booked in two places on Tue 8 Dec.", false)),
        dayText = "Tue 8 Dec", overlap = ClashOverlap("8.5h overlap", "07:30–16:00", null),
        note = "Approve if it's intentional and it'll be noted on the weekly report.",
        dismiss = NoticeDismiss.Ask(JsonObject(emptyMap()), listOf("b1|b2"), "Operative booking clash", "Ollie Op on Tue 8 Dec 2026: Operative booking clash. C1 (One) · C2 (Two). 8.5h overlap."),
    )
    private val threeAtOnce = ClashCard(
        "b3|b4", "operative", "2026-12-09", "Ollie Op",
        listOf(
            ClashBooking("b3", "C1", "One", "07:30–12:00", "2h clashing"), ClashBooking("b4", "C2", "Two", "10:00–16:00", "4h clashing"),
            ClashBooking("b5", "C1", "One", "11:00–14:00", "3h clashing"),
        ),
        severity = "high", title = "Operative booking clash",
        sentence = listOf(CardWords("Ollie Op", true), CardWords(" is booked in three places on Wed 9 Dec.", false)),
        dayText = "Wed 9 Dec", overlap = ClashOverlap("4h overlap", "10:00–14:00", "up to 3 at once"),
        note = clash.note, dismiss = ask("b3|b4", "b3|b5", "b4|b5"),
    )
    /** `managerClashCards`: a manager's office morning and an all-day job (no job number on the office). */
    private val managerClash = ClashCard(
        "mgr-clash-mia-2026-12-10-0", "manager", "2026-12-10", "Mia Manager",
        listOf(ClashBooking("m1", null, "Office", "07:30–12:00", "4.5h clashing"), ClashBooking("b10", "C1", "One", "All day", "4.5h clashing")),
        ownKey = "mgr-clash-mia-2026-12-10-0", severity = "medium", title = "Manager booking clash",
        sentence = listOf(CardWords("Mia Manager", true), CardWords(" is booked in two places on Thu 10 Dec.", false)),
        dayText = "Thu 10 Dec", overlap = ClashOverlap("4.5h overlap", "07:30–12:00", null),
        note = clash.note, dismiss = ask("mgr-clash-mia-2026-12-10-0"),
    )
    private val old = ClashCard("old", "operative", "2026-12-01", "Mia Manager", emptyList())

    private val sorts = mutableListOf<String>()
    private val approved = mutableListOf<String>()
    private val unapproved = mutableListOf<String>()
    private val openedDays = mutableListOf<String>()
    private val dismissed = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val deleted = mutableListOf<String>()
    private val actions = WarningsContentActions(
        onApprove = { approved += it },
        onUnapprove = { unapproved += it },
        open = WarningsOpen(
            day = { openedDays += it },
            bookLabour = { day, people -> opened += "book $day $people" },
            annualLeave = { opened += "leave ${it.personId}" },
            operative = { opened += "operative $it" },
        ),
        onDismiss = { dismissed += it },
        onDeleteBooking = { key, id -> deleted += "$key $id" },
    )
    private fun show(ui: WarningsUi, message: WarningsMessage? = null, waiting: WarningsWaiting = WarningsWaiting(loadingWords)) =
        rule.setContent { WarningsContent(ui, onClose = {}, onSort = { sorts += it }, actions = actions, message = message, waiting = waiting) }

    /** `WARNINGS_LOADING_COPY` and `warningsWaitNote`'s notes, as `WarningsWaitRulesTest` has them from the real rulebook. */
    private val loadingWords = WarningsLoadingCopy("Loading warnings…", "Scanning for warnings…", "Warnings appear once bookings, people, annual leave and settings have loaded.")
    private val stillLoading = WarningsWaitNote("weakSignal", "Weak signal — still loading. Warnings appear when the connection catches up.")
    private val showingSaved = WarningsWaitNote("weakSignal", "Weak signal — showing saved warnings.")

    // The rulebook's own words for Sam's qualification (`qualificationExpiryRows`, run with node).
    private val qualification = NoticeRow("qual-op1-cscs", NoticeRow.QUALIFICATION, "2026-12-05", "Qualification expired", "Sam Hill's CSCS expired 3 days ago")
    private val offline = ActionGate.Disabled("Connect to the internet to change this")

    /** Known issue #970, as iOS: without a connection the page says when its rows are from, complete or not. */
    @Test fun offlineSaysWhenTheRowsAreFrom() = rule.assertSaysLastUpdatedOffline("warnings.lastUpdated") {
        WarningsContent(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false), onClose = {}, onSort = {}, actions = actions)
    }

    @Test fun aClashCardOpensDailyOverviewOnItsDay() {
        // iOS `BookingClashWarningCard.footer` "Open daily overview" (`warning.occurrenceDate`).
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, cards = cards()))
        rule.onNodeWithTag("warnings.clash.b1|b2.openDailyOverview").performScrollTo().assertTextEquals("Open daily overview").performClick()
        assertEquals(listOf("2026-12-08"), openedDays)
    }

    @Test fun aClashWithNoDayHasNoDailyOverviewButton() {
        show(WarningsUi.Ready(listOf(clash.copy(key = "m1", cardId = "m1", kind = "manager", dayKey = "")), emptyList(), "oldest", null, false, cards = cards()))
        rule.onNodeWithTag("warnings.clash.m1.openDailyOverview").assertDoesNotExist()
    }

    /** Two days of night bookings can share a `resolutionKey`: both cards are drawn (one key twice would stop the app), each with its own buttons. */
    @Test fun twoCardsWithOneResolutionKeyAreBothDrawn() {
        val later = threeAtOnce.copy(key = clash.key, cardId = "b3|b4|b5")
        show(WarningsUi.Ready(listOf(clash, later), listOf(old.copy(cardId = "o1"), old.copy(cardId = "o2")), "oldest", null, false, cards = cards()))
        for (id in listOf(clash.cardId, later.cardId)) {
            scrollTo("warnings.clash.$id.approve")
            rule.onNodeWithTag("warnings.clash.$id.approve").performClick()
            scrollTo("warnings.clash.$id.dismiss")
            rule.onNodeWithTag("warnings.clash.$id.dismiss").performClick()
        }
        scrollTo("warnings.approved.o2.unapprove")
        rule.onNodeWithTag("warnings.approved.o2.unapprove").performClick()
        assertEquals(listOf("b1|b2", "b3|b4|b5"), approved)
        assertEquals(listOf("b1|b2", "b3|b4|b5"), dismissed)
        assertEquals(listOf("o2"), unapproved)
    }

    @Test fun aClashCardListsItsBookings() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithText("Warnings").assertIsDisplayed()
        rule.onNodeWithTag("warnings.hero").assertIsDisplayed()
        rule.onNodeWithText("All · 1").assertIsDisplayed()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2"))
        rule.onNodeWithTag("warnings.clash.b1|b2.booking.b2").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("warnings.clash.b1|b2.booking.b2.place", useUnmergedTree = true).assertTextEquals("C2 Two")
        rule.onNodeWithTag("warnings.clash.b1|b2.booking.b2.time", useUnmergedTree = true).assertTextEquals("All day · 8.5h clashing")
        // TalkBack reads a booking as one item.
        rule.onNode(hasText("C2 Two") and hasText("All day · 8.5h clashing")).assertExists()
    }

    /** Every word of a double booking's card is the rulebook's (1.159.0, P544). Failed before: a fixed title and lede. */
    @Test fun aClashCardSaysTheRulebooksWords() {
        show(WarningsUi.Ready(listOf(clash, threeAtOnce, managerClash), emptyList(), "oldest", null, false))
        fun words(card: ClashCard, sentence: String, overlap: String) {
            val tag = "warnings.clash.${card.key}"
            scrollTo(tag)
            rule.onNodeWithTag("$tag.title", useUnmergedTree = true).assertTextEquals(card.title)
            rule.onNodeWithTag("$tag.sentence", useUnmergedTree = true).assertTextEquals(sentence)
            rule.onNodeWithTag("$tag.note", useUnmergedTree = true).assertTextEquals("Approve if it's intentional and it'll be noted on the weekly report.")
            rule.onNodeWithTag("$tag.person.name", useUnmergedTree = true).assertTextEquals(card.personName)
            rule.onNodeWithTag("$tag.person.day", useUnmergedTree = true).assertTextEquals(card.dayText!!)
            rule.onNodeWithTag("$tag.overlap", useUnmergedTree = true).assertTextEquals(overlap)
        }
        words(clash, "Ollie Op is booked in two places on Tue 8 Dec.", "8.5h overlap · 07:30–16:00")
        words(threeAtOnce, "Ollie Op is booked in three places on Wed 9 Dec.", "4h overlap · 10:00–14:00 · up to 3 at once")
        words(managerClash, "Mia Manager is booked in two places on Thu 10 Dec.", "4.5h overlap · 07:30–12:00")
    }

    /** iOS `BookingClashWarningCard`'s Dismiss beside "Open daily overview": it asks with the clash's own key. */
    @Test fun aClashIsDismissedFromItsCard() {
        show(WarningsUi.Ready(listOf(clash, managerClash), emptyList(), "oldest", null, false, cards = cards()))
        listOf(clash, managerClash).forEach { card ->
            scrollTo("warnings.clash.${card.key}.dismiss")
            rule.onNodeWithTag("warnings.clash.${card.key}.dismiss").assertTextEquals("Dismiss").assertIsEnabled().performClick()
        }
        assertEquals(listOf("b1|b2", "mgr-clash-mia-2026-12-10-0"), dismissed)
        assertTrue(approved.isEmpty() && openedDays.isEmpty())
    }

    /**
     * The page as [WarningsScreen] shows it (review of #394, Low 3): a card's Dismiss, the question's two buttons,
     * Approve and Un-approve each reach their own command, with the card's key.
     */
    @Test fun eachButtonReachesItsOwnCommand() {
        val asked = mutableListOf<String>()
        val question = mutableStateOf<DismissQuestion?>(null)
        val commands = object : WarningsCommands {
            override fun refresh() { asked += "refresh" }
            override fun sort(next: String) { asked += "sort $next" }
            override fun approve(key: String) { asked += "approve $key" }
            override fun unapprove(key: String) { asked += "unapprove $key" }
            override fun dismiss(key: String) {
                asked += "dismiss $key"
                question.value = DismissQuestion(clash.dismiss!!.title, clash.dismiss!!.detail, copy)
            }
            override fun confirmDismiss() { asked += "confirm" }
            override fun keepWarning() {
                asked += "keep"
                question.value = null
            }
            override fun deleteBooking(key: String, bookingId: String) { asked += "delete $key $bookingId" }
            override fun messageShown(id: Long) = Unit
        }
        rule.setContent {
            WarningsPage(
                WarningsUi.Ready(listOf(clash), listOf(old), "oldest", null, false, cards = cards(), links = WarningLinks(removable = setOf("b1|b2" to "b2"))), question.value, message = null, commands = commands,
                onClose = {}, organisationName = "Acme", onSettings = null, open = actions.open,
            )
        }
        rule.onNodeWithContentDescription("Refresh warnings").performClick()
        rule.onNodeWithTag("warnings.sort.newest").performClick()
        scrollTo("warnings.clash.b1|b2.approve")
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").performClick()
        scrollTo("warnings.clash.b1|b2.booking.b2.delete")
        rule.onNodeWithTag("warnings.clash.b1|b2.booking.b2.delete").performClick()
        scrollTo("warnings.clash.b1|b2.dismiss")
        rule.onNodeWithTag("warningDismiss.title").assertDoesNotExist()
        rule.onNodeWithTag("warnings.clash.b1|b2.dismiss").performClick()
        rule.onNodeWithTag("warningDismiss.warning.detail").assertTextEquals("Ollie Op on Tue 8 Dec 2026: Operative booking clash. C1 (One) · C2 (Two). 8.5h overlap.")
        rule.onNodeWithTag("warningDismiss.confirm").performScrollTo().performClick()
        rule.onNodeWithTag("warningDismiss.keep").performScrollTo().performClick()
        rule.onNodeWithTag("warningDismiss.title").assertDoesNotExist()
        scrollTo("warnings.approved.old.unapprove")
        rule.onNodeWithTag("warnings.approved.old.unapprove").performClick()
        assertEquals(listOf("refresh", "sort newest", "approve b1|b2", "delete b1|b2 b2", "dismiss b1|b2", "confirm", "keep", "unapprove old"), asked)
    }

    /** Offline both buttons are greyed and the reason is said once, under Approve. */
    @Test fun offlineAClashSaysWhyOnce() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, cards = cards(), approveGate = offline, dismissGate = offline))
        scrollTo("warnings.clash.b1|b2.dismiss")
        rule.onNodeWithTag("warnings.clash.b1|b2.dismiss").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.clash.b1|b2.approve.offline").assertTextEquals("Connect to the internet to change this")
        rule.onNodeWithTag("warnings.clash.b1|b2.dismiss.offline").assertDoesNotExist()
        rule.onNodeWithTag("warnings.clash.b1|b2.openDailyOverview").assertIsEnabled()
    }

    /** Approve known and Dismiss not: the card says so where Dismiss would be, and Approve still works. */
    @Test fun aClashSaysWhenItsDismissCouldNotBeLoaded() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, cards = cards(), dismissGate = ActionGate.RulesUnavailable))
        assertNoDismissBut("warnings.clash.b1|b2.dismiss.noRules")
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").performScrollTo().assertIsEnabled()
    }

    @Test fun theSortChipsAskForTheOtherOrder() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        // iOS `warningsSortControl` sits on the page under the filter chips, each button a fixed 32 pt high capsule
        // (WarningsDetailView.swift:482–484, :546).
        rule.onNodeWithTag("warnings.sort").assertIsDisplayed()
        rule.onNodeWithTag("warnings.sort.oldest").assertHeightIsEqualTo(32.dp)
        rule.onNodeWithTag("warnings.sort.newest").performClick()
        assertEquals(listOf("newest"), sorts)
    }

    /**
     * #214 follow-up: iOS puts `WarningsFilterChipsRow` first in the content sheet's `LazyVStack(spacing: 14)`, with the
     * sheet's 6 and the stack's `.padding(.top, 20)` above it, then the sort row (WarningsDetailView.swift:482–494), not
     * on the navy header. Each chip a fixed 34 pt capsule, 6 apart, in iOS's order (WarningsRevampViews.swift:82–94), inside the 16 pt gutter.
     */
    @Test fun theFilterChipsSitOnThePageAboveTheSortRowAsTheIphone() {
        show(WarningsUi.Ready(listOf(clash, material, qualification), emptyList(), "oldest", null, false))
        val hero = rule.onNodeWithTag("warnings.hero").getUnclippedBoundsInRoot()
        val filters = rule.onNodeWithTag("warnings.filters").assertIsDisplayed().getUnclippedBoundsInRoot()
        val sort = rule.onNodeWithTag("warnings.sort").getUnclippedBoundsInRoot()
        // Under the navy header (its 20 dp bottom padding below the hero), then iOS's 6 + 20: `PPContentSheet`'s
        // `.padding(.top, 6)` and the stack's `.padding(.top, 20)` (PPHomeComponents.swift:78–92).
        // Between them stand the rows of "Last updated" and of the note while a check takes long, each one pixel high
        // while it is empty (`standingItem`); every step is a whole number of pixels.
        val gap = with(rule.density) { (20.dp.roundToPx() + 6.dp.roundToPx() + 20.dp.roundToPx() + 2).toDp() }.value
        assertEquals(gap, (filters.top - hero.bottom).value, 0.1f)
        assertEquals(14f, (sort.top - filters.bottom).value, 0.5f)
        assertEquals(16f, filters.left.value, 0.5f)
        // All six of iOS's chips, in its order (owner ruling 16 Dec; WarningsRevampViews.swift:10–17).
        val chips = listOf("all", "clashes", "unbooked", "annualLeave", "materials", "qualifications").map { chip ->
            rule.onNodeWithTag("warnings.filter.$chip").assertHeightIsEqualTo(34.dp).getUnclippedBoundsInRoot()
        }
        assertEquals(filters.left.value, chips.first().left.value, 0.5f)
        chips.zipWithNext().forEach { (a, b) -> assertEquals(6f, (b.left - a.right).value, 0.5f) }
        rule.onNodeWithTag("warnings.filter.all").assertTextEquals("All · 3")
    }

    /**
     * Annual leave (iOS's chip, 1.148.0 `leaveCoverageRowsForDays`): the chip counts the leave rows, clash and half-day
     * alike (iOS `filterCounts`), and lists only them. Failed before: "Annual leave · –" and the not-listed note.
     */
    @Test fun theAnnualLeaveChipCountsAndListsTheLeaveRows() {
        show(WarningsUi.Ready(listOf(clash, leaveClash, leaveCover, material), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.filter.annualLeave").assertTextEquals("Annual leave · 2")
        rule.onNodeWithTag("warnings.filter.annualLeave").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.${leaveClash.key}"))
        rule.onNodeWithText("Booked during annual leave", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("warnings.notice.${leaveClash.key}.message", useUnmergedTree = true).assertTextEquals(leaveClash.message)
        rule.onNodeWithTag("warnings.notice.${leaveCover.key}").assertExists()
        rule.onNodeWithTag("warnings.clash.b1|b2").assertDoesNotExist()
        rule.onNodeWithTag("warnings.notice.${material.key}").assertDoesNotExist()
        rule.onNodeWithTag("warnings.notListed").assertDoesNotExist()
    }

    /** No leave rows and every check ran: "Annual leave · 0", and the page says there are none of this kind. */
    @Test fun noLeaveRowsIsARealNone() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.filter.annualLeave").assertTextEquals("Annual leave · 0")
        rule.onNodeWithTag("warnings.filter.annualLeave").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("warnings.empty").assertExists()
    }

    /**
     * A check still loading its leave records or bank holidays (review of #373, L1): the rest is listed, its chip shows
     * "–" and "Still checking", never a 0 or "No active warnings".
     */
    @Test fun aCheckStillLoadingIsNeverNone() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, waiting = listOf("unbooked labour", "annual leave")))
        rule.onNodeWithTag("warnings.waiting").assertTextEquals("Still checking: unbooked labour, annual leave.")
        rule.onNodeWithTag("warnings.filter.unbooked").assertTextEquals("Unbooked · –")
        rule.onNodeWithTag("warnings.filter.annualLeave").assertTextEquals("Annual leave · –")
        rule.onNodeWithTag("warnings.filter.annualLeave").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
    }

    /** Review of #382: a material or qualification check that could not run has no "· 0" and no "No active warnings". */
    @Test fun materialsAndQualificationsThatCouldNotRunAreNeverNone() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, skipped = listOf("material cut-off", "unverified accounts")))
        rule.onNodeWithTag("warnings.filter.materials").assertTextEquals("Materials · –")
        rule.onNodeWithTag("warnings.filter.qualifications").assertTextEquals("Qualifications · –")
        rule.onNodeWithTag("warnings.filter.materials").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
    }

    /** One of tomorrow's jobs could not be read: the other jobs' rows stay listed, and are counted. Failed before: "Materials · –". */
    @Test fun theOtherJobsMaterialsAreCountedWhenOneCouldNotBeRead() {
        show(WarningsUi.Ready(listOf(clash, material), emptyList(), "oldest", null, false, skipped = listOf("material cut-off")))
        rule.onNodeWithTag("warnings.skipped").assertExists()
        rule.onNodeWithTag("warnings.filter.materials").performScrollTo().assertTextEquals("Materials · 1").performClick().assertIsSelected()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.materials-j1-2026-12-15"))
    }

    /** Two checks under one chip, and one could not run or is still loading: the chip counts what the other found. */
    @Test fun aChipOfTwoChecksCountsWhatTheOtherOneFound() {
        show(WarningsUi.Ready(listOf(clash, qualification), emptyList(), "oldest", null, false, skipped = listOf("manager clashes"), waiting = listOf("unverified accounts")))
        rule.onNodeWithTag("warnings.skipped").assertExists()
        rule.onNodeWithTag("warnings.waiting").assertExists()
        rule.onNodeWithTag("warnings.filter.clashes").performScrollTo().assertTextEquals("Clashes · 1")
        rule.onNodeWithTag("warnings.filter.qualifications").performScrollTo().assertTextEquals("Qualifications · 1")
    }

    /** The same for the Clashes chip when either clash check had no answer (review of #382, Low). */
    @Test fun clashesThatCouldNotRunAreNeverNone() {
        show(WarningsUi.Ready(listOf(material), emptyList(), "oldest", null, false, skipped = listOf("manager clashes")))
        rule.onNodeWithTag("warnings.filter.clashes").assertTextEquals("Clashes · –").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
    }

    /** Nothing else active while a check still loads: no "No active warnings" either, only "Still checking". */
    @Test fun anEmptyListWithACheckStillLoadingIsNotAllClear() {
        show(WarningsUi.Ready(emptyList(), emptyList(), "oldest", null, false, waiting = listOf("annual leave")))
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
        rule.onNodeWithTag("warnings.waiting").assertExists()
    }

    /** Leave rows, their chip and the "Still checking" note at the largest text, in dark mode and on a small phone. */
    @Test fun leaveRowsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            WarningsContent(WarningsUi.Ready(listOf(leaveClash, leaveCover), emptyList(), "oldest", null, false, waiting = listOf("unbooked labour")), onClose = {}, onSort = {}, actions = actions)
        }) { condition ->
            rule.onNodeWithTag("warnings.filter.annualLeave").performScrollTo().assertUsable().assertTextNotCut()
            scrollTo("warnings.waiting")
            rule.onNodeWithTag("warnings.waiting").assertTextNotCut()
            listOf(leaveClash, leaveCover).forEach { row ->
                scrollTo("warnings.notice.${row.key}")
                rule.onNodeWithTag("warnings.notice.${row.key}").assertUsable()
                rule.assertTextsNotCut("warnings.notice.${row.key}")
                if (condition.dark) rule.onNodeWithTag("warnings.notice.${row.key}.message", useUnmergedTree = true).assertStandsOutInDark()
            }
        }
    }

    // The rulebook's own leave rows (`leaveCoverageRowsForDays`, node, packed 1.148.0 contract samples).
    private val leaveClash = NoticeRow("leave-clash-2026-11-17-u-sam-L2", NoticeRow.LEAVE, "2026-11-17", "Booked during annual leave",
        "Sam Twologins is booked Yard 07:30–16:00 on Tuesday 17 November while on full-day annual leave.", severity = "high")
    private val leaveCover = NoticeRow("leave-cover-2026-11-18-u-olly-L1", NoticeRow.LEAVE, "2026-11-18", "Half-day unbooked",
        "Olly Operative has AM annual leave on Wednesday 18 November but is not booked for the PM (11:45–16:00, 3.75 hours).", severity = "medium")

    // The rulebook's own rows (`unbookedLabourRows` over `unbookedLabourInputFromRecords`, node, packed 1.143.0 and 1.148.0: the same).
    private val unbookedAda = NoticeRow("unbooked-2026-12-15-u-ada", NoticeRow.UNBOOKED, "2026-12-15", "", "Ada Booked is missing 8h on Tuesday 15 December.", severity = "high")
    private val unbookedBob = NoticeRow("unbooked-2026-12-16-u-bob", NoticeRow.UNBOOKED, "2026-12-16", "", "Bob Free is missing 8h on Wednesday 16 December.", severity = "high")

    /** With no card from the rulebook the row is listed plainly, with no Dismiss. */
    @Test fun anUnbookedRowShowsTheRulebooksWordsItsDayAndPriority() {
        show(WarningsUi.Ready(listOf(clash, unbookedAda, unbookedBob, material), emptyList(), "oldest", null, false))
        // iOS `filterCounts` counts each unbooked row (each person and day).
        rule.onNodeWithTag("warnings.filter.unbooked").assertTextEquals("Unbooked · 2")
        rule.onNodeWithText("All · 4").assertIsDisplayed()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.${unbookedAda.key}"))
        rule.onNodeWithTag("warnings.notice.${unbookedAda.key}.message", useUnmergedTree = true).assertTextEquals(unbookedAda.message)
        rule.onNodeWithTag("warnings.notice.${unbookedAda.key}.day", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("warnings.notice.${unbookedAda.key}.priority", useUnmergedTree = true).assertExists()
        // The rule's row gives no title (its card does): none is made up here.
        rule.onNodeWithText("Unbooked labour").assertDoesNotExist()
        // The chip lists only the unbooked rows.
        rule.onNodeWithTag("warnings.filter.unbooked").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.${unbookedBob.key}"))
        rule.onNodeWithTag("warnings.notice.${unbookedBob.key}").assertExists()
        rule.onNodeWithTag("warnings.clash.b1|b2").assertDoesNotExist()
        rule.onNodeWithTag("warnings.notice.${material.key}").assertDoesNotExist()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
    }

    /** The unbooked check could not run (bank holidays or leave unreadable, or no answer): "–" and no "No active warnings". */
    @Test fun anUnbookedCheckThatCouldNotRunIsNeverNone() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, skipped = listOf("unbooked labour", "annual leave")))
        rule.onNodeWithTag("warnings.skipped").assertTextEquals("Some warnings were not checked: unbooked labour, annual leave. Tap Refresh to try again.")
        rule.onNodeWithTag("warnings.filter.unbooked").assertTextEquals("Unbooked · –")
        rule.onNodeWithTag("warnings.filter.annualLeave").assertTextEquals("Annual leave · –")
        rule.onNodeWithTag("warnings.filter.unbooked").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
        rule.onNodeWithTag("warnings.filter.annualLeave").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
    }

    /**
     * Unbooked rows and their chip at the largest text, in dark mode, on a small phone and all together: each row drawn
     * whole and reachable, its words wrapped between words (never mid-word), the day and priority readable in dark mode.
     */
    @Test fun unbookedRowsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            WarningsContent(WarningsUi.Ready(listOf(unbookedAda, unbookedBob), emptyList(), "oldest", null, false), onClose = {}, onSort = {}, actions = actions)
        }) { condition ->
            rule.onNodeWithTag("warnings.filter.unbooked").performScrollTo().assertUsable().assertTextNotCut()
            listOf(unbookedAda, unbookedBob).forEach { row ->
                scrollTo("warnings.notice.${row.key}")
                rule.onNodeWithTag("warnings.notice.${row.key}").assertUsable()
                // [assertTextNotCut] on every text: drawn whole, and each line but the last ends between words.
                rule.assertTextsNotCut("warnings.notice.${row.key}")
                if (condition.dark) rule.onNodeWithTag("warnings.notice.${row.key}.message", useUnmergedTree = true).assertStandsOutInDark()
            }
        }
    }

    // The rulebook's cards (`unbookedWarningDays`, `warningCard`, `warningDismissRequest`, `WARNING_DISMISS_COPY`; node, packed script).
    private val copy = WarningDismissCopy(
        title = "Dismiss this warning?",
        body = "Are you sure you would like to dismiss this warning? Any warnings that are dismissed will not reappear again.",
        notice = "All admins will get a notification with who dismissed it and what was dismissed. It also appears in the notification centre on Home.",
        confirm = "Dismiss permanently", confirming = "Dismissing…", cancel = "Keep warning", button = "Dismiss",
        failed = "Could not dismiss this warning. Try again.",
    )
    private val unbookedBobTuesday = NoticeRow("unbooked-2026-12-15-u-bob", NoticeRow.UNBOOKED, "2026-12-15", "", "Bob Free is missing 3.5h on Tuesday 15 December.", severity = "high")
    private fun ask(vararg keys: String) = NoticeDismiss.Ask(JsonObject(emptyMap()), keys.toList(), "title", "detail")
    private fun plain(text: String) = listOf(CardWords(text, false))
    private val dayCard = NoticeCard(
        "unbooked-day-2026-12-15", NoticeRow.UNBOOKED, "2026-12-15", "Unbooked labour", "high",
        listOf(CardWords("2 people are not booked on ", false), CardWords("15 December 2026", true), CardWords(".", false)),
        listOf(CardPerson("Ada Booked", "−8h"), CardPerson("Bob Free", "−3.5h")), emptyList(), null, listOf(unbookedAda.key, unbookedBobTuesday.key), ask(unbookedAda.key, unbookedBobTuesday.key),
    )
    private val leaveCard = NoticeCard(
        leaveClash.key, NoticeRow.LEAVE, "2026-11-17", "Booked during annual leave", "high", plain(leaveClash.message),
        listOf(CardPerson("Sam Twologins", null)), listOf(listOf(CardWords("Yard", true), CardWords(" 07:30–16:00 overlaps leave 07:30–16:00", false))), null, listOf(leaveClash.key), ask(leaveClash.key),
    )
    private val materialCard by lazy {
        NoticeCard(
            material.key, NoticeRow.MATERIALS, material.dayKey, "Material order not placed", "low", plain(material.message), emptyList(),
            listOf(listOf(CardWords("C1 One", true))), "Managers should confirm material lists with site teams.", listOf(material.key), ask(material.key),
        )
    }
    private val expiredCard = NoticeCard(
        qualification.key, NoticeRow.QUALIFICATION, "2026-12-05", "Qualification expired", "low", plain(qualification.message), emptyList(), emptyList(),
        "Dismissing hides this for everyone until a new expiry date is saved.", listOf(qualification.key), NoticeDismiss.Qualification("op1", "cscs", "2026-12-05"),
    )
    /** `WARNING_CARD_ACTION_LABELS`, `formatClockMinutes` and the clash's own `clashOverlapAnalysis`. */
    private val labels = WarningActionLabels("Annual leave", "Open operative", "Show full timeline", "Hide full timeline", "Approve for weekly report", "Open daily overview")
    private val allDayTwice = ClashTimeline(listOf(ClashLane(450, 960, true), ClashLane(450, 960, true)), listOf(ClashRegion(450, 960)))
    private val threeLanes = ClashTimeline(listOf(ClashLane(450, 720, false), ClashLane(600, 960, false), ClashLane(660, 840, false)), listOf(ClashRegion(600, 840)))
    private fun cards(vararg cards: NoticeCard) = NoticeCards(
        cards.flatMap { card -> card.rowKeys.map { it to card } }.toMap(), copy, labels,
        mapOf("b1|b2" to allDayTwice, "b3|b4" to threeLanes), (0..24).associate { it * 60 to "%02d:00".format(it) },
    )
    private val links = WarningLinks(
        canBook = true, operatives = mapOf(qualification.key to "u-sam"), leave = mapOf(leaveClash.key to LeavePageTarget("u-sam")),
        removable = setOf("b1|b2" to "b2", "b3|b4" to "b3"),
    )
    private val bookableDay by lazy { dayCard.copy(bookLabel = "Book labour for this day", personIds = listOf("u-ada", "u-bob")) }

    /** iOS `unbookedCard`, `annualLeaveCard`, `qualificationCard`: each button opens its own page for the card's day and people. */
    @Test fun theCardsButtonsOpenTheirPages() {
        val rows = listOf(unbookedAda, unbookedBobTuesday, leaveClash, qualification)
        show(WarningsUi.Ready(rows, emptyList(), "oldest", null, false, cards = cards(bookableDay, leaveCard, expiredCard), links = links))
        fun press(tag: String, words: String) {
            scrollTo(tag)
            rule.onNodeWithTag(tag).assertTextEquals(words).performClick()
        }
        press("warnings.card.${bookableDay.key}.book", "Book labour for this day")
        press("warnings.card.${leaveClash.key}.annualLeave", "Annual leave")
        press("warnings.card.${qualification.key}.openOperative", "Open operative")
        assertEquals(listOf("book 2026-12-15 [u-ada, u-bob]", "leave u-sam", "operative u-sam"), opened)
        // Only where the iPhone has them.
        rule.onNodeWithTag("warnings.card.${qualification.key}.openDailyOverview").assertDoesNotExist()
    }

    /** Whoever the rulebook does not allow sees none of them. */
    @Test fun withoutPermissionTheCardsHaveNoSuchButtons() {
        show(WarningsUi.Ready(listOf(unbookedAda, leaveClash, qualification), emptyList(), "oldest", null, false, cards = cards(bookableDay, leaveCard, expiredCard)))
        scrollTo("warnings.card.${qualification.key}.dismiss")
        listOf("Book labour for this day", "Annual leave", "Open operative").forEach { rule.onNodeWithText(it).assertDoesNotExist() }
    }

    /** The day drawn, "Show full timeline" and back, and the trash on the one booking the viewer may delete. */
    @Test fun aClashIsDrawnAndItsTrashDeletesThatBooking() {
        show(WarningsUi.Ready(listOf(threeAtOnce), emptyList(), "oldest", null, false, cards = cards(), links = links))
        val tag = "warnings.clash.b3|b4"
        scrollTo("$tag.timeline")
        rule.onNodeWithTag("$tag.strip").assertExists()
        rule.onNodeWithTag("$tag.fullTimeline").assertDoesNotExist()
        rule.onNodeWithTag("$tag.timeline").assertTextEquals("Show full timeline").performClick()
        rule.onNodeWithTag("$tag.timeline").assertTextEquals("Hide full timeline")
        rule.onNodeWithTag("$tag.fullTimeline.2.place", useUnmergedTree = true).assertTextEquals("C1 One")
        rule.onNodeWithTag("$tag.timeline").performClick()
        rule.onNodeWithTag("$tag.fullTimeline").assertDoesNotExist()
        rule.onNodeWithTag("$tag.booking.b4.delete").assertDoesNotExist()
        rule.onNodeWithContentDescription("Remove C1 One").performScrollTo().performClick()
        assertEquals(listOf("b3|b4 b3"), deleted)
        assertEquals("the clash is not dismissed", emptyList<String>(), dismissed)
    }

    /** No answer for the drawing: the words stay and nothing is drawn. */
    @Test fun aClashWithNoDrawingKeepsItsWords() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, cards = cards().copy(timelines = emptyMap())))
        scrollTo("warnings.clash.b1|b2.booking.b2")
        rule.onNodeWithTag("warnings.clash.b1|b2.strip").assertDoesNotExist()
        rule.onNodeWithTag("warnings.clash.b1|b2.timeline").assertDoesNotExist()
    }

    /** iOS's alert after a delete on a day of the person's signed timesheet. */
    @Test fun aDeleteOnASignedDaySaysSo() {
        rule.setContent {
            WarningsContent(
                WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false), onClose = {}, onSort = {},
                bookingNotice = BookingEditRouting.Notice(1, BookingEditRouting.Outcome.DeletedWithWarning("Ollie Op's timesheet is signed.")),
            )
        }
        rule.onNodeWithText("Booking deleted").assertIsDisplayed()
        rule.onNodeWithText("Ollie Op's timesheet is signed.").assertIsDisplayed()
    }

    /** The clash card opened out, and every card's buttons, at the largest text, in dark mode and on a small phone. */
    @Test fun theDrawingAndTheButtonsStayUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            WarningsContent(
                WarningsUi.Ready(listOf(threeAtOnce, unbookedAda, unbookedBobTuesday, leaveClash, qualification), emptyList(), "oldest", null, false, cards = cards(bookableDay, leaveCard, expiredCard), links = links),
                onClose = {}, onSort = {}, actions = actions,
            )
        }) {
            val tag = "warnings.clash.b3|b4"
            scrollTo("$tag.timeline")
            rule.onNodeWithTag("$tag.timeline").assertUsable().assertTextNotCut().performClick()
            rule.assertTextsNotCut("$tag.fullTimeline")
            rule.onNodeWithTag("$tag.timeline").performClick()
            rule.onNodeWithTag("$tag.booking.b3.delete").performScrollTo().assertUsable().performClick()
            listOf("warnings.card.${bookableDay.key}.book", "warnings.card.${leaveClash.key}.annualLeave", "warnings.card.${qualification.key}.openOperative").forEach {
                scrollTo(it)
                rule.onNodeWithTag(it).assertUsable().assertTextNotCut().performClick()
            }
        }
        assertEquals(PhoneCondition.entries.size, deleted.size)
        assertEquals(3 * PhoneCondition.entries.size, opened.size)
    }

    /** iOS `unbookedCard`: one card for the day's people, with their missing hours; the chip still counts each person. */
    @Test fun aDaysUnbookedPeopleShareOneCardWithDismissAndOpenDailyOverview() {
        show(WarningsUi.Ready(listOf(clash, unbookedAda, unbookedBobTuesday), emptyList(), "oldest", null, false, cards = cards(dayCard)))
        rule.onNodeWithTag("warnings.filter.unbooked").assertTextEquals("Unbooked · 2")
        val tag = "warnings.card.unbooked-day-2026-12-15"
        scrollTo("$tag.dismiss")
        rule.onNodeWithTag("$tag.title", useUnmergedTree = true).assertTextEquals("Unbooked labour")
        rule.onNodeWithTag("$tag.sentence", useUnmergedTree = true).assertTextEquals("2 people are not booked on 15 December 2026.")
        rule.onNodeWithTag("$tag.person.0.name", useUnmergedTree = true).assertTextEquals("Ada Booked")
        rule.onNodeWithTag("$tag.person.1.badge", useUnmergedTree = true).assertTextEquals("−3.5h")
        // The plain rows are not listed beside their card.
        rule.onNodeWithTag("warnings.notice.${unbookedAda.key}").assertDoesNotExist()
        rule.onNodeWithTag("warnings.notice.${unbookedBobTuesday.key}").assertDoesNotExist()
        rule.onNodeWithTag("$tag.openDailyOverview").assertTextEquals("Open daily overview").performClick()
        rule.onNodeWithTag("$tag.dismiss").assertTextEquals("Dismiss").performClick()
        assertEquals(listOf("2026-12-15"), openedDays)
        assertEquals(listOf("unbooked-day-2026-12-15"), dismissed)
    }

    @Test fun aLeaveCardListsItsBookingAndAMaterialCardItsJobAndNote() {
        show(WarningsUi.Ready(listOf(leaveClash, material), emptyList(), "oldest", null, false, cards = cards(leaveCard, materialCard)))
        scrollTo("warnings.card.${leaveClash.key}.dismiss")
        rule.onNodeWithTag("warnings.card.${leaveClash.key}.line.0", useUnmergedTree = true).assertTextEquals("Yard 07:30–16:00 overlaps leave 07:30–16:00")
        // The person is in the sentence, as on the iPhone: no person row.
        rule.onNodeWithTag("warnings.card.${leaveClash.key}.person.0").assertDoesNotExist()
        rule.onNodeWithTag("warnings.card.${leaveClash.key}.openDailyOverview").performClick()
        scrollTo("warnings.card.${material.key}.dismiss")
        rule.onNodeWithTag("warnings.card.${material.key}.line.0", useUnmergedTree = true).assertTextEquals("C1 One")
        rule.onNodeWithTag("warnings.card.${material.key}.note", useUnmergedTree = true).assertTextEquals("Managers should confirm material lists with site teams.")
        // iOS's materials card has no "Open daily overview".
        rule.onNodeWithTag("warnings.card.${material.key}.openDailyOverview").assertDoesNotExist()
        rule.onNodeWithTag("warnings.card.${material.key}.dismiss").performClick()
        assertEquals(listOf("2026-11-17"), openedDays)
        assertEquals(listOf(material.key), dismissed)
    }

    @Test fun onlyAnExpiredQualificationHasDismissAndItSaysWhileItRuns() {
        val soon = NoticeRow("qual-op2-ipaf", NoticeRow.QUALIFICATION, "2026-12-20", "Qualification expiry", "Ann Able's IPAF expires in 3 days")
        val soonCard = expiredCard.copy(key = soon.key, title = soon.title, sentence = plain(soon.message), note = null, rowKeys = listOf(soon.key), dismiss = null)
        show(WarningsUi.Ready(listOf(qualification, soon), emptyList(), "oldest", null, false, cards = cards(expiredCard, soonCard), dismissing = setOf(qualification.key)))
        scrollTo("warnings.card.${qualification.key}.dismiss")
        rule.onNodeWithTag("warnings.card.${qualification.key}.dismiss").assertTextEquals("Dismissing…").assertIsNotEnabled()
        scrollTo("warnings.card.${soon.key}")
        rule.onNodeWithTag("warnings.card.${soon.key}.dismiss").assertDoesNotExist()
    }

    /** With no answer for the action, a card says so where its Dismiss would be. */
    @Test fun aCardSaysWhenTheRulesCouldNotBeLoaded() {
        val soon = expiredCard.copy(key = qualification.key, note = null, dismiss = null)
        show(WarningsUi.Ready(listOf(clash, material, qualification), emptyList(), "oldest", null, false, cards = cards(materialCard, soon), dismissGate = ActionGate.RulesUnavailable))
        assertNoDismissBut("warnings.card.${material.key}.dismiss.noRules")
        rule.onNodeWithTag("warnings.card.${material.key}.sentence", useUnmergedTree = true).assertExists()
        // A card the rulebook gives no Dismiss says nothing.
        scrollTo("warnings.card.${qualification.key}")
        rule.onNodeWithTag("warnings.card.${qualification.key}.dismiss.noRules").assertDoesNotExist()
    }

    /** The same without the question's own words: nothing could be asked. "Open daily overview" stays. */
    @Test fun aCardSaysWhenTheQuestionsWordsCouldNotBeLoaded() {
        show(WarningsUi.Ready(listOf(leaveClash, material), emptyList(), "oldest", null, false, cards = cards(leaveCard, materialCard).copy(copy = null)))
        assertNoDismissBut("warnings.card.${leaveClash.key}.dismiss.noRules")
        rule.onNodeWithTag("warnings.card.${leaveClash.key}.openDailyOverview").performClick()
        assertEquals(listOf("2026-11-17"), openedDays)
        assertNoDismissBut("warnings.card.${material.key}.dismiss.noRules")
    }

    /** A row whose card had no answer keeps its own words and says why there is no Dismiss. */
    @Test fun aRowWithoutItsCardSaysTheRulesCouldNotBeLoaded() {
        show(WarningsUi.Ready(listOf(material.copy(rule = JsonObject(emptyMap()))), emptyList(), "oldest", null, false, cards = cards()))
        scrollTo("warnings.notice.${material.key}")
        rule.onNodeWithTag("warnings.notice.${material.key}.noRules", useUnmergedTree = true).assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithText("Dismiss").assertDoesNotExist()
    }

    /** Known issue #1725: a notice that comes twice without its card is drawn once (one key twice stops the app), with what is under it. */
    @Test fun aRowTwiceWithoutItsCardIsDrawnOnce() {
        val row = material.copy(rule = JsonObject(emptyMap()))
        show(WarningsUi.Ready(listOf(row, row, qualification), emptyList(), "oldest", null, false, cards = cards()))
        scrollTo("warnings.notice.${material.key}")
        rule.onAllNodesWithTag("warnings.notice.${material.key}").assertCountEquals(1)
        scrollTo("warnings.notice.${qualification.key}")
        rule.onNodeWithTag("warnings.notice.${qualification.key}").assertIsDisplayed()
    }

    /** Without the rulebook's words for its button a clash cannot be approved here, and the card says so. */
    @Test fun aClashWithoutItsButtonsWordsSaysTheRulesDidNotLoad() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, cards = cards().copy(labels = null)))
        scrollTo("warnings.clash.b1|b2.approve.noRules")
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertDoesNotExist()
        rule.onNodeWithTag("warnings.clash.b1|b2.openDailyOverview").assertDoesNotExist()
    }

    /** So does every other card that would have had such a button, with a Dismiss or not; a card without one says nothing. */
    @Test fun theOtherCardsWithoutTheirButtonsWordsSayTheRulesDidNotLoad() {
        val noDismiss = expiredCard.copy(note = null, dismiss = null)
        show(WarningsUi.Ready(
            listOf(leaveClash, material, qualification), emptyList(), "oldest", null, false,
            cards = cards(leaveCard, materialCard, noDismiss).copy(labels = null), links = links,
        ))
        for (key in listOf(leaveClash.key, qualification.key)) {
            scrollTo("warnings.card.$key.links.noRules")
            rule.onNodeWithTag("warnings.card.$key.links.noRules", useUnmergedTree = true).assertTextEquals("Couldn't load the rules — try again")
            for (button in listOf("openDailyOverview", "annualLeave", "openOperative")) rule.onNodeWithTag("warnings.card.$key.$button").assertDoesNotExist()
        }
        scrollTo("warnings.card.${material.key}.dismiss")
        rule.onNodeWithTag("warnings.card.${material.key}.links.noRules").assertDoesNotExist()
    }

    /** Said once when the card's Dismiss has no answer either. */
    @Test fun aCardWithNoAnswerForAnyButtonSaysItOnce() {
        show(WarningsUi.Ready(listOf(leaveClash), emptyList(), "oldest", null, false, cards = cards(leaveCard).copy(copy = null, labels = null), links = links))
        assertNoDismissBut("warnings.card.${leaveClash.key}.dismiss.noRules")
        rule.onNodeWithTag("warnings.card.${leaveClash.key}.links.noRules").assertDoesNotExist()
    }

    /** Approve and Un-approve say it too. */
    @Test fun approveAndUnapproveSayWhenTheRulesCouldNotBeLoaded() {
        show(WarningsUi.Ready(listOf(clash), listOf(old), "oldest", null, false, approveGate = ActionGate.RulesUnavailable, cards = cards()))
        scrollTo("warnings.clash.b1|b2.approve.noRules")
        rule.onNodeWithTag("warnings.clash.b1|b2.approve.noRules").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertDoesNotExist()
        scrollTo("warnings.approved.noRules")
        rule.onNodeWithTag("warnings.approved.noRules").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("warnings.approved.old.unapprove").assertDoesNotExist()
    }

    private fun assertNoDismissBut(tag: String) {
        scrollTo(tag)
        rule.onNodeWithTag(tag, useUnmergedTree = true).assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithText("Dismiss").assertDoesNotExist()
    }

    @Test fun offlineDismissIsGreyedWithTheRulebooksWords() {
        show(WarningsUi.Ready(listOf(material), emptyList(), "oldest", null, false, cards = cards(materialCard), dismissGate = offline))
        scrollTo("warnings.card.${material.key}.dismiss.offline")
        rule.onNodeWithTag("warnings.card.${material.key}.dismiss").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.card.${material.key}.dismiss.offline").assertTextEquals("Connect to the internet to change this")
    }

    /** Every card, its people and both buttons at the largest text, in dark mode, on a small phone and all together. */
    @Test fun theCardsAndTheirButtonsStayUsableUnderEachCondition() {
        val all = listOf(dayCard, leaveCard, materialCard, expiredCard)
        rule.showUnderEachCondition(content = {
            WarningsContent(WarningsUi.Ready(listOf(unbookedAda, unbookedBobTuesday, leaveClash, material, qualification), emptyList(), "oldest", null, false, cards = cards(*all.toTypedArray())), onClose = {}, onSort = {}, actions = actions)
        }) { condition ->
            all.forEach { card ->
                val tag = "warnings.card.${card.key}"
                scrollTo(tag)
                rule.assertTextsNotCut(tag)
                if (condition.dark) rule.onNodeWithTag("$tag.sentence", useUnmergedTree = true).assertStandsOutInDark()
                if (card.kind == NoticeRow.UNBOOKED || card.kind == NoticeRow.LEAVE) {
                    rule.onNodeWithTag("$tag.openDailyOverview").performScrollTo().assertUsable().assertTextNotCut().performClick()
                }
                rule.onNodeWithTag("$tag.dismiss").performScrollTo().assertUsable().assertTextNotCut().performClick()
            }
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { all.map { it.key } }.flatten(), dismissed)
        assertEquals(List(times) { listOf("2026-12-15", "2026-11-17") }.flatten(), openedDays)
    }

    /** iOS `ppContentSheet()` on Warnings (owner ruling 16 Dec, #215 owner question 2): the rounded sheet is drawn. */
    @Test fun theWarningsPageHasTheIphoneContentSheet() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.contentSheet").assertExists()
    }

    @Test fun nothingActiveSaysSoAndListsTheApproved() {
        show(WarningsUi.Ready(emptyList(), listOf(old), "oldest", "Couldn't use the saved number of days.", false))
        rule.onNodeWithText("No active warnings").assertIsDisplayed()
        rule.onNodeWithTag("warnings.fallback").assertIsDisplayed()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.old"))
        rule.onNodeWithText("Approved clashes").assertIsDisplayed()
    }

    @Test fun aBookingOffAJobShowsItsPlaceAlone() {
        show(WarningsUi.Ready(listOf(managerClash), emptyList(), "oldest", null, false))
        val tag = "warnings.clash.${managerClash.key}.booking"
        scrollTo("warnings.clash.${managerClash.key}")
        rule.onNodeWithTag("$tag.m1.place", useUnmergedTree = true).assertTextEquals("Office")
        rule.onNodeWithTag("$tag.m1.time", useUnmergedTree = true).assertTextEquals("07:30–12:00 · 4.5h clashing")
        rule.onNodeWithTag("$tag.b10.place", useUnmergedTree = true).assertTextEquals("C1 One")
    }

    @Test fun approveForWeeklyReportAsksWithTheClashKey() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, cards = cards()))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.approve"))
        rule.onNodeWithText("Approve for weekly report").assertIsDisplayed()
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").performClick()
        assertEquals(listOf("b1|b2"), approved)
    }

    @Test fun offlineApproveAndUnapproveAreGreyedWithTheRulebooksWords() {
        show(WarningsUi.Ready(listOf(clash), listOf(old), "oldest", null, false, approveGate = offline, cards = cards()))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.approve.offline"))
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.clash.b1|b2.approve.offline").assertIsDisplayed()
        // Scroll to the reason itself: it sits under Un-approve, so scrolling only to the button can leave it just
        // below the fold now that a clash card is taller ("Open daily overview", CI 21 Dec).
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.offline"))
        rule.onNodeWithTag("warnings.approved.old.unapprove").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.approved.offline").assertIsDisplayed()
    }

    /** Known issue #1030: the iPhone gives the reason once under the list, not under every approved clash. */
    @Test fun offlineTheApprovedClashesSayWhyOnce() {
        val other = ClashCard("b7|b8", "operative", "2026-12-02", "Ollie Op", emptyList())
        show(WarningsUi.Ready(emptyList(), listOf(old, other), "oldest", null, false, approveGate = offline))
        scrollTo("warnings.approved.offline")
        rule.onAllNodesWithText("Connect to the internet to change this").assertCountEquals(1)
    }

    /** Known issues #360 and #1212: bookings that can't be read, in the iPhone's words: the reason alone, never "No active warnings". */
    @Test fun nothingCheckedIsNotAllClear() {
        val why = mutableStateOf<WarningsNotChecked>(WarningsNotChecked.Bookings)
        rule.setContent {
            WarningsContent(WarningsUi.Ready(emptyList(), emptyList(), "oldest", null, false, notChecked = why.value), onClose = {}, onSort = {}, actions = actions)
        }
        rule.onNodeWithText("Bookings could not be loaded, so warnings were not checked. Check your connection and tap Refresh.").assertIsDisplayed()
        rule.runOnIdle { why.value = WarningsNotChecked.ManagerSchedules }
        rule.onNodeWithText("Manager schedules could not be loaded, so warnings were not checked. Check your connection and tap Refresh.").assertIsDisplayed()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
        rule.onNodeWithText("No active warnings").assertDoesNotExist()
    }

    @Test fun theReasonStaysReadableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            WarningsContent(WarningsUi.Ready(emptyList(), emptyList(), "oldest", null, false, notChecked = WarningsNotChecked.Bookings), onClose = {}, onSort = {}, actions = actions, organisationName = "Acme Builds")
        }) {
            rule.onNodeWithTag("warnings.incompleteData").assertUsable()
            rule.assertTextsNotCut("warnings.incompleteData")
        }
    }

    /** Known issue #281 (3), iOS `warningsNavBar`: "Done", the small title over the company, Refresh; all in sight however far the list is scrolled. */
    @Test fun theBarStaysWhileTheListScrolls() {
        var closed = 0
        rule.setContent {
            WarningsContent(
                WarningsUi.Ready(listOf(clash, threeAtOnce, material, qualification), listOf(old), "oldest", null, false, cards = cards()),
                onClose = { closed++ }, onSort = {}, actions = actions, organisationName = "Acme Builds",
            )
        }
        scrollTo("warnings.approved.old")
        rule.onNodeWithTag("warnings.title").assertIsDisplayed()
        rule.onNodeWithTag("warnings.underTitle").assertIsDisplayed().assertTextEquals("Acme Builds")
        rule.onNodeWithTag("warnings.refresh").assertIsDisplayed()
        rule.onNodeWithText("Done").assertIsDisplayed().performClick()
        assertEquals(1, closed)
    }

    @Test fun unapproveAsksWithTheKeyAndSpinsWhileItRuns() {
        show(WarningsUi.Ready(emptyList(), listOf(old), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.old.unapprove"))
        rule.onNodeWithText("Un-approve").assertIsEnabled()
        rule.onNodeWithTag("warnings.approved.old.unapprove").performClick()
        assertEquals(listOf("old"), unapproved)
    }

    @Test fun anUnapproveRunningShowsProgress() {
        val other = ClashCard("b7|b8", "operative", "2026-12-02", "Ollie Op", emptyList())
        show(WarningsUi.Ready(emptyList(), listOf(old, other), "oldest", null, false, unapproving = "old"))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.old.busy"))
        rule.onNodeWithTag("warnings.approved.old.busy").assertIsDisplayed()
        // One at a time (iOS `unapprovingKey`).
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b7|b8.unapprove"))
        rule.onNodeWithTag("warnings.approved.b7|b8.unapprove").assertIsNotEnabled()
    }



    @Test fun anApproveRunningSpinsAndWaits() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, approving = setOf("b1|b2"), cards = cards()))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.approve"))
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.clash.b1|b2.approve.busy", useUnmergedTree = true).assertIsDisplayed()
    }

    /** No trash on a clash row (not built yet: known issue #67). */
    @Test fun aClashRowHasNoTrash() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.booking.b2"))
        assertEquals(0, rule.onAllNodes(hasTestTag("warnings.clash.b1|b2.booking.b2.delete")).fetchSemanticsNodes().size)
    }

    @Test fun aQualificationRowShowsTheRulebooksWordsAndItsFilter() {
        show(WarningsUi.Ready(listOf(qualification, clash), emptyList(), "oldest", null, false))
        // Six chips (iOS's) no longer fit the width: the row scrolls sideways, as iOS's `ScrollView(.horizontal)`.
        rule.onNodeWithText("Qualifications · 1").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Clashes · 1").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.qual-op1-cscs"))
        rule.onNodeWithText("Qualification expired").assertIsDisplayed()
        rule.onNodeWithText("Sam Hill's CSCS expired 3 days ago").assertIsDisplayed()
        rule.onNodeWithTag("warnings.filter.qualifications").performScrollTo().performClick()
        assertEquals(0, rule.onAllNodes(hasTestTag("warnings.clash.b1|b2")).fetchSemanticsNodes().size)
        rule.onNodeWithTag("warnings.filter.clashes").performScrollTo().performClick()
        assertEquals(0, rule.onAllNodes(hasTestTag("warnings.notice.qual-op1-cscs")).fetchSemanticsNodes().size)
    }

    /** The snackbar stays up for its short duration; the clock is driven by hand so it is read while showing. */
    @Test fun aRefusedApproveSaysIosWords() {
        rule.mainClock.autoAdvance = false
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false), WarningsMessage(1, WarningsMessageKind.APPROVE_REFUSED))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Only admins and managers can approve clashes.").assertIsDisplayed()
    }

    /** The trash on a clash's booking was refused: why, at the foot of the page (iOS `playClashBookingDeleted`, 24 Dec). */
    @Test fun aRefusedBookingDeleteSaysWhy() {
        rule.mainClock.autoAdvance = false
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false), WarningsMessage(1, WarningsMessageKind.BOOKING_NOT_DELETED, "Refused by the server."))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Refused by the server.").assertIsDisplayed()
    }

    @Test fun noRulesSaysSo() {
        show(WarningsUi.RulesUnavailable())
        rule.onNodeWithTag("warnings.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("warnings.rulesUnavailable.detail").assertDoesNotExist()
    }

    @Test fun noRulesNamesWhatFailedUnderTheMessage() {
        // Owner report 21 Dec: the page must say which input or rule failed, so it can be found without a device log.
        show(WarningsUi.RulesUnavailable("organisation document"))
        rule.onNodeWithTag("warnings.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("warnings.rulesUnavailable.detail").assertTextEquals("Details: organisation document")
    }

    @Test fun checksThatCouldNotRunAreSaidAndTheOtherRowsStay() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, skipped = listOf("material cut-off")))
        rule.onNodeWithTag("warnings.skipped").assertTextEquals("Some warnings were not checked: material cut-off. Tap Refresh to try again.")
        rule.onNodeWithTag("warnings.hero").assertIsDisplayed()
    }

    @Test fun anEmptyListWithChecksThatCouldNotRunNeverReadsAsAllClearAlone() {
        show(WarningsUi.Ready(emptyList(), emptyList(), "oldest", null, false, skipped = listOf("operative clashes", "manager clashes")))
        rule.onNodeWithTag("warnings.skipped").assertTextEquals("Some warnings were not checked: operative clashes, manager clashes. Tap Refresh to try again.")
        // No tick and "No active warnings" under it: that would be a guess.
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
    }

    @Test fun theFailureDetailsStayReadableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            WarningsContent(WarningsUi.RulesUnavailable("approvals (warningResolutions / acceptedBookingClashes read)"), onClose = {}, onSort = {})
        }) { _ ->
            rule.onNodeWithTag("warnings.rulesUnavailable.detail").assertTextNotCut()
        }
    }

    @Test fun theSkippedNoteStaysReadableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            WarningsContent(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, skipped = listOf("qualification expiry", "unverified accounts")), onClose = {}, onSort = {})
        }) { _ ->
            rule.onNodeWithTag("warnings.skipped").assertTextNotCut()
        }
    }

    // The rulebook's own words (`unverifiedOperativeRows`, `materialCutOffWarningRows`, run with node).
    private val unverified = NoticeRow("unverified-o1", NoticeRow.UNVERIFIED, "", "Unverified operative", "Ann Able has not verified their account")
    private val material = NoticeRow(
        "materials-j1-2026-12-15", NoticeRow.MATERIALS, "2026-12-15", "Material order not placed",
        "Materials for C1 were not fully ordered by the cut-off 16:00 for tomorrow's work (1 line still not ordered).", "C1 One",
    )

    @Test fun aMaterialRowShowsTheRulebooksWordsTheJobAndTheDay() {
        show(WarningsUi.Ready(listOf(material), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.materials-j1-2026-12-15"))
        rule.onNodeWithText("Material order not placed").assertIsDisplayed()
        rule.onNodeWithTag("warnings.notice.materials-j1-2026-12-15.message", useUnmergedTree = true).assertTextEquals(material.message)
        rule.onNodeWithTag("warnings.notice.materials-j1-2026-12-15.detail", useUnmergedTree = true).assertTextEquals("C1 One")
        rule.onNodeWithTag("warnings.notice.materials-j1-2026-12-15.day", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun anUnverifiedRowHasNoDay() {
        show(WarningsUi.Ready(listOf(unverified), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.unverified-o1"))
        rule.onNodeWithText("Ann Able has not verified their account").assertIsDisplayed()
        rule.onNodeWithTag("warnings.notice.unverified-o1.day", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("warnings.notice.unverified-o1.detail", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theMaterialsAndQualificationsChipsFilterAsTheIphone() {
        show(WarningsUi.Ready(listOf(material, clash, qualification, unverified), listOf(old), "oldest", null, false))
        rule.onNodeWithText("All · 4").assertIsDisplayed()
        rule.onNodeWithTag("warnings.filter.materials").assertTextEquals("Materials · 1")
        // iOS counts unverified accounts under Qualifications.
        rule.onNodeWithTag("warnings.filter.qualifications").performScrollTo().assertTextEquals("Qualifications · 2")
        rule.onNodeWithTag("warnings.filter.materials").performScrollTo().performClick()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.materials-j1-2026-12-15"))
        rule.onNodeWithTag("warnings.notice.materials-j1-2026-12-15").assertExists()
        rule.onNodeWithTag("warnings.clash.b1|b2").assertDoesNotExist()
        rule.onNodeWithTag("warnings.notice.unverified-o1").assertDoesNotExist()
        // Approved clashes belong to All and Clashes only.
        rule.onNodeWithTag("warnings.approved.old").assertDoesNotExist()
        rule.onNodeWithTag("warnings.filter.qualifications").performScrollTo().performClick()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.unverified-o1"))
        rule.onNodeWithTag("warnings.notice.unverified-o1").assertExists()
        rule.onNodeWithTag("warnings.notice.materials-j1-2026-12-15").assertDoesNotExist()
    }

    @Test fun theMaterialsChipIsAtLeast48dpToTouch() {
        show(WarningsUi.Ready(listOf(material), emptyList(), "oldest", null, false))
        // Fifth of iOS's six chips: scrolled into the row first.
        val node = rule.onNodeWithTag("warnings.filter.materials").performScrollTo().fetchSemanticsNode()
        val min = with(rule.density) { 48.dp.toPx() }
        assertTrue("touch height ${node.touchBoundsInRoot.height}", node.touchBoundsInRoot.height >= min - 0.5f)
        assertTrue("touch width ${node.touchBoundsInRoot.width}", node.touchBoundsInRoot.width >= min - 0.5f)
    }

    @Test fun aNoticeRowIsOneTalkBackItem() {
        show(WarningsUi.Ready(listOf(material), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.notice.materials-j1-2026-12-15"))
        // The card's texts are merged: one node holds the title, message, job and day.
        rule.onNode(hasText("Material order not placed") and hasText("C1 One"), useUnmergedTree = false).assertExists()
    }

    /** "No active warnings" stood under "1 ACTIVE ISSUES": the words are about the chip only. */
    @Test fun aFilterWithNothingUnderItSaysNoWarningsOfThisKind() {
        show(WarningsUi.Ready(listOf(qualification), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.filter.materials").performScrollTo().performClick()
        rule.onNodeWithText("No warnings of this kind.").assertIsDisplayed()
        rule.onNodeWithText("No active warnings").assertDoesNotExist()
    }

    /**
     * Launch checklist 6.7: Warnings at the largest text, in dark mode, on a small phone and all together: the hero,
     * the filter and sort chips, a clash card with its bookings, Approve and Dismiss, a material and a qualification row, and an
     * approved clash with Un-approve, each drawn whole and reachable, the chips and buttons pressable.
     */
    @Test fun warningsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            WarningsContent(WarningsUi.Ready(listOf(clash, threeAtOnce, material, qualification), listOf(old), "oldest", null, false, cards = cards()), onClose = {}, onSort = { sorts += it }, actions = actions)
        }) { condition ->
            rule.onNodeWithTag("warnings.back").assertUsable()
            rule.onNodeWithTag("warnings.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("warnings.hero").assertUsable()
            rule.assertTextsNotCut("warnings.hero")
            listOf("all", "clashes", "unbooked", "annualLeave", "materials", "qualifications").forEach { chip ->
                rule.onNodeWithTag("warnings.filter.$chip").assertUsable().assertTextNotCut()
            }
            // iOS `sortDirectionButton`: a fixed 32 pt high capsule (WarningsDetailView.swift:542–546), so one line, then "…".
            listOf("oldest", "newest").forEach { chip -> rule.onNodeWithTag("warnings.sort.$chip").assertUsable().assertTextMatchesIosLimit(lines = 1, ellipsis = true) }
            rule.onNodeWithTag("warnings.sort.newest").performClick()
            listOf("warnings.clash.b1|b2", "warnings.clash.b3|b4").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            scrollTo("warnings.clash.b1|b2")
            if (condition.dark) {
                listOf("sentence", "note", "person.name", "person.day", "overlap", "booking.b2.place", "booking.b2.time").forEach { part ->
                    rule.onNodeWithTag("warnings.clash.b1|b2.$part", useUnmergedTree = true).performScrollTo().assertStandsOutInDark()
                }
            }
            scrollTo("warnings.clash.b1|b2.approve")
            rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertUsable().performClick()
            scrollTo("warnings.clash.b1|b2.openDailyOverview")
            rule.onNodeWithTag("warnings.clash.b1|b2.openDailyOverview").assertUsable().assertTextNotCut().performClick()
            scrollTo("warnings.clash.b1|b2.dismiss")
            rule.onNodeWithTag("warnings.clash.b1|b2.dismiss").assertUsable().assertTextNotCut().performClick()
            listOf("warnings.notice.${material.key}", "warnings.notice.${qualification.key}").forEach { row ->
                scrollTo(row)
                rule.onNodeWithTag(row).assertUsable()
                rule.assertTextsNotCut(row)
            }
            scrollTo("warnings.approved.old")
            rule.onNodeWithTag("warnings.approved.old").assertUsable()
            // iOS approved row: name, day and Un-approve with no line limit and no scale (WarningsDetailView.swift:1364–1380).
            rule.assertTextsMatchIosLimit("warnings.approved.old", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            rule.onNodeWithTag("warnings.approved.old.unapprove").assertUsable().performClick()
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { "newest" }, sorts)
        assertEquals(List(times) { "b1|b2" }, approved)
        assertEquals(List(times) { "b1|b2" }, dismissed)
        assertEquals(List(times) { "old" }, unapproved)
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag(tag))

    /**
     * #191 review M1: at normal text on a 360 and a 412 dp phone, Un-approve stays on the line of a long approved row's
     * words, at the right, as iOS `approvedClashesSection`; the words wrap beside it.
     */
    @Test fun unapproveStaysBesideALongApprovedRowAtNormalText() {
        val long = ClashCard("b9|b10", "operative", "2026-12-01", "Alexandra Montgomery-Smith", emptyList())
        rule.showAtNormalTextOn(content = {
            WarningsContent(WarningsUi.Ready(emptyList(), listOf(long), "oldest", null, false), onClose = {}, onSort = {}, actions = actions)
        }) {
            rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b9|b10.unapprove"))
            rule.assertBeside(hasText("Alexandra Montgomery-Smith", substring = true), "warnings.approved.b9|b10.unapprove")
        }
    }

    /** iOS `emptyState`: no hero, chips or sort; the tick, "No active warnings" and the priorities line, then approved. */
    @Test fun nothingActiveShowsTheIphoneEmptyState() {
        show(WarningsUi.Ready(emptyList(), listOf(old), "oldest", null, false, counts = WarningSeverityCounts(0, 0, 0, 0), words = words))
        rule.onNodeWithTag("warnings.empty.title").assertTextEquals("No active warnings")
        rule.onNodeWithTag("warnings.empty").assertIsDisplayed()
        rule.onNodeWithTag("warnings.empty.detail").assertTextEquals(
            "High: operative booking clashes and unbooked labour. Medium: manager/admin overlaps (tick for weekly report). Low: materials and qualifications.",
        )
        rule.onNodeWithTag("warnings.hero").assertDoesNotExist()
        rule.onNodeWithTag("warnings.filters").assertDoesNotExist()
        rule.onNodeWithTag("warnings.sort").assertDoesNotExist()
        // Every family is listed since 1.148.0: no not-listed note under "No active warnings".
        rule.onNodeWithTag("warnings.notListed").assertDoesNotExist()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.old"))
    }

    /**
     * Nothing active in this phone's copy, or with a list that could not be read (`offline`): no tick and no "No active
     * warnings" (Home's chip says "–" then), but the approved clashes stay.
     */
    @Test fun nothingActiveInTheCacheAloneIsNotAllClear() {
        show(WarningsUi.Ready(emptyList(), listOf(old), "oldest", null, true, counts = WarningSeverityCounts(0, 0, 0, 0), words = words))
        rule.onNodeWithTag("warnings.notKnown").assertIsDisplayed()
        rule.onNodeWithText("Still loading. Warnings will appear when ready.").assertIsDisplayed()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
        rule.onNodeWithText("No active warnings").assertDoesNotExist()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.old"))
    }

    /** Something is active, but only in this phone's copy: a kind with nothing in it says "–", never "0" or "No warnings of this kind." */
    @Test fun aKindWithNothingInTheCacheAloneIsNotNone() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, true))
        rule.onNodeWithTag("warnings.filter.clashes").assertTextEquals("Clashes · 1")
        listOf("unbooked" to "Unbooked", "annualLeave" to "Annual leave", "materials" to "Materials", "qualifications" to "Qualifications").forEach { (chip, name) ->
            rule.onNodeWithTag("warnings.filter.$chip").performScrollTo().assertTextEquals("$name · –").performClick().assertIsSelected()
            rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
        }
    }

    @Test fun nothingKnownYetStaysReadableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            WarningsContent(WarningsUi.Ready(emptyList(), emptyList(), "oldest", null, true, words = words), onClose = {}, onSort = {}, actions = actions)
        }) {
            scrollTo("warnings.notKnown")
            rule.onNodeWithTag("warnings.notKnown").assertTextNotCut()
        }
    }

    /** iOS `emptyState` before the scan answers: the spinner, "Loading warnings…" and what it waits for. */
    @Test fun loadingShowsTheIphoneWords() {
        show(WarningsUi.Loading)
        rule.onNodeWithTag("warnings.loading").assertIsDisplayed()
        rule.onNodeWithText("Loading warnings…").assertIsDisplayed()
        rule.onNodeWithText("Warnings appear once bookings, people, annual leave and settings have loaded.").assertIsDisplayed()
    }

    /** Before the rulebook has given the words, and until the wait is over, nothing is made up. */
    @Test fun withoutTheRulebooksWordsOnlyTheSpinnerShows() {
        var waiting by mutableStateOf(WarningsWaiting())
        rule.setContent { WarningsContent(WarningsUi.Loading, onClose = {}, onSort = {}, waiting = waiting) }
        rule.onNodeWithTag("warnings.loading").assertIsDisplayed()
        rule.onNodeWithText("Loading warnings…").assertDoesNotExist()
        rule.runOnIdle { waiting = WarningsWaiting(loadingWords) }
        rule.onNodeWithText("Loading warnings…").assertIsDisplayed()
        rule.onNodeWithTag("warnings.waitNote").assertDoesNotExist()
    }

    /** 1.196.0 (P465), iOS `warnings.weakSignal.waiting`: the note under the spinner once the wait is over, at every size. */
    @Test fun aWeakSignalIsSaidUnderTheSpinner() = rule.showUnderEachCondition(content = {
        WarningsContent(WarningsUi.Loading, onClose = {}, onSort = {}, waiting = WarningsWaiting(loadingWords, stillLoading))
    }) {
        scrollTo("warnings.scanning")
        rule.onNodeWithText("Loading warnings…").assertExists()
        rule.onNodeWithTag("warnings.waitNote").assertExists()
        rule.onNodeWithText(stillLoading.text).assertExists()
        rule.assertTextsNotCut("warnings.scanning")
    }

    /** This phone's copy with a signal: the note stands over it in place of "Last updated"; without one the label is back. */
    @Test fun aSavedListSaysItIsOne() {
        val list = WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, true)
        var waiting by mutableStateOf(WarningsWaiting(loadingWords, showingSaved))
        rule.setContent { WarningsContent(list, onClose = {}, onSort = {}, actions = actions, waiting = waiting) }
        rule.onNodeWithTag("warnings.waitNote").assertIsDisplayed()
        rule.onNodeWithText(showingSaved.text).assertIsDisplayed()
        rule.onNodeWithTag("warnings.lastUpdated").assertDoesNotExist()
        rule.runOnIdle { waiting = WarningsWaiting(loadingWords) }
        rule.onNodeWithTag("warnings.waitNote").assertDoesNotExist()
        rule.onNodeWithTag("warnings.lastUpdated").assertIsDisplayed()
    }

    /** With nothing in this phone's copy the page waits as if nothing was saved: never "No active warnings", never a saved list. */
    @Test fun anEmptySavedListWaitsAsIfNothingWasSaved() {
        show(WarningsUi.Ready(emptyList(), emptyList(), "oldest", null, true, words = words), waiting = WarningsWaiting(loadingWords, stillLoading))
        rule.onNodeWithText("Loading warnings…").assertIsDisplayed()
        rule.onNodeWithText(stillLoading.text).assertIsDisplayed()
        rule.onNodeWithTag("warnings.notKnown").assertDoesNotExist()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
    }

    /** iOS `WarningsHeroCard`: "ACTIVE ISSUES", the count and "need attention". */
    @Test fun theHeroSaysHowManyNeedAttention() {
        show(WarningsUi.Ready(listOf(clash, qualification), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.hero.label", useUnmergedTree = true).assertTextEquals("ACTIVE ISSUES")
        rule.onNodeWithTag("warnings.hero.count", useUnmergedTree = true).assertTextEquals("2\u00A0need attention")
    }

    // The rulebook's words (1.137.0, P380): `WARNINGS_PRIORITY_LEGEND_TEXT`, `WARNINGS_EMPTY_TITLE`, `WARNINGS_EMPTY_PRIORITY_TEXT`.
    private val words = WarningsWords(
        legend = "High: operative booking clashes, unbooked labour, and bookings during annual leave (approve clashes for the weekly report) · Medium: manager/admin overlaps and half-day unbooked · Low: materials and qualifications",
        emptyTitle = "No active warnings",
        emptyText = "High: operative booking clashes and unbooked labour. Medium: manager/admin overlaps (tick for weekly report). Low: materials and qualifications.",
    )
    private val highClash = clash.copy(severity = "high")
    private val overlap = ClashCard("mb1|mb2", "manager", "2026-12-08", "Mia Manager", emptyList(), severity = "medium")
    private val lowQualification = qualification.copy(severity = "low")
    private val prioritised = WarningsUi.Ready(
        listOf(highClash, overlap, lowQualification), emptyList(), "oldest", null, false,
        counts = WarningSeverityCounts(high = 1, medium = 1, low = 1, total = 3), words = words,
    )

    /** iOS `WarningsHeroCard`: the rulebook's total, High / Medium / Low (`warningSeverityCounts`) and the legend. */
    @Test fun theHeroShowsTheRulebooksPrioritiesAndLegend() {
        show(prioritised.copy(counts = WarningSeverityCounts(high = 4, medium = 2, low = 1, total = 7)))
        rule.onNodeWithTag("warnings.hero.count", useUnmergedTree = true).assertTextEquals("7\u00A0need attention")
        rule.onNodeWithTag("warnings.hero.high.value", useUnmergedTree = true).assertTextEquals("4")
        rule.onNodeWithTag("warnings.hero.high.label", useUnmergedTree = true).assertTextEquals("High")
        rule.onNodeWithTag("warnings.hero.medium.value", useUnmergedTree = true).assertTextEquals("2")
        rule.onNodeWithTag("warnings.hero.medium.label", useUnmergedTree = true).assertTextEquals("Medium")
        rule.onNodeWithTag("warnings.hero.low.value", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("warnings.hero.low.label", useUnmergedTree = true).assertTextEquals("Low")
        rule.onNodeWithTag("warnings.hero.legend", useUnmergedTree = true).assertTextEquals(words.legend)
        // The All chip is the same figure as the hero (iOS `activeWarnings.count` over `uniqueActive`).
        rule.onNodeWithTag("warnings.filter.all").assertTextEquals("All · 7")
    }

    /** iOS `WarningPriorityBadge`: each card's own `severity` in capitals; a row with none has no badge. */
    @Test fun eachCardShowsItsPriority() {
        show(prioritised.copy(active = prioritised.active + material))
        rule.onNodeWithTag("warnings.clash.b1|b2.priority", useUnmergedTree = true).assertExists()
        rule.onNode(hasText("HIGH") and hasAnyAncestor(hasTestTag("warnings.clash.b1|b2.priority")), useUnmergedTree = true).assertExists()
        scrollTo("warnings.clash.mb1|mb2")
        rule.onNode(hasText("MEDIUM") and hasAnyAncestor(hasTestTag("warnings.clash.mb1|mb2.priority")), useUnmergedTree = true).assertExists()
        scrollTo("warnings.notice.${lowQualification.key}")
        rule.onNode(hasText("LOW") and hasAnyAncestor(hasTestTag("warnings.notice.${lowQualification.key}.priority")), useUnmergedTree = true).assertExists()
        scrollTo("warnings.notice.${material.key}")
        rule.onNodeWithTag("warnings.notice.${material.key}.priority", useUnmergedTree = true).assertDoesNotExist()
    }

    /** The priorities, legend and badges at the largest text, in dark mode and on a small phone. */
    @Test fun thePrioritiesStayReadableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            WarningsContent(prioritised, onClose = {}, onSort = {}, actions = actions)
        }) { condition ->
            rule.onNodeWithTag("warnings.hero").assertUsable()
            rule.assertTextsNotCut("warnings.hero")
            listOf("high", "medium", "low").forEach { rule.onNodeWithTag("warnings.hero.$it.label", useUnmergedTree = true).assertTextNotCut() }
            rule.onNodeWithTag("warnings.hero.legend", useUnmergedTree = true).assertTextNotCut()
            listOf("warnings.clash.b1|b2" to "HIGH", "warnings.clash.mb1|mb2" to "MEDIUM", "warnings.notice.${lowQualification.key}" to "LOW").forEach { (card, word) ->
                scrollTo(card)
                rule.assertTextsNotCut("$card.priority")
                // The clash card's title and day beside (or, at large text, under) its icon and badge: never split mid-word.
                if (card.startsWith("warnings.clash.")) rule.assertTextsNotCut("$card.top")
                // White on the coloured header in both modes (iOS): 4.5:1, not only the 3:1 of [assertStandsOutInDark].
                rule.onNode(hasText(word) and hasAnyAncestor(hasTestTag("$card.priority")), useUnmergedTree = true).assertWhiteReadsOnColour()
            }
        }
    }

    /** The words' brightest pixel against the lightest of the ground around them is 4.5:1 or better. */
    private fun SemanticsNodeInteraction.assertWhiteReadsOnColour() {
        val pixels = captureToImage().toPixelMap()
        val ground = (0 until pixels.width).flatMap { x -> listOf(pixels[x, 0], pixels[x, pixels.height - 1]) }.maxOf { it.luminance() }
        val words = (0 until pixels.width).maxOf { x -> (0 until pixels.height).maxOf { y -> pixels[x, y].luminance() } }
        val ratio = (words + 0.05) / (ground + 0.05)
        assertTrue("the words read at ${"%.2f".format(ratio)}:1", ratio >= 4.5)
    }

    /** iOS `warningsNavBar`: the company's name under the title, and the gear only when the page is given one (admins). */
    @Test fun theBarShowsTheCompanyAndTheAdminsGear() {
        var opened = 0
        rule.setContent {
            WarningsContent(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false), onClose = {}, onSort = {}, organisationName = "Acme Builds", onSettings = { opened++ })
        }
        rule.onNodeWithText("Acme Builds").assertIsDisplayed()
        rule.onNodeWithTag("warnings.settings").assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    /** iOS `warnings.refresh`: while it runs the button spins and takes no tap, and the list stays; then it says what it found. */
    @Test fun refreshSpinsWhileItRunsAndSaysWhatItFound() {
        var asked = 0
        val busy = mutableStateOf(false)
        val said = mutableStateOf<WarningsMessage?>(null)
        rule.setContent {
            WarningsContent(
                WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false), onClose = {}, onSort = {}, message = said.value,
                onRefresh = { asked++; busy.value = true }, refreshing = busy.value, waiting = WarningsWaiting(loadingWords),
            )
        }
        rule.onNodeWithTag("warnings.refresh").assertIsDisplayed().performClick()
        rule.onNodeWithTag("warnings.refresh.spinner", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("warnings.refresh").assertIsNotEnabled().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Scanning for warnings…"))
        rule.onNodeWithTag("warnings.refresh").performClick()
        assertEquals(1, asked)
        scrollTo("warnings.clash.b1|b2")
        rule.runOnIdle {
            busy.value = false
            said.value = WarningsMessage(1, WarningsMessageKind.UPDATED, updated = WarningsUpdated(1, WarningsScanDays("endOfWorkingWeek", "2026-12-07", "2026-12-11")))
        }
        rule.onNodeWithTag("warnings.refresh").assertIsEnabled()
        rule.onNodeWithText("Updated · 1 active · Full week · 7 Dec – 11 Dec").assertIsDisplayed()
    }

    /** iOS `emptyState` while Refresh runs: "Scanning for warnings…", never "No active warnings" before the answer. */
    @Test fun refreshOnAnEmptyListSaysItIsScanning() {
        val said = mutableStateOf<WarningsMessage?>(null)
        rule.setContent {
            WarningsContent(WarningsUi.Ready(emptyList(), emptyList(), "oldest", null, false, words = words), onClose = {}, onSort = {}, message = said.value, refreshing = said.value == null, waiting = WarningsWaiting(loadingWords))
        }
        rule.onNodeWithText("Scanning for warnings…").assertIsDisplayed()
        rule.onNodeWithTag("warnings.empty").assertDoesNotExist()
        rule.runOnIdle { said.value = WarningsMessage(1, WarningsMessageKind.STILL_LOADING) }
        rule.onNodeWithText("Still loading. Warnings will appear when ready.").assertIsDisplayed()
        rule.onNodeWithTag("warnings.empty").assertIsDisplayed()
    }

    @Test fun noGearWithoutAdminAccess() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.refresh").assertIsDisplayed()
        rule.onNodeWithTag("warnings.settings").assertDoesNotExist()
    }

    /** The empty state, the company line, Refresh and the gear at the largest text, in dark mode and on a small phone. */
    @Test fun theEmptyStateAndBarStayUsableUnderEachCondition() {
        var opened = 0
        var refreshed = 0
        rule.showUnderEachCondition(content = {
            WarningsContent(
                WarningsUi.Ready(emptyList(), listOf(old), "oldest", null, false), onClose = {}, onSort = {}, actions = actions,
                organisationName = "Acme Builds and Civil Engineering Limited", onSettings = { opened++ }, onRefresh = { refreshed++ },
            )
        }) {
            rule.onNodeWithTag("warnings.refresh").assertUsable().performClick()
            rule.onNodeWithTag("warnings.settings").assertUsable().performClick()
            rule.onNodeWithTag("warnings.empty").assertUsable()
            rule.assertTextsNotCut("warnings.empty")
        }
        assertEquals(PhoneCondition.entries.size to PhoneCondition.entries.size, refreshed to opened)
    }

    /** Known issue #792: the words under a held Approve and Un-approve have a Try again. */
    @Test fun heldButtonsWithNoRulesAnswerHaveATryAgain() {
        var asks = 0
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) {
                WarningsContent(
                    WarningsUi.Ready(listOf(clash), listOf(old), "oldest", null, false, approveGate = ActionGate.RulesUnavailable),
                    onClose = {}, onSort = {}, actions = actions, message = null,
                )
            }
        }
        for (tag in listOf("warnings.clash.b1|b2.approve.retry", "warnings.approved.retry")) {
            scrollTo(tag)
            rule.onNodeWithTag(tag).performClick()
        }
        assertEquals(2, asks)
    }
}
