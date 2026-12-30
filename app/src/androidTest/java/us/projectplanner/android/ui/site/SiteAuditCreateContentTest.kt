package us.projectplanner.android.ui.site

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextContains
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertUsable
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.ui.unit.dp
import org.junit.Before
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.assertLiftedTile
import us.projectplanner.android.ui.components.PPNavyBackdropKey
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.data.PERSONAL_AUDIT
import us.projectplanner.android.data.SiteAuditDraft
import us.projectplanner.android.data.SiteAuditDraftItem
import us.projectplanner.android.data.SiteAuditDraftJob
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.data.SiteAuditJobChoice
import us.projectplanner.android.data.SiteAuditSendState
import us.projectplanner.android.data.SiteAuditView
import us.projectplanner.android.data.SiteAuditsPage
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.rulebook.SiteAuditFieldCounter
import us.projectplanner.android.rulebook.SiteAuditListStats
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.showUnderEachCondition

/** A new site audit's pages (parity A53; iOS `SiteAuditCreateFlowView`): what the owner taps, step by step. */
@RunWith(AndroidJUnit4::class)
class SiteAuditCreateContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val job = SiteAuditDraftJob("p1", "projects", "J-1", "High Street")
    private val item = SiteAuditDraftItem("i1", "i1.photo", "door.jpg", takenAtMs = 1_796_000_000_000, place = 0, title = "Door", comments = "Sticks", assignee = "Pat Paye")
    private val draft = SiteAuditDraft("a1", "General", "2026-12-24", "Pat Paye", job = job)
    private val base = SiteAuditCreateUi(
        draft = draft,
        types = listOf("Pre-Start", "General", "Variations", "Snags"),
        labels = mapOf("customTitle" to "Title (optional)", "title" to "Title", "comments" to "Comments", "assignee" to "Assignee", "location" to "Location", "annotations" to "Annotations"),
        dateText = "24 Dec 2026",
        counters = mapOf("customTitle" to SiteAuditFieldCounter("0 / 200", over = false, blocksSave = false)),
        mayHide = true,
    )
    private val stored = item.copy(photo = "", fileName = "", imageUrl = "https://files.test/door.jpg")

    /** A saved audit being changed. */
    private val changing = base.copy(draft = draft.copy(id = "FORM", items = listOf(stored)), opened = draft.copy(items = listOf(stored)), changing = true, jobLocked = true, savedPhotos = mapOf(stored.imageUrl!! to null))

    /** Records what was asked, and applies the changes so the page moves as in the app. */
    private inner class Recorder(first: SiteAuditCreateUi) : SiteAuditCreateActions {
        var ui by mutableStateOf(first)
        val asked = mutableListOf<String>()
        override fun next() { asked += "next" }
        override fun back(): Boolean { asked += "back"; return true }
        override fun edit(change: (SiteAuditDraft) -> SiteAuditDraft) { ui = ui.copy(draft = ui.draft?.let(change)) }
        override fun newItem() { asked += "new" }
        override fun openItem(id: String) { asked += "open $id" }
        override fun editItem(change: (SiteAuditDraftItem) -> SiteAuditDraftItem) { ui = ui.copy(item = ui.item?.let(change)) }
        override fun saveItem() { asked += "save" }
        override fun closeItem() { asked += "close" }
        override fun removeItem(id: String) { asked += "remove $id" }
        override fun stopPhoto() { asked += "stop photo" }
        override fun openWithoutPhotos() { asked += "open without photos" }
        override fun submit() { asked += "submit" }
        override fun photo(item: SiteAuditDraftItem): File? = null
    }

    private val jobs = PageState.Ready(
        SiteAuditJobChoice(
            allowed = true,
            jobs = listOf(SiteAuditJob("p1", "projects", "J-1", "High Street"), SiteAuditJob("p2", "projects", "J-2", "Low Road")),
            tabs = mapOf("active" to setOf("p1"), "upcoming" to emptySet(), "completed" to setOf("p2")),
            reportJobs = mapOf("p1" to JsonObject(mapOf("clientName" to JsonPrimitive("RED Construction")))),
        ),
    )

    private fun show(ui: SiteAuditCreateUi, sending: SiteAuditSendState? = null, send: SiteAuditSendActions = SiteAuditSendActions(), pickers: SiteAuditPickers = SiteAuditPickers(), report: SiteAuditReportUi = SiteAuditReportUi(), initials: String = ""): Recorder {
        val r = Recorder(ui)
        rule.setContentWithoutKeyboard {
            SiteAuditCreateContent(r.ui, r, onClose = { r.asked += "closed" }, projects = jobs, smallWorks = PageState.Ready(SiteAuditJobChoice(allowed = true)), pickers = pickers, sending = sending, send = send, report = report, initials = initials)
        }
        return r
    }

    private fun scroll(page: String, tag: String) = rule.onNodeWithTag("$page.page").performScrollToNode(hasTestTag(tag))

    /** A photo Multi-add left out is said on the items page, never in the editor as that item's own. */
    @Test fun aPhotoLeftOutIsSaidOnTheItemsPageOnly() {
        val item = SiteAuditDraftItem("I1", "p.photo", "camera.jpg", takenAtMs = 0, place = 0, title = "Door")
        val r = show(base.copy(step = SiteAuditStep.Items, draft = base.draft!!.copy(items = listOf(item)), addError = "This file is too large."))
        scroll("siteAuditItems", "siteAuditCreate.photoError")
        rule.onNodeWithText("This file is too large.").assertIsDisplayed()
        r.ui = r.ui.copy(item = item)
        rule.waitForIdle()
        rule.onNodeWithText("This file is too large.").assertDoesNotExist()
    }

    @Test fun detailsChooseATypeAndTheJobIsLocked() {
        val r = show(base.copy(jobLocked = true))
        rule.onNodeWithText("New audit").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditCreate.type.General").assertIsSelected()
        rule.onNodeWithTag("siteAuditCreate.type.Snags").performClick()
        assertEquals("Snags", r.ui.draft!!.type)
        scroll("siteAuditCreate", "siteAuditCreate.customTitle")
        rule.onNodeWithTag("siteAuditCreate.customTitle").performTextInput("Plant room")
        assertEquals("Plant room", r.ui.draft!!.customTitle)
        scroll("siteAuditCreate", "siteAuditCreate.author")
        rule.onNodeWithTag("siteAuditCreate.author").performTextReplacement("Sam Site")
        assertEquals("Sam Site", r.ui.draft!!.authorName)
        rule.onNodeWithText("J-1", substring = true).assertExists()
        rule.onNodeWithTag("siteAuditCreate.next").assertIsEnabled().performClick()
        assertEquals(listOf("next"), r.asked)
    }

    @Test fun aJobIsPickedFromTheActiveOnesFirst() {
        val r = show(base.copy(draft = draft.copy(job = null)))
        rule.onNodeWithTag("siteAuditCreate.next").assertIsNotEnabled()
        scroll("siteAuditCreate", "siteAuditCreate.job")
        rule.onNodeWithText("Select Project/Small Works").assertExists()
        rule.onNodeWithTag("siteAuditCreate.job").performClick()
        rule.onNodeWithTag("siteAuditJob.tab.active").assertIsSelected()
        rule.onNodeWithTag("siteAuditJob.row.p1").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditJob.row.p2").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditJob.tab.all").performClick()
        rule.onNodeWithTag("siteAuditJob.row.p2").performClick()
        assertEquals("p2", r.ui.draft!!.job!!.id)
        rule.onNodeWithTag("siteAuditCreate.next").assertIsEnabled()
    }

    /** iOS presents the jobs over the details, which stay where they were scrolled to; the list has the filter chosen last (`selectedProjectFilter`). */
    @Test fun theDetailsComeBackWhereTheyWereAfterTheJobs() {
        val r = Recorder(base.copy(draft = draft.copy(job = null)))
        rule.setContent { Box(Modifier.height(300.dp)) { SiteAuditCreateContent(r.ui, r, onClose = {}, projects = jobs) } }
        scroll("siteAuditCreate", "siteAuditCreate.job")
        rule.onNodeWithTag("siteAuditCreate.job").performClick()
        rule.onNodeWithTag("siteAuditCreate.page").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditJob.tab.all").performClick()
        rule.onNodeWithTag("siteAuditJob.back").performClick()
        rule.onNodeWithTag("siteAuditCreate.job").assertIsDisplayed().performClick()
        rule.onNodeWithTag("siteAuditJob.tab.all").assertIsSelected()
    }

    /** iOS presents an item over the items, which stay where they were scrolled to. */
    @Test fun theItemsComeBackWhereTheyWereAfterAnItem() {
        val items = List(40) { item.copy(id = "i$it", title = "Door $it", place = it) }
        val r = show(base.copy(step = SiteAuditStep.Items, draft = draft.copy(items = items)))
        scroll("siteAuditItems", "siteAuditItems.row.i30")
        rule.runOnIdle { r.ui = r.ui.copy(item = items[30]) }
        rule.onNodeWithTag("siteAuditItems.page").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditItem.save").assertExists()
        rule.runOnIdle { r.ui = r.ui.copy(item = null) }
        rule.onNodeWithTag("siteAuditItems.row.i30").assertIsDisplayed()
    }

    @Test fun anEmptyListOfJobsSaysSo() {
        show(base.copy(draft = draft.copy(job = null)))
        scroll("siteAuditCreate", "siteAuditCreate.job")
        rule.onNodeWithTag("siteAuditCreate.job").performClick()
        rule.onNodeWithTag("siteAuditJob.smallWorks").performClick()
        rule.onNodeWithTag("siteAuditJob.empty").assertIsDisplayed()
    }

    @Test fun itemsAreAddedOpenedAndRemoved() {
        var many = 0
        val r = show(base.copy(step = SiteAuditStep.Items), pickers = SiteAuditPickers(many = { many++ }))
        // iOS `SiteAuditItemsStepView`'s card: what is being audited, and who started it.
        rule.onNodeWithText("General · J-1 High Street").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditItems.count").assertTextEquals("Started today by Pat Paye")
        scroll("siteAuditItems", "siteAuditItems.empty")
        rule.onNodeWithText("No items yet").assertIsDisplayed()
        // iOS `SiteAuditRevampViews.swift:553`.
        rule.assertLiftedTile("siteAuditItems.empty.icon", PPFamily.Plan, 56.dp)
        scroll("siteAuditItems", "siteAuditItems.tip")
        rule.assertFamilyTile("siteAuditItems.tip", PPFamily.Trade, 31.dp)
        rule.onNodeWithText("Photos get auto-timestamped so the PDF shows when each was taken.").assertExists()
        rule.onNodeWithTag("siteAuditItems.preview").assertIsNotEnabled()
        scroll("siteAuditItems", "siteAuditItems.add")
        rule.onNodeWithTag("siteAuditItems.add").performClick()
        rule.onNodeWithTag("siteAuditItems.multiAdd").performClick()
        assertEquals(1, many)
        rule.runOnIdle { r.ui = r.ui.copy(draft = draft.copy(items = listOf(item, item.copy(id = "i2", title = ""))), problem = "Each photo needs a title before the audit can be saved.") }
        scroll("siteAuditItems", "siteAuditItems.count")
        rule.onNodeWithText("2 items · Draft saved on this phone").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditItems.problem").assertExists()
        scroll("siteAuditItems", "siteAuditItems.row.i2")
        rule.onNodeWithText("#2 Untitled item").assertExists()
        // iOS `line.3.horizontal`; no "Taken …" on the card.
        rule.onNodeWithTag("siteAuditItems.row.i2.lines", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("siteAuditItems.row.i2.picture", useUnmergedTree = true).assertWidthIsEqualTo(56.dp)
        rule.onNodeWithText("Taken", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("siteAuditItems.row.i2").performClick()
        rule.onNodeWithTag("siteAuditItems.row.i2.delete", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("siteAuditItems.preview").assertIsEnabled().performClick()
        assertEquals(listOf("new", "open i2", "remove i2", "next"), r.asked)
    }

    @Test fun theItemEditor() {
        var taken = 0
        var library = 0
        val r = show(base.copy(step = SiteAuditStep.Items, item = item.copy(photo = "", title = "")), pickers = SiteAuditPickers(take = { taken++ }, library = { library++ }))
        rule.onNodeWithText("New item").assertIsDisplayed()
        // iOS's block where the picture will be, and the two buttons under it.
        scroll("siteAuditItem", "siteAuditItem.addPhoto")
        rule.onNodeWithTag("siteAuditItem.addPhoto").performClick()
        scroll("siteAuditItem", "siteAuditItem.take")
        // iOS says "Retake" before the first photo too.
        rule.onNodeWithTag("siteAuditItem.take").assertTextEquals("Retake").performClick()
        rule.onNodeWithTag("siteAuditItem.library").performClick()
        assertEquals(2 to 1, taken to library)
        scroll("siteAuditItem", "siteAuditItem.field.title")
        rule.onNodeWithTag("siteAuditItem.field.title").performTextInput("Door")
        assertEquals("Door", r.ui.item!!.title)
        // iOS `siteAuditClearButton`: only while there is something to clear.
        rule.onNodeWithContentDescription("Clear title").performClick()
        assertEquals("", r.ui.item!!.title)
        rule.onNodeWithTag("siteAuditItem.field.title.clear", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("siteAuditItem.field.title").performTextInput("Door")
        rule.onNodeWithTag("siteAuditItem.save").assertIsNotEnabled()
        rule.runOnIdle { r.ui = r.ui.copy(item = r.ui.item!!.copy(photo = "i1.photo"), itemReady = true) }
        rule.onNodeWithTag("siteAuditItem.save").performClick()
        rule.onNodeWithTag("siteAuditItem.cancel").performClick()
        assertEquals(listOf("save", "close"), r.asked)
    }

    /** Known issue #900 (3): iOS names the page "New item" for one in the list too, and counts the items over them. */
    @Test fun anItemOfTheListIsOpenedUnderTheIphonesTitle() {
        val r = show(base.copy(step = SiteAuditStep.Items, draft = draft.copy(items = listOf(item)), coming = listOf(SiteAuditPhotoComing("c1"))))
        rule.onNodeWithTag("siteAuditItems.title").assertTextEquals("Items · 2")
        rule.runOnIdle { r.ui = r.ui.copy(item = item, itemReady = true) }
        rule.onNodeWithTag("siteAuditItem.title").assertTextEquals("New item")
    }

    /** The iPhone's bar stays on each step: at the end of the page Next, Preview and an item's Save are still there. */
    @Test fun nextPreviewAndSaveStayInSightDownThePage() {
        val pages = listOf(
            Triple(base, "siteAuditCreate" to "siteAuditCreate.visibility", "siteAuditCreate.next"),
            Triple(base.copy(step = SiteAuditStep.Items, draft = draft.copy(items = (1..12).map { item.copy(id = "i$it") })), "siteAuditItems" to "siteAuditItems.row.i12", "siteAuditItems.preview"),
            Triple(base.copy(step = SiteAuditStep.Items, item = item, itemReady = true), "siteAuditItem" to "siteAuditItem.field.annotations", "siteAuditItem.save"),
        )
        val r = Recorder(base)
        rule.setContent { Box(Modifier.height(400.dp)) { SiteAuditCreateContent(r.ui, r, onClose = {}) } }
        for ((ui, end, button) in pages) {
            rule.runOnIdle { r.ui = ui }
            rule.waitForIdle()
            scroll(end.first, end.second)
            rule.onNodeWithTag(end.second).assertIsDisplayed()
            rule.onNodeWithTag(button).assertIsDisplayed().performClick()
        }
        assertEquals(listOf("next", "next", "save"), r.asked)
    }

    /** iOS `fieldBlock(required:)`: a red star on the title, the one field Save waits for. */
    @Test fun onlyTheItemsTitleIsMarkedAsNeeded() {
        show(base.copy(step = SiteAuditStep.Items, item = item, itemReady = true))
        scroll("siteAuditItem", "siteAuditItem.field.title")
        rule.onNode(hasText("Title*"), useUnmergedTree = true).assertExists()
        for ((name, label) in listOf("comments" to "Comments", "assignee" to "Assignee", "location" to "Location", "annotations" to "Annotations")) {
            scroll("siteAuditItem", "siteAuditItem.field.$name")
            rule.onNode(hasText(label), useUnmergedTree = true).assertExists()
            rule.onNode(hasText("$label*"), useUnmergedTree = true).assertDoesNotExist()
        }
    }

    /** A photo taken again: Save waits for it, and the page says so. */
    @Test fun saveWaitsWhileTheItemsPhotoIsPrepared() {
        val r = show(base.copy(step = SiteAuditStep.Items, item = item.copy(photo = "i1.photo"), itemReady = true, photosComing = listOf(item.id)))
        scroll("siteAuditItem", "siteAuditItem.photoComing")
        rule.onNodeWithTag("siteAuditItem.photoComing").assertTextEquals("Preparing…")
        rule.onNodeWithTag("siteAuditItem.save").assertIsNotEnabled()
        rule.runOnIdle { r.ui = r.ui.copy(photosComing = emptyList()) }
        rule.onNodeWithTag("siteAuditItem.photoComing").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditItem.save").assertIsEnabled()
    }

    /** iOS lists each photo of Multi-add at once: one still on its way cannot be opened, only deleted. */
    @Test fun aPhotoOnItsWayIsListedAndCanBeDeleted() {
        val r = show(base.copy(step = SiteAuditStep.Items, draft = draft.copy(items = listOf(item)), coming = listOf(SiteAuditPhotoComing("c1", before = setOf(item.id)), SiteAuditPhotoComing("c2"))))
        rule.onNodeWithTag("siteAuditItems.preview").assertIsNotEnabled()
        scroll("siteAuditItems", "siteAuditItems.count")
        rule.onNodeWithTag("siteAuditItems.count").assertTextEquals("3 items · Draft saved on this phone")
        scroll("siteAuditItems", "siteAuditItems.loading")
        rule.onNodeWithTag("siteAuditItems.loading").assertTextEquals("Loading 2 photos — you can edit the others meanwhile. Photos stored in the cloud download first.")
        scroll("siteAuditItems", "siteAuditItems.row.c1")
        rule.onNodeWithText("#1 Photo item").assertExists()
        rule.onNodeWithTag("siteAuditItems.row.c1.loading", useUnmergedTree = true).assertTextEquals("Loading photo…")
        rule.onNodeWithTag("siteAuditItems.row.c1").assertHasNoClickAction()
        rule.onNodeWithTag("siteAuditItems.row.c1.delete", useUnmergedTree = true).performClick()
        scroll("siteAuditItems", "siteAuditItems.row.i1")
        rule.onNodeWithTag("siteAuditItems.row.i1.loading", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("siteAuditItems.row.i1").performClick()
        scroll("siteAuditItems", "siteAuditItems.row.c2")
        rule.onNodeWithText("#3 Photo item").assertExists()
        assertEquals(listOf("remove c1", "open i1"), r.asked)
    }

    /** Known issue #900 (4), iOS `SiteAuditDraftItemCard` (SiteAuditRevampViews.swift:619): a long title is one line in the list of photos. */
    @Test fun aLongTitleIsOneLineInTheListOfPhotos() {
        val long = item.copy(title = "The rear stair door on the second floor does not close and its frame is cracked along the hinge side")
        show(base.copy(step = SiteAuditStep.Items, draft = draft.copy(items = listOf(long))))
        scroll("siteAuditItems", "siteAuditItems.row.i1")
        rule.onNodeWithTag("siteAuditItems.row.i1.title", useUnmergedTree = true).assertTextEquals("#1 ${long.title}").assertTextMatchesIosLimit(lines = 1, ellipsis = true)
    }

    /** A photo that never comes, of one item and of a draft left while it was being added: each page has a way on. */
    @Test fun aPhotoThatNeverComesIsNotWaitedForForEver() {
        val r = show(base.copy(step = SiteAuditStep.Items, item = item, itemReady = true, photosComing = listOf(item.id)))
        scroll("siteAuditItem", "siteAuditItem.photoComing.stop")
        rule.onNodeWithText("Stop waiting").performClick()
        rule.runOnIdle { r.ui = SiteAuditCreateUi() }
        rule.onNodeWithTag("siteAuditCreate.photosComing").assertDoesNotExist()
        rule.runOnIdle { r.ui = SiteAuditCreateUi(opensAfterPhotos = true) }
        scroll("siteAuditCreate", "siteAuditCreate.photosComing")
        rule.onNodeWithTag("siteAuditCreate.photosComing").assertTextEquals("Its last photos are still being added.")
        rule.onNodeWithText("Open without them").performClick()
        assertEquals(listOf("stop photo", "open without photos"), r.asked)
    }

    /** With two photos on their way the slower one would win: another is taken or picked only once this one is there. */
    @Test fun takingAndPickingWaitWhileAPhotoIsPrepared() {
        val asked = mutableListOf<String>()
        val r = show(
            base.copy(step = SiteAuditStep.Items, item = item.copy(photo = ""), photosComing = listOf(item.id)),
            pickers = SiteAuditPickers(take = { asked += "take" }, library = { asked += "library" }),
        )
        val ways = listOf("addPhoto", "take", "library")
        for (way in ways) {
            scroll("siteAuditItem", "siteAuditItem.$way")
            rule.onNodeWithTag("siteAuditItem.$way").assertIsNotEnabled()
        }
        rule.runOnIdle { r.ui = r.ui.copy(photosComing = emptyList()) }
        for (way in ways) {
            scroll("siteAuditItem", "siteAuditItem.$way")
            rule.onNodeWithTag("siteAuditItem.$way").assertIsEnabled().performClick()
        }
        assertEquals(listOf("take", "take", "library"), asked)
    }

    @Test fun thePreviewSubmits() {
        val r = show(base.copy(step = SiteAuditStep.Preview, draft = draft.copy(items = listOf(item), customTitle = "Plant room")))
        rule.onNodeWithText("Audit preview").assertIsDisplayed()
        // Known issue #900 (4): iOS's navy card with the type, the title, the job and the day, and its two capsules.
        rule.onNodeWithTag("siteAuditPreview.hero").assert(SemanticsMatcher.keyIsDefined(PPNavyBackdropKey))
        rule.onNodeWithText("SITE AUDIT REPORT").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditPreview.type").assertTextEquals(draft.type)
        rule.onNodeWithText("Plant room").assertExists()
        scroll("siteAuditPreview", "siteAuditPreview.author")
        rule.onNodeWithTag("siteAuditPreview.author").assertTextContains("Manager")
        scroll("siteAuditPreview", "siteAuditPreview.items")
        rule.onNodeWithTag("siteAuditPreview.items").assertTextContains("1 photo item").assertTextContains("Ready")
        // iOS's Client row, from the job itself.
        rule.onNodeWithTag("siteAuditPreview.client").assertExists()
        rule.onNodeWithText("RED Construction", useUnmergedTree = true).assertExists()
        // iOS's preview numbers a photo "1 · Door" and leaves its person out.
        scroll("siteAuditPreview", "siteAuditItems.row.i1")
        rule.onNodeWithText("1 · Door", useUnmergedTree = true).assertExists()
        // iOS's picture is 70 square here, 56 on the items list.
        rule.onNodeWithTag("siteAuditItems.row.i1.picture", useUnmergedTree = true).assertWidthIsEqualTo(70.dp).assertHeightIsEqualTo(70.dp)
        rule.onNodeWithText("Submit & generate PDF").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditPreview.submit.icon", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("siteAuditPreview.submit").performClick()
        rule.onNodeWithTag("siteAuditPreview.edit").performClick()
        assertEquals(listOf("submit", "back"), r.asked)
        // Not known yet: no mark, and no empty box.
        rule.onNodeWithTag("siteAuditPreview.initials", useUnmergedTree = true).assertDoesNotExist()
    }

    /** Known issue #900 (4): iOS's `orgBadge`, the company's initials in the corner of the navy card, whole in the largest text too. */
    @Test fun thePreviewHasTheCompanysInitials() {
        val ui = base.copy(step = SiteAuditStep.Preview, draft = draft.copy(items = listOf(item), customTitle = "Plant room on the second floor"))
        rule.showUnderEachCondition(content = { SiteAuditCreateContent(ui, Recorder(ui), onClose = {}, initials = "WMW") }) { _ ->
            scroll("siteAuditPreview", "siteAuditPreview.hero")
            rule.onNodeWithTag("siteAuditPreview.initials", useUnmergedTree = true).assertTextEquals("WMW").assertIsDisplayed()
            rule.onNodeWithContentDescription("Company initials, WMW", useUnmergedTree = true).assertExists()
            rule.assertTextsNotCut("siteAuditPreview.hero")
        }
    }

    /** iOS `SiteAuditPreviewStepView`: Edit and Submit are at the foot of the screen, over a long audit's photos too. */
    @Test fun editAndSubmitStayAtTheFootOfThePreview() {
        val r = show(base.copy(step = SiteAuditStep.Preview, draft = draft.copy(items = (1..12).map { item.copy(id = "i$it") })))
        rule.onNodeWithTag("siteAuditPreview.submit").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditPreview.edit").assertIsDisplayed()
        scroll("siteAuditPreview", "siteAuditItems.row.i12")
        rule.onNodeWithTag("siteAuditItems.row.i12").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditPreview.submit").assertIsDisplayed().performClick()
        rule.onNodeWithTag("siteAuditPreview.edit").assertIsDisplayed().performClick()
        assertEquals(listOf("submit", "back"), r.asked)
    }

    @Test fun whatStopsItIsSaid() {
        val r = show(base.copy(step = SiteAuditStep.Preview, draft = draft.copy(items = listOf(item.copy(title = ""))), problem = "Each photo needs a title before the audit can be saved.", notice = SiteAuditNotice.NotKept))
        // Over Submit at the foot, so both are in sight wherever the page is.
        rule.onNodeWithTag("siteAuditPreview.submit").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithTag("siteAuditPreview.problem").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditCreate.notice").assertIsDisplayed().assertTextEquals("Could not keep this audit on the phone. Nothing was sent; your work is still here.")
        assertEquals(emptyList<String>(), r.asked)
    }

    @Test fun aNotSentAuditIsTriedAgainOrDiscarded() {
        var retried = 0
        var discarded = 0
        show(base.copy(step = SiteAuditStep.Submitted), SiteAuditSendState.NotSent("Storage refused"), SiteAuditSendActions(retry = { retried++ }, discard = { discarded++ }))
        rule.onNodeWithText("Not uploaded — tap Retry upload").assertIsDisplayed()
        rule.onNodeWithText("Last error: Storage refused").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditSubmitted.retry").performClick()
        rule.onNodeWithTag("siteAuditSubmitted.discard").performClick()
        rule.onNodeWithTag("siteAudit.delete.cancel").performClick()
        assertEquals(1 to 0, retried to discarded)
        rule.onNodeWithTag("siteAuditSubmitted.discard").performClick()
        rule.onNodeWithTag("siteAudit.delete.confirm").performClick()
        assertEquals(1, discarded)
    }

    /** iOS `SiteAuditUploadState.uploading`: one line while its photos go and while it is saved. */
    @Test fun anAuditOnItsWaySaysItsPhotosAreUploading() {
        var state by mutableStateOf<SiteAuditSendState>(SiteAuditSendState.Uploading(1, 2))
        rule.setContent { SiteAuditCreateContent(base.copy(step = SiteAuditStep.Submitted), Recorder(base), onClose = {}, sending = state) }
        rule.onNodeWithTag("siteAuditSubmitted.text").assertTextEquals("Uploading photos…")
        rule.runOnIdle { state = SiteAuditSendState.Saving }
        rule.onNodeWithTag("siteAuditSubmitted.text").assertTextEquals("Uploading photos…")
    }

    @Test fun aSavedAuditIsOpened() {
        var opened = 0
        val r = show(base.copy(step = SiteAuditStep.Submitted), SiteAuditSendState.Saved, SiteAuditSendActions(open = { opened++ }))
        rule.onNodeWithText("Saved").assertIsDisplayed()
        // iOS `SiteAuditView.swift:1657`.
        rule.assertLiftedTile("siteAuditSubmitted.icon", PPFamily.Sites, 78.dp)
        rule.onNodeWithTag("siteAuditSubmitted.discard").assertDoesNotExist()
        // Its photos have left the phone and no PDF was made here: the audit's own page shares one.
        rule.onNodeWithTag("siteAuditSubmitted.share").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditSubmitted.open").performClick()
        rule.onNodeWithTag("siteAuditSubmitted.done").performClick()
        assertEquals(1, opened)
        assertEquals(listOf("closed"), r.asked)
    }

    /** Known issue #696 (1): the PDF is there while the audit still waits to upload, as on the iPhone. */
    @Test fun aWaitingAuditsPdfIsSharedBeforeItIsUploaded() {
        val pdf = File.createTempFile("SiteAudit_J-1_", ".pdf").apply { deleteOnExit(); writeBytes(ByteArray(240 * 1024)) }
        var shared = 0
        show(
            base.copy(step = SiteAuditStep.Submitted, draft = draft.copy(items = listOf(item))), SiteAuditSendState.Waiting,
            SiteAuditSendActions(sharePdf = { shared++ }), report = SiteAuditReportUi(made = pdf),
        )
        rule.onNodeWithText("Waiting to upload — will upload when online").assertIsDisplayed()
        rule.onNodeWithText(pdf.name).assertIsDisplayed()
        rule.onNodeWithTag("siteAuditSubmitted.pdf.size", useUnmergedTree = true).assertTextEquals("1 item · 240KB")
        rule.onNodeWithTag("siteAuditSubmitted.share").performClick()
        assertEquals(1, shared)
        // Known issue #696: iOS's second button, which opens the same sheet.
        rule.onNodeWithText("Download").performClick()
        assertEquals(2, shared)
        scroll("siteAuditSubmitted", "siteAuditSubmitted.doneNote")
        rule.onNodeWithTag("siteAuditSubmitted.doneNote").assertTextEquals("Tap Done to return to audits list")
    }

    /** Known issue #1486: the PDF is of the audit that was sent; an item taken off the draft since is still in it. */
    @Test fun thePdfsLineCountsTheItemsItWasMadeOf() {
        val pdf = File.createTempFile("SiteAudit_J-1_", ".pdf").apply { deleteOnExit(); writeBytes(ByteArray(240 * 1024)) }
        show(base.copy(step = SiteAuditStep.Submitted, draft = draft.copy(items = listOf(item))), SiteAuditSendState.Waiting, report = SiteAuditReportUi(made = pdf, madeItems = 3))
        rule.onNodeWithTag("siteAuditSubmitted.pdf.size", useUnmergedTree = true).assertTextEquals("3 items · 240KB")
    }

    /** P130 (f): the submitted audit's PDF asks as the saved one's. */
    /** A personal audit waiting for a signal (1.190.0, point 64) is sent or discarded here; its PDF is on its own page. */
    @Test fun aWaitingPersonalAuditHasNoJobPdf() {
        val own = draft.copy(job = SiteAuditDraftJob("", PERSONAL_AUDIT, "J-1", "Shop"))
        var state by mutableStateOf<SiteAuditSendState>(SiteAuditSendState.Waiting)
        rule.setContent { SiteAuditCreateContent(base.copy(step = SiteAuditStep.Submitted, draft = own), Recorder(base), onClose = {}, sending = state) }
        rule.onNodeWithTag("siteAuditSubmitted.discard").assertExists()
        rule.onNodeWithTag("siteAuditSubmitted.share").assertDoesNotExist()
        state = SiteAuditSendState.Saved
        rule.onNodeWithTag("siteAuditSubmitted.done").assertExists()
        rule.onNodeWithTag("siteAuditSubmitted.open").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditSubmitted.share").assertDoesNotExist()
    }

    @Test fun aSubmittedPdfWithPhotosMissingIsAskedAboutFirst() {
        val asked = mutableListOf<String>()
        show(
            base.copy(step = SiteAuditStep.Submitted, draft = draft.copy(items = listOf(item))), SiteAuditSendState.Waiting,
            SiteAuditSendActions(shareAnyway = { asked += "share" }, cancelShare = { asked += "cancel" }),
            report = SiteAuditReportUi(missingPhotos = "1 of 6 photos could not be loaded."),
        )
        rule.onNodeWithText("1 of 6 photos could not be loaded.").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditMissingPhotos.cancel").performClick()
        rule.onNodeWithTag("siteAuditMissingPhotos.share").performClick()
        assertEquals(listOf("cancel", "share"), asked)
    }

    @Test fun thePdfBeingMadeAndNotMade() {
        var report by mutableStateOf(SiteAuditReportUi(preparing = true))
        rule.setContent { SiteAuditCreateContent(base.copy(step = SiteAuditStep.Submitted), Recorder(base), onClose = {}, sending = SiteAuditSendState.Waiting, report = report) }
        rule.onNodeWithTag("siteAuditSubmitted.share").assertIsNotEnabled()
        rule.onNodeWithText("Preparing…", useUnmergedTree = true).assertIsDisplayed()
        rule.runOnIdle { report = SiteAuditReportUi(notice = SiteAuditReportNotice.Failed) }
        rule.onNodeWithTag("siteAuditSubmitted.share.failed").assertExists()
        rule.onNodeWithTag("siteAuditSubmitted.share").assertIsEnabled()
        rule.runOnIdle { report = SiteAuditReportUi(notice = SiteAuditReportNotice.RulesUnavailable {}) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertExists()
    }

    @Test fun withoutTheRulebookThePageSaysSo() {
        var again = 0
        show(SiteAuditCreateUi(retry = { again++ }))
        rule.onNodeWithTag("siteAuditCreate.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditCreate.retryRules").performClick()
        assertEquals(1, again)
    }

    @Test fun theHubStartsAnAuditAndHoldsTheDrafts() {
        val asked = mutableListOf<String>()
        val kept = draft.copy(items = listOf(item), customTitle = "Plant room", updatedAtMs = 1_798_110_000_000)
        val sent = draft.copy(id = "a2", job = null, items = listOf(item), submittedAtMs = 1)
        rule.setContent {
            SiteAuditHubContent(
                onBack = {}, onBrowse = {}, onPersonal = {}, personal = PageState.Ready("Personal"), timeZone = "Europe/London", drafts = listOf(kept, sent), states = mapOf("a2" to SiteAuditSendState.NotSent()),
                onCreate = { asked += "new" }, onDraft = { asked += "open $it" }, onDelete = { asked += "delete $it" },
            )
        }
        rule.onNodeWithTag("siteAudit.new").performClick()
        rule.onNodeWithText("General · Plant room · J-1", substring = true).assertExists()
        rule.onNodeWithText("1 item · saved 24 Dec 2026", substring = true).assertExists()
        scroll("siteAudit", "siteAudit.draft.a1")
        rule.onNodeWithTag("siteAudit.draft.a1").performClick()
        rule.onNodeWithTag("siteAudit.draft.a1.delete", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Delete this draft?").assertIsDisplayed()
        rule.onNodeWithTag("siteAudit.delete.confirm").performClick()
        scroll("siteAudit", "siteAudit.draft.a2")
        rule.onNodeWithText("Not uploaded — tap Retry upload").assertExists()
        assertEquals(listOf("new", "open a1", "delete a1"), asked)
    }

    /** Known issue #25: an operative browses audits too, and only somebody who may start one is offered it. */
    @Test fun theHubWithoutTheRightToAdd() {
        rule.setContent { SiteAuditHubContent(onBack = {}, onBrowse = {}, onPersonal = {}, personal = PageState.Ready("Personal"), timeZone = "Europe/London") }
        rule.onNodeWithTag("siteAudit.new").assertDoesNotExist()
        rule.onNodeWithTag("siteAudit.projects").assertExists()
    }

    /** iOS's four tiles, each with what the type is for: two across, one under the other with very large text. */
    @Test fun theTypesUnderEachCondition() {
        rule.showUnderEachCondition(content = { SiteAuditCreateContent(base, Recorder(base), onClose = {}) }) {
            for (type in base.types) {
                scroll("siteAuditCreate", "siteAuditCreate.type.$type")
                rule.onNodeWithTag("siteAuditCreate.type.$type").assertUsable()
                rule.assertTextsNotCut("siteAuditCreate.type.$type")
            }
        }
    }

    /** iOS's block for a photo that is not there yet. */
    @Test fun anItemWithoutAPhotoUnderEachCondition() {
        val ui = base.copy(step = SiteAuditStep.Items, item = item.copy(photo = "", title = "Door"))
        rule.showUnderEachCondition(content = { SiteAuditCreateContent(ui, Recorder(ui), onClose = {}) }) {
            for (tag in listOf("siteAuditItem.addPhoto", "siteAuditItem.take", "siteAuditItem.library")) {
                scroll("siteAuditItem", tag)
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun eachPageUnderEachCondition() {
        val pages = listOf(
            Triple(base, "siteAuditCreate", "siteAuditCreate.visibility"),
            Triple(base.copy(step = SiteAuditStep.Items, draft = draft.copy(items = listOf(item))), "siteAuditItems", "siteAuditItems.row.i1"),
            Triple(base.copy(step = SiteAuditStep.Items, item = item, itemReady = true), "siteAuditItem", "siteAuditItem.field.annotations"),
            Triple(base.copy(step = SiteAuditStep.Items, coming = listOf(SiteAuditPhotoComing("c1"))), "siteAuditItems", "siteAuditItems.row.c1"),
            Triple(base.copy(step = SiteAuditStep.Items, item = item, itemReady = true, photosComing = listOf(item.id)), "siteAuditItem", "siteAuditItem.photoComing.stop"),
            Triple(base.copy(step = SiteAuditStep.Preview, draft = draft.copy(items = listOf(item))), "siteAuditPreview", "siteAuditItems.row.i1"),
            Triple(base.copy(step = SiteAuditStep.Submitted), "siteAuditSubmitted", "siteAuditSubmitted.done"),
        )
        var page by mutableStateOf(pages.first())
        val bar = mapOf("siteAuditCreate" to listOf("siteAuditCreate.next"), "siteAuditItems" to listOf("siteAuditItems.preview"), "siteAuditItem" to listOf("siteAuditItem.cancel", "siteAuditItem.save"))
        rule.showUnderEachCondition(content = { SiteAuditCreateContent(page.first, Recorder(page.first), onClose = {}, sending = SiteAuditSendState.NotSent("No connection")) }) { condition ->
            pages.forEach { shown ->
                rule.runOnIdle { page = shown }
                rule.waitForIdle()
                val (_, name, last) = shown
                scroll(name, last)
                rule.onNodeWithTag(last).assertIsDisplayed()
                // The bar stays over the page: there at its end too.
                bar[name]?.forEach { rule.onNodeWithTag(it).assertIsDisplayed(); rule.assertTextsNotCut(it) }
                if (name == "siteAuditPreview") for (button in listOf("siteAuditPreview.submit", "siteAuditPreview.edit")) {
                    // At the foot of the screen, or with very large text at the end of the page.
                    if (condition.fontScale > 1.3f) scroll(name, button)
                    rule.onNodeWithTag(button).assertIsDisplayed()
                }
            }
        }
    }

    /** The photos page before the first photo, on its own: the page above starts at its top each time it opens. */
    @Test fun noPhotosYetUnderEachCondition() {
        rule.showUnderEachCondition(content = { SiteAuditCreateContent(base.copy(step = SiteAuditStep.Items), Recorder(base.copy(step = SiteAuditStep.Items)), onClose = {}) }) {
            rule.onNodeWithTag("siteAuditItems.preview").assertIsDisplayed()
            scroll("siteAuditItems", "siteAuditItems.empty")
            rule.onNodeWithTag("siteAuditItems.empty").assertIsDisplayed()
            rule.assertTextsNotCut("siteAuditItems.empty")
            scroll("siteAuditItems", "siteAuditItems.tip")
        }
    }

    private fun audit(id: String, type: String) = SiteAuditView(
        id = id, type = type, customTitle = "Audit $id", jobNumber = "J-1", jobName = "High Street", authorName = "Bo Boss",
        dayKey = "2026-12-07", dayText = "7 Dec 2026", createdAtMs = 1_796_634_000_000, items = emptyList(), chip = type,
    )
    private val auditsPage = SiteAuditsPage(
        SiteJob("p1", "projects", "J-1", "High Street"), listOf(audit("s1", "Snags"), audit("g1", "General")),
        stats = SiteAuditListStats(2, 0, 0, listOf("Pre-Start" to 0, "General" to 1, "Variations" to 0, "Snags" to 1)),
    )

    @Test fun aJobsListAddsAnAuditAndFiltersByType() {
        var added = 0
        rule.setContent { JobSiteAuditsContent(PageState.Ready(auditsPage), onBack = {}, onOpen = {}, onAdd = { added++ }) }
        rule.onNodeWithContentDescription("Add site audit").performClick()
        assertEquals(1, added)
        rule.onNodeWithText("All · 2").assertIsDisplayed()
        rule.onNodeWithTag("siteAudits.chip.Snags").performScrollTo().performClick()
        rule.onNodeWithTag("siteAudits.row.s1").assertExists()
        rule.onNodeWithTag("siteAudits.row.g1").assertDoesNotExist()
        rule.onNodeWithTag("siteAudits.chip.Pre-Start").performScrollTo().performClick()
        rule.onNodeWithTag("siteAudits.empty").assertExists()
    }

    /** P701: the switch is there for who may turn it off (`canSetSiteAuditVisibility`), and for nobody else, as on the iPhone. */
    @Test fun theSwitchVisibleToOperatives() {
        val r = show(base)
        scroll("siteAuditCreate", "siteAuditCreate.visible")
        rule.onNodeWithTag("siteAuditCreate.visible").assertIsOn().performClick().assertIsOff()
        assertEquals(false, r.ui.draft!!.visibleToOperatives)
        rule.runOnIdle { r.ui = r.ui.copy(mayHide = false) }
        rule.onNodeWithTag("siteAuditCreate.visible").assertDoesNotExist()
        rule.onNodeWithText("Visibility").assertDoesNotExist()
    }

    /** P702: "Edit audit", Items, Save: no preview, no other job, and the author as stored. */
    @Test fun aSavedAuditIsChanged() {
        val r = show(changing)
        rule.onNodeWithText("Edit audit").assertIsDisplayed()
        scroll("siteAuditCreate", "siteAuditCreate.job")
        rule.onNodeWithTag("siteAuditCreate.job").assertHasNoClickAction()
        scroll("siteAuditCreate", "siteAuditCreate.author")
        rule.onNodeWithTag("siteAuditCreate.author").assertHasNoClickAction()
        rule.onNodeWithText("Pat Paye").assertExists()
        rule.onNodeWithTag("siteAuditCreate.next").performClick()
        rule.runOnIdle { r.ui = r.ui.copy(step = SiteAuditStep.Items) }
        rule.onNodeWithTag("siteAuditItems.count", useUnmergedTree = true).assertTextEquals("1 item · Not saved until you submit")
        rule.onNodeWithTag("siteAuditItems.preview").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditItems.save").assertIsEnabled().performClick()
        assertEquals(listOf("next", "submit"), r.asked)
        rule.runOnIdle { r.ui = r.ui.copy(submitting = true) }
        rule.onNodeWithTag("siteAuditItems.save").assertIsNotEnabled()
        rule.onNodeWithText("Saving…").assertIsDisplayed()
        for (tag in listOf("siteAuditItems.add", "siteAuditItems.multiAdd")) rule.onNodeWithTag(tag).assertIsNotEnabled()
        rule.runOnIdle { r.ui = r.ui.copy(submitting = false, notice = SiteAuditNotice.NotSaved("No answer")) }
        // Under the items: in sight from the Save in the bar without scrolling.
        rule.onNodeWithTag("siteAuditCreate.notice").assertIsDisplayed().assertTextEquals("This audit could not be saved. Check the connection and try again.")
        rule.onNodeWithTag("siteAuditCreate.error").assertTextEquals("Last error: No answer")
    }

    /** A stored photo on its way, or one that could not be read, is not asked for again; it can be taken again. */
    @Test fun aSavedPhotoThatIsNotHereYet() {
        val open = changing.copy(step = SiteAuditStep.Items, item = stored, itemReady = true)
        val r = show(open.copy(savedPhotos = emptyMap()))
        scroll("siteAuditItem", "siteAuditItem.photoLoading")
        rule.onNodeWithTag("siteAuditItem.addPhoto").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditItem.take").assertIsEnabled()
        rule.onNodeWithTag("siteAuditItem.save").assertIsEnabled()
        rule.runOnIdle { r.ui = open }
        scroll("siteAuditItem", "siteAuditItem.photoUnread")
        rule.onNodeWithTag("siteAuditItem.photoLoading").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditItem.addPhoto").assertDoesNotExist()
    }

    /** Known issue #696: iOS says that the PDF is ready beside "Saved". */
    @Test fun aSavedAuditWithItsPdfSaysBothAreReady() {
        val pdf = File.createTempFile("SiteAudit_J-1_", ".pdf").apply { deleteOnExit(); writeBytes(ByteArray(1024)) }
        val r = show(base.copy(step = SiteAuditStep.Submitted), SiteAuditSendState.Saved, report = SiteAuditReportUi(made = pdf))
        rule.onNodeWithTag("siteAuditSubmitted.text").assertTextEquals("Saved · PDF ready")
        rule.runOnIdle { r.ui = changing.copy(step = SiteAuditStep.Submitted, sent = true) }
        rule.onNodeWithTag("siteAuditSubmitted.text").assertTextEquals("Changes saved · PDF ready")
    }

    /** The PDF made before is gone and could not be made again: the page says so, and not that it is ready. */
    @Test fun aPdfThatCouldNotBeMadeAgainIsNotCalledReady() {
        val gone = SiteAuditReportUi(made = File("gone.pdf"), notice = SiteAuditReportNotice.Failed)
        show(base.copy(step = SiteAuditStep.Submitted), SiteAuditSendState.Saved, report = gone)
        rule.onNodeWithTag("siteAuditSubmitted.text").assertTextEquals("Saved")
    }

    /** Nor while it is being made again. */
    @Test fun aPdfBeingMadeAgainIsNotCalledReady() {
        show(base.copy(step = SiteAuditStep.Submitted), SiteAuditSendState.Saved, report = SiteAuditReportUi(made = File("gone.pdf"), preparing = true))
        rule.onNodeWithTag("siteAuditSubmitted.text").assertTextEquals("Saved")
    }

    /** iOS `SiteAuditCreateFlowView`: the audit's type in small letters over "Items · 1" in the bar. */
    @Test fun theItemsBarSaysWhichTypeTheAuditIs() {
        show(base.copy(step = SiteAuditStep.Items))
        rule.onNodeWithText("${draft.type} ›").assertIsDisplayed()
    }

    @Test fun aChangedAuditSaysSoAndSharesItsPdf() {
        var shared = 0
        val r = show(changing.copy(step = SiteAuditStep.Submitted, sent = true), SiteAuditSendState.Saved, SiteAuditSendActions(sharePdf = { shared++ }))
        rule.onNodeWithText("Audit updated").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditSubmitted.text").assertTextEquals("Changes saved")
        rule.onNodeWithTag("siteAuditSubmitted.open").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditSubmitted.share").performClick()
        rule.onNodeWithTag("siteAuditSubmitted.done").performClick()
        assertEquals(1, shared)
        assertEquals(listOf("closed"), r.asked)
        rule.onNodeWithTag("siteAuditSubmitted.dropped").assertDoesNotExist()
        val words = "Somebody else took off 2 items you changed, so your changes to them were not saved. The rest was saved."
        rule.runOnIdle { r.ui = r.ui.copy(dropped = words) }
        rule.onNodeWithTag("siteAuditSubmitted.dropped").assertIsDisplayed().assertTextEquals(words)
    }

    @Test fun aSavedAuditThatCannotBeOpened() {
        val r = show(SiteAuditCreateUi(changing = true, notice = SiteAuditNotice.NotOpened(gone = true)))
        rule.onNodeWithText("Edit audit").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditCreate.notice").assertTextEquals("This audit is no longer here.")
        rule.runOnIdle { r.ui = r.ui.copy(notice = SiteAuditNotice.NotOpened(gone = false)) }
        rule.onNodeWithTag("siteAuditCreate.notice").assertTextEquals("This audit could not be read. Check the connection, then open it again.")
    }

    @Test fun changingASavedAuditUnderEachCondition() {
        val pages = listOf(
            Triple(changing, "siteAuditCreate", listOf("siteAuditCreate.author", "siteAuditCreate.visible")),
            Triple(changing.copy(step = SiteAuditStep.Items, notice = SiteAuditNotice.NotSaved(null)), "siteAuditItems", listOf("siteAuditItems.row.i1")),
            Triple(changing.copy(step = SiteAuditStep.Items, item = stored, itemReady = true), "siteAuditItem", listOf("siteAuditItem.photoUnread", "siteAuditItem.take")),
            Triple(
                changing.copy(step = SiteAuditStep.Submitted, sent = true, dropped = "Somebody else took off an item you changed, so your change to it was not saved. The rest was saved."),
                "siteAuditSubmitted", listOf("siteAuditSubmitted.text", "siteAuditSubmitted.dropped", "siteAuditSubmitted.share", "siteAuditSubmitted.done"),
            ),
        )
        var page by mutableStateOf(pages.first())
        rule.showUnderEachCondition(content = { SiteAuditCreateContent(page.first, Recorder(page.first), onClose = {}, sending = SiteAuditSendState.Saved) }) {
            for (shown in pages) {
                rule.runOnIdle { page = shown }
                rule.waitForIdle()
                for (tag in shown.third) {
                    scroll(shown.second, tag)
                    rule.onNodeWithTag(tag).assertIsDisplayed()
                    rule.assertTextsNotCut(tag)
                }
                if (shown.second == "siteAuditItems") {
                    rule.onNodeWithTag("siteAuditItems.save").assertIsDisplayed()
                    // Under the items, so it is seen from the Save in the bar.
                    rule.onNodeWithTag("siteAuditCreate.notice").assertIsDisplayed()
                    rule.assertTextsNotCut("siteAuditCreate.notice")
                }
            }
        }
    }
}
