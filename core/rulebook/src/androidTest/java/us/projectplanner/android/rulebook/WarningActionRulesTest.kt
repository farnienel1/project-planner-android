package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Warnings' action wrappers (WarningActionRules.kt, wave 4 slice 2) answer from the real packed rulebook. The expected
 * values are what node answered for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class WarningActionRulesTest {
    private val engine get() = TestEngine.engine
    /** The answer, failing the test when there is none (JUnit's assertNotNull returns nothing). */
    private fun <T> answered(value: T?): T = value ?: throw AssertionError("no answer")
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    @Test fun anOperativePairIsApprovedUnderItsPairKey() = runTest {
        val writes = answered(engine.clashApprovalWrites("B2", "b1", null, "u1"))
        assertEquals(DocumentWrite("b1|B2", obj("bookingAId" to "B2", "bookingBId" to "b1", "acceptedByUserId" to "u1")), writes.acceptedClash)
        assertEquals(DocumentWrite("b1|B2", obj("resolutionKey" to "b1|B2", "status" to "approved", "resolvedByUserId" to "u1")), writes.resolution)
    }

    @Test fun aManagerClashIsApprovedUnderItsOwnKey() = runTest {
        val writes = answered(engine.clashApprovalWrites("m1", "o2", "mgr-clash-u9-2026-12-14-0", "u1"))
        assertEquals("m1|o2", writes.acceptedClash?.documentId)
        assertEquals("mgr-clash-u9-2026-12-14-0", writes.resolution?.documentId)
    }

    @Test fun theSameBookingTwiceHasNoAcceptedPair() = runTest {
        val writes = answered(engine.clashApprovalWrites("b1", "b1", null, "u1"))
        assertNull(writes.acceptedClash)
        assertEquals("b1|b1", writes.resolution?.documentId)
    }

    @Test fun aDismissalIsAResolutionAndAnUnknownStatusIsRefused() = runTest {
        assertEquals(
            DocumentWrite("b1|b2", obj("resolutionKey" to "b1|b2", "status" to "dismissed", "resolvedByUserId" to "u1")),
            engine.warningResolutionWriteFields("b1|b2", "dismissed", "u1")?.value,
        )
        val refused = answered(engine.warningResolutionWriteFields("b1|b2", "nope", "u1"))
        assertNull(refused.value)
    }

    @Test fun theResolutionKeyIsTheOwnKeyElseThePair() = runTest {
        assertEquals("b1|B2", engine.clashResolutionKey("B2", "b1"))
        assertEquals("", engine.clashResolutionKey(null, null))
    }

    @Test fun unapproveFindsEveryStoredDocumentOfThePair() = runTest {
        val docs = answered(engine.clashDocumentsToRemove(
            "b1", "B2", null,
            acceptedClashes = listOf(obj("id" to "B2|B1", "bookingAId" to "B2", "bookingBId" to "B1"), obj("id" to "x|y", "bookingAId" to "x", "bookingBId" to "y")),
            resolutions = listOf(obj("id" to "B2|b1", "resolutionKey" to "B2|b1"), obj("id" to "zz", "resolutionKey" to "q")),
        ))
        assertEquals(ClashDocuments(listOf("b1|B2", "B2|B1"), listOf("b1|B2", "B2|b1")), docs)
        val manager = answered(engine.clashDocumentsToRemove(
            "m1", "o2", "mgr-clash-u9-2026-12-14-0",
            acceptedClashes = emptyList(),
            resolutions = listOf(obj("id" to "MGR-CLASH-u9-2026-12-14-0", "resolutionKey" to "MGR-CLASH-u9-2026-12-14-0")),
        ))
        assertEquals(ClashDocuments(listOf("m1|o2"), listOf("mgr-clash-u9-2026-12-14-0", "MGR-CLASH-u9-2026-12-14-0")), manager)
    }

    @Test fun aResolutionDocumentIsRead() = runTest {
        val data = JsonObject(mapOf(
            "resolutionKey" to JsonPrimitive("b1|b2"), "status" to JsonPrimitive("Approved"), "resolvedByUserId" to JsonPrimitive("u1"),
            "resolvedAt" to JsonObject(mapOf("seconds" to JsonPrimitive(1765000000), "nanoseconds" to JsonPrimitive(0))),
        ))
        val row = answered(engine.parseWarningResolutionDocument("b1|b2", data, "Europe/London")?.value)
        assertEquals(JsonPrimitive("b1|b2"), row["resolutionKey"])
        assertEquals(JsonPrimitive("approved"), row["status"])
        assertEquals(JsonPrimitive(1765000000000), row["resolvedAtMs"])
        assertNull(answered(engine.parseWarningResolutionDocument("", JsonObject(emptyMap()), "Europe/London")).value)
    }

    @Test fun theSortIsNewestOnlyWhenSaidExactly() = runTest {
        assertEquals("oldest", engine.parseWarningsSortDirection(null))
        assertEquals("newest", engine.parseWarningsSortDirection("newest"))
        assertEquals("oldest", engine.parseWarningsSortDirection("NEWEST"))
        assertEquals("oldest", engine.parseWarningsSortDirection("oldest"))
    }

    @Test fun qualificationRowsAndTheirDismissals() = runTest {
        // An operatives row as `parseOperativeDocument` reads it (expiry dates in milliseconds).
        val op = JsonObject(mapOf(
            "id" to JsonPrimitive("op1"), "name" to JsonPrimitive("Sam Hill"), "isActive" to JsonPrimitive(true),
            "qualifications" to JsonArray(listOf(obj("id" to "cscs", "name" to "CSCS"), obj("id" to "ipaf", "name" to "IPAF"))),
            "qualificationExpiryDates" to JsonObject(mapOf("cscs" to JsonPrimitive(1796428800000), "ipaf" to JsonPrimitive(1797724800000))),
        ))
        val expiries = answered(engine.assignedQualificationExpiries(op))
        assertEquals(listOf(
            obj("qualificationId" to "cscs", "name" to "CSCS", "expiryIso" to "2026-12-05T00:00:00.000Z"),
            obj("qualificationId" to "ipaf", "name" to "IPAF", "expiryIso" to "2026-12-20T00:00:00.000Z"),
        ), expiries)
        val none = JsonObject(op + mapOf("id" to JsonPrimitive("op2"), "qualifications" to JsonArray(emptyList())))
        assertEquals("a list, in order", listOf(emptyList<JsonObject>(), expiries), engine.assignedQualificationExpiriesEach(listOf(none, op)))
        val rows = answered(engine.qualificationExpiryRows(JsonObject(mapOf(
            "referenceIso" to JsonPrimitive("2026-12-08T10:00:00.000Z"),
            "timeZone" to JsonPrimitive("Europe/London"),
            "operatives" to JsonArray(listOf(JsonObject(mapOf(
                "id" to JsonPrimitive("op1"), "isActive" to JsonPrimitive(true), "email" to JsonPrimitive(""),
                "name" to JsonPrimitive("Sam Hill"), "expiries" to JsonArray(expiries),
            )))),
            "scope" to kotlinx.serialization.json.JsonNull,
        ))))
        assertEquals(listOf("qual-op1-cscs", "qual-op1-ipaf"), rows.map { (it["id"] as JsonPrimitive).content })
        assertEquals(JsonPrimitive("qual|op1|cscs|2026-12-05"), rows[0]["dismissKey"])
        val kept = answered(engine.withoutDismissedQualificationRows(rows, listOf("qual|op1|cscs|2026-12-05")))
        assertEquals(listOf("qual-op1-ipaf"), kept.map { (it["id"] as JsonPrimitive).content })
    }
}
