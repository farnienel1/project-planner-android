package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Review Timesheet's wrappers (TimesheetReviewRules.kt, parity A67) against the real packed rulebook. Every expected
 * value is node's answer from the same `canonical-business.js` (rulebook 1.125.0).
 */
@RunWith(AndroidJUnit4::class)
class TimesheetReviewRulesTest {
    private val engine get() = TestEngine.engine
    private val docId = "timesheet_op1_1764460800"
    private val sheet = objOf(
        """{"userId":"op1","weekStartKey":"2026-11-30","weekEndKey":"2026-12-13",
            "operativeSignedAt":{"seconds":1765540800,"nanoseconds":0},"operativeSignedByName":"Ollie Op","operativeSignatureImageBase64":"iVBORw0K",
            "expenseEntries":[{"id":"exp-1","title":"Parking","details":"NCP","jobNumber":"J-1","amount":12.5,"date":{"seconds":1764936000,"nanoseconds":500000},
              "evidence":[{"path":"organizations/org1/claims/op1/r.jpg","name":"r.jpg","kind":"photo"}],"managerDecision":"declined"}],
            "priceWorkEntries":[{"title":"Extra wall","details":"","jobNumber":"J-2","amount":100,"startDate":{"seconds":1764849600,"nanoseconds":0},"agreedManagerName":"Mia"}]}""",
    )
    private val derivedId = "8B921D55-91C2-86E3-847D-432BA0DEB265"

    @Test fun whoReviewsIsTheRulebooks() = runTest {
        assertEquals(
            true,
            engine.timesheetWriterIsReviewer(objOf(
                """{"writerUserId":"mgr1","subjectUserId":"op1","writerIsAdmin":false,"writerFormerIds":[],"writerAliasIds":["mgr1"],
                    "subjectLineManagerIds":["mgr1"],"roster":[]}""",
            )),
        )
        // Never the subject, even as an admin.
        assertEquals(
            false,
            engine.timesheetWriterIsReviewer(objOf(
                """{"writerUserId":"op1","subjectUserId":"op1","writerIsAdmin":true,"writerFormerIds":[],"writerAliasIds":[],"subjectLineManagerIds":[],"roster":[]}""",
            )),
        )
        val roster = objsOf(
            """[{"id":"op1","assignedManagerUserIds":["mgr1"],"permissionLevel":"operative","role":"operative"},{"id":"mgr1","role":"manager","manager":true}]""",
        )
        assertEquals(listOf("mgr1"), engine.lineManagerIds(roster[0], roster))
    }

    @Test fun signedStatesAreTheRulebooks() = runTest {
        val fields = answered(engine.parseTimesheetStatusFields(sheet))
        assertEquals(true, engine.isTimesheetFullySigned(fields, false))
        assertEquals(true, engine.isTimesheetAwaitingSignOff(fields, true))
        assertEquals(true, engine.timesheetLineReviewActionsAllowed(sheet))
    }

    @Test fun entryIdsAndAmountsAreTheRulebooks() = runTest {
        val row = sheet.getValue("priceWorkEntries").jsonArray[0].jsonObject
        assertEquals(derivedId, engine.timesheetEntryId(docId, "priceWork", 0, row))
        assertEquals(10.56, answered(engine.timesheetEntryEffectiveAmount("edited", 10.555, 12.5)), 0.0)
        assertEquals(0.0, answered(engine.timesheetEntryEffectiveAmount("declined", null, 12.5)), 0.0)
        assertEquals(JsonNull, engine.parseTimesheetEntryReviews(sheet))
    }

    /** Half a penny goes up; 1.005 is just under one, so it does not. */
    @Test fun moneyIsRoundedToPenniesByTheRulebook() = runTest {
        assertEquals(listOf(22.13, 22.14, 1.0, 200.0), listOf(22.125, 22.135, 1.005, 200.0).map { answered(engine.roundPennies(it)) })
    }

    @Test fun reviewWriteFieldsAreTheRulebooks() = runTest {
        val parsed = answered(engine.parseTimesheetEntries(docId, sheet, "Europe/London", "org1"))
        val rows = listOf("priceWorkEntries", "expenseEntries").flatMap { name -> parsed.getValue(name).jsonArray.map { it.jsonObject } }
        val entries = rows.map { row ->
            val approve = row["id"] == JsonPrimitive("exp-1")
            JsonObject(mapOf(
                "id" to row.getValue("id"),
                "amount" to row.getValue("amount"),
                "managerDecision" to if (approve) JsonPrimitive("approved") else row.getValue("managerDecision"),
                "managerRevisedAmount" to JsonNull,
                "reviewFingerprint" to row.getValue("reviewFingerprint"),
            ))
        }
        val write = engine.timesheetEntryReviewWriteFields(sheet, JsonNull, entries, "mgr1", 1765627200000L, exported = false, sheetDocId = docId)
        val priceWorkPrint = """[\"priceWork\",\"Extra wall\",\"\",\"J-2\",\"Mia\",\"\",\"1764849600000\",\"\",\"100.00\",[]]"""
        val expensePrint = """[\"expense\",\"Parking\",\"NCP\",\"J-1\",\"\",\"1764936000000\",\"\",\"\",\"12.50\",[\"organizations/org1/claims/op1/r.jpg\"]]"""
        assertEquals(
            objOf(
                """{"extraEntryReviews.$derivedId":{"decision":"approved","revisedAmount":null,"reviewedAmount":100,"reviewedFingerprint":"$priceWorkPrint",
                      "reviewedByUserId":"mgr1","reviewedAtMs":1765627200000},
                    "extraEntryReviews.exp-1":{"decision":"approved","revisedAmount":null,"reviewedAmount":12.5,"reviewedFingerprint":"$expensePrint",
                      "reviewedByUserId":"mgr1","reviewedAtMs":1765627200000}}""",
            ).let(CanonicalJson::write),
            CanonicalJson.write(write),
        )
    }

    /**
     * Why the inline decision is written with the review (RULEBOOK §8): after an inline ✕, the rulebook's review fields
     * for ✓ alone still read declined (the lower inline decision counts); with the inline decision set to approved too,
     * the entry reads approved. Node: "declined/inline-lower" and "approved/review".
     */
    @Test fun anApprovalAfterAnInlineDeclineNeedsTheInlineDecisionToo() = runTest {
        val stored = objOf(
            """{"userId":"op1","operativeSignedAt":{"seconds":1765540800,"nanoseconds":0},
                "expenseEntries":[{"id":"exp-1","title":"Parking","details":"NCP","jobNumber":"J-1","amount":12.5,"date":{"seconds":1764936000,"nanoseconds":0},"managerDecision":"declined"}]}""",
        )
        val row = answered(engine.parseTimesheetEntries(docId, stored, "Europe/London", "org1")).getValue("expenseEntries").jsonArray[0].jsonObject
        val entry = JsonObject(mapOf(
            "id" to row.getValue("id"), "amount" to row.getValue("amount"), "managerDecision" to JsonPrimitive("approved"),
            "managerRevisedAmount" to JsonNull, "reviewFingerprint" to row.getValue("reviewFingerprint"),
        ))
        val write = answered(engine.timesheetEntryReviewWriteFields(stored, JsonNull, listOf(entry), "mgr1", 1765627200000L, exported = false, sheetDocId = docId))
        val reviews = JsonObject(write.mapKeys { (key, _) -> key.removePrefix("extraEntryReviews.") })
        assertEquals(setOf("exp-1"), reviews.keys)
        val reviewOnly = JsonObject(stored + ("extraEntryReviews" to reviews))
        val storedRow = stored.getValue("expenseEntries").jsonArray[0].jsonObject
        val both = JsonObject(reviewOnly + ("expenseEntries" to kotlinx.serialization.json.JsonArray(listOf(JsonObject(storedRow + ("managerDecision" to JsonPrimitive("approved")))))))
        suspend fun decision(sheet: JsonObject): String =
            answered(engine.parseTimesheetEntries(docId, sheet, "Europe/London", "org1")).getValue("expenseEntries").jsonArray[0].jsonObject.text("managerDecision").orEmpty()
        assertEquals("declined", decision(reviewOnly))
        assertEquals("approved", decision(both))
        // Saved again with nothing changed: the rulebook writes nothing.
        val again = engine.timesheetEntryReviewWriteFields(both, answered(engine.parseTimesheetEntryReviews(both)), listOf(entry), "mgr1", 1765627300000L, exported = false, sheetDocId = docId)
        assertEquals(JsonObject(emptyMap()), again)
    }
}
