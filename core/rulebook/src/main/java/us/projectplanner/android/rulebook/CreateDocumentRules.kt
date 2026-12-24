package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * RULEBOOK §1 "Create documents" (1.123.0, Android P51; 1.124.0, Android P52): a new labour booking, subcontractor
 * booking, leave request or manager schedule booking is built whole by the rulebook. Web lib/canonical/createWrites.ts
 * (`bookingCreateDocument`, `subcontractorBookingCreateDocument`, `holidayRequestCreateDocument`,
 * `managerSiteBookingCreateDocument`, `NEW_DOCUMENT_ID_FORM`, `isNewDocumentIdForm`).
 * iOS twin: not yet; iOS hand-off v1.123.0 (iOS still writes these through `bookingWriteFields`,
 * `subcontractorBookingCreateFields` and `holidayRequestWriteFields` with its own Timestamp fields).
 *
 * Kotlin only passes the input and reads the answer back; which fields are Timestamps, which take the server time and
 * whether write metadata is added are the rulebook's answer. The write layer turns it into Firestore values
 * (`CreateDocumentFields` and `FirestoreWriter.createDocument` in core/data). A null return means the engine had no
 * answer: nothing is written on a guess.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/** The names of the rulebook's create builders, as [CreateDocument.builder] carries them. Names only. */
object CreateDocumentBuilder {
    const val BOOKING = "bookingCreateDocument"
    const val SUBCONTRACTOR_BOOKING = "subcontractorBookingCreateDocument"
    const val HOLIDAY_REQUEST = "holidayRequestCreateDocument"

    /** 1.124.0 (web P52): a new manager schedule booking. */
    const val MANAGER_SITE_BOOKING = "managerSiteBookingCreateDocument"

    /** 1.125.0 (Android P190): a new inbox row. Its `set` carries no `id` field (the row id is the document id). */
    const val NOTIFICATION = "notificationCreateDocument"

    /**
     * 1.128.0 (web P222): a new project or small works job. Its `set` carries no `id` field (the job id is the document
     * id), and it goes into `projects` or `smallWorks`.
     */
    const val JOB = "jobCreateDocument"

    /** 1.158.0 (Android P562): a new client (`clients/{id}`), its `id` in `set` too. */
    const val CLIENT = "clientCreateDocument"

    /** 1.169.0 (Android P674): the `operatives` row a person's first qualifications save makes ([qualificationRowPlan]). */
    const val QUALIFICATION_ROW = "qualificationRowCreateDocument"
}

/**
 * A new document as a create builder answers it (`CreateDocument` in createWrites.ts), ready for the write layer.
 *
 * @property builder the [CreateDocumentBuilder] that made it, so the write layer writes it only into that builder's
 *   collection (a labour booking never lands in `holidayBookings`).
 * @property documentId the id to write at (the same as the `id` field in [set]).
 * @property set every stored field. A field named in [timestampFields] holds epoch milliseconds (or null).
 * @property timestampFields fields written as the SDK Timestamp of that instant, never as the number.
 * @property serverTimeFields fields left out of [set] and written as the server time.
 * @property withWriteMetadata the app adds `writeMetadataFields(uid, 'android')`.
 */
data class CreateDocument(
    val builder: String,
    val documentId: String,
    val set: JsonObject,
    val timestampFields: List<String>,
    val serverTimeFields: List<String>,
    val withWriteMetadata: Boolean,
)

/** What a create builder answered (`CreateDocumentResult`). */
sealed interface CreateDocumentAnswer {
    /** `{ ok: true, … }`: the document to write. */
    data class Ok(val document: CreateDocument) : CreateDocumentAnswer

    /** `{ ok: false, errors }`: the rulebook refused the input (for example `missing_created_at`, `invalid`). */
    data class Refused(val errors: List<String>) : CreateDocumentAnswer
}

/**
 * Reads [builder]'s `CreateDocumentResult`; null when it is not that shape (no answer is never a write): `ok` not a
 * boolean, an empty or missing `documentId`, `set` not an object, a field list that is not all texts, `withWriteMetadata`
 * not a boolean, or a refusal without its `errors` texts.
 */
internal fun readCreateDocumentAnswer(builder: String, answer: JsonElement?): CreateDocumentAnswer? {
    val obj = answer as? JsonObject ?: return null
    return when (obj["ok"].asBool()) {
        true -> {
            val documentId = obj["documentId"].asText()?.takeIf { it.isNotEmpty() } ?: return null
            val set = obj["set"] as? JsonObject ?: return null
            val timestampFields = obj["timestampFields"].asTexts() ?: return null
            val serverTimeFields = obj["serverTimeFields"].asTexts() ?: return null
            val withWriteMetadata = obj["withWriteMetadata"].asBool() ?: return null
            CreateDocumentAnswer.Ok(CreateDocument(builder, documentId, set, timestampFields, serverTimeFields, withWriteMetadata))
        }
        false -> CreateDocumentAnswer.Refused(obj["errors"].asTexts() ?: return null)
        null -> null
    }
}

private suspend fun RulebookEngine.createDocument(function: String, input: JsonObject): CreateDocumentAnswer? =
    readCreateDocumentAnswer(function, call(function, args(input)).valueOrNull())

/**
 * `bookingCreateDocument(input)`: a new labour booking (`organizations/{orgId}/bookings/{id}`). [input] is the
 * `CanonicalBookingInput` of `bookingWriteFields` (`id`, `operativeId`, `projectId`, `dateMs`, `timeSlot`, `status`,
 * `bookedBy`, …) with `createdAtMs`, the create instant (required: `missing_created_at` without it). Null when the
 * engine had no answer. iOS twin: not yet; iOS hand-off v1.123.0.
 */
suspend fun RulebookEngine.bookingCreateDocument(input: JsonObject): CreateDocumentAnswer? =
    createDocument(CreateDocumentBuilder.BOOKING, input)

/**
 * `subcontractorBookingCreateDocument(input)`: a new subcontractor booking
 * (`organizations/{orgId}/subcontractorBookings/{id}`). [input] is `SubcontractorBookingCreateInput` (`id`,
 * `subcontractorId`, `projectId`, `dateMs`, `timeSlot`, `bookedBy`, `createdAtMs`, …). Null when the engine had no
 * answer. iOS twin: not yet; iOS hand-off v1.123.0.
 */
suspend fun RulebookEngine.subcontractorBookingCreateDocument(input: JsonObject): CreateDocumentAnswer? =
    createDocument(CreateDocumentBuilder.SUBCONTRACTOR_BOOKING, input)

/**
 * `holidayRequestCreateDocument(input)`: a new leave request (`organizations/{orgId}/holidayBookings/{id}`, one per
 * `holidayRequestRanges` range). [input] is `HolidayRequestWriteInput` (`id`, `organizationId`, `userId`,
 * `startDayKey`, `endDayKey`, `timeSlot`, `status`, `approvedByUserId`, `timeZone` = the organisation's IANA zone).
 * Refused with `invalid` when the input is unusable. Null when the engine had no answer. iOS twin: not yet; iOS
 * hand-off v1.123.0.
 */
suspend fun RulebookEngine.holidayRequestCreateDocument(input: JsonObject): CreateDocumentAnswer? =
    createDocument(CreateDocumentBuilder.HOLIDAY_REQUEST, input)

/**
 * `managerSiteBookingCreateDocument(input)` (1.124.0, web P52): a new manager schedule booking
 * (`organizations/{orgId}/managerSiteBookings/{id}`). [input] is `ManagerSiteBookingCreateInput` (`id`,
 * `organizationId`, `userId`, `dateMs`, `createdAtMs`, `timeSlot`, `locationType`, `locationId`, `customLocationName`,
 * `workStartTime`, `workEndTime`, `isBreakRemoved`, `bookingGroupId`, `otMultiplierOverride`, `jobCollection`).
 * Refused with the rulebook's errors (`missing_created_at`, `invalid_time_slot`, `missing_location`, …). Null when the
 * engine had no answer. iOS twin: not yet (iOS writes it in `saveManagerSiteBooking`; iOS hand-off v1.124.0).
 */
suspend fun RulebookEngine.managerSiteBookingCreateDocument(input: JsonObject): CreateDocumentAnswer? =
    createDocument(CreateDocumentBuilder.MANAGER_SITE_BOOKING, input)

/** What the app found at a new inbox row's id, for [notificationCreateDocument] (`stored`). Names only. */
object NotificationStored {
    const val MISSING = "missing"
    const val EXISTS = "exists"
    /** No connection and nothing cached, or the read failed: the row is still written (owner decision 16 Dec). */
    const val UNREADABLE = "unreadable"
}

/**
 * `notificationCreateDocument(input, stored)` (1.125.0, Android P190): a new inbox row
 * (`organizations/{orgId}/notifications/{id}`) in the create-document form: the `notificationCreateFields` shape with
 * `createdAt` the server time (a scheduled type's due instant as a Timestamp), no write metadata. [input] is
 * `NotificationDocumentInput` (`id`, `organizationId`, `type`, `title`, `message`, `userId`, `actorUserId`, `relatedId`,
 * `dayKey`, `catalogue`, …); [stored] a [NotificationStored] name. Refused with `already_stored` when the row exists, or
 * the missing fields. Null when the engine had no answer. iOS twin: not yet (iOS hand-off v1.125.0;
 * `FirebaseBackend.saveNotification` until it syncs).
 */
suspend fun RulebookEngine.notificationCreateDocument(input: JsonObject, stored: String): CreateDocumentAnswer? =
    readCreateDocumentAnswer(
        CreateDocumentBuilder.NOTIFICATION,
        call(CreateDocumentBuilder.NOTIFICATION, args(input, JsonPrimitive(stored))).valueOrNull(),
    )

/**
 * `isNewDocumentIdForm(id)`: true when [id] has the form of a new document id (`NEW_DOCUMENT_ID_FORM`, an upper-case
 * UUID the app makes). Null when the engine had no answer. iOS twin: not yet; iOS hand-off v1.123.0.
 */
suspend fun RulebookEngine.isNewDocumentIdForm(id: String): Boolean? =
    call("isNewDocumentIdForm", args(JsonPrimitive(id)), memo = true).valueOrNull().asBool()

/** `NEW_DOCUMENT_ID_FORM`: the form of a new document id, as the rulebook describes it. */
data class NewDocumentIdForm(val kind: String, val case: String, val pattern: String, val example: String)

/** The rulebook constant's name, for [newDocumentIdForm]. */
const val NEW_DOCUMENT_ID_FORM = "NEW_DOCUMENT_ID_FORM"

/**
 * The `NEW_DOCUMENT_ID_FORM` constant (`{ kind: 'uuid', case: 'upper', pattern, example }`). Null when the engine had no
 * answer. iOS twin: not yet; iOS hand-off v1.123.0.
 */
suspend fun RulebookEngine.newDocumentIdForm(): NewDocumentIdForm? {
    val v = constant(NEW_DOCUMENT_ID_FORM).valueOrNull() as? JsonObject ?: return null
    return NewDocumentIdForm(
        kind = v["kind"].asText() ?: return null,
        case = v["case"].asText() ?: return null,
        pattern = v["pattern"].asText() ?: return null,
        example = v["example"].asText() ?: return null,
    )
}
