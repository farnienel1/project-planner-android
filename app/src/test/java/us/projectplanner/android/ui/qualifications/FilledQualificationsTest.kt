package us.projectplanner.android.ui.qualifications

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.MyQualification
import us.projectplanner.android.data.QualificationRecord
import us.projectplanner.android.data.QualificationsDraft
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import java.io.File

/** The qualifications page's unsaved changes after Android closed the app behind the file picker (known issue #810). */
class FilledQualificationsTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })
    private fun card(name: String) = UploadSource(File.createTempFile("certificate", ".pdf").apply { writeText("pdf"); deleteOnExit() }, name, "application/pdf", photo = false)
    private fun again(draft: QualificationsDraft) = readFilled<FilledQualifications>(FilledQualifications.of(draft).asFilled())!!.back()

    @Test fun everyPressAndPickedFileComesBack() {
        val stored = listOf(
            MyQualification(obj("id" to "Q1", "name" to "CSCS", "certificateUrl" to "https://files.test/c.pdf"), "2027-01-01"),
            MyQualification(obj("id" to "Q2", "name" to "IPAF"), null),
            MyQualification(obj("id" to "Q4", "name" to "PASMA"), "2027-02-02"),
        )
        val added = card("first aid.pdf")
        val ipaf = card("ipaf.pdf")
        val draft = QualificationsDraft()
            .toggle(QualificationRecord("Q3", obj("name" to "First aid"), obj("name" to "First aid", "category" to "Safety")))
            .setExpiry("Q3", "2028-03-03", null)
            .attach("Q3", added)
            .attach("Q2", ipaf)
            .setExpiry("Q1", null, "2027-01-01")
            .removeCertificate("Q1", stored = true)
            .remove("Q4")
        assertEquals(draft, again(draft))
        assertEquals("what is shown", draft.rows(stored), again(draft).rows(stored))
        assertEquals("and what a save sends", draft.changes, again(draft).changes)

        // One copy is gone from the phone: only that file is left out.
        ipaf.file.delete()
        assertEquals(setOf("Q3"), again(draft).pending.keys)
        assertEquals(draft.changes, again(draft).changes)
    }

    /** What the page says about a copy gone from the phone: a PDF is not "This photo". */
    @Test fun aMissingPdfIsAFileAndAMissingPhotoAPhoto() {
        val pdf = card("cscs.pdf")
        val photo = UploadSource(File.createTempFile("certificate", ".jpg").apply { writeText("jpg"); deleteOnExit() }, "ipaf.jpg", "image/jpeg", photo = false)
        fun gone(draft: QualificationsDraft) = readFilled<FilledQualifications>(FilledQualifications.of(draft).asFilled())!!.gone
        val both = QualificationsDraft().attach("Q1", pdf).attach("Q2", photo)
        assertEquals(null, gone(both))
        photo.file.delete()
        assertEquals(FilledQualifications.Gone.Photo, gone(both))
        pdf.file.delete()
        assertEquals("one of them a PDF", FilledQualifications.Gone.File, gone(both))
        assertEquals(FilledQualifications.Gone.File, gone(QualificationsDraft().attach("Q1", pdf)))
    }
}
