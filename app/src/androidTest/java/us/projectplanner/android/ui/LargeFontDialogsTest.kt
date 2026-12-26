package us.projectplanner.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.OvertimeChoiceLook
import us.projectplanner.android.data.OvertimeCogStart
import us.projectplanner.android.data.OvertimeLineItem
import us.projectplanner.android.data.OvertimeLineView
import us.projectplanner.android.data.OvertimePage
import us.projectplanner.android.data.OvertimeReadiness
import us.projectplanner.android.data.OvertimeView
import us.projectplanner.android.data.PayLoad
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.OvertimeEarlyWarning
import us.projectplanner.android.rulebook.OvertimeOfflineAction
import us.projectplanner.android.rulebook.SubcontractorDocument
import us.projectplanner.android.ui.dates.ChooseDayDialog
import us.projectplanner.android.ui.dates.OrgCalendarForTests
import us.projectplanner.android.ui.dates.WithOrgCalendar
import us.projectplanner.android.ui.dates.waitForDayGrid
import us.projectplanner.android.ui.offline.OfflineSyncUi
import us.projectplanner.android.ui.offline.QueuedChange
import us.projectplanner.android.ui.offline.SyncQueueSheet
import us.projectplanner.android.ui.pay.OvertimeCogTarget
import us.projectplanner.android.ui.pay.OvertimeConfirm
import us.projectplanner.android.ui.pay.OvertimeLabels
import us.projectplanner.android.ui.pay.OvertimePageActions
import us.projectplanner.android.ui.pay.OvertimeUi
import us.projectplanner.android.ui.pay.OvertimeWorkContent
import us.projectplanner.android.ui.subcontractors.EditExpiryDialog
import us.projectplanner.android.ui.subcontractors.ExpiryDays
import us.projectplanner.android.ui.subcontractors.ExpiryEdit
import us.projectplanner.android.ui.subcontractors.PendingFile
import us.projectplanner.android.ui.subcontractors.PendingUpload
import us.projectplanner.android.ui.subcontractors.UploadDocumentsDialog
import java.io.File

/**
 * The dialogs and sheets of the newly tested screens at twice the font size ([LargeFontWindows]): their buttons can
 * still be seen and pressed, and a bar's title doesn't run into its buttons. They open in their own window (the CI
 * phone's full screen), so only the 2× text applies to them, not the 360 × 640 box; each test first checks that the
 * 2× really reached the dialog's text ([assertDrawnAtTwice]). Nothing on the phone itself is changed.
 */
@RunWith(AndroidJUnit4::class)
class LargeFontDialogsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    /** The organisation's calendar for the day pickers (known issue #135), on the app's engine. */
    private val calendar = OrgCalendarForTests.calendar()

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot().let {
        Rect(it.left.value, it.top.value, it.right.value, it.bottom.value)
    }

    private fun assertApart(what: String, a: Rect, b: Rect) =
        assertTrue("$what overlap: $a and $b", a.right <= b.left || b.right <= a.left || a.bottom <= b.top || b.bottom <= a.top)

    /** The dialog's [text] was laid out at twice the font size (the test's density reached the dialog's window). */
    private fun assertDrawnAtTwice(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals("\"$text\" font scale", 2f, layouts.first().layoutInput.density.fontScale, 0.01f)
    }

    // MARK: - Choose a day

    private fun decemberDay(day: Int) = SemanticsMatcher("December $day") { node ->
        val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() +
            " " + node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        words.contains("December") && Regex("\\b$day\\b").containsMatchIn(words)
    }

    @Test fun chooseADaysDaysAndDoneCanStillBeReachedAndPressed() {
        compose.setContent { LargeFontWindows { WithOrgCalendar(calendar) { ChooseDayDialog("2026-12-08", onPicked = { calls += "picked" }, onDismiss = { calls += "dismiss" }) } } }
        compose.waitForDayGrid("December 2026")
        assertDrawnAtTwice("Choose a day")
        compose.onNodeWithTag("schedule.chooseDay.done").assertIsDisplayed()
        compose.onNode(decemberDay(31)).scrollIntoReach().assertIsDisplayed()
        compose.onNode(decemberDay(15)).scrollIntoReach().assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf("picked", "dismiss"), calls)
    }

    // MARK: - A firm's document sheets

    private val days = object : ExpiryDays {
        override suspend fun organisationToday(): String? = "2026-12-12"
        override suspend fun dayText(dayKey: String): String? = "12 Dec 2026"
    }

    @Test fun uploadDocumentsButtonsAndExpirySwitchCanStillBeReachedAndPressed() {
        val files = listOf("Public liability insurance 2026-27.pdf", "Employers liability.pdf").map { PendingFile(UploadSource(File("/nonexistent/$it"), it, "application/pdf", false), it) }
        compose.setContent {
            var pending by remember { mutableStateOf(PendingUpload("insurance", "Insurance", files)) }
            LargeFontWindows {
                UploadDocumentsDialog(
                    pending, false, "Expiry date (optional)", days, onCancel = { calls += "cancel" }, onDay = { pending = pending.copy(expiresOn = it) }, onUpload = { calls += "upload:$it" },
                )
            }
        }
        assertDrawnAtTwice("Upload 2 documents")
        compose.onNodeWithTag("subdocs.upload.expiry.toggle").scrollIntoReach().assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertApart("Upload and Cancel", bounds("subdocs.upload.confirm"), bounds("subdocs.upload.cancel"))
        compose.onNodeWithTag("subdocs.upload.confirm").performClick()
        compose.onNodeWithTag("subdocs.upload.cancel").performClick()
        assertEquals(listOf("upload:2026-12-12", "cancel"), calls)
    }

    @Test fun editExpirySaveAndCancelCanStillBeReachedAndPressed() {
        val doc = SubcontractorDocument("d1", "p", "Public liability insurance 2026-27.pdf", "application/pdf", 1, "u", "2026-12-12")
        compose.setContent { LargeFontWindows { EditExpiryDialog(ExpiryEdit("insurance", doc), "Expiry date (optional)", days, onCancel = { calls += "cancel" }, onSave = { calls += "save:$it" }) } }
        assertDrawnAtTwice("Edit expiry")
        compose.onNodeWithTag("subdocs.editExpiry.expiry.day").scrollIntoReach().assertIsDisplayed()
        compose.onNodeWithTag("subdocs.editExpiry.save").assertIsDisplayed().performClick()
        compose.onNodeWithText("Cancel").assertIsDisplayed().performClick()
        assertEquals(listOf("save:2026-12-12", "cancel"), calls)
    }

    // MARK: - Changes to sync

    @Test fun syncListsBarTitleDoesntRunIntoDoneOrRetryNowAndARowsButtonsWork() {
        compose.setContent {
            LargeFontWindows {
                SyncQueueSheet(
                    OfflineSyncUi(changes = listOf(QueuedChange("a", "profile.own_fields", "unavailable", true))),
                    "Pending sync",
                    onRetryNow = { calls += "retryNow" },
                    onRetry = { calls += "retry:$it" },
                    onDiscard = { calls += "discard:$it" },
                    onDismiss = { calls += "dismiss" },
                )
            }
        }
        assertDrawnAtTwice("Changes to sync")
        val title = compose.onNodeWithText("Changes to sync").assertIsDisplayed().getUnclippedBoundsInRoot().let { Rect(it.left.value, it.top.value, it.right.value, it.bottom.value) }
        assertApart("Done and the title", bounds("offlineSyncQueue.done"), title)
        assertApart("Retry now and the title", bounds("offlineSyncQueue.retryNow"), title)
        compose.onNodeWithTag("offlineSyncQueue.retryEntry").scrollIntoReach().assertIsDisplayed().performClick()
        compose.onNodeWithTag("offlineSyncQueue.discardEntry").scrollIntoReach().assertIsDisplayed().performClick()
        compose.onNodeWithTag("offlineSyncQueue.retryNow").performClick()
        compose.onNodeWithTag("offlineSyncQueue.done").performClick()
        assertEquals(listOf("retry:a", "discard:a", "retryNow", "dismiss"), calls)
    }

    // MARK: - Overtime's ⚙ sheet and delete warning

    private class Actions(val calls: MutableList<String>) : OvertimePageActions {
        override fun retry() = Unit
        override fun tick(item: OvertimeLineItem) = Unit
        override fun cross(item: OvertimeLineItem) = Unit
        override fun confirmDelete() { calls += "confirmDelete" }
        override fun dismissConfirm() { calls += "dismissConfirm" }
        override fun openCog(item: OvertimeLineItem) = Unit
        override fun openDeciderCog(booking: JsonObject, requestLine: JsonObject) = Unit
        override suspend fun preview(target: OvertimeCogTarget, start: String, end: String, multiplier: Double?): JsonObject =
            JsonObject(mapOf("beforeText" to JsonPrimitive("2h at ×1.5"), "afterText" to JsonPrimitive("2h 15m at ×1.5"), "changed" to JsonPrimitive(true)))
        override fun saveCog(start: String, end: String, multiplier: Double?) { calls += "saveCog" }
        override fun cancelCog() { calls += "cancelCog" }
        override fun decide(bookingId: String, kind: String) = Unit
        override fun send() = Unit
        override fun withdraw(requestId: String) = Unit
        override fun generateAnyway() { calls += "generateAnyway" }
        override fun dismissEarly() { calls += "dismissEarly" }
        override fun returnRequest(requestId: String) = Unit
        override fun generate() = Unit
        override fun share(rows: JsonObject) = Unit
    }

    private fun text(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    private fun overtime(cog: OvertimeCogTarget? = null, confirm: OvertimeConfirm? = null): OvertimeUi {
        val item = OvertimeLineItem(text("bookingId" to "b1", "title" to "Evening works", "stateLabel" to "Not sent"), text("id" to "b1"), "request")
        val look = OvertimeChoiceLook("idle", "idle", "idle", false, "2h", null, "", false)
        val page = OvertimePage("u1", "Pat Paye", visible = true, mine = true, rangeStart = "2026-11-26", rangeEnd = "2026-12-25", rangeTitle = "26 Nov – 25 Dec", lines = listOf(item))
        return OvertimeUi(
            page = PayLoad.Ready(page, false),
            view = OvertimeView(listOf(OvertimeLineView(item, look, false, false, false, "2h", null, false)), null, null, emptyList()),
            labels = OvertimeLabels("Send for approval", "Generate overtime report", "Return overtime", "Out of date", "Total"),
            cog = cog,
            confirm = confirm,
        )
    }

    @Test fun overtimeCogSheetsBarTitleDoesntRunIntoCancelOrSave() {
        val item = OvertimeLineItem(text("bookingId" to "b1"), text("id" to "b1"), "request")
        val target = OvertimeCogTarget(text("id" to "b1"), "b1", item, OvertimeCogStart("17:00", "19:00", null, "Organisation rate", listOf(1.5, 2.0), mapOf(1.5 to "1.5", 2.0 to "2")))
        compose.setContent { LargeFontWindows { OvertimeWorkContent(overtime(cog = target), Actions(calls), onBack = {}) } }
        compose.waitForIdle()
        assertDrawnAtTwice("Change hours or overtime rate")
        val title = compose.onNodeWithText("Change hours or overtime rate").assertIsDisplayed().getUnclippedBoundsInRoot().let { Rect(it.left.value, it.top.value, it.right.value, it.bottom.value) }
        assertApart("Cancel and the title", bounds("overtime.cog.cancel"), title)
        assertApart("Save and the title", bounds("overtime.cog.save"), title)
        compose.onNodeWithTag("overtime.cog.start").scrollIntoReach().assertIsDisplayed()
        compose.onNodeWithTag("overtime.cog.save").performClick()
        assertEquals(listOf("saveCog"), calls)
    }

    @Test fun overtimeDeleteWarningsAnswersCanStillBeReachedAndPressed() {
        val warning = text(
            "title" to "Remove this booking?",
            "summary" to "Every hour of this booking is overtime, so crossing it out removes the whole booking.",
            "back" to "Go back",
            "confirm" to "Remove booking",
        )
        compose.setContent { LargeFontWindows { OvertimeWorkContent(overtime(confirm = OvertimeConfirm(warning, "b1", null)), Actions(calls), onBack = {}) } }
        assertDrawnAtTwice("Remove this booking?")
        assertApart("Go back and Remove booking", bounds("overtime.delete.back"), bounds("overtime.delete.confirm"))
        compose.onNodeWithTag("overtime.delete.back").performClick()
        compose.onNodeWithTag("overtime.delete.confirm").performClick()
        assertEquals(listOf("dismissConfirm", "confirmDelete"), calls)
    }

    @Test fun overtimeEarlyReportQuestionsButtonsDontRunTogether() {
        val early = OvertimeEarlyWarning("This period hasn't ended yet", "It runs to Fri 25 Dec. Overtime worked or changed after now won't be in this report.", "Generate anyway", "Cancel")
        val ready = overtime().let { it.copy(early = early, view = it.view!!.copy(generate = OvertimeReadiness(true, null)), gates = mapOf(OvertimeOfflineAction.REPORT to ActionGate.Enabled)) }
        compose.setContent { LargeFontWindows { OvertimeWorkContent(ready, Actions(calls), onBack = {}) } }
        assertDrawnAtTwice(early.title)
        assertApart("Cancel and Generate anyway", bounds("overtime.early.cancel"), bounds("overtime.early.confirm"))
        compose.onNodeWithTag("overtime.early.cancel").performClick()
        compose.onNodeWithTag("overtime.early.confirm").performClick()
        assertEquals(listOf("dismissEarly", "generateAnyway"), calls)
    }

    /** At twice the font size the ⚙ sheet's rate can still be reached, its menu shows every rate, and a pick is saved. */
    @Test fun overtimeCogSheetsRateMenuCanStillBeReachedAndPicked() {
        val item = OvertimeLineItem(text("bookingId" to "b1"), text("id" to "b1"), "request")
        val target = OvertimeCogTarget(text("id" to "b1"), "b1", item, OvertimeCogStart("17:00", "19:00", null, "Organisation rate", listOf(1.5, 2.0), mapOf(1.5 to "1.5", 2.0 to "2")))
        compose.setContent { LargeFontWindows { OvertimeWorkContent(overtime(cog = target), Actions(calls), onBack = {}) } }
        compose.waitForIdle()
        compose.onNodeWithTag("overtime.cog.rate").scrollIntoReach().assertIsDisplayed().performClick()
        assertDrawnAtTwice("Custom ×1.5")
        compose.onNodeWithTag("overtime.cog.rate.option.0").assertIsDisplayed()
        compose.onNodeWithTag("overtime.cog.rate.option.2").scrollIntoReach().assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("overtime.cog.rate.value", useUnmergedTree = true).assertTextEquals("Custom ×2")
        compose.onNodeWithTag("overtime.cog.save").performClick()
        assertEquals(listOf("saveCog"), calls)
    }
}
