package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseUsers
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Edit booking's PAYE note (P73) from stored documents, through the readers and the real rulebook: whose pay type is
 * read, from where while `privatePay` is on, and on which day.
 */
@RunWith(AndroidJUnit4::class)
class BookingPersonPayTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private var config: DocumentRead = DocumentRead.Missing
    private val profiles = mutableMapOf<String, DocumentRead>()
    private val read = mutableListOf<String>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead {
            read += path
            return if (path == "platformConfig/app") config else profiles.entries.firstOrNull { path.endsWith("/" + it.key) }?.value ?: DocumentRead.Missing
        }
        override suspend fun serverOnly(path: String): DocumentRead = serverThenCache(path)
    }

    private fun day(key: String) = Timestamp(Instant.parse("${key}T00:00:00Z").epochSecond, 0)
    private fun found(vararg pairs: Pair<String, Any?>) = DocumentRead.Found(mapOf(*pairs), fromCache = false)
    private fun user(id: String, vararg pairs: Pair<String, Any?>) =
        StoredDocument(id, FirestoreJson.document(mapOf("organizationId" to "orgA", "email" to "$id@site.test", "role" to "operative", "passwordSet" to true, *pairs)))

    private fun booking(operativeId: String, collection: String = "bookings") = EditableBooking(collection, "b1", FirestoreJson.document(mapOf(
        "operativeId" to operativeId, "projectId" to "job-1", "date" to day("2026-11-17"), "status" to "Confirmed", "timeSlot" to "FULL DAY",
    )))

    private val stored = listOf(
        user("ann", "employmentType" to "paye", "formerUserIds" to listOf("old-ann")),
        user("bo", "employmentType" to "self_employed", "employmentTypeTransitionFrom" to "paye", "employmentTypeEffectiveAt" to day("2026-11-18")),
        user("cy", "employmentType" to "self_employed"),
    )
    private val operatives = listOf(JsonObject(mapOf("id" to JsonPrimitive("op-2"), "email" to JsonPrimitive("BO@site.test"))))

    private suspend fun ask(booking: EditableBooking, dayKey: String = "2026-11-17"): Boolean? {
        val users = engine.parseUsers(stored, null, zone)!!
        return BookingPersonPay(engine, reader).isPaye("orgA", booking, dayKey, users, operatives, zone)
    }

    @Test fun thePersonIsFoundByAnyIdAndReadOnTheBookingsDay() = runTest(timeout = 60.seconds) {
        assertEquals(true, ask(booking("ann")))
        assertEquals(true, ask(booking("OLD-ANN")))
        assertEquals(false, ask(booking("cy")))
        // An Operatives row, PAYE until the 18th.
        assertEquals(true, ask(booking("op-2")))
        assertEquals(false, ask(booking("op-2"), "2026-11-18"))
        // With the switch off nobody's pay profile is read.
        assertEquals(setOf("platformConfig/app"), read.toSet())
    }

    @Test fun nobodyKnownOrAnotherKindOfBookingIsNoAnswer() = runTest(timeout = 60.seconds) {
        assertNull(ask(booking("gone")))
        assertNull(ask(booking("ann", collection = "subcontractorBookings")))
        assertNull(ask(booking("ann", collection = "managerSiteBookings")))
    }

    @Test fun whilePayIsPrivateThePayProfileDecides() = runTest(timeout = 60.seconds) {
        config = found("privatePay" to true)
        profiles["cy"] = found("subjectId" to "cy", "employmentType" to "paye")
        assertEquals(true, ask(booking("cy")))
        assertTrue(read.any { it.endsWith("/cy") })
        // Saved under a former id.
        profiles["old-ann"] = found("subjectId" to "old-ann", "employmentType" to "self_employed")
        assertEquals(false, ask(booking("ann")))
        // No profile: the users row, as `overlayPayProfile` leaves it.
        profiles.clear()
        assertEquals(false, ask(booking("cy")))
    }

    @Test fun aPayTypeThatCannotBeReadIsNotKnown() = runTest(timeout = 60.seconds) {
        config = found("privatePay" to true)
        profiles["ann"] = DocumentRead.Failed(IllegalStateException("no permission"))
        assertNull(ask(booking("ann")))
        // Whether pay is private is not known either: never read as "off".
        config = DocumentRead.Failed(IllegalStateException("offline"))
        assertNull(ask(booking("ann")))
    }
}
