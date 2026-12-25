package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    private fun contract(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    /** Whether "Generate Timesheet" can be pressed, and the line that says why not, after a change too: the contract's (1.181.0, P765). */
    @Test fun theButtonAndItsLineAreTheContracts() = runTest {
        val calls = contract("timesheetGenerateButton")
        assertTrue("entries: ${calls.size}", calls.size >= 11)
        for (call in calls) {
            val input = call.getValue("args").jsonArray.single().jsonObject
            val expected = call.getValue("expected").jsonObject
            fun on(key: String) = input.getValue(key).jsonPrimitive.boolean
            assertEquals(
                call.getValue("name").jsonPrimitive.content, TimesheetGenerateButton(expected.getValue("enabled").jsonPrimitive.boolean, expected.text("reason")),
                engine.timesheetGenerateButton(on("signed"), on("lineManagerSigns"), on("signedOff"), input.text("loadingText"), on("beingRebuilt"), input["change"] as? JsonObject),
            )
        }
    }

    /** On a sheet that is not signed off and never changed, the line is the contract's four of `timesheetGenerateLockedText`. */
    @Test fun theLineUnderTheGreyButtonIsTheContracts() = runTest {
        val calls = contract("timesheetGenerateLockedText")
        assertEquals(4, calls.size)
        for (call in calls) {
            val input = call.getValue("input").jsonObject
            assertEquals(
                call.getValue("name").jsonPrimitive.content, call.getValue("expected").jsonPrimitive.content,
                engine.timesheetGenerateButton(
                    signed = input.getValue("signed").jsonPrimitive.boolean, lineManagerSigns = input.getValue("lineManagerSigns").jsonPrimitive.boolean,
                    signedOff = false, loadingText = null, beingRebuilt = false, change = null,
                )!!.reason,
            )
        }
    }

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
}
