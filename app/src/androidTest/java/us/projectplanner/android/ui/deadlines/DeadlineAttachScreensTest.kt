package us.projectplanner.android.ui.deadlines

import androidx.activity.ComponentActivity
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AttachableAudit
import us.projectplanner.android.data.AttachableAudits
import us.projectplanner.android.data.DeadlineAudit
import us.projectplanner.android.data.StoredUpload
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.files.AttachAuditContent
import us.projectplanner.android.ui.files.PickedFile
import us.projectplanner.android.ui.showUnderEachCondition
import java.io.File

/** Attaching a file and a site audit to a deadline (parity A43, known issues #155 and #604), as the owner taps it. */
@RunWith(AndroidJUnit4::class)
class DeadlineAttachScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val events = mutableListOf<String>()
    private val file = PickedFile(UploadSource(File("plan.pdf"), "Riser plan.pdf", "application/pdf", photo = false), "application/pdf")
    private val audits = AttachableAudits.Ready(listOf(
        AttachableAudit("A-1", "Riser cupboard", "Snagging", "P104 High Street", "Mia Manager", 4, "11 Dec 2026"),
        AttachableAudit("A-2", "Quality", "Quality", "P104 High Street", "Olly Operative", 1, "9 Dec 2026"),
    ))

    @Test fun aFileAndASiteAuditAreAttachedOnTheForm() {
        var ui by mutableStateOf(DeadlineSample.form())
        rule.setContent { DeadlineFormContent(ui, { events += "close" }, {}, {}, {}, { events += "save" }, onFile = { events += "file" }, onAudit = { events += "audit" }) }
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.audit"))
        rule.onNodeWithTag("deadlineForm.file.value", useUnmergedTree = true).assertTextEquals("None — tap to upload")
        rule.onNodeWithTag("deadlineForm.audit.value", useUnmergedTree = true).assertTextEquals("None — tap to attach one")
        rule.onNodeWithTag("deadlineForm.file").performClick()
        rule.onNodeWithTag("deadlineForm.audit").performClick()
        ui = ui.copy(picked = file, siteAudit = DeadlineAudit("A-1", "Riser cupboard"))
        rule.onNodeWithTag("deadlineForm.file.value", useUnmergedTree = true).assertTextEquals("Riser plan.pdf")
        rule.onNodeWithTag("deadlineForm.audit.value", useUnmergedTree = true).assertTextEquals("Riser cupboard")
        // While the file goes up the form can still be closed; nothing on it can be changed.
        ui = ui.copy(busy = true, uploading = true)
        rule.onNodeWithTag("deadlineForm.file").performClick()
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.close"))
        rule.onNodeWithTag("deadlineForm.close").performClick()
        assertEquals(listOf("file", "audit", "close"), events)
        ui = ui.copy(uploading = false, stored = StoredUpload("p", "u"))
        rule.onNodeWithTag("deadlineForm.close").performClick()
        assertEquals("and while the deadline itself is saved, as on iOS", 4, events.size)
    }

    /** P793: somebody else attached a file meanwhile. The form says so over the file picked here, and Save is there to replace theirs. */
    @Test fun aFileBothAttachedIsSaidOverTheFormWithOursShown() {
        val said = "Not saved yet: somebody else changed this deadline while you had it open. The form now shows their changes and keeps yours. " +
            "You both changed: file. Yours is shown, and saving again replaces theirs. Check it, then save again."
        val form = DeadlineSample.form(edit = true)
        val theirs = form.opened!!.copy(item = JsonObject(form.opened!!.item + mapOf("fileName" to JsonPrimitive("Their plan.pdf"), "fileURL" to JsonPrimitive("https://files.test/theirs"))))
        rule.setContent {
            DeadlineFormContent(form.copy(opened = theirs, picked = file, stored = StoredUpload("p", "u"), said = said), {}, {}, {}, {}, { events += "save" }, onFile = {}, onAudit = {})
        }
        rule.onNodeWithTag("deadlineForm.said").assertTextEquals(said)
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.file"))
        rule.onNodeWithTag("deadlineForm.file.value", useUnmergedTree = true).assertTextEquals("Riser plan.pdf")
        rule.onNodeWithTag("deadlineForm.save").performClick()
        assertEquals(listOf("save"), events)
    }

    /** The file is on its way from the phone: its line says so and Save waits for it. Another can be picked in its place. */
    @Test fun aFileOnItsWayIsSaidAndSaveWaits() {
        var coming by mutableStateOf(true)
        rule.setContent { DeadlineFormContent(DeadlineSample.form(), {}, {}, {}, {}, { events += "save" }, onFile = { events += "file" }, fileComing = coming, onStopWaiting = { events += "stop"; coming = false }) }
        rule.onNodeWithTag("deadlineForm.save").assertIsNotEnabled()
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.file"))
        rule.onNodeWithTag("deadlineForm.file.value", useUnmergedTree = true).assertTextEquals("Preparing\u2026")
        rule.onNodeWithTag("deadlineForm.file").performClick()
        // Known issue #1131: one out of the cloud may never come, so the form can go on without it.
        rule.onNodeWithTag("deadlineForm.file.stop").performClick()
        rule.onNodeWithTag("deadlineForm.file.stop").assertDoesNotExist()
        rule.onNodeWithTag("deadlineForm.file.value", useUnmergedTree = true).assertTextEquals("None \u2014 tap to upload")
        rule.onNodeWithTag("deadlineForm.save").performClick()
        assertEquals(listOf("file", "stop", "save"), events)
    }

    @Test fun oneSiteAuditIsChosen() {
        var chosen by mutableStateOf<String?>(null)
        var shown by mutableStateOf<AttachableAudits>(audits)
        rule.setContent { AttachAuditContent(shown, chosen, "One per deadline", { chosen = it?.id }) { events += "done" } }
        rule.onNodeWithText("Done").assertExists()
        rule.onNodeWithTag("attachAudit.row.A-1").assertIsOff().performClick()
        rule.onNodeWithTag("attachAudit.row.A-1").assertIsOn()
        rule.onNodeWithText("Mia Manager · 4 items · 11 Dec 2026", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("attachAudit.row.A-2").performClick()
        rule.onNodeWithTag("attachAudit.row.A-1").assertIsOff()
        rule.onNodeWithText("Use this site audit").performClick()
        rule.onNodeWithTag("attachAudit.row.A-2").performClick()
        assertEquals(null, chosen)
        assertEquals(listOf("done"), events)
        shown = AttachableAudits.Ready(emptyList())
        rule.onNodeWithText("Create a site audit on this job first, then attach it here.").assertExists()
        rule.onNodeWithTag("attachAudit.empty.icon").assertExists()
        shown = AttachableAudits.NotLoaded
        rule.onNodeWithText("The site audits for this job haven't loaded yet. They appear when you're back online.").assertExists()
        shown = AttachableAudits.RulesUnavailable
        rule.onNodeWithTag("attachAudit.rulesUnavailable").assertExists()
    }

    @Test fun attachingStaysUsableOnEveryPhone() {
        rule.showUnderEachCondition(content = { DeadlineFormContent(DeadlineSample.form(edit = true).copy(picked = file, siteAudit = DeadlineAudit("A-1", "Riser cupboard")), {}, {}, {}, {}, {}, onFile = {}, onAudit = {}) }) {
            listOf("deadlineForm.file", "deadlineForm.audit").forEach { tag ->
                rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun theAuditSheetStaysUsableOnEveryPhone() {
        rule.showUnderEachCondition(content = { Surface(color = BottomSheetDefaults.ContainerColor) { AttachAuditContent(audits, "A-1", "One per deadline", {}) {} } }) {
            listOf("attachAudit.row.A-1", "attachAudit.row.A-2").forEach { tag ->
                rule.onNodeWithTag(tag).performScrollTo().assertUsable()
                rule.assertTextsNotCut(tag)
            }
            rule.onNodeWithTag("attachAudit.done").assertUsable()
        }
    }
}
