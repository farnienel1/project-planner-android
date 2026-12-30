package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.LateExtraRow
import us.projectplanner.android.data.OwnEntriesRequest
import us.projectplanner.android.data.OwnEntryFormData
import us.projectplanner.android.data.OwnEntryInput
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.data.OwnEntryStart
import us.projectplanner.android.data.OwnEntryWords
import us.projectplanner.android.data.OwnSheetEntries
import us.projectplanner.android.data.PendingClaimEvidence
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.rulebook.TimesheetEntryListTitles
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.dates.pressBackInDialog
import us.projectplanner.android.ui.pay.claims.ClaimFieldErrors
import us.projectplanner.android.ui.pay.claims.ClaimFields
import us.projectplanner.android.ui.pay.claims.ClaimFormActions
import us.projectplanner.android.ui.pay.claims.ClaimFormCheck
import us.projectplanner.android.ui.pay.claims.ClaimFormUi
import us.projectplanner.android.ui.pay.claims.ClaimWords
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.stillAfter
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** Adding, changing and deleting price work, expenses and late extras on your own timesheet (A65), as the owner would tap it. */
@RunWith(AndroidJUnit4::class)
class OwnEntriesContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val signAgain = "You have already signed. Changing price work or expenses means signing again."
    private val lateConfirm = "Your line manager has signed this timesheet. They approve this separately."
    private val receipt = buildJsonObject { put("name", "Parking ticket"); put("path", "claims/ticket.jpg"); put("kind", "photo") }
    private val open = OwnSheetEntries(
        request = OwnEntriesRequest("timesheet_sam_1", "sam", listOf("sam"), "2026-12-01", "2026-12-15", selfSigned = false, shown = null),
        mayAdd = true, mayAddLate = false, mayEdit = true, lockedMessage = null, changeWarning = null,
        words = OwnEntryWords(lateConfirm, "Delete this entry?", "Edit", "Delete", "Only a receipt name was kept."), late = emptyList(),
        starts = mapOf(OwnEntryRef("expense", "e1") to OwnEntryStart(OwnEntryInput("Parking", "", "", "12", "2026-12-04"), listOf(receipt))),
        form = OwnEntryFormData(JsonObject(emptyMap()), emptyList(), emptyList(), "2026-12-11"),
    )
    private val lateRows = listOf(
        LateExtraRow(OwnEntryRef("priceWork", "l1", true), "Boxing in", "J-1", "1 piece of evidence", "Changed, waiting for approval · £80.00", "pending", "£90.00", null, "pending"),
        LateExtraRow(OwnEntryRef("expense", "l2", true), "Fuel", "", "", "Approved", "approved", "£25.00", "£30.00", "edited"),
        LateExtraRow(OwnEntryRef("expense", "l3", true), "Fuel again", "", "", "Not counted", "ignored", "£5.00", null, "pending", actionable = false),
    )

    private fun sheet(entries: OwnSheetEntries) = SheetDetail(
        documentId = "timesheet_sam_1", personName = "Sam Self", startDayKey = "2026-12-01", endDayKey = "2026-12-15", revisionLabel = "",
        exists = true, bucket = "awaiting", operativeSigned = false, operativeSignedBy = "", operativeSignedDayKey = null,
        managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true,
        priceWork = listOf(SheetEntry("p1", "Skirting", "Plot 4", "2026-12-02", "£120.50", "pending", kind = "priceWork", shownAmount = "£120.50")),
        expenses = listOf(SheetEntry("e1", "Parking", "Site visit", "2026-12-04", "£12.00", "pending", kind = "expense", shownAmount = "£12.00")),
        labourTotal = null, extrasTotal = null, total = null, managerNote = null,
        entryTitles = TimesheetEntryListTitles("Price Work", "Expenses"), ownEntries = entries,
    )

    private val done = mutableListOf<String>()
    private fun actions(ui: OwnEntriesUi = OwnEntriesUi()) = OwnEntriesActions(
        ui,
        onAdd = { _, kind, late -> done += "add $kind $late" },
        onEdit = { _, entry -> done += "edit ${entry.kind} ${entry.id} ${entry.late}" },
        onDelete = { _, entry -> done += "delete ${entry.kind} ${entry.id} ${entry.late}" },
    )

    /** The list item that is tagged [tag] itself, or has it inside. */
    private fun holds(tag: String) = hasTestTag(tag) or hasAnyDescendant(hasTestTag(tag))

    private fun tap(tag: String) {
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds(tag))
        rule.onNodeWithTag(tag).performClick()
    }

    @Test fun addingAndChangingStartAtOnceAndADeleteAsksFirst() {
        rule.setContent { SheetContent(PageState.Ready(sheet(open)), onBack = {}, entries = actions()) }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds("pay.sheet.expenses.e1.file.0"))
        rule.onNodeWithTag("pay.sheet.expenses.e1.file.0").assertTextEquals("Parking ticket").assertHasClickAction()
        tap("pay.sheet.priceWork.p1.edit")
        tap("pay.sheet.entries.addPriceWork")
        tap("pay.sheet.entries.addExpense")
        rule.waitForIdle()
        assertEquals(listOf("edit priceWork p1 false", "add priceWork false", "add expense false"), done)
        tap("pay.sheet.expenses.e1.delete")
        rule.onNodeWithTag("pay.sheet.entries.question").assertTextEquals("Delete this entry?")
        rule.onNodeWithTag("pay.sheet.entries.cancel").performClick()
        assertEquals(3, done.size)
        tap("pay.sheet.expenses.e1.delete")
        rule.onNodeWithTag("pay.sheet.entries.confirm").performClick()
        assertEquals("delete expense e1 false", done.last())
        rule.onNodeWithTag("pay.sheet.entries.question").assertDoesNotExist()
    }

    /** `timesheetEntryChangeWarning`: asked before every change that takes the signature off. */
    @Test fun aSignedSheetWarnsBeforeEveryChange() {
        rule.setContent { SheetContent(PageState.Ready(sheet(open.copy(changeWarning = signAgain))), onBack = {}, entries = actions()) }
        tap("pay.sheet.entries.addExpense")
        rule.onNodeWithText("Re-sign required").assertIsDisplayed()
        rule.onNodeWithTag("pay.sheet.entries.question").assertTextEquals(signAgain)
        rule.onNodeWithText("Decline").performClick()
        assertTrue(done.isEmpty())
        tap("pay.sheet.entries.addExpense")
        rule.onNodeWithText("Accept — add anyway").performClick()
        tap("pay.sheet.priceWork.p1.edit")
        rule.onNodeWithTag("pay.sheet.entries.question").assertTextEquals(signAgain)
        // The iPhone's two buttons, before Edit too.
        rule.onNodeWithTag("pay.sheet.entries.cancel").assertTextEquals("Decline").performClick()
        assertEquals(1, done.size)
        tap("pay.sheet.priceWork.p1.edit")
        rule.onNodeWithTag("pay.sheet.entries.confirm").assertTextEquals("Accept").performClick()
        tap("pay.sheet.priceWork.p1.delete")
        rule.onNodeWithTag("pay.sheet.entries.question").assertTextEquals("Delete this entry?\n\n$signAgain")
        rule.onNodeWithTag("pay.sheet.entries.confirm").performClick()
        assertEquals(listOf("add expense false", "edit priceWork p1 false", "delete priceWork p1 false"), done)
    }

    /** The line manager signed: the signed entries are closed, and what is added is a late extra, confirmed first. */
    @Test fun afterSignOffALateExtraIsAddedAndChanged() {
        val late = open.copy(mayAdd = false, mayAddLate = true, mayEdit = false, late = lateRows, changeWarning = signAgain)
        rule.setContent { SheetContent(PageState.Ready(sheet(late)), onBack = {}, entries = actions()) }
        rule.onNodeWithTag("pay.sheet.priceWork.p1.edit").assertDoesNotExist()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds("pay.sheet.late.l1.label"))
        rule.onNodeWithTag("pay.sheet.late.l1.label", useUnmergedTree = true).assertTextEquals("Changed, waiting for approval · £80.00")
        rule.onNodeWithText("Price work · J-1", useUnmergedTree = true).assertIsDisplayed()
        tap("pay.sheet.late.l1.edit")
        tap("pay.sheet.late.l2.delete")
        rule.onNodeWithTag("pay.sheet.entries.question").assertTextEquals("Delete this entry?")
        rule.onNodeWithTag("pay.sheet.entries.confirm").performClick()
        rule.onNodeWithTag("pay.sheet.late.l3.edit").assertDoesNotExist()
        tap("pay.sheet.entries.addExpense")
        rule.onNodeWithTag("pay.sheet.entries.question").assertTextEquals(lateConfirm)
        rule.onNodeWithText("Continue").performClick()
        assertEquals(listOf("edit priceWork l1 true", "delete expense l2 true", "add expense true"), done)
    }

    /** Known issue #810: a sheet nobody could read looks as if it had no entries. The form kept for one waits until it is read. */
    @Test fun aSheetThatCouldNotBeReadNeverUsesUpTheKeptForm() {
        val unread = sheet(open.copy(starts = emptyMap())).copy(exists = false, unread = true)
        var form: String? = "typed"
        var page by mutableStateOf<PageState<SheetDetail>>(PageState.Ready(sheet(open)))
        val given = mutableListOf<Pair<Int, String>>()
        val tester = StateRestorationTester(rule)
        tester.setContent {
            // Its view model goes with the app.
            DisposableEffect(Unit) { onDispose { form = null } }
            KeptEntryForm("timesheet_sam_1", page, now = { form }) { entries, filled -> given += entries.starts.size to filled }
        }
        rule.waitForIdle()
        page = PageState.Ready(unread)
        // Closed twice before the sheet is read.
        repeat(2) {
            tester.emulateSavedInstanceStateRestore()
            rule.waitForIdle()
        }
        assertEquals(emptyList<Pair<Int, String>>(), given)
        page = PageState.Ready(sheet(open))
        rule.waitForIdle()
        assertEquals(listOf(1 to "typed"), given)
    }

    /** Known issue #810: its entry has left the sheet, so the form is not brought back. */
    @Test fun aFormWhoseEntryHasGoneSaysSoInABoxOnEveryPhone() {
        val words = "This entry is no longer on the timesheet."
        rule.showUnderEachCondition(content = { EntryFormGone(words, onDismiss = { done += "ok" }) }) { condition ->
            rule.onNodeWithTag("pay.entry.reopen.gone").assertIsDisplayed().assertTextEquals(words)
            rule.assertTextsNotCut("pay.entry.reopen.gone")
            if (condition.dark) rule.textOf("pay.entry.reopen.gone").assertStandsOutInDark()
            done.clear()
            rule.onNodeWithTag("pay.entry.reopen.gone.ok").performClick()
            assertEquals(listOf("ok"), done)
        }
    }

    /** Known issue #810: Android closed the app over the form and the rulebook has no words for it at that moment. */
    @Test fun aFormThatCannotComeBackYetOffersTryAgainOnEveryPhone() {
        rule.showUnderEachCondition(content = { EntryFormWaiting(onRetry = { done += "again" }, onDismiss = { done += "cancel" }) }) { _ ->
            rule.onNodeWithTag("pay.entry.reopen.rulesUnavailable").assertIsDisplayed()
            rule.assertTextsNotCut("pay.entry.reopen.rulesUnavailable")
            done.clear()
            rule.pressBackInDialog()
            assertEquals("Back does not give up what was typed", emptyList<String>(), done)
            rule.onNodeWithTag("pay.entry.reopen.retry").performClick()
            rule.onNodeWithTag("pay.entry.reopen.cancel").performClick()
            assertEquals(listOf("again", "cancel"), done)
        }
    }

    @Test fun anExportedSheetSaysWhyNothingMayBeAdded() {
        val closed = open.copy(mayAdd = false, mayEdit = false, lockedMessage = "This timesheet has been exported.")
        var ui by mutableStateOf(OwnEntriesUi())
        var entries by mutableStateOf(closed)
        rule.setContent { SheetContent(PageState.Ready(sheet(entries)), onBack = {}, entries = actions(ui)) }
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds("pay.sheet.entries.addExpense"))
        rule.onNodeWithTag("pay.sheet.entries.locked").assertTextEquals("This timesheet has been exported.")
        rule.onNodeWithTag("pay.sheet.entries.addExpense").assertIsNotEnabled()
        rule.onNodeWithTag("pay.sheet.entries.addPriceWork").assertIsNotEnabled()
        // Open, but a save is running; then its words.
        entries = open
        ui = OwnEntriesUi("timesheet_sam_1", busy = true)
        rule.onNodeWithTag("pay.sheet.entries.addExpense").assertIsNotEnabled()
        ui = OwnEntriesUi("timesheet_sam_1", message = "Connect to the internet to change this")
        rule.onNodeWithTag("pay.sheet.entries.addExpense").assertIsEnabled()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag("pay.sheet.entries.message"))
        rule.onNodeWithTag("pay.sheet.entries.message").assertTextEquals("Connect to the internet to change this")
    }

    /** iOS `personNotices`: "Your signature was removed" is the last amber notice, until they have signed again; not red words by the tiles. */
    @Test fun aSignatureTakenOffIsAmongTheNoticesUntilTheySignAgain() {
        val removed = "Your signature was removed."
        var ui by mutableStateOf(OwnEntriesUi("timesheet_sam_1", signatureRemoved = removed))
        var shown by mutableStateOf(sheet(open).copy(labour = SheetLabour.Waiting("Loading bookings", failed = false)))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}, entries = actions(ui)) }
        fun notice() = rule.onNode(hasText(removed) and hasAnyAncestor(hasTestTag("pay.sheet.notices")), useUnmergedTree = true)
        notice().assertIsDisplayed()
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds("pay.sheet.entries.addExpense"))
        rule.onNodeWithTag("pay.sheet.entries.message").assertDoesNotExist()
        // The next entry changes.
        ui = ui.next("timesheet_sam_1").copy(busy = true)
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds("pay.sheet.notices"))
        notice().assertIsDisplayed()
        shown = shown.copy(operativeSigned = true)
        rule.waitForIdle()
        notice().assertDoesNotExist()
    }

    private val waiting = SheetEntry(
        "e1", "Parking", "Site visit", "2026-12-04", "£12.00", "pending", kind = "expense", shownAmount = "£0.00", shownAmountWas = "£12.00",
        declinedWaiting = "Declined, changed since, waiting for review",
    )
    private val declined = SheetEntry("p1", "Skirting", "Plot 4", "2026-12-02", "£120.50", "declined", kind = "priceWork", shownAmount = "£0.00", shownAmountWas = "£120.50")
    private val approved = SheetEntry("p2", "Doors", "", "2026-12-03", "£80.00", "approved", kind = "priceWork", shownAmount = "£80.00")

    /** 1.167.0, P764: the line manager's decisions show before anyone signs, and one changed since says it waits, at £0. */
    @Test fun aDeclinedEntryShowsNothingPaidBeforeAnyoneSigns() {
        var shown by mutableStateOf(sheet(open).copy(priceWork = listOf(declined, approved), expenses = listOf(waiting), decisionsApply = true))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}, entries = actions()) }
        fun holdsText(tag: String, words: String, there: Boolean = true) {
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds(tag))
            val node = rule.onNode(hasText(words) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
            if (there) node.assertExists() else node.assertDoesNotExist()
        }
        holdsText("pay.sheet.priceWork.p1", "Declined")
        rule.onNodeWithTag("pay.sheet.priceWork.p1.amount").assertContentDescriptionEquals("was £120.50, now £0.00")
        // Nobody signed: an entry nobody decided reads as approved too, so no word says it was.
        holdsText("pay.sheet.priceWork.p2", "Approved", there = false)
        holdsText("pay.sheet.expenses.e1", "Declined, changed since, waiting for review")
        rule.onNodeWithTag("pay.sheet.expenses.e1.amount").assertContentDescriptionEquals("was £12.00, now £0.00")
        // Still theirs to change.
        rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds("pay.sheet.expenses.e1.edit"))
        rule.onNodeWithTag("pay.sheet.expenses.e1.edit").assertIsEnabled()
        // Once the line manager signed, an approved one says so.
        shown = shown.copy(managerSigned = true)
        holdsText("pay.sheet.priceWork.p2", "Approved")
        // As it was exported, with no line manager's signature: no decision shows.
        shown = shown.copy(managerSigned = false, decisionsApply = false, priceWork = listOf(declined.copy(shownAmount = "£120.50", shownAmountWas = null)))
        holdsText("pay.sheet.priceWork.p1", "Declined", there = false)
    }

    @Test fun aDeclinedEntryFitsUnderEachPhoneCondition() {
        val shown = sheet(open).copy(priceWork = listOf(declined), expenses = listOf(waiting), decisionsApply = true)
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(shown), onBack = {}, entries = actions()) }) {
            for (tag in listOf("pay.sheet.priceWork.p1", "pay.sheet.expenses.e1.waiting", "pay.sheet.expenses.e1.edit")) {
                rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds(tag))
                rule.onNodeWithTag(tag, useUnmergedTree = true).assertExists()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun theEntriesFitUnderEachPhoneCondition() {
        val late = open.copy(mayAdd = false, mayAddLate = true, late = lateRows)
        val ui = OwnEntriesUi("timesheet_sam_1", message = "Connect to the internet to change this", signatureRemoved = "Your signature was removed.")
        val shown = sheet(late).copy(labour = SheetLabour.Waiting("Loading bookings", failed = false))
        rule.showUnderEachCondition(content = { SheetContent(PageState.Ready(shown), onBack = {}, entries = actions(ui)) }) {
            rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds("pay.sheet.notice.signatureRemoved"))
            rule.onNodeWithTag("pay.sheet.notice.signatureRemoved").assertIsDisplayed()
            rule.assertTextsNotCut("pay.sheet.notice.signatureRemoved")
            for (tag in listOf("pay.sheet.priceWork.p1.edit", "pay.sheet.late.l1.label", "pay.sheet.late.l1.delete", "pay.sheet.entries.addPriceWork", "pay.sheet.entries.addExpense")) {
                rule.onNodeWithTag("pay.sheet.page").performScrollToNode(holds(tag))
                rule.onNodeWithTag(tag, useUnmergedTree = true).assertExists()
                rule.assertTextsNotCut(tag)
            }
            for (tag in listOf("pay.sheet.entries.lateNote", "pay.sheet.entries.message")) {
                rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertIsDisplayed()
            }
        }
    }

    // MARK: - The form

    private class FakeForm(start: ClaimFormUi) : ClaimFormActions {
        var ui by mutableStateOf(start)
        var saves = 0
        override fun edit(change: (ClaimFields) -> ClaimFields) { ui = ui.copy(fields = change(ui.fields)) }
        override fun pickerOpened() = Unit
        override fun addEvidence(bring: suspend (refused: (String) -> Unit) -> PendingClaimEvidence?) = Unit
        override fun startAgain() = Unit
        override suspend fun mayCopy(fileName: String, declaredType: String?, sizeBytes: Long) = true
        override fun evidenceRefused(message: String) = Unit
        override fun removeKept(entry: JsonObject) = Unit
        override fun removePending(piece: PendingClaimEvidence) = Unit
        override fun stopWaiting() = Unit
        override fun save() { saves++ }
    }

    private val words = ClaimWords(
        addLabel = "Add Price Work", generateLabel = "", amountLabel = "Amount", approveLabel = "", editLabel = "", deleteLabel = "", saveChangesLabel = "Save changes",
        deleteConfirm = "", editReviewNote = "Goes back for approval.", approverNote = "", jobNumberLabel = "Job number", evidenceHeading = "Evidence", evidenceHelp = "Add a photo.",
        takePhoto = "Take photo", choosePhoto = "Choose photo", addSiteAudit = "Add site audit", addFile = "Add file", siteAuditNote = "", legacyReceiptNote = "",
        noEvidence = "No evidence yet.", evidenceLimit = "", notDrawnNote = "", unreadableNote = "", levelLabels = emptyMap(),
    )

    private fun form(check: ClaimFormCheck = ClaimFormCheck(null), fields: ClaimFields = ClaimFields(from = "2026-12-11"), editing: JsonObject? = null) =
        ClaimFormUi(editing, fields, emptyList(), emptyList(), emptyList(), 20, draftError = check.error, check = check, fromText = "Fri 11 Dec", toText = "Fri 11 Dec")

    @Composable
    private fun Form(fake: FakeForm, kind: String, title: String, onClose: () -> Unit = {}) = ClaimFormDialog(
        fake.ui, kind, words, fake, claimFolder = { File(rule.activity.cacheDir, "claims") }, onClose = onClose, onPickAudit = {}, onOpen = {},
        timesheet = OwnEntryFormLook(title, "Save changes"),
    )

    private fun scrollTo(tag: String) = rule.onNodeWithTag("pay.claims.form.page").performScrollToNode(holds(tag))

    @Test fun priceWorkIsFilledInWithWhatTheRulebookOffers() {
        val fake = FakeForm(form(ClaimFormCheck(null, jobNumbers = listOf("J-1", "J-12"), managers = listOf("Pat Manager"))))
        rule.setContentWithoutKeyboard { Form(fake, "priceWork", "Add Price Work") }
        rule.onNodeWithText("Job number (required)").assertIsDisplayed()
        scrollTo("pay.claims.form.jobNumber.suggestion.1")
        rule.onNodeWithTag("pay.claims.form.jobNumber.suggestion.1").performClick()
        scrollTo("pay.claims.form.amount")
        // The keyboard shortens the page a moment later: on Android 14 it moved the manager's name from under the tap.
        rule.stillAfter("pay.claims.form.page") { rule.onNodeWithTag("pay.claims.form.amount").performTextInput("120.50") }
        scrollTo("pay.claims.form.agreedManager.suggestion.0")
        rule.onNodeWithTag("pay.claims.form.agreedManager.suggestion.0").performClick()
        scrollTo("pay.claims.form.addEndDate")
        rule.onNodeWithTag("pay.claims.form.to").assertDoesNotExist()
        rule.onNodeWithTag("pay.claims.form.addEndDate").assertIsOff().performClick()
        rule.onNodeWithTag("pay.claims.form.addEndDate").assertIsOn()
        scrollTo("pay.claims.form.to")
        rule.onNodeWithTag("pay.claims.form.to").assertIsDisplayed()
        assertEquals(ClaimFields(jobNumber = "J-12", amount = "120.50", from = "2026-12-11", to = "2026-12-11", agreedManager = "Pat Manager", hasEnd = true), fake.ui.fields)
        scrollTo("pay.claims.form.save")
        rule.onNodeWithTag("pay.claims.form.save").assertTextEquals("Add price work").performClick()
        assertEquals(1, fake.saves)
    }

    /** A timesheet entry has no Add in the bar, so what is gone is said on the Evidence card and right above its one Save. */
    @Test fun aReceiptThatIsGoneIsSaidRightAboveSave() {
        val fake = FakeForm(form().copy(picksGone = 1))
        rule.setContent { Form(fake, "expense", "Add Expense") }
        rule.onNodeWithTag("pay.claims.form.goneTop").assertDoesNotExist()
        scrollTo("pay.claims.form.evidence.gone")
        scrollTo("pay.claims.form.gone")
        rule.onNodeWithTag("pay.claims.form.gone").assertIsDisplayed()
    }

    /** Once Save is pressed the entry may already be on its way: there is no way out that looks like a cancel (iOS `.disabled(saving != nil)`). */
    @Test fun theFormCannotBeLeftWhileItSaves() {
        val fake = FakeForm(form().copy(saving = 1 to 1))
        var closed = 0
        rule.setContent { Form(fake, "expense", "Add Expense", onClose = { closed++ }) }
        rule.pressBackInDialog()
        rule.onNodeWithTag("pay.claims.form.back").assertDoesNotExist()
        scrollTo("pay.claims.form.cancel")
        rule.onNodeWithTag("pay.claims.form.cancel").assertIsNotEnabled()
        assertEquals(0, closed)
        // Refused or failed: the form is open again, and can be left.
        fake.ui = fake.ui.copy(saving = null)
        rule.onNodeWithTag("pay.claims.form.cancel").assertIsEnabled().performClick()
        rule.pressBackInDialog()
        rule.waitForIdle()
        assertEquals(2, closed)
    }

    @Test fun whatIsMissingShowsUnderItsFieldOnceStarted() {
        val missing = ClaimFormCheck("Enter an amount.", ClaimFieldErrors(amount = "Enter an amount.", evidence = "Add at least one receipt."))
        val fake = FakeForm(form(missing))
        rule.setContentWithoutKeyboard { Form(fake, "expense", "Add Expense") }
        rule.onNodeWithTag("pay.claims.form.amount.error").assertDoesNotExist()
        // The page's own title has the same tag.
        rule.onNode(hasTestTag("pay.claims.form.title") and hasSetTextAction()).performTextInput("Parking")
        scrollTo("pay.claims.form.amount.error")
        rule.onNodeWithTag("pay.claims.form.amount.error").assertTextEquals("Enter an amount.")
        scrollTo("pay.claims.form.evidence.missing")
        rule.onNodeWithTag("pay.claims.form.evidence.missing").assertTextEquals("Add at least one receipt.")
        // An expense has no manager and one date.
        rule.onNodeWithTag("pay.claims.form.agreedManager").assertDoesNotExist()
        scrollTo("pay.claims.form.save")
        rule.onNodeWithTag("pay.claims.form.save").assertTextEquals("Add expense").assertIsNotEnabled()
        rule.onNodeWithTag("pay.claims.form.error").assertDoesNotExist()
    }

    @Test fun theFormFitsUnderEachPhoneCondition() {
        val check = ClaimFormCheck("Add the job number.", ClaimFieldErrors(jobNumber = "Add the job number for this price work."), listOf("J-1"), listOf("Pat Manager"))
        val fake = FakeForm(form(check, ClaimFields(title = "Skirting", from = "2026-12-11", to = "2026-12-11", hasEnd = true), JsonObject(emptyMap())))
        rule.showUnderEachCondition(content = { Form(fake, "priceWork", "Edit Price Work") }) {
            for (tag in listOf("jobNumber.error", "jobNumber.suggestion.0", "agreedManager.suggestion.0", "addEndDate", "to", "save")) {
                scrollTo("pay.claims.form.$tag")
                rule.onNodeWithTag("pay.claims.form.$tag").assertExists()
                rule.assertTextsNotCut("pay.claims.form.$tag")
            }
            // The PAYE claim's note is not a timesheet's.
            rule.onNodeWithTag("pay.claims.form.editNote").assertDoesNotExist()
        }
    }
}
