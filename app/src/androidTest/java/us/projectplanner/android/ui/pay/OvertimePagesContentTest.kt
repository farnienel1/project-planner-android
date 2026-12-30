package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OvertimeHub
import us.projectplanner.android.data.OvertimeReportItem
import us.projectplanner.android.data.OvertimeWaiting
import us.projectplanner.android.data.PayRange
import us.projectplanner.android.data.PayRanges
import us.projectplanner.android.data.PersonRow
import us.projectplanner.android.data.SavedReports
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.PayePagesCopy
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertWordsOnlyRow
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.offline.WithSignal

/** Users' overtime with its search and filter, and the requests waiting on the ranges page (A68). */
@RunWith(AndroidJUnit4::class)
class OvertimePagesContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val people = listOf(PersonRow("ann", "Ann Paye", true), PersonRow("bob", "Bob Self", false), PersonRow("cat", "Cat Unknown"))

    private fun assertListed(vararg ids: String) = people.forEach { person ->
        val row = rule.onNodeWithTag("pay.overtimePeople.row.${person.id}")
        if (person.id in ids) row.assertIsDisplayed() else row.assertDoesNotExist()
    }

    /** Known issue #1410: people this phone had never read were "nobody to show". */
    @Test fun peopleWhoWereNotReadAreNotNobody() {
        rule.setContent { WithSignal(online = false) { OvertimePeopleContent(PageState.Ready(emptyList(), unread = NotRead.WAITING), "Users' overtime", onBack = {}, onOpen = {}) } }
        rule.onNodeWithTag("pay.overtimePeople.notRead").assertIsDisplayed()
        rule.onNodeWithTag("pay.overtimePeople.empty").assertDoesNotExist()
    }

    /** iOS `OvertimeUsersListView`: a search by name and Everyone / PAYE / Self-employed; somebody whose pay is not known is only under Everyone. */
    @Test fun usersOvertimeIsSearchedAndFiltered() {
        val opened = mutableListOf<String>()
        rule.setContentWithoutKeyboard { OvertimePeopleContent(PageState.Ready(people), "Users' overtime", onBack = {}, onOpen = { opened += it }) }
        rule.onNodeWithTag("overtime.users.filter.0").assertIsSelected()
        assertListed("ann", "bob", "cat")
        rule.onNodeWithTag("pay.overtimePeople.row.ann.subtitle", useUnmergedTree = true).assertTextEquals("PAYE")
        rule.onNodeWithTag("pay.overtimePeople.row.bob.subtitle", useUnmergedTree = true).assertTextEquals("Self-employed")
        rule.onNodeWithTag("pay.overtimePeople.row.cat.subtitle", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("overtime.users.filter.1").performClick()
        assertListed("ann")
        rule.onNodeWithTag("overtime.users.filter.2").performClick()
        assertListed("bob")
        rule.onNodeWithTag("overtime.users.search").performTextReplacement(" ann ")
        rule.onNodeWithText("Nobody to show.").assertIsDisplayed()
        rule.onNodeWithTag("overtime.users.filter.0").performClick()
        assertListed("ann")
        rule.onNodeWithTag("pay.overtimePeople.row.ann").performClick()
        assertEquals(listOf("ann"), opened)
    }

    /** Nobody chose their employment type here (RULEBOOK §8, 1.189.0): "Not set", under Everyone only, and never self-employed. */
    @Test fun somebodyWithNoTypeHereReadsNotSet() {
        rule.setContent { OvertimePeopleContent(PageState.Ready(listOf(people[1], PersonRow("vi", "Vi Visitor", typeNotSet = "Not set"))), "Users' overtime", onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("pay.overtimePeople.row.vi.subtitle", useUnmergedTree = true).assertTextEquals("Not set")
        for (filter in 1..2) {
            rule.onNodeWithTag("overtime.users.filter.$filter").performClick()
            rule.onNodeWithTag("pay.overtimePeople.row.vi").assertDoesNotExist()
        }
        rule.onNodeWithTag("overtime.users.filter.0").performClick()
        rule.onNodeWithTag("pay.overtimePeople.row.vi").assertIsDisplayed()
    }

    /** The website's and the iPhone's word under a name while the pay type is on its way; it was blank. */
    @Test fun aPayTypeOnItsWayReadsLoading() {
        rule.setContent { OvertimePeopleContent(PageState.Ready(listOf(people[0], PersonRow("cat", "Cat Coming", payLoading = true))), "Users' overtime", onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("pay.overtimePeople.row.cat.subtitle", useUnmergedTree = true).assertTextEquals("Loading…")
        rule.onNodeWithTag("overtime.users.filter.1").performClick()
        rule.onNodeWithTag("pay.overtimePeople.row.cat").assertDoesNotExist()
    }

    /** Their change of employment type has no day any calendar has (RULEBOOK §8, 1.190.0): the website's words, under Everyone only. */
    @Test fun somebodyWhosePayTypeCannotBeReadIsNeitherPayeNorSelfEmployed() {
        rule.setContent { OvertimePeopleContent(PageState.Ready(listOf(people[1], PersonRow("sam", "Sam Odd", payUnread = true))), "Users' overtime", onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("pay.overtimePeople.row.sam.subtitle", useUnmergedTree = true).assertTextEquals("Pay details not loaded")
        for (filter in 1..2) {
            rule.onNodeWithTag("overtime.users.filter.$filter").performClick()
            rule.onNodeWithTag("pay.overtimePeople.row.sam").assertDoesNotExist()
        }
    }

    @Test fun thePagesOfSomebodyWithNoTypeHereNeverSaySelfEmployed() {
        val none = ranges.copy(personName = "Vi Visitor", paye = false, current = null, typeNotSet = true)
        var kind by mutableStateOf("overtime")
        rule.setContent { PayRangesContent(PageState.Ready(none), kind, onBack = {}, onRange = { _, _ -> }) }
        rule.onNodeWithText("Vi Visitor's employment type is not set: their overtime is on their timesheet. Open User Timesheets.").assertIsDisplayed()
        rule.onNodeWithText("self-employed", substring = true, ignoreCase = true).assertDoesNotExist()
        kind = "priceWork"
        rule.onNodeWithText("Vi Visitor's employment type is not set", substring = true).assertIsDisplayed()
        rule.onNodeWithText("self-employed", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    private val words = PayePagesCopy(
        currentPayrun = "Current PAYE payrun", pastPayruns = "Past PAYE payruns", customRange = "Custom date range", noPastPayruns = "None yet", rangeStart = "Start", rangeEnd = "End",
        savedOvertimeReports = "Saved overtime reports", savedReportsForRange = "Saved reports for this range", savedReportsFailed = "Not loaded", savedReportSaving = "saving…",
        savedReportChecking = "Checking for changes…", savedReportsUnchecked = "Not checked", waitingForApproval = "Waiting for approval",
    )
    private val ranges = PayRanges(
        "Pat Paye", visible = true, paye = true, current = PayRange("2026-11-26", "2026-12-25", "26 Nov – 25 Dec", label = "PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec"),
        past = emptyList(), notSetMessage = "Ask an admin to set the PAYE payday", words = words, todayKey = "2026-12-08",
    )
    private val waiting = listOf(OvertimeWaiting("r1", "Overtime request · 1 Nov – 3 Dec", 2, "2026-11-01", "2026-12-03"))

    /** iOS "WAITING FOR APPROVAL": each request opens its own days; a self-employed person has none. */
    @Test fun theRequestsThatWaitOpenTheirOwnDays() {
        val opened = mutableListOf<String>()
        var shown by mutableStateOf(ranges)
        rule.setContent { PayRangesContent(PageState.Ready(shown), "overtime", onBack = {}, onRange = { s, e -> opened += "$s..$e" }, waiting = PageState.Ready(waiting)) }
        rule.onNodeWithTag("pay.ranges.page").performScrollToNode(hasTestTag("overtime.waiting.r1"))
        rule.onNodeWithText("Overtime request · 1 Nov – 3 Dec").assertIsDisplayed()
        rule.onNodeWithText("2 line(s)").assertIsDisplayed()
        rule.onNodeWithTag("overtime.waiting.r1").performClick()
        assertEquals(listOf("2026-11-01..2026-12-03"), opened)
        shown = ranges.copy(paye = false)
        rule.onNodeWithTag("overtime.waiting.r1").assertDoesNotExist()
    }

    /** No answer about the waiting requests is not "none": the page says so, and the payruns still open. */
    @Test fun noAnswerAboutTheWaitingRequestsSaysSo() {
        var waitingNow by mutableStateOf<PageState<List<OvertimeWaiting>>>(PageState.RulesUnavailable)
        var asked = 0
        rule.setContent { PayRangesContent(PageState.Ready(ranges), "overtime", onBack = {}, onRange = { _, _ -> }, waiting = waitingNow, onRetryWaiting = { asked++ }) }
        rule.onNodeWithTag("pay.ranges.page").performScrollToNode(hasTestTag("overtime.waiting.rulesUnavailable"))
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithText("Waiting for approval", ignoreCase = true).assertIsDisplayed()
        rule.onNodeWithTag("overtime.waiting.retry").performClick()
        assertEquals(1, asked)
        rule.onNodeWithTag("overtime.range.current").assertHasClickAction()
        waitingNow = PageState.Ready(emptyList())
        rule.onNodeWithTag("overtime.waiting.rulesUnavailable").assertDoesNotExist()
        rule.onNodeWithText("Waiting for approval", ignoreCase = true).assertDoesNotExist()
    }

    /** iOS `OvertimeTile` (OvertimeViews.swift:113–147) has no icon and no initials: every row of the pages is words only. */
    @Test fun theRowsAreWordsOnly() {
        val past = ranges.copy(past = listOf(PayRange("2026-10-26", "2026-11-25", "26 Oct – 25 Nov", paidText = "Paid 25 Nov")))
        val report = OvertimeReportItem("rep1", "26 Sep – 25 Oct", JsonObject(emptyMap()), generated = "saving…", check = OvertimeReportCheck.UpToDate)
        var page by mutableStateOf(0)
        rule.setContent {
            when (page) {
                0 -> OvertimeHubContent(PageState.Ready(OvertimeHub(true, true, null, "Overtime", "My overtime", "Users' overtime")), {}, {}, {})
                1 -> OvertimePeopleContent(PageState.Ready(people), "Users' overtime", onBack = {}, onOpen = {})
                2 -> OvertimePersonContent(PageState.Ready(ranges), null, onBack = {}, onKind = {})
                3 -> PayRangesContent(PageState.Ready(ranges), "overtime", onBack = {}, onRange = { _, _ -> }, waiting = PageState.Ready(waiting))
                else -> PastPayrunsContent(PageState.Ready(past), "overtime", onBack = {}, onRange = { _, _ -> }, reports = { words ->
                    overtimeReportItems(PageState.Ready(SavedReports(listOf(report))), words, busy = false, shareFailed = false) {}
                })
            }
        }
        val rows = listOf(
            mapOf("pay.overtime.mine" to "My overtime", "pay.overtime.users" to "Users' overtime"),
            mapOf("pay.overtimePeople.row.ann" to "Ann Paye", "pay.overtimePeople.row.cat" to "Cat Unknown"),
            mapOf("overtime.person.overtime" to "Overtime", "overtime.person.expenses" to "Expenses", "overtime.person.priceWork" to "Price work"),
            mapOf(
                "overtime.range.current" to "Current PAYE payrun", "overtime.range.past" to "Past PAYE payruns", "overtime.range.custom" to "Custom date range",
                "overtime.waiting.r1" to "Overtime request · 1 Nov – 3 Dec",
            ),
            mapOf("overtime.range.past.2026-10-26" to "26 Oct – 25 Nov", "pay.past.reports.rep1" to "26 Sep – 25 Oct"),
        )
        rows.forEachIndexed { i, titles ->
            page = i
            rule.waitForIdle()
            titles.forEach { (tag, title) -> rule.assertWordsOnlyRow(tag, title) }
        }
    }

    /** With no payday set, Current PAYE payrun is no button, as on the iPhone (OvertimeViews.swift:433); Past payruns still is. */
    @Test fun currentPayrunIsNoButtonWithoutAPayday() {
        rule.setContent { PayRangesContent(PageState.Ready(ranges.copy(current = null)), "overtime", onBack = {}, onRange = { _, _ -> }) }
        rule.onNodeWithTag("overtime.range.current").assertHasNoClickAction()
        rule.onNodeWithTag("overtime.range.past").assertHasClickAction()
    }

    /** Launch checklist 6.7: the largest text, dark mode, a small phone and all together. */
    @Test fun thePagesStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var page by mutableStateOf(0)
        rule.showUnderEachCondition(content = {
            if (page == 0) OvertimePeopleContent(PageState.Ready(people), "Users' overtime", onBack = {}, onOpen = {})
            else PayRangesContent(PageState.Ready(ranges), "overtime", onBack = {}, onRange = { _, _ -> }, waiting = PageState.Ready(waiting))
        }) {
            page = 0
            rule.waitForIdle()
            for (tag in listOf("overtime.users.filter.2", "pay.overtimePeople.row.bob")) {
                rule.onNodeWithTag("pay.overtimePeople.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            page = 1
            rule.waitForIdle()
            rule.onNodeWithTag("pay.ranges.page").performScrollToNode(hasTestTag("overtime.waiting.r1"))
            rule.onNodeWithTag("overtime.waiting.r1").assertUsable()
            rule.assertTextsNotCut("overtime.waiting.r1")
        }
    }
}
