package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.StoredDocument

/*
 * The booked person's timesheets for the signed-timesheet warning after a delete (known issue #57) with a stand-in
 * engine. Every canned answer is what the packed canonical-business.js answers for these inputs, checked with node
 * (scratch harness): `rosterPeople` adds `sameEmailUserIds` (u1 and u1b share an email), `resolveBookingPerson` finds
 * u1 for the Operatives row OP-1 on Ann's email and no account for OP-9, `personIdSet(u1)` is u1, inv1 (former), u1b
 * (same email), `timesheetDocumentSubjectId` names the id inside `timesheet_{id}_…`, and `parsePayrunSnapshotSheet`
 * gives each sheet's pay run (null for a non-timesheet id; no end day for a sheet with only `weekStartKey`). The real
 * rulebook answers each wrapper on the emulator (core/rulebook BookingEditRulesTest).
 */

private fun s(v: String) = JsonPrimitive(v)
private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(pairs.toMap())
private fun strs(vararg v: String) = JsonArray(v.map(::JsonPrimitive))
private fun ts(seconds: Long) = obj("seconds" to JsonPrimitive(seconds), "nanoseconds" to JsonPrimitive(0))

private val users = listOf(
    obj("id" to s("u1"), "email" to s("ann@x.test"), "formerUserIds" to strs("inv1"), "displayName" to s("Ann")),
    obj("id" to s("u1b"), "email" to s("ann@x.test"), "displayName" to s("Ann (old)")),
    obj("id" to s("u2"), "email" to s("bob@x.test"), "displayName" to s("Bob")),
)
private val operatives = listOf(obj("id" to s("OP-1"), "email" to s("ann@x.test")), obj("id" to s("OP-9"), "email" to s("nobody@x.test")))

/** `rosterPeople(users).people` (node). */
private val roster = listOf(
    obj("id" to s("u1"), "email" to s("ann@x.test"), "formerUserIds" to strs("inv1"), "displayName" to s("Ann"), "sameEmailUserIds" to strs("u1b")),
    obj("id" to s("u2"), "email" to s("bob@x.test"), "displayName" to s("Bob"), "sameEmailUserIds" to strs(), "formerUserIds" to strs()),
)

private val signedSheet = obj(
    "userId" to s("u1"), "weekStartKey" to s("2026-11-23"), "weekEndKey" to s("2026-11-29"),
    "operativeSignedAt" to ts(1795500000), "operativeSignedByName" to s("Ann"),
)
private val noUserIdSheet = obj("weekStart" to ts(1794787200), "weekEnd" to ts(1795305600), "status" to s("Draft"))
private val documents = listOf(
    StoredDocument("timesheet_u1_1795392000", signedSheet),
    StoredDocument("timesheet_inv1_1794787200", noUserIdSheet),
    StoredDocument("settings_other", obj("userId" to s("u1"))),
    StoredDocument("timesheet_u1b_1794182400", obj("userId" to s("u1b"), "weekStartKey" to s("2026-11-09"))),
)

/** `parsePayrunSnapshotSheet` for [documents] (node; the status fields left out, they are not read here). */
private fun payRun(id: String, userId: String, start: String, end: String) =
    obj("userId" to s(userId), "startDayKey" to s(start), "endDayKey" to s(end), "documentId" to s(id), "signedOff" to JsonPrimitive(false))

private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "parseBookingDocument" to { a -> obj("ok" to JsonPrimitive(true), "booking" to obj("id" to a[0], "operativeId" to (a[1].jsonObject["operativeId"] ?: JsonNull))) },
    "parseManagerSiteBookingDocument" to { a -> obj("ok" to JsonPrimitive(true), "booking" to obj("id" to a[0], "userId" to (a[1].jsonObject["userId"] ?: JsonNull))) },
    "rosterPeople" to { _ -> obj("people" to JsonArray(roster)) },
    "resolveBookingPerson" to { a ->
        when (a[0].jsonPrimitive.content) {
            "OP-1" -> obj("accountId" to s("u1"), "operativeId" to s("OP-1"), "email" to s("ann@x.test"))
            "OP-9" -> obj("accountId" to JsonNull, "operativeId" to s("OP-9"), "email" to s("nobody@x.test"))
            "u2" -> obj("accountId" to s("u2"), "operativeId" to JsonNull, "email" to s("bob@x.test"))
            else -> obj("accountId" to JsonNull)
        }
    },
    "personIdSet" to { a -> if (a[0].jsonObject["id"]?.jsonPrimitive?.content == "u1") strs("u1", "inv1", "u1b") else strs("u2") },
    "TIMESHEET_DOCUMENT_PREFIX" to { _ -> s("timesheet_") },
    "timesheetDocumentSubjectId" to { a -> s(a[0].jsonPrimitive.content.removePrefix("timesheet_").substringBeforeLast('_', "").takeIf { a[0].jsonPrimitive.content.startsWith("timesheet_") }.orEmpty()) },
    "parsePayrunSnapshotSheet" to { a ->
        when (val id = a[0].jsonPrimitive.content) {
            "timesheet_u1_1795392000" -> payRun(id, "u1", "2026-11-23", "2026-11-29")
            "timesheet_inv1_1794787200" -> payRun(id, "inv1", "2026-11-16", "2026-11-22")
            "timesheet_u1b_1794182400" -> payRun(id, "u1b", "2026-11-09", "")
            else -> JsonNull
        }
    },
)

private class FakeReads(private val docs: List<StoredDocument> = documents) : PersonTimesheetReads {
    val asked = mutableListOf<Triple<String, List<String>, String>>()
    override suspend fun documents(organizationId: String, userIds: List<String>, prefix: String): List<StoredDocument> {
        asked += Triple(organizationId, userIds, prefix)
        return docs
    }
}

class SignedTimesheetSheetsTest {
    private val zone = "Europe/London"
    private val labour = EditableBooking(BookingCollection.LABOUR, "b1", obj("operativeId" to s("OP-1"), "date" to ts(1795478400)))

    @Test fun aLabourBookingsPersonIsAskedUnderEveryIdTheyGoBy() = runTest {
        val reads = FakeReads()
        val sheets = SignedTimesheetSheets(CannedEngine(rules), reads).sheets("org1", labour, users, operatives, zone)!!
        // personIdSet of the account, then the stored id; the rulebook's prefix for sheets stored without userId.
        assertEquals(listOf(Triple("org1", listOf("u1", "inv1", "u1b", "OP-1"), "timesheet_")), reads.asked)
        // Not a timesheet, or no end day: left out. Each kept sheet has its stored fields and the pay run's days.
        assertEquals(2, sheets.size)
        assertEquals(JsonObject(signedSheet + mapOf("startDayKey" to s("2026-11-23"), "endDayKey" to s("2026-11-29"))), sheets[0])
        // A sheet stored without userId gets the id its document id names (timesheetDocumentSubjectId).
        assertEquals(JsonObject(noUserIdSheet + mapOf("userId" to s("inv1"), "startDayKey" to s("2026-11-16"), "endDayKey" to s("2026-11-22"))), sheets[1])
    }

    @Test fun aManagerScheduleBookingsPersonIsItsUser() = runTest {
        val reads = FakeReads(emptyList())
        val manager = EditableBooking(BookingCollection.MANAGER_SCHEDULE, "m1", obj("userId" to s("u2"), "date" to ts(1795478400)))
        assertEquals(emptyList<JsonObject>(), SignedTimesheetSheets(CannedEngine(rules), reads).sheets("org1", manager, users, operatives, zone))
        assertEquals(listOf("u2"), reads.asked.single().second)
    }

    @Test fun aPersonWithNoAccountIsAskedUnderTheStoredIdOnly() = runTest {
        val reads = FakeReads(emptyList())
        val nobody = EditableBooking(BookingCollection.LABOUR, "b9", obj("operativeId" to s("OP-9"), "date" to ts(1795478400)))
        SignedTimesheetSheets(CannedEngine(rules), reads).sheets("org1", nobody, users, operatives, zone)
        assertEquals(listOf("OP-9"), reads.asked.single().second)
    }

    @Test fun aFirmsBookingIsNeverChecked() = runTest {
        val reads = FakeReads()
        val engine = CannedEngine(rules)
        val firm = EditableBooking(BookingCollection.SUBCONTRACTOR, "s1", obj("subcontractorId" to s("f1")))
        assertEquals(emptyList<JsonObject>(), SignedTimesheetSheets(engine, reads).sheets("org1", firm, users, operatives, zone))
        assertTrue(reads.asked.isEmpty())
        assertTrue(engine.calls.isEmpty())
    }

    @Test fun withoutARulebookAnswerNothingIsReadAndThereIsNoAnswer() = runTest {
        val reads = FakeReads()
        assertNull(SignedTimesheetSheets(CannedEngine(rules - "resolveBookingPerson"), reads).sheets("org1", labour, users, operatives, zone))
        assertNull(SignedTimesheetSheets(CannedEngine(rules - "TIMESHEET_DOCUMENT_PREFIX"), reads).sheets("org1", labour, users, operatives, zone))
        assertTrue(reads.asked.isEmpty())
        // A sheet the reader has no answer for: no answer at all (never a partial list that could miss a signed sheet).
        assertNull(SignedTimesheetSheets(CannedEngine(rules - "parsePayrunSnapshotSheet"), FakeReads()).sheets("org1", labour, users, operatives, zone))
    }
}
