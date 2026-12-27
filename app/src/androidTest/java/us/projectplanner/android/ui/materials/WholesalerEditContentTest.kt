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
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.WholesalerContactInput
import us.projectplanner.android.data.WholesalerInput
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * The wholesaler editor's screens (parity A51): "+" on the list, Edit on the detail page, the editor sheet, its Delete
 * alert and the failure alerts. Words as iOS `WholesalerEditorSheet` (WholesalersRevampViews.swift:1026–1346).
 */
@RunWith(AndroidJUnit4::class)
class WholesalerEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val offline = "Connect to the internet to change this"
    private val needed = "Add at least one contact with name and email."
    private val al = WholesalerContactInput("C1", "Al", "al@bolt.test", "07700 900001", isPrimary = true)
    private val bea = WholesalerContactInput("C2", "Bea", "bea@bolt.test", "07700 900002")
    private val bolt = WholesalerInput("Bolt Trade", "Fixings", "1 High Street", "ACC-9", listOf(al, bea))
    private val acme = WholesalerUi("w-acme", "Acme", null, null, null, listOf(ContactUi("c1", "Al", "al@acme.test", true)))

    private fun sheet(
        ui: WholesalerEditorUi,
        onSave: () -> Unit = {},
        onChange: (WholesalerInput) -> Unit = {},
        onContact: (WholesalerContactInput) -> Unit = {},
        onAddContact: () -> Unit = {},
        onMakePrimary: (String) -> Unit = {},
        onRemove: (String) -> Unit = {},
        onDelete: () -> Unit = {},
    ) = rule.setContent {
        WholesalerEditorContent(
            ui, onCancel = {}, onSave = onSave, onChange = onChange, onContact = onContact, onAddContact = onAddContact,
            onMakePrimary = onMakePrimary, onRemoveContact = onRemove, onDelete = onDelete, onRetry = {},
        )
    }

    @Test fun theListOffersAdd() {
        var adds = 0
        rule.setContent { WholesalersContent(PageState.Ready(listOf(acme)), onBack = {}, onWholesaler = {}, onAdd = { adds++ }) }
        rule.onNodeWithTag("wholesalers.add").performClick()
        rule.onNodeWithTag("wholesalers.addRow").assertTextEquals("Add wholesaler").performClick()
        assertEquals(2, adds)
    }

    /** No rulebook answer for who may (`canManageWholesalers`): the rulebook's words with Try again, no "+". */
    @Test fun withoutAnAnswerForWhoMayTheListSaysSo() {
        var retries = 0
        rule.setContent { WholesalersContent(PageState.Ready(listOf(acme)), onBack = {}, onWholesaler = {}, onRetryManage = { retries++ }) }
        rule.onNodeWithTag("wholesalers.add").assertDoesNotExist()
        rule.onNodeWithTag("wholesalers.actions.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("wholesalers.actions.retry").performClick()
        assertEquals(1, retries)
    }

    @Test fun theDetailOffersEdit() {
        var edits = 0
        rule.setContent { WholesalerContent(PageState.Ready(acme), onBack = {}, onEdit = { edits++ }) }
        rule.onNodeWithTag("wholesaler.edit").performClick()
        assertEquals(1, edits)
    }

    /** A stored firm without a contact: the rulebook's sentence, nothing while it is on its way, or that the rules did not load. */
    @Test fun aFirmWithoutContactsSaysItNeedsOne() {
        val none = WholesalerEditorUi("w2", bolt.copy(contacts = emptyList()), needContact = "Add at least one contact with name and email.")
        var ui by mutableStateOf(none)
        rule.setContent {
            WholesalerEditorContent(
                ui, onCancel = {}, onSave = {}, onChange = {}, onContact = {}, onAddContact = {}, onMakePrimary = {}, onRemoveContact = {}, onDelete = {}, onRetry = {},
            )
        }
        rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.contacts"))
        rule.onNodeWithTag("wholesalerEditor.needContact", useUnmergedTree = true).assertTextEquals("Add at least one contact with name and email.")
        ui = none.copy(needContact = null)
        rule.onNodeWithTag("wholesalerEditor.needContact", useUnmergedTree = true).assertDoesNotExist()
        ui = none.copy(needContact = null, needContactUnavailable = true)
        rule.waitForIdle()
        rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.contacts"))
        rule.onNodeWithTag("wholesalerEditor.needContact", useUnmergedTree = true).assertTextEquals("Couldn't load the rules — try again")
    }

    @Test fun aNewFirmsSheet() {
        val typed = mutableListOf<WholesalerInput>()
        val contacts = mutableListOf<WholesalerContactInput>()
        sheet(
            WholesalerEditorUi(null, WholesalerInput(contacts = listOf(WholesalerContactInput("n1", isPrimary = true)))),
            onChange = { typed += it }, onContact = { contacts += it },
        )
        rule.onNodeWithText("Add Wholesaler").assertIsDisplayed()
        rule.onNodeWithText("WHOLESALER DETAILS").assertIsDisplayed()
        // Save is greyed out until the rulebook's form check passes (`wholesalerFields`, iOS `canSave`).
        rule.onNodeWithTag("wholesalerEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("wholesalerEditor.name").performTextInput("Acme")
        assertEquals("Acme", typed.last().name)
        rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.contact.n1"))
        rule.onNodeWithTag("wholesalerEditor.contact.n1.email").performTextInput("sam@acme.test")
        assertEquals("sam@acme.test", contacts.last().email)
        rule.onNodeWithTag("wholesalerEditor.contact.n1.primary").assertTextEquals("PRIMARY · order & quote emails go here")
        // One contact: no Remove; a new firm has no Delete.
        rule.onNodeWithTag("wholesalerEditor.contact.n1.more").assertDoesNotExist()
        rule.onNodeWithTag("wholesalerEditor.delete").assertDoesNotExist()
    }

    /** The iPhone's bar stays: past every contact, at Delete, Save is still there. */
    @Test fun saveStaysInSightDownTheSheet() {
        var saves = 0
        rule.setContent {
            Box(Modifier.height(300.dp)) {
                WholesalerEditorContent(
                    WholesalerEditorUi("w2", bolt, checked = bolt), onCancel = {}, onSave = { saves++ }, onChange = {}, onContact = {}, onAddContact = {},
                    onMakePrimary = {}, onRemoveContact = {}, onDelete = {}, onRetry = {},
                )
            }
        }
        rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.delete"))
        rule.onNodeWithTag("wholesalerEditor.delete").assertIsDisplayed()
        rule.onNodeWithTag("wholesalerEditor.cancel").assertIsDisplayed()
        rule.onNodeWithTag("wholesalerEditor.save").assertIsDisplayed().performClick()
        assertEquals(1, saves)
    }

    @Test fun anEditSheetsContactsPrimaryRemoveAndDelete() {
        val primaries = mutableListOf<String>()
        val removed = mutableListOf<String>()
        var adds = 0
        var deletes = 0
        var saves = 0
        sheet(
            WholesalerEditorUi("w2", bolt, checked = bolt),
            onSave = { saves++ }, onAddContact = { adds++ }, onMakePrimary = { primaries += it }, onRemove = { removed += it }, onDelete = { deletes++ },
        )
        rule.onNodeWithText("Edit Wholesaler").assertIsDisplayed()
        rule.onNodeWithTag("wholesalerEditor.save").assertIsEnabled().performClick()
        assertEquals(1, saves)
        rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.contact.C2"))
        rule.onNodeWithTag("wholesalerEditor.contact.C2.makePrimary").performClick()
        assertEquals(listOf("C2"), primaries)
        rule.onNodeWithTag("wholesalerEditor.contact.C2.more").performClick()
        rule.onNodeWithTag("wholesalerEditor.contact.C2.remove").performClick()
        assertEquals(listOf("C2"), removed)
        rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.delete"))
        rule.onNodeWithTag("wholesalerEditor.addContact").performClick()
        rule.onNodeWithTag("wholesalerEditor.delete").performClick()
        assertEquals(1, adds)
        assertEquals(1, deletes)
    }

    /** Save refused for Bea, whose email was cleared: her row says why, Al's does not, what is typed stays, and once she is changed the words go. */
    @Test fun theContactSaveWasRefusedForSaysWhyInItsRow() {
        val cleared = bea.copy(email = "")
        val typed = bolt.copy(contacts = listOf(al, cleared))
        var ui by mutableStateOf(WholesalerEditorUi("w2", typed, checked = typed, refused = RefusedContact(cleared, needed)))
        rule.setContent {
            WholesalerEditorContent(
                ui, onCancel = {}, onSave = {}, onChange = {}, onContact = {}, onAddContact = {}, onMakePrimary = {}, onRemoveContact = {}, onDelete = {}, onRetry = {},
            )
        }
        rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.contact.C2.refused"))
        rule.onNodeWithTag("wholesalerEditor.contact.C2.refused").assertIsDisplayed().assertTextEquals(needed)
        rule.onNodeWithTag("wholesalerEditor.contact.C1.refused").assertDoesNotExist()
        rule.onNodeWithTag("wholesalerEditor.contact.C2.name").assertTextContains("Bea")
        ui = ui.copy(input = bolt)
        rule.onNodeWithTag("wholesalerEditor.contact.C2.refused").assertDoesNotExist()
    }

    @Test fun offlineSaveAndDeleteAreGreyedOutWithTheRulebooksWords() {
        var deletes = 0
        sheet(WholesalerEditorUi("w2", bolt, blocked = offline), onDelete = { deletes++ })
        rule.onNodeWithTag("wholesalerEditor.offline").assertTextEquals(offline)
        rule.onNodeWithTag("wholesalerEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.delete"))
        rule.onNodeWithTag("wholesalerEditor.delete").performClick()
        assertEquals(0, deletes)
    }

    /** iOS's Cancel is never greyed out: a slow save does not hold the person in the sheet. A delete is waited for. */
    @Test fun cancelWorksWhileSavingAndWaitsForADelete() {
        var cancels = 0
        var ui by mutableStateOf(WholesalerEditorUi("w2", bolt, checked = bolt, busy = true))
        rule.setContent {
            WholesalerEditorContent(
                ui, onCancel = { cancels++ }, onSave = {}, onChange = {}, onContact = {}, onAddContact = {},
                onMakePrimary = {}, onRemoveContact = {}, onDelete = {}, onRetry = {},
            )
        }
        rule.onNodeWithTag("wholesalerEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("wholesalerEditor.cancel").assertIsEnabled().performClick()
        assertEquals(1, cancels)
        ui = ui.copy(deleting = true)
        rule.onNodeWithTag("wholesalerEditor.cancel").assertIsNotEnabled()
    }

    @Test fun deleteAsksFirst() {
        var deleted = 0
        var cancelled = 0
        rule.setContent { WholesalerDeleteConfirm("Bolt Trade", onDelete = { deleted++ }, onCancel = { cancelled++ }) }
        rule.onNodeWithTag("wholesalerEditor.deleteConfirm").assertTextEquals("Delete Wholesaler")
        rule.onNodeWithText("Are you sure you want to delete Bolt Trade? This cannot be undone.").assertIsDisplayed()
        rule.onNodeWithTag("wholesalerEditor.deleteConfirm.cancel").performClick()
        rule.onNodeWithTag("wholesalerEditor.deleteConfirm.delete").performClick()
        assertEquals(1, deleted)
        assertEquals(1, cancelled)
    }

    @Test fun aSaveOrDeleteThatFailedSaysWhy() {
        var alert: WholesalerAlert by mutableStateOf(WholesalerAlert.SaveFailed("Missing or insufficient permissions."))
        rule.setContent { WholesalerAlertDialog(alert, onDismiss = {}, onRetry = {}) }
        rule.onNodeWithTag("wholesaler.alert.title").assertTextEquals("Could not save wholesaler")
        rule.onNodeWithTag("wholesaler.alert.message").assertTextEquals("Missing or insufficient permissions.")
        alert = WholesalerAlert.SaveFailed("Missing or insufficient permissions.", "Bolt Supplies")
        rule.onNodeWithTag("wholesaler.alert.title").assertTextEquals("Could not save wholesaler: Bolt Supplies")
        alert = WholesalerAlert.DeleteFailed("Missing or insufficient permissions.")
        rule.onNodeWithTag("wholesaler.alert.title").assertTextEquals("Could not delete wholesaler")
        alert = WholesalerAlert.Incomplete("Add at least one contact with name and email.")
        rule.onNodeWithTag("wholesaler.alert.title").assertTextEquals("Could not save wholesaler")
        rule.onNodeWithTag("wholesaler.alert.message").assertTextEquals("Add at least one contact with name and email.")
        alert = WholesalerAlert.RulesUnavailable {}
        rule.onNodeWithTag("wholesaler.alert.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("wholesaler.alert.retry").assertExists()
        // Nothing to repeat (the sheet that asked has closed): OK only, no Try again.
        alert = WholesalerAlert.RulesUnavailable(retry = null)
        rule.onNodeWithTag("wholesaler.alert.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("wholesaler.alert.retry").assertDoesNotExist()
        rule.onNodeWithTag("wholesaler.alert.ok").assertExists()
    }

    /**
     * Launch checklist 6.7: the editor at the largest text, in dark mode, on a small phone and all together: Cancel and
     * Save, the firm's fields, each contact's fields, why Save was refused for one, PRIMARY and Make primary, Add contact and
     * Delete Wholesaler, each drawn whole and reachable.
     */
    @Test fun theEditorStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var saves = 0
        rule.showUnderEachCondition(content = {
            WholesalerEditorContent(
                WholesalerEditorUi("w2", bolt, checked = bolt, refused = RefusedContact(bea, needed)),
                onCancel = {}, onSave = { saves++ }, onChange = {}, onContact = {}, onAddContact = {},
                onMakePrimary = {}, onRemoveContact = {}, onDelete = {}, onRetry = {},
            )
        }) { condition ->
            rule.onNodeWithTag("wholesalerEditor.cancel").assertUsable()
            rule.onNodeWithTag("wholesalerEditor.save").assertUsable().performClick()
            listOf("name", "trade", "address", "account").forEach { rule.onNodeWithTag("wholesalerEditor.$it").assertUsable() }
            listOf("C1", "C2").forEach { id ->
                rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.contact.$id"))
                listOf("name", "email", "mobile").forEach { rule.onNodeWithTag("wholesalerEditor.contact.$id.$it").assertUsable() }
            }
            rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.contact.C1.primary"))
            rule.textOf("wholesalerEditor.contact.C1.primary").assertTextNotCut()
            // Captured while it is on screen (scrolled to above): a node scrolled out of the list has no pixels.
            if (condition.dark) rule.textOf("wholesalerEditor.contact.C1.primary").assertStandsOutInDark()
            rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.contact.C2.refused"))
            rule.textOf("wholesalerEditor.contact.C2.refused").assertTextNotCut()
            rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag("wholesalerEditor.contact.C2.makePrimary"))
            rule.onNodeWithTag("wholesalerEditor.contact.C2.makePrimary").assertUsable()
            rule.textOf("wholesalerEditor.contact.C2.makePrimary").assertTextNotCut()
            listOf("wholesalerEditor.addContact", "wholesalerEditor.delete").forEach { tag ->
                rule.onNodeWithTag("wholesalerEditor.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.textOf(tag).assertTextNotCut()
            }
        }
        assertEquals(PhoneCondition.entries.size, saves)
    }
}
