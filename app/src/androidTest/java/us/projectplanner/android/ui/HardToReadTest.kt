package us.projectplanner.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.components.UnderAnotherPage

/** What the walk through the whole app calls hard to read ([hardToRead]). */
@RunWith(AndroidJUnit4::class)
class HardToReadTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun nodes(): List<SemanticsNode> = rule.onAllNodes(SemanticsMatcher("anything") { true }, useUnmergedTree = true).fetchSemanticsNodes()
    private fun faint() = hardToRead(rule.onRoot().captureToImage().asAndroidBitmap(), nodes()) {}

    @Test fun wordsInTheColourOfThePageAreFoundAndTheOthersAreNot() {
        rule.setContent {
            Column(Modifier.fillMaxSize().background(Color.White)) {
                Text("Plain to see", color = Color.Black)
                Text("Hardly there", color = Color(0xFFEEEEEE))
            }
        }
        assertEquals(listOf("Hardly there"), faint().map { it.words })
    }

    /** The page under Edit booking stays drawn, and its words have a place on the screen: under the page on top. */
    @Test fun thePageUnderAnotherIsNotLookedForInItsPicture() {
        rule.setContent {
            UnderAnotherPage(covered = true) { Column(Modifier.fillMaxSize().background(Color.White)) { Text("Underneath", color = Color.Black) } }
            Column(Modifier.fillMaxSize().background(Color.White)) {
                Text("", Modifier.height(90.dp))
                Text("On top", color = Color.Black)
                Text("Hardly there", color = Color(0xFFEEEEEE))
                // Read out elsewhere, and still to be seen.
                Row(Modifier.clearAndSetSemantics {}) { Text("Nor this", color = Color(0xFFEEEEEE)) }
            }
        }
        assertEquals(listOf("Hardly there", "Nor this"), faint().map { it.words })
    }

    /** A long list keeps rows that have left the screen, and they still say where they last stood: here over a part without words. */
    @Test fun rowsThatHaveLeftTheScreenAreNotLookedForInItsPicture() {
        rule.setContent {
            LazyColumn(Modifier.fillMaxSize().background(Color.White).testTag("list")) {
                items(20) { Box(Modifier.height(90.dp)) }
                items(200) { Text("Row $it", Modifier.height(40.dp), color = Color.Black) }
            }
        }
        listOf(2000f, 2000f, 2000f, -20_000f).forEach { by -> rule.onNodeWithTag("list").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) } }
        assertTrue("the list keeps some", nodes().any { !it.layoutInfo.isPlaced && it.config.getOrNull(SemanticsProperties.Text) != null })
        assertEquals(emptyList<Faint>(), faint())
    }
}
