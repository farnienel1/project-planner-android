package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The insurance & accreditations write wrappers (`OrgComplianceWriteRules.kt`, RULEBOOK §31) answer from the real
 * rulebook with the cases of iOS `OrgComplianceTests` / web `orgCompliance.test.ts`: the form check, the object path and
 * stored name, each section builder through `orgComplianceMergePayload`, the linked check and the zip's names and limits.
 */
@RunWith(AndroidJUnit4::class)
class OrgComplianceWriteRulesTest {
    private val engine get() = TestEngine.engine
    private val org = "org1"
    private val today = "2026-12-11"
    private val docPath = "organizations/org1/compliance/u1_1000.pdf"
    private val details = OrgComplianceDetails("public_liability", "PL 2026", "Aviva", "P-1", "10,000,000", "2027-03-31")
    private val file = OrgComplianceFile(docPath, "PL.pdf", "application/pdf", 123, 1_000, "u1")

    private fun list(payload: JsonObject?, section: String = "insurance"): JsonArray =
        payload!!["documents"]!!.jsonObject[section]!!.jsonArray

    @Test fun theFormCheck() = runTest {
        assertEquals(Answered<String>(null), engine.orgComplianceDetailsError("insurance", details, today))
        assertEquals("Enter a name.", engine.orgComplianceDetailsError("insurance", details.copy(title = " "), today)?.value)
        assertEquals("Choose a document type.", engine.orgComplianceDetailsError("insurance", details.copy(docType = "niceic"), today)?.value)
        assertEquals("Enter the cover as a whole amount, or leave it empty.", engine.orgComplianceDetailsError("insurance", details.copy(coverAmount = "1.5"), today)?.value)
        assertEquals("The expiry date can be at most 10 years ahead.", engine.orgComplianceDetailsError("insurance", details.copy(expiresOn = "2037-12-12"), today)?.value)
        // Only insurance takes a cover: trade ignores it.
        assertEquals(Answered<String>(null), engine.orgComplianceDetailsError("trade", details.copy(docType = "niceic", coverAmount = "abc"), today))
    }

    @Test fun pathNameAndTypeLabel() = runTest {
        assertEquals("organizations/org1/compliance/u1_5.pdf", engine.orgComplianceStoragePath(org, "u1", 5, "PDF")?.value)
        assertEquals(Answered<String>(null), engine.orgComplianceStoragePath("bad/org", "u1", 5, "pdf"))
        assertEquals("Site.jpg", engine.orgComplianceFileName("Site.heic", "organizations/org1/compliance/u1_5.jpg"))
        assertEquals("Public liability", engine.orgComplianceDocTypeLabel("insurance", "public_liability"))
        assertEquals("old_type", engine.orgComplianceDocTypeLabel("insurance", "old_type"))
        assertEquals("31 Mar 2027", engine.orgComplianceExpiryDayText("2027-03-31"))
    }

    @Test fun addBuildsTheListFromTheStoredDocumentAsAMergePayload() = runTest {
        val first = engine.orgComplianceAddWriteFields(null, "insurance", org, today, details, file)!!
        assertEquals("added", first.outcome)
        val entry = list(first.payload).single().jsonObject
        assertEquals(10_000_000L, entry["coverAmount"]!!.jsonPrimitive.content.toLong())
        assertEquals(docPath, entry["path"]!!.jsonPrimitive.content)
        assertEquals("u1", entry["updatedBy"]!!.jsonPrimitive.content)
        // A second add keeps the first entry (built from the stored copy).
        val second = engine.orgComplianceAddWriteFields(first.payload, "insurance", org, today, details, file.copy(path = "organizations/org1/compliance/u1_2000.pdf"))!!
        assertEquals(2, list(second.payload).size)
        // The same file again: already linked, nothing written.
        val again = engine.orgComplianceAddWriteFields(first.payload, "insurance", org, today, details, file)!!
        assertEquals("alreadyLinked", again.outcome)
        assertNull(again.payload)
        // A bad detail: invalid, with the form's words.
        val bad = engine.orgComplianceAddWriteFields(null, "insurance", org, today, details.copy(title = ""), file)!!
        assertEquals("invalid", bad.outcome)
        assertEquals("Enter a name.", bad.error)
    }

    @Test fun updateReplaceAndRemove() = runTest {
        val stored = engine.orgComplianceAddWriteFields(null, "insurance", org, today, details, file)!!.payload!!
        val id = list(stored).single().jsonObject["id"]!!.jsonPrimitive.content

        val unchanged = engine.orgComplianceUpdateWriteFields(stored, "insurance", org, id, today, details, details, 2_000, "u2")!!
        assertEquals("unchanged", unchanged.outcome)
        assertNull(unchanged.payload)
        val changed = engine.orgComplianceUpdateWriteFields(stored, "insurance", org, id, today, details.copy(title = "PL 2027"), details, 2_000, "u2")!!
        assertEquals("changed", changed.outcome)
        assertEquals("PL 2027", list(changed.payload).single().jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals("u2", list(changed.payload).single().jsonObject["updatedBy"]!!.jsonPrimitive.content)
        val missing = engine.orgComplianceUpdateWriteFields(stored, "insurance", org, "nope", today, details, details, 2_000, "u2")!!
        assertEquals("missing", missing.outcome)
        assertEquals("This document was removed on another device.", missing.error)

        val newFile = file.copy(path = "organizations/org1/compliance/u1_3000.jpg", fileName = "PL.jpg", contentType = "image/jpeg")
        val replaced = engine.orgComplianceReplaceWriteFields(stored, "insurance", org, id, today, details, details, newFile)!!
        assertEquals("replaced", replaced.outcome)
        assertEquals(docPath, replaced.oldPath)
        assertEquals(newFile.path, list(replaced.payload).single().jsonObject["path"]!!.jsonPrimitive.content)
        assertEquals(id, list(replaced.payload).single().jsonObject["id"]!!.jsonPrimitive.content)

        val removed = engine.orgComplianceRemoveWriteFields(stored, "insurance", org, id)!!
        assertEquals(0, list(removed.payload).size)
        assertEquals(docPath, removed.oldPath)
        val gone = engine.orgComplianceRemoveWriteFields(stored, "insurance", org, "nope")!!
        assertNull(gone.payload)
        assertNull(gone.oldPath)
    }

    /** 1.198.0: another admin gave the document a new policy number while the form was open; a new expiry date leaves it. */
    @Test fun anotherAdminsChangeOfTheSameDocumentStays() = runTest {
        val first = engine.orgComplianceAddWriteFields(null, "insurance", org, today, details, file)!!.payload!!
        val entry = list(first).single().jsonObject
        val id = entry["id"]!!.jsonPrimitive.content
        val theirs = JsonObject(entry + ("reference" to JsonPrimitive("P-2")))
        val stored = JsonObject(mapOf("documents" to JsonObject(mapOf("insurance" to JsonArray(listOf(theirs))))))
        val mine = details.copy(expiresOn = "2028-03-31")
        fun kept(plan: OrgComplianceWritePlan?) = list(plan!!.payload).single().jsonObject.let { it["reference"]!!.jsonPrimitive.content to it["expiresOn"]!!.jsonPrimitive.content }

        assertEquals("P-2" to "2028-03-31", kept(engine.orgComplianceUpdateWriteFields(stored, "insurance", org, id, today, mine, details, 2_000, "u2")))
        val newFile = file.copy(path = "organizations/org1/compliance/u1_3000.jpg")
        assertEquals("P-2" to "2028-03-31", kept(engine.orgComplianceReplaceWriteFields(stored, "insurance", org, id, today, mine, details, newFile)))
        assertEquals("nothing changed in the form", "unchanged", engine.orgComplianceUpdateWriteFields(stored, "insurance", org, id, today, details, details, 2_000, "u2")!!.outcome)
    }

    @Test fun linkedCheck() = runTest {
        val stored = engine.orgComplianceAddWriteFields(null, "insurance", org, today, details, file)!!.payload!!
        assertEquals(true, engine.orgCompliancePathLinked(stored, docPath))
        assertEquals(false, engine.orgCompliancePathLinked(stored, "organizations/org1/compliance/other.pdf"))
        assertEquals(false, engine.orgCompliancePathLinked(null, docPath))
    }

    @Test fun zipNamesAndLimits() = runTest {
        assertEquals(listOf("a.pdf", "a (2).pdf", "T_x"), engine.orgComplianceZipEntryNames(listOf("a.pdf" to "A", "a.pdf" to "B", "" to "T/x")))
        val rules = engine.orgComplianceZipRules(today)
        assertNotNull(rules)
        assertEquals("Insurance-and-accreditations-2026-12-11.zip", rules!!.fileName)
        assertEquals(50, rules.maxDocuments)
        assertEquals(200L * 1024 * 1024, rules.maxBytes)
        assertEquals("These documents are too large for one zip (200 MB). Choose fewer.", rules.tooLargeMessage)
    }
}
