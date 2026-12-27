package us.projectplanner.android.data

/**
 * What one open booking page has saved itself (RULEBOOK §37 "A new booking the server refuses keeps its page open", 1.199.0):
 * after a save that somebody was refused in, the page stays open and its next press books only the rest. The page keeps
 * [BookingSaveReport.savedHere] and gives it back in [BookingSaveInput.savedHere]; [BookingSaver] leaves out what is in it.
 *
 * @property people everybody the last save was asked for: pressed again for the same people, the rest joins [groupId] (§5,
 *   1.190.0, point 61).
 */
data class SavedHere(val bookings: List<Booking>, val people: Set<String>, val groupId: String?) {
    /**
     * One [request] saved, or kept on this phone without a signal, and the id its booking is stored under. [queuedAs]: the queued
     * change it waited in, if it did; one that leaves the queue without being sent was not saved after all.
     */
    data class Booking(val request: BookingSaveRequest, val documentId: String, val queuedAs: String? = null)
}

/** What the page has saved once this save has kept [kept] too, in the group [groupId]. Null: nothing so far. */
internal fun BookingSaveInput.savedHereWith(kept: List<SavedHere.Booking>, groupId: String?): SavedHere? =
    if (kept.isEmpty()) savedHere else SavedHere(savedHere?.bookings.orEmpty() + kept, askedFor(), groupId)

/** Everybody the requests name. */
internal fun BookingSaveInput.askedFor(): Set<String> = requests.mapTo(LinkedHashSet()) { it.personId }
