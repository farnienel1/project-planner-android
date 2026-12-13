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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.PendingClaimEvidence
import us.projectplanner.android.ui.assertIsNamedRadioButton
import us.projectplanner.android.ui.assertNoUnnamedToggles
import us.projectplanner.android.ui.isRole
import us.projectplanner.android.ui.pay.claims.Approver
import us.projectplanner.android.ui.pay.claims.ClaimFields
import us.projectplanner.android.ui.pay.claims.ClaimFormActions
import us.projectplanner.android.ui.pay.claims.ClaimFormUi
import us.projectplanner.android.ui.pay.claims.ClaimWords
import java.io.File

/**
 * The Add price work form (iOS `AddPayeClaimSheet` in `PayeClaimsViews`) with a stand-in controller: the approvers, the
 * days' words and every check stand in for the rulebook's answers, which the form only shows. What is tested is the
 * wiring: a tap on an approver edits the draft's `approver`, never while saving, and the days are named buttons.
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
        override suspend fun mayCopy(fileName: String, declaredType: String?, sizeBytes: Long) = true
        override fun evidenceRefused(message: String) = Unit
        override fun removeKept(entry: JsonObject) = Unit
        override fun removePending(piece: PendingClaimEvidence) = Unit
        override fun save() = Unit
    }

    private val words = ClaimWords(
        addLabel = "Add price work", generateLabel = "Generate", amountLabel = "Amount", approveLabel = "Approve", editLabel = "Edit",
        deleteLabel = "Delete", saveChangesLabel = "Save changes", deleteConfirm = "Delete?", editReviewNote = "", approverNote = "Who approves this.",
        jobNumberLabel = "Job number", evidenceHeading = "Evidence", evidenceHelp = "Add a photo.", takePhoto = "Take photo", choosePhoto = "Choose photo",
        addSiteAudit = "Add site audit", addFile = "Add file", siteAuditNote = "", legacyReceiptNote = "", noEvidence = "No evidence yet.",
        evidenceLimit = "Up to 5.", notDrawnNote = "", unreadableNote = "", levelLabels = mapOf("manager" to "Line manager", "admin" to "Admin"),
    )

    private fun form(saving: Pair<Int, Int>? = null) = ClaimFormUi(
        editing = null,
        fields = ClaimFields(from = "2026-12-01", to = "2026-12-01", approver = "mia"),
        kept = emptyList(),
        pending = emptyList(),
        approvers = listOf(Approver("mia", "Mia Manager", "manager"), Approver("ada", "Ada Admin", "admin")),
        evidenceMax = 5,
        fromText = "Tue 1 Dec",
        toText = "Tue 1 Dec",
        saving = saving,
    )

    private fun show(fake: FakeForm) {
        rule.setContent {
            ClaimFormDialog(fake.ui, "priceWork", words, fake, claimFolder = { File(rule.activity.cacheDir, "claims") }, onClose = {}, onPickAudit = {}, onOpen = {})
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

    /** While saving, the approver can't change: the draft being uploaded is the one written. */
    @Test fun whileSavingTheApproversCannotBeChanged() {
        val fake = FakeForm(form(saving = 0 to 1))
        show(fake)
        scrollTo("pay.claims.form.approver.ada")
        rule.onNodeWithTag("pay.claims.form.approver.ada").assertIsNamedRadioButton("Ada Admin (Admin)").assertIsNotEnabled().performClick()
        rule.onNodeWithText("Ada Admin (Admin)", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(emptyList<ClaimFields>(), fake.edits)
        rule.onNodeWithTag("pay.claims.form.approver.mia").assertIsSelected().assertIsNotEnabled()
        rule.onNodeWithTag("pay.claims.form.approver.ada").assertIsNotSelected()
    }

    /** Each day is one named button, the whole row, read with its label and day, that opens the calendar. */
    @Test fun eachDayIsANamedButtonThatOpensTheCalendar() {
        show(FakeForm(form()))
        scrollTo("pay.claims.form.to")
        rule.onNodeWithTag("pay.claims.form.from").assert(isRole(Role.Button)).assertTextEquals("From", "Tue 1 Dec").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("pay.claims.form.to").assert(isRole(Role.Button)).assertTextEquals("To", "Tue 1 Dec").performClick()
        rule.onNodeWithTag("pay.claims.form.to.ok").assertExists()
    }
}
