package us.projectplanner.android.ui.deadlines

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.DeadlineLinks
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.site.HS
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.ViewerStyle
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.theme.PPFamily

@RunWith(AndroidJUnit4::class)
class DeadlinesContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val firstFix = DeadlineCardUi(
        id = "d1", title = "1st fix", statusLabel = "Behind pace", tone = "amber", group = "thisWeek", dueText = "Due in 2 days", pill = "2d",
        progressPercent = 20, paceText = "20% · expected 95%", dueDay = "Thu 10 Dec 2026", startDay = "Sun 1 Nov 2026", movedNote = "Moved 3 days from 7 Dec", critical = true,
        location = "Ground Floor", trade = "Electrical", responsible = listOf("Al Op"), company = null, reminderDays = 3, scope = "Sockets and lighting",
        storedStatus = "inProgress", storedStatusLabel = "In progress",
    )
    private val handover = firstFix.copy(id = "d2", title = "Handover", movedNote = "")
    private val tabs = DeadlineSample.tabs

    private fun ready(groups: List<DeadlineGroupUi> = listOf(DeadlineSample.group("thisWeek", "This week", DeadlineSample.card)), empty: DeadlineEmptyUi? = null, choices: DeadlineListChoices = DeadlineSample.none) =
        DeadlineSample.ready(DeadlineSample.list(groups, empty, choices), all = listOf(firstFix))

    private fun inDetail(card: DeadlineCardUi) = DeadlineSample.ready(DeadlineSample.list(listOf(DeadlineSample.group("thisWeek", "This week", DeadlineSample.card))), all = listOf(card))

    @Test fun theListGroupsTheTabsDeadlines() {
        val events = mutableListOf<String>()
        rule.setContent { DeadlinesContent(ready(), onBack = {}, onChoose = { events += "tab:${it.tab}" }, onOpen = { events += "open:$it" }) }
        rule.onNodeWithTag("deadlines.summary").assertTextEquals("0 of 1 complete · 0 on time · Next: 1st fix, Thu 10 Dec")
        rule.onNodeWithText("THIS WEEK").assertIsDisplayed()
        rule.onNodeWithTag("deadlines.row.d1.due", useUnmergedTree = true).assertTextEquals("Due in 2 days · Thu 10 Dec 2026")
        rule.onNodeWithTag("deadlines.row.d1.status", useUnmergedTree = true).assertTextEquals("Behind pace")
        rule.onNodeWithTag("deadlines.tab.overdue").performClick()
        rule.onNodeWithTag("deadlines.row.d1").performClick()
        assertEquals(listOf("tab:overdue", "open:d1"), events)
    }

    /** Known issue #1221: "No deadlines yet" and "0 of 0 complete" stood here for a job this phone had never opened, without a signal. */
    @Test fun deadlinesThatWereNotReadAreNotNone() {
        val empty = DeadlineEmptyUi("No deadlines yet", "Add the first one.", null, null)
        rule.setContent { WithSignal(online = false) { DeadlinesContent(ready(emptyList(), empty).copy(unread = NotRead.WAITING), {}, {}, {}) } }
        rule.onNodeWithTag("deadlines.notRead").assertIsDisplayed()
        for (tag in listOf("deadlines.empty", "deadlines.summary", "deadlines.tab.all")) rule.onNodeWithTag(tag).assertDoesNotExist()
    }

    /** iOS `PPOverviewTitle` with its `PPIconTile` (DLScreens.swift:1481–1486). */
    @Test fun aJobsDeadlinesHaveTheCalendarAtTheTop() {
        rule.setContent { DeadlinesContent(ready(), {}, {}, {}) }
        rule.assertFamilyTile("deadlines.headingIcon", PPFamily.Plan, 40.dp)
    }

    /** Known issue #825: a job's stored list can hold one deadline twice; the page stopped the app on it. Both show. */
    @Test fun aDeadlineStoredTwiceIsListedTwice() {
        rule.setContent { DeadlinesContent(ready(listOf(DeadlineSample.group("thisWeek", "This week", DeadlineSample.card, DeadlineSample.card))), {}, {}, {}) }
        rule.onAllNodesWithTag("deadlines.row.d1").assertCountEquals(2)
    }

    @Test fun aMovedDeadlineShowsTheRulebooksNoteOnItsCardAndDetail() {
        rule.setContent { DeadlinesContent(ready(listOf(DeadlineSample.group("thisWeek", "This week", DeadlineSample.card, DeadlineSample.card.copy(id = "d2", movedText = null)))), {}, {}, {}) }
        rule.onNodeWithTag("deadlines.row.d1.moved", useUnmergedTree = true).assertTextEquals("Moved 3 days from 7 Dec")
        rule.onNodeWithTag("deadlines.row.d2.moved", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theDetailShowsTheMovedNote() {
        rule.setContent { DeadlineDetailContent(ready(), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.moved").assertTextEquals("Moved 3 days from 7 Dec")
    }

    /** iOS `dependenciesSection` before Scope and `historySection` last (DLScreens.swift:371–375). */
    @Test fun theDetailShowsWhatWaitsOnItAndItsHistoryLast() {
        val shown = mutableStateOf(firstFix.copy(links = DeadlineLinks(after = DeadlineSample.links.after), history = DeadlineSample.history))
        rule.setContent { DeadlineDetailContent(inDetail(shown.value), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.knockOn"))
        rule.onNodeWithTag("deadline.waits.0").assert(hasText("Second fix") and hasText("Waits on this · due 27 Nov"))
        rule.onNodeWithTag("deadline.waits.1").assert(hasText("Waits on this · No due date"))
        rule.onNodeWithTag("deadline.finishFirst.0").assertDoesNotExist()
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.history.note"))
        rule.onNodeWithTag("deadline.history.1").assert(hasText("Progress updated to 20%") and hasText("Al Op · 1 Dec, 16:40"))
        shown.value = firstFix
        rule.onNodeWithTag("deadline.history").assertDoesNotExist()
        rule.onNodeWithTag("deadline.knockOn").assertDoesNotExist()
        rule.onNodeWithText("History").assertDoesNotExist()
    }

    /** iOS `DLDependencyRow` (known issue #603): what it waits on itself stands before what waits on it, each line with its square. */
    @Test fun theDetailShowsWhatMustFinishFirst() {
        rule.setContent { DeadlineDetailContent(inDetail(firstFix.copy(links = DeadlineSample.links)), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.knockOn"))
        rule.onNodeWithTag("deadline.finishFirst.0").performScrollTo().assert(hasText("Steels") and hasText("Must finish first · Due in 3 days"))
        rule.onNodeWithTag("deadline.finishFirst.1").assert(hasText("Must finish first · No due date"))
        val tops = listOf("finishFirst.0", "finishFirst.1", "waits.0", "waits.1").map { rule.onNodeWithTag("deadline.$it").getUnclippedBoundsInRoot().top }
        assertEquals("in this order", tops.sorted(), tops)
        for (tag in listOf("deadline.finishFirst.0", "deadline.waits.0")) {
            val square = rule.onNodeWithTag("$tag.icon", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals("$tag's square", 36f, (square.right - square.left).value, 0.6f)
        }
    }

    /** As on web; the iPhone's lines open nothing. Somebody else's deadline is words only: its page would show nothing. */
    @Test fun aKnockOnLineOpensItsDeadlineWhenThePersonMaySeeIt() {
        val opened = mutableListOf<String>()
        rule.setContent { DeadlineDetailContent(inDetail(firstFix.copy(links = DeadlineSample.links)), "d1", onBack = {}, onOpenDeadline = { opened += it }) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.knockOn"))
        rule.onNodeWithTag("deadline.finishFirst.0").performScrollTo().performClick()
        rule.onNodeWithTag("deadline.waits.0").performScrollTo().performClick()
        rule.onNodeWithTag("deadline.waits.1").performScrollTo().performClick()
        rule.onNodeWithTag("deadline.finishFirst.1").performScrollTo().assertHasNoClickAction()
        assertEquals(listOf("d7", "d9", "d10"), opened)
    }

    @Test fun theHistoryStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { DeadlineDetailContent(inDetail(firstFix.copy(links = DeadlineSample.links, history = DeadlineSample.history)), "d1", onBack = {}) }) { condition ->
            for (tag in listOf("deadline.knockOn", "deadline.history", "deadline.history.note")) {
                rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag(tag))
                rule.assertTextsNotCut(tag)
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
        }
    }

    @Test fun aDeadlineThatNeverMovedHasNoNoteInTheDetail() {
        rule.setContent { DeadlineDetailContent(inDetail(handover), "d2", onBack = {}) }
        rule.onNodeWithTag("deadline.moved").assertDoesNotExist()
    }

    /** iOS `DLDetailHero`: the flag is on the header only of a deadline on the critical path. */
    @Test fun theDetailFlagsOnlyACriticalDeadline() {
        var card by mutableStateOf(firstFix)
        rule.setContent { DeadlineDetailContent(inDetail(card), card.id, onBack = {}) }
        rule.onNodeWithTag("deadline.critical").assertTextEquals("CRITICAL PATH")
        card = firstFix.copy(critical = false)
        rule.onNodeWithTag("deadline.critical").assertDoesNotExist()
    }

    /** iOS `DLDetailHero`: the job's name, and the countdown ring, read out as the due line. */
    @Test fun theDetailNamesTheJobAndShowsTheCountdown() {
        rule.setContent { DeadlineDetailContent(ready(), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.subtitle").assertTextEquals("High Street · P-104")
        rule.onNodeWithTag("deadline.ring").assertIsDisplayed().assertContentDescriptionEquals("Due in 2 days")
    }

    /** iOS `heroGradient(for:)`: the card behind the name is red, amber, green, grey or blue by the rulebook's tone, deep enough for its white words. */
    @Test fun theDetailsCardHasTheColourOfItsTone() {
        var card by mutableStateOf(firstFix)
        rule.setContent { DeadlineDetailContent(inDetail(card), card.id, onBack = {}) }
        for ((tone, colour) in listOf("red" to Color(0xFFD13B31), "amber" to Color(0xFFA86514), "green" to Color(0xFF0F8556), "grey" to Color(0xFF667488), "primary" to Color(0xFF2E69FB))) {
            card = firstFix.copy(tone = tone)
            rule.waitForIdle()
            val hero = rule.onNodeWithTag("deadline.hero").captureToImage()
            // Just inside the top edge, a quarter along: near the gradient's first colour, clear of the words and the corner.
            val seen = hero.toPixelMap()[hero.width / 8, hero.height / 20]
            val off = maxOf(abs(seen.red - colour.red), abs(seen.green - colour.green), abs(seen.blue - colour.blue))
            assertTrue("$tone is $seen, not near $colour", off < 0.09f)
        }
    }

    @Test fun emptyTabsSayWhy() {
        val nothing = DeadlineEmptyUi("Nothing overdue", "Nothing matches this filter right now. Switch back to All to see the full programme.", null, null)
        rule.setContent { DeadlinesContent(ready(emptyList(), nothing), {}, {}, {}) }
        rule.onNodeWithText("Nothing overdue").assertIsDisplayed()
        rule.onNodeWithText("Nothing matches this filter right now. Switch back to All to see the full programme.").assertIsDisplayed()
        rule.onNodeWithTag("deadlines.empty.icon", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("deadlines.empty.action").assertDoesNotExist()
    }

    @Test fun theDetail() {
        rule.setContent { DeadlineDetailContent(ready(), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.title").assertTextEquals("Deadline")
        rule.onNodeWithTag("deadline.name").assertTextEquals("1st fix")
        rule.onNodeWithTag("deadline.dueLine").assertTextEquals("Due in 2 days · Thu 10 Dec 2026")
        // iOS `progressCard`: the badge is the stored status (`deadlineStatusLabel`), the lines under it say how it is going.
        rule.onNodeWithTag("deadline.status", useUnmergedTree = true).assertTextEquals("In progress")
        rule.onNodeWithTag("deadline.progress.line").assertTextEquals("20% · expected 95%")
        rule.onNodeWithTag("deadline.pace").assertTextEquals("Behind pace: 20% · expected 95% by today.")
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.fields"))
        rule.onNodeWithText("3 days before, and on the day").assertIsDisplayed()
        rule.onNodeWithText("Al Op").assertIsDisplayed()
    }

    /** iOS `badgeTone(for:)`: grey, teal, violet and green, by the stored status. */
    @Test fun theStatusBadgeHasTheIPhonesColours() {
        var status by mutableStateOf("notStarted")
        rule.setContent { DeadlineDetailContent(inDetail(firstFix.copy(storedStatus = status)), "d1", onBack = {}) }
        for ((key, ground) in listOf("notStarted" to PPInk.SlateTint, "inProgress" to HS.TealBg, "blocked" to PPInk.VioletTint, "complete" to PPInk.GreenTint)) {
            rule.runOnIdle { status = key }
            rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.status.badge"))
            val badge = rule.onNodeWithTag("deadline.status.badge").captureToImage().toPixelMap()
            val seen = badge[badge.width / 2, 2]
            val off = maxOf(abs(seen.red - ground.red), abs(seen.green - ground.green), abs(seen.blue - ground.blue))
            assertTrue("$key is drawn on $seen, not $ground", off < 0.02f)
        }
    }

    /** iOS `detailsCard`: Location, Trade, Responsible and Reminder, each with its square; then web's two days. */
    @Test fun theDetailsReadInTheIPhonesOrder() {
        rule.setContent { DeadlineDetailContent(ready(), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.fields"))
        val tops = listOf("location", "trade", "responsible", "reminder", "starts", "due").map { rule.onNodeWithTag("deadline.$it").getUnclippedBoundsInRoot().top }
        assertEquals("in this order", tops.sorted(), tops)
        rule.onNodeWithTag("deadline.location").assert(hasText("LOCATION") and hasText("Ground Floor"))
    }

    /** iOS `progressCard` on one with nothing behind it: "20% complete", and no amber note. */
    @Test fun aDeadlineOnPaceSaysHowMuchIsDone() {
        rule.setContent { DeadlineDetailContent(inDetail(firstFix.copy(paceText = null, storedStatus = "blocked", storedStatusLabel = "Blocked")), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.status", useUnmergedTree = true).assertTextEquals("Blocked")
        rule.onNodeWithTag("deadline.progress.line").assertTextEquals("20% complete")
        rule.onNodeWithTag("deadline.pace").assertDoesNotExist()
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { DeadlinesContent(DeadlinesUi.RulesUnavailable, {}, {}, {}) }
        rule.onNodeWithTag("deadlines.rulesUnavailable").assertIsDisplayed()
    }

    /** Known issue #1678: a deadline that is not in this phone's copy may be new, not gone. */
    @Test fun aDeadlineNobodyCouldReadIsNotGone() {
        var ui by mutableStateOf(ready().copy(missing = NotRead.WAITING))
        rule.setContent { WithSignal(online = false) { DeadlineDetailContent(ui, "d-new", onBack = {}) } }
        rule.onNodeWithTag("deadline.notRead").assertIsDisplayed()
        rule.onNodeWithTag("deadline.notFound").assertDoesNotExist()
        rule.runOnIdle { ui = ready() }
        rule.onNodeWithTag("deadline.notFound").assertIsDisplayed()
    }

    @Test fun aMissingJobSaysNotFound() {
        rule.setContent { DeadlinesContent(DeadlinesUi.NotFound, {}, {}, {}) }
        rule.onNodeWithTag("deadlines.notShown").assertIsDisplayed()
    }

    // MARK: Attached (iOS `DLDeadlineDetailScreen.attachmentCard`, parity A43 / A24)

    private val attached = firstFix.copy(
        fileRef = "https://files.test/drawings.pdf", fileLink = "https://files.test/drawings.pdf", fileName = "drawings.pdf",
        siteAuditId = "a1", siteAuditTitle = "Pre-start walk",
    )

    private fun detail(card: DeadlineCardUi) = inDetail(card)

    @Test fun theAttachedFileOpensTheDocumentViewer() {
        val opened = mutableListOf<FileViewerRequest>()
        val audits = mutableListOf<String>()
        rule.setContent { DeadlineDetailContent(detail(attached), "d1", onBack = {}, onOpenFile = { opened += it }, onOpenAudit = { audits += it }) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.attached"))
        rule.onNodeWithText("ATTACHED").assertIsDisplayed()
        rule.onNodeWithTag("deadline.file.value", useUnmergedTree = true).assertTextEquals("drawings.pdf")
        rule.onNodeWithTag("deadline.file").performClick()
        // iOS `HSDocumentPreviewItem(title: live.fileName ?? live.title, remoteURL: url, noun: "file")`.
        assertEquals(listOf(FileViewerRequest("https://files.test/drawings.pdf", "drawings.pdf", "file", ViewerStyle.Document)), opened)
        rule.onNodeWithTag("deadline.siteAudit.value", useUnmergedTree = true).assertTextEquals("Pre-start walk")
        rule.onNodeWithTag("deadline.siteAudit").performClick()
        assertEquals(listOf("a1"), audits)
    }

    /** In operative mode the audit's page could only fail (known issue #25): its name shows and it opens nothing. */
    @Test fun aLinkedAuditThatMayNotOpenIsOnlyNamed() {
        rule.setContent { DeadlineDetailContent(detail(attached), "d1", onBack = {}, onOpenFile = {}, onOpenAudit = null) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.attached"))
        rule.onNodeWithTag("deadline.siteAudit.value", useUnmergedTree = true).assertTextEquals("Pre-start walk")
        rule.onNodeWithTag("deadline.siteAudit").assertHasNoClickAction()
    }

    @Test fun aFileTheRulebookRefusesShowsNoLink() {
        val opened = mutableListOf<FileViewerRequest>()
        val refused = attached.copy(fileRef = "javascript:alert(1)", fileLink = null, siteAuditId = null, siteAuditTitle = null)
        rule.setContent { DeadlineDetailContent(detail(refused), "d1", onBack = {}, onOpenFile = { opened += it }) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.attached"))
        rule.onNodeWithTag("deadline.file").assertIsDisplayed().assertHasNoClickAction()
        rule.onNodeWithTag("deadline.siteAudit").assertDoesNotExist()
        assertEquals(emptyList<FileViewerRequest>(), opened)
    }

    @Test fun theAttachedWordsWithoutANameOrTitle() {
        val bare = firstFix.copy(fileRef = "https://files.test/x", fileLink = "https://files.test/x", siteAuditId = "a1")
        val opened = mutableListOf<FileViewerRequest>()
        rule.setContent { DeadlineDetailContent(detail(bare), "d1", onBack = {}, onOpenFile = { opened += it }) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.attached"))
        rule.onNodeWithTag("deadline.file.value", useUnmergedTree = true).assertTextEquals("Attached file")
        rule.onNodeWithTag("deadline.siteAudit.value", useUnmergedTree = true).assertTextEquals("Attached site audit")
        rule.onNodeWithTag("deadline.siteAudit").assertHasClickAction()
        rule.onNodeWithTag("deadline.file").performClick()
        // With no file name the viewer is titled with the deadline, as iOS.
        assertEquals("1st fix", opened.single().title)
    }

    @Test fun aNameWithoutALinkShowsTheRowOnly() {
        val nameOnly = firstFix.copy(fileName = "old.pdf")
        rule.setContent { DeadlineDetailContent(detail(nameOnly), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.attached"))
        rule.onNodeWithTag("deadline.file.value", useUnmergedTree = true).assertTextEquals("old.pdf")
        rule.onNodeWithTag("deadline.file").assertHasNoClickAction()
    }

    @Test fun nothingAttachedShowsNoCard() {
        rule.setContent { DeadlineDetailContent(ready(), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.attached").assertDoesNotExist()
        rule.onNodeWithText("ATTACHED").assertDoesNotExist()
    }

    // MARK: Launch checklist 6.7: the largest text, dark mode and a small phone (`PhoneConditions.kt`)

    /** The Deadlines list: the summary, each tab chip and a deadline card, drawn whole, the chips and card pressable. */
    @Test fun theDeadlinesListStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val events = mutableListOf<String>()
        rule.showUnderEachCondition(content = {
            DeadlinesContent(ready(), onBack = {}, onChoose = { events += "tab:${it.tab}" }, onOpen = { events += "open:$it" })
        }) { condition ->
            rule.onNodeWithTag("deadlines.back").assertUsable()
            rule.onNodeWithTag("deadlines.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("deadlines.summary").assertUsable().assertTextNotCut()
            tabs.forEach { (key, _, _) -> rule.onNodeWithTag("deadlines.tab.$key").assertUsable().assertTextNotCut() }
            rule.onNodeWithTag("deadlines.tab.overdue").assertUsable().performClick()
            rule.onNodeWithTag("deadlines.page").performScrollToNode(hasTestTag("deadlines.row.d1"))
            rule.onNodeWithTag("deadlines.row.d1").assertUsable().performClick()
            // Every word of the card, the floors and the trade with it (iOS cuts those to a line; here they wrap).
            rule.assertTextsNotCut("deadlines.row.d1")
            if (condition.dark) rule.textOf("deadlines.row.d1.status").assertStandsOutInDark()
        }
        assertEquals(List(PhoneCondition.entries.size) { listOf("tab:overdue", "open:d1") }.flatten(), events)
    }

    /** A deadline's page: the moved note, the progress card, every field row and the scope, drawn whole and reachable. */
    @Test fun aDeadlineStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { DeadlineDetailContent(ready(), "d1", onBack = {}) }) { condition ->
            rule.onNodeWithTag("deadline.back").assertUsable()
            rule.onNodeWithTag("deadline.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("deadline.subtitle").assertTextNotCut()
            for (tag in listOf("name", "dueLine", "moved")) rule.onNodeWithTag("deadline.$tag").performScrollTo().assertUsable().assertTextNotCut()
            rule.onNodeWithTag("deadline.ring").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.progress"))
            rule.onNodeWithTag("deadline.progress").assertUsable()
            rule.assertTextsNotCut("deadline.progress")
            listOf("deadline.due", "deadline.location", "deadline.trade", "deadline.responsible", "deadline.reminder").forEach { row ->
                rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag(row))
                rule.onNodeWithTag(row).assertUsable()
                rule.assertTextsNotCut(row)
            }
            rule.assertTextsNotCut("deadline.fields")
            if (condition.dark) rule.textOf("deadline.location").assertStandsOutInDark()
            rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.scope"))
            rule.onNodeWithTag("deadline.scope").assertUsable().assertTextNotCut()
        }
    }
}
