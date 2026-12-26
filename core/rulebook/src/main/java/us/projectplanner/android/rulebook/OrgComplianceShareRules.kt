package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

// Share links of the organisation's insurance & accreditations (RULEBOOK §31, P110): which documents may go in, what the
// website's server is asked, what its answer means and the words of a link (web `lib/canonical/orgCompliance.ts` and
// `orgComplianceShareLinks.ts`). iOS: `Rulebook+OrgCompliance.swift` (`orgComplianceShareSelection`) and
// `OrgComplianceShareClient.swift`, whose requests and answers are still its own code. Kotlin only passes inputs and
// returns answers; a null return means the engine had no answer: "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

/** The three requests, by their name in `ORG_COMPLIANCE_SHARE_ROUTES`. */
enum class ComplianceShareRoute(val key: String) { CREATE("create"), LIST("list"), REVOKE("revoke") }

/** `orgComplianceShareSelection`: the documents a link may share ("section:id" each), or why there is no link to make. */
data class ComplianceShareSelection(val refs: List<String>, val error: String?)

/**
 * `orgComplianceShareSelection(documents, refs)`: documents that are gone are left out; none left, or over
 * `ORG_COMPLIANCE_SHARE_MAX_DOCUMENTS`, is [ComplianceShareSelection.error]. [documents] is `parseOrgComplianceDocuments`'
 * answer. The names are `orgComplianceDocumentRefKey`'s. iOS: `CanonicalBusinessEngine.orgComplianceShareSelection`.
 */
suspend fun RulebookEngine.orgComplianceShareSelection(documents: JsonObject, refs: List<String>): ComplianceShareSelection? {
    val row = answer("orgComplianceShareSelection", documents, JsonArray(refs.map { JsonPrimitive(it) })) as? JsonObject ?: return null
    row["error"].textOrNull()?.let { return ComplianceShareSelection(emptyList(), it) }
    val picked = row["refs"] as? JsonArray ?: return null
    val names = batchInTrips(picked.map { RuleCall("orgComplianceDocumentRefKey", args(it)) }).map { it.valueOrNull().textOrNull() ?: return null }
    return ComplianceShareSelection(names, error = null)
}

/** `orgComplianceShareRequest`: [path] is from its first "/" on, on the website's own host; [body] null for a read. */
data class ComplianceShareRequest(val method: String, val path: String, val body: JsonObject?)

/**
 * `orgComplianceShareRequest({ route, organizationId, documents | id })`. [documents] is read for a new link only, [id]
 * (a listed link's own) for turning one off only.
 */
suspend fun RulebookEngine.orgComplianceShareRequest(
    route: ComplianceShareRoute,
    organizationId: String,
    documents: List<String> = emptyList(),
    id: String? = null,
): ComplianceShareRequest? {
    val input = buildMap<String, JsonElement> {
        put("route", JsonPrimitive(route.key))
        put("organizationId", JsonPrimitive(organizationId))
        when (route) {
            ComplianceShareRoute.CREATE -> put("documents", JsonArray(documents.map { JsonPrimitive(it) }))
            ComplianceShareRoute.REVOKE -> put("id", JsonPrimitive(id))
            ComplianceShareRoute.LIST -> Unit
        }
    }
    val row = answer("orgComplianceShareRequest", JsonObject(input)) as? JsonObject ?: return null
    return ComplianceShareRequest(
        method = row["method"].textOrNull() ?: return null,
        path = row["path"].textOrNull() ?: return null,
        body = row["body"] as? JsonObject,
    )
}

/** A link just made. Whoever has [url] can open the documents, so it is never written out: not in a log, a file or a crash report. */
data class ComplianceShareLink(val id: String, val url: String) {
    override fun toString(): String = "ComplianceShareLink(url withheld)"
}

/** What an answer of the website's means (`orgComplianceShareOutcome`). */
data class ComplianceShareOutcome(
    /** `ok`, `signIn`, `notAllowed`, `refused`, `tooMany` or `tryAgain`. */
    val kind: String,
    /** What to show; null when it went through. */
    val message: String?,
    /** `create`: the new link, its address given this once. */
    val link: ComplianceShareLink?,
    /** `list`: every link as the server gave it. */
    val links: List<JsonObject>?,
)

/** `orgComplianceShareOutcome(route, status, body)`: [status] 0 and [body] null when there was no answer. */
suspend fun RulebookEngine.orgComplianceShareOutcome(route: ComplianceShareRoute, status: Int, body: JsonElement?): ComplianceShareOutcome? {
    val row = answer("orgComplianceShareOutcome", JsonPrimitive(route.key), JsonPrimitive(status), body ?: JsonNull) as? JsonObject ?: return null
    val link = row["link"] as? JsonObject
    return ComplianceShareOutcome(
        kind = row["kind"].textOrNull() ?: return null,
        message = row["message"].textOrNull(),
        link = link?.let { ComplianceShareLink(it["id"].textOrNull().orEmpty(), it["url"].textOrNull() ?: return null) },
        links = (row["links"] as? JsonArray)?.map { it as? JsonObject ?: return null },
    )
}

/** A listed link's line: "3 documents", "Expires 18 Dec 2026, 14:05 · Opened 2 times", and why it stopped (null while it works). */
data class ComplianceShareLinkLine(val title: String, val detail: String, val warning: String?)

/**
 * `orgComplianceShareLinkRowText(link, timeZone)` for each of [links], in their order, in the organisation's [timeZone]: its
 * three parts, for a row of more than one line. iOS: `linkDetail` in `InsuranceAccreditationsView.swift` (Swift).
 */
suspend fun RulebookEngine.orgComplianceShareLinkRowTexts(links: List<JsonObject>, timeZone: String): List<ComplianceShareLinkLine>? =
    batchInTrips(links.map { RuleCall("orgComplianceShareLinkRowText", args(it, JsonPrimitive(timeZone))) }).map { answer ->
        val row = answer.valueOrNull() as? JsonObject ?: return null
        ComplianceShareLinkLine(row["title"].textOrNull() ?: return null, row["detail"].textOrNull() ?: return null, row["warning"].textOrNull())
    }

/** The words of the card shown after a link is made. */
data class ComplianceShareCard(val heading: String, val copy: String, val share: String)

/** `ORG_COMPLIANCE_SHARE_CREATED_CARD`. iOS: written out in `InsuranceAccreditationsView.swift`. */
suspend fun RulebookEngine.orgComplianceShareCreatedCard(): ComplianceShareCard? {
    val card = constant("ORG_COMPLIANCE_SHARE_CREATED_CARD").valueOrNull() as? JsonObject ?: return null
    return ComplianceShareCard(card["heading"].textOrNull() ?: return null, card["copy"].textOrNull() ?: return null, card["share"].textOrNull() ?: return null)
}

/** `ORG_COMPLIANCE_SHARE_LINK_DAYS`: how long a link works. */
suspend fun RulebookEngine.orgComplianceShareLinkDays(): Int? =
    (constant("ORG_COMPLIANCE_SHARE_LINK_DAYS").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

/** `orgComplianceShareLinksHeading(active)` (1.187.0, #159): "Active share links · 2". iOS: `CanonicalBusinessEngine.orgComplianceShareLinksHeading`. */
suspend fun RulebookEngine.orgComplianceShareLinksHeading(active: Int): String? =
    answer("orgComplianceShareLinksHeading", JsonPrimitive(active)).textOrNull()
