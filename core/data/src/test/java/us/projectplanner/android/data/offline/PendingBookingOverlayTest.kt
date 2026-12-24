package us.projectplanner.android.data.offline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/** This phone's waiting booking changes as the rule takes them ([pendingBookingItems]): shape only, no rule is asked. */
class PendingBookingOverlayTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun stored(id: String, text: String) = StoredDocument(id, json(text))
    private fun items(entries: List<OutboxEntry>, stored: List<StoredDocument> = emptyList(), collection: String = "bookings") =
        pendingBookingItems(entries, stored, collection)

    private fun JsonObject.booking(): JsonElement? = this["booking"]

    @Test fun aCreatesDatesReadAsStored() {
        val create = savePayload(
            documentId = "n1", isCreate = true, set = mapOf("timeSlot" to "AM"),
            timestamps = mapOf("date" to 1_797_206_400_250L, "createdAt" to 1_765_700_000_000L),
        )
        val item = items(listOf(saveEntry(create)))!!.single()
        assertEquals(
            json(
                """{"operation":"save","organizationId":"o1","userId":"u1","collection":"bookings","bookingId":"n1","booking":
                {"id":"n1","timeSlot":"AM","date":{"seconds":1797206400,"nanoseconds":250000000},"createdAt":{"seconds":1765700000,"nanoseconds":0}}}""",
            ).toString(),
            item.toString(),
        )
    }

    @Test fun anEditIsTheWholeBookingAfterIt() {
        val edit = saveEntry(savePayload("b1", set = mapOf("timeSlot" to "AM"), remove = listOf("notes")))
        val server = stored("B1", """{"operativeId":"OP-1","timeSlot":"FULL DAY","notes":"n"}""")
        assertEquals(json("""{"operativeId":"OP-1","timeSlot":"AM"}"""), items(listOf(edit), listOf(server))!!.single().booking())
    }

    /** The server's list no longer has it (another day's download, or deleted elsewhere): the copy the edit was made on. */
    @Test fun anEditOfABookingNotLoadedStandsOnTheCopyItWasMadeOn() {
        val copy = json("""{"operativeId":"OP-1","timeSlot":"PM"}""")
        val edit = savePayload("b1", set = mapOf("timeSlot" to "AM"))
        assertEquals(json("""{"operativeId":"OP-1","timeSlot":"AM"}"""), items(listOf(saveEntry(edit.copy(previous = copy))))!!.single().booking())
        assertNull(items(listOf(saveEntry(edit)))!!.single().booking())
    }

    @Test fun twoWaitingEditsAreOneBooking() {
        val server = stored("b1", """{"operativeId":"OP-1","timeSlot":"FULL DAY"}""")
        val queue = listOf(
            saveEntry(savePayload("b1", set = mapOf("timeSlot" to "AM"))),
            saveEntry(savePayload("B1", set = mapOf("notes" to "gate 2"))),
        )
        assertEquals(json("""{"operativeId":"OP-1","timeSlot":"AM","notes":"gate 2"}"""), items(queue, listOf(server))!!.last().booking())
    }

    /** Which account counts is the rule's; its own edits must still not carry another account's. */
    @Test fun anotherAccountsEditIsNotInThisOnes() {
        val server = stored("b1", """{"operativeId":"OP-1","timeSlot":"FULL DAY"}""")
        val queue = listOf(
            saveEntry(savePayload("b1", set = mapOf("timeSlot" to "AM"))).copy(userId = "u2"),
            saveEntry(savePayload("b1", set = mapOf("notes" to "gate 2"))),
        )
        assertEquals(json("""{"operativeId":"OP-1","timeSlot":"FULL DAY","notes":"gate 2"}"""), items(queue, listOf(server))!!.last().booking())
    }

    @Test fun aDeleteNamesItsBooking() = assertEquals(
        json("""{"operation":"delete","organizationId":"o1","userId":"u1","collection":"managerSiteBookings","bookingId":"m1"}"""),
        items(listOf(deleteEntry("m1", collection = "managerSiteBookings")))!!.single(),
    )

    @Test fun aReplaceNamesWhatItTakesOut() {
        val replace = replaceEntry(
            "n1", listOf(ReplacedBookingPayload("bookings", "old1", "fp1"), ReplacedBookingPayload("managerSiteBookings", "m1", "fp2")),
        )
        val item = items(listOf(replace))!!.single()
        assertEquals("replace", (item["operation"] as JsonPrimitive).content)
        assertEquals("n1", (item["bookingId"] as JsonPrimitive).content)
        assertEquals(json("""{"seconds":1797206400,"nanoseconds":0}"""), item["booking"]!!.jsonObject["date"])
        assertEquals(
            Json.parseToJsonElement("""[{"collection":"bookings","bookingId":"old1"},{"collection":"managerSiteBookings","bookingId":"m1"}]"""),
            item["replaced"]!!.jsonArray,
        )
    }

    @Test fun anUnreadableItemIsNoAnswer() {
        assertNull(items(listOf(deleteEntry(), saveEntry().copy(payload = json("""{"collection":"bookings"}""")))))
    }

    /** Leave, profile and notice changes are not booking changes, whatever they hold. */
    @Test fun onlyBookingChangesAreNamed() {
        val other = saveEntry().copy(operation = OutboxOperation.PARTIAL_UPDATE, payload = JsonObject(emptyMap()))
        assertEquals(emptyList<JsonObject>(), items(listOf(other)))
        assertFalse(listOf(other).bookingChanges().any())
        assertEquals(JsonArray(emptyList()), JsonArray(listOf(other).bookingChanges().map { it.payload }))
    }
}
