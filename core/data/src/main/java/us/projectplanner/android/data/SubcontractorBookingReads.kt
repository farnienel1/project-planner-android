package us.projectplanner.android.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import java.util.Date
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One booking as the server has it. [onItsWay]: this phone still holds a write of its own to it, so the server may not have it yet. */
data class ServerFirmBooking(val document: StoredDocument, val onItsWay: Boolean = false)

/**
 * The company's sub contractor bookings between two moments, and those of the ids given wherever they are now (one saved by an
 * earlier press may have been moved since), read from the server (never this phone's copy).
 */
fun interface SubcontractorBookingReads {
    suspend fun between(organizationId: String, fromMs: Long, beforeMs: Long, ids: List<String>): ServerRead<List<ServerFirmBooking>>
}

/** [SubcontractorBookingReads] on Firestore, with a time limit. */
class FirestoreSubcontractorBookingReads(
    private val engine: RulebookEngine,
    private val db: FirebaseFirestore,
    private val limit: Duration = 15.seconds,
) : SubcontractorBookingReads {
    override suspend fun between(organizationId: String, fromMs: Long, beforeMs: Long, ids: List<String>): ServerRead<List<ServerFirmBooking>> = readInTime(engine, limit) {
        val bookings = db.collection("organizations/$organizationId/${BookingCollection.SUBCONTRACTOR}")
        val inside = bookings.whereGreaterThanOrEqualTo("date", Timestamp(Date(fromMs))).whereLessThan("date", Timestamp(Date(beforeMs)))
            .get(Source.SERVER).await().documents
        val elsewhere = (ids - inside.map { it.id }.toSet()).map { bookings.document(it).get(Source.SERVER).await() }.filter { it.exists() }
        (inside + elsewhere).map { ServerFirmBooking(StoredDocument(it.id, FirestoreJson.document(it.data)), it.metadata.hasPendingWrites()) }
    }
}
