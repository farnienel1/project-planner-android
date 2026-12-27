package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Qualifications (RULEBOOK §5, §21; web `lib/canonical/qualificationSearch.ts`, `personQualifications.ts`).
// iOS: the `CanonicalBusinessEngine` wrappers of the same names (`CanonicalBusinessEngine.swift` "Qualification library
// search", `Rulebook+Qualifications.swift`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/** `QUALIFICATION_FILTER_ALL`: the "All" chip's key. iOS: `qualificationFilterAll`. */
suspend fun RulebookEngine.qualificationFilterAll(): String? =
    (constant("QUALIFICATION_FILTER_ALL").valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `qualificationSearchRecordFromItem(item)` for each library document, in trips of [READ_EACH_PER_TRIP]: `{ name, code, awardingBody,
 * section, subsection, notes }`. iOS builds the same record in `QualificationLibraryBrowser.searchRecords`.
 */
suspend fun RulebookEngine.qualificationSearchRecords(items: List<JsonObject>): List<JsonObject>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("qualificationSearchRecordFromItem", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/** `qualificationLibraryFilterChips(records)`: `{ key, label, count }` per chip, "All" first. iOS: same name. */
suspend fun RulebookEngine.qualificationLibraryFilterChips(records: List<JsonObject>): List<JsonObject>? =
    call("qualificationLibraryFilterChips", args(JsonArray(records))).valueOrNull().objects()

/**
 * `rankQualificationRecords(query, records, undefined, section)`: the indexes of [records] in [section] that match,
 * best first. iOS: `CanonicalBusinessEngine.rankQualificationRecords`.
 */
suspend fun RulebookEngine.rankQualificationRecords(query: String, records: List<JsonObject>, section: String): List<Int>? =
    call("rankQualificationRecords", args(JsonPrimitive(query), JsonArray(records), JsonNull, JsonPrimitive(section))).valueOrNull().objects()
        ?.map { (it["index"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null }

/**
 * `operativeRowsForPerson({ person, operatives, roster, emailClaims })`: the person's `operatives` rows (placeholders left
 * out). [person] is `{ id, email }`; [roster] rows are `{ id, email, formerUserIds, sameEmailUserIds, ghost }`, with
 * `passwordSet` and `status` beside [emailClaims]. [emailClaims] (1.199.0): the open company's `userEmails` as email (trimmed,
 * lower case) to users id; with them the rows on an email this company gave the person are theirs too. Null: not read, the
 * answer is the one without them. iOS: `CanonicalBusinessEngine.operativeRowsForPerson`.
 */
suspend fun RulebookEngine.operativeRowsForPerson(
    person: JsonObject, operatives: List<JsonObject>, roster: List<JsonObject>, emailClaims: Map<String, String>? = null,
): List<JsonObject>? = call("operativeRowsForPerson", rowsForPerson(person, operatives, roster, emailClaims)).valueOrNull().objects()

private fun rowsForPerson(person: JsonObject, operatives: List<JsonObject>, roster: List<JsonObject>, emailClaims: Map<String, String>?) =
    args(JsonObject(mapOf("person" to person, "operatives" to JsonArray(operatives), "roster" to JsonArray(roster), "emailClaims" to claimsObject(emailClaims))))

/** A company's email claims as a plain object; JSON null while they were not read. */
private fun claimsObject(claims: Map<String, String>?): JsonElement = claims?.let { read -> JsonObject(read.mapValues { JsonPrimitive(it.value) }) } ?: JsonNull

/** [operativeRowsForPerson] for each of [people], in order, in trips ([batchInTrips]); null when any had no answer. */
suspend fun RulebookEngine.operativeRowsForPeople(
    people: List<JsonObject>, operatives: List<JsonObject>, roster: List<JsonObject>, emailClaims: Map<String, String>? = null,
): List<List<JsonObject>>? =
    batchInTrips(people.map { RuleCall("operativeRowsForPerson", rowsForPerson(it, operatives, roster, emailClaims)) })
        .map { it.valueOrNull().objects() ?: return null }

/**
 * `personQualifications({ rows, preferredRowId })`: one entry per qualification id (without case) across the person's
 * rows, `{ id, name, expiryIso, certificateUrl, operativeId }`. iOS: `CanonicalBusinessEngine.personQualifications`. The
 * only wrapper of this rule (known issue #110); a null [preferredRowId] is sent as JSON `null`.
 */
suspend fun RulebookEngine.personQualifications(rows: List<JsonObject>, preferredRowId: String?): List<JsonObject>? =
    call(
        "personQualifications",
        args(JsonObject(mapOf("rows" to JsonArray(rows), "preferredRowId" to (preferredRowId?.let(::JsonPrimitive) ?: JsonNull)))),
    ).valueOrNull().objects()

/** [personQualifications] of each person's own rows ([rowsOf], in order) with no preferred row, in trips ([batchInTrips]); null when any had no answer. */
suspend fun RulebookEngine.peoplesQualifications(rowsOf: List<List<JsonObject>>): List<List<JsonObject>>? =
    batchInTrips(rowsOf.map { RuleCall("personQualifications", args(JsonObject(mapOf("rows" to JsonArray(it), "preferredRowId" to JsonNull)))) })
        .map { it.valueOrNull().objects() ?: return null }

// MARK: - Changing a person's qualifications (parity A59)

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun textMap(values: Map<String, String>) = JsonObject(values.mapValues { JsonPrimitive(it.value) })

private fun JsonElement?.textMap(): Map<String, String>? =
    (this as? JsonObject)?.let { map -> map.mapValues { it.value.textOrNull() ?: return null } }

/**
 * What an `operatives` row holds of a person's qualifications, as the write rules read and answer it: the assignment rows
 * (`{ id, name, hasEndDate, createdAtIso, updatedAtIso, endDateIso? }`), the expiry dates (qualification id to ISO UTC)
 * and the certificate links (qualification id to link).
 */
data class QualificationMaps(
    val qualifications: List<JsonObject> = emptyList(),
    val expiryIso: Map<String, String> = emptyMap(),
    val certificateUrls: Map<String, String> = emptyMap(),
) {
    internal fun json(extra: Map<String, JsonElement> = emptyMap()) = JsonObject(
        mapOf(
            "qualifications" to JsonArray(qualifications),
            "qualificationExpiryDates" to textMap(expiryIso),
            "qualificationCertificateURLs" to textMap(certificateUrls),
        ) + extra,
    )
}

/**
 * `mergeOperativeQualificationWrite({ previous, next })`: [next] laid over [previous] (an assignment of [previous] that
 * [next] does not have is kept, so one the person removed is left out of [previous]; the stored date of an assignment in
 * [next] goes unless [next] has one; the links of [removedCertificateIds] go). iOS:
 * `CanonicalBusinessEngine.mergeOperativeQualificationWrite`. Null: no answer, so nothing is written.
 */
suspend fun RulebookEngine.mergeOperativeQualificationWrite(
    previous: QualificationMaps,
    next: QualificationMaps,
    removedCertificateIds: List<String> = emptyList(),
): QualificationMaps? {
    val removed = JsonArray(removedCertificateIds.map(::JsonPrimitive))
    val input = JsonObject(mapOf("previous" to previous.json(), "next" to next.json(mapOf("removedCertificateIds" to removed))))
    val answer = call("mergeOperativeQualificationWrite", args(input)).valueOrNull() as? JsonObject ?: return null
    return QualificationMaps(
        answer["qualifications"].objects() ?: return null,
        answer["qualificationExpiryDates"].textMap() ?: return null,
        answer["qualificationCertificateURLs"].textMap() ?: return null,
    )
}

/**
 * `removedQualificationCertificateIds(previousUrls, nextUrls, assignedIds)`: which of [assignedIds] had a link in
 * [previousUrls] and have none in [nextUrls]. iOS: `CanonicalBusinessEngine.removedQualificationCertificateIds`.
 */
suspend fun RulebookEngine.removedQualificationCertificateIds(
    previousUrls: Map<String, String>,
    nextUrls: Map<String, String>,
    assignedIds: List<String>,
): List<String>? {
    val answer = call("removedQualificationCertificateIds", args(textMap(previousUrls), textMap(nextUrls), JsonArray(assignedIds.map(::JsonPrimitive)))).valueOrNull()
    return (answer as? JsonArray)?.map { it.textOrNull() ?: return null }
}

/**
 * `withQualificationExpiry(dates, id, date)`: [dates] with [qualificationId]'s expiry set to [iso], or cleared when null;
 * every other spelling of the id goes. iOS: `CanonicalBusinessEngine.withQualificationExpiry` (`Rulebook+Qualifications.swift`).
 */
suspend fun RulebookEngine.withQualificationExpiry(dates: Map<String, String>, qualificationId: String, iso: String?): Map<String, String>? =
    call("withQualificationExpiry", args(textMap(dates), JsonPrimitive(qualificationId), iso?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().textMap()

/**
 * `mergeQualificationCertificateUrls(existing, uploaded, removedIds)`: [existing] with [uploaded] laid over it, less
 * [removedIds] in any letter case (taken out last). iOS: `CanonicalBusinessEngine.mergeQualificationCertificateUrls`.
 */
suspend fun RulebookEngine.mergeQualificationCertificateUrls(
    existing: Map<String, String>,
    uploaded: Map<String, String> = emptyMap(),
    removedIds: List<String> = emptyList(),
): Map<String, String>? =
    call("mergeQualificationCertificateUrls", args(textMap(existing), textMap(uploaded), JsonArray(removedIds.map(::JsonPrimitive)))).valueOrNull().textMap()

/**
 * `qualificationCertificateStoragePath({ organizationId, operativeId, qualificationId, fileName })` with
 * `storedFileObjectName({ uid, unixMs, extension })` as the file name (RULEBOOK §24: every upload is a new object).
 * iOS: the same two wrappers, in `FirebaseBackend.uploadQualificationCertificate`. Null: no answer, or no path for these.
 */
suspend fun RulebookEngine.newQualificationCertificatePath(
    organizationId: String,
    operativeId: String,
    qualificationId: String,
    uid: String,
    unixMs: Long,
    extension: String,
): String? {
    val name = call(
        "storedFileObjectName",
        args(JsonObject(mapOf("uid" to JsonPrimitive(uid), "unixMs" to JsonPrimitive(unixMs), "extension" to JsonPrimitive(extension)))),
    ).valueOrNull().textOrNull() ?: return null
    return call(
        "qualificationCertificateStoragePath",
        args(JsonObject(mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "operativeId" to JsonPrimitive(operativeId),
            "qualificationId" to JsonPrimitive(qualificationId),
            "fileName" to JsonPrimitive(name),
        ))),
    ).valueOrNull().textOrNull()
}

/**
 * `parseQualificationDocument(id, data)`: one library entry, as `{ id, name, hasEndDate, endDateMs, createdAtMs, … }`;
 * [Answered] null for a document with no name. iOS: `FirebaseBackend.qualifications(fromDocuments:)`.
 */
suspend fun RulebookEngine.parseQualificationDocument(id: String, data: JsonObject): Answered<JsonObject>? =
    when (val answer = call("parseQualificationDocument", args(JsonPrimitive(id), data)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(answer)
        else -> null
    }

/**
 * [parseQualificationDocument] for the whole library, in trips of [READ_EACH_PER_TRIP]: null for a document with no name,
 * or one the reader fails on when it read another ([restWasRead]).
 */
suspend fun RulebookEngine.parseQualificationDocuments(documents: List<StoredDocument>): List<JsonObject?>? {
    val answers = batchInTrips(documents.map { RuleCall("parseQualificationDocument", args(JsonPrimitive(it.id), it.data)) })
    if (!answers.restWasRead("parseQualificationDocument")) return null
    return answers.map { answer ->
        if (answer.threw) return@map null
        when (val row = answer.valueOrNull()) {
            is JsonObject -> row
            JsonNull -> null
            else -> return null
        }
    }
}

/** A row as `parseOperativeDocument` reads it, for the rules that ask which is newer: they read `updatedAt`, the reader says `updatedAtMs`. */
private fun ruleRow(row: JsonObject) = JsonObject(row + ("updatedAt" to (row["updatedAtMs"] ?: JsonNull)))

/**
 * `preferredOperativeRow(a, b)` over [rows] of one person (as `parseOperativeDocument` reads them): the row their
 * qualifications are kept on (RULEBOOK §11: active, then the most qualifications, then the newest). Null for no rows or
 * no answer.
 */
suspend fun RulebookEngine.preferredOperativeRow(rows: List<JsonObject>): JsonObject? {
    var best = rows.firstOrNull() ?: return null
    for (row in rows.drop(1)) {
        val id = (call("preferredOperativeRow", args(ruleRow(best), ruleRow(row))).valueOrNull() as? JsonObject)?.get("id").textOrNull() ?: return null
        if (id != best["id"].textOrNull()) best = row
    }
    return best
}

/**
 * `canManageOrganisationQualifications(user)`: may change the company's qualification library. [user] is the signed-in
 * account's stored users document. iOS: `QualificationsAccessPolicy.canManageOrganisationCatalogue`.
 */
suspend fun RulebookEngine.canManageOrganisationQualifications(user: JsonObject): Boolean? =
    (call("canManageOrganisationQualifications", args(user)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

// MARK: Adding and renaming a library entry (1.169.0, P673; §11 "The qualification library")

/** [canSave]: Save can be pressed. [message]: said instead of saving, another entry has the name. */
data class QualificationNameCheck(val canSave: Boolean, val message: String?)

/**
 * `qualificationNameCheck({ name, library, renamingId })`: [library] is every entry's id and name, [renamingId] the entry being
 * renamed (null: a new one). iOS decides it in Swift (`AddQualificationView`, `EditOrganisationQualificationView`). Null: no answer.
 */
suspend fun RulebookEngine.qualificationNameCheck(name: String, library: List<Pair<String, String>>, renamingId: String?): QualificationNameCheck? {
    val input = JsonObject(mapOf(
        "name" to JsonPrimitive(name),
        "library" to JsonArray(library.map { (id, entry) -> JsonObject(mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive(entry))) }),
        "renamingId" to (renamingId?.let(::JsonPrimitive) ?: JsonNull),
    ))
    val answer = call("qualificationNameCheck", args(input)).valueOrNull() as? JsonObject ?: return null
    val canSave = (answer["canSave"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull() ?: return null
    return QualificationNameCheck(canSave, answer["message"].textOrNull())
}

/** What adding or renaming a library entry stores: a merge write of [set], its [timestampFields] (epoch milliseconds) as Timestamps. */
class QualificationLibraryWrite(val documentId: String, val set: JsonObject, val timestampFields: List<String>)

/**
 * `qualificationLibraryWrite({ documentId, name, stored, nowMs })`: [stored] is the entry as `parseQualificationDocument` reads it
 * (null: a new one), so a rename keeps its code, section and the rest. iOS: `OperativeStore.addQualification` /
 * `updateQualification`. Null: refused (no id, name or moment) or no answer, so nothing is written.
 */
suspend fun RulebookEngine.qualificationLibraryWrite(documentId: String, name: String, stored: JsonObject?, nowMs: Long): QualificationLibraryWrite? {
    val input = JsonObject(mapOf(
        "documentId" to JsonPrimitive(documentId), "name" to JsonPrimitive(name), "stored" to (stored ?: JsonNull), "nowMs" to JsonPrimitive(nowMs),
    ))
    return readLibraryWrite(call("qualificationLibraryWrite", args(input)).valueOrNull())
}

private fun readLibraryWrite(json: JsonElement?): QualificationLibraryWrite? {
    val answer = json as? JsonObject ?: return null
    return QualificationLibraryWrite(
        documentId = answer["documentId"].textOrNull() ?: return null,
        set = answer["set"] as? JsonObject ?: return null,
        timestampFields = (answer["timestampFields"] as? JsonArray)?.map { it.textOrNull() ?: return null } ?: return null,
    )
}

/** The mark left in place of a ready-made entry somebody deleted; [name] is what it was called, null when not kept. */
data class RemovedQualification(val id: String, val name: String?)

/**
 * `parseRemovedQualification(docId, data)` (1.188.0, point 131): the library document as the mark [qualificationLibraryDelete]
 * leaves, an answered null for anything else (an entry, or no document's data). iOS has no wrapper yet. Null: no answer.
 */
suspend fun RulebookEngine.parseRemovedQualification(id: String, data: JsonObject): Answered<RemovedQualification>? =
    when (val answer = call("parseRemovedQualification", args(JsonPrimitive(id), data)).valueOrNull()) {
        JsonNull -> Answered(null)
        is JsonObject -> answer["id"].textOrNull()?.let { Answered(RemovedQualification(it, answer["name"].textOrNull())) }
        else -> null
    }

/**
 * `qualificationLibraryDelete({ documentId, name, nowMs })` (1.188.0, point 131): what deleting a library entry writes. A
 * ready-made one is replaced, the whole document, by a mark, so [starterQualificationWrites] does not make it again; an
 * answered null: any other entry, deleted as before. [name] is the entry's name as stored. iOS has no wrapper yet. Null: no
 * answer, so nothing is written.
 */
suspend fun RulebookEngine.qualificationLibraryDelete(documentId: String, name: String?, nowMs: Long): Answered<QualificationLibraryWrite>? {
    val input = JsonObject(mapOf(
        "documentId" to JsonPrimitive(documentId), "name" to (name?.let(::JsonPrimitive) ?: JsonNull), "nowMs" to JsonPrimitive(nowMs),
    ))
    val answer = call("qualificationLibraryDelete", args(input)).valueOrNull() as? JsonObject ?: return null
    return when (val write = answer["write"]) {
        JsonNull -> Answered(null)
        is JsonObject -> readLibraryWrite(JsonObject(write + ("documentId" to (answer["documentId"] ?: return null))))?.let { Answered(it) }
        else -> null
    }
}

/**
 * `starterQualificationWrites({ existingDocumentIds, nowMs })` (1.178.0, P751): a new entry for each row of
 * `STARTER_QUALIFICATION_LIBRARY` the company does not have, the row's code as its id. [existingDocumentIds] is every document
 * of the library, marks included, so one the company renamed is left alone and one it deleted stays deleted
 * ([qualificationLibraryDelete]). Empty: nothing is missing. Null: no answer, or a row that cannot be
 * read, so nothing is written. iOS: `FirebaseBackend.seedStarterQualificationLibraryIfEmpty` (`missingStarterQualificationCodes`).
 */
suspend fun RulebookEngine.starterQualificationWrites(existingDocumentIds: Set<String>, nowMs: Long): List<QualificationLibraryWrite>? {
    val input = JsonObject(mapOf("existingDocumentIds" to JsonArray(existingDocumentIds.map(::JsonPrimitive)), "nowMs" to JsonPrimitive(nowMs)))
    val rows = call("starterQualificationWrites", args(input)).valueOrNull() as? JsonArray ?: return null
    return rows.map { readLibraryWrite(it) ?: return null }
}

// MARK: The `operatives` row a person's qualifications are kept on (1.169.0, P674; §11 "A person's qualifications row")

/**
 * `qualificationRowPlan`'s answer. [rowId]: the row to use ([EXISTING]) or to make with the first save ([CREATE]). [message]
 * with [CREATE] (1.188.0, point 139) is said in place of the page: the viewer has no row and may not make one.
 */
data class QualificationRowPlan(val decision: String, val rowId: String?, val viewerMayCreate: Boolean, val message: String?) {
    companion object {
        const val EXISTING = "existing"
        const val CREATE = "create"

        /** The Operatives list has not loaded, so their row could not be seen: [message]. */
        const val WAIT = "wait"

        /** Somebody with no email and no row, or the entry on their email is a colleague's: [message]. */
        const val NONE = "none"
    }
}

/**
 * `qualificationRowPlan({ person, viewerLevel, operatives, users, emailClaims, listLoaded })`: [person] is `{ id, email, formerUserIds }`,
 * [viewerLevel] the viewer's `permissionLevelOf`, [operatives] the rows as `parseOperativeDocument` reads them, [users] every
 * users document of the company as stored with its `id`, never folded by email (1.184.0, #658): with them it also finds the
 * row stored under an old login, linked to them or on another email of theirs, and never opens a colleague's
 * (`QUALIFICATION_ROW_OF_COLLEAGUE_MESSAGE`). [emailClaims] (1.199.0): as [operativeRowsForPerson] takes them; with them the
 * row of somebody of another company is found on the email this company gave them. Null: no answer. iOS: not yet (`OperativeProfileLinkPolicy.existingRow` and
 * `decide`, in Swift).
 */
suspend fun RulebookEngine.qualificationRowPlan(
    person: JsonObject,
    viewerLevel: String,
    operatives: List<JsonObject>,
    users: List<JsonObject>,
    listLoaded: Boolean,
    emailClaims: Map<String, String>? = null,
): QualificationRowPlan? {
    val input = JsonObject(mapOf(
        "person" to person, "viewerLevel" to JsonPrimitive(viewerLevel), "operatives" to JsonArray(operatives.map(::ruleRow)),
        "users" to JsonArray(users), "emailClaims" to claimsObject(emailClaims), "listLoaded" to JsonPrimitive(listLoaded),
    ))
    val answer = call("qualificationRowPlan", args(input)).valueOrNull() as? JsonObject ?: return null
    val plan = QualificationRowPlan(
        decision = answer["decision"].textOrNull() ?: return null,
        rowId = answer["rowId"].textOrNull(),
        viewerMayCreate = (answer["viewerMayCreate"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull() ?: return null,
        message = answer["message"].textOrNull(),
    )
    return when (plan.decision) {
        QualificationRowPlan.EXISTING, QualificationRowPlan.CREATE -> plan.takeIf { !it.rowId.isNullOrEmpty() }
        QualificationRowPlan.WAIT, QualificationRowPlan.NONE -> plan.takeIf { it.message != null }
        else -> null
    }
}

/**
 * `operativeRowDuplicateOf({ ...context, draft: { id, email }, companyEmailClaims })` (§11): the row that already is the person a new row [id]
 * with [email] would be for; an answered null when there is none. [context] is `bookingPersonIdForWrite`'s, its `users` every
 * account of the company as stored: their `formerUserIds` are read there (1.184.0). [companyEmailClaims] (1.199.0): what
 * [qualificationRowPlan] takes as `emailClaims`; an `emailClaims` of the [context] would be something else, the accounts' own
 * emails. Null: no answer, so no row is made.
 */
suspend fun RulebookEngine.operativeRowDuplicateOf(context: JsonObject, id: String, email: String, companyEmailClaims: Map<String, String>? = null): Answered<String>? {
    val draft = JsonObject(mapOf("id" to JsonPrimitive(id), "email" to JsonPrimitive(email)))
    val claims = companyEmailClaims?.let { mapOf("companyEmailClaims" to claimsObject(it)) }.orEmpty()
    return when (val answer = call("operativeRowDuplicateOf", args(JsonObject(context + claims + ("draft" to draft)))).valueOrNull()) {
        JsonNull -> Answered(null)
        is JsonObject -> answer["existingRowId"].textOrNull()?.let { Answered(it) }
        else -> null
    }
}

/**
 * `qualificationRowCreateDocument({ person, organizationId, currencyCode, privatePay, nowMs })`: the new row, with no
 * qualifications yet. [person] is the person as `parseUserDocument` reads them. Its pay is the rulebook's
 * `operativeRowRateFields`, left out while [withoutPay] (the rulebook's `privatePay`: pay is private, or whoever makes the
 * row may not change this person's pay). A [person] with no pay is not the same: their row has a rate of 0, which the
 * security rules take as pay. With `homeOrganizationId` on [person], the company their
 * account names as it is stored, the row of somebody of another company takes neither their pay nor their status there
 * (1.179.0, P796). Null: no answer.
 */
suspend fun RulebookEngine.qualificationRowCreateDocument(person: JsonObject, organizationId: String, currencyCode: String, withoutPay: Boolean, nowMs: Long): CreateDocumentAnswer? {
    val input = JsonObject(mapOf(
        "person" to JsonObject(person.filterKeys { it in QUALIFICATION_ROW_PERSON_KEYS }),
        "organizationId" to JsonPrimitive(organizationId), "currencyCode" to JsonPrimitive(currencyCode),
        "privatePay" to JsonPrimitive(withoutPay), "nowMs" to JsonPrimitive(nowMs),
    ))
    return readCreateDocumentAnswer(CreateDocumentBuilder.QUALIFICATION_ROW, call(CreateDocumentBuilder.QUALIFICATION_ROW, args(input)).valueOrNull())
}

/** `QualificationRowPerson`'s fields. */
private val QUALIFICATION_ROW_PERSON_KEYS = setOf(
    "id", "email", "firstName", "surname", "mobileNumber", "payBasis", "dayRate", "hourlyRate", "isActive", "tradeTypePreset", "tradeTypeCustom", "createdAtMs",
    "homeOrganizationId",
)

// MARK: "Qualification reminders" above a person's own tasks (1.179.0, P791; §34, phones only)

/** One of `ownQualificationReminders`: "Qualification expiry: CSCS card" and the line under it. */
data class OwnQualificationReminder(val id: String, val title: String, val text: String)

/** `OWN_QUALIFICATION_REMINDERS_HEADING`. */
suspend fun RulebookEngine.ownQualificationRemindersHeading(): String? = constant("OWN_QUALIFICATION_REMINDERS_HEADING").valueOrNull().textOrNull()

/**
 * `ownQualificationReminders({ operatives, referenceIso, timeZone })`: the person's own qualifications that have run out or do
 * within a month, the earliest day first. [operatives] holds only their own rows (`bookingIdsForAccount`), as
 * `qualificationExpiryRows` takes them; [referenceIso] is now. iOS: `TasksDetailView.qualificationExpiryBannerItems` (the
 * words still in Swift). Null: no answer.
 */
suspend fun RulebookEngine.ownQualificationReminders(operatives: List<JsonObject>, referenceIso: String, timeZone: String): List<OwnQualificationReminder>? {
    val input = JsonObject(mapOf("operatives" to JsonArray(operatives), "referenceIso" to JsonPrimitive(referenceIso), "timeZone" to JsonPrimitive(timeZone)))
    return call("ownQualificationReminders", args(input)).valueOrNull().objects()?.map { row ->
        OwnQualificationReminder(
            id = row["id"].textOrNull() ?: return null,
            title = row["title"].textOrNull() ?: return null,
            text = row["text"].textOrNull() ?: return null,
        )
    }
}
