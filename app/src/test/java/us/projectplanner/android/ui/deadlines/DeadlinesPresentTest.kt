package us.projectplanner.android.ui.deadlines

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.DeadlineLink
import us.projectplanner.android.data.DeadlineLinks
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.DeadlineHistoryLine
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.rulebook.text

/** `deadlineList`'s own answers ([DeadlinesPageCanned]) reach the page as given: order, sections, words, timeline. */
class DeadlinesPresentTest {
    private val page = DeadlinesPageCanned()
    private val state = page.state

    private suspend fun ready(name: String, chosen: DeadlineListChoices? = null, canManage: Boolean = true) =
        DeadlinesViewModel.present(state.copy(canManage = canManage), chosen) { _, _ -> page.list(name) } as DeadlinesUi.Ready

    /** The rulebook's moved note reaches the card and the detail as given (`deadlineMovedNote`, iOS `DLDeadline.movedNote`). */
    @Test fun eachCardCarriesItsOwnNote() = runTest {
        val ui = ready("all")
        assertEquals("Moved 3 days from 5 Jan", ui.all.first { it.id == "D-1" }.movedNote)
        assertEquals("", ui.all.first { it.id == "D-2" }.movedNote)
        val cards = ui.list.groups.flatMap { it.cards }.associateBy { it.id }
        assertEquals("Moved 3 days from 5 Jan", cards.getValue("D-1").movedText)
        assertNull(cards.getValue("D-3").movedText)
    }

    /** Its history and what waits on it reach the detail in the rulebook's words and order (1.169.0, P634). */
    @Test fun historyAndWhatWaitsReachTheDetail() = runTest {
        val history = listOf(
            DeadlineHistoryLine("H-2", "Moved 3 days from 5 Jan → 8 Jan · Weather", "Mia Manager · 2 Dec, 09:00", "rescheduled"),
            DeadlineHistoryLine("H-1", "Created, due 5 Jan", "Mia Manager · 1 Dec, 09:00", "created"),
        )
        val links = DeadlineLinks(before = listOf(DeadlineLink("D-3", "Steels", "Due in 3 days", "20 Dec")), after = listOf(DeadlineLink("D-2", "Second fix", "No due date", opens = true)))
        val given = state.copy(rows = state.rows.map { if (it.item.text("id") == "D-1") it.copy(history = history, links = links) else it })
        val ui = DeadlinesViewModel.present(given, null) { _, _ -> page.list("all") } as DeadlinesUi.Ready
        val shown = ui.all.first { it.id == "D-1" }
        assertEquals(history, shown.history)
        assertEquals("what it waits on itself, and what waits on it (known issue #603)", links, shown.links)
        assertEquals("none of its own", emptyList<DeadlineHistoryLine>() to DeadlineLinks(), ui.all.first { it.id == "D-2" }.let { it.history to it.links })
    }

    @Test fun theSectionsAndTheirOrderAreTheAnswers() = runTest {
        val list = ready("all").list
        assertEquals(page.list("all").text("summary"), list.summary)
        assertEquals(listOf("overdue", "later", "completed"), list.groups.map { it.id })
        assertEquals(listOf(false, false, true), list.groups.map { it.canCollapse })
        assertEquals("the edge is the rulebook's colour or none", listOf("red", "amber", null), listOf("D-3", "D-1", "D-5").map { id -> list.groups.flatMap { it.cards }.first { it.id == id }.edge })
        val blocked = list.groups[0].cards.single()
        assertEquals("Crane not booked" to true, blocked.blockedReason to blocked.critical)
        val first = list.groups[1].cards.first { it.id == "D-1" }
        assertEquals(listOf("Ground Floor", "Plant deck", "Lift 2") to "Joinery", first.floors to first.trade)
        assertEquals(listOf("OO", "GP"), first.initials)
        assertEquals("behindPace", first.status)
        // A finished one shows the day it was finished.
        assertEquals("Wed 9 Dec" to true, list.groups[2].cards.single().let { it.dayText to it.done })
    }

    /** A deadline with no due date is passed on as having none: no day is made up for it. */
    @Test fun aMissingDueDateStaysMissing() = runTest {
        val ui = ready("all")
        assertEquals("", ui.all.first { it.id == "D-2" }.dueDay)
        assertEquals("", ui.list.groups.flatMap { it.cards }.first { it.id == "D-2" }.dayText)
        assertNull("not on the timeline", ui.list.timeline.rows.firstOrNull { it.id == "D-2" })
    }

    @Test fun oneOutsideTheSixWeeksIsListedWithNoBar() = runTest {
        val timeline = ready("all").list.timeline
        val far = timeline.rows.first { it.id == "D-5" }
        assertNull(far.barFrom)
        assertNull(far.barDays)
        assertEquals("Tue 1 Jun", far.whenText)
        val near = timeline.rows.first { it.id == "D-1" }
        assertEquals(0f to 23f, near.barFrom to near.barDays)
        assertEquals(6, timeline.weeks.size)
        assertNull(timeline.empty)
        assertEquals("Nothing to plot", ready("none").list.timeline.empty?.title)
    }

    @Test fun theEmptyWordsAndTheirButtonAreTheAnswers() = runTest {
        assertEquals("clearFilters" to "Clear filters", ready("search").list.empty!!.let { it.action to it.actionLabel })
        assertEquals(DeadlineEmptyUi("Nothing overdue", "Nothing matches this filter right now. Switch back to All to see the full programme.", null, null), ready("overdueNone").list.empty)
        assertEquals("add" to "Add deadline", ready("none").list.empty!!.let { it.action to it.actionLabel })
        assertEquals("Deadlines assigned to you on this project will show here.", ready("noneForOperative", canManage = false).list.empty!!.message)
    }

    /** Whether deadlines can be added and changed is the rulebook's answer the page was read with (`canManageDeadlines`). */
    @Test fun whoMayChangeThemIsTheAnswer() = runTest {
        assertEquals(listOf(true, false), listOf(true, false).map { ready("all", canManage = it).canManage })
    }

    /** Until something is chosen the list is asked with `DEADLINE_NO_FILTERS`; then with exactly what was chosen. */
    @Test fun theListIsAskedWithWhatWasChosen() = runTest {
        val asked = mutableListOf<DeadlineListChoices>()
        val chosen = state.words.noFilters.copy(tab = "overdue", trade = "Joinery", criticalOnly = true, grouping = "location", sort = "trade")
        listOf(null, chosen).forEach { choices ->
            DeadlinesViewModel.present(state, choices) { shown, given -> assertEquals(state, shown); asked += given; page.list("all") }
        }
        assertEquals(listOf(state.words.noFilters, chosen), asked)
        val filters = ready("oneTrade", chosen).list.filters
        assertEquals(2, filters.count)
        assertEquals("location" to "trade", filters.grouping to filters.sort)
        assertEquals("the tab, the grouping and the order stay", state.words.noFilters.copy(tab = "overdue", grouping = "location", sort = "trade"), filters.cleared())
    }

    /** Each trade is one choice whatever its capitals; the one in use is ticked as the list spells it (`tradeValue`, 1.187.0). */
    @Test fun theTradeInUseIsTheListsOwnSpelling() = runTest {
        val filters = ready("oneTrade", state.words.noFilters.copy(trade = "joinery")).list.filters
        assertEquals(listOf("All trades", "General", "Joinery"), filters.trades)
        assertEquals("Joinery" to 1, filters.tradeValue to filters.count)
    }

    @Test fun withoutAnAnswerThePageSaysSo() = runTest {
        assertEquals(DeadlinesUi.RulesUnavailable, DeadlinesViewModel.present(state, null) { _, _ -> null })
        // Half an answer is no answer: nothing is filled in.
        listOf("summary", "groups", "timeline", "tabs", "filtersActive", "responsibleValue", "tradeValue").forEach { missing ->
            assertEquals(missing, DeadlinesUi.RulesUnavailable, DeadlinesViewModel.present(state, null) { _, _ -> JsonObject(page.list("all") - missing) })
        }
        assertEquals(DeadlinesUi.RulesUnavailable, DeadlinesViewModel.present(DeadlinesState.RulesUnavailable, null) { _, _ -> page.list("all") })
        assertEquals(DeadlinesUi.NotFound, DeadlinesViewModel.present(DeadlinesState.NotFound, null) { _, _ -> page.list("all") })
    }

    // MARK: - The detail's attachment

    private fun row(vararg item: Pair<String, String>) = state.rows.first { it.item.text("id") == "D-5" }
        .let { it.copy(copy = DeadlineCopy(JsonObject(mapOf("id" to JsonPrimitive("d1"), "title" to JsonPrimitive("1st fix")) + item.associate { (k, v) -> k to JsonPrimitive(v) }), it.copy.raw)) }

    /** The reader's attachment fields and the rulebook's link reach the card as given (iOS `attachmentCard`). */
    @Test fun theAttachmentReachesTheCard() {
        val card = DeadlineCardUi.from(row("fileURL" to "https://files.test/a.pdf", "fileName" to "a.pdf", "siteAuditId" to "a1", "siteAuditTitle" to "Walk").copy(fileLink = "https://files.test/a.pdf"))
        assertEquals("https://files.test/a.pdf", card.fileRef)
        assertEquals("https://files.test/a.pdf", card.fileLink)
        assertEquals("a.pdf", card.fileName)
        assertEquals("a1", card.siteAuditId)
        assertEquals("Walk", card.siteAuditTitle)
        assertTrue(card.hasFile && card.hasAttachment)
    }

    @Test fun aRefusedLinkKeepsTheStoredReferenceForTheReportOnly() {
        val card = DeadlineCardUi.from(row("fileURL" to "javascript:alert(1)").copy(fileLink = null))
        assertEquals("javascript:alert(1)", card.fileRef)
        assertNull(card.fileLink)
        assertTrue(card.hasFile)
    }

    /** The badge beside PROGRESS is the stored status (iOS `live.status.label`), never the worked-out one. */
    @Test fun theStoredStatusReachesTheCard() {
        val card = DeadlineCardUi.from(row("status" to "inProgress").copy(storedStatusLabel = "In progress"))
        assertEquals("inProgress" to "In progress", card.storedStatus to card.storedStatusLabel)
        assertEquals("" to "", DeadlineCardUi.from(row()).let { it.storedStatus to it.storedStatusLabel })
    }

    @Test fun noAttachment() {
        val card = DeadlineCardUi.from(row())
        assertNull(card.fileRef)
        assertNull(card.siteAuditId)
        assertFalse(card.hasAttachment)
    }
}
