package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** What the person's own document asks (OwnTimesheetDocumentRules.kt), answered by the real packed rulebook with web's own examples. */
@RunWith(AndroidJUnit4::class)
class OwnTimesheetDocumentRulesTest {
    private val engine get() = TestEngine.engine
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun list(text: String): JsonArray = Json.parseToJsonElement(text) as JsonArray

    private fun evidence(ms: Int, ext: String = "jpg", type: String = "image/jpeg") =
        """{"path":"organizations/org-145/payeClaims/uidOwner145/uidOwner145_$ms.$ext","name":"receipt-$ms.$ext","kind":"photo","contentType":"$type","auditId":null}"""

    private val sheet = json(
        """{"userId":"uidOwner145",
          "expenseEntries":[
            {"id":"e1","title":"Parking","details":"Car park","jobNumber":"J-2","amount":12,"date":"2026-11-10T10:00:00.000Z","evidence":[${evidence(1)},${evidence(2, "pdf", "application/pdf")}]},
            {"id":"e2","title":"Declined","amount":3,"date":"2026-11-10T10:00:00.000Z","evidence":[${evidence(3)}]}],
          "priceWorkEntries":[
            {"id":"P1","title":"Kitchen","agreedManagerName":"Bea","amount":300,"jobNumber":"","startDate":"2026-11-10T00:00:00.000Z","evidence":[${evidence(5, "heic", "image/heic")}]}]}""",
    )

    /** `timesheetDocumentLines` names a row by its entry; a row of labour, and one with no entry, has no evidence. */
    @Test fun onePagePerPieceOfEvidenceOfTheRowsThatArePrinted() = runTest {
        val entries = engine.parseTimesheetEntries("timesheet_uidOwner145_1793750400", sheet, "Europe/London", "org-145")!!
        val rows = list("""[{"kind":"labour","entryId":null,"amount":100},{"kind":"expense","entryId":"E1","amount":12},{"kind":"priceWork","entryId":"p1","amount":250}]""")
        val pages = engine.timesheetEvidencePages(rows, entries, "GBP")!!
        assertEquals(listOf("image", "pdf", "listed"), pages.map { it.text("drawAs") })
        assertEquals(listOf("Evidence 1 of 2: receipt-1.jpg", "Parking", "Tue 10 Nov"), listOf("evidenceTitle", "itemName", "date").map { pages[0].text(it) })
        assertEquals(listOf("—", "Bea", "£250.00"), listOf("jobNumber", "approvedBy", "amount").map { pages[2].text(it) })
        assertEquals("a declined entry is not on the document", emptyList<JsonObject>(), engine.timesheetEvidencePages(JsonArray(emptyList()), entries, "GBP"))
    }

    /** Someone with an older login: its files are theirs only when that id is given. */
    @Test fun anOlderLoginsFilesCountAsTheirs() = runTest {
        val old = json(sheet.toString().replace("payeClaims/uidOwner145/uidOwner145_1.jpg", "payeClaims/oldLogin/oldLogin_1.jpg"))
        val row = list("""[{"kind":"expense","entryId":"e1","amount":12}]""")
        suspend fun paths(owners: List<String>) =
            engine.timesheetEvidencePages(row, engine.parseTimesheetEntries("timesheet_uidOwner145_1793750400", old, "Europe/London", "org-145", owners)!!, "GBP")!!.map { it.text("path")!!.substringAfterLast('/') }
        assertEquals(listOf("uidOwner145_2.pdf"), paths(emptyList()))
        assertEquals(listOf("oldLogin_1.jpg", "uidOwner145_2.pdf"), paths(listOf("uidOwner145", "oldLogin")))
    }

    @Test fun aSignedCopyFrozenEmptyIsNotPrinted() = runTest {
        val before = json("""{"isPayeDay":false,"bookingCreatedAt":"2026-11-03T08:00:00Z","bookingUpdatedAt":"2026-11-04T08:00:00Z"}""")
        val after = json("""{"isPayeDay":false,"bookingCreatedAt":"2026-11-12T08:00:00Z","bookingUpdatedAt":"2026-11-12T08:00:00Z"}""")
        // 10 Nov 2026 09:00 UTC, as Firestore stores it.
        val empty = json("""{"weeklyReportOverride":{"lines":[],"approvedAt":{"seconds":1794301200,"nanoseconds":0}}}""")
        assertEquals(true, engine.timesheetSnapshotNeedsRebuild(empty, listOf(before)))
        assertEquals("a booking made later never re-prices it", false, engine.timesheetSnapshotNeedsRebuild(empty, listOf(after)))
        assertEquals(false, engine.timesheetSnapshotNeedsRebuild(json("{}"), listOf(before)))
        assertEquals(false, engine.timesheetSnapshotNeedsRebuild(JsonObject(empty + ("exportedAt" to empty.getValue("weeklyReportOverride").jsonObject.getValue("approvedAt"))), listOf(before)))
    }
}
