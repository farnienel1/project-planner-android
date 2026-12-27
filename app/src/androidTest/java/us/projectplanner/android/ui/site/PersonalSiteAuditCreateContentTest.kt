package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.PersonalAuditDraft
import us.projectplanner.android.data.PersonalAuditPhoto
import us.projectplanner.android.data.PersonalAuditProgress
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.SiteAuditFieldCounter
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.offline.NEEDS_INTERNET
import us.projectplanner.android.ui.offline.assertTypingOutlastsTheSignal
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import java.io.File
import us.projectplanner.android.ui.components.ServerWaitState

/**
 * Create Personal Site Audit (iOS `PersonalSiteAuditCreateView`) with the controller's state canned: every word on it is
 * the rulebook's (title, note, field labels, counters, the day) or Android's own for the buttons (P130 (e)).
 */
@RunWith(AndroidJUnit4::class)
class PersonalSiteAuditCreateContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val words = PersonalAuditWords(
        title = "Create Personal Site Audit",
        note = "Only you can see your personal site audits.",
        labels = mapOf(
            "jobNumber" to "Job number", "jobName" to "Job name", "customTitle" to "Title",
            "title" to "Photo title", "location" to "Location", "comments" to "Comments",
        ),
        types = listOf("Pre-Start", "General", "Variations", "Snags"),
    )
    private val photo = PersonalAuditPhoto("ph1", UploadSource(File("/nonexistent/ph1.jpg"), "ph1.jpg", "image/jpeg", photo = true), title = "Door", takenAtMs = 1796000000000)
    private val ready = PersonalAuditFormUi(
        words = words,
        draft = PersonalAuditDraft(jobName = "Shop", type = "General", date = "2026-12-11", authorName = "Bo", photos = listOf(photo)),
        dateText = "11 Dec 2026",
        counters = mapOf(
            PersonalAuditFormUi.counterKey("jobName") to SiteAuditFieldCounter("4 / 200", over = false, blocksSave = false),
            PersonalAuditFormUi.counterKey("title", "ph1") to SiteAuditFieldCounter("4 / 120", over = false, blocksSave = false),
        ),
        taken = mapOf("ph1" to "11 Dec 2026, 14:05"),
    )

    /** Known issue #810: photos picked before Android closed the app and gone from the phone since. */
    @Test fun aFormWithoutItsPickedPhotosSaysSoAboveSave() {
        val gone = "personalAuditCreate.photosGone"
        rule.showUnderEachCondition(content = {
            PersonalSiteAuditCreateContent(ready.copy(photosGone = 1), onClose = {}, onEdit = {}, onEditPhoto = { _, _ -> }, onRemovePhoto = {}, onTakePhoto = {}, onChoosePhoto = {}, onSave = {})
        }) { condition ->
            scrollTo(gone)
            rule.onNodeWithTag(gone).assertTextEquals("A photo or file you picked is no longer on this phone, so it is not on this form. Add it again.")
            rule.assertTextsNotCut(gone)
            if (condition.dark) rule.textOf(gone).assertStandsOutInDark()
        }
    }

    /** The camera's photo is on its way: the form says so and Save waits for it. */
    @Test fun aPhotoOnItsWayIsSaidAndSaveWaits() {
        val coming = "personalAuditCreate.photoComing"
        rule.showUnderEachCondition(content = {
            PersonalSiteAuditCreateContent(ready.copy(photosComing = 1), onClose = {}, onEdit = {}, onEditPhoto = { _, _ -> }, onRemovePhoto = {}, onTakePhoto = {}, onChoosePhoto = {}, onSave = {})
        }) { condition ->
            scrollTo(coming)
            rule.onNodeWithTag(coming).assertTextEquals("Preparing\u2026")
            rule.assertTextsNotCut(coming)
            rule.onNodeWithTag("$coming.stop").assertUsable()
            rule.assertTextsNotCut("$coming.stop")
            if (condition.dark) rule.textOf(coming).assertStandsOutInDark()
            scrollTo("personalAuditCreate.save")
            rule.onNodeWithTag("personalAuditCreate.save").assertIsNotEnabled()
        }
    }

    private fun show(ui: PersonalAuditFormUi?, onSave: () -> Unit = {}, onTake: () -> Unit = {}, onChoose: () -> Unit = {}, onClose: () -> Unit = {}, onEdit: ((PersonalAuditDraft) -> PersonalAuditDraft) -> Unit = {}, onRemove: (String) -> Unit = {}) {
        rule.setContent {
            PersonalSiteAuditCreateContent(
                ui, onClose = onClose, onEdit = onEdit, onEditPhoto = { _, _ -> }, onRemovePhoto = onRemove,
                onTakePhoto = onTake, onChoosePhoto = onChoose, onSave = onSave,
            )
        }
    }

    /** [PPPage] is a lazy list ("personalAuditCreate.page"): bring a row into it before looking for it. */
    private fun scrollTo(tag: String) {
        rule.onNodeWithTag("personalAuditCreate.page").performScrollToNode(hasTestTag(tag))
    }

    /** iOS's four type tiles: one chosen, another tapped (known issue #78 (1)). */
    @Test fun aTypeIsChosen() {
        var draft = ready.draft
        show(ready, onEdit = { change -> draft = change(draft) })
        rule.onNodeWithTag("personalAuditCreate.type.General").assertIsSelected()
        rule.onNodeWithTag("personalAuditCreate.type.Snags").assertIsNotSelected().performClick()
        assertEquals("Snags", draft.type)
    }

    @Test fun theRulebooksWordsAndTheDay() {
        show(ready)
        rule.onNodeWithText("Create Personal Site Audit").assertIsDisplayed()
        rule.onNodeWithTag("personalAuditCreate.note").assertIsDisplayed()
        rule.onNodeWithText("Job name").assertExists()
        rule.onNodeWithTag("personalAuditCreate.jobName.counter").assertTextEquals("4 / 200")
        rule.onNodeWithTag("personalAuditCreate.date.value", useUnmergedTree = true).assertTextEquals("11 Dec 2026")
        scrollTo("personalAuditCreate.photo.ph1.taken")
        rule.onNodeWithTag("personalAuditCreate.photo.ph1.taken").assertExists()
        rule.onNodeWithText("Taken 11 Dec 2026, 14:05").assertExists()
        rule.onNodeWithTag("personalAuditCreate.photo.ph1.title.counter").assertExists()
    }

    /** Launch checklist 6.7: the largest text, dark mode, a small phone and all together (parity A53). */
    @Test fun theFormStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            PersonalSiteAuditCreateContent(ready, onClose = {}, onEdit = {}, onEditPhoto = { _, _ -> }, onRemovePhoto = {}, onTakePhoto = {}, onChoosePhoto = {}, onSave = {})
        }) {
            // The words that must be whole, then the boxes and buttons that must be in reach.
            for (tag in listOf("personalAuditCreate.note", "personalAuditCreate.photo.ph1.taken", "personalAuditCreate.photo.ph1.remove", "personalAuditCreate.cancel", "personalAuditCreate.save")) {
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            for (tag in listOf("personalAuditCreate.type.Snags", "personalAuditCreate.jobName", "personalAuditCreate.date", "personalAuditCreate.photo.ph1.title", "personalAuditCreate.takePhoto", "personalAuditCreate.choosePhoto")) {
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
            }
        }
    }

    @Test fun typingEditsTheDraft() {
        var draft = ready.draft
        show(ready, onEdit = { change -> draft = change(draft) })
        rule.onNodeWithTag("personalAuditCreate.jobNumber").performTextInput("J-1")
        assertEquals("J-1", draft.jobNumber)
    }

    @Test fun photoButtonsSaveAndCancel() {
        var saved = 0; var took = 0; var chose = 0; var closed = 0; val removed = mutableListOf<String>()
        show(ready, onSave = { saved++ }, onTake = { took++ }, onChoose = { chose++ }, onClose = { closed++ }, onRemove = { removed += it })
        scrollTo("personalAuditCreate.photo.ph1.remove")
        rule.onNodeWithTag("personalAuditCreate.photo.ph1.remove").performClick()
        scrollTo("personalAuditCreate.save")
        rule.onNodeWithTag("personalAuditCreate.takePhoto").performClick()
        rule.onNodeWithTag("personalAuditCreate.choosePhoto").performClick()
        rule.onNodeWithTag("personalAuditCreate.save").assertIsEnabled().performClick()
        rule.onNodeWithTag("personalAuditCreate.cancel").performClick()
        assertEquals(listOf(1, 1, 1, 1), listOf(saved, took, chose, closed))
        assertEquals(listOf("ph1"), removed)
    }

    @Test fun uploadingShowsProgressAndLocksTheForm() {
        show(ready.copy(progress = PersonalAuditProgress.Uploading(1, 2)))
        scrollTo("personalAuditCreate.save")
        rule.onNodeWithText("Uploading photo 1 of 2").assertIsDisplayed()
        rule.onNodeWithTag("personalAuditCreate.save").assertIsNotEnabled()
        rule.onNodeWithTag("personalAuditCreate.takePhoto").assertIsNotEnabled()
    }

    /** The audit this page was left with is still being saved: that is all there is, with the way back. */
    @Test fun whileAnEarlierAuditIsBeingSavedThereIsNothingToFillIn() {
        show(ready.copy(waitsForEarlier = true))
        rule.onNodeWithTag("personalAuditCreate.waits").assertIsDisplayed()
        rule.onNodeWithTag("personalAuditCreate.jobName").assertDoesNotExist()
        rule.onNodeWithTag("personalAuditCreate.save").assertDoesNotExist()
    }

    /** That audit is sent, with no answer yet: the note its own form shows, over a form for another one. */
    @Test fun anEarlierAuditWaitingForTheServerLeavesTheFormFree() {
        show(ready.copy(earlierWait = ServerWaitState.WAITING))
        rule.onNodeWithTag("personalAuditCreate.earlier.waitingForServer").assertIsDisplayed()
        scrollTo("personalAuditCreate.save")
        rule.onNodeWithTag("personalAuditCreate.save").assertIsEnabled()
    }

    /** 1.190.0, point 64: kept on the phone until there is a signal. The form says so, and only Done is left. */
    @Test fun anAuditKeptOnThePhoneSaysSo() {
        var closed = 0
        rule.showUnderEachCondition(content = {
            PersonalSiteAuditCreateContent(ready.copy(kept = true), onClose = { closed++ }, onEdit = {}, onEditPhoto = { _, _ -> }, onRemovePhoto = {}, onTakePhoto = {}, onChoosePhoto = {}, onSave = {})
        }) { condition ->
            scrollTo("personalAuditCreate.kept")
            rule.onNodeWithTag("personalAuditCreate.kept").assertTextEquals("It is kept on this phone until it uploads, even if you close the app.")
            rule.assertTextsNotCut("personalAuditCreate.kept")
            if (condition.dark) rule.textOf("personalAuditCreate.kept").assertStandsOutInDark()
            scrollTo("personalAuditCreate.done")
            rule.onNodeWithTag("personalAuditCreate.save").assertDoesNotExist()
            val before = closed
            rule.onNodeWithTag("personalAuditCreate.done").performClick()
            assertEquals(before + 1, closed)
        }
    }

    /** While `offlineAvailability("site_audit.submit")` refuses it: the rulebook's line, and Save is off. */
    @Test fun offlineBlocksSaveWithTheRulebooksLine() {
        show(ready.copy(offlineMessage = "You're offline. This needs a connection."))
        // At the top too, before anything is typed.
        rule.onNodeWithTag("personalAuditCreate.offlineTop").assertUsable()
        scrollTo("personalAuditCreate.offline")
        rule.onNodeWithTag("personalAuditCreate.offline").assertIsDisplayed()
        scrollTo("personalAuditCreate.save")
        rule.onNodeWithTag("personalAuditCreate.save").assertIsNotEnabled()
    }

    /** Failed before: the words at the top were a row that came and went, and every field below it was then a new one. */
    @Test fun theSignalGoingAndComingNeverTakesTheKeyboardFromAnAudit() {
        var ui by mutableStateOf(ready)
        rule.setContent {
            PersonalSiteAuditCreateContent(
                ui, onClose = {}, onEdit = { change -> ui = ui.copy(draft = change(ui.draft)) }, onEditPhoto = { _, _ -> }, onRemovePhoto = {},
                onTakePhoto = {}, onChoosePhoto = {}, onSave = {},
            )
        }
        scrollTo("personalAuditCreate.jobNumber")
        rule.assertTypingOutlastsTheSignal("personalAuditCreate.jobNumber") { online -> ui = ui.copy(offlineMessage = if (online) null else NEEDS_INTERNET) }
    }

    @Test fun theRulebooksRefusalIsShownAsItIs() {
        show(ready.copy(notice = PersonalAuditNotice.Text("Each photo needs a title before the audit can be saved."), photoError = "This type of file cannot be uploaded."))
        scrollTo("personalAuditCreate.notice")
        rule.onNodeWithText("Each photo needs a title before the audit can be saved.").assertIsDisplayed()
        rule.onNodeWithTag("personalAuditCreate.photoError").assertExists()
    }

    @Test fun noRulesSaysSoWithTryAgain() {
        var retried = 0
        show(PersonalAuditFormUi(words = null, notice = PersonalAuditNotice.RulesUnavailable { retried++ }))
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("personalAuditCreate.save").assertDoesNotExist()
        rule.onNodeWithTag("personalAuditCreate.retry").performClick()
        assertEquals(1, retried)
    }

    @Test fun aDocumentTheRulebookWontBuildCannotBeSaved() {
        show(ready.copy(notice = PersonalAuditNotice.NotSaveable))
        scrollTo("personalAuditCreate.notice")
        rule.onNodeWithText("This audit cannot be saved.").assertIsDisplayed()
    }
}
