package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertCornerRadius
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The grouped card is iOS `PPGroupedCard` (`PPMenuComponents.swift:22`): the card colour, radius 22, no outline, in
 * light and dark mode, at the largest text and on a small phone. Look only: no rule.
 */
@RunWith(AndroidJUnit4::class)
class GroupedCardContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theCardIsIosGroupedCardUnderEveryCondition() {
        rule.showUnderEachCondition(content = {
            Column(Modifier.fillMaxSize().background(PPInk.Page).padding(top = 20.dp)) {
                PPCard(tag = "card") {
                    Text("A row of words long enough to wrap on a small phone at the largest text", color = PPInk.Ink, modifier = Modifier.padding(14.dp).testTag("card.text"))
                }
            }
        }) { condition ->
            rule.onNodeWithTag("card").assertUsable()
            rule.assertTextsNotCut("card.text")
            val image = rule.onNodeWithTag("card").captureToImage().toPixelMap()
            val density = rule.density.density
            fun PixelMap.at(xDp: Float, yDp: Float): Color = this[(xDp * density).roundToInt(), (yDp * density).roundToInt()]
            val midY = image.height / density / 2f
            // No outline: the card's own colour right at its left edge (it used to be a 1 dp line there).
            assertNear("$condition: the card's left edge", PPInk.Card, image.at(0.4f, midY))
            // Radius 22: 5 dp in from the top-left corner is outside the curve (inside it at the old radius 16).
            assertNear("$condition: the top-left corner", PPInk.Page, image.at(5f, 5f))
            // Inside the curve, the card.
            assertNear("$condition: inside the corner", PPInk.Card, image.at(10f, 10f))
        }
    }

    /** A row's card has iOS's smaller corners (`PPMetrics.rowCardRadius`, 20), where its page asks for them. */
    @Test fun aRowsCardHasTheRowsCorners() {
        rule.setContent {
            Column(Modifier.fillMaxSize().background(PPInk.Page).padding(top = 20.dp)) {
                PPCard(tag = "row", radius = 20.dp) { Text("A row", color = PPInk.Ink, modifier = Modifier.padding(20.dp)) }
                PPCard(tag = "card") { Text("A card", color = PPInk.Ink, modifier = Modifier.padding(20.dp)) }
            }
        }
        rule.assertCornerRadius("row", 20.dp)
        rule.assertCornerRadius("card", 22.dp)
    }

    private fun assertNear(what: String, expected: Color, actual: Color) {
        val off = maxOf(abs(expected.red - actual.red), abs(expected.green - actual.green), abs(expected.blue - actual.blue))
        assertTrue("$what is $actual, not $expected", off <= 3f / 255f)
    }
}
