package us.projectplanner.android.ui.materials

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.CatalogueStopReason
import us.projectplanner.android.data.CatalogueUploadCounts
import us.projectplanner.android.data.CatalogueUploadMode
import us.projectplanner.android.data.CatalogueUploadOutcome
import us.projectplanner.android.data.CatalogueUploadPhase
import us.projectplanner.android.data.CatalogueUploadProgress
import us.projectplanner.android.data.CatalogueUploadRunner
import kotlin.math.roundToInt
import androidx.compose.ui.test.performScrollTo

/**
 * The catalogue's "Upload / Download" page (parity A50; iOS `MaterialCatalogueBulkImportView`). Words as iOS; the row
 * sentences are the rulebook's `parseMaterialCatalogueCsv` answer, the counts `materialCatalogueImportPlan`'s. The
 * page writes nothing itself: Upload and Replace hand the rows to the app's runner (tested on the JVM).
 */
@RunWith(AndroidJUnit4::class)
class CatalogueCsvContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val downloads = mutableListOf<CsvDownload>()
    private val confirmed = mutableListOf<CsvDownload>()
    private val taps = mutableListOf<String>()

    private fun show(
        ready: Boolean = true,
        busy: Boolean = false,
        manage: CatalogueManage = CatalogueManage.Allowed(null),
        limit: CsvLimit = CsvLimit.Text(LIMIT),
        upload: CatalogueUploadRunner.Run? = null,
        alert: CsvAlert? = null,
        replaceShown: Boolean = true,
    ) = rule.setContent {
        CatalogueCsvContent(
            catalogueReady = ready, busy = busy, manage = manage, limit = limit, upload = upload, alert = alert,
            onBack = { taps += "back" },
            onDownload = { downloads += it }, onConfirmDownload = { confirmed += it },
            onUpload = { taps += "upload" }, onReplace = { taps += "replace" }, onConfirmReplace = { taps += "confirmReplace" },
            onImportOtherRows = { taps += "importOther" }, onCancelRowErrors = { taps += "cancelRows" },
            onCloseResult = { taps += "close" }, onRetryUpload = { taps += "retryUpload" }, onRetryManage = { taps += "retryManage" },
            onDismissAlert = { taps += "dismiss" }, onRetry = { taps += "retry" },
            replaceShown = replaceShown,
        )
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("catalogueCsv.page").performScrollToNode(hasTestTag(tag))

    @Test fun theThreeStepsAsIos() {
        show()
        rule.onNodeWithText("Catalogue CSV").assertIsDisplayed()
        rule.onNodeWithText("STEP 1 · DOWNLOAD").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.download").performClick()
        rule.onNodeWithTag("catalogueCsv.template").performClick()
        assertEquals(listOf(CsvDownload.Catalogue, CsvDownload.Template), downloads)
        scrollTo("catalogueCsv.upload")
        rule.onNodeWithText("Use this to upload your updated catalogue").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.upload").performClick()
        scrollTo("catalogueCsv.replace")
        rule.onNodeWithText("STEP 3 · REPLACE ENTIRE CATALOGUE").assertIsDisplayed()
        rule.onNodeWithText("Use this to upload a brand new catalogue").assertIsDisplayed()
        rule.onNodeWithText("Erases every current catalogue item, then imports this file as new materials.").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.replace").performClick()
        assertEquals(listOf("upload", "replace"), taps)
    }

    @Test fun offlineUploadAndReplaceAreGreyedOutWithTheRulebooksWords() {
        show(manage = CatalogueManage.Allowed("Connect to the internet to change this"))
        scrollTo("catalogueCsv.replace")
        rule.onNodeWithTag("catalogueCsv.upload").assertIsNotEnabled()
        rule.onNodeWithTag("catalogueCsv.replace").assertIsNotEnabled()
        scrollTo("catalogueCsv.offline")
        rule.onNodeWithText("Connect to the internet to change this").assertIsDisplayed()
        // The downloads write nothing to Firestore: still there.
        rule.onNodeWithTag("catalogueCsv.page").performScrollToNode(hasTestTag("catalogueCsv.template"))
        rule.onNodeWithTag("catalogueCsv.template").assertIsEnabled()
    }

    /** iOS `csvDropZone`: a dashed edge, 1.8 wide with dashes of 7 (#1002). A solid one has no card between its dashes. */
    @Test fun theUploadBoxesHaveADashedEdge() {
        show()
        for (tag in listOf("catalogueCsv.upload", "catalogueCsv.replace")) {
            scrollTo(tag)
            val image = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
            val density = rule.density.density
            fun px(dp: Float) = (dp * density).roundToInt()
            // Along the middle of the top edge, clear of the corners; the card itself is 10 dp further down.
            val alongTheTop = px(20f) until image.width - px(20f)
            val dashes = alongTheTop.count { x -> image[x, px(0.9f)] != image[x, px(10f)] }
            assertTrue("$tag: $dashes of ${alongTheTop.count()} are edge", dashes in alongTheTop.count() / 4..alongTheTop.count() * 3 / 4)
        }
    }

    /** iOS `csvDropZone` shows `MATERIAL_CATALOGUE_CSV_LIMIT_TEXT` under each upload; the words are the rulebook's. */
    @Test fun theRulebooksLimitIsUnderEachUpload() {
        show()
        scrollTo("catalogueCsv.upload")
        rule.onNodeWithTag("catalogueCsv.upload.limit", useUnmergedTree = true).assertTextEquals(LIMIT)
        scrollTo("catalogueCsv.replace")
        rule.onNodeWithTag("catalogueCsv.replace.limit", useUnmergedTree = true).assertTextEquals(LIMIT)
    }

    @Test fun withoutTheLimitTheRulesTryAgain() {
        show(limit = CsvLimit.RulesUnavailable)
        rule.onNodeWithTag("catalogueCsv.upload.limit", useUnmergedTree = true).assertDoesNotExist()
        scrollTo("catalogueCsv.limit.retry")
        rule.onNodeWithTag("catalogueCsv.limit.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("catalogueCsv.limit.retry").performClick()
        assertEquals(listOf("retryManage"), taps)
    }

    @Test fun whileTheLimitLoadsNothingIsGuessed() {
        show(limit = CsvLimit.Loading)
        rule.onNodeWithTag("catalogueCsv.upload.limit", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("catalogueCsv.limit.rulesUnavailable").assertDoesNotExist()
    }

    @Test fun replaceIsHiddenWhileItsSwitchIsOff() {
        show(replaceShown = false)
        scrollTo("catalogueCsv.upload")
        rule.onNodeWithTag("catalogueCsv.upload").assertIsEnabled()
        rule.onNodeWithTag("catalogueCsv.replace").assertDoesNotExist()
        rule.onNodeWithText("STEP 3 · REPLACE ENTIRE CATALOGUE").assertDoesNotExist()
    }

    @Test fun replaceIsOnSinceTheRulebookMatchesRowsByNameAndCode() {
        assertEquals(true, CatalogueUploadFlags.REPLACE_ENTIRE_CATALOGUE)
    }

    @Test fun anUploadThatDidNotStartSaysWhy() {
        show(alert = CsvAlert.NotStarted(NotStartedReason.AlreadyRunning))
        rule.onNodeWithTag("catalogueCsv.importError")
            .assertTextEquals("The upload did not start: another catalogue upload is still running. Wait for it to finish, then try again.")
    }

    @Test fun someoneTheRulebookDoesNotAllowGetsNoUpload() {
        show(manage = CatalogueManage.ReadOnly)
        rule.onNodeWithTag("catalogueCsv.upload").assertDoesNotExist()
        rule.onNodeWithTag("catalogueCsv.replace").assertDoesNotExist()
    }

    @Test fun theCatalogueDownloadWaitsForTheCatalogue() {
        show(ready = false)
        rule.onNodeWithTag("catalogueCsv.download").assertIsNotEnabled()
        rule.onNodeWithTag("catalogueCsv.template").assertHasClickAction().performClick()
        assertEquals(listOf(CsvDownload.Template), downloads)
    }

    @Test fun theCsvWarningComesFirst() {
        show(alert = CsvAlert.DownloadWarning(CsvDownload.Catalogue))
        rule.onNodeWithText("⚠️ CSV Warning").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.warning.download").assertTextEquals("Download CSV").performClick()
        assertEquals(listOf(CsvDownload.Catalogue), confirmed)
    }

    @Test fun replaceAsksWithTheIosWords() {
        show(alert = CsvAlert.ReplaceConfirm)
        rule.onNodeWithText("Replace entire catalogue?").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.replaceConfirm").assertTextEquals(
            "Are you sure you want to upload a new catalogue? If you do this, then all current catalogue items will be erased. " +
                "Please download your current template and save this before using this option.",
        )
        rule.onNodeWithTag("catalogueCsv.replaceConfirm.cancel").assertTextEquals("Cancel")
        rule.onNodeWithTag("catalogueCsv.replaceConfirm.continue").assertTextEquals("Continue").performClick()
        assertEquals(listOf("confirmReplace"), taps)
    }

    @Test fun refusedRowsComeFirstWithImportTheOtherRows() {
        val errors = (1..10).map { "Row ${it + 1}: Order unit \"Crate\" is not one of Each, Box, Pack, Drum, Reel, Coil, Pallet, Length, Metre." }
        show(alert = CsvAlert.RowErrors(errors, importable = 2))
        rule.onNodeWithText("Some rows cannot be imported").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.rowErrors").assertTextEquals(errors.take(8).joinToString("\n") + "\n…and 2 more")
        rule.onNodeWithTag("catalogueCsv.rowErrors.import").assertTextEquals("Import the other rows").performClick()
        assertEquals(listOf("importOther"), taps)
    }

    /** What scrolls the words tagged [tag]: the box itself, with its title (`AlertDialogContentTest`). */
    private fun scrolls(tag: String) = hasScrollAction() and hasAnyDescendant(hasTestTag(tag))

    /** At the largest text eight refused rows are longer than a small phone: the words scroll, the buttons stay. */
    @Test fun theLongMessagesScroll() {
        var alert by mutableStateOf<CsvAlert>(CsvAlert.RowErrors((1..10).map { "Row $it" }, importable = 2))
        rule.setContent {
            CatalogueCsvContent(
                catalogueReady = true, busy = false, manage = CatalogueManage.Allowed(null), limit = CsvLimit.Text(LIMIT), upload = null, alert = alert,
                onBack = {}, onDownload = {}, onConfirmDownload = {}, onUpload = {}, onReplace = {}, onConfirmReplace = {},
                onImportOtherRows = {}, onCancelRowErrors = {}, onCloseResult = {}, onRetryUpload = {}, onRetryManage = {},
                onDismissAlert = {}, onRetry = {}, replaceShown = true,
            )
        }
        rule.onNode(scrolls("catalogueCsv.rowErrors")).assertExists()
        rule.runOnIdle { alert = CsvAlert.ReplaceConfirm }
        rule.onNode(scrolls("catalogueCsv.replaceConfirm")).assertExists()
        rule.runOnIdle { alert = CsvAlert.DownloadWarning(CsvDownload.Catalogue) }
        rule.onNode(scrolls("catalogueCsv.warning")).assertExists()
    }

    @Test fun withNoRowLeftOnlyCancelIsOffered() {
        show(alert = CsvAlert.RowErrors(listOf("Row 2: Name is longer than 200 characters."), importable = 0))
        rule.onNodeWithTag("catalogueCsv.rowErrors.import").assertDoesNotExist()
        rule.onNodeWithTag("catalogueCsv.rowErrors.cancel").performClick()
        assertEquals(listOf("cancelRows"), taps)
    }

    @Test fun theProgressOverlayAsIosAndBackLeavesThePageWhileTheRunGoesOn() {
        show(upload = CatalogueUploadRunner.Run.Running("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadProgress(CatalogueUploadPhase.Saving, 500, 1_201)))
        rule.onNodeWithTag("catalogueCsv.progress.phase").assertTextEquals("Saving materials…")
        rule.onNodeWithTag("catalogueCsv.progress.count").assertTextEquals("500 of 1201")
        rule.onNodeWithTag("catalogueCsv.progress.percent").assertTextEquals("42%")
        rule.onNodeWithText("Keep this screen open until the upload finishes.").assertIsDisplayed()
        // Back is not held (known issue #201 (a)): the page closes; the run is the app's and is not stopped here.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(listOf("back"), taps)
    }

    @Test fun preparingAndUploadingUseTheIosLines() {
        show(upload = CatalogueUploadRunner.Run.Running("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadProgress(CatalogueUploadPhase.Uploading, 0, 40)))
        rule.onNodeWithTag("catalogueCsv.progress.phase").assertTextEquals("Uploading materials…")
        rule.onNodeWithTag("catalogueCsv.progress.count").assertTextEquals("0 of 40")
        rule.onNodeWithTag("catalogueCsv.progress.percent").assertTextEquals("0%")
    }

    @Test fun theResultCountsAndDoneClosesThePage() {
        show(upload = CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Update, CatalogueUploadOutcome.Done(CatalogueUploadCounts(2, 1, 1, 1))))
        rule.onNodeWithTag("catalogueCsv.summary.title").assertTextEquals("Catalogue updated")
        rule.onNodeWithTag("catalogueCsv.summary.added").assertTextEquals("2")
        rule.onNodeWithTag("catalogueCsv.summary.updated").assertTextEquals("1")
        rule.onNodeWithTag("catalogueCsv.summary.removed").assertTextEquals("1")
        rule.onNodeWithTag("catalogueCsv.summary.duplicates").assertTextEquals("1")
        rule.onNodeWithText("Duplicates skipped").assertIsDisplayed()
        // The box scrolls, so Done is in reach on its side at the largest text (known issue #980 (4)).
        rule.onNodeWithTag("catalogueCsv.summary.done").performScrollTo().assertTextEquals("Done").performClick()
        assertEquals(listOf("close", "back"), taps)
    }

    @Test fun nothingToChange() {
        show(upload = CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Update, CatalogueUploadOutcome.Done(CatalogueUploadCounts(0, 0, 0, 3))))
        rule.onNodeWithTag("catalogueCsv.summary.title").assertTextEquals("No changes needed")
    }

    @Test fun aRunStoppedPartWaySaysHowManyWereSavedAndThatTheRestWereNot() {
        show(upload = CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadOutcome.Stopped(500, 1_201, "Missing or insufficient permissions.")))
        rule.onNodeWithText("Import error").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.importError").assertTextEquals(
            "Missing or insufficient permissions.\n\n500 of 1201 changes (items added, updated or removed) were made. The other 701 were not. " +
                "Upload the same file again to finish: rows already saved keep their items.",
        )
        rule.onNodeWithTag("catalogueCsv.importError.ok").performClick()
        assertEquals(listOf("close"), taps)
    }

    @Test fun aBatchTheServerDidNotConfirmSaysTheUploadStoppedThere() {
        show(
            upload = CatalogueUploadRunner.Run.Finished(
                "org1", "u1", CatalogueUploadMode.Replace,
                CatalogueUploadOutcome.Stopped(500, 610, null, CatalogueStopReason.NotConfirmed),
            ),
        )
        rule.onNodeWithTag("catalogueCsv.importError").assertTextEquals(
            "The server did not confirm the last batch in time, so the upload stopped there and nothing after it was sent. " +
                "Check your connection, then upload the same file again.\n\n" +
                "500 of 610 changes (items added, updated or removed) were made. The other 110 were not. " +
                "Upload the same file again to finish: rows already saved keep their items.",
        )
    }

    @Test fun aCatalogueThatCouldNotBeReadFromTheServerSavesNothing() {
        val notLoaded = "Your catalogue could not be read, so nothing was changed. Check your connection and try again."
        show(upload = CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadOutcome.NothingWritten(notLoaded)))
        rule.onNodeWithTag("catalogueCsv.importError").assertTextEquals(notLoaded)
    }

    @Test fun withoutTheRulesTheUploadTriesAgain() {
        show(upload = CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Update, CatalogueUploadOutcome.RulesUnavailable))
        rule.onNodeWithTag("catalogueCsv.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("catalogueCsv.retry").performClick()
        assertEquals(listOf("retryUpload"), taps)
    }

    @Test fun aRefusedFileShowsTheRulebooksWords() {
        show(alert = CsvAlert.ImportError("Choose a .csv file. Excel (.xlsx) and Numbers files cannot be read — save as CSV first."))
        rule.onNodeWithText("Import error").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.importError")
            .assertTextEquals("Choose a .csv file. Excel (.xlsx) and Numbers files cannot be read — save as CSV first.")
        rule.onNodeWithTag("catalogueCsv.importError.ok").performClick()
        assertEquals(listOf("dismiss"), taps)
    }

    @Test fun anEmptyOrUnreadableFileUsesTheIosWords() {
        show(alert = CsvAlert.NoRows)
        rule.onNodeWithTag("catalogueCsv.importError").assertTextEquals("No material rows found in the CSV.")
    }

    @Test fun anUnreadableFile() {
        show(alert = CsvAlert.CannotRead)
        rule.onNodeWithTag("catalogueCsv.importError").assertTextEquals("Could not access the selected file.")
    }

    @Test fun aDownloadThatCouldNotBeMade() {
        show(alert = CsvAlert.NotMade)
        rule.onNodeWithTag("catalogueCsv.importError").assertTextEquals("Please try again.")
    }

    @Test fun withoutTheRulesItTriesAgain() {
        show(alert = CsvAlert.RulesUnavailable {})
        rule.onNodeWithTag("catalogueCsv.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("catalogueCsv.retry").performClick()
        assertEquals(listOf("retry"), taps)
    }
}

/** The packed 1.132.0 `MATERIAL_CATALOGUE_CSV_LIMIT_TEXT`. */
private const val LIMIT = "max 2 MB · 10,000 items"
