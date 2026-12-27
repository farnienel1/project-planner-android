package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.BookingRemoveAction
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.schedulablePeople
import us.projectplanner.android.rulebook.text

/** The stored documents and lists Warnings' buttons need, as the scan read them. Equal while the lists are the same ones. */
class WarningsContext(
    /** The viewer as the read plans take them (`JobAccessViewer`). */
    val viewer: JsonObject,
    /** Every id the viewer goes by. */
    val viewerIds: List<String>,
    val organization: JsonObject,
    val managers: List<JsonObject>,
    val users: List<JsonObject>,
    val operatives: List<JsonObject>,
    val storedOperatives: List<StoredDocument>,
    /** Each active clash's bookings as stored, by (collection, id), with the job each is on ([clashBookings]). */
    val bookings: Map<Pair<String, String>, JsonObject>,
    val bookingJobs: Map<Pair<String, String>, JsonObject>,
) {
    override fun equals(other: Any?): Boolean = other is WarningsContext && viewer == other.viewer && viewerIds == other.viewerIds &&
        organization == other.organization && managers === other.managers && users === other.users && operatives === other.operatives &&
        storedOperatives === other.storedOperatives &&
        bookings == other.bookings && bookingJobs == other.bookingJobs

    override fun hashCode(): Int = bookings.hashCode()

    /** The booking [row] of a clash as the editor takes it, and who is asking; null when it was not read as stored. */
    fun booking(row: ClashBooking): Pair<EditableBooking, BookingAccess>? {
        val key = row.collection to row.id
        val stored = bookings[key] ?: return null
        return EditableBooking(row.collection, row.id, stored) to BookingAccess(viewer, bookingJobs[key], managers)
    }
}

/**
 * The clash [rows]' bookings as stored and the job each is on, by (collection, id). [lists]: the two booking lists by
 * collection; [jobIdOf]: `bookingJobId`. The job is the one the booking itself names ([jobOfBooking]), as Daily Overview.
 * One without an answer has no job, so nobody is offered it as that job's manager.
 */
internal suspend fun RulebookEngine.clashBookings(
    rows: List<ClashBooking>,
    lists: Map<String, Live.Rows>,
    jobs: Live.Rows,
    jobIdOf: suspend (JsonObject, String) -> Maybe<String>?,
): Pair<Map<Pair<String, String>, JsonObject>, Map<Pair<String, String>, JsonObject>> {
    val bookings = HashMap<Pair<String, String>, JsonObject>()
    val bookingJobs = HashMap<Pair<String, String>, JsonObject>()
    for (row in rows) {
        val key = row.collection to row.id
        val list = lists[row.collection] ?: continue
        val stored = list.stored.firstOrNull { it.id == row.id }?.data ?: continue
        bookings[key] = stored
        val jobId = list.items.firstOrNull { it.text("id") == row.id }?.let { jobIdOf(it, row.collection)?.value } ?: continue
        jobOfBooking(stored, jobId, jobs.items, jobs.twinSmallWorks)?.value?.let { bookingJobs[key] = it }
    }
    return bookings to bookingJobs
}

/** Where a leave card's "Annual leave" goes: the viewer's own leave (null [personId]), or that person's page. */
data class LeavePageTarget(val personId: String?)

/** What the page's cards may open or delete, for this viewer. Nothing is offered that the rulebook did not allow. */
data class WarningLinks(
    /** `canScheduleOperatives`: "Book labour for this day" and "Book the PM". */
    val canBook: Boolean = false,
    /** The qualification cards (by card key) with "Open operative", and the account each opens. */
    val operatives: Map<String, String> = emptyMap(),
    /** The leave cards (by card key) with "Annual leave". */
    val leave: Map<String, LeavePageTarget> = emptyMap(),
    /** The clash bookings the viewer may delete (`bookingRemoveAction` said `delete`), by (card id, booking id). */
    val removable: Set<Pair<String, String>> = emptySet(),
)

/**
 * [WarningLinks] for the list shown (parity A34, known issues #67 and #571). iOS `WarningsDetailView`:
 * `canBookLabourFromWarning`, `openOperativeTarget`, `openAnnualLeave`, `clashEntryRemovable`. Every permission is the
 * rulebook's: `canScheduleOperatives`, `editUserAccess(...).canEdit` or `visitingOperativesManagerAccess` for the account
 * `schedulablePeople` gives the certificate's Operatives row, and `bookingRemoveAction`.
 */
class WarningLinkRules(
    private val engine: RulebookEngine,
    private val removeAction: suspend (BookingAccess, EditableBooking) -> String?,
) {
    /** [storedUsers] are the accounts as stored (`editUserAccess` reads the document, not the reader's row). */
    suspend fun links(state: WarningsState.Ready, storedUsers: List<StoredDocument>, userDocument: JsonObject, uid: String, organizationId: String): WarningLinks {
        val context = state.context ?: return WarningLinks()
        val cards = state.cards.byRow.values.distinct()
        return WarningLinks(
            canBook = cards.any { it.bookLabel != null } && engine.canScheduleOperatives(userDocument) == true,
            operatives = operatives(cards.filter { it.kind == NoticeRow.QUALIFICATION }, context, storedUsers, userDocument, uid, organizationId),
            leave = cards.filter { it.kind == NoticeRow.LEAVE }.mapNotNull { card -> leave(card, context)?.let { card.key to it } }.toMap(),
            removable = state.active.filterIsInstance<ClashCard>().flatMap { card ->
                card.bookings.filter { row ->
                    val (booking, access) = context.booking(row) ?: return@filter false
                    removeAction(access, booking) == BookingRemoveAction.DELETE
                }.map { card.cardId to it.id }
            }.toSet(),
        )
    }

    private suspend fun operatives(cards: List<NoticeCard>, context: WarningsContext, storedUsers: List<StoredDocument>, userDocument: JsonObject, uid: String, organizationId: String): Map<String, String> {
        if (cards.isEmpty()) return emptyMap()
        fun rows(list: List<StoredDocument>) = list.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val accounts = rows(storedUsers)
        val people = engine.schedulablePeople(rows(context.storedOperatives), accounts, null, emptyList()) ?: return emptyMap()
        val viewer = JsonObject(userDocument + ("id" to JsonPrimitive(uid)))
        val creator = context.organization.text("creatorUserId")
        return cards.mapNotNull { card ->
            val row = card.personIds.firstOrNull() ?: return@mapNotNull null
            val person = people.firstOrNull { row in it.bookingIds } ?: return@mapNotNull null
            val account = accounts.firstOrNull { it.text("id") == person.userId } ?: return@mapNotNull null
            val id = account.text("id") ?: return@mapNotNull null
            // Web `canOpenOperativeFromWarning`: whoever may edit them, or only their name here and their qualifications (1.201.1, P968).
            val access = engine.editUserAccessHere(viewer, account, creator, organizationId) ?: return@mapNotNull null
            val opens = access.canEdit || engine.visitingManagerHere(viewer, account, creator, organizationId)?.let { it.editsName || it.editsQualifications } == true
            if (opens) card.key to id else null
        }.toMap()
    }

    /** iOS `openAnnualLeave`: the first of the row's ids; the viewer's own leave when that is one of theirs. */
    private suspend fun leave(card: NoticeCard, context: WarningsContext): LeavePageTarget? {
        val person = card.personIds.firstOrNull() ?: return LeavePageTarget(null)
        val id = engine.normalizeDocumentId(person) ?: return null
        val own = context.viewerIds.any { (engine.normalizeDocumentId(it) ?: return null) == id }
        return LeavePageTarget(if (own) null else person)
    }

}
