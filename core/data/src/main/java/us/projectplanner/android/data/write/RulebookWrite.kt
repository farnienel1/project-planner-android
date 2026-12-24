package us.projectplanner.android.data.write

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.CreateDocumentBuilder

/**
 * One partial update as a rulebook write builder answers it: `set` (field path → value) and `remove` (field paths to
 * delete), the `{ set, remove }` shape of `documentWriteFields` and the other `…WriteFields` builders (RULEBOOK §1
 * "Partial writes only"). Plain data: the values are the rulebook's, never worked out here.
 */
data class RulebookWrite(val set: JsonObject, val remove: List<String> = emptyList()) {
    /** Nothing changed: no write is made (RULEBOOK §1 "Never re-save what you didn't change"). */
    val isEmpty: Boolean get() = set.isEmpty() && remove.isEmpty()

    companion object {
        /**
         * Reads a `{ set, remove }` answer. Null when the answer is not that shape (no answer is never a write).
         * A builder that answers null ("nothing to write") gives null too; the caller treats both as no write.
         */
        fun fromAnswer(answer: JsonElement?): RulebookWrite? {
            val obj = answer as? JsonObject ?: return null
            val set = obj["set"] as? JsonObject ?: return null
            val remove = when (val r = obj["remove"]) {
                null, is JsonNull -> emptyList()
                is JsonArray -> r.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
                else -> return null
            }
            return RulebookWrite(set, remove)
        }
    }
}

/**
 * Turns rulebook JSON into the values Firestore stores. Plain conversion, no business rule: strings, booleans, whole
 * numbers as Long, other numbers as Double, objects as maps, arrays as lists.
 *
 * The packed script cannot hold a Firestore Timestamp, so builders that need a time take a token text (for example
 * `LEGAL_PACK_ACCEPTED_AT_TOKEN`) and every string equal to a key of [tokens] is swapped for its value, as iOS does.
 */
object FirestoreValues {
    fun convert(value: JsonElement, tokens: Map<String, Any?> = emptyMap()): Any? = when (value) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            value.isString -> if (tokens.containsKey(value.content)) tokens[value.content] else value.content
            value.booleanOrNull != null -> value.booleanOrNull
            value.longOrNull != null -> value.longOrNull
            else -> value.doubleOrNull
        }
        is JsonObject -> value.mapValues { (_, v) -> convert(v, tokens) }
        is JsonArray -> value.map { convert(it, tokens) }
    }

    /**
     * The field map of one Firestore `update`: every `set` path with its value, every `remove` path with
     * [deleteValue] (Firestore's delete sentinel). Dotted keys are field paths, so only those fields change.
     */
    fun updateMap(write: RulebookWrite, deleteValue: Any, tokens: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        write.set.forEach { (path, v) -> out[path] = convert(v, tokens) }
        write.remove.forEach { path -> if (!write.set.containsKey(path)) out[path] = deleteValue }
        return out
    }
}

/**
 * The one converter from a create builder's answer ([CreateDocument]: `bookingCreateDocument`,
 * `subcontractorBookingCreateDocument`, `holidayRequestCreateDocument`, `managerSiteBookingCreateDocument`, RULEBOOK
 * §1 "Create documents") to the field
 * map of one whole-document Firestore `set`. Used by [FirestoreWriter.createDocument], [TransactionWriter.createDocument]
 * and [BatchWrite.CreateDocument]. Plain conversion, no business rule: which fields are Timestamps or the server time,
 * and whether metadata is added, are the rulebook's answer.
 *
 * - each field in `timestampFields` must hold a whole number of epoch milliseconds (written as [WriteSink.timestamp])
 *   or null (stays null); anything else, a missing field included, is [CreateFields.NoAnswer];
 * - each `serverTimeFields` key gets [WriteSink.serverTimestamp];
 * - with `withWriteMetadata`, [metadata] (`writeMetadataFields(uid, 'android')`) and the server `updatedAt` are added;
 *   without it [metadata] is ignored. Metadata asked for but not given is [CreateFields.NoAnswer];
 * - refused ([CreateFields.NotAllowed], a programming mistake, nothing written): the document's builder is not the one
 *   [BUILDER_COLLECTIONS] names for [path]'s collection; `documentId` not the `id` field in `set` (a builder in
 *   [ID_FIELD_OPTIONAL] may also have no `id` field) or not the last part of [path]; a `serverTimeFields` key also in `set` or in `timestampFields`; a dotted key anywhere (RULEBOOK §1: never
 *   with a set).
 */
object CreateDocumentFields {
    /**
     * Which collection each create builder's document may be written into (`organizations/{orgId}/{collection}/{id}`).
     * A safety catch, not a business rule: it decides nothing about the data, it only keeps a document out of a
     * collection whose builder did not make it (a labour booking is never written as a leave request). The collections
     * are where RULEBOOK §1 "Create documents" (labour booking, subcontractor booking, leave request, manager schedule
     * booking), §2 and §21 (a job: `projects` or `smallWorks`) store them.
     */
    val BUILDER_COLLECTIONS: Map<String, Set<String>> = mapOf(
        CreateDocumentBuilder.BOOKING to setOf("bookings"),
        CreateDocumentBuilder.SUBCONTRACTOR_BOOKING to setOf("subcontractorBookings"),
        CreateDocumentBuilder.HOLIDAY_REQUEST to setOf("holidayBookings"),
        CreateDocumentBuilder.MANAGER_SITE_BOOKING to setOf("managerSiteBookings"),
        CreateDocumentBuilder.NOTIFICATION to setOf("notifications"),
        // 1.128.0 (web P222): one builder for both job kinds.
        CreateDocumentBuilder.JOB to setOf("projects", "smallWorks"),
        CreateDocumentBuilder.CLIENT to setOf("clients"),
        CreateDocumentBuilder.QUALIFICATION_ROW to setOf("operatives"),
    )

    /**
     * Builders whose `set` may carry no `id` field (today's `notificationCreateDocument` and `jobCreateDocument` have
     * none): for them the id is checked when there is one, so a later pack that adds `id` (equal to `documentId`) keeps
     * every document written.
     */
    private val ID_FIELD_OPTIONAL: Set<String> = setOf(CreateDocumentBuilder.NOTIFICATION, CreateDocumentBuilder.JOB)

    /**
     * What is wrong with [doc] for [path] before anything is converted: [CreateFields.NotAllowed] (wrong collection for
     * its builder, an id mismatch, a server-time field also set or a Timestamp, a dotted key), [CreateFields.NoAnswer]
     * (a Timestamp field that is not a whole number or null), or null when it can be written. Needs no metadata and no
     * sink, so a queued create is checked before it is sent ([us.projectplanner.android.data.offline.BookingReplay]).
     */
    fun problem(doc: CreateDocument, path: String): CreateFields? {
        val collection = CreateGuard.organizationCollection(path) ?: return CreateFields.NotAllowed
        if (collection !in BUILDER_COLLECTIONS[doc.builder].orEmpty()) return CreateFields.NotAllowed
        val id = (doc.set["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val idMatches = id == doc.documentId || (doc.builder in ID_FIELD_OPTIONAL && "id" !in doc.set)
        if (!idMatches || path.trim().trimEnd('/').substringAfterLast('/') != doc.documentId) return CreateFields.NotAllowed
        if ((doc.set.keys + doc.timestampFields + doc.serverTimeFields).any { '.' in it }) return CreateFields.NotAllowed
        if (doc.serverTimeFields.any { it in doc.set || it in doc.timestampFields }) return CreateFields.NotAllowed
        if (doc.timestampFields.any { epochMs(doc.set[it]) == null }) return CreateFields.NoAnswer
        return null
    }

    /** A Timestamp field's value: [Instant] with its milliseconds, [Null], or null when it is neither. */
    private fun epochMs(value: JsonElement?): TimestampValue? = when (value) {
        is JsonNull -> TimestampValue.Null
        is JsonPrimitive -> value.takeUnless { it.isString }?.longOrNull?.let { TimestampValue.Instant(it) }
        else -> null
    }

    private sealed interface TimestampValue {
        data object Null : TimestampValue
        data class Instant(val epochMs: Long) : TimestampValue
    }

    fun toFirestore(doc: CreateDocument, sink: WriteSink, path: String, metadata: JsonObject?): CreateFields {
        problem(doc, path)?.let { return it }
        val out = LinkedHashMap<String, Any?>()
        doc.set.forEach { (key, value) -> out[key] = FirestoreValues.convert(value) }
        for (key in doc.timestampFields) {
            out[key] = when (val value = epochMs(doc.set[key])) {
                is TimestampValue.Instant -> sink.timestamp(value.epochMs)
                TimestampValue.Null -> null
                null -> return CreateFields.NoAnswer
            }
        }
        doc.serverTimeFields.forEach { out[it] = sink.serverTimestamp }
        if (doc.withWriteMetadata) {
            val stamp = metadata ?: return CreateFields.NoAnswer
            stamp.forEach { (key, value) -> out[key] = FirestoreValues.convert(value) }
            out["updatedAt"] = sink.serverTimestamp
        }
        return CreateFields.Ready(out)
    }
}

/** What [CreateDocumentFields.toFirestore] came to. */
sealed interface CreateFields {
    /** The fields of the whole-document `set`, in Firestore form. */
    data class Ready(val fields: Map<String, Any?>) : CreateFields

    /** The answer is not usable as it stands (a Timestamp field that is not a number or null, no metadata): no write. */
    data object NoAnswer : CreateFields

    /** A caller's mistake (id mismatch, a server-time field also set, a dotted key): no write. */
    data object NotAllowed : CreateFields
}
