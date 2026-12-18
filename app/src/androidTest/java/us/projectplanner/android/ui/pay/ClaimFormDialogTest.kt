package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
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
import us.projectplanner.android.ui.pay.claims.ClaimFields
import us.projectplanner.android.ui.pay.claims.ClaimFormActions
import us.projectplanner.android.ui.pay.claims.ClaimFormUi
import us.projectplanner.android.ui.pay.claims.ClaimNotice
import us.projectplanner.android.ui.pay.claims.ClaimWords
import java.io.File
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
        override fun addEvidence(piece: PendingClaimEvidence) = Unit
        override suspend fun <T> whileAddingEvidence(block: suspend () -> T): T = block()
        override suspend fun mayCopy(fileName: String, declaredType: String?, sizeBytes: Long) = true
        override fun evidenceRefused(message: String) = Unit
        val removed = mutableListOf<String>()
        override fun removeKept(entry: JsonObject) { removed += "kept" }
        override fun removePending(piece: PendingClaimEvidence) { removed += "pending" }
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

    private fun show(fake: FakeForm) {
        rule.setContent {
            WithOrgCalendar(calendar) {
                ClaimFormDialog(fake.ui, "priceWork", words, fake, claimFolder = { File(rule.activity.cacheDir, "claims") }, onClose = {}, onPickAudit = {}, onOpen = {})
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

    /** With no save under way and no wait, the same evidence can be removed too. */
    @Test fun withNoSaveOrWaitEvidenceCanBeRemoved() {
        val fake = FakeForm(form(withEvidence = true))
        show(fake)
        scrollTo("pay.claims.form.pending.0")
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

    /** While a pick is still on its way (copied, checked, cleaned), Save is off: a save now would go without it. */
    @Test fun whileAPickIsBeingAddedSaveIsOff() {
        val fake = FakeForm(form().copy(addingEvidence = 1))
        show(fake)
        scrollTo("pay.claims.form.save")
        rule.onNodeWithTag("pay.claims.form.save").assertIsNotEnabled().performClick()
        rule.waitForIdle()
        assertEquals(0, fake.saves)
        fake.ui = fake.ui.copy(addingEvidence = 0)
        rule.waitForIdle()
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
        scrollTo("pay.claims.form.notice.waitingForServer")
        rule.onNodeWithTag("pay.claims.form.notice.waitingForServer").assertExists()
        rule.onNodeWithTag("pay.claims.form.evidence.rulesUnavailable").assertExists()
        scrollTo("pay.claims.form.evidence.retry")
        rule.onNodeWithTag("pay.claims.form.evidence.retry").performClick()
        rule.waitForIdle()
        assertEquals(2, retries)
    }

    /**
     * Launch checklist 6.7: the Add price work form at the largest text and in dark mode, alone and together: Back,
     * the fields, the days, the approvers, the evidence buttons and Cancel / Add can be reached and pressed, with their
     * words drawn whole. The form opens in a window of its own, the phone's full size, so the small phone does not
     * apply to it (checked by hand, see the PR).
     */
    @Test fun staysUsableAtTheLargestTextAndInDarkMode() {
        val fake = FakeForm(form())
        var closes = 0
        rule.showUnderEachCondition(
            conditions = listOf(PhoneCondition.LargeText, PhoneCondition.Dark, PhoneCondition.LargeTextDarkSmallScreen),
            content = {
                ClaimFormDialog(fake.ui, "priceWork", words, fake, claimFolder = { File(rule.activity.cacheDir, "claims") }, onClose = { closes++ }, onPickAudit = {}, onOpen = {})
            },
        ) { condition ->
            rule.onNodeWithTag("pay.claims.form.back").assertUsable()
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
            scrollTo("pay.claims.form.save")
            rule.onNodeWithTag("pay.claims.form.save").assertUsable()
            rule.assertTextsNotCut("pay.claims.form.save")
            rule.onNodeWithTag("pay.claims.form.cancel").assertUsable().performClick()
            rule.assertTextsNotCut("pay.claims.form.cancel")
        }
        assertEquals(3, closes)
    }
}
