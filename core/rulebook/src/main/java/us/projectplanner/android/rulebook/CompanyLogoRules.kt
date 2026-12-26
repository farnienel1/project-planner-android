package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// The company logo on Company details (parity A71; RULEBOOK §24 "The company logo", 1.141.0 / 1.142.0, Android P111 b).
// Where the logo is stored and what is written on `organizations/{orgId}` when it changes are the rulebook's; what may
// be uploaded is `uploadAllowed('company_logo')` (a photo or a PDF, 5 MB). iOS has no wrappers for these: it builds the
// same path and fields in Swift (`FirebaseBackend.uploadOrganizationLogoFile` / `uploadOrganizationLogo`,
// `updateOrganizationCompanyLogoURL`), which `lib/canonical/companyLogo.ts` says is the same answer. A null return means
// the engine had no answer: nothing is uploaded or written.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** The Storage upload kind of a company logo (`UPLOAD_ALLOWED_TYPES`: photos or PDF, 5 MB). */
const val COMPANY_LOGO_UPLOAD_KIND = "company_logo"

/**
 * `companyLogoStoragePath({ organizationId, uid, fileName, nowMs })` → `organizations/{orgId}/branding/company_logo/
 * {uid}_{nowMs}.{ext}`: a new object for every upload, so the logo it replaces stays in Storage. Only [fileName]'s
 * extension is used. `""` (no organisation, an id of "." / ".." or with a slash, a uid or time that cannot name an
 * object) is returned as null here, like no answer: nothing is uploaded either way. iOS: Swift
 * `"organizations/\(organizationId)/branding/company_logo/\(prepared.objectName)"`.
 */
suspend fun RulebookEngine.companyLogoStoragePath(organizationId: String, uid: String, fileName: String, nowMs: Long): String? {
    val input = JsonObject(
        mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "uid" to JsonPrimitive(uid),
            "fileName" to JsonPrimitive(fileName),
            "nowMs" to JsonPrimitive(nowMs),
        ),
    )
    return call("companyLogoStoragePath", args(input)).valueOrNull().asText()?.takeIf { it.isNotBlank() }
}

/**
 * What `companyLogoWriteFields(url)` says to write on `organizations/{orgId}`: [set] (`companyLogoURL`, trimmed),
 * [remove] (a blank URL removes `companyLogoURL`), [serverTimeFields] (`updatedAt`) and whether the write metadata goes
 * with it ([withWriteMetadata], true).
 */
data class CompanyLogoWrite(
    val set: JsonObject,
    val remove: List<String>,
    val serverTimeFields: List<String>,
    val withWriteMetadata: Boolean,
)

/**
 * `companyLogoWriteFields(url)` (RULEBOOK §24): the partial update of `organizations/{orgId}` for the logo alone, after
 * an upload or for Remove logo (a blank [url]). iOS: Swift `FirebaseBackend.updateOrganizationCompanyLogoURL` (the same
 * fields). Null: no answer.
 */
suspend fun RulebookEngine.companyLogoWriteFields(url: String): CompanyLogoWrite? {
    val answer = call("companyLogoWriteFields", args(JsonPrimitive(url))).valueOrNull() as? JsonObject ?: return null
    val set = answer["set"] as? JsonObject ?: return null
    val remove = (answer["remove"] as? JsonArray)?.map { it.asText() ?: return null } ?: return null
    val serverTime = (answer["serverTimeFields"] as? JsonArray)?.map { it.asText() ?: return null } ?: return null
    val metadata = (answer["withWriteMetadata"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    return CompanyLogoWrite(set, remove, serverTime, metadata)
}

/**
 * `uploadAllowedHint(kind)` (RULEBOOK §24): the picker hint for an upload kind, e.g. "Photo (JPEG, PNG, HEIC or WebP)
 * or PDF · up to 5 MB" for `company_logo`; `""` for a kind it does not know, returned as null. iOS: none (Company
 * details' footer is Swift text, "Image or PDF, up to 5 MB."; Android's is [CompanyLogoCopy.footer]).
 */
suspend fun RulebookEngine.uploadAllowedHint(kind: String): String? =
    call("uploadAllowedHint", args(JsonPrimitive(kind)), memo = true).valueOrNull().asText()?.takeIf { it.isNotBlank() }

/**
 * `COMPANY_LOGO_COPY` (1.196.0, Android P530 a): the words of the logo card. [clearSelection] stands in place of [remove] while a
 * picked file is not saved yet; [unreadable]: a picked file that cannot be opened; [previewFailed]: one that was opened but
 * cannot be drawn; [saveFailed]: the upload or the save failed without a sentence of its own. A refused file has
 * `uploadAllowed`'s own sentence.
 */
data class CompanyLogoCopy(
    val title: String, val upload: String, val clearSelection: String, val remove: String, val footer: String,
    val unreadable: String, val previewFailed: String, val saveFailed: String,
)

/** `COMPANY_LOGO_COPY`. iOS: `CompanyDetailsEditView` in Swift, with words of its own. Null: no answer. */
suspend fun RulebookEngine.companyLogoCopy(): CompanyLogoCopy? {
    val copy = constant("COMPANY_LOGO_COPY").valueOrNull() as? JsonObject ?: return null
    fun word(name: String) = copy[name].asText()
    return CompanyLogoCopy(
        title = word("title") ?: return null, upload = word("upload") ?: return null, clearSelection = word("clearSelection") ?: return null,
        remove = word("remove") ?: return null, footer = word("footer") ?: return null, unreadable = word("unreadable") ?: return null,
        previewFailed = word("previewFailed") ?: return null, saveFailed = word("saveFailed") ?: return null,
    )
}

/** `companyLogoBox`'s answer: [kind] is "empty", "picture", "pdf" or "failed"; [text] is empty when there are no words. */
data class CompanyLogoBox(val kind: String, val text: String) {
    companion object {
        const val PICTURE = "picture"
        const val PDF = "pdf"
        const val FAILED = "failed"
    }
}

/**
 * `companyLogoBox({ url, loadFailed })` (1.196.0): what the logo box shows for the stored `companyLogoURL`, and once the app
 * could not load it. iOS: `CompanyLogoPreviewKind` and `CompanyLogoPreviewLabel` in Swift. Null: no answer.
 */
suspend fun RulebookEngine.companyLogoBox(url: String?, loadFailed: Boolean): CompanyLogoBox? {
    val input = JsonObject(mapOf("url" to (url?.let(::JsonPrimitive) ?: JsonNull), "loadFailed" to JsonPrimitive(loadFailed)))
    val answer = call("companyLogoBox", args(input)).valueOrNull() as? JsonObject ?: return null
    return CompanyLogoBox(answer["kind"].asText() ?: return null, answer["text"].asText() ?: return null)
}
