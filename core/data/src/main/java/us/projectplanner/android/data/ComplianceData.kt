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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.ComplianceShareCard
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canManageOrganizationCompliance
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.orgComplianceCounts
import us.projectplanner.android.rulebook.orgComplianceCoverTexts
import us.projectplanner.android.rulebook.orgComplianceDocumentPath
import us.projectplanner.android.rulebook.orgComplianceExpiryStatuses
import us.projectplanner.android.rulebook.orgComplianceHubSubtitle
import us.projectplanner.android.rulebook.orgComplianceShareCreatedCard
import us.projectplanner.android.rulebook.orgComplianceShareLinkDays
import us.projectplanner.android.rulebook.orgComplianceSortedEntries
import us.projectplanner.android.rulebook.orgComplianceTexts
import us.projectplanner.android.rulebook.orgComplianceTodayKey
import us.projectplanner.android.rulebook.parseOrgComplianceDocuments
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.withOrganizationSuperAdmin

/** One stored document as `parseOrgComplianceDocuments` read it, with its rulebook status. */
@Serializable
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
    /** The stored type key (`parseOrgComplianceDocuments`: the section's "Other" when unknown or missing). */
    val docType: String = "",
    /** The stored expiry day `YYYY-MM-DD` (organisation zone), or null. */
    val expiresOn: String? = null,
    /** The stored cover as the rulebook read it, as text ("10000000"), or "" when none (the form shows it, as iOS). */
    val coverAmount: String = "",
    /** The stored file name (the zip's entry names come from it, `orgComplianceZipEntryNames`). */
    val fileName: String = "",
)

/** One `ORG_COMPLIANCE_SECTIONS` block, its entries in `orgComplianceSortedEntries` order. */
@Serializable
data class ComplianceSectionView(
    val key: String,
    val title: String,
    val helper: String,
    val emptyTitle: String,
    val emptyBody: String,
    val entries: List<ComplianceEntryView>,
    /** The form's labels for this section ("Insurer", "Policy number"; [coverLabel] only for insurance). */
    val issuerLabel: String = "",
    val referenceLabel: String = "",
    val coverLabel: String? = null,
    /** `documentTypes`, in the rulebook's order: the form's type picker. */
    val documentTypes: List<ComplianceDocumentType> = emptyList(),
)

/** One `ORG_COMPLIANCE_SECTIONS[].documentTypes` row. */
@Serializable
data class ComplianceDocumentType(val key: String, val label: String)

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
    /** `ORG_COMPLIANCE_LABELS` (form and action words: `upload`, `edit`, `replace`, `remove`, `removeConfirm`, …). */
    val labels: Map<String, String> = emptyMap(),
    /** `orgComplianceTodayKey` in the organisation's zone, for the form's checks and the zip's name. */
    val todayKey: String = "",
    /** `parseOrgComplianceDocuments`' whole answer, which a share link's documents are checked against ([ComplianceSharer.create]). */
    val documents: JsonObject = JsonObject(emptyMap()),
    /** `ORG_COMPLIANCE_SHARE_LINK_DAYS`: how long a share link works. */
    val shareLinkDays: Int = 0,
    /** `ORG_COMPLIANCE_SHARE_CREATED_CARD`: the words of the card of a link just made. */
    val shareCard: ComplianceShareCard = ComplianceShareCard("", "", ""),
)

/**
 * The organisation's insurance & accreditations, read only (RULEBOOK §31; iOS `InsuranceAccreditationsView` over
 * `OrgComplianceStore`). Who may open it is `canManageOrganizationCompliance` with the person's permission subject
 * (the users document plus `isOrganizationSuperAdmin`, as iOS `AppUser.permissionSubject`), asked once the
 * organisation document has answered; the document at `orgComplianceDocumentPath` is listened to only when allowed.
 * Sections, entries, statuses, order, counts and texts are the rulebook's (`Rulebook+OrgCompliance.swift`).
 *
 * The writes (upload, edit details, replace file, remove) are [ComplianceEditor]'s and the zip is [ComplianceZipper]'s
 * (wave 6 slice 3). Left out: share links and the active share links list (web P110, owner Q41).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComplianceData(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    /** How long a cache-only "no document" waits for the server before the page shows offline. */
    private val offlineWaitMs: Long = OFFLINE_WAIT_MS,
) {
    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The stored document's rows, or null when the rulebook gave no path. */
    private val documentRows: Flow<PlannedRows?> = flow {
        // No path: no answer, or an organisation id the rulebook refuses. Either way "Couldn't load the rules".
        val path = engine.orgComplianceDocumentPath(session.organizationId)
        if (path == null) emit(null) else emitAll(listener.listenDocument(path))
    }

    val page: Flow<SiteState<CompliancePage>> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .flatMapLatest { org -> pageFor(org) }
        .startedAgain(listener.retryAsks) { it == SiteState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private fun pageFor(org: PlannedRows): Flow<SiteState<CompliancePage>> {
        val orgDoc = org.documents.firstOrNull()?.data
        // Wait for the organisation document (its creator is the Super Admin), as the More menu does. Offline with
        // nothing cached, the listener only ever gives this cache snapshot: after the wait the page goes on without
        // the document and shows offline, never an endless spinner. A server snapshot cancels the wait.
        if (orgDoc == null && org.fromCache && org.failedSources == 0) return flow {
            emit(SiteState.Loading)
            delay(offlineWaitMs)
            emitAll(resolved(org, orgOffline = true))
        }
        return flow { emitAll(resolved(org, orgOffline = org.failedSources > 0)) }
    }

    private suspend fun resolved(org: PlannedRows, orgOffline: Boolean): Flow<SiteState<CompliancePage>> {
        val orgDoc = org.documents.firstOrNull()?.data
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
            labels = texts.labels.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { k to it } }.toMap(),
        )
        if (!allowed) return flowOf(SiteState.Ready(shell, offline = orgOffline))
        // Without the organisation document (offline, not cached) the currency is unknown; it is only needed for
        // cover amounts, so a stored entry with cover then gives "Couldn't load the rules".
        val currency = orgDoc?.let { engine.resolveOrganizationCurrency(it) ?: return flowOf(SiteState.RulesUnavailable) }
        return combine(documentRows, midnight) { rows, now -> rows to now }
            .transformLatest { (rows, now) ->
                // Offline with no stored document cached, the listener gives only this cache snapshot and never
                // fails: after the wait the page says that it was not read ([NotRead]). A server snapshot cancels it.
                if (rows != null && rows.documents.isEmpty() && rows.fromCache && rows.failedSources == 0) {
                    emit(SiteState.Loading)
                    delay(offlineWaitMs)
                    emit(build(shell, texts.sections, currency, rows, now, offline = true))
                } else {
                    emit(build(shell, texts.sections, currency, rows, now, offline = orgOffline || (rows?.failedSources ?: 0) > 0))
                }
            }
    }

    private suspend fun build(
        shell: CompliancePage,
        sections: List<JsonObject>,
        currency: String?,
        rows: PlannedRows?,
        now: Long,
        offline: Boolean,
    ): SiteState<CompliancePage> {
        val no = SiteState.RulesUnavailable
        if (rows == null) return no
        val today = engine.orgComplianceTodayKey(now, session.timeZone) ?: return no
        val documents = engine.parseOrgComplianceDocuments(rows.documents.firstOrNull()?.data, session.organizationId) ?: return no
        val counts = engine.orgComplianceCounts(documents, today) ?: return no
        val hubSubtitle = engine.orgComplianceHubSubtitle(counts.raw) ?: return no
        val shareLinkDays = engine.orgComplianceShareLinkDays() ?: return no
        val shareCard = engine.orgComplianceShareCreatedCard() ?: return no
        val views = sections.map { section ->
            val key = section.text("key") ?: return no
            val stored = (documents[key] as? JsonArray)?.map { it as? JsonObject ?: return no } ?: emptyList()
            val sorted = engine.orgComplianceSortedEntries(stored, today) ?: return no
            val statuses = engine.orgComplianceExpiryStatuses(sorted.map { it.text("expiresOn") }, today) ?: return no
            val amounts = sorted.mapNotNull { it["coverAmount"].takeUnless { a -> a == null || a is JsonNull } }
            val covers = when {
                amounts.isEmpty() -> emptyList<String>().iterator()
                currency == null -> return no
                else -> engine.orgComplianceCoverTexts(amounts, currency)?.iterator() ?: return no
            }
            ComplianceSectionView(
                key = key,
                title = section.text("title").orEmpty(),
                helper = section.text("helper").orEmpty(),
                emptyTitle = section.text("emptyTitle").orEmpty(),
                emptyBody = section.text("emptyBody").orEmpty(),
                issuerLabel = section.text("issuerLabel").orEmpty(),
                referenceLabel = section.text("referenceLabel").orEmpty(),
                coverLabel = section.text("coverLabel"),
                documentTypes = (section["documentTypes"] as? JsonArray)?.map { type ->
                    val row = type as? JsonObject ?: return no
                    ComplianceDocumentType(row.text("key") ?: return no, row.text("label") ?: return no)
                } ?: return no,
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
                        docType = entry.text("docType").orEmpty(),
                        expiresOn = entry.text("expiresOn"),
                        coverAmount = (entry["coverAmount"] as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.content.orEmpty(),
                        fileName = entry.text("fileName").orEmpty(),
                    )
                },
            )
        }
        return SiteState.Ready(
            shell.copy(
                counts = ComplianceCounts(counts.total, counts.expiringSoon, counts.expired, counts.attention),
                hubSubtitle = hubSubtitle, sections = views, todayKey = today,
                documents = documents, shareLinkDays = shareLinkDays, shareCard = shareCard,
            ),
            offline = offline,
            // Nothing read is not "no documents" (known issue #1920), as every other list (#1221).
            unread = rows.notRead(),
        )
    }

    companion object {
        const val OFFLINE_WAIT_MS = 5_000L
    }
}
