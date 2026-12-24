package us.projectplanner.android.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import java.io.File

/** The qualifications form's unsaved presses ([QualificationsDraft], parity A59): what shows, and what a save sends. */
class QualificationsDraftTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })
    private val stored = listOf(
        MyQualification(obj("id" to "Q2", "name" to "IPAF"), null),
        MyQualification(obj("id" to "Q1", "name" to "CSCS", "certificateUrl" to "https://files.test/c.pdf"), "2027-01-01"),
    )
    private val firstAid = QualificationRecord("Q3", obj("name" to "First aid"), obj("name" to "First aid"))
    private val cscs = QualificationRecord("Q1", obj("name" to "CSCS"), obj("name" to "CSCS"))
    private val file = UploadSource(File("card.pdf"), "card.pdf", null, photo = false)

    @Test fun theStoredRowsShowByName() {
        val rows = QualificationsDraft().rows(stored)
        assertEquals(listOf("CSCS", "IPAF"), rows.map { it.name })
        assertEquals(listOf("2027-01-01", null), rows.map { it.expiryDayKey })
        assertEquals(listOf("https://files.test/c.pdf", null), rows.map { it.certificateUrl })
        assertFalse(QualificationsDraft().hasChanges)
    }

    /** "Filter list": the rulebook says which names match; the list keeps its own order, and no answer is no list. */
    @Test fun theListIsFilteredByTheRulebooksSearch() = runBlocking {
        val rows = QualificationsDraft().toggle(firstAid).rows(stored)
        var asked: JsonArray? = null
        val engine = CannedEngine(mapOf(
            "QUALIFICATION_FILTER_ALL" to { _ -> JsonPrimitive("All") },
            // Canned best first: IPAF (2) before CSCS (0).
            "rankQualificationRecords" to { a -> asked = a; JsonArray(listOf(2, 0).map { JsonObject(mapOf("index" to JsonPrimitive(it), "score" to JsonPrimitive(1))) }) },
        ))
        assertEquals(listOf("CSCS", "IPAF"), engine.qualificationsFiltered(rows, "s")?.map { it.name })
        assertEquals(JsonPrimitive("s"), asked?.get(0))
        assertEquals(JsonArray(listOf("CSCS", "First aid", "IPAF").map { obj("name" to it) }), asked?.get(1))
        val silent = CannedEngine(emptyMap())
        assertEquals(rows, silent.qualificationsFiltered(rows, " "))
        assertEquals(null, silent.qualificationsFiltered(rows, "s"))
    }

    @Test fun onePickedShowsAtOnceAndPickedAgainIsForgotten() {
        val draft = QualificationsDraft().toggle(firstAid).setExpiry("Q3", "2028-01-01", null)
        assertEquals(listOf("CSCS", "First aid", "IPAF"), draft.rows(stored).map { it.name })
        assertEquals(listOf("Q3"), draft.changes.added.map { it.id })
        assertFalse(draft.toggle(firstAid).hasChanges)
    }

    @Test fun oneTakenOffTakesItsDateAndFileAndComesBackEmpty() {
        val off = QualificationsDraft().setExpiry("Q1", "2029-01-01", "2027-01-01").attach("Q1", file).remove("Q1")
        assertEquals(listOf("IPAF"), off.rows(stored).map { it.name })
        assertEquals(QualificationChanges(removed = setOf("Q1")), off.changes)
        assertTrue(off.pending.isEmpty())
        val back = off.toggle(cscs)
        val row = back.rows(stored).first { it.id == "Q1" }
        assertEquals(null to null, row.expiryDayKey to row.certificateUrl)
        assertEquals(setOf("Q1"), back.changes.removed)
        // The old date is a new choice now, as the save clears it first.
        assertEquals(mapOf<String, String?>("Q1" to "2027-01-01"), back.setExpiry("Q1", "2027-01-01", "2027-01-01").changes.expiry)
    }

    @Test fun aDatePutBackIsNothingToSave() {
        val changed = QualificationsDraft().setExpiry("Q1", null, "2027-01-01")
        assertEquals(null, changed.rows(stored).first().expiryDayKey)
        assertTrue(changed.hasChanges)
        assertFalse(changed.setExpiry("Q1", "2027-01-01", "2027-01-01").hasChanges)
    }

    @Test fun removingACertificateTakesThePickedFileAndTheStoredLink() {
        val draft = QualificationsDraft().attach("Q1", file).removeCertificate("Q1", stored = true)
        assertEquals(null to null, draft.rows(stored).first().let { it.certificateUrl to it.pending })
        assertEquals(setOf("Q1"), draft.changes.removedCertificates)
        assertFalse(QualificationsDraft().attach("Q2", file).removeCertificate("Q2", stored = false).hasChanges)
    }

    @Test fun afterTheSaveOnlyTheFilesAreLeft() {
        val draft = QualificationsDraft().toggle(firstAid).attach("Q3", file).saved()
        assertTrue(draft.changes.isEmpty)
        assertTrue(draft.hasChanges)
        assertFalse(draft.uploaded("Q3").hasChanges)
    }
}
