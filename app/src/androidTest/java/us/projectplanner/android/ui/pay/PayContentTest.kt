package us.projectplanner.android.ui.pay

import androidx.compose.ui.test.assertIsEnabled
import kotlinx.serialization.json.JsonArray
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.CompositionLocalProvider
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.OvertimeReportItem
import us.projectplanner.android.data.SavedReports
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ClaimReportRow
import us.projectplanner.android.data.ClaimRow
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OvertimeHub
import us.projectplanner.android.data.OvertimeLines
import us.projectplanner.android.data.PayRange
import us.projectplanner.android.data.OwnPayWait
import us.projectplanner.android.data.OwnSheetChange
import us.projectplanner.android.data.PayFailed
import us.projectplanner.android.data.PayRanges
import us.projectplanner.android.data.PayRun
import us.projectplanner.android.data.PayeClaimActions
import us.projectplanner.android.data.PayeClaims
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.SheetReview
import us.projectplanner.android.data.SheetReviewer
import us.projectplanner.android.data.SheetRow
import us.projectplanner.android.data.TimesheetClaim
import us.projectplanner.android.data.TimesheetClaims
import us.projectplanner.android.data.TimesheetsLanding
import us.projectplanner.android.data.UserTimesheets
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.PayePagesCopy
import us.projectplanner.android.rulebook.TimesheetEntryListTitles
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertBeside
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsMatchIosLimit
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.pay.claims.ClaimWords
import us.projectplanner.android.ui.pay.claims.ClaimsUi
import us.projectplanner.android.ui.showAtNormalTextOn
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.data.PayDay
import us.projectplanner.android.ui.offline.WithSignal

@RunWith(AndroidJUnit4::class)
class PayContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val run = PayRun("2026-12-07", "2026-12-13", "Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec")

    private fun landing(showsMine: Boolean = false, showsUsers: Boolean = true, overtime: Boolean = true) = TimesheetsLanding(
        run = run, note = null, showsMine = showsMine, showsUsers = showsUsers, seesEvery = false,
        overtimeButton = overtime, overtimeMine = true, overtimeUsers = true, overtimeLabel = "Overtime, Expenses & Price Work",
        awaiting = 2, signed = 1, exported = null,
    )

    private val ollie = SheetRow("ollie|2026-11-30|2026-12-06", "timesheet_ollie_1", "ollie", "Ollie Op", "2026-11-30", "2026-12-06", "awaiting", "REV 1")

    /** iOS `paymentDateLine` (InvoicingView.swift): the weekday, or the days of the month, on a pill under the run. */
    @Test fun theLandingSaysWhenPeopleArePaid() {
        var day by mutableStateOf(PayDay(weekday = "Friday"))
        rule.setContent { TimesheetsLandingContent(PageState.Ready(landing().copy(payDay = day)), {}, {}, {}, {}) }
        rule.onNodeWithTag("pay.landing.payDay").assertIsDisplayed()
        rule.onNodeWithText("Paid every Friday").assertIsDisplayed()
        rule.runOnIdle { day = PayDay(days = listOf("1", "15")) }
        rule.onNodeWithText("Paid on day 1 & 15").assertIsDisplayed()
    }

    /** iOS's words (InvoicingView.swift:500–501), now that the line manager signs off here too (#410). */
    @Test fun thePeopleTileSaysReviewSignOffAndExport() {
        var every by mutableStateOf(false)
        rule.setContent { TimesheetsLandingContent(PageState.Ready(landing().copy(seesEvery = every)), onBack = {}, onMine = {}, onOvertime = {}, onUsers = {}) }
        rule.onNodeWithText("Review, sign off and export your team's sheets").assertIsDisplayed()
        every = true
        rule.onNodeWithText("Review, sign off and export company timesheets").assertIsDisplayed()
    }

    @Test fun aManagersLandingShowsTheTilesAndCounts() {
        val opened = mutableListOf<String>()
        rule.setContent { TimesheetsLandingContent(PageState.Ready(landing()), onBack = {}, onMine = { opened += "mine" }, onOvertime = { opened += "overtime" }, onUsers = { opened += "users" }) }
        rule.onNodeWithText("Timesheets").assertIsDisplayed()
        rule.onNodeWithTag("pay.landing.run").assertIsDisplayed()
        // The day people are paid (iOS `paymentDateLine`), when the organisation has one.
        rule.onNodeWithTag("pay.landing.payDay").assertDoesNotExist()
        rule.onNodeWithText("Operative Timesheets").assertIsDisplayed()
        rule.onNodeWithText("2 new").assertIsDisplayed()
        // iOS's count badge: a white semibold caption on the brand capsule (InvoicingView.swift:546–553), not the
        // grey menu-row detail.
        val badge = rule.onNodeWithTag("pay.landing.users.detail", useUnmergedTree = true).assertTextEquals("2 new")
        val layouts = mutableListOf<TextLayoutResult>()
        badge.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertEquals(androidx.compose.ui.graphics.Color.White, layouts.single().layoutInput.style.color)
        assertEquals(12f, layouts.single().layoutInput.style.fontSize.value)
        rule.onNodeWithTag("pay.landing.exported").assertIsDisplayed()
        rule.onNodeWithText("–").assertIsDisplayed()
        rule.onNodeWithTag("pay.landing.users").performClick()
        rule.onNodeWithTag("pay.landing.overtime").performClick()
        assertEquals(listOf("users", "overtime"), opened)
    }

    /**
     * iOS `ownSheetTriangleMessage` (InvoicingView.swift:396–402, 458–464, known issue #837): the yellow triangle on the My
     * Timesheets button, an operative's and a manager's, says what changed and opens no page. Fails without the fix: the
     * button had no triangle.
     */
    @Test fun aChangedSheetOfTheirOwnPutsAYellowTriangleOnMyTimesheets() {
        val due = OwnSheetChange("Update to sign", "Update to your exported timesheet", "A booking has changed since this timesheet was exported.")
        val opened = mutableListOf<String>()
        var shown by mutableStateOf(landing(showsMine = true, showsUsers = false))
        rule.setContent { TimesheetsLandingContent(PageState.Ready(shown), onBack = {}, onMine = { opened += "mine" }, onOvertime = {}, onUsers = {}) }
        rule.onNodeWithTag("pay.landing.mine").assertIsDisplayed()
        rule.onNodeWithTag("pay.landing.mine.changed").assertDoesNotExist()
        for (manager in listOf(false, true)) {
            shown = landing(showsMine = true, showsUsers = manager).copy(mineChange = due)
            rule.onNodeWithTag("pay.landing.mine.changed").assertContentDescriptionEquals(due.label).performClick()
            for (words in listOf(due.label, due.message)) rule.onNode(hasText(words) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            rule.onNodeWithTag("pay.landing.mine.changed.ok").performClick()
            rule.onNodeWithText(due.message).assertDoesNotExist()
            assertEquals("the triangle opens no page", emptyList<String>(), opened)
        }
        rule.onNodeWithTag("pay.landing.mine").performClick()
        assertEquals(listOf("mine"), opened)
    }

    @Test fun nobodyWithoutAnySectionSeesUnavailable() {
        rule.setContent { TimesheetsLandingContent(PageState.Ready(landing(showsUsers = false, overtime = false)), {}, {}, {}, {}) }
        rule.onNodeWithText("Timesheets unavailable").assertIsDisplayed()
    }

    // MARK: Pay details not known (#625): the iPhone's `ownPayWaitingCard` and its words

    private val ownFailed = "Your pay details could not be loaded, so pay cannot be worked out. Check your connection and try again."
    private val patFailed = "Pay details for Pat Paye could not be loaded, so their pay cannot be worked out. Check your connection and try again."

    @Test fun untilTheirOwnPayIsKnownTheLandingShowsOnlyThatCard() {
        var failed by mutableStateOf(false)
        rule.setContent {
            TimesheetsLandingContent(PageState.Ready(landing(showsUsers = false).copy(ownPay = OwnPayWait(failed, "Loading pay details…"))), {}, {}, {}, {})
        }
        rule.onNodeWithText("Loading pay details…").assertIsDisplayed()
        failed = true
        rule.onNodeWithText("Pay details unavailable").assertIsDisplayed()
        rule.onNodeWithText(ownFailed).assertIsDisplayed()
        listOf("mine", "overtime", "users").forEach { rule.onNodeWithTag("pay.landing.$it").assertDoesNotExist() }
        rule.onNodeWithText("Timesheets unavailable").assertDoesNotExist()
    }

    /** Offline with no copy on the phone: the iPhone's `ownOfflineMessage` (#632). */
    @Test fun offlineTheLandingAsksForTheInternet() {
        rule.setContent {
            TimesheetsLandingContent(PageState.Ready(landing(showsUsers = false).copy(ownPay = OwnPayWait(true, "Loading pay details…", offline = true))), {}, {}, {}, {})
        }
        rule.onNodeWithText("Pay details unavailable").assertIsDisplayed()
        rule.onNodeWithText("Connect to the internet to load your pay details.").assertIsDisplayed()
        rule.onNodeWithText(ownFailed).assertDoesNotExist()
    }

    @Test fun aManagerWhoseOwnPayIsNotKnownKeepsTheirTeamsTiles() {
        rule.setContent { TimesheetsLandingContent(PageState.Ready(landing().copy(ownPay = OwnPayWait(true, "Loading pay details…"))), {}, {}, {}, {}) }
        rule.onNodeWithText(ownFailed).assertIsDisplayed()
        rule.onNodeWithTag("pay.landing.page").performScrollToNode(hasTestTag("pay.landing.users"))
        rule.onNodeWithTag("pay.landing.users").assertIsDisplayed()
        rule.onNodeWithTag("pay.landing.mine").assertDoesNotExist()
    }

    @Test fun payDetailsThatCannotBeReadAreSaidOnThePayPages() {
        var page by mutableStateOf(0)
        val none = PayRanges("Pat Paye", visible = true, paye = false, current = null, past = emptyList(), notSetMessage = "", words = pagesCopy, todayKey = "2026-12-08")
        rule.setContent {
            when (page) {
                0 -> PayRangesContent(PageState.Ready(none.copy(payFailed = PayFailed.OWN)), "overtime", onBack = {}, onRange = { _, _ -> }, onPast = {}, onCustom = {})
                1 -> PayRangesContent(PageState.Ready(none.copy(payFailed = PayFailed.THEIRS)), "overtime", onBack = {}, onRange = { _, _ -> }, onPast = {}, onCustom = {})
                else -> PayeClaimsContent(PageState.Ready(PayeClaims("Pat Paye", true, false, emptyList(), "", "", payFailed = PayFailed.THEIRS)), "priceWork", onBack = {})
            }
        }
        listOf(ownFailed, patFailed, patFailed).forEachIndexed { i, words ->
            page = i
            rule.onNodeWithText(words).assertIsDisplayed()
            rule.onNodeWithTag("overtime.range.custom").assertDoesNotExist()
        }
    }

    @Test fun thePayDetailsCardStaysReadableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            TimesheetsLandingContent(PageState.Ready(landing(showsUsers = false).copy(ownPay = OwnPayWait(true, "Loading pay details…"))), {}, {}, {}, {})
        }) { rule.assertTextsNotCut("pay.landing.ownPay.failed") }
    }

    @Test fun theRulesUnavailableStateNeverGuesses() {
        rule.setContent { TimesheetsLandingContent(PageState.RulesUnavailable, {}, {}, {}, {}) }
        rule.onNodeWithTag("pay.landing.rulesUnavailable").assertIsDisplayed()
    }

    @Test fun userTimesheetsListsTheAwaitingRows() {
        val opened = mutableListOf<SheetRow>()
        var tab = UserTimesheetsTab.Awaiting
        rule.setContent {
            UserTimesheetsContent(
                PageState.Ready(UserTimesheets("2026-12-08", false, listOf(ollie), emptyList(), emptyList())),
                tab, "Europe/London", onTab = { tab = it }, onBack = {}, onOpen = { opened += it },
            )
        }
        // The iPhone's title for a line manager too.
        rule.onNodeWithText("User Timesheets").assertIsDisplayed()
        rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag("pay.users.row.${ollie.key}"))
        rule.onNodeWithText("Ollie Op").assertIsDisplayed()
        rule.onNodeWithText("30 Nov – 6 Dec 2026").assertIsDisplayed()
        rule.onNodeWithTag("pay.users.row.${ollie.key}.rev", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("pay.users.row.${ollie.key}").performClick()
        assertEquals(listOf(ollie), opened)
        rule.onNodeWithTag("pay.users.tab.exported").performClick()
        assertEquals(UserTimesheetsTab.Exported, tab)
    }

    /** Parity A66: the pay period above the counts, a row's figures, and an exported sheet with an update due (iOS `operativeSummary`, `statusPillCore`). */
    @Test fun userTimesheetsShowsThePayPeriodTheFiguresAndAnUpdateDue() {
        val figures = ollie.copy(key = "figures", figures = "Hrs 42.5 · OT 3 · PW £120.00 · Exp £0.00", lineManager = "Mia Manager")
        val due = ollie.copy(key = "due", bucket = "exported", exportedAtMs = 1796724000000.0, updateDue = "Update to sign")
        val users = UserTimesheets("2026-12-08", true, listOf(figures, ollie), emptyList(), listOf(due), run = PayRun("2026-12-07", "2026-12-13", ""))
        var tab by mutableStateOf(UserTimesheetsTab.Awaiting)
        rule.showUnderEachCondition(content = { UserTimesheetsContent(PageState.Ready(users), tab, "Europe/London", onTab = {}, onBack = {}, onOpen = {}) }) {
            tab = UserTimesheetsTab.Awaiting
            rule.waitForIdle()
            rule.onNodeWithTag("pay.users.heading").assertTextContains("7–13 Dec 2026")
            rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag("pay.users.list"))
            // iOS: no line limit (InvoicingView.swift:5194–5196), beside the status pill.
            rule.onNodeWithTag("pay.users.row.figures.meta", useUnmergedTree = true).performScrollTo().assertTextMatchesIosLimit(Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true).assertTextContains("30 Nov – 6 Dec 2026 · Hrs 42.5 · OT 3 · PW £120.00 · Exp £0.00")
            // Not known yet: the pay run alone, never "Hrs 0".
            rule.onNodeWithTag("pay.users.row.${ollie.key}.meta", useUnmergedTree = true).performScrollTo().assertTextContains("30 Nov – 6 Dec 2026")
            tab = UserTimesheetsTab.Exported
            rule.waitForIdle()
            rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag("pay.users.row.due"))
            rule.onNodeWithText("Update to sign", useUnmergedTree = true).assertExists()
            rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag("pay.users.section.exported"))
            rule.onNodeWithText("A correction is made as a revision (REV 1, REV 2 …); earlier versions are listed under the latest.", substring = true, useUnmergedTree = true).assertExists()
        }
    }

    /** The Signed tab's and Review Timesheet's notes are the iPhone's (#410). */
    @Test fun theSignedAndReviewNotesAreTheIPhones() {
        var review by mutableStateOf(false)
        rule.setContent {
            if (review) SheetContent(PageState.Ready(reviewSheet()), onBack = {})
            else UserTimesheetsContent(
                PageState.Ready(UserTimesheets("2026-12-08", true, emptyList(), listOf(ollie), emptyList())),
                UserTimesheetsTab.Signed, "Europe/London", onTab = {}, onBack = {}, onOpen = {},
            )
        }
        rule.onNodeWithText("Email and export sends timesheet PDFs to your email for filing.", substring = true).assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("iPhone app or the website", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        review = true
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.help"))
        rule.onNodeWithTag("pay.review.help").assertTextContains("when you sign off", substring = true)
    }

    @Test fun aSheetShowsEntriesAndSignaturesReadOnly() {
        val sheet = SheetDetail(
            documentId = "timesheet_ollie_1", personName = "Ollie Op", startDayKey = "2026-11-30", endDayKey = "2026-12-06", revisionLabel = "",
            exists = true, bucket = "awaiting", operativeSigned = true, operativeSignedBy = "Ollie Op", operativeSignedDayKey = "2026-12-07",
            managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true, priceWork = emptyList(),
            expenses = listOf(SheetEntry("e1", "Fuel", "", "2026-12-02", "£20.00", "approved")),
            labourTotal = null, extrasTotal = null, total = null, managerNote = null, listTitles = TimesheetEntryListTitles("Price Work", "Expenses (after review)"),
        )
        rule.setContent { SheetContent(PageState.Ready(sheet), onBack = {}) }
        rule.onNodeWithTag("pay.sheet.operativeSigned").assertIsDisplayed()
        // The headings are the rulebook's (`timesheetEntryListTitles`), as on the person's own sheet.
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasText("Expenses (after review)", ignoreCase = true))
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.expenses.e1"))
        rule.onNodeWithTag("pay.sheet.expenses.e1.amount").assertIsDisplayed()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.signedBy"))
        rule.onNodeWithText("Signed by Ollie Op on 7 Dec 2026").assertIsDisplayed()
    }

    /** Parity A66: signed, and its bookings changed since. "Pending" would say it waits for the line manager (iOS `statusPillCore`). */
    @Test fun aSheetBackWithThePersonSaysSignAgainNotPending() {
        val words = "Bookings changed — sign again"
        var sheet by mutableStateOf(reviewSheet().copy(signAgain = words))
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(sheet), onBack = {}) }) { condition ->
            sheet = reviewSheet().copy(signAgain = words)
            rule.waitForIdle()
            rule.onNodeWithTag("pay.sheet.status").assertUsable()
            rule.assertTextsMatchIosLimit("pay.sheet.status", lines = 1, ellipsis = true)
            rule.onNode(hasText(words) and hasAnyAncestor(hasTestTag("pay.sheet.status")), useUnmergedTree = true).assertExists()
            rule.onNodeWithText("Pending", useUnmergedTree = true).assertDoesNotExist()
            if (condition.dark) rule.textOf("pay.sheet.status").assertStandsOutInDark()
            // Otherwise the signature pill stands alone, as on the iPhone (`statusLine`).
            sheet = reviewSheet()
            rule.waitForIdle()
            rule.onNodeWithTag("pay.sheet.operativeSigned").assertUsable()
            rule.onNodeWithTag("pay.sheet.status").assertDoesNotExist()
            rule.onNodeWithText("Pending", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    /** Known issue #575: their older login's sheet opened from User timesheets has no button to sign, and says where to sign it. */
    @Test fun aSheetUnderAnOlderLoginSaysWhereToSign() {
        val sheet = SheetDetail(
            documentId = "timesheet_old_1", personName = "Ollie Op", startDayKey = "2026-11-30", endDayKey = "2026-12-06", revisionLabel = "",
            exists = true, bucket = "awaiting", operativeSigned = false, operativeSignedBy = "", operativeSignedDayKey = null,
            managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true, priceWork = emptyList(),
            expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, signElsewhere = true,
        )
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(sheet), onBack = {}) }) {
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.signElsewhere"))
            rule.onNodeWithTag("pay.sheet.signElsewhere", useUnmergedTree = true).assertUsable().assertTextNotCut()
            rule.onNodeWithTag("pay.sheet.sign").assertDoesNotExist()
        }
    }

    /** Review Timesheet (A67): a reviewer of a sheet the person signed, as the rulebook answered it. */
    private fun reviewSheet(canDecide: Boolean = true, managerSigned: Boolean = false, held: Boolean = false) = SheetDetail(
        documentId = "timesheet_ollie_1", personName = "Ollie Op", startDayKey = "2026-11-30", endDayKey = "2026-12-06", revisionLabel = "",
        exists = true, bucket = if (managerSigned) "signed" else "awaiting", operativeSigned = true, operativeSignedBy = "Ollie Op", operativeSignedDayKey = "2026-12-07",
        managerSigned = managerSigned, managerSignedBy = if (managerSigned) "Mia Manager" else "", managerSignedDayKey = if (managerSigned) "2026-12-08" else null,
        payVisible = true,
        priceWork = listOf(
            SheetEntry("p1", "Extra wall", "", "2026-12-04", "£100.00", "pending", kind = "priceWork", jobNumber = "J-2", agreedManagerName = "Mia", decidedAmount = "£100.00"),
        ),
        expenses = listOf(
            SheetEntry("e1", "Parking", "NCP", "2026-12-05", "£12.50", "declined", kind = "expense", jobNumber = "J-1", evidenceCount = "1 piece of evidence", decidedAmount = "£0.00"),
        ),
        labourTotal = null, extrasTotal = null, total = null, managerNote = null,
        review = SheetReview(SheetReviewer(reviewer = true, subjectSelfSigned = false), canDecide, heldForBookingCheck = held),
    )

    @Test fun aSheetWithASignedBookingsRecordHoldsTheDecisionsBackAndSaysWhy() {
        rule.setContent { SheetContent(PageState.Ready(reviewSheet(canDecide = false, held = true)), onBack = {}) }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.heldForBookingCheck"))
        rule.onNodeWithTag("pay.review.heldForBookingCheck").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithTag("pay.review.expenses.e1.approve").fetchSemanticsNodes().size)
        // Not deciding: the decision label shows, pending as "Awaiting review" (iOS `TimesheetManagerDecision.label`).
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.priceWork.p1"))
        rule.onNodeWithText("Awaiting review").assertIsDisplayed()
    }

    @Test fun aReviewerApprovesAndDeclinesEntriesButCannotEditOrSignOffYet() {
        val decided = mutableListOf<Pair<String, String>>()
        rule.setContent { SheetContent(PageState.Ready(reviewSheet()), onBack = {}, review = SheetReviewActions { entry, decision -> decided += entry.id to decision }) }
        rule.onNodeWithText("Review Timesheet").assertIsDisplayed()
        rule.onNodeWithTag("pay.review.help").assertIsDisplayed()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.expenses.e1"))
        rule.onNodeWithText("Expenses — review required".uppercase()).assertIsDisplayed()
        rule.onNodeWithText("5 Dec 2026 · J-1 · 1 piece of evidence").assertIsDisplayed()
        rule.onNodeWithTag("pay.review.expenses.e1.approve").performClick()
        // These rows were given no amount (pay hidden from the reviewer), so there is no ⚙ (known issue #797).
        rule.onNodeWithTag("pay.review.expenses.e1.edit").assertDoesNotExist()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.priceWork.p1"))
        rule.onNodeWithText("Agreed with: Mia · 4 Dec 2026 · J-2").assertIsDisplayed()
        rule.onNodeWithTag("pay.review.priceWork.p1.decline").performClick()
        assertEquals(listOf("e1" to "approved", "p1" to "declined"), decided)
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.signOffNotReady"))
        rule.onNodeWithTag("pay.review.pending").assertIsDisplayed()
        // Signing off is not on Android yet: no button, only where to do it.
        rule.onNodeWithTag("pay.review.signOff").assertDoesNotExist()
        rule.onNodeWithTag("pay.review.signOffNotReady").assertIsDisplayed()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.managerSignatureBox"))
        rule.onNodeWithTag("pay.review.managerSignatureBox").assertIsDisplayed()
    }

    /** iOS `RulebookDates.dateTime`: each signature says the day and the time, in the organisation's zone (July: 08:00 UTC is 09:00 in London). */
    @Test fun aSignatureSaysWhenItWasSigned() {
        val signed = reviewSheet(canDecide = false, managerSigned = true).copy(operativeSignedAtMs = 1_783_411_200_000.0, managerSignedAtMs = 1_783_497_600_000.0, timeZone = "Europe/London")
        rule.setContent { SheetContent(PageState.Ready(signed), onBack = {}) }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.managerSigned"))
        rule.onNodeWithTag("pay.review.operativeSigned").assertTextContains("Ollie Op · 7 Jul 2026, 09:00", substring = true)
        rule.onNodeWithTag("pay.review.managerSigned").assertTextEquals("Manager approved: Mia Manager · 8 Jul 2026, 09:00")
    }

    @Test fun aSignedOffSheetOffersNoDecisions() {
        rule.setContent { SheetContent(PageState.Ready(reviewSheet(canDecide = false, managerSigned = true)), onBack = {}) }
        rule.onNodeWithText("Review Timesheet").assertIsDisplayed()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.expenses.e1"))
        assertEquals(0, rule.onAllNodesWithTag("pay.review.expenses.e1.approve").fetchSemanticsNodes().size)
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.signedOffNote"))
        rule.onNodeWithText("Signed off. Once exported it never changes; a later correction is made as a revision.").assertIsDisplayed()
        rule.onNodeWithText("Manager approved: Mia Manager · 8 Dec 2026").assertIsDisplayed()
    }

    /** "Signed off" and its note stand on the page with no card round them, as on the iPhone: whole and readable on every phone. */
    @Test fun signedOffHoldsUnderEachPhoneCondition() {
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(reviewSheet(canDecide = false, managerSigned = true)), onBack = {}) }) { condition ->
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.signedOffNote"))
            rule.onNodeWithTag("pay.review.signedOff").assertUsable()
            rule.assertTextsNotCut("pay.review.signedOff")
            if (condition.dark) rule.onNodeWithTag("pay.review.signedOffNote").assertStandsOutInDark()
        }
    }

    @Test fun aSaveRefusalIsShownInTheRulebooksWords() {
        rule.setContent {
            SheetContent(PageState.Ready(reviewSheet()), onBack = {}, review = SheetReviewActions(SheetReviewUi(message = "Connect to the internet to change this")))
        }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.message"))
        rule.onNodeWithText("Connect to the internet to change this").assertIsDisplayed()
    }

    @Test fun payeClaimsShowTheRowsAndTotal() {
        val claims = PayeClaims("Pat Paye", true, true, listOf(ClaimRow("pw1", "Tiling", "£120.00", "Thu 3 Dec · J-1", "needsReview", "Needs review")), "£120.00", "26 Nov – 25 Dec")
        rule.setContent { PayeClaimsContent(PageState.Ready(claims), "priceWork", onBack = {}) }
        rule.onNodeWithText("Pat Paye · 26 Nov – 25 Dec").assertIsDisplayed()
        rule.onNodeWithText("Tiling").assertIsDisplayed()
        // The pill is inside the clickable claim card, which merges it: its tag is only in the unmerged tree.
        rule.onNodeWithTag("pay.claims.row.pw1.state", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Total £120.00").assertIsDisplayed()
    }

    /** RULEBOOK §26 (1.201.0): the line about price work that ends after the range stands whole under the list, an empty one too; not while some items were not read. */
    @Test fun priceWorkThatEndsLaterIsNamedUnderTheListOnEveryPhone() {
        val words = "“Bathroom tiling on the first floor” ends on Mon 4 Jan, after these dates. It counts in the payrun that day is in."
        var claims by mutableStateOf(PayeClaims("Pat Paye", true, true, emptyList(), "£0.00", "26 Nov – 25 Dec", laterText = words))
        rule.showUnderEachCondition(content = { PayeClaimsContent(PageState.Ready(claims), "priceWork", onBack = {}, words = PageState.Ready(claimWords())) }) {
            rule.onNodeWithTag("pay.claims.page").performScrollToNode(hasTestTag("pay.claims.later"))
            rule.onNodeWithText(words).assertIsDisplayed()
            rule.assertTextsNotCut("pay.claims.later")
        }
        claims = claims.copy(missing = NotRead.FAILED)
        rule.waitForIdle()
        rule.onNodeWithTag("pay.claims.later").assertDoesNotExist()
    }

    /** ✕ and ✓ keep their size beside "Crossed (not saved)" and why an item is left out. Before, on a small phone the words left ✓ no room. */
    @Test fun aReviewersMarksKeepTheirSizeWhateverIsSaidBesideThemOnEveryPhone() {
        val decided = mutableListOf<String>()
        val claims = PayeClaims(
            "Pat Paye", true, true, listOf(ClaimRow("pw1", "Tiling", "£120.00", "Thu 3 Dec · J-1", "needsReview", "Needs review")), "£120.00", "26 Nov – 25 Dec", reviewer = true,
        )
        val ui = ClaimsUi(decisions = mapOf("pw1" to "rejected"), outcomeLabels = mapOf("pw1" to "Not theirs — left out."))
        rule.showUnderEachCondition(content = {
            PayeClaimsContent(
                PageState.Ready(claims), "priceWork", onBack = {}, words = PageState.Ready(claimWords()), ui = ui,
                actions = ClaimActions(onDecide = { id, decision -> decided += "$id:$decision" }),
            )
        }) {
            rule.onNodeWithTag("pay.claims.page").performScrollToNode(hasTestTag("pay.claims.row.pw1"))
            rule.assertTextsNotCut("pay.claims.row.pw1")
            // The colour alone says which is chosen, so TalkBack says it (known issue #1332).
            rule.onNodeWithTag("pay.claims.row.pw1.reject").assertIsSelected()
            rule.onNodeWithTag("pay.claims.row.pw1.approve").assertIsNotSelected()
            // Squeezed, a button keeps its height and loses its width.
            listOf("reject", "approve").forEach { mark ->
                val button = rule.onNodeWithTag("pay.claims.row.pw1.$mark").assertUsable()
                val size = button.fetchSemanticsNode().size
                assertEquals("pay.claims.row.pw1.$mark in $it", size.height, size.width)
                button.performClick()
            }
        }
        assertEquals(PhoneCondition.entries.flatMap { listOf("pw1:rejected", "pw1:approved") }, decided)
    }

    private fun claimWords() = ClaimWords(
        "Add Price Work", "Generate price work report", "Amount", "Approve", "Edit", "Delete", "Save changes", "Delete this item?",
        "Saving changes sends it back to Needs review.", "They are not notified.", "Job number", "Evidence", "Photos and PDFs.",
        "Take photo", "Choose photo", "Add site audit", "Add file", "A frozen copy", "Receipt noted", "No evidence", "Up to 20.",
        "Not drawn", "Unreadable", emptyMap(), emptyMessage = "No price work in this range.",
    )

    /**
     * Row 1782: items of theirs may be missing. What was read shows, but no total, and Approve and Generate wait. Only the phone's
     * own copy, without a signal, stands as it is.
     */
    @Test fun claimsThatMayMissSomeHaveNoTotalAndNoReport() {
        val whole = PayeClaims(
            "Pat Paye", true, true, listOf(ClaimRow("pw1", "Tiling", "£120.00", "Thu 3 Dec · J-1", "needsReview", "Needs review")),
            "£120.00", "26 Nov – 25 Dec", writable = true, reviewer = true, reportReady = true, currency = "GBP",
        )
        val plan = JsonObject(mapOf("writes" to JsonArray(listOf(JsonObject(emptyMap())))))
        var shown by mutableStateOf(whole.copy(missing = NotRead.FAILED))
        var online by mutableStateOf(true)
        rule.setContent {
            WithSignal(online) { PayeClaimsContent(PageState.Ready(shown), "priceWork", onBack = {}, words = PageState.Ready(claimWords()), ui = ClaimsUi(plan = plan)) }
        }
        fun at(tag: String): SemanticsNodeInteraction {
            rule.onNodeWithTag("pay.claims.page").performScrollToNode(hasTestTag(tag))
            return rule.onNodeWithTag(tag)
        }
        at("pay.claims.row.pw1").assertIsDisplayed()
        at("pay.claims.notRead").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.total").assertDoesNotExist()
        at("payeClaims.list.approve").assertIsNotEnabled()
        at("payeClaims.list.generate").assertIsNotEnabled()
        shown = whole.copy(missing = NotRead.WAITING)
        rule.waitForIdle()
        at("pay.claims.loading").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.total").assertDoesNotExist()
        at("payeClaims.list.generate").assertIsNotEnabled()
        online = false
        rule.waitForIdle()
        at("pay.claims.total").assertTextEquals("Total £120.00")
        at("payeClaims.list.approve").assertIsNotEnabled()
        at("payeClaims.list.generate").assertIsNotEnabled()
        online = true
        shown = whole
        rule.waitForIdle()
        rule.onNodeWithTag("pay.claims.notRead").assertDoesNotExist()
        at("pay.claims.total").assertTextEquals("Total £120.00")
        at("payeClaims.list.approve").assertIsEnabled()
        at("payeClaims.list.generate").assertIsEnabled()
        // None in the range among what was read: not "no price work".
        shown = whole.copy(rows = emptyList(), missing = NotRead.FAILED)
        rule.waitForIdle()
        at("pay.claims.notRead").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.empty").assertDoesNotExist()
    }

    @Test fun offlineClaimActionsAreGreyedOutWithTheRulebooksMessage() {
        val claims = PayeClaims(
            "Pat Paye", true, true, listOf(ClaimRow("pw1", "Tiling", "£120.00", "Thu 3 Dec · J-1", "needsReview", "Needs review", editable = true)),
            "£120.00", "26 Nov – 25 Dec", writable = true, reportReady = true, currency = "GBP",
        )
        val words = claimWords()
        val offline = "Connect to the internet to change this"
        val ui = ClaimsUi(blocked = listOf(PayeClaimActions.SAVE, PayeClaimActions.REVIEW, PayeClaimActions.REPORT).associateWith { offline })
        rule.setContent { PayeClaimsContent(PageState.Ready(claims), "priceWork", onBack = {}, words = PageState.Ready(words), ui = ui) }
        rule.onNode(hasTestTag("pay.claims.page")).performScrollToNode(hasTestTag("payeClaims.list.generate"))
        rule.onNodeWithTag("payeClaims.list.add").assertIsNotEnabled()
        rule.onNodeWithTag("payeClaims.list.generate").assertIsNotEnabled()
        rule.onNode(hasTestTag("pay.claims.page")).performScrollToNode(hasTestTag("pay.claims.offline"))
        rule.onNodeWithText(offline).assertIsDisplayed()
    }

    /** `PAYE_PAGES_COPY` as the rulebook has it. */
    private val pagesCopy get() = PayePagesCopy(
        "Current PAYE payrun", "Past PAYE payruns", "Custom date range", "No past PAYE payruns yet.", "Start", "End", "Saved overtime reports",
        "Saved reports for this range", "Saved reports could not be loaded.", "saving…", "Checking for changes…",
        "We could not check whether bookings have changed since these reports were made. You can still download them.", "Waiting for approval",
    )

    private val payeRanges get() = PayRanges(
        "Pat Paye", visible = true, paye = true,
        current = PayRange("2026-11-26", "2026-12-25", "26 Nov – 25 Dec", label = "PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec"),
        past = listOf(PayRange("2026-10-26", "2026-11-25", "26 Oct – 25 Nov", paidText = "Paid 25 Nov")),
        notSetMessage = "Ask an admin to set the PAYE payday",
        words = pagesCopy,
        todayKey = "2026-12-08",
    )

    /** Their own price work or expenses: a fourth tile opens the current payrun with the form; greyed, with why, while no payday is set. */
    @Test fun theirOwnClaimsHaveAnAddTile() {
        val opened = mutableListOf<String>()
        val own = payeRanges.copy(mine = true, addLabels = mapOf("priceWork" to "Add Price Work", "expense" to "Add Expense"))
        var ranges by mutableStateOf(own)
        var kind by mutableStateOf("priceWork")
        rule.setContent { PayRangesContent(PageState.Ready(ranges), kind, onBack = {}, onRange = { _, _ -> }, onAdd = { s, e -> opened += "$s..$e" }) }
        rule.onNodeWithText("Add Price Work").assertIsDisplayed()
        rule.onNodeWithTag("payeClaims.range.add").performClick()
        assertEquals(listOf("2026-11-26..2026-12-25"), opened)
        kind = "expense"
        ranges = own.copy(current = null)
        rule.onNodeWithText("Add Expense").assertIsDisplayed()
        rule.onNodeWithTag("payeClaims.range.add").performClick()
        assertEquals("nothing to add to without a payday", 1, opened.size)
        rule.onNodeWithTag("pay.ranges.page").performScrollToNode(hasTestTag("pay.ranges.add.noPayday"))
        rule.onNodeWithTag("pay.ranges.add.noPayday").assertIsDisplayed()
        // Not on overtime, nor on somebody else's page.
        kind = "overtime"
        rule.onNodeWithTag("payeClaims.range.add").assertDoesNotExist()
        kind = "expense"
        ranges = own.copy(mine = false)
        rule.onNodeWithTag("payeClaims.range.add").assertDoesNotExist()
    }

    private val timesheetClaims = TimesheetClaims(
        listOf(
            TimesheetClaim(
                "s1|e1", "Extra wall", "£200.00", "16 Nov – 18 Nov", "J-1", "Mia Manager", "approved", "1 piece of evidence", "Second fix, block B",
                listOf(JsonObject(mapOf("name" to JsonPrimitive("Plant room"), "path" to JsonPrimitive("a/b.pdf"), "kind" to JsonPrimitive("personalSiteAudit")))),
            ),
            TimesheetClaim("s1|e2", "Skirting", "£10.00", "16 Nov", "—", "", "pending", "", "", receiptOnlyNoted = true),
        ),
        "£210.00",
    )

    /** A self-employed person's price work: the entries on their timesheets, read only, with the files they attached. */
    @Test fun aSelfEmployedPersonsClaimsAreTheirTimesheetEntries() {
        val opened = mutableListOf<String>()
        val claims = PayeClaims("Sam Self", true, false, emptyList(), null, "1 Nov – 30 Nov", timesheets = timesheetClaims)
        var shown by mutableStateOf(claims)
        rule.setContent {
            PayeClaimsContent(PageState.Ready(shown), "priceWork", onBack = {}, words = PageState.Ready(claimWords()), actions = ClaimActions(onViewFile = { opened += listOf(it.ref, it.title, it.noun) }))
        }
        // iOS says who is self-employed on the ranges page only.
        rule.onNodeWithTag("pay.claims.selfEmployed").assertDoesNotExist()
        rule.onNodeWithTag("pay.claims.timesheets.0.line", useUnmergedTree = true)
            .assertTextEquals("16 Nov – 18 Nov · J-1 · Agreed by Mia Manager · Timesheet: approved · 1 piece of evidence")
        rule.onNodeWithTag("pay.claims.timesheets.0.figure", useUnmergedTree = true).assertTextEquals("£200.00")
        rule.onNodeWithTag("pay.claims.timesheets.0.evidence.0").assertTextContains("Plant room", substring = true).performClick()
        assertEquals("under iOS's title, not the file's name", listOf("a/b.pdf", "Evidence", "evidence"), opened)
        rule.onNodeWithTag("pay.claims.page").performScrollToNode(hasTestTag("pay.claims.timesheets.1.receipt"))
        rule.onNodeWithTag("pay.claims.timesheets.1.receipt", useUnmergedTree = true).assertTextEquals("Receipt noted")
        rule.onNodeWithTag("pay.claims.page").performScrollToNode(hasTestTag("pay.claims.timesheets.total"))
        rule.onNodeWithTag("pay.claims.timesheets.total").assertTextContains("£210.00", substring = true)
        // A sheet of theirs was not read (row 1782): what is here shows, without a total.
        shown = claims.copy(missing = NotRead.FAILED)
        rule.waitForIdle()
        rule.onNodeWithTag("pay.claims.page").performScrollToNode(hasTestTag("pay.claims.timesheets.notRead"))
        rule.onNodeWithTag("pay.claims.timesheets.total").assertDoesNotExist()
        shown = claims
        rule.waitForIdle()
        listOf("payeClaims.list.add", "payeClaims.list.generate", "payeClaims.list.approve").forEach { rule.onNodeWithTag(it).assertDoesNotExist() }
        shown = claims.copy(timesheets = TimesheetClaims(emptyList(), "£0.00"))
        rule.onNodeWithTag("pay.claims.timesheets.empty").assertIsDisplayed()
        rule.onNodeWithText("No price work in this range.").assertIsDisplayed()
        shown = claims.copy(timesheets = TimesheetClaims(emptyList(), null, failed = true))
        rule.onNodeWithTag("pay.claims.timesheets.failed").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.timesheets.empty").assertDoesNotExist()
    }

    /** With nothing on the page and no words for it, it says the rules did not load and asks again: never a blank page. */
    @Test fun anEmptyClaimsPageWithoutItsWordsAsksAgain() {
        var asked = 0
        val paye = PayeClaims("Pat Paye", true, true, emptyList(), null, "26 Nov – 25 Dec")
        var shown by mutableStateOf(paye)
        rule.setContent {
            PayeClaimsContent(PageState.Ready(shown), "priceWork", onBack = {}, words = PageState.RulesUnavailable, actions = ClaimActions(onRetryWords = { asked++ }))
        }
        rule.onNodeWithTag("pay.claims.words.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.empty").assertDoesNotExist()
        rule.onNodeWithTag("pay.claims.words.retry").performClick()
        assertEquals(1, asked)
        // A self-employed person's page, from their timesheets.
        shown = PayeClaims("Sam Self", true, false, emptyList(), null, "1 Nov – 30 Nov", timesheets = TimesheetClaims(emptyList(), "£0.00"))
        rule.onNodeWithText("Sam Self", substring = true).assertExists()
        rule.onNodeWithTag("pay.claims.words.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.timesheets.empty").assertDoesNotExist()
        rule.onNodeWithTag("pay.claims.words.retry").performClick()
        assertEquals(2, asked)
    }

    /** iOS `PayeClaimsSectionView`: the note is on the ranges page, not on Past payruns or Custom date range. */
    @Test fun aSelfEmployedPersonsNoteIsOnTheRangesPageOnly() {
        val self = PageState.Ready(payeRanges.copy(paye = false))
        var page by mutableStateOf(0)
        rule.setContent {
            when (page) {
                0 -> PayRangesContent(self, "priceWork", onBack = {}, onRange = { _, _ -> })
                1 -> PastPayrunsContent(self, "priceWork", onBack = {}, onRange = { _, _ -> })
                else -> PayCustomRangeContent(self, "priceWork", "2026-12-08", "2026-12-08", "8 Dec", "8 Dec", PageState.Ready("View Price work"), rulesMissing = false, onStart = {}, onEnd = {}, onView = {}, onBack = {})
            }
        }
        rule.onNodeWithTag("pay.ranges.selfEmployed").assertIsDisplayed()
        page = 1
        rule.onNodeWithTag("pay.past.page").assertIsDisplayed()
        rule.onNodeWithTag("pay.past.selfEmployed").assertDoesNotExist()
        page = 2
        rule.onNodeWithTag("pay.custom.page").assertIsDisplayed()
        rule.onNodeWithTag("pay.custom.selfEmployed").assertDoesNotExist()
    }

    /** The timesheet entries, the Add tile and the saved reports under the largest text, dark mode and a small phone. */
    @Test fun theClaimPagesStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var page by mutableStateOf(0)
        val claims = PayeClaims("Sam Self", true, false, emptyList(), null, "1 Nov – 30 Nov", timesheets = timesheetClaims)
        val own = payeRanges.copy(mine = true, addLabels = mapOf("priceWork" to "Add Price Work"))
        rule.showUnderEachCondition(content = {
            when (page) {
                0 -> PayeClaimsContent(PageState.Ready(claims), "priceWork", onBack = {}, words = PageState.Ready(claimWords()))
                1 -> PayRangesContent(PageState.Ready(own), "priceWork", onBack = {}, onRange = { _, _ -> })
                else -> PastPayrunsContent(PageState.Ready(own), "priceWork", onBack = {}, onRange = { _, _ -> }, reports = {
                    claimReportItems(PageState.Ready(savedClaimReports), it, wordsMissing = false, ClaimsUi(), onRetry = {}) {}
                })
            }
        }) { condition ->
            fun whole(page: String, tag: String) {
                rule.onNodeWithTag(page).performScrollToNode(hasTestTag(tag))
                rule.assertTextsNotCut(tag)
            }
            page = 0
            rule.waitForIdle()
            whole("pay.claims.page", "pay.claims.timesheets.0")
            whole("pay.claims.page", "pay.claims.timesheets.0.evidence.0")
            if (condition.dark) rule.onNodeWithTag("pay.claims.timesheets.0.line", useUnmergedTree = true).assertStandsOutInDark()
            page = 1
            rule.waitForIdle()
            whole("pay.ranges.page", "payeClaims.range.add")
            rule.onNodeWithTag("payeClaims.range.add").assertUsable()
            page = 2
            rule.waitForIdle()
            whole("pay.past.page", "pay.past.reports.r1")
            rule.onNodeWithTag("pay.past.reports.r1").assertUsable()
        }
    }

    private val savedClaimReports = SavedReports(
        listOf(
            ClaimReportRow("r1", "26 Oct – 25 Nov · £120.00", 2, "11 Dec 2026, 12:00 by Pat Paye", JsonObject(emptyMap()), null),
            ClaimReportRow("r2", "26 Sep – 25 Oct · £80.00", 1, "saving…", JsonObject(emptyMap()), null),
        ),
    )

    /** "SAVED REPORTS" on Past PAYE payruns: only the report being made says "Making PDF…"; none can be tapped meanwhile. */
    @Test fun savedClaimReportsShareTheirPdf() {
        val shared = mutableListOf<String>()
        var ui by mutableStateOf(ClaimsUi())
        var saved by mutableStateOf(savedClaimReports)
        var missing by mutableStateOf(false)
        rule.setContent {
            PastPayrunsContent(PageState.Ready(payeRanges.copy(past = emptyList())), "priceWork", onBack = {}, onRange = { _, _ -> }, reports = { copy ->
                claimReportItems(PageState.Ready(saved), copy, missing, ui, onRetry = { missing = false }) { shared += it.id }
            })
        }
        rule.onNodeWithText("2 item(s) · made 11 Dec 2026, 12:00 by Pat Paye · Share PDF").assertIsDisplayed()
        rule.onNodeWithText("1 item(s) · made saving… · Share PDF").assertIsDisplayed()
        rule.onNodeWithTag("pay.past.reports.r1").performClick()
        assertEquals(listOf("r1"), shared)
        ui = ClaimsUi(busy = true, sharing = "r1")
        rule.onNodeWithText("Making PDF…").assertIsDisplayed()
        rule.onNodeWithText("1 item(s) · made saving… · Share PDF").assertIsDisplayed()
        rule.onNodeWithTag("pay.past.reports.r2").assertIsNotEnabled()
        ui = ClaimsUi()
        missing = true
        rule.onNodeWithTag("pay.past.reports.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("pay.past.reports.r1").assertDoesNotExist()
        rule.onNodeWithTag("pay.past.reports.retry").performClick()
        rule.onNodeWithTag("pay.past.reports.r1").assertIsDisplayed()
        saved = SavedReports(emptyList(), failed = true)
        rule.onNodeWithText("Saved reports could not be loaded.").assertIsDisplayed()
    }

    /** G71 / G73: the ranges page has iOS's three tiles; Past PAYE payruns and Custom date range open their own pages. */
    @Test fun theRangesPageHasTheThreeTiles() {
        val opened = mutableListOf<String>()
        rule.setContent {
            PayRangesContent(PageState.Ready(payeRanges), "overtime", onBack = {}, onRange = { s, _ -> opened += s }, onPast = { opened += "past" }, onCustom = { opened += "custom" })
        }
        rule.onNodeWithTag("overtime.range.current").performClick()
        rule.onNodeWithTag("overtime.range.past").performClick()
        rule.onNodeWithTag("overtime.range.custom").performClick()
        assertEquals(listOf("2026-11-26", "past", "custom"), opened)
        // The payruns are no longer listed inline.
        rule.onNodeWithText("26 Oct – 25 Nov").assertDoesNotExist()
    }

    /** iOS `disabled: current == nil && past.isEmpty`: with no payday, Past PAYE payruns does nothing; Custom date range still works. */
    /** iOS: the greyed Past PAYE payruns tile still opens its page (it says why); only Current does nothing. */
    @Test fun withNoPaydayCurrentDoesNothing() {
        val opened = mutableListOf<String>()
        val none = payeRanges.copy(current = null, past = emptyList())
        rule.setContent { PayRangesContent(PageState.Ready(none), "expense", onBack = {}, onRange = { _, _ -> opened += "range" }, onPast = { opened += "past" }, onCustom = { opened += "custom" }) }
        rule.onNodeWithText("Ask an admin to set the PAYE payday").assertIsDisplayed()
        rule.onNodeWithTag("overtime.range.current").performClick()
        rule.onNodeWithTag("overtime.range.past").performClick()
        rule.onNodeWithTag("overtime.range.custom").performClick()
        assertEquals(listOf("past", "custom"), opened)
    }

    @Test fun pastPayrunsShowTheRulebooksDays() {
        val opened = mutableListOf<Pair<String, String>>()
        rule.setContent { PastPayrunsContent(PageState.Ready(payeRanges), "overtime", onBack = {}, onRange = { s, e -> opened += s to e }) }
        rule.onNodeWithText("Past PAYE payruns").assertIsDisplayed()
        rule.onNodeWithText("26 Oct – 25 Nov").assertIsDisplayed()
        rule.onNodeWithText("Paid 25 Nov").assertIsDisplayed()
        rule.onNodeWithTag("overtime.range.past.2026-10-26").performClick()
        assertEquals(listOf("2026-10-26" to "2026-11-25"), opened)
    }

    /** iOS: "No past PAYE payruns yet." with a payday; without one, `PAYE_PAYDAY_NOT_SET_MESSAGE`. */
    @Test fun noPastPayrunsSaysWhy() {
        var ranges by mutableStateOf(payeRanges.copy(past = emptyList()))
        rule.setContent { PastPayrunsContent(PageState.Ready(ranges), "priceWork", onBack = {}, onRange = { _, _ -> }) }
        rule.onNodeWithText("No past PAYE payruns yet.").assertIsDisplayed()
        ranges = ranges.copy(current = null)
        rule.onNodeWithText("Ask an admin to set the PAYE payday").assertIsDisplayed()
    }

    /** G73: "SAVED OVERTIME REPORTS" rows share their PDF; a failed read says iOS's "Saved reports could not be loaded." */
    @Test fun savedOvertimeReportsListUnderThePayruns() {
        val shared = mutableListOf<String>()
        val rows = JsonObject(mapOf("totalValue" to JsonPrimitive("2.5h")))
        var saved by mutableStateOf(SavedReports(listOf(OvertimeReportItem("r1", "26 Oct – 25 Nov", rows, "8 Dec 2026, 10:00 by Pat Paye", check = OvertimeReportCheck.UpToDate))))
        rule.setContent {
            PastPayrunsContent(PageState.Ready(payeRanges.copy(past = emptyList())), "overtime", onBack = {}, onRange = { _, _ -> }, reports = {
                overtimeReportItems(PageState.Ready(saved), it, busy = false, shareFailed = false) { shared += it.toString() }
            })
        }
        rule.onNodeWithText("SAVED OVERTIME REPORTS").assertIsDisplayed()
        rule.onNodeWithText("2.5h overtime · 8 Dec 2026, 10:00 by Pat Paye · Share PDF").assertIsDisplayed()
        rule.onNodeWithTag("pay.past.reports.r1").performClick()
        assertEquals(1, shared.size)
        rule.onNodeWithTag("pay.past.reports.failed").assertDoesNotExist()
        saved = SavedReports(emptyList(), failed = true)
        rule.onNodeWithText("Saved reports could not be loaded.").assertIsDisplayed()
        rule.onNodeWithText("SAVED OVERTIME REPORTS").assertDoesNotExist()
    }

    /**
     * Known issue 980 (1): the phone is turned while a report is being made. It is made again and shared, once. Fails without the
     * fix: what was asked for went with the page as it was drawn, so Share had to be pressed again.
     */
    @Test fun aReportStillBeingMadeIsNotLostWhenThePhoneIsTurned() {
        val report = OvertimeReportItem("r1", "26 Oct – 25 Nov", JsonObject(emptyMap()), "8 Dec 2026, 10:00", start = "2026-10-26", end = "2026-11-25", check = OvertimeReportCheck.UpToDate)
        val sharing = MutableStateFlow(OvertimeReportSharing())
        val made = mutableListOf<CompletableDeferred<File?>>()
        val tester = StateRestorationTester(rule)
        var here by mutableStateOf(true)
        var turning = true
        val phone = rule.runOnUiThread { object : Activity() { override fun isChangingConfigurations() = turning } }
        tester.setContent {
            CompositionLocalProvider(LocalActivity provides phone) {
                if (here) PastPayrunsContent(PageState.Ready(payeRanges.copy(past = emptyList())), "overtime", onBack = {}, onRange = { _, _ -> },
                    reports = rememberOvertimeReportItems(PageState.Ready(SavedReports(listOf(report))), sharing) { asked ->
                        assertEquals("2026-10-26" to "2026-11-25", asked.start to asked.end)
                        CompletableDeferred<File?>().also { made += it }.await()
                    })
            }
        }
        rule.onNodeWithTag("pay.past.reports.r1").performClick()
        rule.waitForIdle()
        assertEquals(1, made.size)
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("begun again", 2, made.size)
        rule.runOnIdle { made.last().complete(null) }
        rule.onNodeWithTag("pay.past.reports.shareFailed").assertIsDisplayed()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("answered: not again", 2, made.size)
        // The next press is a new try, and what was said goes.
        rule.onNodeWithTag("pay.past.reports.r1").performClick()
        rule.onNodeWithTag("pay.past.reports.shareFailed").assertDoesNotExist()
        assertEquals(3, made.size)
        // A range opened before it is made, and Back: no share sheet by itself, and Share is there to press.
        turning = false
        here = false
        rule.waitForIdle()
        here = true
        rule.waitForIdle()
        assertEquals("another page was opened: not wanted any more", 3, made.size)
        rule.onNodeWithTag("pay.past.reports.r1").performClick()
        rule.waitForIdle()
        assertEquals(4, made.size)
    }

    /**
     * 1.194.2 (`overtimeReportCheck`), as on the range's own page: "Out of date" under a report; one still being checked waits and says
     * so; one that could not be checked is shared as before, with a sentence above the list.
     */
    @Test fun aSavedOvertimeReportSaysWhetherItStillMatchesOnEveryPhone() {
        val shared = mutableListOf<String>()
        fun report(id: String, check: OvertimeReportCheck) =
            OvertimeReportItem(id, "26 Oct – 25 Nov", JsonObject(mapOf("totalValue" to JsonPrimitive("2.5h"))), "8 Dec 2026, 10:00", check = check, outOfDateLabel = "Out of date")
        val all = listOf(report("same", OvertimeReportCheck.UpToDate), report("old", OvertimeReportCheck.OutOfDate), report("wait", OvertimeReportCheck.Checking))
        var saved by mutableStateOf(SavedReports(all))
        fun row(id: String) = "pay.past.reports.$id"
        rule.showUnderEachCondition(content = {
            PastPayrunsContent(PageState.Ready(payeRanges.copy(past = emptyList())), "overtime", onBack = {}, onRange = { _, _ -> }, reports = { words ->
                overtimeReportItems(PageState.Ready(saved), words, busy = false, shareFailed = false) { shared += it.id }
            })
        }) {
            fun scrollTo(tag: String) = rule.onNodeWithTag("pay.past.page").performScrollToNode(hasTestTag(tag))
            shared.clear()
            saved = SavedReports(all)
            scrollTo(row("same"))
            rule.onNodeWithTag(row("same")).performClick()
            rule.onNodeWithTag("pay.past.reports.unchecked").assertDoesNotExist()
            scrollTo("pay.past.reports.outOfDate")
            rule.onAllNodesWithTag("pay.past.reports.outOfDate").assertCountEquals(1)
            rule.onNodeWithText("Out of date").assertUsable().assertTextNotCut()
            scrollTo(row("old"))
            rule.onNodeWithTag(row("old")).performClick()
            scrollTo(row("wait"))
            rule.onNodeWithTag("${row("wait")}.subtitle", useUnmergedTree = true).assertTextEquals("2.5h overtime · 8 Dec 2026, 10:00 · Checking for changes…").assertTextNotCut()
            rule.onNodeWithTag(row("wait")).assertIsNotEnabled().performClick()
            assertEquals("$it", listOf("same", "old"), shared)
            // The wait is over, and nobody could say.
            saved = SavedReports(listOf(report("wait", OvertimeReportCheck.Unread)))
            scrollTo("pay.past.reports.unchecked")
            rule.onNodeWithTag("pay.past.reports.unchecked").assertUsable().assertTextNotCut()
                .assertTextEquals("We could not check whether bookings have changed since these reports were made. You can still download them.")
            rule.onAllNodesWithTag("pay.past.reports.outOfDate").assertCountEquals(0)
            scrollTo(row("wait"))
            rule.onNodeWithTag("${row("wait")}.subtitle", useUnmergedTree = true).assertTextEquals("2.5h overtime · 8 Dec 2026, 10:00 · Share PDF")
            rule.onNodeWithTag(row("wait")).performClick()
            assertEquals("$it", listOf("same", "old", "wait"), shared)
        }
    }

    /** G71: Start and End show the rulebook's day words, open the organisation's calendar, and "View …" names the kind. */
    @Test fun theCustomRangeShowsBothDaysAndTheViewButton() {
        var views = 0
        var missing by mutableStateOf(false)
        var label by mutableStateOf<PageState<String>>(PageState.RulesUnavailable)
        rule.setContent {
            PayCustomRangeContent(
                PageState.Ready(payeRanges), "priceWork", "2026-12-08", "2026-12-08", "8 Dec 2026", "8 Dec 2026", label, missing,
                onStart = {}, onEnd = {}, onView = { views++ }, onBack = {}, onRetryLabel = { label = PageState.Ready("View Price work") },
            )
        }
        // 1.188.0 (point 148): the button's words are the rulebook's; without them there is no button, and Try again asks again.
        rule.onNodeWithTag("pay.custom.view").assertDoesNotExist()
        rule.onNodeWithTag("pay.custom.view.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("pay.custom.view.retry").performClick()
        rule.onNodeWithTag("pay.custom.view.rulesUnavailable").assertDoesNotExist()
        rule.onNodeWithText("Custom date range").assertIsDisplayed()
        rule.onNodeWithText("Start").assertIsDisplayed()
        rule.onNodeWithText("End").assertIsDisplayed()
        rule.onNodeWithTag("pay.custom.start.day", useUnmergedTree = true).assertTextEquals("8 Dec 2026")
        rule.onNodeWithText("View Price work").performClick()
        assertEquals(1, views)
        rule.onNodeWithTag("pay.custom.rulesUnavailable").assertDoesNotExist()
        missing = true
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("pay.custom.start").performClick()
        rule.onNodeWithTag("pay.custom.start.cancel").assertIsDisplayed()
    }

    @Test fun theCustomRangeOfSomeoneTheViewerCannotSeeShowsNoDays() {
        rule.setContent {
            PayCustomRangeContent(PageState.Ready(payeRanges.copy(visible = false)), "overtime", null, null, null, null, PageState.Ready("View Overtime"), false, {}, {}, {}, {})
        }
        rule.onNodeWithTag("pay.custom.notVisible").assertIsDisplayed()
        rule.onNodeWithTag("pay.custom.view").assertDoesNotExist()
    }

    @Test fun someoneTheViewerCannotSeeShowsNoLines() {
        rule.setContent { OvertimeLinesContent(PageState.Ready(OvertimeLines("Pat Paye", false, "26 Nov – 25 Dec", emptyList(), "", "", "")), onBack = {}) }
        rule.onNodeWithTag("pay.lines.notVisible").assertIsDisplayed()
    }

    @Test fun theUsersTileWordingFollowsMine() {
        rule.setContent { OvertimeHubContent(PageState.Ready(OvertimeHub(false, true, null, "Overtime", "Mine", "Users")), {}, {}, {}) }
        rule.onNodeWithText("Everyone you can see. Read-only except approvals.").assertIsDisplayed()
    }

    // MARK: Launch checklist 6.7: the largest text, dark mode and a small phone (`PhoneConditions.kt`)

    /** The Timesheets landing: the payment run, the three tiles and the three counts, drawn whole, the tiles pressable. */
    @Test fun theTimesheetsLandingStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val opened = mutableListOf<String>()
        rule.showUnderEachCondition(content = {
            TimesheetsLandingContent(PageState.Ready(landing(showsMine = true).copy(mineChange = OwnSheetChange("", "Changed", "Sign again"))), onBack = {}, onMine = { opened += "mine" }, onOvertime = { opened += "overtime" }, onUsers = { opened += "users" })
        }) { condition ->
            rule.onNodeWithTag("pay.landing.back").assertUsable()
            rule.onNodeWithTag("pay.landing.title").assertUsable().assertTextNotCut()
            // iOS: two lines, shrunk to 70 % first (InvoicingView.swift:271–277).
            rule.onNodeWithTag("pay.landing.run").assertUsable().assertTextMatchesIosLimit(lines = 2, ellipsis = true, iosBreaksLongWords = true)
            listOf("mine", "overtime", "users").forEach { tile ->
                rule.onNodeWithTag("pay.landing.page").performScrollToNode(hasTestTag("pay.landing.$tile"))
                rule.onNodeWithTag("pay.landing.$tile").assertUsable().performClick()
                // iOS `PPMenuRow`: title and subtitle with no line limit (PPMenuComponents.swift:75–82), the detail one
                // line (:89–93).
                rule.onAllNodesWithTag("pay.landing.$tile.detail", useUnmergedTree = true).let { details ->
                    repeat(details.fetchSemanticsNodes().size) { details[it].assertTextMatchesIosLimit(lines = 1, ellipsis = true) }
                }
                rule.assertTextsMatchIosLimit("pay.landing.$tile", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true, except = hasTestTag("pay.landing.$tile.detail"))
            }
            rule.onNodeWithTag("pay.landing.page").performScrollToNode(hasTestTag("pay.landing.mine.changed"))
            rule.onNodeWithTag("pay.landing.mine.changed").assertUsable()
            if (condition.dark) rule.onNode(hasText("Operative Timesheets") and hasAnyAncestor(hasTestTag("pay.landing.users")), useUnmergedTree = true).assertStandsOutInDark()
            listOf("awaiting", "signed", "exported").forEach { count ->
                rule.onNodeWithTag("pay.landing.page").performScrollToNode(hasTestTag("pay.landing.$count"))
                rule.onNodeWithTag("pay.landing.$count").assertUsable()
                // The tile name: iOS `statMiniCard` `lineLimit(2)`, no scale (InvoicingView.swift:574–578), so a word
                // wider than the tile breaks across the two lines and the second ends in "…".
                rule.onNodeWithTag("pay.landing.$count.label", useUnmergedTree = true).assertTextMatchesIosLimit(lines = 2, ellipsis = true, iosBreaksLongWords = true)
                rule.assertTextsNotCut("pay.landing.$count", except = hasTestTag("pay.landing.$count.label"))
            }
        }
        assertEquals(List(PhoneCondition.entries.size) { listOf("mine", "overtime", "users") }.flatten(), opened)
    }

    /** Operative Timesheets: the three count tabs, the section and a person's sheet row, drawn whole and pressable. */
    @Test fun operativeTimesheetsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val opened = mutableListOf<SheetRow>()
        val picked = mutableListOf<UserTimesheetsTab>()
        rule.showUnderEachCondition(content = {
            UserTimesheetsContent(
                PageState.Ready(UserTimesheets("2026-12-08", false, listOf(ollie.copy(lineManager = "Mia Manager")), emptyList(), emptyList())),
                UserTimesheetsTab.Awaiting, "Europe/London", onTab = { picked += it }, onBack = {}, onOpen = { opened += it },
            )
        }) { condition ->
            rule.onNodeWithTag("pay.users.back").assertUsable()
            rule.onNodeWithTag("pay.users.title").assertUsable().assertTextNotCut()
            listOf("awaiting", "signed", "exported").forEach { tab ->
                rule.onNodeWithTag("pay.users.tab.$tab").assertUsable()
                rule.onNodeWithTag("pay.users.stat.$tab").assertUsable()
                // The figure's name: iOS `PPStat` `lineLimit(2)`, no scale (PPDesign/PPHomeComponents.swift:205–208, used at
                // InvoicingView.swift:5514–5518).
                rule.onNodeWithTag("pay.users.stat.$tab.label", useUnmergedTree = true).assertTextMatchesIosLimit(lines = 2, ellipsis = true, iosBreaksLongWords = true)
                rule.assertTextsNotCut("pay.users.stat.$tab", except = hasTestTag("pay.users.stat.$tab.label"))
            }
            rule.onNodeWithTag("pay.users.tab.exported").performClick()
            rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag("pay.users.section.awaiting"))
            rule.assertTextsNotCut("pay.users.section.awaiting")
            rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag("pay.users.row.${ollie.key}"))
            rule.onNodeWithTag("pay.users.row.${ollie.key}").assertUsable().performClick()
            // iOS row (InvoicingView.swift:5240–5258): name, period and line manager with no line limit; "REV N"
            // (SignedTimesheetChangeViews.swift:77–80) no limit; the status one line (`lineLimit(1)`, :5549).
            val status = "pay.users.row.${ollie.key}.status"
            rule.assertTextsMatchIosLimit(status, lines = 1, ellipsis = true)
            rule.assertTextsMatchIosLimit("pay.users.row.${ollie.key}", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true, except = hasAnyAncestor(hasTestTag(status)))
            if (condition.dark) {
                rule.onNode(hasText("Ollie Op") and hasAnyAncestor(hasTestTag("pay.users.row.${ollie.key}")), useUnmergedTree = true).assertStandsOutInDark()
                // "REV 1" in indigo on its 14 % capsule (iOS `TimesheetRevisionBadge`, SignedTimesheetChangeViews.swift:77–82).
                rule.onNodeWithTag("pay.users.row.${ollie.key}.rev", useUnmergedTree = true).assertStandsOutInDark()
            }
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { UserTimesheetsTab.Exported }, picked)
        assertEquals(times, opened.size)
    }

    /** A timesheet: the period and pills, the totals, an expense and the signatures, each drawn whole and reachable. */
    @Test fun aTimesheetStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val sheet = SheetDetail(
            documentId = "timesheet_ollie_1", personName = "Ollie Op", startDayKey = "2026-11-30", endDayKey = "2026-12-06", revisionLabel = "REV 1",
            exists = true, bucket = "awaiting", operativeSigned = true, operativeSignedBy = "Ollie Op", operativeSignedDayKey = "2026-12-07",
            managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true, priceWork = emptyList(),
            expenses = listOf(SheetEntry("e1", "Fuel", "Van to site", "2026-12-02", "£20.00", "approved")),
            labourTotal = "£1,250.00", extrasTotal = "£20.00", total = "£1,270.00", managerNote = null,
            listTitles = TimesheetEntryListTitles("Price Work", "Expenses"), extrasLabel = "Approved extras",
        )
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(sheet), onBack = {}) }) { condition ->
            rule.onNodeWithTag("pay.sheet.back").assertUsable()
            rule.onNodeWithTag("pay.sheet.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("pay.sheet.period").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("pay.sheet.operativeSigned").assertUsable()
            // iOS `statusLine` pill: no line limit, no scale (InvoicingView.swift:8307–8313).
            rule.assertTextsMatchIosLimit("pay.sheet.operativeSigned", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            // It stands alone: iOS shows no pill of the list's here.
            rule.onNodeWithTag("pay.sheet.status").assertDoesNotExist()
            listOf("labour", "extras", "total").forEach { row ->
                rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.$row"))
                rule.onNodeWithTag("pay.sheet.$row").assertUsable()
                rule.assertTextsNotCut("pay.sheet.$row")
            }
            if (condition.dark) rule.onNode(hasText("£1,270.00") and hasAnyAncestor(hasTestTag("pay.sheet.total")), useUnmergedTree = true).assertStandsOutInDark()
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.expenses.e1"))
            rule.onNodeWithTag("pay.sheet.expenses.e1").assertUsable()
            rule.assertTextsNotCut("pay.sheet.expenses.e1")
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.signedBy"))
            rule.onNodeWithTag("pay.sheet.signedBy").assertUsable().assertTextNotCut()
        }
    }

    /** Review Timesheet: the title, an entry with its ✓ ✕ ⚙ and the sign-off button, each drawn whole and reachable. */
    @Test fun reviewTimesheetStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(reviewSheet()), onBack = {}, review = SheetReviewActions()) }) { condition ->
            rule.onNodeWithTag("pay.sheet.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.expenses.e1"))
            rule.onNodeWithTag("pay.review.expenses.e1").assertUsable()
            rule.assertTextsNotCut("pay.review.expenses.e1")
            rule.onNodeWithTag("pay.review.expenses.e1.approve").assertUsable()
            rule.onNodeWithTag("pay.review.expenses.e1.decline").assertUsable()
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.priceWork.p1"))
            rule.onNodeWithTag("pay.review.priceWork.p1").assertUsable()
            rule.assertTextsNotCut("pay.review.priceWork.p1")
            if (condition.dark) rule.onNodeWithTag("pay.review.priceWork.p1.amount").assertStandsOutInDark()
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.review.signOffNotReady"))
            rule.onNodeWithTag("pay.review.signOffNotReady").assertUsable().assertTextNotCut()
        }
    }

    /** The Overtime hub and a person's Overtime / Expenses / Price work tiles: drawn whole and pressable. */
    @Test fun overtimeHubStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val opened = mutableListOf<String>()
        rule.showUnderEachCondition(content = {
            OvertimeHubContent(PageState.Ready(OvertimeHub(true, true, null, "Overtime, Expenses & Price Work", "My Overtime, Expenses & Price Work", "Users")), {}, { opened += "mine" }, { opened += "users" })
        }) { condition ->
            rule.onNodeWithTag("pay.overtime.back").assertUsable()
            // iOS: the bar's one-line title (`OvertimeScreenScaffold`, OvertimeViews.swift:166–167).
            rule.onNodeWithTag("pay.overtime.title").assertUsable().assertTextMatchesIosLimit(lines = 1, ellipsis = true)
            listOf("mine", "users").forEach { tile ->
                rule.onNodeWithTag("pay.overtime.$tile").assertUsable().performClick()
                rule.assertTextsNotCut("pay.overtime.$tile")
            }
            if (condition.dark) rule.textOf("pay.overtime.mine").assertStandsOutInDark()
        }
        assertEquals(List(PhoneCondition.entries.size) { listOf("mine", "users") }.flatten(), opened)
    }

    /**
     * #191 review M1: at normal text on a 360 and a 412 dp phone, the status pill stays beside a person with a long
     * line manager, at the right, as on iOS; the words wrap beside it.
     */
    @Test fun theStatusPillStaysBesideALongRowAtNormalText() {
        val long = ollie.copy(name = "Alexandra Montgomery-Smith", lineManager = "Christopher Whitehead")
        rule.showAtNormalTextOn(content = {
            UserTimesheetsContent(
                PageState.Ready(UserTimesheets("2026-12-08", false, listOf(long), emptyList(), emptyList())),
                UserTimesheetsTab.Awaiting, "Europe/London", onTab = {}, onBack = {}, onOpen = {},
            )
        }) {
            // The row is one clickable node, so its pill is only in the unmerged tree: scroll to the row.
            rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag("pay.users.row.${long.key}"))
            rule.assertBeside(hasText("Christopher Whitehead", substring = true), "pay.users.row.${long.key}.status")
        }
    }

    /**
     * #191 review H1: at normal text the user timesheet row's spacer takes only what the words and the pills leave
     * (SwiftUI's `Spacer`, InvoicingView.swift:5240–5260), and a name that fits stays on one line. On 360, 375 and
     * 412 dp phones the status pill without "REV N" is whole; beside "REV 1" it is held to iOS's own limit, one line
     * then "…" (`lineLimit(1)`, :5549).
     */
    @Test fun aTimesheetRowsPillAndNameAreWholeAtNormalText() {
        val withRev = ollie
        val signed = ollie.copy(key = "ollie|signed", bucket = "signed", revisionLabel = "")
        val notSigned = ollie.copy(key = "ollie|unsigned", bucket = "unsigned", revisionLabel = "")
        // iOS's row (InvoicingView.swift:5240–5263) is `HStack(spacing: 12) { avatar; words; Spacer(); statusPill;
        // chevron }` with no `fixedSize()` or `layoutPriority` on the pill or "REV N". SwiftUI's `HStack` sizes each
        // item once, least flexible first, each offered an equal share of what is left, and never gives room back.
        // With "REV 1" the group (about 129 dp: "REV 1" 45.6, gap 4, pill about 80) is less flexible than the words
        // (116 dp) and is offered half of what is left after the avatar, chevron and gaps (the spacer keeps no minimum
        // here): about 102 dp at 360, 109 at 375 and 127 at 412. Each is under 129, so on every one of these phones
        // its pill ends in "…", as `lineLimit(1)` (:5549) makes the iPhone do. Without "REV N" the pill alone (about
        // 81–96 dp) fits that offer, so it is whole.
        val phones = listOf(DpSize(360.dp, 640.dp), DpSize(375.dp, 667.dp), DpSize(412.dp, 915.dp))
        rule.showAtNormalTextOn(sizes = phones, content = {
            UserTimesheetsContent(
                PageState.Ready(UserTimesheets("2026-12-08", false, listOf(withRev, signed, notSigned), emptyList(), emptyList())),
                UserTimesheetsTab.Awaiting, "Europe/London", onTab = {}, onBack = {}, onOpen = {},
            )
        }) { size ->
            listOf(withRev, signed, notSigned).forEach { row ->
                val tag = "pay.users.row.${row.key}"
                rule.onNodeWithTag("pay.users.page").performScrollToNode(hasTestTag(tag))
                // A failure carries the row's widths, so the CI log shows them (the phone's log is only in the artifact).
                val widths = rowWidths(size, tag)
                try {
                    if (row.revisionLabel.isNotEmpty()) rule.assertTextsMatchIosLimit("$tag.status", lines = 1, ellipsis = true)
                    else rule.assertTextsNotCut("$tag.status")
                    if (row.revisionLabel.isNotEmpty()) rule.assertTextsNotCut("$tag.rev")
                    val name = rule.onNode(hasText("Ollie Op") and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                    assertEquals("$size: \"Ollie Op\" fits, so one line", 1, name.lineCount())
                } catch (failure: AssertionError) {
                    throw AssertionError("${failure.message} [$widths]", failure)
                }
            }
        }
    }

    /**
     * The row's widths, also written to the phone's log (tag "PayRowWidths"): the row, the words, the "REV N" + status
     * group, the "REV N" text and the status pill, and each text's box and natural one-line width, in dp. A record only: no check.
     */
    private fun rowWidths(size: DpSize, tag: String): String {
        val density = rule.density.density
        fun dp(px: Float) = "%.1f".format(px / density)
        val boxes = listOf(tag, "$tag.words", "$tag.group", "$tag.rev", "$tag.status").mapNotNull { t ->
            rule.onAllNodesWithTag(t, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { "$t=${dp(it.boundsInRoot.width)}" }
        }
        val texts = rule.onAllNodes(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().map { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
                val layout = layouts.first()
                "\"${layout.layoutInput.text}\" box ${dp(node.boundsInRoot.width)} natural ${dp(layout.multiParagraph.intrinsics.maxIntrinsicWidth)} lines ${layout.lineCount}"
            }
        val line = "${size.width.value.toInt()} dp phone at normal text: ${(boxes + texts).joinToString("; ")}"
        Log.i("PayRowWidths", line)
        return line
    }

    private fun SemanticsNodeInteraction.lineCount(): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.first().lineCount
    }

    /** Known issue #1410: sheets this phone had never read were "0" and "nothing awaiting". */
    @Test fun userTimesheetsThatWereNotReadAreNotNone() {
        val users = UserTimesheets("2026-12-08", true, emptyList(), emptyList(), emptyList())
        rule.setContent {
            WithSignal(online = false) {
                UserTimesheetsContent(PageState.Ready(users, unread = NotRead.WAITING), UserTimesheetsTab.Awaiting, "Europe/London", onTab = {}, onBack = {}, onOpen = {})
            }
        }
        rule.onNodeWithTag("pay.users.notRead").assertIsDisplayed()
        rule.onNodeWithTag("pay.users.empty").assertDoesNotExist()
        assertEquals("no 0", 3, rule.onAllNodesWithText("–", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** Known issue #1227: claims this phone had never read were "none in this period". */
    @Test fun claimsThatWereNotReadAreNotNone() {
        val claims = PayeClaims("Pat Paye", true, true, emptyList(), "£0.00", "26 Nov – 25 Dec")
        rule.setContent { WithSignal(online = false) { PayeClaimsContent(PageState.Ready(claims, unread = NotRead.WAITING), "priceWork", onBack = {}, words = PageState.Ready(claimWords())) } }
        rule.onNodeWithTag("pay.claims.notRead").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.empty").assertDoesNotExist()
    }
}
