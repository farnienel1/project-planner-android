package us.projectplanner.android.ui.works

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OwnSave
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.showUnderEachCondition

/** The ⚙ My list picker (A38, wave 3 slice 1) for fixed states. */
@RunWith(AndroidJUnit4::class)
class MyWorksPickerContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun row(id: String, site: String) = PickerRow.from(JsonObject(mapOf(
        "job" to JsonObject(mapOf("id" to JsonPrimitive(id), "siteName" to JsonPrimitive(site), "jobNumber" to JsonPrimitive("P-$id"))),
        "picked" to JsonPrimitive(false),
    )))!!

    private val rows = listOf(row("j1", "Acme Street"), row("j2", "Baker Road"))
    private val ready = PickerSheet(kind = "projects", ready = true, rows = rows, ids = listOf("j1"), shown = rows, counts = mapOf("all" to 2))

    @Test fun ticksShowAndATapAsksForTheOtherState() {
        val toggles = mutableListOf<Pair<String, Boolean>>()
        rule.setContent {
            MyWorksPickerContent(WorksKind.Projects, ready, "My Projects", PickerActions(onToggle = { id, on -> toggles += id to on }))
        }
        rule.onNodeWithTag("myWorksPicker.row.j1").assertIsSelected()
        rule.onNodeWithTag("myWorksPicker.row.j2").assertIsNotSelected().performClick()
        assertEquals(listOf("j2" to true), toggles)
        rule.onNodeWithText("All · 2").assertIsDisplayed()
    }

    @Test fun saveWaitsForTheSavedList() {
        rule.setContent { MyWorksPickerContent(WorksKind.Projects, PickerSheet(kind = "projects"), "My Projects") }
        rule.onNodeWithTag("myWorksPicker.loading").assertIsDisplayed()
        rule.onNodeWithTag("myWorksPicker.save").assertIsNotEnabled()
        rule.onNodeWithTag("myWorksPicker.cancel").assertIsEnabled()
    }

    /** Known issue #1410: jobs this phone had never read were "none", and Save would have stored a list without them. */
    @Test fun jobsThatWereNotReadAreNotNone() {
        val sheet = PickerSheet(kind = "projects", ready = true, counts = mapOf("all" to 0), unread = NotRead.WAITING)
        rule.setContent { WithSignal(online = false) { MyWorksPickerContent(WorksKind.Projects, sheet, "My Projects") } }
        rule.onNodeWithTag("myWorksPicker.list").performScrollToNode(hasTestTag("myWorksPicker.notRead"))
        rule.onNodeWithTag("myWorksPicker.notRead").assertIsDisplayed()
        rule.onNodeWithTag("myWorksPicker.empty").assertDoesNotExist()
        rule.onNodeWithText("All · 0").assertDoesNotExist()
        rule.onNodeWithTag("myWorksPicker.save").assertIsNotEnabled()
    }

    @Test fun offlineSaveIsGreyWithTheRulebooksMessage() {
        rule.setContent { MyWorksPickerContent(WorksKind.Projects, ready.copy(blocked = "You're offline."), "My Projects") }
        rule.onNodeWithTag("myWorksPicker.save").assertIsNotEnabled()
        rule.onNodeWithTag("myWorksPicker.offline").assertIsDisplayed()
    }

    @Test fun thePrefillIsExplained() {
        rule.setContent { MyWorksPickerContent(WorksKind.Projects, ready.copy(startsFromPrefill = true), "My Projects") }
        rule.onNodeWithTag("myWorksPicker.prefillNote").assertIsDisplayed()
        rule.onNodeWithTag("myWorksPicker.save").assertIsEnabled()
    }

    /** iOS `errorMessage`: a Save nothing took is said in the sheet, with the ticks as they were and Save still on. */
    @Test fun aSaveNobodyTookIsSaidInTheSheet() {
        rule.setContent { MyWorksPickerContent(WorksKind.Projects, ready.copy(error = OwnSave.RulesUnavailable), "My Projects") }
        rule.onNodeWithTag("myWorksPicker.error").assertTextEquals("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("myWorksPicker.row.j1").assertIsSelected()
        rule.onNodeWithTag("myWorksPicker.save").assertIsEnabled()
    }

    /** With more jobs than the sheet has room for, why it was not saved is in sight at the last one too. */
    @Test fun aSaveNobodyTookIsInSightWhereverTheListIs() {
        val many = List(40) { row("m$it", "Street $it") }
        rule.setContent { MyWorksPickerContent(WorksKind.Projects, ready.copy(rows = many, shown = many, error = OwnSave.RulesUnavailable), "My Projects") }
        for (id in listOf("m0", "m39")) {
            rule.onNodeWithTag("myWorksPicker.list").performScrollToNode(hasTestTag("myWorksPicker.row.$id"))
            rule.onNodeWithTag("myWorksPicker.error").assertIsDisplayed()
        }
    }

    @Test fun nothingFound() {
        rule.setContent { MyWorksPickerContent(WorksKind.SmallWorks, ready.copy(kind = "smallWorks", shown = emptyList()), "My Small works") }
        rule.onNodeWithText("No small works found.").assertIsDisplayed()
    }

    /** iOS `.navigationBarDrawer`: the search field sits under the bar, above the explanation and the chips. */
    @Test fun theSearchSitsAboveTheExplanation() {
        rule.setContent { MyWorksPickerContent(WorksKind.Projects, ready, "My Projects") }
        val search = rule.onNodeWithTag("myWorksPicker.search").fetchSemanticsNode().boundsInRoot
        val intro = rule.onNodeWithTag("myWorksPicker.intro").fetchSemanticsNode().boundsInRoot
        val chips = rule.onNodeWithTag("myWorksPicker.filter.all").fetchSemanticsNode().boundsInRoot
        assertTrue(search.bottom <= intro.top)
        assertTrue(intro.bottom <= chips.top)
    }

    /** Launch checklist 6.7: the largest text, dark mode and a small phone; the rows scroll with the explanation. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val toggles = mutableListOf<Pair<String, Boolean>>()
        var saves = 0
        rule.showUnderEachCondition(content = {
            // The app shows this content inside a ModalBottomSheet, whose surface is the backdrop (dark in dark mode).
            Surface(color = BottomSheetDefaults.ContainerColor) {
                MyWorksPickerContent(
                    WorksKind.Projects, ready.copy(startsFromPrefill = true, error = OwnSave.RulesUnavailable), "My Projects",
                    PickerActions(onToggle = { id, on -> toggles += id to on }, onSave = { saves++ }),
                )
            }
        }) { condition ->
            rule.onNodeWithTag("myWorksPicker.cancel").assertUsable()
            rule.onNodeWithTag("myWorksPicker.save").assertUsable().performClick()
            rule.onNodeWithTag("myWorksPicker.search").assertUsable()
            rule.onNodeWithTag("myWorksPicker.intro").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("myWorksPicker.prefillNote").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("myWorksPicker.error").assertUsable().assertTextNotCut()
            // The chips scroll sideways inside the list, so the list itself is brought to them first.
            rule.onNodeWithTag("myWorksPicker.list").performScrollToNode(hasTestTag("myWorksPicker.filter.all"))
            rule.onNodeWithTag("myWorksPicker.filter.all").assertUsable()
            // At the largest text on a small phone the row starts below the fold, so the list has not drawn it yet.
            rule.onNodeWithTag("myWorksPicker.list").performScrollToNode(hasTestTag("myWorksPicker.row.j2"))
            rule.onNodeWithTag("myWorksPicker.row.j2").assertUsable().performClick()
            if (condition.dark) rule.onNodeWithText("Baker Road", useUnmergedTree = true).assertStandsOutInDark()
        }
        val times = PhoneCondition.entries.size
        assertEquals(times, saves)
        assertEquals(List(times) { "j2" to true }, toggles)
    }

    /** Known issue #792: the words have a Try again under them. */
    @Test fun aListWithNoRulesAnswerHasATryAgain() {
        var asks = 0
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asks++ }) { MyWorksPickerContent(WorksKind.Projects, ready.copy(shown = null), "My Projects") } }
        rule.onNodeWithTag("myWorksPicker.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("myWorksPicker.retry").assertIsDisplayed().performClick()
        assertEquals(1, asks)
    }
}
