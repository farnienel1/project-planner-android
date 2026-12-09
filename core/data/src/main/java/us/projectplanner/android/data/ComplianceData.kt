package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canManageOrganizationCompliance
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.orgComplianceCounts
import us.projectplanner.android.rulebook.orgComplianceCoverTexts
import us.projectplanner.android.rulebook.orgComplianceDocumentPath
import us.projectplanner.android.rulebook.orgComplianceExpiryStatuses
import us.projectplanner.android.rulebook.orgComplianceHubSubtitle
import us.projectplanner.android.rulebook.orgComplianceSortedEntries
import us.projectplanner.android.rulebook.orgComplianceTexts
import us.projectplanner.android.rulebook.orgComplianceTodayKey
import us.projectplanner.android.rulebook.parseOrgComplianceDocuments
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.withOrganizationSuperAdmin

/** One stored document as `parseOrgComplianceDocuments` read it, with its rulebook status. */
data class ComplianceEntryView(
    val id: String,
    val section: String,
    val title: String,
    val issuer: String,
    val reference: String,
    /** `orgComplianceCoverText(coverAmount, currency)`; null when no cover is stored. */
    val cover: String?,
    /** `orgComplianceExpiryStatus(expiresOn, today).label`: "Valid to 31 Mar 2027", "Expired 3 Oct 2026"… */
    val statusLabel: String,
    /** `orgComplianceExpiryStatus(…).tone`: `green`, `amber`, `red` or `grey`. */
    val tone: String,
    /** The stored content type is `application/pdf` (the PDF icon; a photo icon otherwise, as iOS). */
    val isPdf: Boolean,
    /** The Storage path (already checked by the reader to be this organisation's). */
    val path: String,
)

/** One `ORG_COMPLIANCE_SECTIONS` block, its entries in `orgComplianceSortedEntries` order. */
data class ComplianceSectionView(
    val key: String,
    val title: String,
    val helper: String,
    val emptyTitle: String,
    val emptyBody: String,
    val entries: List<ComplianceEntryView>,
)

/** `orgComplianceCounts`. */
data class ComplianceCounts(val total: Int, val expiringSoon: Int, val expired: Int, val attention: Int)

/** The insurance & accreditations page (and the hub's Compliance row). */
data class CompliancePage(
    /** `ORG_COMPLIANCE_PAGE_TITLE`. */
    val title: String,
    /** `ORG_COMPLIANCE_PAGE_SUBTITLE`. */
    val subtitle: String,
    /** `ORG_COMPLIANCE_HUB_GROUP`: the hub's group title. */
    val hubGroup: String,
    /** `canManageOrganizationCompliance(permissionSubject)`. When false nothing else is read. */
    val allowed: Boolean,
    /** `ORG_COMPLIANCE_MESSAGES.noAccess`. */
    val noAccess: String,
    /** `ORG_COMPLIANCE_LABELS.view`. */
    val viewLabel: String,
    val counts: ComplianceCounts,
    /** `orgComplianceHubSubtitle(counts)`. */
    val hubSubtitle: String,
    val sections: List<ComplianceSectionView>,
)

/**
 * The organisation's insurance & accreditations, read only (RULEBOOK §31; iOS `InsuranceAccreditationsView` over
 * `OrgComplianceStore`). Who may open it is `canManageOrganizationCompliance` with the person's permission subject
 * (the users document plus `isOrganizationSuperAdmin`, as iOS `AppUser.permissionSubject`), asked once the
 * organisation document has answered; the document at `orgComplianceDocumentPath` is listened to only when allowed.
 * Sections, entries, statuses, order, counts and texts are the rulebook's (`Rulebook+OrgCompliance.swift`).
 *
 * Left out (writes or server calls, not this round): upload, edit details, replace file, remove, download zip, share
 * links and the active share links list.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComplianceData(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The stored document's rows, or null when the rulebook gave no path. */
    private val documentRows: Flow<PlannedRows?> = flow {
        val path = engine.orgComplianceDocumentPath(session.organizationId)
        val stored = path?.value
        when {
            path == null -> emit(null)
            // An organisation id the rulebook refuses: nothing can be stored under it.
            stored == null -> emit(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
            else -> emitAll(listener.listenDocument(stored))
        }
    }

    val page: Flow<SiteState<CompliancePage>> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .flatMapLatest { org -> pageFor(org) }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun pageFor(org: PlannedRows): Flow<SiteState<CompliancePage>> {
        val orgDoc = org.documents.firstOrNull()?.data
        // Wait for the organisation document (its creator is the Super Admin), as the More menu does.
        if (orgDoc == null && org.fromCache && org.failedSources == 0) return flowOf(SiteState.Loading)
        val superAdmin = engine.isOrganizationSuperAdmin(
            viewerId = session.uid,
            viewerIsSuperAdmin = (session.user["isSuperAdmin"] as? JsonPrimitive)?.booleanOrNull == true,
            viewerOrganizationId = session.user.text("organizationId"),
            organizationId = session.organizationId,
            creatorUserId = orgDoc?.text("creatorUserId"),
        ) ?: return flowOf(SiteState.RulesUnavailable)
        val allowed = engine.canManageOrganizationCompliance(withOrganizationSuperAdmin(session.userDocument, superAdmin))
            ?: return flowOf(SiteState.RulesUnavailable)
        val texts = engine.orgComplianceTexts() ?: return flowOf(SiteState.RulesUnavailable)
        val noAccess = texts.message("noAccess") ?: return flowOf(SiteState.RulesUnavailable)
        val view = texts.label("view") ?: return flowOf(SiteState.RulesUnavailable)
        val shell = CompliancePage(
            title = texts.pageTitle, subtitle = texts.pageSubtitle, hubGroup = texts.hubGroup, allowed = allowed,
            noAccess = noAccess, viewLabel = view, counts = ComplianceCounts(0, 0, 0, 0), hubSubtitle = "", sections = emptyList(),
        )
        if (!allowed) return flowOf(SiteState.Ready(shell, offline = org.failedSources > 0))
        val currency = engine.resolveOrganizationCurrency(orgDoc) ?: return flowOf(SiteState.RulesUnavailable)
        return combine(documentRows, midnight) { rows, now -> rows to now }
            .mapLatest { (rows, now) -> build(shell, texts.sections, currency, rows, now, org.failedSources) }
    }

    private suspend fun build(
        shell: CompliancePage,
        sections: List<JsonObject>,
        currency: String,
        rows: PlannedRows?,
        now: Long,
        orgFailures: Int,
    ): SiteState<CompliancePage> {
        val no = SiteState.RulesUnavailable
        if (rows == null) return no
        if (rows.documents.isEmpty() && rows.fromCache && rows.failedSources == 0) return SiteState.Loading
        val today = engine.orgComplianceTodayKey(now, session.timeZone) ?: return no
        val documents = engine.parseOrgComplianceDocuments(rows.documents.firstOrNull()?.data, session.organizationId) ?: return no
        val counts = engine.orgComplianceCounts(documents, today) ?: return no
        val hubSubtitle = engine.orgComplianceHubSubtitle(counts) ?: return no
        val views = sections.map { section ->
            val key = section.text("key") ?: return no
            val stored = (documents[key] as? JsonArray)?.map { it as? JsonObject ?: return no } ?: emptyList()
            val sorted = engine.orgComplianceSortedEntries(stored, today) ?: return no
            val statuses = engine.orgComplianceExpiryStatuses(sorted.map { it.text("expiresOn") }, today) ?: return no
            val amounts = sorted.mapNotNull { it["coverAmount"].takeUnless { a -> a == null || a is JsonNull } }
            val covers = engine.orgComplianceCoverTexts(amounts, currency)?.iterator() ?: return no
            ComplianceSectionView(
                key = key,
                title = section.text("title").orEmpty(),
                helper = section.text("helper").orEmpty(),
                emptyTitle = section.text("emptyTitle").orEmpty(),
                emptyBody = section.text("emptyBody").orEmpty(),
                entries = sorted.mapIndexed { i, entry ->
                    val hasCover = entry["coverAmount"].let { it != null && it !is JsonNull }
                    ComplianceEntryView(
                        id = entry.text("id").orEmpty(),
                        section = key,
                        title = entry.text("title").orEmpty(),
                        issuer = entry.text("issuer").orEmpty(),
                        reference = entry.text("reference").orEmpty(),
                        cover = if (hasCover) covers.next().takeIf { it.isNotEmpty() } else null,
                        statusLabel = statuses[i].text("label").orEmpty(),
                        tone = statuses[i].text("tone") ?: "grey",
                        isPdf = entry.text("contentType") == "application/pdf",
                        path = entry.text("path").orEmpty(),
                    )
                },
            )
        }
        return SiteState.Ready(
            shell.copy(counts = counts.toCounts() ?: return no, hubSubtitle = hubSubtitle, sections = views),
            offline = rows.failedSources > 0 || orgFailures > 0,
        )
    }

    private fun JsonObject.toCounts(): ComplianceCounts? {
        fun n(key: String): Int? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()
        return ComplianceCounts(n("total") ?: return null, n("expiringSoon") ?: return null, n("expired") ?: return null, n("attention") ?: return null)
    }
}
