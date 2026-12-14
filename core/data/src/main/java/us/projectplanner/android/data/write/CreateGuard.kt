package us.projectplanner.android.data.write

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Which new documents the writer may create. A safety catch, not a business rule: it decides nothing about the data,
 * only keeps a document shape Android cannot write correctly out of Firestore.
 *
 * Two questions:
 * - [allows]: may a plain set create a document at this path ([FirestoreWriter.create], [FirestoreWriter.setMerge],
 *   [FirestoreWriter.setDocument], [TransactionWriter.create], [TransactionWriter.setMerge], a batch's set; a `set` can
 *   create a document too);
 * - [allowsCreateDocument]: may a create builder's whole document ([FirestoreWriter.createDocument],
 *   [TransactionWriter.createDocument], [BatchWrite.CreateDocument]) be written there.
 *
 * [App] is the guard the app runs with:
 * - `bookings`, `subcontractorBookings` and `holidayBookings` are created ONLY through `createDocument`, from the
 *   rulebook's create builders (`bookingCreateDocument`, `subcontractorBookingCreateDocument`,
 *   `holidayRequestCreateDocument`, rulebook 1.123.0, web P51). Their answers name the fields that are Timestamps
 *   (`timestampFields`); a plain set of the older builders' fields would store `date` as a number, which sorts below
 *   every Timestamp and drops the booking out of every `date >=` listener (known issue #49, closed for these three);
 * - `managerSiteBookings` stays refused both ways: the rulebook has no create builder for it yet (web P52).
 *
 * Beside the guard, each create builder's document is written only into its own builder's collection
 * ([CreateDocumentFields.BUILDER_COLLECTIONS], another safety catch).
 *
 * Edits keep their own catch ([editWaitsOnP51]): an edit carrying a date-like field as an instant still waits.
 */
fun interface CreateGuard {
    /** True when a plain set may create a new document at [path]. */
    fun allows(path: String): Boolean

    /**
     * True when a create builder's document ([us.projectplanner.android.rulebook.CreateDocument]) may be written at
     * [path]. By default: wherever [allows] does, and in [CREATED_THROUGH_CREATE_DOCUMENT].
     */
    fun allowsCreateDocument(path: String): Boolean =
        allows(path) || organizationCollection(path) in CREATED_THROUGH_CREATE_DOCUMENT

    companion object {
        /** Created only through `createDocument`, from the rulebook's create builders (1.123.0, web P51). */
        val CREATED_THROUGH_CREATE_DOCUMENT: Set<String> = setOf("bookings", "subcontractorBookings", "holidayBookings")

        /** No create builder yet (web P52): never created by Android. */
        val WAITING_ON_P52: Set<String> = setOf("managerSiteBookings")

        /** The collections a plain set never creates in ([App.allows]). */
        val GUARDED: Set<String> = CREATED_THROUGH_CREATE_DOCUMENT + WAITING_ON_P52

        /**
         * The fields of a guarded booking whose rulebook value may be an instant (`date`, `createdAt`, `updatedAt`, and
         * the slot's clock times when the rulebook hands them as instants). An edit carrying one as an instant waits
         * ([editWaitsOnP51]).
         */
        val P51_DATE_FIELDS: Set<String> = setOf("date", "workStartTime", "workEndTime", "createdAt", "updatedAt")

        /**
         * True when an edit of the document at [path] must wait under [guard]: a plain set may not create a document
         * there ([allows]), and [fields] carry one of [P51_DATE_FIELDS] as rulebook JSON for an instant (a millisecond
         * number or a `{ seconds, nanoseconds }` map). The edit builders do not name their Timestamp fields yet, so
         * Android cannot tell which Firestore type the rulebook means; the edit is never written as a guess (known issue
         * #49, still open for edits). A text value ("08:00") is not an instant.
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

        /** The guard the app runs with (see [CreateGuard]). */
        val App: CreateGuard = object : CreateGuard {
            override fun allows(path: String) = organizationCollection(path) !in GUARDED
            override fun allowsCreateDocument(path: String) = organizationCollection(path) !in WAITING_ON_P52
        }

        /**
         * `organizations/{orgId}/{collection}/{id}` → `collection`; null for any other shape (never refused by [App]:
         * only those four collections' documents are guarded).
         */
        fun organizationCollection(path: String): String? {
            val parts = path.trim().trim('/').split('/')
            return if (parts.size == 4 && parts[0] == "organizations") parts[2] else null
        }
    }
}
