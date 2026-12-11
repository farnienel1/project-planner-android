package us.projectplanner.android.data.write

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Which new documents the writer may create ([FirestoreWriter.create], [FirestoreWriter.setMerge],
 * [FirestoreWriter.setDocument], [TransactionWriter.create], [TransactionWriter.setMerge]; a `set` can create a
 * document too). A safety catch, not a business rule: it decides nothing about the data, only keeps a document shape Android cannot yet write correctly
 * out of Firestore.
 *
 * [UntilP51] refuses every new labour, manager schedule and subcontractor booking and every new leave request. Their
 * rulebook create builders (`bookingWriteFields`, `subcontractorBookingCreateFields`, `holidayRequestWriteFields`)
 * return instants as millisecond numbers that "each app writes as its Timestamp type", and say nothing of which fields
 * those are. A number in `date` sorts below every Timestamp, so such a booking would drop out of every `date >=`
 * listener on every phone. Android would have to guess which fields are dates, which AGENTS.md forbids. Web proposal
 * P51 asks for Firestore-ready create builders; until it is synced (owner answer Q8: wait for P51), no such create
 * reaches Firestore, from a screen or from a replayed queue item (known issue #49).
 */
fun interface CreateGuard {
    /** True when a new document may be written at [path]. */
    fun allows(path: String): Boolean

    companion object {
        /** The collections whose create builders wait on P51 (see [CreateGuard]). */
        val WAITING_ON_P51: Set<String> = setOf("bookings", "managerSiteBookings", "subcontractorBookings", "holidayBookings")

        /**
         * The fields of a guarded booking whose rulebook value may be an instant (P51's `date`, `createdAt`,
         * `updatedAt`, and the slot's clock times when the rulebook hands them as instants). An edit carrying one as an
         * instant waits like a create ([editWaitsOnP51]).
         */
        val P51_DATE_FIELDS: Set<String> = setOf("date", "workStartTime", "workEndTime", "createdAt", "updatedAt")

        /**
         * True when an edit of the document at [path] must wait for P51 under [guard]: the guard refuses a new document
         * there, and [fields] carry one of [P51_DATE_FIELDS] as rulebook JSON for an instant (a millisecond number or a
         * `{ seconds, nanoseconds }` map). Android cannot tell which Firestore type the rulebook means for it, so the
         * edit is never written as a guess (known issue #49). A text value ("08:00") is not an instant.
         */
        fun editWaitsOnP51(guard: CreateGuard, path: String, fields: JsonObject): Boolean {
            if (guard.allows(path)) return false
            return P51_DATE_FIELDS.any { key -> isInstant(fields[key]) }
        }

        private fun isInstant(value: JsonElement?): Boolean = when (value) {
            is JsonPrimitive -> !value.isString && value.content != "null" && value.content != "true" && value.content != "false"
            is JsonObject -> "seconds" in value || "nanoseconds" in value
            else -> false
        }

        /** The guard the app runs with until P51 is synced. */
        val UntilP51 = CreateGuard { path -> organizationCollection(path) !in WAITING_ON_P51 }

        /**
         * `organizations/{orgId}/{collection}/{id}` → `collection`; null for any other shape (never refused by
         * [UntilP51]: only those four collections' documents are guarded).
         */
        fun organizationCollection(path: String): String? {
            val parts = path.trim().trim('/').split('/')
            return if (parts.size == 4 && parts[0] == "organizations") parts[2] else null
        }
    }
}
