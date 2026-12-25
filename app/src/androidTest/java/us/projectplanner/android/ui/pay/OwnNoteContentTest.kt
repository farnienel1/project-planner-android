package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NoteUi
import us.projectplanner.android.data.OwnEntriesRequest
import us.projectplanner.android.data.OwnEntryOutcome
import us.projectplanner.android.data.OwnNote
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.showUnderEachCondition

/** The "Note to manager" box on the person's own sheet (iOS `timesheets.textEditor`), with made-up states and no Firebase. */
@RunWith(AndroidJUnit4::class)
class OwnNoteContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val request = OwnEntriesRequest("sheet1", "sam", listOf("sam"), "2026-12-01", "2026-12-15", selfSigned = false, shown = null)
    private fun box() = rule.onNodeWithTag("pay.sheet.note.text")
    private fun none(tag: String) = assertEquals(tag, 0, rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size)

    /** Every letter is handed on, and the box follows another device's note only while this phone holds no text of its own. */
    @Test fun whatIsTypedIsHandedOnAndTheStoredNoteFollowed() {
        var stored by mutableStateOf("Old")
        var ui by mutableStateOf<NoteUi?>(null)
        val typed = mutableListOf<String>()
        val shown = mutableListOf<String>()
        rule.setContent {
            OwnNoteCard(OwnNote(request, stored, open = true), OwnNoteActions(ui, held = { ui?.text }, onShown = { shown += it.stored }, onTyped = { _, text -> typed += text; ui = NoteUi(text) }))
        }
        box().assertTextContains("Old")
        stored = "Changed on the web"
        rule.waitForIdle()
        box().assertTextContains("Changed on the web")
        assertEquals(listOf("Old", "Changed on the web"), shown)
        box().performTextReplacement("Late")
        box().performTextInput("!")
        assertEquals(setOf('L', 'a', 't', 'e', '!'), typed.last().toSet())
        rule.onNodeWithTag("pay.sheet.note.state", useUnmergedTree = true).assertTextEquals("Saving…")
        val mine = typed.last()
        stored = "Another"
        rule.waitForIdle()
        box().assertTextContains(mine)
        ui = NoteUi(mine, saved = true)
        rule.waitForIdle()
        none("pay.sheet.note.state")
        ui = null
        rule.waitForIdle()
        box().assertTextContains("Another")
    }

    /** TalkBack says the note after the box's label, as it stands while it is typed. */
    @Test fun theNoteIsSaidWithItsLabel() {
        rule.setContent { OwnNoteCard(OwnNote(request, "Late on Monday", open = true), OwnNoteActions(null)) }
        box().assertContentDescriptionEquals("Note to manager, Late on Monday")
        box().performTextReplacement("Late")
        box().assertContentDescriptionEquals("Note to manager, Late")
    }

    @Test fun whyItIsNotSavedAndWhatCanBeDoneIsSaid() {
        var ui by mutableStateOf(NoteUi("Mine", other = "Theirs"))
        val pressed = mutableListOf<String>()
        rule.setContent {
            OwnNoteCard(OwnNote(request, "Theirs", open = true), OwnNoteActions(ui, onRetry = { pressed += "retry" }, onKeepMine = { pressed += "mine" }, onDropMine = { pressed += "stored" }))
        }
        val state = rule.onNodeWithTag("pay.sheet.note.state", useUnmergedTree = true)
        state.assertTextEquals("This note was changed on another device: Theirs")
        rule.onNodeWithTag("pay.sheet.note.keepMine").performClick()
        rule.onNodeWithTag("pay.sheet.note.useOther").performClick()
        ui = NoteUi("Mine", problem = OwnEntryOutcome.Offline("Connect to the internet to change this"))
        rule.waitForIdle()
        state.assertTextEquals("Not saved yet. It is kept on this phone. When you are online, press Try again or open this timesheet again.")
        rule.onNodeWithTag("pay.sheet.note.retry").performClick()
        ui = NoteUi("Mine", problem = OwnEntryOutcome.RulesUnavailable)
        rule.waitForIdle()
        state.assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("pay.sheet.note.retry").performClick()
        ui = NoteUi("Mine", problem = OwnEntryOutcome.Refused("This timesheet has been exported."))
        rule.waitForIdle()
        state.assertTextEquals("This timesheet has been exported.")
        none("pay.sheet.note.retry")
        rule.onNodeWithTag("pay.sheet.note.useStored").performClick()
        assertEquals(listOf("mine", "stored", "retry", "retry", "stored"), pressed)
        assertEquals(true, OwnNoteActions(ui).unsaved)
        assertEquals("signing waits only for a note not saved", listOf(false, false), listOf(OwnNoteActions(), OwnNoteActions(NoteUi("Mine", saved = true))).map { it.unsaved })
    }

    @Test fun anExportedSheetShowsItsNoteAndTakesNone() {
        var stored by mutableStateOf("Old")
        var ui by mutableStateOf<NoteUi?>(NoteUi("Mine"))
        rule.setContent { OwnNoteCard(OwnNote(request, stored, open = false), OwnNoteActions(ui, onDropMine = { ui = null })) }
        box().assertIsNotEnabled().assertTextContains("Mine")
        rule.onNodeWithTag("pay.sheet.note.state", useUnmergedTree = true).assertTextEquals("This note was not saved, and this timesheet takes no changes now.")
        rule.onNodeWithTag("pay.sheet.note.useStored").performClick()
        box().assertIsNotEnabled().assertTextContains("Old")
        stored = ""
        rule.waitForIdle()
        none("pay.sheet.note")
    }

    @Test fun itStaysReadableAtTheLargestTextInDarkModeAndOnASmallPhone() = rule.showUnderEachCondition(content = {
        OwnNoteCard(OwnNote(request, "Old", open = true), OwnNoteActions(NoteUi("I was on site until six on Monday", other = "Theirs")))
    }) {
        for (tag in listOf("pay.sheet.note.state", "pay.sheet.note.keepMine", "pay.sheet.note.useOther")) rule.assertTextsNotCut(tag)
    }
}
