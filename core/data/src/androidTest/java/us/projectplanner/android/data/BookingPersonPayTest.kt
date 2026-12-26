package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.text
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
        // One person with two logins on one email: `rosterPeople` keeps the one that signed up.
        user("dee-old", "email" to "dee@site.test", "employmentType" to "self_employed", "passwordSet" to false),
        user("dee-new", "email" to "DEE@site.test", "employmentType" to "self_employed"),
        user("ada", "role" to "admin"),
        user("mia", "role" to "manager"),
        user("max", "role" to "manager", "permissions" to mapOf("operatives" to true)),
    )
    private val operatives = listOf(JsonObject(mapOf("id" to JsonPrimitive("op-2"), "email" to JsonPrimitive("BO@site.test"))))

    private suspend fun ask(booking: EditableBooking, dayKey: String = "2026-11-17", viewer: String = "ada"): Boolean? {
        val users = engine.parseUsers(stored, null, zone)!!
        return BookingPersonPay(engine, reader).isPaye("orgA", users.first { it.text("id") == viewer }, booking, dayKey, users, operatives, zone)
    }

    /** The security rules hide an old login's pay profile: none there. Their own refused, or no connection, is not known. */
    @Test fun aRefusedOldLoginHasNoPayProfileButTheirOwnRefusedIsNotKnown() = runTest(timeout = 60.seconds) {
        val refused = DocumentRead.Failed(FirebaseFirestoreException("no", FirebaseFirestoreException.Code.PERMISSION_DENIED))
        val offline = DocumentRead.Failed(FirebaseFirestoreException("no", FirebaseFirestoreException.Code.UNAVAILABLE))
        config = found("privatePayOrganizationIds" to listOf("orgA"))
        val ann = engine.parseUsers(stored, null, zone)!!.first { it.text("id") == "ann" }
        suspend fun pay() = storedPay(engine, reader, "orgA", ann, homeOrganizationOf(ann))

        profiles["old-ann"] = refused
        assertEquals("none under either login", StoredPay.OnTheirRow, pay())
        profiles["ann"] = found("employmentType" to "paye")
        assertTrue(pay() is StoredPay.Profile)
        profiles["ann"] = refused
        assertEquals("their own", StoredPay.Unreadable, pay())
        profiles.remove("ann")
        profiles["old-ann"] = offline
        assertEquals("no connection", StoredPay.Unreadable, pay())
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

    /**
     * Somebody whose own company is another one (RULEBOOK §8, 1.189.0): this company keeps their pay on its own profile, with private
     * pay off as well, and with no type there nobody has chosen one, so no note is shown. Their row's type is the other company's.
     */
    @Test fun somebodyOfAnotherCompanyIsPayeOnlyWhenThisCompanySaysSo() = runTest(timeout = 60.seconds) {
        val vi = StoredDocument("vi", FirestoreJson.document(mapOf("organizationId" to "orgB", "email" to "vi@site.test", "role" to "operative", "passwordSet" to true, "employmentType" to "paye")))
        suspend fun paye(): Boolean? {
            val users = engine.parseUsers(stored + vi, null, zone)!!
            return BookingPersonPay(engine, reader).isPaye("orgA", users.first { it.text("id") == "ada" }, booking("vi"), "2026-11-17", users, operatives, zone)
        }
        for (private in listOf(false, true)) {
            config = found("privatePay" to private)
            profiles.clear()
            assertNull("no profile here, private pay $private", paye())
            profiles["vi"] = found("subjectId" to "vi", "dayRate" to 200)
            assertNull("a rate and no type, private pay $private", paye())
            profiles["vi"] = found("subjectId" to "vi", "employmentType" to "paye")
            assertEquals(true, paye())
            profiles["vi"] = found("subjectId" to "vi", "employmentType" to "self_employed")
            assertEquals(false, paye())
        }
    }

    @Test fun aPayTypeThatCannotBeReadIsNotKnown() = runTest(timeout = 60.seconds) {
        config = found("privatePay" to true)
        profiles["ann"] = DocumentRead.Failed(IllegalStateException("no permission"))
        assertNull(ask(booking("ann")))
        // Their own profile refused, an older one under a former id readable: still not known.
        profiles["old-ann"] = found("subjectId" to "old-ann", "employmentType" to "paye")
        assertNull(ask(booking("ann")))
        // Whether pay is private is not known either: never read as "off".
        config = DocumentRead.Failed(IllegalStateException("offline"))
        assertNull(ask(booking("ann")))
    }

    /** RULEBOOK §8 "Who may see pay" (`canViewPersonPay`, context `profile`): an employment type is pay. */
    @Test fun onlySomeoneWhoMaySeeTheirPayIsTold() = runTest(timeout = 60.seconds) {
        config = found("privatePay" to true)
        profiles["ann"] = found("subjectId" to "ann", "employmentType" to "paye")
        // A manager without the Operatives toggle: no answer, and the pay profile is not even read.
        assertNull(ask(booking("ann"), viewer = "mia"))
        assertTrue(read.isEmpty())
        // An admin, a manager with the toggle, and the person themselves.
        assertEquals(listOf(true, true, true), listOf("ada", "max", "ann").map { ask(booking("ann"), viewer = it) })
        // The same while pay is not private.
        config = DocumentRead.Missing
        assertNull(ask(booking("ann"), viewer = "mia"))
        assertEquals(true, ask(booking("ann"), viewer = "max"))
    }

    /** Booked under the login the roster folds away: the kept login's pay answers, never the folded row's old type. */
    @Test fun aPersonWithTwoLoginsIsReadOnce() = runTest(timeout = 60.seconds) {
        config = found("privatePay" to true)
        profiles["dee-new"] = found("subjectId" to "dee-new", "employmentType" to "paye")
        assertEquals(listOf(true, true), listOf("dee-old", "dee-new").map { ask(booking(it)) })
        profiles["dee-new"] = DocumentRead.Failed(IllegalStateException("no permission"))
        assertEquals(listOf(null, null), listOf("dee-old", "dee-new").map { ask(booking(it)) })
    }
}
