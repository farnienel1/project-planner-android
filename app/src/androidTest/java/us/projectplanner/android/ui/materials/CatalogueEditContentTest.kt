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
import us.projectplanner.android.data.CatalogueItemInput
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import org.junit.Assert.assertTrue
import us.projectplanner.android.ui.keepKeyboardDown
import org.junit.Before

/**
 * The catalogue editor's screens (parity A50): the admin's buttons, the item's Edit and Remove, the editor sheet and its
 * alerts. Words as iOS `MaterialsCatalogueFlow.swift`. The units are the rulebook's 1.122.2 `MATERIAL_ORDER_UNIT_DETAILS`
 * (Drum: "Cable on a drum. Add the metres on one drum (50 m).", measures m).
 */
@RunWith(AndroidJUnit4::class)
class CatalogueEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val offline = "Connect to the internet to change this"
    private val cable = CatalogueItemInput(name = "Twin & Earth 2.5mm", category = "Electrical", brand = "Prysmian", productCode = "TE25", orderUnit = "Drum", contentAmount = "50", contentMeasure = "m")
    private val twin = CatalogueRowUi("c-twin", "Twin & Earth 2.5mm", "Prysmian", "TE25", "Drum", "50m", "", "Electrical", "2 Nov 2026", "Admin", cable)
    private val catalogue = PageState.Ready(CatalogueUi(1, listOf(CatalogueGroupUi("Electrical", listOf(twin))), null))
    private val units = listOf(
        UnitOption("Each", "Each", "Single items such as sockets or fittings.", listOf("m", "mm")),
        UnitOption("Drum", "Drum", "Cable on a drum. Add the metres on one drum (50 m).", listOf("m")),
        UnitOption("Metre", "Metre", "Cut to length. The quantity is the metres (12.5 m).", emptyList()),
    )

    @Test fun anAdminGetsUploadDownloadAndAddItem() {
        var uploads = 0
        var adds = 0
        rule.setContent {
            MaterialCatalogueContent(catalogue, "", onBack = {}, onSearch = {}, onItem = {}, manage = CatalogueManage.Allowed(null), loaded = true, onUploadDownload = { uploads++ }, onAdd = { adds++ })
        }
        rule.onNodeWithText("Upload / Download").assertIsDisplayed()
        rule.onNodeWithTag("catalogue.addItem").assertIsEnabled().performClick()
        rule.onNodeWithTag("catalogue.uploadDownload").performClick()
        assertEquals(1, adds)
        assertEquals(1, uploads)
        rule.onNodeWithTag("catalogue.offline").assertDoesNotExist()
    }

    @Test fun offlineAddItemIsGreyedOutWithTheRulebooksWords() {
        rule.setContent { MaterialCatalogueContent(catalogue, "", onBack = {}, onSearch = {}, onItem = {}, manage = CatalogueManage.Allowed(offline), loaded = true) }
        rule.onNodeWithTag("catalogue.addItem").assertIsNotEnabled()
        rule.onNodeWithTag("catalogue.uploadDownload").assertIsEnabled()
        rule.onNodeWithTag("catalogue.offline").assertTextEquals(offline)
    }

    /** RULEBOOK §28: nothing is added to a catalogue that did not load, so "Add item" waits for the server's list. */
    @Test fun addItemIsOffUntilTheServersCatalogueIsHere() {
        var adds = 0
        var loaded by mutableStateOf(false)
        rule.setContent {
            MaterialCatalogueContent(catalogue, "", onBack = {}, onSearch = {}, onItem = {}, manage = CatalogueManage.Allowed(null), loaded = loaded, onAdd = { adds++ })
        }
        rule.onNodeWithTag("catalogue.addItem").assertIsNotEnabled()
        rule.onNodeWithTag("catalogue.uploadDownload").assertIsEnabled()
        rule.runOnIdle { loaded = true }
        rule.onNodeWithTag("catalogue.addItem").assertIsEnabled().performClick()
        assertEquals(1, adds)
    }

    @Test fun aDuplicateAsksFirst() {
        var anyway = 0
        var cancelled = 0
        rule.setContent {
            CatalogueAlertDialog(CatalogueAlert.Duplicate("\"Cable\" with code \"C1\" is already in your catalogue. Add anyway?"), onDismiss = { cancelled++ }, onRetry = {}, onAddAnyway = { anyway++ })
        }
        rule.onNodeWithText("Duplicate material").assertIsDisplayed()
        rule.onNodeWithTag("material.duplicate.message").assertTextEquals("\"Cable\" with code \"C1\" is already in your catalogue. Add anyway?")
        rule.onNodeWithTag("material.duplicate.addAnyway").assertTextEquals("Add anyway").performClick()
        rule.onNodeWithTag("material.duplicate.cancel").assertTextEquals("Cancel").performClick()
        assertEquals(1, anyway)
        assertEquals(1, cancelled)
    }

    @Test fun aSuggestedCategoryFillsTheField() {
        val typed = mutableListOf<CatalogueItemInput>()
        rule.showUnderEachCondition(content = {
            CatalogueEditorContent(
                CatalogueEditorUi(null, cable.copy(category = ""), opened = null, units = units, categoryChips = listOf("Electrical", "Fixings")),
                onCancel = {}, onSave = {}, onChange = { typed += it }, onUnit = {}, onMeasure = {}, onRetryUnits = {},
            )
        }) {
            rule.onNodeWithTag("catalogueEditor.page").performScrollToNode(hasTestTag("catalogueEditor.chips"))
            rule.onNodeWithTag("catalogueEditor.chips.Fixings").performScrollTo().assertTextNotCut().performClick()
        }
        assertEquals("Fixings", typed.last().category)
    }

    @Test fun someoneElseSeesTheCatalogueReadOnly() {
        rule.setContent { MaterialCatalogueContent(catalogue, "", onBack = {}, onSearch = {}, onItem = {}, manage = CatalogueManage.ReadOnly) }
        rule.onNodeWithTag("catalogue.addItem").assertDoesNotExist()
        rule.onNodeWithTag("catalogue.uploadDownload").assertDoesNotExist()
    }

    @Test fun withoutTheRulesTheButtonsSaySoAndTryAgain() {
        var retries = 0
        rule.setContent { MaterialCatalogueContent(catalogue, "", onBack = {}, onSearch = {}, onItem = {}, manage = CatalogueManage.RulesUnavailable, onRetryManage = { retries++ }) }
        rule.onNodeWithTag("catalogue.actions.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("catalogue.addItem").assertDoesNotExist()
        rule.onNodeWithTag("catalogue.actions.retry").performClick()
        assertEquals(1, retries)
    }

    @Test fun anItemOffersEditAndRemove() {
        val edited = mutableListOf<CatalogueRowUi>()
        var removes = 0
        rule.setContent {
            CatalogueItemContent(PageState.Ready(twin), onBack = {}, manage = CatalogueManage.Allowed(null), onEdit = { edited += it }, onRemove = { removes++ })
        }
        rule.onNodeWithTag("catalogueItem.edit").performClick()
        assertEquals(listOf(twin), edited)
        rule.onNodeWithTag("catalogueItem.page").performScrollToNode(hasTestTag("catalogueItem.remove"))
        rule.onNodeWithText("Remove from catalogue").assertIsDisplayed()
        rule.onNodeWithTag("catalogueItem.remove").performClick()
        assertEquals(1, removes)
    }

    @Test fun offlineAnItemCannotBeChanged() {
        var removes = 0
        rule.setContent { CatalogueItemContent(PageState.Ready(twin), onBack = {}, manage = CatalogueManage.Allowed(offline), onRemove = { removes++ }) }
        rule.onNodeWithTag("catalogueItem.edit").assertIsNotEnabled()
        rule.onNodeWithTag("catalogueItem.page").performScrollToNode(hasTestTag("catalogueItem.offline"))
        rule.onNodeWithTag("catalogueItem.offline").assertTextEquals(offline)
        rule.onNodeWithTag("catalogueItem.remove").performClick()
        assertEquals(0, removes)
    }

    @Test fun aReadOnlyItemHasNoEditOrRemove() {
        rule.setContent { CatalogueItemContent(PageState.Ready(twin), onBack = {}) }
        rule.onNodeWithTag("catalogueItem.edit").assertDoesNotExist()
        rule.onNodeWithTag("catalogueItem.remove").assertDoesNotExist()
    }

    @Test fun removeAsksFirst() {
        var removed = 0
        var cancelled = 0
        rule.setContent { CatalogueRemoveConfirm(onRemove = { removed++ }, onCancel = { cancelled++ }) }
        rule.onNodeWithTag("catalogueItem.removeConfirm").assertTextEquals("Remove from catalogue?")
        rule.onNodeWithTag("catalogueItem.removeConfirm.cancel").performClick()
        rule.onNodeWithTag("catalogueItem.removeConfirm.remove").performClick()
        assertEquals(1, removed)
        assertEquals(1, cancelled)
    }

    @Test fun aNewItemsSheet() {
        val picked = mutableListOf<String>()
        val typed = mutableListOf<CatalogueItemInput>()
        var saves = 0
        rule.setContentWithoutKeyboard {
            CatalogueEditorContent(
                CatalogueEditorUi(null, CatalogueItemInput(), opened = null, units = units),
                onCancel = {}, onSave = { saves++ }, onChange = { typed += it }, onUnit = { picked += it }, onMeasure = {}, onRetryUnits = {},
            )
        }
        rule.onNodeWithText("New material").assertIsDisplayed()
        // Save is greyed out while the name is blank (iOS).
        rule.onNodeWithTag("catalogueEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("catalogueEditor.name").performTextInput("Cable")
        assertEquals("Cable", typed.last().name)
        rule.onNodeWithTag("catalogueEditor.unit.Drum").performClick()
        assertEquals(listOf("Drum"), picked)
        assertEquals(0, saves)
    }

    @Test fun anEditSheetShowsTheUnitsHintMeasureAndTheRulebooksRefusal() {
        val measures = mutableListOf<String>()
        var saves = 0
        rule.setContent {
            CatalogueEditorContent(
                CatalogueEditorUi("c-twin", cable.copy(contentAmount = "12,5"), opened = cable, units = units, contentError = "Enter what is in one as a number above 0, or leave it blank."),
                onCancel = {}, onSave = { saves++ }, onChange = {}, onUnit = {}, onMeasure = { measures += it }, onRetryUnits = {},
            )
        }
        rule.onNodeWithText("Edit material").assertIsDisplayed()
        rule.onNodeWithTag("catalogueEditor.hint").assertTextEquals("Cable on a drum. Add the metres on one drum (50 m).")
        rule.onNodeWithTag("catalogueEditor.contentError").assertIsDisplayed().assertTextEquals("Enter what is in one as a number above 0, or leave it blank.")
        rule.onNodeWithTag("catalogueEditor.measure.m").performClick()
        assertEquals(listOf("m"), measures)
        rule.onNodeWithTag("catalogueEditor.save").performClick()
        assertEquals(1, saves)
    }

    /** The iPhone's bar stays: at what is in one, the end of the sheet, Save is still there. */
    @Test fun saveStaysInSightDownTheSheet() {
        var saves = 0
        rule.setContent {
            Box(Modifier.height(300.dp)) {
                CatalogueEditorContent(
                    CatalogueEditorUi("c-twin", cable, opened = cable, units = units),
                    onCancel = {}, onSave = { saves++ }, onChange = {}, onUnit = {}, onMeasure = {}, onRetryUnits = {},
                )
            }
        }
        rule.onNodeWithTag("catalogueEditor.page").performScrollToNode(hasTestTag("catalogueEditor.measure.m"))
        rule.onNodeWithTag("catalogueEditor.measure.m").assertIsDisplayed()
        rule.onNodeWithTag("catalogueEditor.cancel").assertIsDisplayed()
        // Known issue #68 (3): Cancel at the start of the bar and Save at its end, the title between them.
        val (cancel, title, save) = listOf("cancel", "title", "save").map { rule.onNodeWithTag("catalogueEditor.$it").fetchSemanticsNode().boundsInRoot }
        assertTrue(cancel.right <= title.left && title.right <= save.left)
        rule.onNodeWithTag("catalogueEditor.save").assertIsDisplayed().performClick()
        assertEquals(1, saves)
    }

    /** iOS's Cancel is never greyed out: a slow save does not hold the person in the sheet. */
    @Test fun aSaveOnItsWayGreysOutSaveButNotCancel() {
        var cancels = 0
        rule.setContent {
            CatalogueEditorContent(CatalogueEditorUi(null, cable, null, units, busy = true), onCancel = { cancels++ }, onSave = {}, onChange = {}, onUnit = {}, onMeasure = {}, onRetryUnits = {})
        }
        rule.onNodeWithTag("catalogueEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("catalogueEditor.cancel").assertIsEnabled().performClick()
        assertEquals(1, cancels)
    }

    @Test fun withoutTheUnitsTheSheetSaysSo() {
        var retries = 0
        rule.setContent {
            CatalogueEditorContent(CatalogueEditorUi(null, cable, null, units = null), onCancel = {}, onSave = {}, onChange = {}, onUnit = {}, onMeasure = {}, onRetryUnits = { retries++ })
        }
        rule.onNodeWithTag("catalogueEditor.units.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("catalogueEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("catalogueEditor.units.retry").performClick()
        assertEquals(1, retries)
    }

    @Test fun aSaveThatFailedSaysWhy() {
        var dismissed = 0
        rule.setContent { CatalogueAlertDialog(CatalogueAlert.SaveFailed(offline), onDismiss = { dismissed++ }, onRetry = {}) }
        rule.onNodeWithTag("catalogue.alert.title").assertTextEquals("Could not save material")
        rule.onNodeWithTag("catalogue.alert.message").assertTextEquals(offline)
        rule.onNodeWithTag("catalogue.alert.ok").performClick()
        assertEquals(1, dismissed)
    }

    @Test fun aRemoveThatFailedSaysWhy() {
        rule.setContent { CatalogueAlertDialog(CatalogueAlert.DeleteFailed("Missing or insufficient permissions."), onDismiss = {}, onRetry = {}) }
        rule.onNodeWithTag("catalogue.alert.title").assertTextEquals("Could not delete material")
    }

    @Test fun withoutTheRulesASaveTriesAgain() {
        var retries = 0
        rule.setContent { CatalogueAlertDialog(CatalogueAlert.RulesUnavailable({}), onDismiss = {}, onRetry = { retries++ }) }
        rule.onNodeWithTag("catalogue.alert.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("catalogue.alert.retry").performClick()
        assertEquals(1, retries)
    }

    /** Its sheet has closed: the alert names the material and there is nothing to try again. */
    @Test fun aLateAlertNamesTheMaterialAndHasOkOnly() {
        var alert by mutableStateOf<CatalogueAlert>(CatalogueAlert.SaveFailed(offline, "Cable"))
        rule.setContent { CatalogueAlertDialog(alert, onDismiss = {}, onRetry = {}) }
        rule.onNodeWithTag("catalogue.alert.title").assertTextEquals("Could not save material: Cable")
        rule.runOnIdle { alert = CatalogueAlert.RulesUnavailable(retry = null, "Cable") }
        rule.onNodeWithTag("catalogue.alert.title").assertTextEquals("Cable")
        rule.onNodeWithTag("catalogue.alert.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("catalogue.alert.retry").assertDoesNotExist()
        rule.onNodeWithTag("catalogue.alert.ok").assertIsDisplayed()
    }
}
