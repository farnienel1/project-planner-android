package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.offline.NEEDS_INTERNET
import us.projectplanner.android.ui.offline.assertTypingOutlastsTheSignal
import us.projectplanner.android.ui.stillAfter
import us.projectplanner.android.ui.theme.PPFamily
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import us.projectplanner.android.ui.textOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.PendingClaimEvidence
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.assertIsNamedRadioButton
import us.projectplanner.android.ui.assertNoUnnamedToggles
import us.projectplanner.android.ui.isRole
import us.projectplanner.android.ui.pay.claims.Approver
import us.projectplanner.android.ui.pay.claims.ClaimCard
import us.projectplanner.android.ui.pay.claims.ClaimFields
import us.projectplanner.android.ui.pay.claims.ClaimFormActions
import us.projectplanner.android.ui.pay.claims.ClaimFormUi
import us.projectplanner.android.ui.pay.claims.ClaimNotice
import us.projectplanner.android.ui.pay.claims.ClaimWords
import java.io.File
import us.projectplanner.android.ui.AskedKeyboard
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.dates.OrgCalendarForTests
import us.projectplanner.android.ui.dates.WithOrgCalendar
import us.projectplanner.android.ui.dates.waitForDayGrid

/**
 * The Add price work form (iOS `AddPayeClaimSheet` in `PayeClaimsViews`) with a stand-in controller: the approvers, the
 * days' words and every check stand in for the rulebook's answers, which the form only shows. What is tested is the
 * wiring: a tap on an approver edits the draft's `approver` (also while saving, as iOS), and the days are named buttons.
 */
@RunWith(AndroidJUnit4::class)
class ClaimFormDialogTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Stands in for `ClaimFormController`: keeps the form's state and records each edit. */
    private class FakeForm(start: ClaimFormUi) : ClaimFormActions {
        var ui by mutableStateOf(start)
        val edits = mutableListOf<ClaimFields>()
        override fun edit(change: (ClaimFields) -> ClaimFields) {
            val fields = change(ui.fields)
            edits += fields
            ui = ui.copy(fields = fields)
        }
        override fun pickerOpened() = Unit
        override fun addEvidence(bring: suspend (refused: (String) -> Unit) -> PendingClaimEvidence?) = Unit
        var startsAgain = 0
        override fun startAgain() { startsAgain++ }
        override suspend fun mayCopy(fileName: String, declaredType: String?, sizeBytes: Long) = true
        override fun evidenceRefused(message: String) = Unit
        val removed = mutableListOf<String>()
        override fun removeKept(entry: JsonObject) { removed += "kept" }
        override fun removePending(piece: PendingClaimEvidence) { removed += "pending" }
        override fun stopWaiting() { ui = ui.copy(addingEvidence = 0) }
        var saves = 0
        override fun save() { saves++ }
    }

    private val words = ClaimWords(
        addLabel = "Add price work", generateLabel = "Generate", amountLabel = "Amount", approveLabel = "Approve", editLabel = "Edit",
        deleteLabel = "Delete", saveChangesLabel = "Save changes", deleteConfirm = "Delete?", editReviewNote = "", approverNote = "Who approves this.",
        jobNumberLabel = "Job number", evidenceHeading = "Evidence", evidenceHelp = "Add a photo.", takePhoto = "Take photo", choosePhoto = "Choose photo",
        addSiteAudit = "Add site audit", addFile = "Add file", siteAuditNote = "", legacyReceiptNote = "", noEvidence = "No evidence yet.",
        evidenceLimit = "Up to 5.", notDrawnNote = "", unreadableNote = "", levelLabels = mapOf("manager" to "Line manager", "admin" to "Admin"),
    )

    private val keptReceipt = buildJsonObject { put("name", "receipt.jpg"); put("path", "claims/receipt.jpg") }

    private fun pendingPhoto() =
        PendingClaimEvidence(UploadSource(File(rule.activity.cacheDir, "photo.jpg"), "photo.jpg", "image/jpeg", photo = true), "photo.jpg", "photo")

    private fun form(saving: Pair<Int, Int>? = null, notice: ClaimNotice? = null, withEvidence: Boolean = false) = ClaimFormUi(
        editing = null,
        fields = ClaimFields(from = "2026-12-01", to = "2026-12-01", approver = "mia"),
        kept = if (withEvidence) listOf(keptReceipt) else emptyList(),
        pending = if (withEvidence) listOf(pendingPhoto()) else emptyList(),
        approvers = listOf(Approver("mia", "Mia Manager", "manager"), Approver("ada", "Ada Admin", "admin")),
        evidenceMax = 5,
        fromText = "Tue 1 Dec",
        toText = "Tue 1 Dec",
        saving = saving,
        notice = notice,
    )

    /** The organisation's calendar for the From and To pickers (known issue #135), on the app's engine. */
    private val calendar = OrgCalendarForTests.calendar()

    private fun show(fake: FakeForm, kind: String = "priceWork", words: ClaimWords = this.words) {
        rule.setContent {
            WithOrgCalendar(calendar) {
                ClaimFormDialog(fake.ui, kind, words, fake, claimFolder = { File(rule.activity.cacheDir, "claims") }, onClose = {}, onPickAudit = {}, onOpen = {})
            }
        }
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("pay.claims.form.page").performScrollToNode(hasTestTag(tag))

    @Test fun aTapOnAnApproverPicksItForTheDraft() {
        val fake = FakeForm(form())
        show(fake)
        scrollTo("pay.claims.form.approver.ada")
        rule.onNodeWithTag("pay.claims.form.approver.mia").assertIsNamedRadioButton("Mia Manager (Line manager)").assertIsSelected()
        rule.onNodeWithTag("pay.claims.form.approver.ada").assertIsNamedRadioButton("Ada Admin (Admin)").assertIsNotSelected().assertIsEnabled()
        rule.onNodeWithText("Ada Admin (Admin)", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("ada"), fake.edits.map { it.approver })
        rule.onNodeWithTag("pay.claims.form.approver.ada").assertIsSelected()
        rule.onNodeWithTag("pay.claims.form.approver.mia").assertIsNotSelected()
        rule.assertNoUnnamedToggles()
    }

    /**
     * Owner decision 14 Dec (match the iPhone): while saving ("Uploading…" / "Adding…") and while the save waits for the
     * server (known issue #128, the amber and the red note), the approver rows, the evidence's Remove buttons and its
     * Add evidence buttons stay usable, as on iOS: its approver `Picker` (`PayeClaimsViews.swift:1061–1070`) and
     * `ClaimEvidenceEditor`'s rows and source buttons (`ClaimEvidenceEditor.swift:51–59`, :63–96) are never disabled;
     * only Cancel and Add / Save are (:984, :992).
     */
    @Test fun whileSavingOrWaitingTheApproversAndRemoveStayUsableAsOnIos() {
        val states = listOf(
            "saving" to form(saving = 0 to 1, withEvidence = true),
            "waiting" to form(notice = ClaimNotice.WaitingForServer(ServerWaitState.WAITING), withEvidence = true),
            "not confirmed" to form(notice = ClaimNotice.WaitingForServer(ServerWaitState.NOT_CONFIRMED), withEvidence = true),
        )
        val fake = FakeForm(states.first().second)
        show(fake)
        for ((name, start) in states) {
            fake.ui = start
            fake.edits.clear()
            fake.removed.clear()
            rule.waitForIdle()
            scrollTo("pay.claims.form.approver.ada")
            rule.onNodeWithTag("pay.claims.form.approver.ada").assertIsNamedRadioButton("Ada Admin (Admin)").assertIsEnabled()
            rule.onNodeWithText("Ada Admin (Admin)", useUnmergedTree = true).performClick()
            rule.waitForIdle()
            assertEquals(name, listOf("ada"), fake.edits.map { it.approver })
            scrollTo("pay.claims.form.pending.0")
            rule.onNodeWithTag("pay.claims.form.kept.0.remove", useUnmergedTree = true).performClick()
            rule.onNodeWithTag("pay.claims.form.pending.0.remove", useUnmergedTree = true).performClick()
            rule.waitForIdle()
            assertEquals(name, listOf("kept", "pending"), fake.removed)
            listOf("pay.claims.form.takePhoto", "pay.claims.form.choosePhoto", "pay.claims.form.addSiteAudit", "pay.claims.form.addFile").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertIsEnabled()
            }
        }
    }

    /** The claim this page was left with is still being added: that is all there is, with Cancel; Add in the bar is off. */
    @Test fun whileAnEarlierClaimIsBeingAddedThereIsNothingToFillIn() {
        val fake = FakeForm(form().copy(waitsForEarlier = true, fields = ClaimFields(title = "Tiling", from = "2026-12-01", to = "2026-12-01", approver = "mia", amount = "10")))
        show(fake)
        rule.onNodeWithTag("pay.claims.form.waits").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.form.details").assertDoesNotExist()
        rule.onNodeWithTag("pay.claims.form.save").assertDoesNotExist()
        rule.onNodeWithTag("pay.claims.form.saveTop").assertIsNotEnabled()
        rule.onNodeWithTag("pay.claims.form.cancel").assertIsEnabled()
        // Sent, with no answer yet: the note its own form shows.
        fake.ui = fake.ui.copy(earlierWait = ServerWaitState.WAITING)
        rule.waitForIdle()
        rule.onNodeWithTag("pay.claims.form.waits.waitingForServer").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.form.details").assertDoesNotExist()
    }

    /** With no save under way and no wait, the same evidence can be removed too. */
    @Test fun withNoSaveOrWaitEvidenceCanBeRemoved() {
        val fake = FakeForm(form(withEvidence = true))
        show(fake)
        scrollTo("pay.claims.form.pending.0")
        // iOS `ClaimEvidenceEditor` rows: a 34-point tile.
        rule.assertFamilyTile("pay.claims.form.kept.0", PPFamily.Plan, 34.dp)
        rule.onNodeWithTag("pay.claims.form.kept.0.remove", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("pay.claims.form.pending.0.remove", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("kept", "pending"), fake.removed)
    }

    /** Each day is one named button, the whole row, read with its label and day, that opens the calendar. */
    @Test fun eachDayIsANamedButtonThatOpensTheCalendar() {
        show(FakeForm(form()))
        scrollTo("pay.claims.form.to")
        rule.onNodeWithTag("pay.claims.form.from").assert(isRole(Role.Button)).assertTextEquals("From", "Tue 1 Dec").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("pay.claims.form.to").assert(isRole(Role.Button)).assertTextEquals("To", "Tue 1 Dec").performClick()
        rule.onNodeWithTag("pay.claims.form.to.ok").assertExists()
        // The organisation's calendar opens on the day shown (known issue #135).
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("pay.claims.form.to.calendar.day.2026-12-01").assertIsSelected()
        // iOS `in: from...` (PayeClaimsViews.swift:1041): "To" only offers days from "From" (1 Dec) on, so it cannot page back to November.
        rule.onNodeWithTag("pay.claims.form.to.calendar.day.2026-12-02").assertIsEnabled()
        rule.onNodeWithTag("pay.claims.form.to.calendar.previous").assertIsNotEnabled()
    }

    /** The phone turned with the calendar open: it is still there, not gone as if the day had been given up. */
    @Test fun theCalendarStaysOpenWhenThePhoneIsTurned() {
        val tester = StateRestorationTester(rule)
        tester.setContent { WithOrgCalendar(calendar) { DayField("To", "2026-12-01", "Tue 1 Dec", "day") {} } }
        rule.onNodeWithTag("day").performClick()
        rule.onNodeWithTag("day.ok").assertExists()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("day.ok").assertExists()
    }

    /** iOS `TextField`: the keyboard starts a sentence with a capital. */
    @Test fun aBoxStartsWithACapital() {
        val keyboard = AskedKeyboard()
        rule.setContent { keyboard.Watch { FormField("Description", "", "box") {} } }
        keyboard.assertStartsWithACapital(rule, "box")
    }

    private val money = form().copy(currency = "GBP", currencySymbol = "£", jobNumberMax = 60)

    /** iOS `AddPayeClaimSheet`: the job number is required and stops at its length, the approver is required, the amount shows its currency. */
    @Test fun priceWorkSaysWhatIsRequiredAndShowsTheCurrency() {
        val fake = FakeForm(money)
        show(fake)
        scrollTo("pay.claims.form.jobNumber")
        rule.onNodeWithText("Job number (required)").assertExists()
        rule.onNodeWithTag("pay.claims.form.jobNumber").performTextInput("7".repeat(70))
        assertEquals("7".repeat(60), fake.edits.last().jobNumber)
        scrollTo("pay.claims.form.approverLabel")
        rule.onNodeWithTag("pay.claims.form.approverLabel").assertTextEquals("Approved by (required)")
        scrollTo("pay.claims.form.amount")
        rule.onNodeWithText("Amount (GBP)").assertExists()
        rule.onNodeWithText("Add price work", useUnmergedTree = true).assertExists()
    }

    /** An expense's job number stays optional. */
    @Test fun anExpensesJobNumberIsNotRequired() {
        show(FakeForm(money), kind = "expense")
        scrollTo("pay.claims.form.jobNumber")
        rule.onNodeWithText("Job number").assertExists()
        rule.onNodeWithText("Job number (required)").assertDoesNotExist()
        rule.onNodeWithTag("pay.claims.form.approverLabel").assertDoesNotExist()
    }

    /** The rulebook's message is on the card it is about; a file that could not be added comes first on the Evidence card. */
    @Test fun theMessageIsOnTheCardItIsAbout() {
        val cards = mapOf("No name" to ClaimCard.DETAILS, "Bad days" to ClaimCard.DATES, "No approver" to ClaimCard.APPROVER, "No amount" to ClaimCard.AMOUNT, "No evidence" to ClaimCard.EVIDENCE)
        val fake = FakeForm(money.copy(fields = money.fields.copy(title = "Tiling")))
        show(fake, words = words.copy(formEvidenceHeading = "Evidence (at least one)", messageCards = cards))
        fun top(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y
        for ((message, field) in listOf(
            "No name" to "pay.claims.form.jobNumber", "Bad days" to "pay.claims.form.to", "No approver" to "pay.claims.form.approver.ada", "No amount" to "pay.claims.form.amount",
        )) {
            fake.ui = fake.ui.copy(draftError = message)
            rule.waitForIdle()
            scrollTo("pay.claims.form.error")
            rule.onNodeWithTag("pay.claims.form.error").assertTextEquals(message)
            // iOS `PayeClaimFormCard`: each group stands in its own white card, with its message.
            rule.onNode(hasTestTag("pay.claims.form.error") and hasAnyAncestor(hasTestTag("pay.claims.form.card.${cards.getValue(message).name.lowercase()}"))).assertExists()
            assertTrue("$message is under its own field", top("pay.claims.form.error") > top(field) && top("pay.claims.form.error") - top(field) < 400 * rule.density.density)
        }
        fake.ui = fake.ui.copy(draftError = "No evidence")
        rule.waitForIdle()
        scrollTo("pay.claims.form.error")
        rule.onNodeWithTag("pay.claims.form.error").assertTextEquals("No evidence")
        fake.ui = fake.ui.copy(evidenceError = "Too big")
        rule.waitForIdle()
        scrollTo("pay.claims.form.evidenceError")
        rule.onNodeWithTag("pay.claims.form.evidenceError").assertTextEquals("Too big")
        rule.onNodeWithTag("pay.claims.form.error").assertDoesNotExist()
        rule.onNodeWithText("Evidence (at least one)").assertExists()
        // A receipt picked before Android closed the app and gone since: on its card, and beside Save.
        fake.ui = fake.ui.copy(evidenceError = null, picksGone = 1)
        rule.waitForIdle()
        for (tag in listOf("pay.claims.form.evidence.gone", "pay.claims.form.gone")) {
            scrollTo(tag)
            rule.onNodeWithTag(tag).assertTextEquals("A photo or file you picked is no longer on this phone, so it is not on this form. Add it again.")
        }
        // Right above Save: whoever can tap Save can read it.
        scrollTo("pay.claims.form.save")
        rule.onNodeWithTag("pay.claims.form.gone").assertIsDisplayed()
        fake.ui = fake.ui.copy(picksGone = 0)
        rule.waitForIdle()
        rule.onNodeWithTag("pay.claims.form.gone").assertDoesNotExist()
        // One the form does not know is under the whole form.
        fake.ui = fake.ui.copy(evidenceError = null, draftError = "Something else")
        rule.waitForIdle()
        scrollTo("pay.claims.form.error")
        rule.onNodeWithTag("pay.claims.form.error").assertTextEquals("Something else")
    }

    /** Known issue #810: Add / Save in the bar can be pressed at once, so a receipt that is gone is said where the form opens. */
    @Test fun aReceiptThatIsGoneIsSaidBeforeAnythingIsScrolled() {
        val gone = "pay.claims.form.goneTop"
        val fake = FakeForm(form().copy(picksGone = 1))
        rule.showUnderEachCondition(
            content = { WithOrgCalendar(calendar) { ClaimFormDialog(fake.ui, "priceWork", words, fake, claimFolder = { File(rule.activity.cacheDir, "claims") }, onClose = {}, onPickAudit = {}, onOpen = {}) } },
        ) { condition ->
            rule.onNodeWithTag("pay.claims.form.saveTop").assertIsEnabled()
            rule.onNodeWithTag(gone).assertIsDisplayed().assertTextEquals("A photo or file you picked is no longer on this phone, so it is not on this form. Add it again.")
            rule.assertTextsNotCut(gone)
            if (condition.dark) rule.textOf(gone).assertStandsOutInDark()
            // The two further down say the same, at every size too.
            for (tag in listOf("pay.claims.form.evidence.gone", "pay.claims.form.gone")) {
                scrollTo(tag)
                rule.assertTextsNotCut(tag)
            }
        }
    }

    /** A form with no answer from the rulebook: Try again asks again. Before, it closed the form and deleted its picks. */
    @Test fun tryAgainAsksAgainAndDoesNotCloseTheForm() {
        val fake = FakeForm(form(withEvidence = true).copy(evidenceMax = null, picksGone = 1))
        var closed = 0
        rule.setContent {
            WithOrgCalendar(calendar) { ClaimFormDialog(fake.ui, "priceWork", words, fake, claimFolder = { File(rule.activity.cacheDir, "claims") }, onClose = { closed++ }, onPickAudit = {}, onOpen = {}) }
        }
        rule.onNodeWithTag("pay.claims.form.saveTop").assertIsNotEnabled()
        rule.onNodeWithTag("pay.claims.form.retry").performClick()
        rule.waitForIdle()
        assertEquals(1 to 0, fake.startsAgain to closed)
        fake.ui = fake.ui.copy(evidenceMax = 5)
        rule.waitForIdle()
        rule.onNodeWithTag("pay.claims.form.goneTop").assertIsDisplayed()
    }

    /** What is about to be attached, under each picked file's name (iOS `PendingPayeClaimEvidence.typeText`). */
    @Test fun aPickedFileSaysWhatItIsAndHowBig() {
        val file = File(rule.activity.cacheDir, "picked.bin").apply { writeBytes(ByteArray(2_000)) }
        fun piece(kind: String) = PendingClaimEvidence(UploadSource(file, "x", null, photo = kind == "photo"), "Name", kind)
        show(FakeForm(form().copy(pending = listOf(piece("photo"), piece("file"), piece("personalSiteAudit")))))
        val said = listOf("Photo · JPEG · 2", "PDF · 2", "Personal site audit · a PDF copy is attached when you add")
        said.forEachIndexed { i, text ->
            scrollTo("pay.claims.form.pending.$i")
            rule.onNode(hasText(text, substring = true) and hasAnyAncestor(hasTestTag("pay.claims.form.pending.$i")), useUnmergedTree = true).assertExists()
        }
    }

    /** The note that a change goes back to Needs review shows only once the item was reviewed. */
    @Test fun theReviewNoteShowsOnlyForAnItemAlreadyReviewed() {
        val fake = FakeForm(form().copy(editing = keptReceipt))
        show(fake, words = words.copy(editReviewNote = "Goes back to Needs review."))
        scrollTo("pay.claims.form.save")
        rule.onNodeWithText("Goes back to Needs review.").assertDoesNotExist()
        rule.onNodeWithText("Save changes", useUnmergedTree = true).assertExists()
        fake.ui = fake.ui.copy(reviewed = true)
        rule.waitForIdle()
        scrollTo("pay.claims.form.save")
        rule.onNodeWithText("Goes back to Needs review.").assertExists()
    }

    /** While a pick is still on its way (copied, checked, cleaned), Save is off: a save now would go without it. */
    @Test fun whileAPickIsBeingAddedSaveIsOff() {
        val fake = FakeForm(form().copy(addingEvidence = 1))
        show(fake)
        scrollTo("pay.claims.form.save")
        rule.onNodeWithTag("pay.claims.form.save").assertIsNotEnabled().performClick()
        rule.waitForIdle()
        assertEquals(0, fake.saves)
        // Known issue #1131: a photo out of the cloud may never come, so the form can go on without it.
        scrollTo("pay.claims.form.coming.stop")
        rule.onNodeWithTag("pay.claims.form.coming").assertTextEquals("Preparing\u2026")
        rule.onNodeWithTag("pay.claims.form.coming.stop").performClick()
        rule.onNodeWithTag("pay.claims.form.coming").assertDoesNotExist()
        scrollTo("pay.claims.form.save")
        rule.onNodeWithTag("pay.claims.form.save").assertIsEnabled()
    }

    /**
     * An evidence check with no rulebook answer shows "Couldn't load the rules — try again" on the Evidence card. While
     * the save waits for the server the wait note stays and Try again still works, as Add evidence does on iOS (a pick
     * added then joins the form, not the save under way).
     */
    @Test fun anEvidenceCheckWithNoAnswerShowsOnTheEvidenceCardAlsoWhileWaiting() {
        var retries = 0
        val fake = FakeForm(form().copy(evidenceRetry = { retries++ }))
        show(fake)
        scrollTo("pay.claims.form.evidence.retry")
        rule.onNodeWithTag("pay.claims.form.evidence.rulesUnavailable").assertExists()
        rule.onNodeWithTag("pay.claims.form.evidence.retry").performClick()
        rule.waitForIdle()
        assertEquals(1, retries)
        fake.ui = fake.ui.copy(notice = ClaimNotice.WaitingForServer(ServerWaitState.WAITING))
        rule.waitForIdle()
        // Under the form, whatever part of it is in sight: the Add / Save in the bar is pressed from anywhere.
        rule.onNodeWithTag("pay.claims.form.notice.waitingForServer").assertIsDisplayed()
        rule.onNodeWithTag("pay.claims.form.evidence.rulesUnavailable").assertExists()
        scrollTo("pay.claims.form.evidence.retry")
        rule.onNodeWithTag("pay.claims.form.evidence.retry").performClick()
        rule.waitForIdle()
        assertEquals(2, retries)
    }

    /**
     * Launch checklist 6.7: the Add price work form at the largest text and in dark mode, alone and together: Cancel and
     * Add on the bar, the fields, the days, the approvers, the evidence buttons and Add at the bottom can be reached and pressed, with their
     * words drawn whole. The form opens in a window of its own, the phone's full size, so the small phone does not
     * apply to it (checked by hand, see the PR).
     */
    @Test fun staysUsableAtTheLargestTextAndInDarkMode() {
        val fake = FakeForm(money)
        var closes = 0
        rule.showUnderEachCondition(
            conditions = listOf(PhoneCondition.LargeText, PhoneCondition.Dark, PhoneCondition.LargeTextDarkSmallScreen),
            content = {
                ClaimFormDialog(fake.ui, "priceWork", words, fake, claimFolder = { File(rule.activity.cacheDir, "claims") }, onClose = { closes++ }, onPickAudit = {}, onOpen = {})
            },
        ) { condition ->
            // iOS's toolbar: Cancel and Add on the bar, the title between them.
            for (tag in listOf("pay.claims.form.cancel", "pay.claims.form.saveTop")) {
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            listOf("pay.claims.form.jobNumber", "pay.claims.form.from", "pay.claims.form.to", "pay.claims.form.approver.mia", "pay.claims.form.approver.ada").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
            }
            rule.assertTextsNotCut("pay.claims.form.approver.ada")
            if (condition.dark) rule.textOf("pay.claims.form.approver.ada").assertStandsOutInDark()
            listOf("pay.claims.form.takePhoto", "pay.claims.form.choosePhoto", "pay.claims.form.addSiteAudit", "pay.claims.form.addFile").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            scrollTo("pay.claims.form.amount")
            rule.onNodeWithTag("pay.claims.form.amount").assertUsable()
            scrollTo("pay.claims.form.save")
            rule.onNodeWithTag("pay.claims.form.save").assertUsable()
            rule.assertTextsNotCut("pay.claims.form.save")
            scrollTo("pay.claims.form.cancel")
            rule.onNodeWithTag("pay.claims.form.cancel").performClick()
        }
        assertEquals(3, closes)
    }

    /** iOS `AddPayeClaimSheet`'s toolbar: Cancel, and an Add / Save that is on exactly when the button at the bottom is. */
    @Test fun theBarHasCancelAndAdd() {
        val fake = FakeForm(form().copy(addingEvidence = 1))
        show(fake)
        rule.onNodeWithTag("pay.claims.form.back").assertDoesNotExist()
        rule.onNodeWithTag("pay.claims.form.cancel").assertTextEquals("Cancel")
        rule.onNodeWithTag("pay.claims.form.saveTop").assertTextEquals("Add").assertIsNotEnabled()
        fake.ui = fake.ui.copy(addingEvidence = 0)
        rule.onNodeWithTag("pay.claims.form.saveTop").assertIsEnabled().performClick()
        assertEquals(1, fake.saves)
        fake.ui = fake.ui.copy(editing = keptReceipt)
        rule.onNodeWithTag("pay.claims.form.saveTop").assertTextEquals("Save")
    }

    /** Claims are online only (`offlineAvailability`): said at the top, before anything is typed. */
    @Test fun withoutASignalTheFormSaysSoAtItsTop() {
        val fake = FakeForm(form().copy(offlineMessage = "Connect to the internet to change this"))
        show(fake)
        rule.onNodeWithTag("pay.claims.form.offlineTop").assertUsable()
        rule.onNodeWithTag("pay.claims.form.saveTop").assertIsNotEnabled()
        rule.runOnIdle { fake.ui = fake.ui.copy(offlineMessage = null) }
        rule.onNodeWithTag("pay.claims.form.offlineTop").assertDoesNotExist()
        rule.onNodeWithTag("pay.claims.form.saveTop").assertIsEnabled()
    }

    /** Failed before: the words at the top were a row that came and went, and every field below it was then a new one. */
    @Test fun theSignalGoingAndComingNeverTakesTheKeyboardFromAClaim() {
        val fake = FakeForm(form())
        show(fake)
        // Not the name: the bar's own title carries the tag "pay.claims.form.title" too.
        scrollTo("pay.claims.form.details")
        rule.assertTypingOutlastsTheSignal("pay.claims.form.details") { online -> fake.ui = fake.ui.copy(offlineMessage = if (online) null else NEEDS_INTERNET) }
    }

    /** iOS's grey words in the empty fields ("Optional", "0.00"). */
    @Test fun anEmptyFieldSaysWhatItTakes() {
        show(FakeForm(money.copy(fields = money.fields.copy(details = "", jobNumber = "", amount = ""))))
        // The first field brings the keyboard, which moves the page: a tap aimed before that has settled is lost.
        scrollTo("pay.claims.form.details")
        rule.stillAfter("pay.claims.form.page") { rule.onNodeWithTag("pay.claims.form.details").performClick() }
        rule.onNodeWithText("Optional", useUnmergedTree = true).assertExists()
        for ((tag, hint) in listOf("jobNumber" to "Required", "amount" to "0.00")) {
            scrollTo("pay.claims.form.$tag")
            rule.onNodeWithTag("pay.claims.form.$tag").performClick().assertIsFocused()
            rule.onNodeWithText(hint, useUnmergedTree = true).assertExists()
        }
    }
}
