package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The sub contractor document wrappers (SubcontractorDocumentRules.kt, parity A46, wave 6 slice 4a) answer from the real
 * packed rulebook: RULEBOOK §30 (kinds, labels, parsing, the expiry wording, the Storage path, the three list builders)
 * and §24 (`fileDeletePermission`). Each expected value is what the packed `canonical-business.js` 1.122.2 answered
 * under node. iOS twin: `Rulebook+SubcontractorDocuments.swift`.
 */
@RunWith(AndroidJUnit4::class)
class SubcontractorDocumentRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val path = "organizations/orgA/subcontractors/s1/documents/u1_1700000000000.pdf"

    private val stored = obj(
        """{"name":"Acme","documents":{"insurance":[{"id":"a","path":"$path","name":"Cover.pdf","contentType":"application/pdf",
           "sizeBytes":10,"uploadedAtMs":1700000000000,"uploadedBy":"u1","expiresOn":"2027-01-01"}],"rams":[]}}""",
    )

    @Test fun kindsLabelsAndWordsAreTheRulebooks() = runTest {
        assertEquals(listOf("insurance", "rams"), engine.subcontractorDocumentKinds())
        assertEquals(mapOf("insurance" to "Insurance", "rams" to "RAMS"), engine.subcontractorDocumentLabels())
        assertEquals("No documents uploaded yet.", engine.textConstant("SUBCONTRACTOR_DOCUMENTS_EMPTY_TEXT"))
        assertEquals("Expiry date (optional)", engine.textConstant("SUBCONTRACTOR_DOCUMENT_EXPIRY_LABEL"))
        assertEquals(
            "A subcontractor can hold up to 20 documents of each kind. Remove an old one first.",
            engine.textConstant("SUBCONTRACTOR_DOCUMENTS_FULL_MESSAGE"),
        )
        assertEquals("Removed from this list. The file itself is kept so an admin can restore it.", engine.textConstant("FILE_KEPT_ON_REMOVE_COPY"))
    }

    @Test fun documentsAreParsedAndAnotherFirmsFileIsDropped() = runTest {
        val withStray = obj(
            """{"documents":{"insurance":[{"id":"a","path":"$path","name":"Cover.pdf","contentType":"application/pdf","uploadedAtMs":1700000000000,
               "uploadedBy":"u1","expiresOn":"2027-01-01"},{"id":"b","path":"organizations/orgA/subcontractors/s2/documents/u1_1.pdf"}]}}""",
        )
        val parsed = engine.parseSubcontractorDocuments("s1", withStray, "orgA")!!
        assertEquals(
            listOf(SubcontractorDocument("a", path, "Cover.pdf", "application/pdf", 1_700_000_000_000, "u1", "2027-01-01")),
            parsed["insurance"],
        )
        assertEquals(emptyList<SubcontractorDocument>(), parsed["rams"])
    }

    @Test fun theExpiryIsWordedOnTheOrganisationsDay() = runTest {
        // 11 Dec 2026 noon UTC.
        val now = 1_797_000_000_000L
        assertEquals(SubcontractorDocumentExpiry("none", "No expiry"), engine.subcontractorDocumentExpiryState(null, now, "Europe/London"))
        assertEquals(SubcontractorDocumentExpiry("expired", "Expired"), engine.subcontractorDocumentExpiryState("2026-01-01", now, "Europe/London"))
        assertEquals(SubcontractorDocumentExpiry("expiringSoon", "Expires in 21 days"), engine.subcontractorDocumentExpiryState("2027-01-01", now, "Europe/London"))
        assertEquals(SubcontractorDocumentExpiry("valid", "Expires 3 Mar 2027"), engine.subcontractorDocumentExpiryState("2027-03-03", now, "Europe/London"))
        assertEquals("3 Mar 2027", engine.subcontractorDocumentExpiryDateText("2027-03-03"))
        assertEquals("", engine.subcontractorDocumentExpiryDateText("2027-02-30"))
    }

    @Test fun theStoragePathIsTheFirmsOwnFolder() = runTest {
        assertEquals(
            "organizations/orgA/subcontractors/s1/documents/u1_5.pdf",
            engine.subcontractorDocumentStoragePath("orgA", "s1", "u1", 5, "PDF")!!.value,
        )
        assertNull(engine.subcontractorDocumentStoragePath("orgA", "s/1", "u1", 5, "pdf")!!.value)
    }

    @Test fun addingKeepsTheStoredListAndRefusesTheTwentyFirst() = runTest {
        val newPath = "organizations/orgA/subcontractors/s1/documents/u1_1700000001000.jpg"
        val added = engine.subcontractorDocumentAddWriteFields(stored, "insurance", "s1", "orgA", newPath, "Site.jpg", "image/jpeg", 3, 1_700_000_001_000, "u1", null)!!
        assertEquals("added", added.outcome)
        assertEquals("documents.insurance", added.write!!.fieldPath)
        assertEquals(2, added.write!!.value.size)
        assertEquals(stored["documents"]!!.jsonObject["insurance"]!!, JsonArray(added.write!!.value.take(1)))
        val again = engine.subcontractorDocumentAddWriteFields(stored, "insurance", "s1", "orgA", path, "Cover.pdf", "application/pdf", 10, 1_700_000_000_000, "u1", null)!!
        assertEquals("alreadyLinked", again.outcome)
        assertNull(again.write)
        val full = obj(
            """{"documents":{"rams":[${(1..20).joinToString(",") { """{"id":"r$it","path":"organizations/orgA/subcontractors/s1/documents/u1_$it.pdf"}""" }}]}}""",
        )
        val refused = engine.subcontractorDocumentAddWriteFields(full, "rams", "s1", "orgA", newPath, "Site.jpg", "image/jpeg", 3, 1_700_000_001_000, "u1", null)!!
        assertEquals("refused", refused.outcome)
        assertNull(refused.write)
    }

    @Test fun expiryAndRemoveChangeOneEntry() = runTest {
        val changed = engine.subcontractorDocumentExpiryWriteFields(stored, "insurance", "s1", "a", "2027-02-02")!!
        assertEquals("changed", changed.outcome)
        assertEquals("2027-02-02", (changed.write!!.value.single() as JsonObject).text("expiresOn"))
        assertEquals("unchanged", engine.subcontractorDocumentExpiryWriteFields(stored, "insurance", "s1", "a", "2027-01-01")!!.outcome)
        assertEquals("missing", engine.subcontractorDocumentExpiryWriteFields(stored, "insurance", "s1", "zz", null)!!.outcome)
        assertEquals("invalid", engine.subcontractorDocumentExpiryWriteFields(stored, "insurance", "s1", "a", "31/12/2027")!!.outcome)
        val removed = engine.subcontractorDocumentRemoveWriteFields(stored, "insurance", "s1", "a")!!
        assertEquals(path, removed.removedPath)
        assertEquals(SubcontractorDocumentWrite("documents.insurance", JsonArray(emptyList())), removed.write)
        val gone = engine.subcontractorDocumentRemoveWriteFields(stored, "insurance", "s1", "zz")!!
        assertNull(gone.write)
        assertNull(gone.removedPath)
    }

    @Test fun onlyAnAdminOrTheUploaderInTheUndoWindowDeletesTheFile() = runTest {
        val manager = obj("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")
        val admin = obj("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false}""")
        assertEquals(true, engine.fileDeletePermission(path, "orgA", "u1", manager, 1_700_000_060_000, 1_700_000_000_000))
        assertEquals(false, engine.fileDeletePermission(path, "orgA", "u1", manager, 1_700_000_000_000 + 16 * 60_000, 1_700_000_000_000))
        assertEquals(false, engine.fileDeletePermission(path, "orgA", "u2", manager, 1_700_000_060_000, 1_700_000_000_000))
        assertEquals(true, engine.fileDeletePermission(path, "orgA", "u2", admin, 1_800_000_000_000, null))
        assertEquals(false, engine.fileDeletePermission(path, "orgB", "u2", admin, 1_800_000_000_000, null))
    }
}
