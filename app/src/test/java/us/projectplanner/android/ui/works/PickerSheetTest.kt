package us.projectplanner.android.ui.works

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ⚙ My list picker's state: rows from `myWorksPickerRows`, chips from `worksInTab` ids. */
class PickerSheetTest {
    private fun row(id: String, site: String, number: String) = JsonObject(mapOf(
        "job" to JsonObject(mapOf("id" to JsonPrimitive(id), "siteName" to JsonPrimitive(site), "jobNumber" to JsonPrimitive(number))),
        "picked" to JsonPrimitive(false),
    ))

    @Test fun aRowShowsTheSiteNameElseTheJobNumber() {
        assertEquals("Acme Street", PickerRow.from(row("j1", "Acme Street", "P-1"))?.title)
        assertEquals("P-2", PickerRow.from(row("j2", "", "P-2"))?.title)
        assertNull(PickerRow.from(JsonObject(mapOf("picked" to JsonPrimitive(true)))))
    }

    @Test fun ticksCompareIdsAsIosDoes() {
        val sheet = PickerSheet(kind = "projects", ids = listOf("AbC"))
        assertTrue(sheet.isPicked("abc"))
        assertFalse(sheet.isPicked("abd"))
    }

    @Test fun aChipKeepsTheRowsTheRulebookPutsInIt() {
        val rows = listOfNotNull(PickerRow.from(row("J1", "A", "1")), PickerRow.from(row("j2", "B", "2")))
        val sheet = PickerSheet(kind = "projects", rows = rows, tabIds = mapOf("active" to setOf("j1")))
        assertEquals(listOf("J1", "j2"), sheet.inChip().map { it.id })
        assertEquals(listOf("J1"), sheet.copy(chip = "active").inChip().map { it.id })
        assertTrue(sheet.copy(chip = "completed").inChip().isEmpty())
    }
}
