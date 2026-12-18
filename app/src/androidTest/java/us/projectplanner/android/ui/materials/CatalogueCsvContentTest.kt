package us.projectplanner.android.ui.materials

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The catalogue's "Upload / Download" page (parity A50; iOS `MaterialCatalogueBulkImportView` without its third step).
 * Words as iOS; the counts and row sentences are the rulebook's `parseMaterialCatalogueCsv` answer (1.122.2). Nothing
 * on the page writes.
 */
@RunWith(AndroidJUnit4::class)
class CatalogueCsvContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val downloads = mutableListOf<CsvDownload>()
    private val confirmed = mutableListOf<CsvDownload>()
    private var uploads = 0
    private var done = 0
    private var dismissed = 0
    private var retries = 0

    private fun show(ready: Boolean = true, busy: Boolean = false, preview: CsvPreview? = null, alert: CsvAlert? = null) = rule.setContent {
        CatalogueCsvContent(
            catalogueReady = ready, busy = busy, preview = preview, alert = alert, onBack = {},
            onDownload = { downloads += it }, onConfirmDownload = { confirmed += it }, onUpload = { uploads++ },
            onClosePreview = { done++ }, onDismissAlert = { dismissed++ }, onRetry = { retries++ },
        )
    }

    @Test fun theStepsAsIos() {
        show()
        rule.onNodeWithText("Catalogue CSV").assertIsDisplayed()
        rule.onNodeWithText("STEP 1 · DOWNLOAD").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.download").performClick()
        rule.onNodeWithTag("catalogueCsv.template").performClick()
        assertEquals(listOf(CsvDownload.Catalogue, CsvDownload.Template), downloads)
        rule.onNodeWithTag("catalogueCsv.page").performScrollToNode(hasTestTag("catalogueCsv.upload"))
        rule.onNodeWithText("Drop CSV or tap to browse").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.upload").performClick()
        assertEquals(1, uploads)
        // No third step: saving an upload waits for the batch writer.
        rule.onNodeWithText("Replace entire catalogue", substring = true).assertDoesNotExist()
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

    @Test fun aPreviewCountsTheRowsAndSaysNothingIsSaved() {
        val errors = (1..10).map { "Row ${it + 1}: Order unit \"Crate\" is not one of Each, Box, Pack, Drum, Reel, Coil, Pallet, Length, Metre." }
        show(preview = CsvPreview("catalogue.csv", rows = 2, errors = errors, duplicates = 1))
        rule.onNodeWithTag("catalogueCsv.page").performScrollToNode(hasTestTag("catalogueCsv.preview"))
        rule.onNodeWithTag("catalogueCsv.preview.file").assertTextEquals("catalogue.csv")
        rule.onNodeWithTag("catalogueCsv.preview.rows").assertTextEquals("2")
        rule.onNodeWithTag("catalogueCsv.preview.refused").assertTextEquals("10")
        rule.onNodeWithTag("catalogueCsv.preview.duplicates").assertTextEquals("1")
        rule.onNodeWithTag("catalogueCsv.preview.errors").assertTextEquals(errors.take(8).joinToString("\n"))
        rule.onNodeWithTag("catalogueCsv.preview.more").assertTextEquals("…and 2 more")
        rule.onNodeWithTag("catalogueCsv.preview.notSaved")
            .assertTextEquals("Nothing has been saved. Saving an upload is not on Android yet: upload this file from the iPhone or the web app.")
        rule.onNodeWithTag("catalogueCsv.preview.done").performClick()
        assertEquals(1, done)
    }

    @Test fun aRefusedFileShowsTheRulebooksWords() {
        show(alert = CsvAlert.ImportError("Choose a .csv file. Excel (.xlsx) and Numbers files cannot be read — save as CSV first."))
        rule.onNodeWithText("Import error").assertIsDisplayed()
        rule.onNodeWithTag("catalogueCsv.importError")
            .assertTextEquals("Choose a .csv file. Excel (.xlsx) and Numbers files cannot be read — save as CSV first.")
        rule.onNodeWithTag("catalogueCsv.importError.ok").performClick()
        assertEquals(1, dismissed)
    }

    @Test fun anEmptyOrUnreadableFileUsesTheIosWords() {
        show(alert = CsvAlert.NoRows)
        rule.onNodeWithTag("catalogueCsv.importError").assertTextEquals("No material rows found in the CSV.")
    }

    @Test fun anUnreadableFile() {
        show(alert = CsvAlert.CannotRead)
        rule.onNodeWithTag("catalogueCsv.importError").assertTextEquals("Could not access the selected file.")
    }

    @Test fun withoutTheRulesItTriesAgain() {
        show(alert = CsvAlert.RulesUnavailable {})
        rule.onNodeWithTag("catalogueCsv.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("catalogueCsv.retry").performClick()
        assertEquals(1, retries)
    }
}
