package us.projectplanner.android.ui.warnings

import androidx.activity.ComponentActivity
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
import us.projectplanner.android.ui.showAtNormalTextOn
import us.projectplanner.android.ui.showUnderEachCondition

@RunWith(AndroidJUnit4::class)
class WarningsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val clash = ClashCard("b1|b2", "operative", "2026-12-08", "Ollie Op", listOf(
        ClashBooking("b1", "C1 One", "07:30", "16:00", "8h"),
        ClashBooking("b2", "C2 Two", "07:30", "16:00", "8h"),
    ))
    private val old = ClashCard("b3|b4", "operative", "2026-12-01", "Mia Manager", emptyList())

    private val sorts = mutableListOf<String>()
    private val approved = mutableListOf<String>()
    private val unapproved = mutableListOf<String>()
    private val openedDays = mutableListOf<String>()
    private val dismissed = mutableListOf<String>()
    private val actions = WarningsContentActions(
        onApprove = { approved += it },
        onUnapprove = { unapproved += it },
        onOpenDay = { openedDays += it },
        onDismiss = { dismissed += it },
    )
    private fun show(ui: WarningsUi, message: WarningsMessage? = null) =
        rule.setContent { WarningsContent(ui, onClose = {}, onSort = { sorts += it }, actions = actions, message = message) }

    // The rulebook's own words for Sam's qualification (`qualificationExpiryRows`, run with node).
    private val qualification = NoticeRow("qual-op1-cscs", NoticeRow.QUALIFICATION, "2026-12-05", "Qualification expired", "Sam Hill's CSCS expired 3 days ago")
    private val offline = ActionGate.Disabled("Connect to the internet to change this")

    @Test fun aClashCardOpensDailyOverviewOnItsDay() {
        // iOS `BookingClashWarningCard.footer` "Open daily overview" (`warning.occurrenceDate`).
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.clash.b1|b2.openDailyOverview").performScrollTo().assertTextEquals("Open daily overview").performClick()
        assertEquals(listOf("2026-12-08"), openedDays)
    }

    @Test fun aClashWithNoDayHasNoDailyOverviewButton() {
        show(WarningsUi.Ready(listOf(clash.copy(key = "m1", kind = "manager", dayKey = "")), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.clash.m1.openDailyOverview").assertDoesNotExist()
    }

    @Test fun aClashCardListsItsBookings() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithText("Warnings").assertIsDisplayed()
        rule.onNodeWithTag("warnings.hero").assertIsDisplayed()
        rule.onNodeWithText("All · 1").assertIsDisplayed()
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2"))
        rule.onNodeWithTag("warnings.clash.b1|b2.booking.b2").assertIsDisplayed()
        rule.onNodeWithText("C2 Two").assertIsDisplayed()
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
        assertEquals(46f, (filters.top - hero.bottom).value, 0.5f)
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

    /** No leave rows and every check ran: "Annual leave · 0" and the iPhone's "No active warnings" under it. */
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
        rule.onNodeWithTag("warnings.skipped").assertTextEquals("Some checks could not run: unbooked labour, annual leave. Their warnings are not listed.")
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
    private fun ask(vararg keys: String) = NoticeDismiss.Ask(kotlinx.serialization.json.JsonObject(emptyMap()), keys.toList(), "title", "detail")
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
        "Dismissing hides this on web and iOS until a new expiry date is saved.", listOf(qualification.key), NoticeDismiss.Qualification("op1", "cscs", "2026-12-05"),
    )
    private fun cards(vararg cards: NoticeCard) = NoticeCards(cards.flatMap { card -> card.rowKeys.map { it to card } }.toMap(), copy)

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

    /** No Dismiss on a clash (P544). With no answer for the action, a card says so where its Dismiss would be. */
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

    /** Approve and Un-approve say it too. */
    @Test fun approveAndUnapproveSayWhenTheRulesCouldNotBeLoaded() {
        show(WarningsUi.Ready(listOf(clash), listOf(old), "oldest", null, false, approveGate = ActionGate.RulesUnavailable))
        scrollTo("warnings.clash.b1|b2.approve.noRules")
        rule.onNodeWithTag("warnings.clash.b1|b2.approve.noRules").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertDoesNotExist()
        scrollTo("warnings.approved.b3|b4.noRules")
        rule.onNodeWithTag("warnings.approved.b3|b4.noRules").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("warnings.approved.b3|b4.unapprove").assertDoesNotExist()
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
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b3|b4"))
        rule.onNodeWithText("Approved clashes").assertIsDisplayed()
    }

    @Test fun aBookingWithNoTimesShowsItsHoursOnly() {
        // `slotInterval` null (an overtime slot when the day ends at 20:00 or later): no time range, never a blank screen.
        val late = ClashCard("b5|b6", "operative", "2026-12-08", "Ollie Op", listOf(
            ClashBooking("b5", "C1 One", null, null, "2h"),
            ClashBooking("b6", "C2 Two", "07:30", "16:00", "8h"),
        ))
        show(WarningsUi.Ready(listOf(late), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b5|b6"))
        rule.onNodeWithTag("warnings.clash.b5|b6.booking.b5").assertIsDisplayed()
        rule.onNodeWithText("2h").assertIsDisplayed()
    }

    @Test fun approveForWeeklyReportAsksWithTheClashKey() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.approve"))
        rule.onNodeWithText("Approve for weekly report").assertIsDisplayed()
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").performClick()
        assertEquals(listOf("b1|b2"), approved)
    }

    @Test fun offlineApproveAndUnapproveAreGreyedWithTheRulebooksWords() {
        show(WarningsUi.Ready(listOf(clash), listOf(old), "oldest", null, false, approveGate = offline))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.clash.b1|b2.approve.offline"))
        rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.clash.b1|b2.approve.offline").assertIsDisplayed()
        // Scroll to the reason itself: it sits under Un-approve, so scrolling only to the button can leave it just
        // below the fold now that a clash card is taller ("Open daily overview", CI 21 Dec).
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b3|b4.offline"))
        rule.onNodeWithTag("warnings.approved.b3|b4.unapprove").assertIsNotEnabled()
        rule.onNodeWithTag("warnings.approved.b3|b4.offline").assertIsDisplayed()
    }

    @Test fun unapproveAsksWithTheKeyAndSpinsWhileItRuns() {
        show(WarningsUi.Ready(emptyList(), listOf(old), "oldest", null, false))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b3|b4.unapprove"))
        rule.onNodeWithText("Un-approve").assertIsEnabled()
        rule.onNodeWithTag("warnings.approved.b3|b4.unapprove").performClick()
        assertEquals(listOf("b3|b4"), unapproved)
    }

    @Test fun anUnapproveRunningShowsProgress() {
        val other = ClashCard("b7|b8", "operative", "2026-12-02", "Ollie Op", emptyList())
        show(WarningsUi.Ready(emptyList(), listOf(old, other), "oldest", null, false, unapproving = "b3|b4"))
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b3|b4.busy"))
        rule.onNodeWithTag("warnings.approved.b3|b4.busy").assertIsDisplayed()
        // One at a time (iOS `unapprovingKey`).
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b7|b8.unapprove"))
        rule.onNodeWithTag("warnings.approved.b7|b8.unapprove").assertIsNotEnabled()
    }



    @Test fun anApproveRunningSpinsAndWaits() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false, approving = setOf("b1|b2")))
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
        rule.onNodeWithTag("warnings.skipped").assertTextEquals("Some checks could not run: material cut-off. Their warnings are not listed.")
        rule.onNodeWithTag("warnings.hero").assertIsDisplayed()
    }

    @Test fun anEmptyListWithChecksThatCouldNotRunNeverReadsAsAllClearAlone() {
        show(WarningsUi.Ready(emptyList(), emptyList(), "oldest", null, false, skipped = listOf("operative clashes", "manager clashes")))
        rule.onNodeWithTag("warnings.skipped").assertTextEquals("Some checks could not run: operative clashes, manager clashes. Their warnings are not listed.")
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
        rule.onNodeWithTag("warnings.approved.b3|b4").assertDoesNotExist()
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

    @Test fun noMaterialRowsSaysNoActiveWarnings() {
        show(WarningsUi.Ready(listOf(qualification), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.filter.materials").performScrollTo().performClick()
        rule.onNodeWithText("No active warnings").assertIsDisplayed()
    }

    /**
     * Launch checklist 6.7: Warnings at the largest text, in dark mode, on a small phone and all together: the hero,
     * the filter and sort chips, a clash card with its bookings and Approve, a material and a qualification row, and an
     * approved clash with Un-approve, each drawn whole and reachable, the chips and buttons pressable.
     */
    @Test fun warningsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            WarningsContent(WarningsUi.Ready(listOf(clash, material, qualification), listOf(old), "oldest", null, false), onClose = {}, onSort = { sorts += it }, actions = actions)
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
            scrollTo("warnings.clash.b1|b2")
            rule.onNodeWithTag("warnings.clash.b1|b2").assertUsable()
            rule.assertTextsNotCut("warnings.clash.b1|b2")
            if (condition.dark) rule.onNode(hasText("C2 Two") and hasAnyAncestor(hasTestTag("warnings.clash.b1|b2")), useUnmergedTree = true).assertStandsOutInDark()
            scrollTo("warnings.clash.b1|b2.approve")
            rule.onNodeWithTag("warnings.clash.b1|b2.approve").assertUsable().performClick()
            scrollTo("warnings.clash.b1|b2.openDailyOverview")
            rule.onNodeWithTag("warnings.clash.b1|b2.openDailyOverview").assertUsable().assertTextNotCut().performClick()
            listOf("warnings.notice.${material.key}", "warnings.notice.${qualification.key}").forEach { row ->
                scrollTo(row)
                rule.onNodeWithTag(row).assertUsable()
                rule.assertTextsNotCut(row)
            }
            scrollTo("warnings.approved.b3|b4")
            rule.onNodeWithTag("warnings.approved.b3|b4").assertUsable()
            // iOS approved row: name, day and Un-approve with no line limit and no scale (WarningsDetailView.swift:1364–1380).
            rule.assertTextsMatchIosLimit("warnings.approved.b3|b4", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            rule.onNodeWithTag("warnings.approved.b3|b4.unapprove").assertUsable().performClick()
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { "newest" }, sorts)
        assertEquals(List(times) { "b1|b2" }, approved)
        assertEquals(List(times) { "b3|b4" }, unapproved)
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
        rule.onNodeWithTag("warnings.page").performScrollToNode(hasTestTag("warnings.approved.b3|b4"))
    }

    /** iOS `emptyState` before the scan answers: the spinner, "Loading warnings…" and what it waits for. */
    @Test fun loadingShowsTheIphoneWords() {
        show(WarningsUi.Loading)
        rule.onNodeWithTag("warnings.loading").assertIsDisplayed()
        rule.onNodeWithText("Loading warnings…").assertIsDisplayed()
        rule.onNodeWithText("Warnings appear once bookings, people, annual leave and settings have loaded.").assertIsDisplayed()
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
                if (condition.dark) rule.onNode(hasText(word) and hasAnyAncestor(hasTestTag("$card.priority")), useUnmergedTree = true).assertStandsOutInDark()
            }
        }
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

    @Test fun noGearWithoutAdminAccess() {
        show(WarningsUi.Ready(listOf(clash), emptyList(), "oldest", null, false))
        rule.onNodeWithTag("warnings.settings").assertDoesNotExist()
    }

    /** The empty state, the company line and the gear at the largest text, in dark mode and on a small phone. */
    @Test fun theEmptyStateAndBarStayUsableUnderEachCondition() {
        var opened = 0
        rule.showUnderEachCondition(content = {
            WarningsContent(
                WarningsUi.Ready(emptyList(), listOf(old), "oldest", null, false), onClose = {}, onSort = {}, actions = actions,
                organisationName = "Acme Builds and Civil Engineering Limited", onSettings = { opened++ },
            )
        }) {
            rule.onNodeWithTag("warnings.settings").assertUsable().performClick()
            rule.onNodeWithTag("warnings.empty").assertUsable()
            rule.assertTextsNotCut("warnings.empty")
        }
        assertEquals(PhoneCondition.entries.size, opened)
    }
}
