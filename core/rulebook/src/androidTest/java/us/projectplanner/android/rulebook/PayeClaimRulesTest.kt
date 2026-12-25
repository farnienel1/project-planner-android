package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The PAYE claim and upload wrappers (PayeClaimRules.kt, UploadRules.kt, parity A69) answer from the real packed
 * rulebook: RULEBOOK §26 (who writes and reviews, the form's checks and builders, the review plan, the report) and §24
 * (evidence paths, the undo window, `uploadAllowed`, `photoPrepareRefusal`). Each expected value is what the packed
 * `canonical-business.js` 1.122.2 answered under node.
 */
@RunWith(AndroidJUnit4::class)
class PayeClaimRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private suspend fun person(id: String, data: String): JsonObject =
        JsonObject(engine.parseUserDocument(id, obj(data), null, "Europe/London")!! + ("organizationId" to JsonPrimitive("orgA")))

    private suspend fun me() = person("me", """{"firstName":"Op","surname":"One","email":"o@x.test","role":"operative","employmentType":"paye","assignedManagerUserIds":["m1"]}""")
    private suspend fun manager() = person("m1", """{"firstName":"Man","surname":"Ager","email":"m@x.test","role":"manager","manager":true}""")

    private val photo = obj("""{"path":"organizations/orgA/payeClaims/me/me_1700000000000.jpg","name":"Photo 1","kind":"photo","contentType":"image/jpeg"}""")

    private fun priceWorkDraft(amount: String = "120.5") = obj(
        """{"title":"Tiling","details":"","jobNumber":"J1","startDate":"2026-12-01","endDate":"2026-12-02","approvedByUserId":"m1",
           "amount":"$amount","evidence":[$photo]}""",
    )

    @Test fun onlyThePersonWritesAndTheirLineManagerReviews() = runTest {
        val me = me()
        val m1 = manager()
        assertEquals(true, engine.canWritePayeClaim("me", "me"))
        assertEquals(false, engine.canWritePayeClaim("m1", "me"))
        assertEquals(true, engine.canReviewPayeClaims(m1, me, listOf(me, m1)))
        assertEquals(false, engine.canReviewPayeClaims(me, me, listOf(me, m1)))
    }

    @Test fun approversAreTheOrganisationsManagersAndAdmins() = runTest {
        val me = me()
        val m1 = manager()
        assertEquals(listOf(obj("""{"id":"m1","name":"Man Ager","level":"manager"}""")), engine.priceWorkApproverCandidates(me, listOf(me, m1), "orgA"))
    }

    @Test fun priceWorkIsCheckedBuiltAndEditedByTheRulebook() = runTest {
        val me = me()
        val roster = listOf(me, manager())
        assertNull(engine.priceWorkValidationError(priceWorkDraft(), me, roster, "orgA")!!.value)
        val fields = engine.priceWorkWriteFields("me", priceWorkDraft(), me, roster, "GBP", "orgA")!!.value!!
        assertEquals(JsonPrimitive("me"), fields["userId"])
        assertEquals(JsonPrimitive("Man Ager"), fields["approvedByName"])
        val item = engine.parsePayeClaims("priceWork", listOf(StoredDocument("i1", fields)), "Europe/London", "orgA")!!.single()
        assertEquals(JsonPrimitive("2026-12-02"), engine.payeClaimEditDraft(item)!!["endDate"])
        val change = engine.priceWorkUpdateWriteFields(item, "me", priceWorkDraft("130"), me, roster, "orgA")!!.value!!
        assertEquals(obj("""{"set":{"amount":130},"remove":[]}"""), change)
        assertEquals(true, engine.payeClaimReportReady(listOf(item)))
        assertEquals("J1", engine.priceWorkJobNumberText("J1"))
    }

    /** The contract's own cases ("London, winter"; "New Zealand: next day"): the day and time in the organisation's zone. */
    @Test fun aStampIsTheDayAndTimeInTheOrganisationsZone() = runTest {
        val at = 1_797_861_900_000L // 21 Dec 2026, 14:05 UTC
        assertEquals(listOf("21 Dec 2026, 14:05"), engine.claimEvidencePhotoStampTextEach(listOf(at), "Europe/London"))
        assertEquals(listOf("22 Dec 2026, 03:05"), engine.claimEvidencePhotoStampTextEach(listOf(at), "Pacific/Auckland"))
        assertEquals(emptyList<String>(), engine.claimEvidencePhotoStampTextEach(emptyList(), "Europe/London"))
    }

    @Test fun anExpenseNeedsEvidence() = runTest {
        val draft = obj("""{"title":"Train","date":"2026-12-01","amount":"5","evidence":[]}""")
        assertEquals(engine.textConstant("EXPENSE_EVIDENCE_REQUIRED_MESSAGE"), engine.expenseValidationError(draft, null, null)!!.value)
    }

    @Test fun theReviewPlanAndItsMessage() = runTest {
        val me = me()
        val roster = listOf(me, manager())
        val fields = engine.priceWorkWriteFields("me", priceWorkDraft(), me, roster, "GBP", "orgA")!!.value!!
        val item = engine.parsePayeClaims("priceWork", listOf(StoredDocument("i1", fields)), "Europe/London", "orgA")!!.single()
        val plan = engine.payeClaimReviewWrites(listOf(item), mapOf("i1" to "approved"), emptyList(), "me", listOf("me"), "m1")!!
        assertEquals(JsonPrimitive("Approved 1 of 1."), plan["message"])
        val write = (plan["writes"] as JsonArray).single().jsonObject
        assertEquals(JsonPrimitive("priceWork_i1"), write["docId"])
        assertEquals(JsonPrimitive("m1"), (write["fields"] as JsonObject)["reviewedBy"])
        assertNull(engine.payeClaimReviewOutcomeLabel(null)!!.value)
    }

    @Test fun theReportSnapshotRowsAndEvidencePages() = runTest {
        val me = me()
        val roster = listOf(me, manager())
        val fields = engine.priceWorkWriteFields("me", priceWorkDraft(), me, roster, "GBP", "orgA")!!.value!!
        val item = engine.parsePayeClaims("priceWork", listOf(StoredDocument("i1", fields)), "Europe/London", "orgA")!!.single()
        val snapshot = engine.payeClaimReportSnapshot(
            obj("""{"kind":"priceWork","userId":"me","userName":"Op One","companyName":"Co","currency":"GBP","rangeStart":"2026-11-25","rangeEnd":"2026-12-24","generatedBy":"me"}""")
                .let { JsonObject(it + ("items" to JsonArray(listOf(item)))) },
        )!!
        val stored = JsonObject(snapshot + ("generatedAt" to obj("""{"seconds":1765400000}""")))
        val report = engine.parsePayeClaimReports(listOf(StoredDocument("r1", stored)))!!.single()
        val rows = engine.payeClaimReportRows(report, "Europe/London", null)!!
        assertEquals(JsonPrimitive("Price work report"), rows["documentTitle"])
        assertEquals(JsonPrimitive("£120.50"), rows["totalAmount"])
        assertEquals(JsonPrimitive("10 Dec 2025, 20:53 by Op One"), rows["generated"])
        val page = engine.payeClaimEvidencePages(report)!!.single()
        assertEquals(JsonPrimitive("image"), page["drawAs"])
        assertEquals(JsonPrimitive("Evidence 1 of 1: Photo 1"), page["evidenceTitle"])
        assertEquals(listOf(report), engine.payeClaimReportsOfKind(listOf(report), "priceWork"))
        assertEquals("10 Dec 2025, 20:53 by Op One", engine.reportGeneratedText(1_765_400_000_000, "Europe/London", "me", "me", "Op One", null))
    }

    /** The report PDF's captions and lines, what is said once it is made, and the form's Evidence heading (P92, P94). */
    @Test fun theReportsWordsAreTheRulebooks() = runTest {
        assertEquals(
            PayeClaimReportCaptions("Company", "Name", "Generated", "Period", "Items", "Evidence", "Date", "Job number", "Amount", "Approved by", "Agreed with"),
            engine.payeClaimReportCaptions(),
        )
        assertEquals("The file's page follows.", engine.payeClaimEvidencePagesText(1))
        assertEquals("The file's 3 pages follow.", engine.payeClaimEvidencePagesText(3))
        assertEquals("Report ready. 2 piece(s) of evidence could not be shown in the PDF and are listed instead.", engine.payeClaimReportNotice(pdfMade = true, notDrawn = 2))
        assertEquals("The report was saved but the PDF could not be made.", engine.payeClaimReportNotice(pdfMade = false, notDrawn = 0))
        assertEquals("Evidence (at least one)", engine.claimEvidenceHeadingText("expense"))
        assertEquals("Evidence (optional)", engine.claimEvidenceHeadingText("priceWork"))
        assertEquals(60, engine.priceWorkJobNumberMax())
        assertEquals(listOf("Page 1 of 3", "Page 2 of 3", "Page 3 of 3"), engine.siteAuditReportPageLabels(3))
    }

    /** A self-employed person's entries: each once, from the latest version of its sheet, with files uploaded under an older login. */
    @Test fun aSelfEmployedPersonsClaimsAreTheirTimesheetEntries() = runTest {
        fun sheet(id: String, amount: Int) = StoredDocument(
            id,
            obj(
                """{"userId":"old1","priceWorkEntries":[{"id":"p1","title":"Extra wall","jobNumber":"C646","startDate":{"seconds":1794657600,"nanoseconds":0},"amount":$amount,"managerDecision":"approved",
                "evidence":[{"id":"x1","kind":"photo","name":"Photo 1","path":"organizations/orgA/payeClaims/u1/u1_1700000000000.jpg","contentType":"image/jpeg","size":1000}]}]}""",
            ),
        )
        val stored = listOf(sheet("timesheet_old1_1793491200", 195), sheet("timesheet_old1_1793491200_rev1", 200))
        suspend fun rows(owners: List<String>, start: String = "2026-11-01") =
            engine.timesheetClaimRows(engine.timesheetClaimSheets(stored, "Europe/London", "orgA", owners)!!, "priceWork", start, "2026-11-30")!!
        val row = rows(listOf("old1", "u1")).single()
        assertEquals(listOf("timesheet_old1_1793491200_rev1", "p1", "Extra wall", "C646"), listOf("sheetId", "id", "title", "jobNumber").map(row::text))
        assertEquals(JsonPrimitive(200), row["amount"])
        assertEquals("uploaded under their other login", 1, (row["evidence"] as JsonArray).size)
        assertEquals("not a file of the sheet's owner", 0, (rows(listOf("old1")).single()["evidence"] as JsonArray).size)
        assertEquals("outside the range", emptyList<JsonObject>(), rows(listOf("old1", "u1"), start = "2026-11-15"))
    }

    @Test fun evidencePathsAndTheUndoWindow() = runTest {
        assertEquals("organizations/orgA/payeClaims/me/me_1700000000000.jpg", engine.payeClaimEvidencePath("orgA", "me", 1_700_000_000_000, "jpg")!!.value)
        assertEquals(listOf(photo.text("path")!!), engine.payeClaimEvidenceToDelete(listOf(photo), "orgA", "me", 1_700_000_060_000))
        assertEquals(emptyList<String>(), engine.payeClaimEvidenceToDelete(listOf(photo), "orgA", "me", 1_700_000_000_000 + 16 * 60_000))
        assertEquals(emptyList<String>(), engine.payeClaimEvidenceToDelete(listOf(photo), "orgA", "m1", 1_700_000_060_000))
        assertEquals(listOf(photo), engine.claimEvidenceRemoved(listOf(photo), emptyList()))
        assertEquals(photo, engine.payeClaimEvidenceWriteFields(photo))
        assertEquals(20, engine.payeClaimEvidenceMax())
        assertEquals("2 pieces of evidence", engine.claimEvidenceCountText(2))
    }

    @Test fun uploadsAreCheckedByTheRulebook() = runTest {
        val pdfHead = byteArrayOf(37, 80, 68, 70, 45)
        val ok = engine.uploadAllowed("paye_claim_evidence", "a.pdf", "application/pdf", 1000, pdfHead)!!
        assertEquals(UploadCheck(true, null, null, "application/pdf"), ok)
        val big = engine.uploadAllowed("paye_claim_evidence", "a.pdf", "application/pdf", 11L * 1024 * 1024, pdfHead)!!
        assertEquals("too_large", big.reason)
        assertEquals(engine.uploadRefusalMessage("paye_claim_evidence", "too_large"), big.message)
        val text = engine.uploadAllowed("paye_claim_evidence", "a.txt", null, 5000, byteArrayOf(65, 66))!!
        assertEquals(false, text.allowed)
        assertNotNull(text.message)
        assertEquals("image/jpeg", engine.detectUploadContentType(byteArrayOf(-1, -40, -1, -32))!!.value)
        val png = intArrayOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 0x0f, 0xa0, 0, 0, 0x0b, 0xb8, 8, 2, 0, 0, 0)
        assertEquals(4000 to 3000, engine.imageDimensionsFromHeader(ByteArray(png.size) { png[it].toByte() })!!.value)
        assertNull(engine.photoPrepareRefusal(5000, 4000, 3000)!!.value)
        assertTrue(engine.photoPrepareRefusal(5000, 10000, 6000)!!.value!!.isNotBlank())
        assertTrue(engine.photoPrepareRefusal(41L * 1024 * 1024, null, null)!!.value!!.startsWith("This photo is over 40 MB"))
        assertEquals("", engine.uploadFileExtension("Photo 1"))
        assertEquals("jpg", engine.uploadFileExtension("x.JPG"))
        assertEquals(1024, engine.uploadHeadBytes())
        assertEquals(524288, engine.uploadDimensionHeadBytes())
    }
}
