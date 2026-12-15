package us.projectplanner.android.data

import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parsePayrunSnapshotSheet
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.resolveBookingPerson
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetDocumentPrefix
import us.projectplanner.android.rulebook.timesheetDocumentSubjectId
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The reads behind the signed-timesheet warning after a booking delete: a person's `settings` documents. Reading only.
 */
interface PersonTimesheetReads {
    /**
     * `organizations/{organizationId}/settings` documents with `userId ==` each of [userIds], and those whose document
     * id starts with `{prefix}{id}_` (a sheet an older build stored without `userId`), each once, in the order asked.
     * A read that is refused, fails or takes too long gives no documents for it, never an error. iOS
     * `FirebaseBackend.signedTimesheetCandidates` makes the same two reads per id; web `personTimesheetDocs`.
     */
    suspend fun documents(organizationId: String, userIds: List<String>, prefix: String): List<StoredDocument>
}

/**
 * [PersonTimesheetReads] on Firestore: every read at once (as iOS's task group and web's `Promise.all`), each with a
 * time limit. Firestore's own `get()` answers from this phone's copy when offline, as iOS `getDocuments()` does.
 */
class FirestorePersonTimesheetReads(
    private val db: FirebaseFirestore,
    private val limit: Duration = 8.seconds,
) : PersonTimesheetReads {
    override suspend fun documents(organizationId: String, userIds: List<String>, prefix: String): List<StoredDocument> {
        if (organizationId.isBlank() || '/' in organizationId || userIds.isEmpty()) return emptyList()
        val settings = db.collection("organizations").document(organizationId).collection("settings")
        val queries: List<() -> Query> = userIds.flatMap { id ->
            listOf(
                { settings.whereEqualTo("userId", id) },
                {
                    settings.whereGreaterThanOrEqualTo(FieldPath.documentId(), "$prefix${id}_")
                        .whereLessThan(FieldPath.documentId(), "$prefix${id}_")
                },
            )
        }
        val answers = coroutineScope { queries.map { q -> async { read(q) } }.awaitAll() }
        // Results in the order asked, so the rows never depend on which read answered first; each document once.
        val seen = HashSet<String>()
        return answers.flatten().filter { seen.add(it.id) }
    }

    private suspend fun read(query: () -> Query): List<StoredDocument> = try {
        withTimeoutOrNull(limit) { query().get().await() }
            ?.documents?.map { StoredDocument(it.id, FirestoreJson.document(it.data)) }
            .orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Refused (the viewer may not read that person's sheets), an id Firestore can't take, or offline with nothing
        // saved: no sheets from this read (iOS `SIGNED_TIMESHEET_READ_FAILED`; the delete never depends on it).
        emptyList()
    }
}

/**
 * The booked person's timesheets as `bookingDeleteSignedTimesheetWarning` takes them (RULEBOOK 1.33.0 §2 with platform
 * guardrail 1; known issue #57). The twin of iOS `SignedTimesheetPeople.timesheetUserIds` +
 * `FirebaseBackend.signedTimesheetCandidates` and of web `bookedPersonTimesheetUserIds` +
 * `signedTimesheetCandidatesFromDocs`. Inputs only; every decision is the rulebook's:
 *
 * - who the booking names: its document reader (`parseBookingDocument.operativeId`,
 *   `parseManagerSiteBookingDocument.userId`);
 * - every id that person goes by: `resolveBookingPerson` (the account), then `personIdSet` of that account over the
 *   `rosterPeople` roster, then the stored id; a booking naming no account gives just the stored id;
 * - their sheets: the reads above, each sheet stored without `userId` given the id its document id names
 *   (`timesheetDocumentSubjectId`), and its pay run from `parsePayrunSnapshotSheet` (`startDayKey` / `endDayKey`); a
 *   document that is not a readable timesheet, or has no end day, is left out.
 *
 * The warning itself is [BookingEditor.deleteWarning] (`bookingDeleteSignedTimesheetWarning` for the booking's day).
 * A firm's booking is never checked (iOS and web warn only for labour and manager schedule bookings).
 */
class SignedTimesheetSheets(private val engine: RulebookEngine, private val reads: PersonTimesheetReads) : BookedPersonSheets {
    /**
     * The sheets for [booking]'s person. Empty when there is nothing to check (a firm's booking, no stored person);
     * null when the engine had no answer (no warning is shown then, as on iOS when its read gives nothing).
     *
     * @param users the `users` rows (`parseUserDocument`), as the screen's live listener last gave them.
     * @param operatives the `operatives` rows (`parseOperativeDocument`).
     * @param timeZone the organisation's IANA zone, never the phone's.
     */
    override suspend fun sheets(
        organizationId: String,
        booking: EditableBooking,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        timeZone: String,
    ): List<JsonObject>? {
        val stored = storedPerson(booking, timeZone) ?: return null
        if (stored.isEmpty()) return emptyList()
        val ids = personIds(stored, users, operatives) ?: return null
        val prefix = engine.timesheetDocumentPrefix() ?: return null
        val out = ArrayList<JsonObject>()
        for (doc in reads.documents(organizationId, ids, prefix)) {
            // A sheet stored without `userId` names its person in its document id (`timesheetDocumentSubjectId`).
            val data = if (doc.data.text("userId").isNullOrBlank()) {
                val subject = engine.timesheetDocumentSubjectId(doc.id) ?: return null
                if (subject.isEmpty()) doc.data else JsonObject(doc.data + ("userId" to JsonPrimitive(subject)))
            } else doc.data
            val sheet = engine.parsePayrunSnapshotSheet(doc.id, data, timeZone) ?: return null
            val run = sheet.value ?: continue
            val end = run.text("endDayKey")?.takeIf(String::isNotEmpty) ?: continue
            val start = run.text("startDayKey") ?: end
            // The stored fields (with the `userId` given above), and the pay run's days, as iOS and web pass them.
            out += JsonObject(data + mapOf("startDayKey" to JsonPrimitive(start), "endDayKey" to JsonPrimitive(end)))
        }
        return out
    }

    /** The stored person id ("" when none, or a firm's booking); null without a reader answer. */
    private suspend fun storedPerson(booking: EditableBooking, timeZone: String): String? {
        val docs = listOf(StoredDocument(booking.id, booking.stored))
        val (rows, field) = when (booking.collection) {
            BookingCollection.LABOUR -> engine.parseBookings(docs, timeZone) to "operativeId"
            BookingCollection.MANAGER_SCHEDULE -> engine.parseManagerSiteBookings(docs, timeZone) to "userId"
            else -> return ""
        }
        rows ?: return null
        return rows.firstOrNull()?.text(field)?.trim().orEmpty()
    }

    /** Every users id the person goes by, then the stored id, each once (iOS / web order). Null without an answer. */
    private suspend fun personIds(stored: String, users: List<JsonObject>, operatives: List<JsonObject>): List<String>? {
        val roster = engine.rosterPeople(users)?.people ?: return null
        val resolved = engine.resolveBookingPerson(stored, bookingPersonInputFromRoster(roster, operatives)) ?: return null
        val accountId = resolved.text("accountId")?.takeIf(String::isNotBlank)
        val account = accountId?.let { id -> roster.firstOrNull { it.text("id") == id } } ?: return listOf(stored)
        val ids = engine.personIdSet(account, kotlinx.serialization.json.JsonArray(roster)) ?: return null
        val seen = HashSet<String>()
        return (ids + stored).map(String::trim).filter { it.isNotEmpty() && seen.add(it) }
    }
}
