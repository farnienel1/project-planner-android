package us.projectplanner.android.ui.viewer

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FetchOutcome
import java.io.File

/** "Download / share" as the person sees it (parity A54): loading, then the share sheet once, or why not. State: `FileSharesTest`. */
@RunWith(AndroidJUnit4::class)
class FileShareOutcomeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val roof = FileShareRequest(FileViewerRequest("https://files.test/rams.pdf", "Roof RAMS", "RAMS"), "Roof.pdf")
    private val shared = mutableListOf<Pair<String, String>>()

    private fun show(fetch: suspend () -> FetchOutcome): FileShares {
        // Read here: the file is placed on a background thread, where the test may not ask for the activity.
        val folder = File(rule.activity.cacheDir, "viewer").apply { mkdirs() }
        val shares = FileShares(CoroutineScope(Dispatchers.Main), { _, _ -> fetch() }, { it }, { folder }, { 1_000 })
        rule.setContent { FileShareOutcome(shares) { _, file, type -> shared += file.name to type } }
        rule.runOnIdle { shares.start(roof) }
        return shares
    }

    @Test fun theShareSheetOpensOnceWhenTheFileIsHere() {
        val here = CompletableDeferred<FetchOutcome>()
        val shares = show { here.await() }
        rule.onNodeWithText("Loading RAMS…").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.share").assertDoesNotExist()
        val file = File(rule.activity.cacheDir, "viewer/view-share").apply { writeText("a locked PDF") }
        here.complete(FetchOutcome.Fetched(file, "rams.pdf", "application/pdf"))
        rule.waitUntil(5_000) { rule.waitForIdle(); shared.isNotEmpty() }
        rule.waitForIdle()
        assertEquals(listOf("Roof-1.pdf" to "application/pdf"), shared)
        assertNull(shares.state.value)
        rule.onNodeWithTag("fileViewer").assertDoesNotExist()
    }

    @Test fun aFileThatCannotBeFetchedSaysWhyAndCloses() {
        val shares = show { FetchOutcome.HttpStatus(403) }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("fileViewer.failed")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Couldn’t open RAMS").assertIsDisplayed()
        rule.onNodeWithText("Server returned status 403.").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.done").performClick()
        rule.waitForIdle()
        assertNull(shares.state.value)
        assertEquals(emptyList<Pair<String, String>>(), shared)
    }
}
