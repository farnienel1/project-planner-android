package us.projectplanner.android.data.offline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The schedules' overlay of queued booking changes (A81, known issue #53): iOS `pendingLabourBookings`,
 * `pendingDeletedBookingIds` and `BookingStore.overlayingPendingOutbox`, a Swift merge with no rulebook export.
 */
class QueuedBookingOverlayTest {
    private fun doc(id: String, vararg fields: Pair<String, String>) =
        StoredDocument(id, JsonObject(fields.associate { (k, v) -> k to JsonPrimitive(v) }))

    private val server = listOf(
        doc("b1", "timeSlot" to "FULL DAY", "status" to "confirmed"),
        doc("b2", "timeSlot" to "AM"),
        doc("b3", "timeSlot" to "PM"),
    )

    private fun of(vararg entries: OutboxEntry, collection: String = "bookings") =
        QueuedBookingOverlay.of(entries.toList(), "o1", collection)

    @Test fun nothingQueuedLeavesTheServerListAsItIs() {
        val overlay = of()
        assertTrue(overlay.isEmpty)
        assertSame(server, overlay.apply(server))
    }

    @Test fun aQueuedEditShowsOverTheStoredCopyAndAQueuedDeleteIsHidden() {
        val edit = saveEntry(savePayload(documentId = "B1", set = mapOf("timeSlot" to "AM"), remove = listOf("status")))
        val delete = deleteEntry(documentId = "b2")
        val shown = of(edit, delete).apply(server)
        assertEquals(listOf("b1", "b3"), shown.map { it.id })
        // The edit as Firestore applies it: its set over the stored copy, its removed fields gone.
        assertEquals(JsonObject(mapOf("timeSlot" to JsonPrimitive("AM"))), shown[0].data)
        assertEquals(server[2], shown[1])
    }

    @Test fun editsApplyInQueueOrder() {
        val first = saveEntry(savePayload(documentId = "b1", set = mapOf("timeSlot" to "AM")))
        val second = saveEntry(savePayload(documentId = "b1", set = mapOf("workStartTime" to "08:00")))
        val shown = of(first, second).apply(server).first { it.id == "b1" }
        assertEquals(JsonPrimitive("AM"), shown.data["timeSlot"])
        assertEquals(JsonPrimitive("08:00"), shown.data["workStartTime"])
    }

    @Test fun aQueuedCreateIsAddedAndAnEditOfABookingNotLoadedUsesItsPreviousCopy() {
        val create = saveEntry(savePayload(documentId = "new1", isCreate = true, set = mapOf("timeSlot" to "FULL DAY")))
        val previous = JsonObject(mapOf("timeSlot" to JsonPrimitive("AM"), "projectId" to JsonPrimitive("J-1")))
        val elsewhere = saveEntry(savePayload(documentId = "far", set = mapOf("timeSlot" to "PM")).copy(previous = previous))
        val noBase = saveEntry(savePayload(documentId = "unknown", set = mapOf("timeSlot" to "PM")))
        val shown = of(create, elsewhere, noBase).apply(server)
        assertEquals(listOf("b1", "b2", "b3", "new1", "far"), shown.map { it.id })
        assertEquals(JsonObject(mapOf("timeSlot" to JsonPrimitive("FULL DAY"))), shown[3].data)
        assertEquals(JsonObject(mapOf("timeSlot" to JsonPrimitive("PM"), "projectId" to JsonPrimitive("J-1"))), shown[4].data)
    }

    @Test fun aQueuedReplaceShowsItsNewBookingAndHidesTheOnesItReplaces() {
        val replace = replaceEntry(newId = "new1", replaced = listOf(ReplacedBookingPayload("bookings", "b3", "fp")))
        val shown = of(replace).apply(server)
        assertEquals(listOf("b1", "b2", "new1"), shown.map { it.id })
    }

    @Test fun aSaveThenADeleteOfTheSameBookingStaysHidden() {
        val create = saveEntry(savePayload(documentId = "new1", isCreate = true))
        val delete = deleteEntry(documentId = "NEW1")
        assertEquals(listOf("b1", "b2", "b3"), of(create, delete).apply(server).map { it.id })
    }

    @Test fun onlyThisCollectionAndOrganisation() {
        val manager = deleteEntry(documentId = "b1", collection = "managerSiteBookings")
        val otherOrg = deleteEntry(documentId = "b2").copy(organizationId = "o2")
        assertTrue(of(manager, otherOrg).isEmpty)
        val managerShown = of(manager, collection = "managerSiteBookings").apply(listOf(doc("b1"), doc("m2")))
        assertEquals(listOf("m2"), managerShown.map { it.id })
    }

    @Test fun anUnreadableEntryIsLeftOut() {
        val broken = saveEntry().copy(payload = Json.encodeToJsonElement(mapOf("nonsense" to "x")) as JsonObject)
        assertTrue(of(broken).isEmpty)
    }
}
