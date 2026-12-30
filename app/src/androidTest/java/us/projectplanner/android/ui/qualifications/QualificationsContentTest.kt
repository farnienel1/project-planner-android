package us.projectplanner.android.ui.qualifications

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FileReportForm
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.FileReportPeople
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.FileReports
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.QualificationChip
import us.projectplanner.android.data.QualificationDraftRow
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import java.io.File

@RunWith(AndroidJUnit4::class)
class QualificationsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val chips = listOf(QualificationChip("All", "All", 3), QualificationChip("Electrical", "Electrical", 1), QualificationChip("Other", "Other", 1))
    private val ecs = LibraryRowUi("Q1", "ECS Gold Card", "JIB · EL-ECS")

    private fun library(rows: List<LibraryRowUi> = listOf(ecs), total: Int = 3, filtered: Boolean = false) =
        PageState.Ready(LibraryUi(total, chips, "All", filtered, rows))

    @Test fun theLibraryShowsItsChipsAndRows() {
        val chosen = mutableListOf<String>()
        rule.setContent { QualificationLibraryContent(library(), "", onBack = {}, onSearch = {}, onChip = { chosen += it }) }
        rule.onNodeWithTag("qualifications.title").assertTextEquals("Qualifications")
        rule.onNodeWithTag("qualifications.count").assertTextEquals("3")
        rule.onNodeWithTag("qualifications.chip.Electrical").assertTextEquals("Electrical · 1")
        rule.onNodeWithText("ECS Gold Card").assertIsDisplayed()
        rule.onNodeWithText("JIB · EL-ECS").assertIsDisplayed()
        rule.onNodeWithTag("qualifications.chip.Electrical").performClick()
        assertEquals(listOf("Electrical"), chosen)
    }

    /** The colour alone showed which section is chosen; TalkBack now says "selected" on it too. */
    @Test fun theChosenSectionSaysItIsSelected() {
        rule.setContent { QualificationLibraryContent(library(), "", onBack = {}, onSearch = {}, onChip = {}) }
        rule.onNodeWithTag("qualifications.chip.All").assertIsSelected()
        rule.onNodeWithTag("qualifications.chip.Electrical").assertIsNotSelected()
    }

    @Test fun anEmptyLibrary() {
        rule.setContent { QualificationLibraryContent(library(rows = emptyList(), total = 0), "", onBack = {}, onSearch = {}, onChip = {}) }
        rule.onNodeWithText("No Qualifications Added Yet").assertIsDisplayed()
    }

    @Test fun noMatchForASearch() {
        rule.setContent { QualificationLibraryContent(library(rows = emptyList(), filtered = true), "zz", onBack = {}, onSearch = {}, onChip = {}) }
        rule.onNodeWithTag("qualifications.noMatch").assertTextEquals("No qualifications match that search.")
    }

    /** The iPhone's bar, count and two tabs are over the list: down a long one they are still there. */
    @Test fun addAndTheTabsStayInSightDownTheLibrary() {
        var adds = 0
        rule.setContent { QualificationLibraryContent(library(long, total = 30), "", {}, {}, {}, keeper, onAdd = { adds++ }) { QualificationsHubSwitch(true) {} } }
        reach("qualifications", "row.Q30").assertIsDisplayed()
        for (tag in listOf("count", "tab.organisation", "tab.mine")) rule.onNodeWithTag("qualifications.$tag").assertIsDisplayed()
        rule.onNodeWithTag("qualifications.add").assertIsDisplayed().performClick()
        assertEquals(1, adds)
    }

    /** With very large text the bar alone stays: the count and the tabs would leave next to nothing of the list. */
    @Test fun withVeryLargeTextTheBarAloneStaysOverTheLibrary() {
        rule.setContent { OnPhone(2f, dark = false, size = null) { QualificationLibraryContent(library(long, total = 30), "", {}, {}, {}, keeper) { QualificationsHubSwitch(true) {} } } }
        rule.onNodeWithTag("qualifications.count").assertIsDisplayed()
        reach("qualifications", "row.Q30").assertIsDisplayed()
        rule.onNodeWithTag("qualifications.count").assertDoesNotExist()
        rule.onNodeWithTag("qualifications.add").assertIsDisplayed()
        reach("qualifications", "tab.mine").assertIsDisplayed()
    }

    private val long = (1..30).map { LibraryRowUi("Q$it", "Qualification $it", "JIB") }

    // MARK: - Adding to and changing the library

    private val keeper = LibraryKeeperUi(allowed = true, enabled = true)

    @Test fun whoeverKeepsTheLibraryAddsAndTapsARowToEditIt() {
        var ui by mutableStateOf(library())
        val done = mutableListOf<String>()
        rule.setContent { QualificationLibraryContent(ui, "", onBack = {}, onSearch = {}, onChip = {}, keeper, onAdd = { done += "add" }, onEdit = { done += it.key }) }
        rule.onNodeWithTag("qualifications.add").assertTextEquals("Add").performClick()
        // iOS `chevron.right`: the row opens something, for whoever may change it.
        rule.onNodeWithTag("qualifications.row.Q1.chevron", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("qualifications.row.Q1").performClick()
        ui = library(rows = emptyList(), total = 0)
        rule.onNodeWithText("Add organisation qualification templates. Staff can then assign them on My Qualifications, with their own expiry dates and certificates.").assertIsDisplayed()
        rule.onNodeWithTag("qualifications.createNew").assertTextEquals("Create New Qualification").performClick()
        assertEquals(listOf("add", "Q1", "add"), done)
    }

    @Test fun nobodyElseCanChangeTheLibraryAndOfflineItIsOffWithTheReason() {
        var ui by mutableStateOf(library())
        var who by mutableStateOf(LibraryKeeperUi())
        rule.setContent { QualificationLibraryContent(ui, "", onBack = {}, onSearch = {}, onChip = {}, who) }
        rule.onNodeWithTag("qualifications.add").assertDoesNotExist()
        rule.onNodeWithTag("qualifications.row.Q1").assertHasNoClickAction()
        rule.onNodeWithTag("qualifications.row.Q1.chevron", useUnmergedTree = true).assertDoesNotExist()
        who = LibraryKeeperUi(allowed = true, enabled = false, message = "Connect to the internet to change this")
        rule.onNodeWithTag("qualifications.add").assertIsNotEnabled()
        rule.onNodeWithTag("qualifications.row.Q1").assertIsNotEnabled()
        rule.onNodeWithTag("qualifications.message").assertTextEquals("Connect to the internet to change this")
        ui = library(rows = emptyList(), total = 0)
        rule.onNodeWithTag("qualifications.createNew").assertIsNotEnabled()
        rule.onNodeWithTag("qualifications.message").assertTextEquals("Connect to the internet to change this")
        who = LibraryKeeperUi()
        rule.onNodeWithTag("qualifications.createNew").assertDoesNotExist()
    }

    private class EntryRecorder : LibraryEntryActions {
        val done = mutableListOf<String>()
        override fun type(name: String) { done += "type $name" }
        override fun save() { done += "save" }
        override fun cancel() { done += "cancel" }
        override fun askDelete() { done += "ask" }
        override fun cancelDelete() { done += "keep" }
        override fun delete() { done += "delete" }
    }

    @Test fun theAddFormSavesOnceTheNameMayBe() {
        val actions = EntryRecorder()
        var ui by mutableStateOf(LibraryEntryUi())
        rule.setContentWithoutKeyboard { LibraryEntryContent(ui, actions) }
        for (words in listOf("Add Qualification", "Qualification Details", "Qualification Name", "Expiration dates and certificates are set when someone assigns this qualification on My Qualifications.")) {
            rule.onNodeWithText(words).assertIsDisplayed()
        }
        rule.onNodeWithTag("qualificationEntry.delete").assertDoesNotExist()
        rule.onNodeWithTag("qualificationEntry.save").assertIsNotEnabled()
        rule.onNodeWithTag("qualificationEntry.name").performTextInput("IPAF")
        ui = LibraryEntryUi(name = "IPAF", canSave = true, message = "A qualification with this name already exists.")
        rule.onNodeWithTag("qualificationEntry.message").assertTextEquals("A qualification with this name already exists.")
        rule.onNodeWithTag("qualificationEntry.save").assertTextEquals("Save").performClick()
        ui = ui.copy(saving = true, message = null)
        rule.onNodeWithTag("qualificationEntry.save").assertTextEquals("Save").assertIsNotEnabled()
        // iOS's Cancel is never greyed out: a slow save does not hold the person in the form.
        rule.onNodeWithTag("qualificationEntry.cancel").performClick()
        assertEquals(listOf("type IPAF", "save", "cancel"), actions.done)
    }

    @Test fun theEditFormSaysWhatTheEntryIsAndDeletesAfterAQuestion() {
        val actions = EntryRecorder()
        var ui by mutableStateOf(LibraryEntryUi(entry = ecs.copy(detail = "Electrical · JIB · EL-ECS"), name = "ECS Gold Card"))
        rule.setContent { LibraryEntryContent(ui, actions) }
        rule.onNodeWithText("Edit Qualification").assertIsDisplayed()
        rule.onNodeWithTag("qualificationEntry.note").assertTextEquals("Electrical · JIB · EL-ECS")
        rule.onNodeWithTag("qualificationEntry.delete").performClick()
        ui = ui.copy(asking = true)
        rule.onNodeWithText("Delete “ECS Gold Card”?").assertIsDisplayed()
        rule.onNodeWithTag("qualifications.delete.cancel").performClick()
        rule.onNodeWithTag("qualifications.delete.confirm").performClick()
        ui = ui.copy(asking = false, saving = true)
        rule.onNodeWithTag("qualificationEntry.save").assertTextEquals("Saving…").assertIsNotEnabled()
        rule.onNodeWithTag("qualificationEntry.delete").assertIsNotEnabled()
        assertEquals(listOf("ask", "keep", "delete"), actions.done)
    }

    @Test fun theAddAndEditFormFitsEveryPhone() {
        var ui by mutableStateOf(LibraryEntryUi())
        val edit = LibraryEntryUi(entry = ecs.copy(detail = "Electrical · JIB · EL-ECS"), name = "ECS Gold Card, a long name", canSave = true, message = "Could not save qualifications. Please try again.")
        rule.showUnderEachCondition(content = { LibraryEntryContent(ui, EntryRecorder()) }) { _ ->
            ui = LibraryEntryUi()
            rule.waitForIdle()
            for (tag in listOf("name", "note")) reach("qualificationEntry", tag).assertUsable()
            ui = edit
            rule.waitForIdle()
            for (tag in listOf("name", "note", "delete", "deleteNote", "message")) reach("qualificationEntry", tag).assertUsable()
            // The bar stays over the page: there without going back up.
            for (tag in listOf("cancel", "save")) rule.onNodeWithTag("qualificationEntry.$tag").assertUsable()
        }
    }

    /** The iPhone's bar stays: at the end of the form Save is still there. */
    @Test fun saveStaysInSightDownTheEntryForm() {
        val actions = EntryRecorder()
        val ui = LibraryEntryUi(entry = ecs.copy(detail = "Electrical · JIB · EL-ECS"), name = "ECS Gold Card", canSave = true)
        rule.setContent { Box(Modifier.height(240.dp)) { LibraryEntryContent(ui, actions) } }
        reach("qualificationEntry", "deleteNote").assertIsDisplayed()
        rule.onNodeWithTag("qualificationEntry.cancel").assertIsDisplayed()
        rule.onNodeWithTag("qualificationEntry.save").assertIsDisplayed().performClick()
        assertEquals(listOf("save"), actions.done)
    }

    // MARK: - The form

    private class Recorder : QualificationsFormActions {
        val calls = mutableListOf<String>()
        override fun add() { calls += "add" }
        override fun remove(id: String) { calls += "remove $id" }
        override fun setExpires(id: String, on: Boolean) { calls += "expires $id $on" }
        override fun setExpiryDay(id: String, day: String) { calls += "day $id $day" }
        override fun upload(id: String) { calls += "upload $id" }
        override fun view(url: String) { calls += "view $url" }
        override fun removeCertificate(id: String) { calls += "removeCertificate $id" }
        override fun save() { calls += "save" }
        override fun cancel() { calls += "cancel" }
    }

    private val ipaf = QualificationDraftRow("Q2", "IPAF", null, "https://files.test/ipaf.pdf", null)
    private val gold = QualificationDraftRow("Q1", "ECS Gold Card", "2027-01-01", null, null)
    private val hint = "Photo (JPEG, PNG, HEIC or WebP) or PDF, up to 10 MB."
    /** The node, brought into view: its part of the list is composed first, then scrolled to. */
    private fun reach(page: String, tag: String) = rule.onNodeWithTag("$page.page").performScrollToNode(hasTestTag("$page.$tag"))
        .let { rule.onNodeWithTag("$page.$tag").performScrollTo() }

    private fun listed(form: QualificationsForm) = PageState.Ready(QualificationsFormUi.Listed(form))
    private fun form(vararg rows: QualificationDraftRow) = QualificationsForm(rows.toList(), hint = hint)

    @Test fun myQualificationsShowExpiryAndCertificateAndEveryPressIsHeard() {
        val actions = Recorder()
        rule.setContent { MyQualificationsContent(listed(form(gold, ipaf)), onBack = {}, actions = actions) }
        rule.onNodeWithTag("myQualifications.title").assertTextEquals("My Qualifications")
        // GroupTitle upper-cases its text.
        rule.onNodeWithText("MY QUALIFICATIONS").assertIsDisplayed()
        rule.onNodeWithTag("myQualifications.row.Q1.expiry").assertTextEquals("Expires 1 Jan 2027")
        rule.onNodeWithTag("myQualifications.row.Q1.certificate").assertTextEquals("No certificate uploaded")
        rule.onNodeWithTag("myQualifications.row.Q2.expiry").assertDoesNotExist()
        rule.onNodeWithTag("myQualifications.row.Q2.expires.no").assertIsSelected()
        rule.onNodeWithTag("myQualifications.row.Q2.certificate").assertTextEquals("Certificate uploaded")
        // Nothing to save yet: Save is there and greyed, as on the iPhone, and there is no Cancel.
        rule.onNodeWithTag("myQualifications.save").assertIsNotEnabled()
        rule.onNodeWithTag("myQualifications.cancel").assertDoesNotExist()
        for (tag in listOf("row.Q1.expires.no", "row.Q1.expires.yes", "row.Q1.upload", "row.Q2.expires.yes", "row.Q2.view", "row.Q2.removeCertificate", "row.Q2.remove", "add")) {
            reach("myQualifications", tag).performClick()
        }
        rule.onNodeWithTag("myQualifications.barAdd").performClick()
        assertEquals(
            listOf("expires Q1 false", "upload Q1", "expires Q2 true", "view https://files.test/ipaf.pdf", "removeCertificate Q2", "remove Q2", "add", "add"),
            actions.calls,
        )
    }

    /** The iPhone's bar stays, on your own list and on somebody else's: under the last one Save is still there. */
    @Test fun saveStaysInSightDownTheList() {
        val actions = Recorder()
        var mine by mutableStateOf(true)
        rule.setContent {
            Box(Modifier.height(400.dp)) { MyQualificationsContent(listed(form(gold, ipaf).copy(hasChanges = true)), onBack = {}, mine = mine, actions = actions) }
        }
        for (page in listOf("myQualifications", "personQualifications")) {
            mine = page == "myQualifications"
            rule.waitForIdle()
            reach(page, "add").assertIsDisplayed()
            rule.onNodeWithTag("$page.cancel").assertIsDisplayed()
            rule.onNodeWithTag("$page.save").assertIsDisplayed().performClick()
        }
        assertEquals(listOf("save", "save"), actions.calls)
    }

    /** [content] on a phone that says it is [height] dp tall; its page has 400 of them. */
    @Composable
    private fun PhoneOf(height: Int, content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalConfiguration provides Configuration(LocalConfiguration.current).apply { screenHeightDp = height }) { Box(Modifier.height(400.dp)) { content() } }

    /**
     * Save can be pressed from anywhere down the list, and what comes of it is said at the top. Failed before: nothing in sight changed.
     * On a phone under 600 dp tall the title goes with the page, and the bar alone stays.
     */
    @Test fun aRefusedOrWaitingSaveIsSaidInSight() {
        val changed = form(gold, ipaf).copy(hasChanges = true)
        var shown by mutableStateOf(changed)
        var mine by mutableStateOf(true)
        var height by mutableStateOf(800)
        // With "Last updated" over it too, whose row is always there (#1370).
        var stale by mutableStateOf(false)
        rule.setContent { key(mine, height, stale) { PhoneOf(height) { MyQualificationsContent(listed(shown).copy(offline = stale), onBack = {}, mine = mine) } } }
        for (old in listOf(false, true)) for (tall in listOf(800, 568)) for (page in listOf("myQualifications", "personQualifications")) {
            shown = changed
            stale = old
            height = tall
            mine = page == "myQualifications"
            rule.waitForIdle()
            reach(page, "add").assertIsDisplayed()
            shown = changed.copy(problem = "Not saved.")
            rule.onNodeWithTag("$page.problem").assertIsDisplayed()
            // Once: the page is the person's again, until another Save or picked file is refused, in the same words too.
            reach(page, "add").assertIsDisplayed()
            shown = shown.copy(refusals = 1)
            rule.onNodeWithTag("$page.problem").assertIsDisplayed()
            reach(page, "add").assertIsDisplayed()
            shown = changed.copy(saving = true)
            rule.waitForIdle()
            shown = changed.copy(saving = true, waiting = true)
            rule.onNodeWithTag("$page.waiting").assertIsDisplayed()
            rule.onNodeWithTag("$page.save").assertIsDisplayed()
        }
    }

    @Test fun aRefusalAlreadyShownMovesNothingWhenThePhoneIsTurned() {
        var height = 800
        val tester = StateRestorationTester(rule)
        tester.setContent { PhoneOf(height) { MyQualificationsContent(listed(form(gold, ipaf).copy(hasChanges = true, problem = "Not saved.")), onBack = {}) } }
        rule.onNodeWithTag("myQualifications.problem").assertIsDisplayed()
        reach("myQualifications", "add").assertIsDisplayed()
        height = 568
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("myQualifications.add").assertIsDisplayed()
    }

    @Test fun theDayIsPickedOnTheOrganisationsCalendar() {
        val actions = Recorder()
        rule.setContent { MyQualificationsContent(listed(form(gold)), onBack = {}, actions = actions) }
        rule.onNodeWithTag("myQualifications.row.Q1.expiry").performClick()
        rule.onNodeWithTag("myQualifications.row.Q1.day.ok").performClick()
        assertEquals(listOf("day Q1 2027-01-01"), actions.calls)
    }

    @Test fun unsavedChangesAreSavedPutBackOrAskedAboutOnTheWayOut() {
        val actions = Recorder()
        var left = 0
        val picked = gold.copy(pending = UploadSource(File("card.pdf"), "card.pdf", "application/pdf", photo = false))
        rule.setContent { MyQualificationsContent(listed(form(picked).copy(hasChanges = true)), onBack = { left++ }, actions = actions) }
        reach("myQualifications", "row.Q1.ready").assertTextEquals("Ready to upload: card.pdf")
        rule.onNodeWithText("Tap Save to store this certificate on your qualifications.").assertIsDisplayed()
        rule.onNodeWithTag("myQualifications.save").performClick()
        rule.onNodeWithTag("myQualifications.cancel").performClick()
        assertEquals(listOf("save", "cancel"), actions.calls)
        rule.pressBack()
        rule.onNodeWithTag("myQualifications.discard.keep").performClick()
        assertEquals(0, left)
        rule.pressBack()
        rule.onNodeWithTag("myQualifications.discard.confirm").performClick()
        assertEquals(1, left)
    }

    @Test fun whileItSavesAndOfflineNothingCanBePressed() {
        var shown by mutableStateOf(form(gold).copy(hasChanges = true, saving = true))
        rule.setContent { MyQualificationsContent(listed(shown), onBack = {}) }
        rule.onNodeWithText("Saving…").assertIsDisplayed()
        rule.onNodeWithTag("myQualifications.save").assertIsNotEnabled()
        for (tag in listOf("row.Q1.remove", "row.Q1.upload", "add")) reach("myQualifications", tag).assertIsNotEnabled()
        rule.onNodeWithTag("myQualifications.page").performScrollToIndex(0)
        // A slow server: said, and still nothing to press twice.
        shown = shown.copy(waiting = true)
        rule.onNodeWithText("Saving…").assertDoesNotExist()
        rule.onNodeWithTag("myQualifications.waiting").assertIsDisplayed()
        rule.onNodeWithTag("myQualifications.save").assertIsNotEnabled()
        shown = form(gold).copy(gate = ActionGate.Disabled("Connect to the internet to change this"), problem = "Upload failed for one of the certificates: This file is empty.")
        rule.onNodeWithTag("myQualifications.offline").assertTextEquals("Connect to the internet to change this")
        rule.onNodeWithTag("myQualifications.problem").assertTextEquals("Upload failed for one of the certificates: This file is empty.")
        for (tag in listOf("row.Q1.remove", "row.Q1.upload", "add")) reach("myQualifications", tag).assertIsNotEnabled()
        rule.onNodeWithTag("myQualifications.page").performScrollToIndex(0)
        shown = form(gold).copy(gate = ActionGate.RulesUnavailable)
        rule.onNodeWithTag("myQualifications.gate").assertTextEquals("Couldn't load the rules — try again")
    }

    /** A certificate picked from a cloud drive takes a while to copy: Save pressed meanwhile went without it. */
    @Test fun aCertificateStillBeingCopiedIsSaidAndSaveWaitsForIt() {
        var shown by mutableStateOf(form(gold, ipaf).copy(hasChanges = true, preparing = setOf("Q1")))
        val actions = Recorder()
        rule.setContent { MyQualificationsContent(listed(shown), onBack = {}, actions = actions) }
        rule.onNodeWithTag("myQualifications.save").assertIsNotEnabled()
        rule.onNodeWithTag("myQualifications.reading").assertDoesNotExist()
        reach("myQualifications", "row.Q1.preparing").assertIsDisplayed()
        rule.onNodeWithTag("myQualifications.row.Q2.preparing").assertDoesNotExist()
        // One that never comes: another file, or none.
        reach("myQualifications", "row.Q1.upload").performClick()
        reach("myQualifications", "row.Q1.removeCertificate").performClick()
        assertEquals(listOf("upload Q1", "removeCertificate Q1"), actions.calls)
        // "Filter list" leaves its row out: said above the list, or nothing would tell why Save is grey.
        shown = shown.copy(rows = listOf(ipaf), filter = "ip")
        reach("myQualifications", "reading").assertTextEquals("Reading the file…")
        shown = shown.copy(rows = listOf(gold, ipaf), filter = "", preparing = emptySet())
        rule.onNodeWithTag("myQualifications.row.Q1.preparing").assertDoesNotExist()
        rule.onNodeWithTag("myQualifications.row.Q1.removeCertificate").assertDoesNotExist()
        rule.onNodeWithTag("myQualifications.reading").assertDoesNotExist()
        rule.onNodeWithTag("myQualifications.save").assertIsEnabled()
    }

    @Test fun fromEditUserItIsThePersonsAndCancelLeaves() {
        var left = 0
        rule.setContent { MyQualificationsContent(listed(form()), onBack = { left++ }, mine = false) }
        rule.onNodeWithText("CURRENT QUALIFICATIONS").assertIsDisplayed()
        rule.onNodeWithTag("personQualifications.empty").assertTextEquals("No qualifications assigned yet.")
        rule.onNodeWithTag("personQualifications.save").assertIsNotEnabled()
        rule.onNodeWithTag("personQualifications.cancel").performClick()
        assertEquals(1, left)
    }

    @Test fun aCompanyWithNoTemplatesSaysWhoAddsThem() {
        rule.setContent { MyQualificationsContent(listed(form().copy(libraryEmpty = true)), onBack = {}, mine = false) }
        rule.onNodeWithTag("personQualifications.empty").assertTextEquals("No qualifications available yet. Ask someone who can manage qualifications to add organisation templates first.")
    }

    @Test fun noQualificationsYet() {
        var shown by mutableStateOf(form())
        rule.setContent { MyQualificationsContent(listed(shown), onBack = {}) }
        rule.onNodeWithTag("myQualifications.empty").assertTextEquals("You have not added any qualifications yet. Tap Add qualifications to pick from your organisation list, then set expiry dates and certificates below.")
        shown = form().copy(libraryEmpty = true)
        rule.onNodeWithTag("myQualifications.empty").assertTextEquals("No qualifications have been set up for your organisation yet. Ask a manager or admin to add qualification templates.")
    }

    /** iOS "Filter list": the button in the bar, one search field, Done; and what the list says when nothing matches. */
    @Test fun theListIsFilteredFromTheBar() {
        val typed = mutableListOf<String>()
        var shown by mutableStateOf(form(gold))
        rule.setContentWithoutKeyboard {
            MyQualificationsContent(listed(shown), onBack = {}, filter = shown.filter, actions = object : QualificationsFormActions {
                override fun filter(text: String) { typed += text; shown = form().copy(filter = text) }
            })
        }
        rule.onNodeWithTag("myQualifications.filter").performClick()
        rule.onNodeWithText("Filter list").assertIsDisplayed()
        rule.onNodeWithTag("myQualifications.filterSheet.search").performTextInput("zz")
        rule.onNodeWithTag("myQualifications.filterSheet.done").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("myQualifications.filterSheet.done").assertDoesNotExist()
        assertEquals(listOf("zz"), typed)
        rule.onNodeWithTag("myQualifications.empty").assertTextEquals("No qualifications match this filter.")
    }

    /** The page as `EditorScreen` keeps its filter: [applied] is what the form's rows are narrowed by. */
    @Composable
    private fun FilteredPage(applied: (String) -> Unit) {
        var filter by rememberListFilter(applied)
        val actions = object : QualificationsFormActions { override fun filter(text: String) { filter = text } }
        MyQualificationsContent(listed(form(gold)), onBack = {}, actions = actions, filter = filter)
    }

    private fun typeFilter(text: String) {
        rule.onNodeWithTag("myQualifications.filter").performClick()
        rule.onNodeWithTag("myQualifications.filterSheet.search").performTextInput(text)
        rule.onNodeWithTag("myQualifications.filterSheet.done").performClick()
        rule.waitForIdle()
    }

    /** iOS `@State`: left with the phone's Back, the page opens unfiltered next time. */
    @Test fun thePhonesBackEndsTheFilter() {
        var applied = ""
        rule.setContentWithoutKeyboard {
            PageHost(
                selectTab = {},
                tabs = {
                    val nav = LocalNavigator.current
                    TextButton(onClick = { nav.open(Routes.MY_QUALIFICATIONS) }, modifier = Modifier.testTag("open")) { Text("Open") }
                },
                page = { FilteredPage { applied = it } },
            )
        }
        rule.onNodeWithTag("open").performClick()
        typeFilter("gold")
        assertEquals("gold", applied)
        rule.pressBack()
        rule.onNodeWithTag("open").assertIsDisplayed()
        assertEquals("", applied)
        rule.onNodeWithTag("open").performClick()
        rule.waitForIdle()
        assertEquals("", applied)
        rule.onNodeWithTag("myQualifications.filter").performClick()
        // With nothing typed the field shows its hint.
        rule.onNodeWithText("gold").assertDoesNotExist()
    }

    @Test fun aRotationKeepsTheFilter() {
        var applied = ""
        val restore = StateRestorationTester(rule)
        restore.setContentWithoutKeyboard { FilteredPage { applied = it } }
        typeFilter("gold")
        restore.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("gold", applied)
    }

    /** Whoever keeps the library is told where to fill it, on the form and in the picker, not whom to ask (iOS's words). */
    /** Known issue #1678: qualifications nobody had read were "You have not added any". What is added here still shows. */
    @Test fun theirQualificationsThatWereNotReadAreNotNone() {
        rule.setContent { WithSignal(online = false) { MyQualificationsContent(listed(form().copy(unread = NotRead.WAITING)), onBack = {}) } }
        rule.onNodeWithTag("myQualifications.notRead").assertExists()
        rule.onNodeWithTag("myQualifications.empty").assertDoesNotExist()
    }

    @Test fun aKeeperWithAnEmptyLibraryIsToldWhereToFillIt() {
        val words = "No qualification templates yet. Tap Add qualifications, then Add, to create one for the organisation."
        var mine by mutableStateOf(true)
        var added = 0
        var picker by mutableStateOf(false)
        rule.setContent {
            if (picker) QualificationPickerContent(QualificationPickerUi(library(rows = emptyList(), total = 0), emptySet(), "", keeper), {}, {}, {}, {}, onAdd = { added++ })
            else MyQualificationsContent(listed(form().copy(libraryEmpty = true, keepsLibrary = true)), onBack = {}, mine = mine)
        }
        rule.onNodeWithTag("myQualifications.empty").assertTextEquals(words)
        mine = false
        rule.onNodeWithTag("personQualifications.empty").assertTextEquals(words)
        picker = true
        rule.onNodeWithTag("qualificationPicker.empty").assertTextEquals("No qualification templates yet. Tap Add to create one for the organisation.")
        rule.onNodeWithTag("qualificationPicker.add").performClick()
        assertEquals(1, added)
    }

    /** iOS `AssignQualificationsPickerView`: "Add" beside "Done" for whoever keeps the library, off with the reason while it cannot be done. */
    @Test fun thePickerHasAddForWhoeverKeepsTheLibrary() {
        val done = mutableListOf<String>()
        var ui by mutableStateOf(QualificationPickerUi(library(), emptySet(), "", keeper))
        rule.setContent { QualificationPickerContent(ui, {}, {}, { done += it }, { done += "done" }, onAdd = { done += "add" }) }
        rule.onNodeWithTag("qualificationPicker.add").assertTextEquals("Add").performClick()
        rule.onNodeWithTag("qualificationPicker.row.Q1").performClick()
        rule.onNodeWithTag("qualificationPicker.done").performClick()
        assertEquals(listOf("add", "Q1", "done"), done)
        ui = ui.copy(keeper = LibraryKeeperUi(allowed = true, message = "Connect to the internet to change this"))
        rule.onNodeWithTag("qualificationPicker.add").assertIsNotEnabled()
        rule.onNodeWithTag("qualificationPicker.message").assertTextEquals("Connect to the internet to change this")
        ui = ui.copy(library = PageState.Loading, keeper = keeper)
        rule.onNodeWithTag("qualificationPicker.add").assertIsNotEnabled()
        ui = QualificationPickerUi(library(rows = emptyList(), total = 0), emptySet(), "")
        rule.onNodeWithTag("qualificationPicker.add").assertDoesNotExist()
        rule.onNodeWithTag("qualificationPicker.empty").assertTextEquals("No qualification templates yet. Ask someone who can manage qualifications to add them.")
    }

    /** The iPhone's bar stays: down a long library Done is still there. */
    @Test fun doneStaysInSightDownThePicker() {
        var done = 0
        rule.setContent { Box(Modifier.height(400.dp)) { QualificationPickerContent(QualificationPickerUi(library(long, total = 30), emptySet(), "", keeper), {}, {}, {}, { done++ }) } }
        reach("qualificationPicker", "row.Q30").assertIsDisplayed()
        rule.onNodeWithTag("qualificationPicker.add").assertIsDisplayed()
        rule.onNodeWithTag("qualificationPicker.done").assertIsDisplayed().performClick()
        assertEquals(1, done)
    }

    @Test fun thePickerFitsEveryPhone() {
        val ui = QualificationPickerUi(library(), setOf("Q1"), "", LibraryKeeperUi(allowed = true, enabled = true, message = "Connect to the internet to change this"))
        rule.showUnderEachCondition(content = { QualificationPickerContent(ui, {}, {}, {}, {}) }) { _ ->
            for (tag in listOf("message", "hint", "row.Q1")) reach("qualificationPicker", tag).assertUsable()
            for (tag in listOf("done", "add")) rule.onNodeWithTag("qualificationPicker.$tag").assertUsable()
        }
    }

    /** A certificate can be reported from a long press: somebody else's, and since 1.187.0 your own on My Qualifications. */
    @Test fun aCertificateCanBeReportedYourOwnToo() {
        val reported = mutableListOf<FileReportTarget>()
        var owner by mutableStateOf("u2")
        val actions = object : QualificationsFormActions { override fun report(file: FileReportTarget) { reported += file } }
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides Reports) {
                MyQualificationsContent(listed(form(ipaf).copy(operativeId = "op1", certificatePeople = FileReportPeople("u1", ownerUserId = owner))), onBack = {}, mine = owner == "u1", actions = actions)
            }
        }
        reach("personQualifications", "row.Q2.view").performTouchInput { longClick() }
        rule.onNodeWithTag("personQualifications.row.Q2.view.report").performClick()
        assertEquals(listOf(FileReportTarget("qualification_certificate", "op1", "https://files.test/ipaf.pdf")), reported)
        owner = "u1"
        rule.waitForIdle()
        reach("myQualifications", "row.Q2.view").performTouchInput { longClick() }
        rule.onNodeWithTag("myQualifications.row.Q2.view.report").performClick()
        assertEquals(2, reported.size)
        assertEquals(FileReportTarget("qualification_certificate", "op1", "https://files.test/ipaf.pdf"), reported.last())
    }

    /** A certificate picked but not stored yet has nothing to look at or to report (`fileReportAllowed` `uploading`). */
    @Test fun aCertificateStillOnThePhoneHasNoReport() {
        val picked = ipaf.copy(pending = UploadSource(File("card.pdf"), "card.pdf", "application/pdf", photo = false))
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides Reports) {
                MyQualificationsContent(listed(form(picked).copy(certificatePeople = FileReportPeople("u1", ownerUserId = "u1"))), onBack = {})
            }
        }
        reach("myQualifications", "row.Q2.ready").performTouchInput { longClick() }
        rule.onNodeWithTag("myQualifications.row.Q2.view").assertDoesNotExist()
        rule.onNodeWithText("Report a problem with this file").assertDoesNotExist()
    }

    /** The rulebook decides, not which page it is: without its leave the long press offers nothing. */
    @Test fun aCertificateWhoseOwnerIsNotKnownHasNoReport() {
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides Reports) {
                MyQualificationsContent(listed(form(ipaf).copy(certificatePeople = FileReportPeople("u1", ownerUserId = null))), onBack = {}, mine = false)
            }
        }
        reach("personQualifications", "row.Q2.view").performTouchInput { longClick() }
        rule.onNodeWithText("Report a problem with this file").assertDoesNotExist()
    }

    private object Reports : FileReports {
        override val online = MutableStateFlow(true)
        override suspend fun linkLabel(target: FileReportTarget, people: FileReportPeople?) =
            "Report a problem with this file".takeIf { people?.ownerUserId != null }
        override suspend fun form(): FileReportForm? = null
        override suspend fun sendGate(online: Boolean): ActionGate = ActionGate.Enabled
        override suspend fun send(organizationId: String, uid: String, target: FileReportTarget, reason: String, details: String): FileReportOutcome = FileReportOutcome.Sent
    }

    /** iOS's two tabs under the title, for whoever keeps the library. */
    @Test fun theOrganisationsListAndYourOwnAreTwoTabs() {
        var organisation by mutableStateOf(true)
        val switcher: @Composable () -> Unit = { QualificationsHubSwitch(organisation) { organisation = it } }
        rule.setContent {
            if (organisation) QualificationLibraryContent(library(), "", {}, {}, {}, switcher = switcher)
            else MyQualificationsContent(listed(form(gold)), onBack = {}, switcher = switcher)
        }
        rule.onNodeWithText("Organisation Qualifications").assertIsDisplayed()
        rule.onNodeWithTag("qualifications.tab.organisation").assertIsSelected()
        rule.onNodeWithTag("qualifications.tab.mine").performClick()
        rule.onNodeWithTag("myQualifications.title").assertTextEquals("My Qualifications")
        rule.onNodeWithTag("qualifications.tab.mine").assertIsSelected()
        rule.onNodeWithTag("qualifications.tab.organisation").performClick()
        rule.onNodeWithTag("qualifications.count").assertTextEquals("3")
    }

    @Test fun aProfileThatIsNotLinked() {
        val words = "No operative record matches this email. Ask an admin to check the account email matches the operative profile."
        var mine by mutableStateOf(true)
        var state by mutableStateOf(QualificationsFormUi.NotLinked(words))
        rule.setContent { MyQualificationsContent(PageState.Ready(state), onBack = {}, mine = mine) }
        for (own in listOf(true, false)) {
            mine = own
            rule.onNodeWithText("Profile not linked").assertIsDisplayed()
            rule.onNodeWithText(words).assertIsDisplayed()
        }
        // Not known yet: the reason alone.
        state = QualificationsFormUi.NotLinked("The Operatives list is still loading. Wait a moment, then save again.", loading = true)
        rule.onNodeWithTag("personQualifications.listLoading").assertTextEquals(state.message)
        rule.onNodeWithText("Profile not linked").assertDoesNotExist()
    }

    /** Somebody with no row yet: an empty form that can be added to and saved, like anybody's. */
    @Test fun somebodyWithNoRowYetIsAddedToAndSaved() {
        val actions = Recorder()
        var shown by mutableStateOf(form().copy(operativeId = "u-cal"))
        rule.setContent { MyQualificationsContent(listed(shown), onBack = {}, mine = false, actions = actions) }
        rule.onNodeWithTag("personQualifications.empty").assertTextEquals("No qualifications assigned yet.")
        reach("personQualifications", "add").performClick()
        shown = form(gold).copy(operativeId = "u-cal", hasChanges = true)
        reach("personQualifications", "row.Q1.expiry").assertTextEquals("Expires 1 Jan 2027")
        rule.onNodeWithTag("personQualifications.save").performClick()
        assertEquals(listOf("add", "save"), actions.calls)
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { MyQualificationsContent(PageState.RulesUnavailable, onBack = {}) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    // MARK: - The picker

    @Test fun thePickerAddsAndTakesBackThenDone() {
        val calls = mutableListOf<String>()
        var ui by mutableStateOf(QualificationPickerUi(library(), emptySet(), ""))
        // The box keeps what is typed, as the page's own model does: left empty, the phone's keyboard clears it again.
        val search = { text: String -> calls += "search $text"; ui = ui.copy(query = text) }
        rule.setContentWithoutKeyboard { QualificationPickerContent(ui, onSearch = search, onChip = { calls += "chip $it" }, onToggle = { calls += "toggle $it" }, onDone = { calls += "done" }) }
        rule.onNodeWithTag("qualificationPicker.row.Q1").assertIsNotSelected().performClick()
        ui = ui.copy(picked = setOf("Q1"))
        rule.onNodeWithTag("qualificationPicker.row.Q1").assertIsSelected()
        rule.onNodeWithTag("qualificationPicker.chip.Electrical").performClick()
        rule.onNodeWithTag("qualificationPicker.search").performTextInput("gold")
        rule.onNodeWithTag("qualificationPicker.done").performClick()
        assertEquals(listOf("toggle Q1", "chip Electrical", "search gold", "done"), calls)
        ui = QualificationPickerUi(library(rows = emptyList()), emptySet(), "")
        rule.onNodeWithTag("qualificationPicker.empty").assertTextEquals("Every organisation qualification is already on this profile.")
        ui = QualificationPickerUi(library(rows = emptyList(), total = 0), emptySet(), "")
        rule.onNodeWithTag("qualificationPicker.empty").assertTextEquals("No qualification templates yet. Ask someone who can manage qualifications to add them.")
    }

    // MARK: - Every phone

    @Test fun theFormFitsEveryPhone() {
        var mine by mutableStateOf(false)
        rule.showUnderEachCondition(content = {
            MyQualificationsContent(listed(form(gold, ipaf).copy(hasChanges = true, problem = "Could not save qualifications. Please try again.")), onBack = {}, mine = mine)
        }) { _ ->
            for ((page, bar) in listOf("personQualifications" to listOf("save", "cancel", "filter"), "myQualifications" to listOf("back", "save", "cancel", "barAdd", "filter"))) {
                mine = page == "myQualifications"
                rule.waitForIdle()
                for (tag in listOf("problem", "row.Q1.expires.yes", "row.Q1.expiry", "row.Q1.upload", "row.Q2.view", "row.Q2.removeCertificate", "add")) reach(page, tag).assertUsable()
                // The bar stays over the page: there without going back up.
                for (tag in bar) rule.onNodeWithTag("$page.$tag").assertUsable()
            }
        }
    }

    /** Not saved once its form had closed: the alert names the entry. */
    @Test fun anEntryNotSavedLateIsNamed() {
        var closed = 0
        rule.setContent { LibraryEntryNotSaved(LibraryEntryProblem("IPAF", "A qualification with this name already exists.", "Change not saved")) { closed++ } }
        rule.onNodeWithText("Change not saved: IPAF").assertIsDisplayed()
        rule.onNodeWithTag("qualificationEntry.notSaved").assertTextEquals("A qualification with this name already exists.")
        rule.onNodeWithTag("qualificationEntry.notSaved.ok").performClick()
        assertEquals(1, closed)
    }

    /** Without the rulebook's title the alert is headed by the rules line alone, with nothing after it. */
    @Test fun anEntryNotSavedLateWithoutATitleSaysTheRulesLineAlone() {
        rule.setContent { LibraryEntryNotSaved(LibraryEntryProblem("", "In use", "Couldn't load the rules — try again")) {} }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("qualificationEntry.notSaved").assertTextEquals("In use")
    }

    /** iOS `QualificationLibraryBrowser`: the search, the chips, the hint, then the rows. */
    @Test fun thePickersHintIsUnderTheChips() {
        rule.setContent { QualificationPickerContent(QualificationPickerUi(library(), emptySet(), ""), {}, {}, {}, {}) }
        val tops = listOf("search", "chip.Electrical", "hint", "row.Q1").map { rule.onNodeWithTag("qualificationPicker.$it").getUnclippedBoundsInRoot().top }
        assertEquals("in this order", tops.sorted(), tops)
    }

    @Test fun theFilterSheetFitsEveryPhone() = rule.showUnderEachCondition(content = { QualificationsFilterContent("gold", "filter", {}, {}) }) { _ ->
        for (tag in listOf("filter.done", "filter.search")) rule.onNodeWithTag(tag).assertUsable()
    }

    @Test fun thePickerAndTheLibraryFitEveryPhone() {
        var picker by mutableStateOf(true)
        rule.showUnderEachCondition(content = {
            if (picker) QualificationPickerContent(QualificationPickerUi(library(), setOf("Q1"), ""), {}, {}, {}, {})
            else QualificationLibraryContent(library(), "", {}, {}, {}, keeper) { QualificationsHubSwitch(true) {} }
        }) { _ ->
            picker = true
            rule.waitForIdle()
            for (tag in listOf("hint", "search", "row.Q1")) reach("qualificationPicker", tag).assertUsable()
            rule.onNodeWithTag("qualificationPicker.done").assertUsable()
            picker = false
            rule.waitForIdle()
            // The page opens at its top: the tabs are there, over the list or first in it.
            for (tag in listOf("tab.organisation", "tab.mine")) rule.onNodeWithTag("qualifications.$tag").assertUsable()
            reach("qualifications", "row.Q1").assertUsable()
            rule.onNodeWithTag("qualifications.add").assertUsable()
        }
    }

    /** Known issue #1227: the library this phone had never read was "No Qualifications Added Yet". */
    @Test fun aLibraryThatWasNotReadIsNotAnEmptyOne() {
        rule.setContent {
            WithSignal(online = false) { QualificationLibraryContent(library(rows = emptyList(), total = 0).copy(unread = NotRead.WAITING), "", onBack = {}, onSearch = {}, onChip = {}) }
        }
        rule.onNodeWithTag("qualifications.notRead").assertIsDisplayed()
        rule.onNodeWithTag("qualifications.count").assertTextEquals("–")
        rule.onNodeWithTag("qualifications.empty").assertDoesNotExist()
    }
}
