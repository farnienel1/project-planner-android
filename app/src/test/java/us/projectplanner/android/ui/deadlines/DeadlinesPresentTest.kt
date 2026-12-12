package us.projectplanner.android.ui.deadlines

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.DeadlineRow
import us.projectplanner.android.data.DeadlinesState

/** The rulebook's moved note reaches the card and the detail as given (`deadlineMovedNote`, iOS `DLDeadline.movedNote`). */
class DeadlinesPresentTest {
    private fun row(id: String, moved: String) = DeadlineRow(
        item = JsonObject(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive(id))),
        display = JsonObject(mapOf("group" to JsonPrimitive("thisWeek"), "tabs" to JsonArray(listOf(JsonPrimitive("all"))))),
        dueDay = "Fri 4 Dec 2026",
        startDay = "",
        movedNote = moved,
    )

    private val state = DeadlinesState.Ready(
        job = JsonObject(mapOf("collection" to JsonPrimitive("projects"))),
        rows = listOf(row("moved", "Moved 3 days from 1 Dec"), row("never", "")),
        counts = mapOf("all" to 2),
        tabs = listOf("all" to "All"),
        groups = listOf("thisWeek" to "This week"),
        summary = "",
        fromCache = false,
        failedSources = 0,
    )

    @Test fun eachCardCarriesItsOwnNote() {
        val ui = DeadlinesViewModel.present(state, null) as DeadlinesUi.Ready
        assertEquals(listOf("Moved 3 days from 1 Dec", ""), ui.all.map { it.movedNote })
        assertEquals(listOf("Moved 3 days from 1 Dec", ""), ui.groups.single().second.map { it.movedNote })
    }

    /** The reader's attachment fields and the rulebook's link reach the card as given (iOS `attachmentCard`). */
    @Test fun theAttachmentReachesTheCard() {
        val item = JsonObject(
            mapOf(
                "id" to JsonPrimitive("d1"), "title" to JsonPrimitive("1st fix"),
                "fileURL" to JsonPrimitive("https://files.test/a.pdf"), "fileName" to JsonPrimitive("a.pdf"),
                "siteAuditId" to JsonPrimitive("a1"), "siteAuditTitle" to JsonPrimitive("Walk"),
            ),
        )
        val card = DeadlineCardUi.from(row("d1", "").copy(item = item, fileLink = "https://files.test/a.pdf"))
        assertEquals("https://files.test/a.pdf", card.fileRef)
        assertEquals("https://files.test/a.pdf", card.fileLink)
        assertEquals("a.pdf", card.fileName)
        assertEquals("a1", card.siteAuditId)
        assertEquals("Walk", card.siteAuditTitle)
        assertTrue(card.hasFile && card.hasAttachment)
    }

    @Test fun aRefusedLinkKeepsTheStoredReferenceForTheReportOnly() {
        val item = JsonObject(mapOf("id" to JsonPrimitive("d1"), "fileURL" to JsonPrimitive("javascript:alert(1)")))
        val card = DeadlineCardUi.from(row("d1", "").copy(item = item, fileLink = null))
        assertEquals("javascript:alert(1)", card.fileRef)
        assertNull(card.fileLink)
        assertTrue(card.hasFile)
    }

    @Test fun noAttachment() {
        val card = DeadlineCardUi.from(row("d1", ""))
        assertNull(card.fileRef)
        assertNull(card.siteAuditId)
        assertFalse(card.hasAttachment)
    }
}
