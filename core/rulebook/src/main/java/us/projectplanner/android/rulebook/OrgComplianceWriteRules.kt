package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

// The organisation's insurance & accreditations: the form check, the file's path and name, the section writes and the
// zip (RULEBOOK §31, web `lib/canonical/orgCompliance.ts`). iOS: `Rulebook+OrgCompliance.swift`
// (`CanonicalBusinessEngine.orgCompliance…`), used by `FirebaseBackend+OrgCompliance.swift`. The read-only wrappers are
// in `ComplianceRules.kt` and `HomeCardsRules.kt`. Kotlin only passes inputs and returns answers; a null return means
// the engine had no answer and the screen says "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

/**
 * A document's details as typed (iOS `OrgComplianceDetailsInput.json`): the rulebook checks and cleans them. [coverAmount]
 * is the text typed ("10,000,000" or ""); [expiresOn] a `YYYY-MM-DD` day in the organisation's zone, or null for none.
 */
data class OrgComplianceDetails(
    val docType: String,
    val title: String,
    val issuer: String,
    val reference: String,
    val coverAmount: String,
    val expiresOn: String?,
) {
    fun json(): JsonObject = JsonObject(
        mapOf(
            "docType" to JsonPrimitive(docType),
            "title" to JsonPrimitive(title),
            "issuer" to JsonPrimitive(issuer),
            "reference" to JsonPrimitive(reference),
            "coverAmount" to JsonPrimitive(coverAmount),
            "expiresOn" to (expiresOn?.let(::JsonPrimitive) ?: JsonNull),
        ),
    )
}

/**
 * An uploaded file to link (iOS `OrgComplianceFileInput`): its Storage [path], the stored [fileName]
 * (`orgComplianceFileName`), the checked [contentType], its size and when and by whom it was uploaded ([uploadedAtMs] is
 * a moment in Unix milliseconds, as iOS passes it).
 */
data class OrgComplianceFile(
    val path: String,
    val fileName: String,
    val contentType: String,
    val sizeBytes: Long,
    val uploadedAtMs: Long,
    val uploadedBy: String,
) {
    fun json(): JsonObject = JsonObject(
        mapOf(
            "path" to JsonPrimitive(path),
            "fileName" to JsonPrimitive(fileName),
            "contentType" to JsonPrimitive(contentType),
            "sizeBytes" to JsonPrimitive(sizeBytes),
            "uploadedAtMs" to JsonPrimitive(uploadedAtMs),
            "uploadedBy" to JsonPrimitive(uploadedBy),
        ),
    )
}

/**
 * One section write, as iOS `RulebookOrgComplianceWritePlan`: [payload] is `orgComplianceMergePayload(set)` (the
 * `{ documents: { section: list } }` merge-set, never built in Kotlin), null when nothing is written. [outcome] is the
 * builder's (`added`, `alreadyLinked`, `refused`, `invalid`, `changed`, `unchanged`, `missing`, `replaced`; a remove's
 * builder gives none, see [orgComplianceRemoveWriteFields]); [error] its message; [oldPath] the file a replace or remove
 * leaves behind (`replacedPath` / `removedPath`).
 */
data class OrgComplianceWritePlan(
    val payload: JsonObject?,
    val outcome: String?,
    val error: String?,
    val oldPath: String?,
)

/** The builder's answer, its `set` turned into the merge payload by `orgComplianceMergePayload`. Null: no answer. */
private suspend fun RulebookEngine.plan(row: JsonElement?, oldPathKey: String?): OrgComplianceWritePlan? {
    val answer = row as? JsonObject ?: return null
    val set = answer["set"]
    val payload = when (set) {
        null, is JsonNull -> null
        is JsonObject -> answer("orgComplianceMergePayload", set) as? JsonObject ?: return null
        else -> return null
    }
    return OrgComplianceWritePlan(
        payload = payload,
        outcome = answer["outcome"].textOrNull(),
        error = answer["error"].textOrNull(),
        oldPath = oldPathKey?.let { answer[it].textOrNull() },
    )
}

/**
 * `orgComplianceDetailsError(section, details, todayKey)`: the first problem with the form ("Enter a name."), or
 * `Answered(null)` when it may be saved. iOS: `CanonicalBusinessEngine.orgComplianceDetailsError`.
 */
suspend fun RulebookEngine.orgComplianceDetailsError(section: String, details: OrgComplianceDetails, todayKey: String): Answered<String>? =
    when (val answer = answer("orgComplianceDetailsError", JsonPrimitive(section), details.json(), JsonPrimitive(todayKey))) {
        null -> null
        is JsonNull -> Answered(null)
        else -> answer.textOrNull()?.let { Answered(it) }
    }

/**
 * `orgComplianceDocTypeLabel(section, docType)`: the type's label, else the stored key. For a stored type the section does
 * not list (iOS shows the stored key in its picker). iOS: not wrapped (the picker shows `entry.docType`).
 */
suspend fun RulebookEngine.orgComplianceDocTypeLabel(section: String, docType: String): String? =
    answer("orgComplianceDocTypeLabel", JsonPrimitive(section), JsonPrimitive(docType)).textOrNull()

/**
 * `orgComplianceStoragePath({ organizationId, uid, unixMs, extension })`: a new upload's object path, `Answered(null)`
 * when a part cannot be a path. iOS: `CanonicalBusinessEngine.orgComplianceStoragePath`.
 */
suspend fun RulebookEngine.orgComplianceStoragePath(organizationId: String, uid: String, unixMs: Long, extension: String): Answered<String>? {
    val input = JsonObject(
        mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "uid" to JsonPrimitive(uid),
            "unixMs" to JsonPrimitive(unixMs),
            "extension" to JsonPrimitive(extension),
        ),
    )
    return when (val answer = answer("orgComplianceStoragePath", input)) {
        null -> null
        is JsonNull -> Answered(null)
        else -> answer.textOrNull()?.let { Answered(it) }
    }
}

/** `orgComplianceFileName(pickedName, storedPath)`: the name stored on the entry. iOS: `CanonicalBusinessEngine.orgComplianceFileName`. */
suspend fun RulebookEngine.orgComplianceFileName(pickedName: String, storedPath: String): String? =
    answer("orgComplianceFileName", JsonPrimitive(pickedName), JsonPrimitive(storedPath)).textOrNull()

/**
 * `orgCompliancePathLinked(stored, path)`: does a stored entry name this file? Null when the engine had no answer (the
 * caller then keeps the file). iOS: `CanonicalBusinessEngine.orgCompliancePathLinked`.
 */
suspend fun RulebookEngine.orgCompliancePathLinked(stored: JsonObject?, path: String): Boolean? =
    (answer("orgCompliancePathLinked", stored ?: JsonNull, JsonPrimitive(path)) as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull

/** `orgComplianceAddWriteFields(stored, { section, organizationId, todayKey, details, file })`. iOS: same name. */
suspend fun RulebookEngine.orgComplianceAddWriteFields(
    stored: JsonObject?,
    section: String,
    organizationId: String,
    todayKey: String,
    details: OrgComplianceDetails,
    file: OrgComplianceFile,
): OrgComplianceWritePlan? {
    val input = JsonObject(
        mapOf(
            "section" to JsonPrimitive(section),
            "organizationId" to JsonPrimitive(organizationId),
            "todayKey" to JsonPrimitive(todayKey),
            "details" to details.json(),
            "file" to file.json(),
        ),
    )
    return plan(answer("orgComplianceAddWriteFields", stored ?: JsonNull, input), oldPathKey = null)
}

/**
 * `orgComplianceUpdateWriteFields(stored, { section, organizationId, entryId, todayKey, details, opened, updatedAtMs, updatedBy })`.
 * [opened] (1.198.0): the document as the form opened it, so only what was changed in the form is stored and what another
 * admin changed meanwhile stays. iOS: same name ([updatedAtMs] the phone's clock in Unix milliseconds, as iOS passes it).
 */
suspend fun RulebookEngine.orgComplianceUpdateWriteFields(
    stored: JsonObject?,
    section: String,
    organizationId: String,
    entryId: String,
    todayKey: String,
    details: OrgComplianceDetails,
    opened: OrgComplianceDetails,
    updatedAtMs: Long,
    updatedBy: String,
): OrgComplianceWritePlan? {
    val input = JsonObject(
        mapOf(
            "section" to JsonPrimitive(section),
            "organizationId" to JsonPrimitive(organizationId),
            "entryId" to JsonPrimitive(entryId),
            "todayKey" to JsonPrimitive(todayKey),
            "details" to details.json(),
            "opened" to opened.json(),
            "updatedAtMs" to JsonPrimitive(updatedAtMs),
            "updatedBy" to JsonPrimitive(updatedBy),
        ),
    )
    return plan(answer("orgComplianceUpdateWriteFields", stored ?: JsonNull, input), oldPathKey = null)
}

/**
 * `orgComplianceReplaceWriteFields(stored, { section, organizationId, entryId, todayKey, details, opened, file })`, with
 * [opened] as in [orgComplianceUpdateWriteFields]; [OrgComplianceWritePlan.oldPath] is `replacedPath`. iOS: same name.
 */
suspend fun RulebookEngine.orgComplianceReplaceWriteFields(
    stored: JsonObject?,
    section: String,
    organizationId: String,
    entryId: String,
    todayKey: String,
    details: OrgComplianceDetails,
    opened: OrgComplianceDetails,
    file: OrgComplianceFile,
): OrgComplianceWritePlan? {
    val input = JsonObject(
        mapOf(
            "section" to JsonPrimitive(section),
            "organizationId" to JsonPrimitive(organizationId),
            "entryId" to JsonPrimitive(entryId),
            "todayKey" to JsonPrimitive(todayKey),
            "details" to details.json(),
            "opened" to opened.json(),
            "file" to file.json(),
        ),
    )
    return plan(answer("orgComplianceReplaceWriteFields", stored ?: JsonNull, input), oldPathKey = "replacedPath")
}

/**
 * `orgComplianceRemoveWriteFields(stored, { section, organizationId, entryId })`: `{ set, removedPath }` (no outcome; a
 * null payload means the document is already gone). [OrgComplianceWritePlan.oldPath] is `removedPath`. iOS: same name.
 */
suspend fun RulebookEngine.orgComplianceRemoveWriteFields(
    stored: JsonObject?,
    section: String,
    organizationId: String,
    entryId: String,
): OrgComplianceWritePlan? {
    val input = JsonObject(
        mapOf(
            "section" to JsonPrimitive(section),
            "organizationId" to JsonPrimitive(organizationId),
            "entryId" to JsonPrimitive(entryId),
        ),
    )
    return plan(answer("orgComplianceRemoveWriteFields", stored ?: JsonNull, input), oldPathKey = "removedPath")
}

/**
 * `orgComplianceZipEntryNames(entries)`: one safe, unique name per entry (`{ fileName, title }`), in the order given.
 * Null without an answer or when the count differs (as iOS). iOS: `CanonicalBusinessEngine.orgComplianceZipEntryNames`.
 */
suspend fun RulebookEngine.orgComplianceZipEntryNames(entries: List<Pair<String, String>>): List<String>? {
    val rows = JsonArray(entries.map { (fileName, title) -> JsonObject(mapOf("fileName" to JsonPrimitive(fileName), "title" to JsonPrimitive(title))) })
    val names = (answer("orgComplianceZipEntryNames", rows) as? JsonArray)?.map { it.textOrNull() ?: return null } ?: return null
    return names.takeIf { it.size == entries.size }
}

/**
 * The zip's fixed rules in one trip: `orgComplianceZipFileName(todayKey)`, `ORG_COMPLIANCE_ZIP_MAX_DOCUMENTS`,
 * `ORG_COMPLIANCE_ZIP_MAX_BYTES` and `ORG_COMPLIANCE_ZIP_TOO_LARGE_MESSAGE`. iOS: `orgComplianceZipFileName`,
 * `orgComplianceZipMaxDocuments`, `orgComplianceZipMaxBytes`, `orgComplianceZipTooLargeMessage`. Null when any is missing.
 */
suspend fun RulebookEngine.orgComplianceZipRules(todayKey: String): OrgComplianceZipRules? {
    val answers = batch(
        listOf(
            RuleCall("orgComplianceZipFileName", args(JsonPrimitive(todayKey))),
            RuleCall("ORG_COMPLIANCE_ZIP_MAX_DOCUMENTS", JsonArray(emptyList()), constant = true),
            RuleCall("ORG_COMPLIANCE_ZIP_MAX_BYTES", JsonArray(emptyList()), constant = true),
            RuleCall("ORG_COMPLIANCE_ZIP_TOO_LARGE_MESSAGE", JsonArray(emptyList()), constant = true),
        ),
    ).map { it.valueOrNull() ?: return null }
    return OrgComplianceZipRules(
        fileName = answers[0].textOrNull() ?: return null,
        maxDocuments = (answers[1] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.toInt() ?: return null,
        maxBytes = (answers[2] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null,
        tooLargeMessage = answers[3].textOrNull() ?: return null,
    )
}

/** The rulebook's zip limits and name ([orgComplianceZipRules]). */
data class OrgComplianceZipRules(val fileName: String, val maxDocuments: Int, val maxBytes: Long, val tooLargeMessage: String)

/**
 * The picked expiry day as the page words a date ("31 Mar 2027"): `subcontractorDocumentExpiryDateText(dayKey)`, the
 * same words `orgComplianceExpiryStatus` puts in its labels. iOS shows its own date picker's text (not wrapped there).
 */
suspend fun RulebookEngine.orgComplianceExpiryDayText(dayKey: String): String? =
    answer("subcontractorDocumentExpiryDateText", JsonPrimitive(dayKey)).textOrNull()
