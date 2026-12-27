package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.LargeFontWindows
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.dates.OrganizationDayPickerCard
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.ProjectPlannerTheme
import androidx.compose.material3.AlertDialog as MaterialAlertDialog

/** The app's own [AlertDialog] (known issue #982): long words scroll with the title, and the buttons never leave. */
@RunWith(AndroidJUnit4::class)
class AlertDialogContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val events = mutableListOf<String>()

    @Composable
    private fun Answer(tag: String, words: String) = TextButton(onClick = { events += tag }, modifier = Modifier.testTag(tag)) { Text(words) }

    /**
     * A long question at the largest text on a [phone]. A box opens in a window of its own on the test phone's whole screen, so
     * it is given the room that phone would leave it: 16 from each edge.
     */
    private fun longQuestionOn(phone: DpSize) {
        rule.setContent {
            LargeFontWindows {
                ProjectPlannerTheme {
                    AlertDialog(
                        onDismissRequest = {},
                        modifier = Modifier.sizeIn(maxWidth = phone.width - 32.dp, maxHeight = phone.height - 32.dp).testTag("box"),
                        title = { Text("Delete this booking?", modifier = Modifier.testTag("title")) },
                        text = { Column { for (i in 1..12) Text("Sentence $i of a long question.", modifier = Modifier.testTag("words.$i")) } },
                        confirmButton = { Answer("yes", "Delete") },
                        dismissButton = { Answer("no", "Keep it") },
                    )
                }
            }
        }
        rule.onNodeWithTag("title").assertIsDisplayed()
        rule.onNodeWithTag("words.12").assertIsNotDisplayed()
        bothButtonsInTheBox()

        rule.onNodeWithTag("words.12").performScrollTo().assertIsDisplayed()
        rule.textOf("words.12").assertTextNotCut()
        rule.onNodeWithTag("title").assertIsNotDisplayed()
        bothButtonsInTheBox()

        rule.onNodeWithTag("title").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("no").performClick()
        rule.onNodeWithTag("yes").performClick()
        rule.runOnIdle { assertEquals(listOf("no", "yes"), events) }
    }

    private fun bothButtonsInTheBox() {
        val box = rule.onNodeWithTag("box").getUnclippedBoundsInRoot()
        for (tag in listOf("yes", "no")) {
            rule.onNodeWithTag(tag).assertUsable()
            rule.textOf(tag).assertTextNotCut()
            val at = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("$tag at $at in $box", at.top >= box.top && at.bottom <= box.bottom && at.left >= box.left && at.right <= box.right)
        }
    }

    @Test fun aLongQuestionScrollsOnASmallPhone() = longQuestionOn(SmallPhoneSize)

    @Test fun aLongQuestionScrollsOnASmallPhoneOnItsSide() = longQuestionOn(DpSize(SmallPhoneSize.height, SmallPhoneSize.width))

    /** Where each part stands in the box, and how its words are drawn. */
    private fun looks(): List<String> {
        val box = rule.onNodeWithTag("box").getUnclippedBoundsInRoot()
        return listOf("title", "words", "yes", "no").map { tag ->
            val at = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val drawn = mutableListOf<TextLayoutResult>()
            rule.textOf(tag).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(drawn)
            val style = drawn.single().layoutInput.style
            "$tag at ${at.left - box.left}, ${at.top - box.top}, ${at.right - at.left} by ${at.bottom - at.top}: ${style.fontSize} ${style.fontWeight} ${style.color}"
        }
    }

    /** A question that fits looks as Material's own box, which every page had before. */
    @Test fun aShortQuestionLooksAsMaterials() {
        var own by mutableStateOf(false)
        val box = Modifier.testTag("box")
        val title = @Composable { Text("Delete this booking?", modifier = Modifier.testTag("title")) }
        val words = @Composable { Text("It goes from the schedule, and Sam is told.", modifier = Modifier.testTag("words")) }
        val yes = @Composable { Answer("yes", "Delete") }
        val no = @Composable { Answer("no", "Keep it") }
        rule.setContent {
            ProjectPlannerTheme {
                if (own) AlertDialog(onDismissRequest = {}, modifier = box, title = title, text = words, confirmButton = yes, dismissButton = no)
                else MaterialAlertDialog(onDismissRequest = {}, modifier = box, title = title, text = words, confirmButton = yes, dismissButton = no)
            }
        }
        val materials = looks()
        rule.runOnIdle { own = true }
        rule.waitForIdle()
        assertEquals(materials, looks())
    }

    private fun wordsColour(tag: String): Color {
        val drawn = mutableListOf<TextLayoutResult>()
        rule.textOf(tag).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(drawn)
        return drawn.single().layoutInput.style.color
    }

    /**
     * Dark mode's plain blue was 4.36:1 on a dialog's grey: the buttons of a question and of a date picker, and a button among the
     * question's words, take the blue for small words. A switch in the box and a button on the page keep theirs; so does light mode.
     */
    @Test fun aDialogsTextButtonsAreReadableInDarkMode() {
        PPAppearance.systemDark = false
        PPAppearance.choice = ThemeChoice.Light
        try {
            var picker by mutableStateOf(false)
            rule.setContent {
                ProjectPlannerTheme {
                    Answer("page", "Edit")
                    if (picker) OrganizationDayPickerCard(
                        markedKey = null, onMark = {}, okText = "OK", cancelText = "Cancel", onOk = {}, onCancel = {}, okTag = "ok", cancelTag = "cancel",
                    )
                    else AlertDialog(
                        onDismissRequest = {},
                        title = { Text("Which day?") },
                        text = { Column { Answer("again", "Try again"); PPSwitch(checked = true, onCheckedChange = null, modifier = Modifier.testTag("switch")) } },
                        confirmButton = { Answer("yes", "OK") },
                        dismissButton = { Answer("no", "Cancel") },
                    )
                }
            }
            for ((mode, inADialog) in listOf(ThemeChoice.Light to PPColor.BrandLight, ThemeChoice.Dark to Color(0xFF6B9FEF))) {
                rule.runOnIdle { PPAppearance.choice = mode; picker = false }
                for (tag in listOf("yes", "no", "again")) assertEquals("$mode $tag", inADialog, wordsColour(tag))
                val track = rule.onNodeWithTag("switch").captureToImage().toPixelMap()
                assertEquals("$mode switch", PPColor.Brand, track[track.width / 3, track.height / 2])
                rule.runOnIdle { picker = true }
                for (tag in listOf("ok", "cancel")) assertEquals("$mode $tag", inADialog, wordsColour(tag))
                assertEquals("$mode page", PPColor.Brand, wordsColour("page"))
            }
        } finally {
            PPAppearance.choice = ThemeChoice.DEFAULT
        }
    }
}
