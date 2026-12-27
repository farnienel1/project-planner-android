package us.projectplanner.android.ui.jobedit

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FormManager
import us.projectplanner.android.data.JobFormInput
import us.projectplanner.android.ui.assertIsSaidAsItAppears
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

@RunWith(AndroidJUnit4::class)
class JobFormContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val mo = FormManager(id = "u-mo", candidateId = "u-mo", name = "Mo Manager", email = "mo@example.com", note = null)
    private val fay = FormManager(id = "old", candidateId = null, name = "Fay Former", email = "fay@example.com", note = "Former manager — no longer a manager")

    private val filled = JobFormInput(
        jobNumber = "P-104", siteName = "High Street", addressLine1 = "1 High St", townCity = "London", postcode = "SW1X 9HR",
        startDayKey = "2027-01-01", endDayKey = "2027-01-15", clientId = "c1", jobType = "CAT A", managers = listOf(mo),
    )

    private fun ready(
        creating: Boolean,
        input: JobFormInput = filled,
        canChangeManagers: Boolean = true,
        offline: String? = null,
        error: JobFormError? = null,
        smallWorks: Boolean = false,
    ): JobFormUi.Ready {
        // As `jobFormRequiredProgress` answers for these forms (7 on a create, 6 on an edit: no manager required).
        val total = if (creating) 7 else 6
        val missing = listOf(
            input.jobNumber.isBlank(), input.siteName.isBlank(), input.clientId == null, creating && input.managers.isEmpty(),
            !input.usesPin && input.addressLine1.isBlank(), !input.usesPin && input.townCity.isBlank(), !input.usesPin && input.postcode.isBlank(),
        ).count { it }
        val required = total - missing
        return JobFormUi.Ready(
            creating = creating, smallWorks = smallWorks, input = input,
            clients = listOf(ClientOption("c1", "Acme")), clientName = if (input.clientId == "c1") "Acme" else null,
            jobTypes = listOf("CAT A", "CAT B"), canChangeManagers = canChangeManagers,
            pickRows = listOf(ManagerPickRow("u-mo", "Mo Manager", "mo@example.com", null), ManagerPickRow("u-al", "Al Admin", "al@example.com", null)),
            hasNoCandidates = false, noCandidatesMessage = "",
            requiredFilled = required, requiredTotal = total,
            requiredMessage = if (missing > 0) "Fill the 7 required fields to continue" else null, rulesUnanswered = false,
            durationDays = 14, durationText = "0 months, 14 days",
            pin = input.latitude?.let { lat -> input.longitude?.let { lng -> lat to lng } },
            canSave = offline == null && missing == 0,
            busy = false, offlineMessage = offline, error = error, refusals = if (error == null) 0 else 1,
        )
    }

    private var saves = 0
    private var cancels = 0
    private val picks = mutableListOf<Set<String>>()
    private val edits = mutableListOf<(JobFormInput) -> JobFormInput>()
    private var newClients = 0
    private var jobTypePages = 0
    private val actions = JobFormActions(
        onCancel = { cancels++ }, onSave = { saves++ }, onApplyPicks = { picks += it }, onEdit = { edits += it },
        onCreateClient = { newClients++ }, onManageJobTypes = { jobTypePages++ },
    )

    private fun show(ui: JobFormUi.Ready) = rule.setContent { JobFormContent(ui, creating = ui.creating, smallWorks = ui.smallWorks, actions = actions) }

    @Test fun createShowsTheRequiredCountAndCreates() {
        show(ready(creating = true))
        rule.onNodeWithText("Create project").assertIsDisplayed()
        rule.onNodeWithTag("jobForm.required.count").assertTextEquals("7 of 7")
        rule.onNodeWithTag("jobForm.create").assertIsEnabled().performClick()
        assertEquals(1, saves)
    }

    @Test fun anUnfinishedCreateIsGreyedWithTheHint() {
        show(ready(creating = true, input = filled.copy(siteName = "", managers = emptyList())))
        rule.onNodeWithTag("jobForm.required.count").assertTextEquals("5 of 7")
        rule.onNodeWithTag("jobForm.create").assertIsNotEnabled()
        // The rulebook's one message (`jobFormRequiredProgress`'s `firstError`), as given.
        rule.onNodeWithTag("jobForm.createHint").assertIsDisplayed().assertTextEquals("Fill the 7 required fields to continue")
    }

    /** Edit job: a greyed Save says why, in the rulebook's words, as Create does. */
    @Test fun anUnfinishedEditSaysWhySaveIsGrey() {
        show(ready(creating = false, input = filled.copy(siteName = "")).copy(requiredMessage = "Fill the required fields to continue"))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.saveHint"))
        rule.onNodeWithTag("jobForm.saveHint").assertIsDisplayed().assertTextEquals("Fill the required fields to continue")
    }

    /** While it is saved the form is off and still to be read: what would be typed or picked now is not in what is saved. */
    @Test fun theFormIsOffWhileItSaves() {
        var ui by mutableStateOf(ready(creating = false).copy(busy = true, canSave = false))
        rule.setContent { JobFormContent(ui, creating = false, smallWorks = false, actions = actions) }
        val controls = listOf("jobForm.reference", "jobForm.siteName", "jobForm.mode.pin", "jobForm.address1", "jobForm.start", "jobForm.client", "jobForm.jobType", "jobForm.managers.add", "jobForm.manager.u-mo.remove", "jobForm.description.field")
        controls.forEach { tag ->
            rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag(tag))
            rule.onNodeWithTag(tag).assertIsNotEnabled()
        }
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.siteName"))
        rule.onNodeWithText("High Street").assertIsDisplayed()
        // It was refused: all of it can be changed again.
        ui = ready(creating = false)
        controls.forEach { tag ->
            rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag(tag))
            rule.onNodeWithTag(tag).assertIsEnabled()
        }
    }

    @Test fun aFinishedEditHasNoHint() {
        show(ready(creating = false))
        rule.onNodeWithTag("jobForm.saveHint").assertDoesNotExist()
    }

    @Test fun editShowsTheRulebooksDuration() {
        show(ready(creating = false))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.editDuration"))
        rule.onNodeWithText("Project duration: 0 months, 14 days").assertIsDisplayed()
    }

    /** iOS `clientMenuRow` / `jobTypeMenuRow`: the last choice of each menu; a company with no client yet can add one from here. */
    @Test fun theMenusEndWithCreateClientAndManageJobTypes() {
        show(ready(creating = true).copy(clients = emptyList()))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.classification"))
        rule.onNodeWithTag("jobForm.client").performClick()
        rule.onNodeWithTag("jobForm.client.more").assertTextEquals("Create client…").performClick()
        rule.onNodeWithTag("jobForm.jobType").performClick()
        rule.onNodeWithTag("jobForm.jobType.more").assertTextEquals("Manage job types…").performClick()
        assertEquals(1 to 1, newClients to jobTypePages)
    }

    @Test fun smallWorksSaysSmallWorks() {
        show(ready(creating = true, smallWorks = true))
        rule.onNodeWithText("Create small works").assertIsDisplayed()
        // iOS `CreateSmallWorksView.bottomCreateBar`: rust, where Create project is blue.
        assertEquals(Color(0xFF993C1D), colourAt("jobForm.create", xDp = 24f))
    }

    /** iOS `EditProjectView.durationBanner` is blue whichever kind of job is edited (Create small works' own line is rust). */
    @Test fun aSmallWorksEditDurationIsBlue() {
        show(ready(creating = false, smallWorks = true))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.editDuration"))
        assertEquals(PPInk.BlueTint, colourAt("jobForm.editDuration", xDp = 4f))
    }

    /** The colour [xDp] in from the left of [tag], half way down. */
    private fun colourAt(tag: String, xDp: Float): Color {
        val pixels = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
        return pixels[(xDp * rule.density.density).toInt(), pixels.height / 2]
    }

    @Test fun editSavesFromTheBar() {
        show(ready(creating = false))
        rule.onNodeWithTag("jobForm.save").assertIsEnabled().performClick()
        assertEquals(1, saves)
        rule.onNodeWithTag("jobForm.cancel").performClick()
        assertEquals(1, cancels)
    }

    /** The iPhone's bar stays: at the end of the form Save is still there. */
    @Test fun saveStaysInSightDownTheForm() {
        show(ready(creating = false))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.managers.add"))
        rule.onNodeWithTag("jobForm.save").assertIsDisplayed().performClick()
        assertEquals(1, saves)
    }

    /** Why a save was refused stands under the last box, as on the iPhone: the page goes there from the top, on Create and on Edit, once for each refusal. */
    @Test fun aRefusedSaveIsInSight() {
        var ui by mutableStateOf(ready(creating = false))
        rule.setContent { Box(Modifier.height(500.dp)) { JobFormContent(ui, creating = ui.creating, smallWorks = false, actions = actions) } }
        for (creating in listOf(false, true)) {
            rule.runOnIdle { ui = ready(creating) }
            rule.onNodeWithTag("jobForm.page").performScrollToIndex(0)
            rule.runOnIdle { ui = ready(creating, error = JobFormError.Message("Somebody else changed this job.")) }
            rule.waitForIdle()
            rule.onNodeWithTag("jobForm.error").assertIsDisplayed().assertIsSaidAsItAppears()
            // Gone back up to look: nothing pulls the page down again.
            rule.onNodeWithTag("jobForm.page").performScrollToIndex(0)
            rule.runOnIdle { ui = ui.copy(durationDays = 15) }
            rule.waitForIdle()
            rule.onNodeWithTag("jobForm.error").assertDoesNotExist()
            // Saved again and refused for the same reason: the page goes there again.
            rule.runOnIdle { ui = ui.copy(refusals = 2) }
            rule.waitForIdle()
            rule.onNodeWithTag("jobForm.error").assertIsDisplayed()
        }
    }

    @Test fun offlineEditCannotSaveAndSaysWhy() {
        show(ready(creating = false, offline = "Connect to the internet to change this"))
        rule.onNodeWithTag("jobForm.save").assertIsNotEnabled()
        rule.onNodeWithTag("jobForm.offline").assertTextEquals("Connect to the internet to change this")
    }

    @Test fun aFormerManagerShowsTheRulebooksNote() {
        show(ready(creating = false, input = filled.copy(managers = listOf(mo, fay))))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.manager.old"))
        rule.onNodeWithText("Former manager — no longer a manager", substring = true, useUnmergedTree = true).assertExists()
    }

    /** Known issue #1410: the sheet said there is no manager to choose of a people list this phone never read. */
    @Test fun peopleThatWereNotReadAreNotNoManagers() {
        val ui = ready(creating = false).copy(pickRows = emptyList(), hasNoCandidates = true, noCandidatesMessage = "No managers yet.", candidatesUnread = NotRead.FAILED)
        show(ui)
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.managers.add"))
        rule.onNodeWithTag("jobForm.managers.add").performClick()
        rule.onNodeWithTag("jobForm.pickSheet.notRead").assertExists()
        rule.onNodeWithTag("jobForm.pickSheet.noCandidates").assertDoesNotExist()
    }

    /** Known issue #1410: the menus were only shorter for clients and job types this phone never read. */
    @Test fun aMenuWhoseListWasNotReadSaysSo() {
        show(ready(creating = true).copy(clients = emptyList(), clientsUnread = NotRead.WAITING, jobTypesUnread = NotRead.FAILED))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.jobType"))
        rule.onNodeWithTag("jobForm.client").performClick()
        rule.onNodeWithTag("jobForm.client.notRead").assertTextEquals("Not loaded yet")
        rule.onNodeWithTag("jobForm.client.more").performClick()
        rule.onNodeWithTag("jobForm.jobType").performClick()
        rule.onNodeWithTag("jobForm.jobType.notRead").assertTextEquals("Could not load this list")
    }

    @Test fun thePickSheetHandsBackTheTicks() {
        show(ready(creating = false))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.managers.add"))
        rule.onNodeWithTag("jobForm.managers.add").performClick()
        rule.onNodeWithTag("jobForm.pickSheet.row.u-al").performClick()
        rule.onNodeWithTag("jobForm.pickSheet.done").performClick()
        assertEquals(listOf(setOf("u-mo", "u-al")), picks)
    }

    /** Turning the phone draws the page anew: the open list and its ticks stay. */
    @Test fun theManagersTickedStayWhenThePhoneIsTurned() {
        val ui = ready(creating = false)
        val tester = StateRestorationTester(rule)
        tester.setContent { JobFormContent(ui, creating = false, smallWorks = false, actions = actions) }
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.managers.add"))
        rule.onNodeWithTag("jobForm.managers.add").performClick()
        rule.onNodeWithTag("jobForm.pickSheet.row.u-al").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("jobForm.pickSheet.done").performClick()
        assertEquals(listOf(setOf("u-mo", "u-al")), picks)
    }

    @Test fun withoutManagerRightsTheListIsReadOnly() {
        show(ready(creating = false, canChangeManagers = false))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.managersReadOnly"))
        rule.onNodeWithTag("jobForm.managersReadOnly").assertIsDisplayed()
        rule.onNodeWithTag("jobForm.managers.add").assertDoesNotExist()
    }

    /** The managers nobody here may change stand on the page with no card, as on the iPhone: whole and readable on every phone. */
    @Test fun theReadOnlyManagersUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            JobFormContent(ready(creating = false, canChangeManagers = false), creating = false, smallWorks = false, actions = actions)
        }) { condition ->
            rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.managersReadOnly"))
            rule.onNodeWithTag("jobForm.managersReadOnly").assertUsable()
            rule.assertTextsNotCut("jobForm.managersReadOnly")
            if (condition.dark) rule.textOf("jobForm.managersReadOnly").assertStandsOutInDark()
        }
    }

    @Test fun aPinnedEditShowsWhereItIsPinned() {
        show(ready(creating = false, input = filled.copy(usesPin = true, addressLine1 = "", townCity = "", postcode = "", latitude = 51.5, longitude = -0.12)))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.pin"))
        rule.onNodeWithTag("jobForm.pin").assertTextEquals("Pinned at 51.50000, -0.12000")
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.setPin"))
        rule.onNodeWithTag("jobForm.setPin").performClick()
        // The picker opens on the pin as it is; "Use this pin" puts it in the form, saved with the job.
        rule.onNodeWithTag("pinPicker.use").assertIsEnabled().performClick()
        rule.onNodeWithTag("pinPicker").assertDoesNotExist()
        val form = edits.single()(filled)
        assertEquals(Triple(true, 51.5, -0.12), Triple(form.usesPin, form.latitude, form.longitude))
    }

    /** iOS `setPinOnMapRow`: a new job can be given a pin; Cancel changes nothing. */
    @Test fun createOffersThePinAndCancelLeavesTheFormAlone() {
        show(ready(creating = true))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.setPin"))
        rule.onNodeWithText("Set pin on map").assertIsDisplayed()
        rule.onNodeWithTag("jobForm.setPin.state", useUnmergedTree = true).assertTextEquals("Place exact site location · Optional")
        rule.onNodeWithTag("jobForm.setPin").performClick()
        rule.onNodeWithTag("pinPicker.use").assertIsNotEnabled()
        rule.onNodeWithTag("pinPicker.cancel").performClick()
        rule.onNodeWithTag("pinPicker").assertDoesNotExist()
        assertEquals(0, edits.size)
    }

    /** iOS `expandAddressFieldsRow`: a pin just set folds the address away behind a row that shows it again. */
    @Test fun aPinJustSetFoldsTheAddressAway() {
        show(ready(creating = true, input = filled.copy(usesPin = true, latitude = 51.5, longitude = -0.12)))
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.setPin"))
        rule.onNodeWithTag("jobForm.setPin.state", useUnmergedTree = true).assertTextEquals("Map Pin has been set.")
        rule.onNodeWithTag("jobForm.setPin").performClick()
        rule.onNodeWithTag("pinPicker.use").performClick()
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.openAddress"))
        rule.onNodeWithTag("jobForm.address1").assertDoesNotExist()
        rule.onNodeWithTag("jobForm.openAddress").performClick()
        rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag("jobForm.address1"))
        rule.onNodeWithTag("jobForm.address1").assertIsDisplayed()
    }

    @Test fun createUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            JobFormContent(ready(creating = true), creating = true, smallWorks = false, actions = actions)
        }) { condition ->
            rule.onNodeWithTag("jobForm.cancel").assertUsable()
            rule.onNodeWithTag("jobForm.create").assertUsable()
            rule.onNodeWithText("Create project", useUnmergedTree = true).assertTextNotCut()
            rule.onNodeWithTag("jobForm.required.count").assertUsable().assertTextNotCut()
            // Checked while it is on screen, before the page scrolls (a capture needs the node drawn).
            if (condition.dark) rule.onNodeWithTag("jobForm.required.count").assertStandsOutInDark()
            listOf("jobForm.reference", "jobForm.siteName", "jobForm.postcode", "jobForm.setPin", "jobForm.timeline", "jobForm.classification", "jobForm.managers").forEach { tag ->
                rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
            }
            rule.onNodeWithTag("jobForm.manager.u-mo").assertUsable()
        }
    }

    @Test fun editUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            JobFormContent(ready(creating = false, input = filled.copy(managers = listOf(mo, fay))), creating = false, smallWorks = false, actions = actions)
        }) { condition ->
            rule.onNodeWithTag("jobForm.save").assertUsable()
            rule.onNodeWithTag("jobForm.cancel").assertUsable()
            listOf("jobForm.reference", "jobForm.postcode", "jobForm.timeline", "jobForm.manager.old", "jobForm.managers.add").forEach { tag ->
                rule.onNodeWithTag("jobForm.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
            }
            rule.onNodeWithText("Fay Former", useUnmergedTree = true).assertTextNotCut()
            if (condition.dark) rule.onNodeWithText("Fay Former", useUnmergedTree = true).assertStandsOutInDark()
        }
    }
}
