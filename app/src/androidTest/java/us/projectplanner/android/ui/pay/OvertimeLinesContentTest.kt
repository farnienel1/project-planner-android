package us.projectplanner.android.ui.pay

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OvertimeCardView
import us.projectplanner.android.data.OvertimeChoiceLook
import us.projectplanner.android.data.OvertimeCogStart
import us.projectplanner.android.data.OvertimeDeciderLineView
import us.projectplanner.android.data.OvertimeLineItem
import us.projectplanner.android.data.OvertimeLineView
import us.projectplanner.android.data.OvertimePage
import us.projectplanner.android.data.OvertimeReadiness
import us.projectplanner.android.data.OvertimeRequestCard
import us.projectplanner.android.data.OvertimeRequestLineItem
import us.projectplanner.android.data.OvertimeSavedReport
import us.projectplanner.android.data.OvertimeView
import us.projectplanner.android.data.PayLoad
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.OvertimeEarlyWarning
import us.projectplanner.android.rulebook.OvertimeOfflineAction
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.AppEnded
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.LocalAskingAgain
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.scrollIntoReach
import us.projectplanner.android.ui.offline.WithSignal

/**
 * The overtime lines page (iOS `OvertimeLinesView`) with made-up states and no Firebase or rulebook: every word and
 * readiness below stands in for the rulebook's answer, which the page only shows. The taps reach [Recorder], which stands
 * in for [OvertimeController].
 */
@RunWith(AndroidJUnit4::class)
class OvertimeLinesContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Stands in for [OvertimeController]: records each tap; ⚙'s before / after is [previewAnswer]. */
    private class Recorder(val previewAnswer: JsonObject? = null) : OvertimePageActions {
        val calls = mutableListOf<String>()
        /** The rate each ⚙ preview was asked with (null: the organisation's). */
        val previewRates = mutableListOf<Double?>()
        override fun retry() { calls += "retry" }
        override fun tick(item: OvertimeLineItem) { calls += "tick:${item.bookingId}" }
        override fun cross(item: OvertimeLineItem) { calls += "cross:${item.bookingId}" }
        override fun confirmDelete() { calls += "confirmDelete" }
        override fun dismissConfirm() { calls += "dismissConfirm" }
        override fun openCog(item: OvertimeLineItem) { calls += "cog:${item.bookingId}" }
        override fun openDeciderCog(booking: JsonObject, requestLine: JsonObject) { calls += "deciderCog:${requestLine.text("bookingId")}" }
        override suspend fun preview(target: OvertimeCogTarget, start: String, end: String, multiplier: Double?): JsonObject? {
            calls += "preview:$start-$end"
            previewRates += multiplier
            return previewAnswer
        }
        override fun saveCog(start: String, end: String, multiplier: Double?) { calls += "saveCog:$start-$end-$multiplier" }
        override fun cancelCog() { calls += "cancelCog" }
        override fun decide(bookingId: String, kind: String) { calls += "decide:$bookingId:$kind" }
        override fun send() { calls += "send" }
        override fun withdraw(requestId: String) { calls += "withdraw:$requestId" }
        override fun returnRequest(requestId: String) { calls += "return:$requestId" }
        override fun generate() { calls += "generate" }
        override fun generateAnyway() { calls += "generateAnyway" }
        override fun dismissEarly() { calls += "dismissEarly" }
        override fun share(rows: JsonObject) { calls += "share:${(rows["total"] as JsonPrimitive).content}" }
    }

    private fun json(vararg pairs: Pair<String, Any>) = JsonObject(
        pairs.associate { (k, v) -> k to if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v.toString()) },
    )

    private val booking = json("id" to "b1")
    private val line = json(
        "bookingId" to "b1", "collection" to "bookings", "title" to "Evening works", "dayLabel" to "Tue 8 Dec",
        "start" to "17:00", "end" to "19:00", "state" to "draft", "stateLabel" to "Not sent",
    )
    /** As the rulebook words it (`overtimeLineDetailText`), with a change waiting and the working day. */
    private val detail = "Tue 8 Dec · 17:00–19:00 (asked 17:00–18:30) · day 07:30–16:00"
    private val item = OvertimeLineItem(line, booking, "request", detail)
    private val idle = OvertimeChoiceLook("idle", "idle", "idle", false, "2h", null, "", false)
    private val lineView = OvertimeLineView(item, idle, locked = false, gone = false, struck = false, figure = "2h", replacement = null, unsent = false)
    private val labels = OvertimeLabels("Send for approval", "Generate overtime report", "Return overtime", "Out of date", "Total")
    private val allEnabled = OvertimeOfflineAction.ALL.associateWith { ActionGate.Enabled as ActionGate }

    private val pendingCard = OvertimeRequestCard(json("id" to "r1"), "26 Nov – 25 Dec", listOf(OvertimeRequestLineItem(line, booking, true, false, "Changed to 17:00–18:30 at ×1.75: 2h → 1.5h")), emptyList(), title = "Overtime request · 26 Nov – 25 Dec")

    private val unchecked = "We could not check whether bookings have changed since these reports were made. You can still download them."

    private fun minePage(lines: List<OvertimeLineItem> = listOf(item), pending: List<OvertimeRequestCard> = emptyList(), reports: List<OvertimeSavedReport> = emptyList()) = OvertimePage(
        personId = "u1", personName = "Pat Paye", visible = true, mine = true, rangeStart = "2026-11-26", rangeEnd = "2026-12-25",
        rangeTitle = "26 Nov – 25 Dec", lines = lines, totalText = "2h", totalLabel = "Total overtime", emptyMessage = "No overtime in this range.",
        pending = pending, reports = reports, reportsTitle = "Saved reports for this range",
        reportChecking = "Checking for changes…", reportsUnchecked = unchecked,
    )

    private fun mine(
        page: OvertimePage = minePage(),
        submit: OvertimeReadiness? = OvertimeReadiness(true, null),
        generate: OvertimeReadiness? = OvertimeReadiness(true, null),
        gates: Map<String, ActionGate> = allEnabled,
        message: OvertimeMessage? = null,
    ) = OvertimeUi(
        page = PayLoad.Ready(page, offline = false),
        view = OvertimeView(if (page.lines.isEmpty()) emptyList() else listOf(lineView), submit, generate, emptyList()),
        labels = labels,
        gates = gates,
        message = message,
    )

    private fun show(ui: OvertimeUi, actions: Recorder = Recorder(), largeFont: Boolean = false): Recorder {
        rule.setContent {
            if (largeFont) SmallPhoneLargeFont { OvertimeWorkContent(ui, actions, onBack = { actions.calls += "back" }) }
            else OvertimeWorkContent(ui, actions, onBack = { actions.calls += "back" })
        }
        return actions
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("overtime.lines.page").performScrollToNode(hasTestTag(tag))

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    // MARK: - Loading, no rules, not visible

    @Test fun whileTheLinesLoadItShowsTheSpinnerUnderTheTitle() {
        val calls = show(OvertimeUi())
        rule.onNodeWithTag("overtime.lines.title").assertTextEquals("Overtime")
        rule.onNodeWithTag("overtime.lines.loading").assertIsDisplayed()
        rule.onNodeWithTag("overtime.lines.back").assert(hasRole(Role.Button)).assertContentDescriptionEquals("Back").performClick()
        assertEquals(listOf("back"), calls.calls)
    }

    @Test fun withNoRulesItSaysCouldntLoadTheRulesAndTryAgainAsksAgain() {
        val calls = show(OvertimeUi(page = PayLoad.RulesUnavailable))
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("overtime.lines.retry").assertIsDisplayed().performClick()
        assertEquals(listOf("retry"), calls.calls)
    }

    /** Known issue #1410: bookings this phone had never read were "No overtime in this range." */
    @Test fun bookingsThatWereNotReadAreNotNoOvertime() {
        val ui = mine(page = minePage(lines = emptyList()))
        rule.setContent { WithSignal(online = false) { OvertimeWorkContent(ui.copy(page = PayLoad.Ready(minePage(lines = emptyList()), offline = true, unread = NotRead.WAITING)), Recorder(), onBack = {}) } }
        rule.onNodeWithTag("overtime.lines.notRead").assertIsDisplayed()
        rule.onNodeWithTag("overtime.lines.empty").assertDoesNotExist()
    }

    /** Their own pay details could not be read (#625): no list, and no "you can't see this". */
    @Test fun whenTheirPayDetailsCannotBeReadItSaysSo() {
        show(mine(page = minePage(lines = emptyList()).copy(visible = false, payFailed = true)))
        rule.onNodeWithText("Your pay details could not be loaded, so pay cannot be worked out. Check your connection and try again.").assertIsDisplayed()
        rule.onNodeWithTag("overtime.sendForApproval").assertDoesNotExist()
    }

    @Test fun whenTheRulebookGivesNoViewTheLoadedPageStillSaysCouldntLoadTheRules() {
        show(mine().copy(view = null, rulesMissing = true))
        rule.onNodeWithTag("overtime.lines.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("overtime.line.b1").assertDoesNotExist()
        rule.onNodeWithTag("overtime.sendForApproval").assertDoesNotExist()
    }

    @Test fun aPersonTheViewerCannotSeeShowsOnlyTheNote() {
        show(OvertimeUi(page = PayLoad.Ready(minePage().copy(visible = false), offline = false)))
        rule.onNodeWithTag("overtime.lines.notVisible").assertTextEquals("This person is not one you can see here.")
        rule.onNodeWithTag("overtime.line.b1").assertDoesNotExist()
    }

    // MARK: - The person's own page

    @Test fun theirOwnLineShowsItsWordsFigureAndTotal() {
        show(mine())
        // iOS: `.navigationTitle("Overtime · 26 Nov – 25 Dec")`; whose it is stands under it.
        rule.onNodeWithTag("overtime.lines.title").assertTextEquals("Overtime · 26 Nov – 25 Dec").assertIsDisplayed()
        rule.onNodeWithText("Pat Paye").assertIsDisplayed()
        rule.onNodeWithText("Evening works").assertIsDisplayed()
        rule.onNodeWithText(detail).assertIsDisplayed()
        rule.onNodeWithTag("overtime.line.b1.state", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Not sent").assertIsDisplayed()
        rule.onNodeWithText("2h").assertIsDisplayed()
        scrollTo("overtime.lines.total")
        rule.onNodeWithTag("overtime.lines.total").assertTextEquals("Total overtime: 2h")
    }

    @Test fun theTickCrossAndCogAreNamedButtonsThatCallTheirActions() {
        val calls = show(mine())
        rule.onNodeWithTag("overtime.line.b1.tick").assert(hasRole(Role.Button)).assertContentDescriptionEquals("Confirm this line").performClick()
        rule.onNodeWithTag("overtime.line.b1.cross").assert(hasRole(Role.Button)).assertContentDescriptionEquals("I didn't work these overtime hours").performClick()
        rule.onNodeWithTag("overtime.line.b1.cog").assert(hasRole(Role.Button)).assertContentDescriptionEquals("Change start, finish or rate").performClick()
        assertEquals(listOf("tick:b1", "cross:b1", "cog:b1"), calls.calls)
    }

    /** iOS `OvertimeButtonLook`: only the chosen mark is filled, and TalkBack hears it is selected; the others can still be tapped. */
    @Test fun theChosenMarkIsSelectedAndTheOthersCanStillBeTapped() {
        val ticked = lineView.copy(look = idle.copy(tick = "filled", cross = "grey", cog = "grey"))
        val calls = show(mine().copy(view = OvertimeView(listOf(ticked), null, null, emptyList())))
        rule.onNodeWithTag("overtime.line.b1.tick").assertIsSelected()
        for (other in listOf("cross", "cog")) {
            rule.onNodeWithTag("overtime.line.b1.$other").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected)).assertIsEnabled().assertHeightIsAtLeast(44.dp).performClick()
        }
        assertEquals(listOf("cross:b1", "cog:b1"), calls.calls)
    }

    /** iOS "Some overtime data could not be loaded": some of the rows failed, so lines may be missing. */
    @Test fun rowsThatCouldNotBeReadAreSaid() {
        show(mine(page = minePage().copy(incomplete = true)))
        rule.onNodeWithTag("overtime.lines.incomplete").assertTextEquals("Some overtime data could not be loaded.")
        rule.onNodeWithTag("overtime.line.b1").assertExists()
    }

    /** Somebody who may change their own booking at once (#72): the same ✓ ✕ ⚙, with nothing to send. */
    @Test fun aLineChangedAtOnceHasItsMarksAndNoSend() {
        val own = item.copy(mode = "direct")
        val calls = show(mine(page = minePage(lines = listOf(own)), submit = null).copy(view = OvertimeView(listOf(lineView.copy(item = own)), null, OvertimeReadiness(true, null), emptyList())))
        for (mark in listOf("tick", "cross", "cog")) rule.onNodeWithTag("overtime.line.b1.$mark").assertIsEnabled().performClick()
        rule.onNodeWithTag("overtime.sendForApproval").assertDoesNotExist()
        assertEquals(listOf("tick:b1", "cross:b1", "cog:b1"), calls.calls)
    }

    @Test fun aChangeThatIsNotAllowedSaysSo() {
        show(mine(message = OvertimeMessage.Kind.NotAllowed))
        scrollTo("overtime.message")
        rule.onNodeWithTag("overtime.message").assertTextEquals("That change is not allowed on this booking.")
    }

    @Test fun aLockedLinesMarksAreOff() {
        show(mine().copy(view = OvertimeView(listOf(lineView.copy(locked = true)), null, null, emptyList())))
        rule.onNodeWithTag("overtime.line.b1.tick").assertIsNotEnabled()
        rule.onNodeWithTag("overtime.line.b1.cross").assertIsNotEnabled()
        rule.onNodeWithTag("overtime.line.b1.cog").assertIsNotEnabled()
    }

    @Test fun sendGenerateAndWithdrawCallTheirActions() {
        val calls = show(mine(page = minePage(pending = listOf(pendingCard))))
        scrollTo("overtime.sendForApproval")
        rule.onNodeWithTag("overtime.sendForApproval").assertTextEquals("Send for approval").assertIsEnabled().performClick()
        scrollTo("overtime.generateReport")
        rule.onNodeWithTag("overtime.generateReport").assertTextEquals("Generate overtime report").assertIsEnabled().performClick()
        scrollTo("overtime.withdraw.r1")
        rule.onNodeWithTag("overtime.withdraw.r1").assertTextEquals("Withdraw request (26 Nov – 25 Dec)").performClick()
        assertEquals(listOf("send", "generate", "withdraw:r1"), calls.calls)
    }

    @Test fun aButtonThatIsNotReadyIsOffAndSaysWhy() {
        val calls = show(mine(submit = OvertimeReadiness(false, "Mark every line first."), generate = OvertimeReadiness(false, "Nothing to report yet.")))
        scrollTo("overtime.sendForApproval")
        rule.onNodeWithTag("overtime.sendForApproval").assertIsNotEnabled().performClick()
        rule.onNodeWithTag("overtime.sendForApproval.note").assertTextEquals("Mark every line first.")
        scrollTo("overtime.generateReport.note")
        rule.onNodeWithTag("overtime.generateReport.note").assertTextEquals("Nothing to report yet.")
        assertTrue(calls.calls.isEmpty())
    }

    /** Every line is marked and the bookings are still being read: the grey button says so. */
    @Test fun whileTheBookingsAreStillReadGenerateSaysLoading() {
        show(mine(page = minePage().copy(stillReading = true), generate = OvertimeReadiness(false, null)))
        scrollTo("overtime.generateReport.note")
        rule.onNodeWithTag("overtime.generateReport").assertIsNotEnabled()
        rule.onNodeWithTag("overtime.generateReport.note").assertTextEquals("Loading…")
    }

    /** 1.198.0: the list of saved reports was not read, so whether there is one already is not known. */
    @Test fun whenTheSavedReportsWereNotReadTryAgainReadsThemAgain() {
        val notRead = "Saved reports could not be loaded, so a new one cannot be made yet."
        var generate by mutableStateOf(OvertimeReadiness(false, notRead, retry = true))
        val asking = MutableStateFlow(false)
        var asked = 0
        val actions = Recorder()
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asked++; Unit }, LocalAskingAgain provides asking) { OvertimeWorkContent(mine(generate = generate), actions, onBack = {}) }
        }
        scrollTo("overtime.generateReport.retry")
        rule.onNodeWithTag("overtime.generateReport").assertIsNotEnabled().performClick()
        rule.onNodeWithTag("overtime.generateReport.note").assertTextEquals(notRead)
        rule.onNodeWithTag("overtime.generateReport.retry").assertTextEquals("Try again").assertIsEnabled().performClick()
        assertEquals(1 to emptyList<String>(), asked to actions.calls)
        asking.value = true
        rule.onNodeWithTag("overtime.generateReport.retry").assertIsNotEnabled()
        generate = OvertimeReadiness(false, "Checking for saved reports…")
        rule.onNodeWithTag("overtime.generateReport.note").assertTextEquals("Checking for saved reports…")
        rule.onNodeWithTag("overtime.generateReport.retry").assertDoesNotExist()
        generate = OvertimeReadiness(true, null)
        rule.onNodeWithTag("overtime.generateReport").assertIsEnabled()
        rule.onNodeWithTag("overtime.generateReport.note").assertDoesNotExist()
    }

    /** The same words and button at the largest text, in dark mode and on a small phone. */
    @Test fun theReasonAndTryAgainStayUsableUnderEachCondition() {
        var asked = 0
        val ui = mine(generate = OvertimeReadiness(false, "Saved reports could not be loaded, so a new one cannot be made yet.", retry = true))
        rule.showUnderEachCondition(content = { CompositionLocalProvider(LocalAskAgain provides { asked++; Unit }) { OvertimeWorkContent(ui, Recorder(), onBack = {}) } }) {
            scrollTo("overtime.generateReport.note")
            rule.onNodeWithTag("overtime.generateReport.note").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("overtime.generateReport.retry").scrollIntoReach().assertUsable().performClick()
            rule.assertTextsNotCut("overtime.generateReport.retry")
        }
        assertEquals(PhoneCondition.entries.size, asked)
    }

    @Test fun offlineTheOnlineOnlyActionsAreOffWithTheRulebooksWords() {
        val offline = OvertimeOfflineAction.ALL.associateWith { ActionGate.Disabled("You're offline. This needs a connection.") as ActionGate }
        val calls = show(mine(gates = offline))
        rule.onNodeWithTag("overtime.lines.offline").assertTextEquals("You're offline. This needs a connection.")
        rule.onNodeWithTag("overtime.line.b1.tick").assertIsNotEnabled()
        scrollTo("overtime.sendForApproval")
        rule.onNodeWithTag("overtime.sendForApproval").assertIsNotEnabled().performClick()
        assertTrue(calls.calls.isEmpty())
    }

    @Test fun noLinesShowsTheRulebooksEmptyWordsAndNoTotal() {
        show(mine(page = minePage(lines = emptyList()), submit = null, generate = null))
        rule.onNodeWithTag("overtime.lines.empty").assertTextEquals("No overtime in this range.")
        rule.onNodeWithTag("overtime.lines.total").assertDoesNotExist()
    }

    /** ✓, ✕ and Return stand on every card: what came of one is said under the page, not at its end. */
    @Test fun aManagersRefusedDecisionStaysInSight() {
        val lines = List(12) { lineView.copy(item = item.copy(line = JsonObject(line + ("bookingId" to JsonPrimitive("b$it"))))) }
        show(mine(page = minePage(lines = lines.map { it.item }).copy(mine = false), message = OvertimeMessage.Kind.NotAllowed).let { it.copy(view = it.view!!.copy(lines = lines)) })
        for (tag in listOf("overtime.line.b0", "overtime.line.b6")) {
            scrollTo(tag)
            rule.onNodeWithTag("overtime.message").assertIsDisplayed().assertTextEquals("That change is not allowed on this booking.")
        }
    }

    @Test fun aSentMessageShowsUnderTheButtons() {
        show(mine(message = OvertimeMessage.Kind.Sent))
        scrollTo("overtime.message")
        rule.onNodeWithTag("overtime.message").assertTextEquals("Sent for approval.")
    }

    @Test fun aRulesMessageOffersTryAgain() {
        val calls = show(mine(message = OvertimeMessage.Kind.RulesUnavailable))
        scrollTo("overtime.message.rulesUnavailable")
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        assertEquals(listOf("retry"), calls.calls)
    }

    @Test fun aSavedReportSharesItsPdfAndSaysWhenItIsOutOfDate() {
        val report = OvertimeSavedReport("rep1", JsonObject(emptyMap()), json("total" to "Total 2h", "totalValue" to "2h"), OvertimeReportCheck.OutOfDate, generated = "saving…")
        val calls = show(mine(page = minePage(reports = listOf(report))))
        scrollTo("overtime.report.rep1")
        rule.onNodeWithText("SAVED REPORTS FOR THIS RANGE").assertIsDisplayed()
        rule.onNodeWithText("2h overtime", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("saving… · Share PDF", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("overtime.report.outOfDate", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("overtime.report.rep1").assert(hasRole(Role.Button)).performClick()
        assertEquals(listOf("share:Total 2h"), calls.calls)
    }

    /** 1.194.2: while the bookings are read the PDF waits and says so; one that could not be checked is shared as before, with a sentence above. */
    @Test fun aSavedReportIsSharedOnceItWasCheckedOnEveryPhone() {
        val calls = Recorder()
        fun page(check: OvertimeReportCheck) = mine(page = minePage(reports = listOf(
            OvertimeSavedReport("rep1", JsonObject(emptyMap()), json("total" to "Total 2h", "totalValue" to "2h"), check, generated = "8 Dec 2026, 10:00"),
        )))
        var ui by mutableStateOf(page(OvertimeReportCheck.Checking))
        fun subtitle(words: String) = rule.onNodeWithTag("overtime.report.rep1.subtitle", useUnmergedTree = true).assertTextEquals(words).assertTextNotCut()
        rule.showUnderEachCondition(content = { OvertimeWorkContent(ui, calls, onBack = {}) }) {
            calls.calls.clear()
            ui = page(OvertimeReportCheck.Checking)
            scrollTo("overtime.report.rep1")
            subtitle("8 Dec 2026, 10:00 · Checking for changes…")
            rule.onNodeWithTag("overtime.report.rep1").assertIsNotEnabled().performClick()
            assertTrue("$it", calls.calls.isEmpty())
            for (check in listOf(OvertimeReportCheck.UpToDate, OvertimeReportCheck.Unread)) {
                ui = page(check)
                scrollTo("overtime.report.rep1")
                subtitle("8 Dec 2026, 10:00 · Share PDF")
                rule.onNodeWithTag("overtime.report.rep1").performClick()
                rule.onNodeWithTag("overtime.report.outOfDate", useUnmergedTree = true).assertDoesNotExist()
            }
            assertEquals("$it", listOf("share:Total 2h", "share:Total 2h"), calls.calls)
            scrollTo("overtime.reports.unchecked")
            rule.onNodeWithTag("overtime.reports.unchecked").assertUsable().assertTextEquals(unchecked).assertTextNotCut()
        }
    }

    /** 1.194.2: "This period hasn't ended yet", in the rulebook's words, both buttons in reach on every phone. */
    @Test fun aReportOfAPeriodThatRunsAsksFirstOnEveryPhone() {
        val calls = Recorder()
        val early = OvertimeEarlyWarning("This period hasn't ended yet", "It runs to Fri 25 Dec. Overtime worked or changed after now won't be in this report.", "Generate anyway", "Cancel")
        rule.showUnderEachCondition(content = { OvertimeWorkContent(mine().copy(early = early), calls, onBack = {}) }) {
            calls.calls.clear()
            rule.onNodeWithText(early.title).assertIsDisplayed().assertTextNotCut()
            rule.onNodeWithText(early.message).assertIsDisplayed().assertTextNotCut()
            rule.onNodeWithTag("overtime.early.cancel").assertUsable().assertTextEquals("Cancel").performClick()
            rule.onNodeWithTag("overtime.early.confirm").assertUsable().assertTextEquals("Generate anyway").performClick()
            assertEquals("$it", listOf("dismissEarly", "generateAnyway"), calls.calls)
        }
    }

    /** While the question is open the signal goes, a line has to be marked again, or something is being saved: Cancel only. */
    @Test fun generateAnywayIsOffWhenGenerateWouldBe() {
        val early = OvertimeEarlyWarning("This period hasn't ended yet", "It runs on.", "Generate anyway", "Cancel")
        val asked = mine().copy(early = early)
        var ui by mutableStateOf(asked)
        rule.setContent { OvertimeWorkContent(ui, Recorder(), onBack = {}) }
        rule.onNodeWithTag("overtime.early.confirm").assertIsEnabled()
        val off = listOf(
            asked.copy(gates = OvertimeOfflineAction.ALL.associateWith { ActionGate.Disabled("You're offline.") }), asked.copy(busy = true),
            mine(generate = OvertimeReadiness(false, "Mark every line first.")).copy(early = early),
        )
        for (held in off) {
            ui = held
            rule.onNodeWithTag("overtime.early.confirm").assertIsNotEnabled()
            rule.onNodeWithTag("overtime.early.cancel").assertIsEnabled()
        }
        ui = mine()
        rule.onNodeWithTag("overtime.early.confirm").assertDoesNotExist()
    }

    /** 1.194.2: overtime before and after the working day is two lines under one booking, with one figure and one ✓ ✕ ⚙. */
    @Test fun overtimeBeforeAndAfterTheWorkingDayIsListedOnEveryPhone() {
        val parts = listOf("06:15–07:00 · 0.75h × 1.5 = 1.13h", "16:00–20:00 · 4h × 1.5 = 6h")
        val asked = pendingCard.copy(lines = listOf(pendingCard.lines.single().copy(parts = parts)))
        val ui = review(canDecide = true)
        val card = ui.view!!.cards.single()
        val both = ui.copy(view = OvertimeView(
            listOf(lineView.copy(item = item.copy(parts = parts))), null, null, listOf(card.copy(card = asked, lines = listOf(card.lines.single().copy(item = asked.lines.single())))),
        ))
        rule.showUnderEachCondition(content = { OvertimeWorkContent(both, Recorder(), onBack = {}) }) {
            for (row in listOf("overtime.line.b1", "overtime.review.b1")) {
                parts.forEachIndexed { i, part ->
                    scrollTo("$row.part.$i")
                    rule.onNodeWithTag("$row.part.$i").assertUsable().assertTextEquals(part).assertTextNotCut()
                }
                rule.onNodeWithTag("$row.part.2").assertDoesNotExist()
            }
            rule.onAllNodesWithTag("overtime.review.b1.tick").assertCountEquals(1)
        }
    }

    // MARK: - A line manager's review

    private fun review(canDecide: Boolean, ready: Boolean = true, note: String? = null): OvertimeUi {
        val page = minePage(pending = listOf(pendingCard)).copy(mine = false, canDecide = canDecide)
        val card = OvertimeCardView(
            pendingCard,
            listOf(OvertimeDeciderLineView(pendingCard.lines.single(), "Tue 8 Dec", idle, note, null)),
            ready = ready,
            message = if (ready) null else "Decide every line first.",
            decisions = JsonObject(emptyMap()),
        )
        return OvertimeUi(page = PayLoad.Ready(page, false), view = OvertimeView(listOf(lineView), null, null, listOf(card)), labels = labels, gates = allEnabled)
    }

    @Test fun aDeciderApprovesDeclinesAndReturnsTheRequest() {
        val calls = show(review(canDecide = true))
        scrollTo("overtime.request.r1")
        rule.onNodeWithText("Overtime request · 26 Nov – 25 Dec").assertIsDisplayed()
        scrollTo("overtime.review.b1.cog")
        rule.onNodeWithTag("overtime.review.b1.text").assertTextEquals("Tue 8 Dec · Changed to 17:00–18:30 at ×1.75: 2h → 1.5h")
        rule.onNodeWithTag("overtime.review.b1.tick").assertContentDescriptionEquals("Approve this line").performClick()
        rule.onNodeWithTag("overtime.review.b1.cross").assertContentDescriptionEquals("Decline this line").performClick()
        rule.onNodeWithTag("overtime.review.b1.cog").assertContentDescriptionEquals("Change start, finish or rate").performClick()
        scrollTo("overtime.returnRequest")
        rule.onNodeWithTag("overtime.returnRequest").assertTextEquals("Return overtime").assertIsEnabled().performClick()
        assertEquals(listOf("decide:b1:tick", "decide:b1:cross", "deciderCog:b1", "return:r1"), calls.calls)
    }

    /** iOS `describe` and `bookingNote`: what is asked, and why a line is left out, whole on every phone. */
    @Test fun aRequestSaysWhatItAsksOnEveryPhone() = rule.showUnderEachCondition(content = {
        OvertimeWorkContent(review(canDecide = true, note = "This booking is not theirs — it is left out."), Recorder(), onBack = {})
    }) {
        scrollTo("overtime.line.b1")
        rule.assertTextsNotCut("overtime.line.b1")
        scrollTo("overtime.review.b1.text")
        rule.onNodeWithTag("overtime.review.b1.text").assertUsable()
            .assertTextEquals("Tue 8 Dec · Changed to 17:00–18:30 at ×1.75: 2h → 1.5h · This booking is not theirs — it is left out.")
        rule.assertTextsNotCut("overtime.review.b1.text")
    }

    /**
     * A line the decider has changed, whose booking changed since it was sent: both are said whole, and ✕ ✓ ⚙ keep their size.
     * Before, the words took the row's whole width and the buttons had none of it, so the line could not be decided and the
     * request not returned.
     */
    @Test fun theDecidersMarksKeepTheirSizeWhateverIsSaidBesideThemOnEveryPhone() {
        val stale = "Changed since they sent it — it goes back to them to send again."
        val needsMark = OvertimeChoiceLook("idle", "idle", "filled", true, "2h", "1.5h", "Changed — tick or cross it", false)
        val ui = review(canDecide = true)
        val card = ui.view!!.cards.single()
        val said = ui.copy(view = ui.view!!.copy(cards = listOf(card.copy(lines = listOf(card.lines.single().copy(look = needsMark, staleLabel = stale))))))
        val calls = Recorder()
        rule.showUnderEachCondition(content = { OvertimeWorkContent(said, calls, onBack = {}) }) {
            scrollTo("overtime.review.b1")
            rule.onNodeWithTag("overtime.lineOutcome").assertUsable().assertTextEquals(stale).assertTextNotCut()
            rule.onNodeWithText(needsMark.label).assertUsable().assertTextNotCut()
            // Squeezed, a button keeps its height and loses its width.
            listOf("cross", "tick", "cog").forEach { mark ->
                val button = rule.onNodeWithTag("overtime.review.b1.$mark").assertUsable()
                val size = button.fetchSemanticsNode().size
                assertEquals("overtime.review.b1.$mark in $it", size.height, size.width)
                button.performClick()
            }
        }
        assertEquals(PhoneCondition.entries.flatMap { listOf("decide:b1:cross", "decide:b1:tick", "deciderCog:b1") }, calls.calls)
    }

    // MARK: - A request whose bookings were all deleted (P97, known issue #72 (8))

    private val unreadable = "Can't read this booking — it is left out of this Return."
    private val goneCard = pendingCard.copy(
        lines = listOf(OvertimeRequestLineItem(line, null, theirs = false, stale = false, text = "Changed to 17:00–18:30 at ×1.75: 2h → 1.5h")), skipBookingIds = listOf("b1"),
    )
    private val goneReview = OvertimeUi(
        page = PayLoad.Ready(minePage(lines = emptyList(), pending = listOf(goneCard)).copy(mine = false, canDecide = true), false),
        view = OvertimeView(
            emptyList(), null, null,
            listOf(OvertimeCardView(goneCard, listOf(OvertimeDeciderLineView(goneCard.lines.single(), "Tue 8 Dec", null, unreadable, null)), ready = true, message = null, decisions = JsonObject(emptyMap()))),
        ),
        labels = labels, gates = allEnabled,
    )

    /** No line on the page, and still its card: what was asked, why it is left out, nothing to mark, and Return. */
    @Test fun aRequestWhoseBookingsAreGoneIsReturned() {
        val calls = show(goneReview)
        rule.onNodeWithText("No overtime in this range.").assertIsDisplayed()
        scrollTo("overtime.request.r1")
        rule.onNodeWithText("Overtime request · 26 Nov – 25 Dec").assertIsDisplayed()
        rule.onNodeWithTag("overtime.review.b1.text").assertTextEquals("Tue 8 Dec · Changed to 17:00–18:30 at ×1.75: 2h → 1.5h · $unreadable")
        for (mark in listOf("tick", "cross", "cog")) rule.onNodeWithTag("overtime.review.b1.$mark").assertDoesNotExist()
        scrollTo("overtime.returnRequest")
        rule.onNodeWithTag("overtime.returnRequest").assertTextEquals("Return overtime").assertIsEnabled().performClick()
        assertEquals(listOf("return:r1"), calls.calls)
    }

    @Test fun aRequestWhoseBookingsAreGoneOnEveryPhone() = rule.showUnderEachCondition(content = {
        OvertimeWorkContent(goneReview, Recorder(), onBack = {})
    }) {
        scrollTo("overtime.review.b1.text")
        rule.assertTextsNotCut("overtime.review.b1.text")
        scrollTo("overtime.returnRequest")
        rule.onNodeWithTag("overtime.returnRequest").assertUsable()
    }

    /** On the person's own page: nothing to send, and the request can be withdrawn. */
    @Test fun aRequestWhoseBookingsAreGoneIsWithdrawn() {
        val calls = show(mine(page = minePage(lines = emptyList(), pending = listOf(goneCard)), submit = null))
        rule.onNodeWithTag("overtime.sendForApproval").assertDoesNotExist()
        scrollTo("overtime.withdraw.r1")
        rule.onNodeWithTag("overtime.withdraw.r1").assertTextEquals("Withdraw request (26 Nov – 25 Dec)").performClick()
        assertEquals(listOf("withdraw:r1"), calls.calls)
    }

    @Test fun aReturnThatIsNotReadyIsOffAndSaysWhy() {
        show(review(canDecide = true, ready = false))
        scrollTo("overtime.returnRequest")
        rule.onNodeWithText("Decide every line first.").assertIsDisplayed()
        rule.onNodeWithTag("overtime.returnRequest").assertIsNotEnabled()
    }

    @Test fun someoneWhoCannotDecideOnlyReadsTheRequest() {
        show(review(canDecide = false))
        scrollTo("overtime.request.r1")
        rule.onNodeWithText("Waiting for their line manager or an admin.").assertIsDisplayed()
        rule.onNodeWithTag("overtime.review.b1.tick").assertDoesNotExist()
        rule.onNodeWithTag("overtime.returnRequest").assertDoesNotExist()
    }

    // MARK: - The delete warning and the ⚙ sheet

    private val warning = json("title" to "Remove this booking?", "summary" to "All of this day is overtime.", "back" to "Go back", "confirm" to "Remove booking")

    @Test fun theDeleteWarningShowsTheRulebooksWordsAndBothAnswersWork() {
        val calls = show(mine().copy(confirm = OvertimeConfirm(warning, "b1", null)))
        rule.onNodeWithText("Remove this booking?").assertIsDisplayed()
        rule.onNodeWithText("All of this day is overtime.").assertIsDisplayed()
        rule.onNodeWithTag("overtime.delete.back").assertTextEquals("Go back").performClick()
        rule.onNodeWithTag("overtime.delete.confirm").assertTextEquals("Remove booking").performClick()
        assertEquals(listOf("dismissConfirm", "confirmDelete"), calls.calls)
    }

    private val cogTarget = OvertimeCogTarget(booking, "b1", item, OvertimeCogStart("17:00", "19:00", null, "Organisation rate", listOf(1.5, 2.0), mapOf(1.5 to "1.5", 1.75 to "1.75", 2.0 to "2")), day = "8 Dec", job = "P-1 Acme House")

    /** iOS `bookingCard`: the day and the job of the booking being changed. */
    @Test fun theCogSheetSaysWhichBookingItIs() {
        show(mine().copy(cog = cogTarget), Recorder(json("beforeText" to "2h at ×1.5", "changed" to false)))
        rule.onNodeWithTag("overtime.cog.booking").assertIsDisplayed()
        rule.onNodeWithText("8 Dec").assertIsDisplayed()
        rule.onNodeWithText("P-1 Acme House").assertIsDisplayed()
    }

    @Test fun theCogSheetShowsBeforeAndAfterAndSavesTheChosenTimes() {
        val calls = show(mine().copy(cog = cogTarget), Recorder(json("beforeText" to "2h at ×1.5", "afterText" to "2h 15m at ×1.5", "changed" to true)))
        rule.onNodeWithText("Change hours or overtime rate").assertIsDisplayed()
        rule.onNodeWithTag("overtime.cog.start").assertTextEquals("Start", "17:00").performClick()
        rule.onNodeWithText("19:15").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("overtime.cog.start").assertTextEquals("Start", "19:15")
        rule.onNodeWithTag("overtime.cog.before").performScrollTo().assertTextEquals("2h at ×1.5")
        rule.onNodeWithTag("overtime.cog.after").performScrollTo().assertTextEquals("2h 15m at ×1.5")
        rule.onNodeWithTag("overtime.cog.save").assertIsEnabled().performClick()
        assertTrue(calls.calls.toString(), "preview:19:15-19:00" in calls.calls)
        assertEquals("saveCog:19:15-19:00-null", calls.calls.last())
    }

    /** Known issue #1540: Android ended the app over one booking's changed times; the next booking's sheet has its own. */
    @Test fun anotherBookingsCogHasItsOwnTimesAfterAndroidEndedTheApp() {
        val calls = Recorder(json("beforeText" to "2h at ×1.5", "afterText" to "2h 15m at ×1.5", "changed" to true))
        val app = AppEnded<OvertimeCogTarget>(rule) { cog -> OvertimeWorkContent(mine().copy(cog = cog), calls, onBack = {}) }
        app.open(cogTarget)
        rule.onNodeWithTag("overtime.cog.start").performClick()
        rule.onNodeWithText("19:15").performScrollTo().performClick()
        rule.onNodeWithTag("overtime.cog.start").assertTextEquals("Start", "19:15")
        app.end()
        app.open(cogTarget.copy(bookingId = "b2", start = OvertimeCogStart("07:30", "16:00", 2.0, "Organisation rate", listOf(1.5, 2.0), mapOf(1.5 to "1.5", 2.0 to "2")), day = "9 Dec"))
        rule.onNodeWithTag("overtime.cog.start").assertTextEquals("Start", "07:30")
        rule.onNodeWithTag("overtime.cog.finish").assertTextEquals("Finish", "16:00")
        assertEquals("preview:07:30-16:00", calls.calls.last { it.startsWith("preview:") })
    }

    /** Somebody else changed the booking meanwhile: its sheet opens on it as it is now, never on what was half changed before. */
    @Test fun theSameBookingsCogHasItsTimesAsTheyAreNowAfterAndroidEndedTheApp() {
        val calls = Recorder(json("beforeText" to "2h at ×1.5", "afterText" to "2h 15m at ×1.5", "changed" to true))
        val app = AppEnded<OvertimeCogTarget>(rule) { cog -> OvertimeWorkContent(mine().copy(cog = cog), calls, onBack = {}) }
        app.open(cogTarget)
        rule.onNodeWithTag("overtime.cog.start").performClick()
        rule.onNodeWithText("19:15").performScrollTo().performClick()
        rule.onNodeWithTag("overtime.cog.start").assertTextEquals("Start", "19:15")
        app.end()
        app.open(cogTarget.copy(start = cogTarget.start.copy(start = "18:00")))
        rule.onNodeWithTag("overtime.cog.start").assertTextEquals("Start", "18:00")
    }

    @Test fun theCogSheetsErrorTurnsSaveOffAndCancelCloses() {
        val calls = show(mine().copy(cog = cogTarget), Recorder(json("beforeText" to "2h", "error" to "Finish must be after start.", "changed" to true)))
        rule.onNodeWithTag("overtime.cog.error").performScrollTo().assertTextEquals("Finish must be after start.")
        rule.onNodeWithTag("overtime.cog.save").assertIsNotEnabled()
        rule.onNodeWithTag("overtime.cog.cancel").performClick()
        assertEquals("cancelCog", calls.calls.last())
    }

    /** An old booking at 07:40 keeps that time in the list; the rulebook's words for a time off the quarter hour turn Save off (1.167.0). */
    @Test fun theCogSaysTimesGoInQuarterHoursUnderEachPhoneCondition() {
        val message = "Start and finish times go in quarter hours (for example 07:30 or 07:45)."
        val old = cogTarget.copy(start = OvertimeCogStart("07:40", "17:10", null, "Organisation rate", listOf(1.5, 2.0), mapOf(1.5 to "1.5", 1.75 to "1.75", 2.0 to "2")))
        val calls = Recorder(json("beforeText" to "1h × 1.5 = 1.5h", "error" to message, "changed" to true))
        rule.showUnderEachCondition(content = { OvertimeWorkContent(mine().copy(cog = old), calls, onBack = {}) }) {
            rule.onNodeWithTag("overtime.cog.start").performScrollTo().assertTextEquals("Start", "07:40")
            rule.onNodeWithTag("overtime.cog.error").performScrollTo().assertTextEquals(message).assertTextNotCut()
            rule.onNodeWithTag("overtime.cog.save").assertIsNotEnabled()
        }
    }

    @Test fun withNoPreviewFromTheRulebookSaveStaysOff() {
        show(mine().copy(cog = cogTarget), Recorder(previewAnswer = null))
        rule.onNodeWithTag("overtime.cog.save").assertIsNotEnabled()
    }

    // MARK: - Large text

    @Test fun atTwiceTheFontSizeTheMarksAndSendCanStillBeReachedAndPressed() {
        val calls = show(mine(), largeFont = true)
        val title = rule.onNodeWithText("Evening works").scrollIntoReach().assertIsDisplayed().getUnclippedBoundsInRoot()
        val figure = rule.onNodeWithTag("overtime.line.b1.figure").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("The line's title ($title) runs into its figure ($figure)", title.right <= figure.left)
        rule.onNodeWithTag("overtime.line.b1.tick").scrollIntoReach().assertIsDisplayed().performClick()
        rule.onNodeWithTag("overtime.line.b1.cog").assertIsDisplayed().performClick()
        rule.onNodeWithTag("overtime.sendForApproval").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(listOf("tick:b1", "cog:b1", "send"), calls.calls)
    }

    // MARK: - The ⚙ sheet's rate menu

    /**
     * The rate is one control, the whole row, read with its title and value (iOS `Picker("Overtime rate", selection:)`):
     * "Overtime rate, Organisation rate, Drop down list". Before, only the value was a button with no role or title.
     */
    @Test fun theRateIsOneNamedDropDownWithItsValue() {
        show(mine().copy(cog = cogTarget), Recorder(json("beforeText" to "2h at ×1.5", "changed" to false)))
        rule.onNodeWithTag("overtime.cog.rate").performScrollTo()
            .assert(hasRole(Role.DropdownList)).assertTextEquals("Overtime rate", "Organisation rate").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("overtime.cog.start").assert(hasRole(Role.DropdownList)).assertTextEquals("Start", "17:00")
        rule.onNodeWithTag("overtime.cog.finish").assert(hasRole(Role.DropdownList)).assertTextEquals("Finish", "19:00")
    }

    /** The menu lists the organisation's rate then each step, ticks the current one, and a pick is previewed and saved. */
    @Test fun theRateMenuListsTheStepsTicksTheCurrentOneAndSavesThePick() {
        val calls = show(mine().copy(cog = cogTarget), Recorder(json("beforeText" to "2h at ×1.5", "afterText" to "2h at ×2", "changed" to true)))
        rule.onNodeWithTag("overtime.cog.rate").performScrollTo().performClick()
        rule.onNodeWithTag("overtime.cog.rate.option.0").assertTextEquals("Organisation rate").assertIsSelected()
        rule.onNodeWithTag("overtime.cog.rate.option.1").assertTextEquals("Custom ×1.5").assertIsNotSelected()
        rule.onNodeWithTag("overtime.cog.rate.option.2").assertTextEquals("Custom ×2").assertIsNotSelected().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("overtime.cog.rate.menu").assertDoesNotExist()
        rule.onNodeWithTag("overtime.cog.rate").assertTextEquals("Overtime rate", "Custom ×2")
        assertEquals(2.0, calls.previewRates.last())
        rule.onNodeWithTag("overtime.cog.save").assertIsEnabled().performClick()
        assertEquals("saveCog:17:00-19:00-2.0", calls.calls.last())
    }

    /** Finish ends with 24:00 only for a booking that finishes then (`midnightFinish`); Start never has it. */
    @Test fun midnightIsTheLastFinishOnlyWhenTheBookingFinishesThen() {
        val quarters = 96
        assertEquals(quarters, clockChoices("19:00").size)
        assertEquals("23:45", clockChoices("19:00").last())
        val midnight = cogTarget.copy(start = OvertimeCogStart("17:00", "24:00", null, "Organisation rate", listOf(1.5, 2.0), mapOf(1.5 to "1.5", 1.75 to "1.75", 2.0 to "2"), midnightFinish = true))
        val calls = show(mine().copy(cog = midnight), Recorder(json("beforeText" to "2h at ×1.5", "changed" to true)))
        rule.onNodeWithTag("overtime.cog.finish").assertTextEquals("Finish", "24:00").performClick()
        rule.onNodeWithTag("overtime.cog.finish.option.$quarters").performScrollTo().assertTextEquals("24:00").assertIsSelected()
        rule.onNodeWithTag("overtime.cog.finish.option.${quarters - 1}").performScrollTo().assertTextEquals("23:45").performClick()
        rule.onNodeWithTag("overtime.cog.finish").assertTextEquals("Finish", "23:45").performClick()
        rule.onNodeWithTag("overtime.cog.finish.option.$quarters").performScrollTo().performClick()
        rule.onNodeWithTag("overtime.cog.save").performClick()
        assertEquals("saveCog:17:00-24:00-null", calls.calls.last())
        rule.onNodeWithTag("overtime.cog.start").performClick()
        rule.onNodeWithTag("overtime.cog.start.option.$quarters").assertDoesNotExist()
    }

    /** iOS `clockChoices(including: opened.end)`: a finish off the quarter hour is offered again after another is picked. */
    @Test fun theTimeTheSheetOpenedAtStaysInTheListAfterAnotherIsPicked() {
        val old = cogTarget.copy(start = OvertimeCogStart("07:40", "16:20", null, "Organisation rate", listOf(1.5, 2.0), mapOf(1.5 to "1.5", 2.0 to "2")))
        val calls = show(mine().copy(cog = old), Recorder(json("beforeText" to "2h at ×1.5", "changed" to true)))
        for ((field, opened) in listOf("start" to "07:40", "finish" to "16:20")) {
            rule.onNodeWithTag("overtime.cog.$field").performScrollTo().performClick()
            rule.onNodeWithTag("overtime.cog.$field.option.1").performScrollTo().assertTextEquals("00:00").performClick()
            rule.onNodeWithTag("overtime.cog.$field.value", useUnmergedTree = true).assertTextEquals("00:00")
            rule.onNodeWithTag("overtime.cog.$field").performClick()
            rule.onNodeWithTag("overtime.cog.$field.option.0").performScrollTo().assertTextEquals(opened).performClick()
        }
        rule.onNodeWithTag("overtime.cog.save").performClick()
        assertEquals("saveCog:07:40-16:20-null", calls.calls.last())
    }

    /** Deciding a request for another rate: the booking's own custom rate is offered beside the one asked for (iOS `rateChoices`). */
    @Test fun theBookingsOwnRateIsOfferedWhenTheRequestAsksForAnother() {
        val asked = cogTarget.copy(start = OvertimeCogStart("17:00", "19:00", 1.3, "Organisation rate", listOf(1.5, 2.0), mapOf(1.5 to "1.5", 2.0 to "2", 1.65 to "1.65", 1.3 to "1.3"), bookingMultiplier = 1.65))
        show(mine().copy(cog = asked), Recorder(json("beforeText" to "2h at ×1.65", "changed" to true)))
        rule.onNodeWithTag("overtime.cog.rate").performScrollTo().assertTextEquals("Overtime rate", "Custom ×1.3").performClick()
        rule.onNodeWithTag("overtime.cog.rate.option.3").assertTextEquals("Custom ×1.65").assertIsNotSelected()
        rule.onNodeWithTag("overtime.cog.rate.option.4").assertTextEquals("Custom ×1.3").assertIsSelected()
        rule.onNodeWithTag("overtime.cog.rate.option.5").assertDoesNotExist()
    }

    /** A stored rate that is not one of the steps is still offered, and shown as the current one (iOS `rateChoices`). */
    @Test fun aStoredRateThatIsNotAStepIsOfferedAndTicked() {
        val stored = cogTarget.copy(start = OvertimeCogStart("17:00", "19:00", 1.75, "Organisation rate", listOf(1.5, 2.0), mapOf(1.5 to "1.5", 1.75 to "1.75", 2.0 to "2")))
        show(mine().copy(cog = stored), Recorder(json("beforeText" to "2h at ×1.75", "changed" to false)))
        rule.onNodeWithTag("overtime.cog.rate").performScrollTo().assertTextEquals("Overtime rate", "Custom ×1.75").performClick()
        rule.onNodeWithTag("overtime.cog.rate.option.3").assertTextEquals("Custom ×1.75").assertIsSelected()
        rule.onNodeWithTag("overtime.cog.rate.option.0").assertIsNotSelected()
    }

    /**
     * Launch checklist 6.7: a person's own overtime page at the largest text, in dark mode, on a small phone and all
     * together: the title and Back, the line's words, figure and state, its ✓ / ✗ / ⚙, the total, Send for approval
     * and Generate overtime report, each drawn whole and reachable, the buttons pressable.
     */
    @Test fun overtimeStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val calls = Recorder()
        rule.showUnderEachCondition(content = { OvertimeWorkContent(mine(), calls, onBack = { calls.calls += "back" }) }) { condition ->
            rule.onNodeWithTag("overtime.lines.back").assertUsable()
            rule.onNodeWithTag("overtime.lines.title").assertUsable().assertTextNotCut()
            scrollTo("overtime.line.b1")
            rule.onNodeWithTag("overtime.line.b1").assertUsable()
            rule.assertTextsNotCut("overtime.line.b1")
            if (condition.dark) rule.textOf("overtime.line.b1.state").assertStandsOutInDark()
            listOf("tick", "cross", "cog").forEach { mark -> rule.onNodeWithTag("overtime.line.b1.$mark").assertUsable().performClick() }
            scrollTo("overtime.lines.total")
            rule.onNodeWithTag("overtime.lines.total").assertUsable().assertTextNotCut()
            listOf("overtime.sendForApproval", "overtime.generateReport").forEach { button ->
                scrollTo(button)
                rule.onNodeWithTag(button).assertUsable().performClick()
                rule.assertTextsNotCut(button)
            }
        }
        assertEquals(List(PhoneCondition.entries.size) { listOf("tick:b1", "cross:b1", "cog:b1", "send", "generate") }.flatten(), calls.calls)
    }
}
