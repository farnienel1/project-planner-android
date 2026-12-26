package us.projectplanner.android.ui.materials

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.MaterialLineInput
import us.projectplanner.android.data.MaterialSuggestion
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.AppEnded
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.dates.OrgCalendarForTests
import us.projectplanner.android.ui.dates.WithOrgCalendar
import us.projectplanner.android.ui.dates.waitForDayGrid
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * Add material / Edit material (parity A48), words as iOS `MaterialsAddWithCatalogueSheet.swift`: the MATERIAL search
 * with its predictions, the matched card, ITEM DETAILS, QUANTITY with the unit and what is in one, DATE NEEDED and
 * NOTES; Save greyed out without a name or offline; the alerts. The units are the rulebook's 1.131.0
 * `MATERIAL_ORDER_UNIT_DETAILS` as the controller reads them.
 */
@RunWith(AndroidJUnit4::class)
class MaterialLineEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val offline = "Connect to the internet to change this"
    private val units = listOf(
        UnitOption("Each", "Each", "Single items such as sockets or fittings.", listOf("m", "mm")),
        UnitOption("Drum", "Drum", "Cable on a drum. Add the metres on one drum (50 m).", listOf("m")),
        UnitOption("Metre", "Metre", "Cut to length. The quantity is the metres (12.5 m).", emptyList()),
    )
    private val cable = MaterialSuggestion(
        id = "cat:cat1", fromCatalogue = true, name = "Twin & Earth 2.5mm", brand = "Prysmian", brandText = "Prysmian",
        productCode = "TE25", unitLabel = "Drum", content = "50 m", size = "2.5mm", sizeText = "2.5mm", category = "Electrical",
        orderUnit = "Drum", contentAmount = "50", contentMeasure = "m", catalogueItemId = "cat1",
    )

    private fun newSheet(form: MaterialLineForm = MaterialLineForm(dayKey = "2026-12-21"), blocked: String? = null, suggestions: List<MaterialSuggestion> = emptyList()) =
        MaterialLineEditorUi(opened = null, form = form, units = units, suggestions = suggestions, blocked = blocked)

    private val noop: (String) -> Unit = {}

    /** Known issue #1410. */
    @Test fun aCatalogueThatWasNotReadIsNotNoItemsMatch() {
        rule.setContent {
            MaterialLineEditorContent(
                newSheet(MaterialLineForm(dayKey = "2026-12-21", query = "twin")).copy(catalogueUnread = NotRead.WAITING),
                onCancel = {}, onSave = {}, onSearch = noop, onPick = {}, onUseCustom = {}, onClearMatch = {},
                onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
            )
        }
        rule.onNodeWithTag("materialLine.suggestions.count").assertTextEquals("Not loaded yet")
    }

    /** Known issue #1543: Android ended the app over one line's calendar; the next line opens without it and with its own day. */
    @Test fun anotherLinesCalendarIsItsOwnAfterAndroidEndedTheApp() {
        val days = mutableListOf<String>()
        val app = AppEnded<MaterialLineEditorUi>(rule) { ui ->
            WithOrgCalendar(OrgCalendarForTests.calendar()) {
                ui?.let {
                    MaterialLineEditorContent(
                        it, onCancel = {}, onSave = {}, onSearch = noop, onPick = {}, onUseCustom = {}, onClearMatch = {},
                        onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = { day -> days += day }, onRetryUnits = {},
                    )
                }
            }
        }
        fun line(id: String, day: String) = newSheet(MaterialLineForm(dayKey = day)).copy(opened = MaterialLineOpened(id, MaterialLineInput("Cable", day), null, null))
        app.open(line("m1", "2026-12-21"))
        rule.onNodeWithTag("materialLine.page").performScrollToNode(hasTestTag("materialLine.date"))
        rule.onNodeWithTag("materialLine.date").performClick()
        rule.onNodeWithTag("materialLine.date.ok").assertExists()
        app.end()
        app.open(line("m2", "2026-12-28"))
        rule.onNodeWithTag("materialLine.date.ok").assertDoesNotExist()
        rule.onNodeWithTag("materialLine.page").performScrollToNode(hasTestTag("materialLine.date"))
        rule.onNodeWithTag("materialLine.date").performClick()
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("materialLine.date.ok").performClick()
        assertEquals(listOf("2026-12-28"), days)
    }

    @Test fun aNewLineWithoutANameCannotBeSaved() {
        val searched = mutableListOf<String>()
        rule.setContent {
            MaterialLineEditorContent(
                newSheet(), onCancel = {}, onSave = {}, onSearch = { searched += it }, onPick = {}, onUseCustom = {}, onClearMatch = {},
                onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
            )
        }
        rule.onNodeWithText("Add material").assertIsDisplayed()
        rule.onNodeWithTag("materialLine.save").assertIsNotEnabled()
        rule.onNodeWithTag("materialLine.cancel").assertIsEnabled()
        rule.onNodeWithTag("materialLine.search").performTextInput("2.5")
        assertEquals("2.5", searched.last())
    }

    @Test fun predictionsOfferTheItemsAndACustomEntry() {
        val picked = mutableListOf<MaterialSuggestion>()
        var custom = 0
        rule.setContent {
            MaterialLineEditorContent(
                newSheet(MaterialLineForm(dayKey = "2026-12-21", query = "twin"), suggestions = listOf(cable)),
                onCancel = {}, onSave = {}, onSearch = noop, onPick = { picked += it }, onUseCustom = { custom++ }, onClearMatch = {},
                onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
            )
        }
        rule.onNodeWithTag("materialLine.suggestions.count").assertTextEquals("1 matches")
        rule.onNodeWithTag("materialLine.suggestion.cat:cat1").performClick()
        assertEquals(listOf(cable), picked)
        rule.onNodeWithTag("materialLine.useCustom").performClick()
        assertEquals(1, custom)
    }

    /** iOS: many matches scroll in a list of their own, so "Use “…” as custom item" stays near. It was 80 rows further down. */
    @Test fun manyMatchesScrollInAListOfTheirOwn() {
        val many = (1..80).map { cable.copy(id = "cat:$it", name = "Twin & Earth $it") }
        val picked = mutableListOf<MaterialSuggestion>()
        rule.setContent {
            MaterialLineEditorContent(
                newSheet(MaterialLineForm(dayKey = "2026-12-21", query = "twin"), suggestions = many),
                onCancel = {}, onSave = {}, onSearch = noop, onPick = { picked += it }, onUseCustom = {}, onClearMatch = {},
                onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
            )
        }
        val list = rule.onNodeWithTag("materialLine.suggestions.list").getUnclippedBoundsInRoot()
        assertEquals(420f, (list.bottom - list.top).value, 1f)
        rule.onNodeWithTag("materialLine.suggestion.cat:80").performScrollTo().performClick()
        assertEquals(listOf(many.last()), picked)
    }

    @Test fun aMatchedItemShowsItsCardAndSaves() {
        var saves = 0
        var cleared = 0
        val form = MaterialLineForm(dayKey = "2026-12-21", query = cable.name, selected = cable, name = cable.name, orderUnit = "Drum", contentAmount = "50", contentMeasure = "m")
        rule.setContent {
            MaterialLineEditorContent(
                newSheet(form), onCancel = {}, onSave = { saves++ }, onSearch = noop, onPick = {}, onUseCustom = {}, onClearMatch = { cleared++ },
                onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
            )
        }
        rule.onNodeWithTag("materialLine.matched.name").assertTextEquals("Twin & Earth 2.5mm")
        rule.onNodeWithTag("materialLine.itemName").assertDoesNotExist()
        rule.onNodeWithTag("materialLine.save").assertIsEnabled().performClick()
        assertEquals(1, saves)
        rule.onNodeWithTag("materialLine.page").performScrollToNode(hasTestTag("materialLine.unitHint"))
        rule.onNodeWithTag("materialLine.unitHint").assertTextEquals("Cable on a drum. Add the metres on one drum (50 m).")
    }

    /** The iPhone's bar stays: at the notes, the last box, Save is still there. */
    @Test fun saveStaysInSightDownTheSheet() {
        var saves = 0
        val form = MaterialLineForm(dayKey = "2026-12-21", query = "twin", name = "Twin & Earth 2.5mm", category = "Electrical")
        rule.setContent {
            Box(Modifier.height(300.dp)) {
                MaterialLineEditorContent(
                    newSheet(form), onCancel = {}, onSave = { saves++ }, onSearch = noop, onPick = {}, onUseCustom = {}, onClearMatch = {},
                    onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
                )
            }
        }
        rule.onNodeWithTag("materialLine.page").performScrollToNode(hasTestTag("materialLine.notes"))
        rule.onNodeWithTag("materialLine.notes").assertIsDisplayed()
        rule.onNodeWithTag("materialLine.cancel").assertIsDisplayed()
        rule.onNodeWithTag("materialLine.save").assertIsDisplayed().performClick()
        assertEquals(1, saves)
    }

    @Test fun offlineSaveIsGreyedOutWithTheRulebooksWords() {
        rule.setContent {
            MaterialLineEditorContent(
                newSheet(MaterialLineForm(dayKey = "2026-12-21", name = "Glue", prefersCustom = true), blocked = offline),
                onCancel = {}, onSave = {}, onSearch = noop, onPick = {}, onUseCustom = {}, onClearMatch = {},
                onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
            )
        }
        rule.onNodeWithTag("materialLine.offline").assertTextEquals(offline)
        rule.onNodeWithTag("materialLine.save").assertIsNotEnabled()
    }

    @Test fun anEditIsTitledEditMaterial() {
        val opened = MaterialLineOpened("line1", MaterialLineInput(name = "Glue", dayKey = "2026-12-21"), null, null)
        rule.setContent {
            MaterialLineEditorContent(
                MaterialLineEditorUi(opened, MaterialLineForm(dayKey = "2026-12-21", query = "Glue", name = "Glue", prefersCustom = true), units = units),
                onCancel = {}, onSave = {}, onSearch = noop, onPick = {}, onUseCustom = {}, onClearMatch = {},
                onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
            )
        }
        rule.onNodeWithText("Edit material").assertIsDisplayed()
        rule.onNodeWithTag("materialLine.save").assertIsEnabled()
    }

    /** RULEBOOK §28 (1.187.0): a line with no day says "No date" where its day stands, can be saved so, and its calendar opens. */
    @Test fun aLineWithNoDaySaysSoAndCanBeSaved() {
        var saves = 0
        val opened = MaterialLineOpened("line1", MaterialLineInput(name = "Glue", dayKey = ""), null, null)
        rule.setContent {
            MaterialLineEditorContent(
                MaterialLineEditorUi(opened, MaterialLineForm(dayKey = "", query = "Glue", name = "Glue", prefersCustom = true), units = units, noDateText = "No date"),
                onCancel = {}, onSave = { saves++ }, onSearch = noop, onPick = {}, onUseCustom = {}, onClearMatch = {},
                onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
            )
        }
        rule.onNodeWithTag("materialLine.page").performScrollToNode(hasTestTag("materialLine.date"))
        rule.onNodeWithTag("materialLine.date.value", useUnmergedTree = true).assertTextEquals("No date")
        rule.onNodeWithTag("materialLine.save").performClick()
        rule.runOnIdle { assertEquals(1, saves) }
        rule.onNodeWithTag("materialLine.date").performClick()
        rule.onNodeWithTag("materialLine.dayPicker").assertIsDisplayed()
    }

    @Test fun aRefusedSaveSaysWhyAndWithoutTheRulesOffersTryAgain() {
        var retries = 0
        var alert: MaterialLineAlert by mutableStateOf(MaterialLineAlert.SaveFailed("Enter a quantity above 0."))
        rule.setContent { MaterialLineAlertDialog(alert, onDismiss = {}, onRetry = { retries++ }) }
        rule.onNodeWithTag("materialLine.alert.title").assertTextEquals("Could not save")
        rule.onNodeWithTag("materialLine.alert.message").assertTextEquals("Enter a quantity above 0.")
        rule.runOnIdle { alert = MaterialLineAlert.RulesUnavailable({}) }
        rule.onNodeWithTag("materialLine.alert.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("materialLine.alert.title").assertDoesNotExist()
        rule.onNodeWithTag("materialLine.alert.retry").performClick()
        assertEquals(1, retries)
        // Its sheet has closed: the alert names the material and there is nothing to try again.
        rule.runOnIdle { alert = MaterialLineAlert.SaveFailed("Missing or insufficient permissions.", "Glue") }
        rule.onNodeWithTag("materialLine.alert.title").assertTextEquals("Could not save: Glue")
        // Several lines' deletes may be on their way: the one refused is named.
        rule.runOnIdle { alert = MaterialLineAlert.DeleteFailed("Missing or insufficient permissions.", "Cable") }
        rule.onNodeWithTag("materialLine.alert.title").assertTextEquals("Could Not Delete Material: Cable")
        rule.runOnIdle { alert = MaterialLineAlert.RulesUnavailable(retry = null, "Glue") }
        rule.onNodeWithTag("materialLine.alert.title").assertTextEquals("Glue")
        rule.onNodeWithTag("materialLine.alert.retry").assertDoesNotExist()
        rule.onNodeWithTag("materialLine.alert.ok").assertIsDisplayed()
    }

    /** The largest text, dark mode and a small phone: the title, Save and every field can be reached and are drawn whole. */
    @Test fun theSheetIsUsableUnderEachCondition() {
        val form = MaterialLineForm(dayKey = "2026-12-21", query = "twin", name = "Twin & Earth 2.5mm", category = "Electrical", notes = "for Level 3 plant room")
        rule.showUnderEachCondition(
            content = {
                MaterialLineEditorContent(
                    newSheet(form, suggestions = listOf(cable)), onCancel = {}, onSave = {}, onSearch = noop, onPick = {}, onUseCustom = {},
                    onClearMatch = {}, onToggleDetails = {}, onChange = {}, onUnit = noop, onMeasure = noop, onDay = noop, onRetryUnits = {},
                )
            },
        ) { condition ->
            rule.onNodeWithTag("materialLine.save").assertUsable()
            // iOS `customDetailsSection`: no card round the boxes, so each is as wide as the search box over them.
            rule.onNodeWithTag("materialLine.page").performScrollToNode(hasTestTag("materialLine.search"))
            val search = rule.onNodeWithTag("materialLine.search").getUnclippedBoundsInRoot()
            for (tag in listOf("materialLine.search", "materialLine.suggestion.cat:cat1") + listOf("materialLine.itemName", "materialLine.category", "materialLine.quantity", "materialLine.unit", "materialLine.date", "materialLine.notes")) {
                rule.onNodeWithTag("materialLine.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                if (tag in listOf("materialLine.itemName", "materialLine.category", "materialLine.date", "materialLine.notes")) {
                    val box = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                    assertEquals("$tag starts where the search box does", search.left.value, box.left.value, 0.75f)
                    assertEquals("$tag ends where the search box does", search.right.value, box.right.value, 0.75f)
                }
                if (tag == "materialLine.itemName") rule.onNodeWithText("Item name").let {
                    it.assertTextNotCut()
                    if (condition.dark) it.assertStandsOutInDark()
                }
            }
            rule.onNodeWithTag("materialLine.page").performScrollToNode(hasTestTag("materialLine.suggestion.cat:cat1"))
            rule.textOf("materialLine.suggestion.cat:cat1").assertTextNotCut()
            rule.onNodeWithTag("materialLine.page").performScrollToNode(hasTestTag("materialLine.date"))
            rule.textOf("materialLine.date").assertTextNotCut()
        }
    }
}
