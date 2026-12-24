package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.healthSafetyIssueStatuses
import us.projectplanner.android.rulebook.healthSafetySignedOfflineLabel
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.rosterPersonName
import us.projectplanner.android.rulebook.mergeHealthSafetyRowCopies
import us.projectplanner.android.rulebook.parseHealthSafetyDocument
import us.projectplanner.android.rulebook.safeExternalUrls
import us.projectplanner.android.rulebook.staffTradeLabels
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxScheduledTalks
import us.projectplanner.android.rulebook.toolboxTalkAwaitingCount
import us.projectplanner.android.rulebook.toolboxTalkSignOffTotals
import us.projectplanner.android.rulebook.toolboxTalksToSignBannerCount
import us.projectplanner.android.rulebook.variationDateTextEach

/**
 * An issued toolbox talk or sent RAMS. [status] is `healthSafetyIssueStatus`: `complete`, `awaiting` or `scheduled`.
 * [title] is the RAMS title, else the job's stored talk title, else the talk id (the iPhone's bundled library titles are
 * Swift only). [weekDayKey] is set for a talk ("W/C …"), [sentAtMs] for RAMS ("Sent …"). [weekText] is
 * `taskDateText(weekDayKey)`, [sentText] is `variationDateText(sentAtMs)` (organisation zone).
 */
data class HsIssueView(
    val id: String,
    val title: String,
    val reference: String?,
    val trade: String?,
    val rams: Boolean,
    val weekDayKey: String?,
    val sentAtMs: Long?,
    val weekText: String?,
    val sentText: String?,
    val status: String,
    val recipients: Int,
    /** The talk's purpose and key points as stored (`parseTalk`), shown on the sign page. Empty for RAMS. */
    val purpose: String = "",
    val keyPoints: List<String> = emptyList(),
    /** The talk was uploaded by the organisation (`source` `uploaded`), not a library talk (iOS `isCustomUpload`). */
    val customTalk: Boolean = false,
    /** The file a viewer may open for this issue: the RAMS file, or an uploaded talk's file (null: none to preview). */
    val fileUrl: String? = null,
    /** The file's stored name (RAMS only), for "Report a problem with this file". */
    val fileName: String? = null,
    /** The RAMS or uploaded talk id the file belongs to (iOS `reportTarget`'s parent id). */
    val fileParentId: String? = null,
    /** This person's signature row on the issue, when they are one of its signers (iOS `myAssignedIssueEntries`). */
    val mine: HsSignatureView? = null,
    /**
     * The issue's signature rows (the reader's folded `signatures` with this issue id, iOS `signatures(for:)`) and how
     * many of them are `signed`: "N of M operatives signed" (iOS `HSTalkCard.signedProgress`).
     */
    val signatureCount: Int = 0,
    val signedCount: Int = 0,
    /** Every signer of the issue, for the sign-off tracking page (iOS `HSTrackIssueView`'s Signed and Awaiting lists). */
    val signers: List<HsSignerView> = emptyList(),
    /** Who it was sent to, as stored: the people "Send to further operatives" leaves out (iOS `issue.recipientUserIds`). */
    val recipientUserIds: List<String> = emptyList(),
)

/**
 * One signer on the sign-off tracking page (iOS `HSOperativeRow` in `HSTrackIssueView`). [name] is `rosterPersonName`
 * of the organisation's users document with that id, else its email, else the stored id (iOS `fullName`, `email`,
 * `signature.userId`). [trade] is `staffTradeLabel` of that document ("" when the person is not on the roster).
 * [signedText] is `variationDateText(signedAtMs)` in the organisation zone (the day only, known issue #260 (4)).
 */
data class HsSignerView(
    val userId: String,
    val name: String,
    val trade: String,
    val signed: Boolean,
    val signedText: String?,
)

/**
 * The signed-in person's signature row on an issue (`parseHealthSafetyDocument`'s folded `signatures`, matched to the
 * person's ids from `personIdSet` through `normalizeDocumentId`, as iOS `myIdKeys`). [signed] is the reader's `signed`
 * status. [signedText] is `variationDateText(signedAtMs)` in the organisation zone. [pendingSync]: signed, and the
 * health & safety document still holds this phone's unconfirmed write; the page keeps it only for the signatures
 * `ToolboxSigner.unconfirmed` holds (shown with `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL`).
 */
data class HsSignatureView(
    val id: String,
    val userId: String,
    val signed: Boolean,
    val signedAtMs: Long?,
    val signedText: String?,
    val imageBase64: String?,
    val pendingSync: Boolean,
)

/**
 * A RAMS document. [url] is the file reference a viewer may open (`openableStoredFileRefs`: the `safeExternalUrl` link, or
 * a `gs://` / Storage path the rulebook names; null: "No file"). [uploadedText] is `variationDateText`
 * of [uploadedAtMs] in the organisation zone (null when there is no upload moment).
 */
data class HsRamsView(val id: String, val title: String, val trade: String, val version: String, val status: String, val uploadedAtMs: Long?, val uploadedText: String?, val fileName: String?, val url: String?)

/** Another H&S document (safe isolation, COSHH, permits…). [uploadedText] as on [HsRamsView]. */
data class HsOtherView(val id: String, val title: String, val trade: String?, val category: String, val uploadedAtMs: Long?, val uploadedText: String?, val fileName: String?, val url: String?)

/** A talk still waiting for its time: "Scheduled for 17 Dec 2026, 08:00", "3 recipients" (`toolboxScheduledTalks`). */
data class HsScheduledTalk(val issue: HsIssueView, val title: String, val whenText: String, val recipientsText: String)

/** The Scheduled Toolbox Talks page (iOS `HSScheduledTalksView`): the rulebook's title, empty text and rows, soonest first. */
data class HsScheduledTalks(val title: String = "", val emptyText: String = "", val talks: List<HsScheduledTalk> = emptyList())

/** A job's Health & Safety page. */
data class HealthSafetyPage(
    val job: SiteJob,
    /** `taskViewerRole(...).isOperativeMode`: the iPhone's operative tabs instead of the manager's. */
    val operativeMode: Boolean,
    /** The talks and RAMS already sent. One still scheduled is only in [scheduled]: nobody is asked to sign it yet. */
    val issues: List<HsIssueView>,
    val rams: List<HsRamsView>,
    val others: List<HsOtherView>,
    /**
     * How many talks this person has still to sign: the rulebook's `bannerCount` as it is (iOS `operativeSegments` /
     * `operativeContent` `pendingMine`). It also counts a talk still scheduled, which [issues] leaves out.
     */
    val pendingMine: Int = 0,
    /** This person's name for "Signed by …": `rosterPersonName` of their profile, else their email (iOS `signerName`). */
    val signerName: String? = null,
    /** `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL`, for a signature this phone has not had confirmed yet. */
    val signedOfflineLabel: String? = null,
    /** `toolboxTalkAwaitingCount`: the signatures still waited for (iOS `pendingSignatureCount`, the Tracking tab's count). */
    val pendingSignatures: Int = 0,
    /**
     * Tracking's sign-off hero (`toolboxTalkSignOffTotals`; iOS `trackingSignOffTotals`): the signed rows and all rows
     * of the issues already sent.
     */
    val signOffSigned: Int = 0,
    val signOffTotal: Int = 0,
    val scheduled: HsScheduledTalks = HsScheduledTalks(),
    /** The job's `talks` as stored, for the library's own talks (`toolboxTalkPicker`, `toolboxTalkById`). */
    val storedTalks: JsonArray = JsonArray(emptyList()),
)

/**
 * A job's health & safety records (RULEBOOK §13), read as iOS `loadHealthSafetyData` reads them: the job's `settings`
 * documents named by `healthSafetyDocumentIds` (shared copy first), merged as `FirebaseBackend.mergedHealthSafetyDocuments`
 * merges them (`mergeHealthSafetyRowCopies` per list; signatures added together; signature records, first copy wins), then
 * `parseHealthSafetyDocument`. Live, read only. Nothing is seeded or saved (iOS saves the bundled library to an empty job).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HealthSafetyData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    private val jobId: String,
    private val kind: String,
    scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private sealed interface Docs {
        data object NoAnswer : Docs
        data class Rows(val documents: List<JsonObject>, val failed: Boolean, val pendingWrites: Boolean = false) : Docs
    }

    private val docs: Flow<Docs> = flow { emit(engine.healthSafetyDocumentIds(jobId, kind == "smallWorks")) }
        .flatMapLatest { ids ->
            if (ids.isNullOrEmpty()) flowOf(Docs.NoAnswer)
            else combine(ids.map { listener.listenDocument(siteDocumentPath(session.organizationId, "settings", it)) }) { all ->
                Docs.Rows(all.flatMap { rows -> rows.documents.map { it.data } }, all.any { it.failedSources > 0 }, all.any { it.pendingWrites })
            }
        }

    val page: Flow<SiteState<HealthSafetyPage>> = combine(org.viewer, org.jobs, org.users, docs) { viewer, jobs, users, docs -> Inputs(viewer, jobs, users, docs) }
        .transformLatest {
            // Read again when the next scheduled talk's time comes, so it moves to the sent ones while the page is open.
            while (true) {
                val built = build(it.viewer, it.jobs, it.users, it.docs)
                emit(built.state)
                delay((built.nextPublishAtMs ?: break).minus(nowMs()).coerceAtLeast(1_000))
            }
        }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private data class Inputs(val viewer: ViewerState, val jobs: Live?, val users: Live?, val docs: Docs)

    /** The page, and when the soonest scheduled talk goes live (null: none waiting). */
    private data class Built(val state: SiteState<HealthSafetyPage>, val nextPublishAtMs: Long? = null)

    private suspend fun build(viewer: ViewerState, jobs: Live?, users: Live?, docs: Docs): Built {
        if (viewer is ViewerState.RulesUnavailable || jobs is Live.RulesUnavailable || users is Live.RulesUnavailable || docs is Docs.NoAnswer) {
            return Built(SiteState.RulesUnavailable)
        }
        if (viewer !is ViewerState.Ready || jobs !is Live.Rows || users !is Live.Rows) return Built(SiteState.Loading)
        docs as Docs.Rows
        val role = viewer.viewer.viewer["role"] as? JsonObject ?: return Built(SiteState.RulesUnavailable)
        val operativeMode = role.flag("isOperativeMode") ?: return Built(SiteState.RulesUnavailable)
        val merged = mergedHealthSafetyDocuments(engine, docs.documents) ?: return Built(SiteState.RulesUnavailable)
        val parsed = engine.parseHealthSafetyDocument(merged, jobId, session.timeZone) ?: return Built(SiteState.RulesUnavailable)

        val talks = parsed.siteRows("talks")
        val issues = parsed.siteRows("issues")
        val signatures = parsed.siteRows("signatures")
        val ramsRows = parsed.siteRows("ramsDocuments")
        val otherRows = parsed.siteRows("otherDocuments")
        // One moment for every question, so a talk going live now is not scheduled in one answer and issued in another.
        val at = nowMs()
        val waiting = engine.toolboxScheduledTalks(issues, talks, ramsRows, at, session.timeZone) ?: return Built(SiteState.RulesUnavailable)
        val waitingIds = waiting.rows.map { it.issueId }.toSet()
        val statuses = engine.healthSafetyIssueStatuses(issues, signatures) ?: return Built(SiteState.RulesUnavailable)
        val ramsById = ramsRows.associateBy { it.text("id").orEmpty() }
        val talkById = talks.associateBy { it.text("id").orEmpty() }
        // iOS `isCustomUpload`: an uploaded talk's own file is previewed; a library talk has none stored.
        val issueTalks = issues.map { talkById[it.text("talkId").orEmpty()] }
        val issueFiles = issues.mapIndexed { index, issue ->
            val rams = issue.text("ramsDocumentId")?.let { ramsById[it] }
            rams?.text("fileURL") ?: issueTalks[index]?.takeIf { it.text("source") == "uploaded" }?.text("fileURL")
        }
        val fileRefs = (ramsRows + otherRows).map { it.text("fileURL") } + issueFiles
        val safeUrls = engine.safeExternalUrls(fileRefs) ?: return Built(SiteState.RulesUnavailable)
        val urls = engine.openableStoredFileRefs(fileRefs, safeUrls) ?: return Built(SiteState.RulesUnavailable)

        // Day texts from the rulebook: `taskDateText` for the week's day key, `variationDateText` for moments.
        val weekKeys = issues.map { if (it.text("ramsDocumentId") == null) it.text("weekCommencingDayKey") else null }
        val weekTexts = engine.dayKeyTextEach(weekKeys.map { it.orEmpty() }) ?: return Built(SiteState.RulesUnavailable)
        val moments = issues.map { it.siteNumber("issuedAtMs") } + (ramsRows + otherRows).map { it.siteNumber("uploadedAtMs") }
        val momentTexts = engine.variationDateTextEach(moments, session.timeZone) ?: return Built(SiteState.RulesUnavailable)

        val mine = mySignatures(viewer.viewer.viewer, issues, signatures) ?: return Built(SiteState.RulesUnavailable)
        val signedTexts = engine.variationDateTextEach(mine.map { it?.siteNumber("signedAtMs") }, session.timeZone)
            ?: return Built(SiteState.RulesUnavailable)
        val signedOfflineLabel = engine.healthSafetySignedOfflineLabel() ?: return Built(SiteState.RulesUnavailable)
        val signerName = engine.rosterPersonName(session.user) ?: return Built(SiteState.RulesUnavailable)
        val awaiting = engine.toolboxTalkAwaitingCount(issues, signatures, users.items, at) ?: return Built(SiteState.RulesUnavailable)
        val totals = engine.toolboxTalkSignOffTotals(issues, signatures, at) ?: return Built(SiteState.RulesUnavailable)
        val toSign = engine.toolboxTalksToSignBannerCount(issues, signatures, ownIds(viewer.viewer.viewer), at, session.timeZone)
            ?: return Built(SiteState.RulesUnavailable)
        val counts = HsSignatureCounts.perIssue(issues.map { it.text("id").orEmpty() }, signatures)
        val signerViews = signers(signatures, users.items) ?: return Built(SiteState.RulesUnavailable)
        val signersByIssue = signatures.indices.groupBy({ signatures[it].text("issueId").orEmpty() }, { signerViews[it] })
        val allIssues = issues.mapIndexed { index, issue ->
            val ramsId = issue.text("ramsDocumentId")
            val rams = ramsId?.let { ramsById[it] }
            val talkId = issue.text("talkId").orEmpty()
            val talk = issueTalks[index]
            val own = mine[index]
            val signed = own?.text("status") == HsSignatureCounts.SIGNED
            HsIssueView(
                id = issue.text("id").orEmpty(),
                title = rams?.text("title") ?: talk?.text("title")?.takeIf { it.isNotBlank() } ?: talkId,
                reference = talk?.text("id") ?: ramsId,
                trade = rams?.text("trade"),
                rams = ramsId != null,
                weekDayKey = if (ramsId == null) issue.text("weekCommencingDayKey") else null,
                sentAtMs = if (ramsId != null) issue.siteLong("issuedAtMs") else null,
                weekText = if (weekKeys[index] != null) weekTexts[index].ifEmpty { null } else null,
                sentText = if (ramsId != null) momentTexts[index].ifEmpty { null } else null,
                status = statuses[index],
                recipients = (issue["recipientUserIds"] as? JsonArray)?.size ?: 0,
                purpose = talk?.text("purpose").orEmpty(),
                keyPoints = (talk?.get("keyPoints") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty(),
                customTalk = talk?.text("source") == "uploaded",
                fileUrl = urls[ramsRows.size + otherRows.size + index],
                fileName = rams?.text("fileName"),
                fileParentId = if (rams != null) ramsId else talk?.text("id"),
                mine = own?.let {
                    HsSignatureView(
                        id = it.text("id").orEmpty(),
                        userId = it.text("userId").orEmpty(),
                        signed = signed,
                        signedAtMs = it.siteLong("signedAtMs"),
                        signedText = signedTexts[index].ifEmpty { null },
                        imageBase64 = it.text("signatureImageBase64"),
                        pendingSync = signed && docs.pendingWrites,
                    )
                },
                signatureCount = counts[index].total,
                signedCount = counts[index].signed,
                signers = signersByIssue[issue.text("id").orEmpty()].orEmpty(),
                recipientUserIds = (issue["recipientUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty(),
            )
        }
        val issueViews = allIssues.filter { it.id !in waitingIds }
        val viewById = allIssues.associateBy { it.id }
        val ramsViews = ramsRows.mapIndexed { index, row ->
            HsRamsView(
                id = row.text("id").orEmpty(),
                title = row.text("title").orEmpty(),
                trade = row.text("trade").orEmpty(),
                version = sitePlainNumber(row.siteNumber("version") ?: 1.0),
                status = row.text("status").orEmpty(),
                uploadedAtMs = row.siteLong("uploadedAtMs"),
                uploadedText = momentTexts[issues.size + index].ifEmpty { null },
                fileName = row.text("fileName"),
                url = urls[index],
            )
        }
        val otherViews = otherRows.mapIndexed { index, row ->
            HsOtherView(
                id = row.text("id").orEmpty(),
                title = row.text("title").orEmpty(),
                trade = row.text("trade"),
                category = row.text("category").orEmpty(),
                uploadedAtMs = row.siteLong("uploadedAtMs"),
                uploadedText = momentTexts[issues.size + ramsRows.size + index].ifEmpty { null },
                fileName = row.text("fileName"),
                url = urls[ramsRows.size + index],
            )
        }
        val page = SiteState.Ready(
            HealthSafetyPage(
                SiteJob.find(jobs.items, jobId, kind), operativeMode, issueViews, ramsViews, otherViews,
                pendingMine = toSign,
                signerName = signerName.ifEmpty { session.user.text("email")?.trim()?.ifEmpty { null } },
                signedOfflineLabel = signedOfflineLabel,
                pendingSignatures = awaiting,
                signOffSigned = totals.signed,
                signOffTotal = totals.total,
                scheduled = HsScheduledTalks(
                    waiting.title, waiting.emptyText,
                    waiting.rows.mapNotNull { row -> viewById[row.issueId]?.let { HsScheduledTalk(it, row.title, row.whenText, row.recipientsText) } },
                ),
                storedTalks = objectsOf(merged["talks"]),
            ),
            offline = docs.failed || jobs.failedSources > 0,
        )
        return Built(page, issues.filter { it.text("id").orEmpty() in waitingIds }.mapNotNull { it.siteLong("publishAtMs") }.minOrNull())
    }

    /** Every id this person goes by: the viewer's `personIdSet` answer plus the sign-in uid (iOS `myIdKeys`). */
    private fun ownIds(viewer: JsonObject): List<String> =
        (viewer["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty() + session.uid

    /**
     * For each issue, this person's signature row (iOS `myAssignedIssueEntries`: the first row of the issue whose user is
     * one of the person's [ownIds]). Every id is compared as `normalizeDocumentId` gives it. Null when the engine had no
     * answer.
     */
    private suspend fun mySignatures(viewer: JsonObject, issues: List<JsonObject>, signatures: List<JsonObject>): List<JsonObject?>? {
        val ownIds = ownIds(viewer)
        val signers = signatures.map { it.text("userId").orEmpty() }
        val keys = engine.normalizeDocumentIds(ownIds + signers) ?: return null
        val mine = keys.take(ownIds.size).filter { it.isNotEmpty() }.toSet()
        val signerKeys = keys.drop(ownIds.size)
        return issues.map { issue ->
            val issueId = issue.text("id").orEmpty()
            signatures.indices.firstOrNull { signatures[it].text("issueId") == issueId && signerKeys[it] in mine }?.let { signatures[it] }
        }
    }

    /**
     * Each signature row as the tracking page shows it (iOS `HSTrackIssueView`): the signer found on the organisation's
     * roster by id (`normalizeDocumentId` both sides; iOS compares the stored ids), named and traded by the rulebook,
     * and the signed day in the organisation zone. Null when the engine had no answer.
     */
    private suspend fun signers(signatures: List<JsonObject>, roster: List<JsonObject>): List<HsSignerView>? {
        if (signatures.isEmpty()) return emptyList()
        val userIds = signatures.map { it.text("userId").orEmpty() }
        val keys = engine.normalizeDocumentIds(userIds + roster.map { it.text("id").orEmpty() }) ?: return null
        val rosterByKey = HashMap<String, Int>()
        keys.drop(userIds.size).forEachIndexed { index, key -> if (key.isNotEmpty()) rosterByKey.putIfAbsent(key, index) }
        val people = keys.take(userIds.size).map { key -> rosterByKey[key]?.let { roster[it] } }
        val known = people.filterNotNull().distinct()
        val trades = engine.staffTradeLabels(known) ?: return null
        val tradeOf = known.indices.associate { known[it] to trades[it] }
        val names = HashMap<JsonObject, String>()
        for (person in known) names[person] = engine.rosterPersonName(person) ?: return null
        val signedTexts = engine.variationDateTextEach(signatures.map { it.siteNumber("signedAtMs") }, session.timeZone) ?: return null
        return signatures.mapIndexed { index, row ->
            val person = people[index]
            val signed = row.text("status") == HsSignatureCounts.SIGNED
            HsSignerView(
                userId = userIds[index],
                name = person?.let { names[it]?.trim()?.ifEmpty { null } ?: it.text("email")?.trim()?.ifEmpty { null } } ?: userIds[index],
                trade = person?.let { tradeOf[it] }.orEmpty(),
                signed = signed,
                signedText = if (signed) signedTexts[index].ifEmpty { null } else null,
            )
        }
    }
}

/**
 * iOS `mergedHealthSafetyDocuments`: the first copy, each later copy's rows joined in by `mergeHealthSafetyRowCopies`,
 * signatures added together, signature records kept from the first copy that has them. Null when the engine had no
 * answer (iOS keeps the first copy's rows then; Android shows "Couldn't load the rules"). The page and a reminder
 * ([ToolboxReminderSender]) read the job's records through it.
 */
internal suspend fun mergedHealthSafetyDocuments(engine: RulebookEngine, documents: List<JsonObject>): JsonObject? {
    var merged = documents.firstOrNull() ?: return JsonObject(emptyMap())
    for (other in documents.drop(1)) {
        val next = merged.toMutableMap()
        for (field in listOf("talks", "issues", "ramsDocuments", "otherDocuments")) {
            next[field] = engine.mergeHealthSafetyRowCopies(objectsOf(merged[field]), objectsOf(other[field])) ?: return null
        }
        next["signatures"] = JsonArray(listOfArray(merged["signatures"]) + listOfArray(other["signatures"]))
        val records = (merged["signatureRecords"] as? JsonObject).orEmpty().toMutableMap()
        (other["signatureRecords"] as? JsonObject).orEmpty().forEach { (key, value) -> if (key !in records) records[key] = value }
        next["signatureRecords"] = JsonObject(records)
        merged = JsonObject(next)
    }
    return merged
}

private fun objectsOf(value: kotlinx.serialization.json.JsonElement?) = JsonArray((value as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty())

private fun listOfArray(value: kotlinx.serialization.json.JsonElement?) = (value as? JsonArray)?.toList().orEmpty()

/**
 * "N of M operatives signed" on one issue's card: counts of the rulebook reader's signature rows
 * (`parseHealthSafetyDocument`'s folded `signatures`, each `status` already `normalizeHSSignatureStatus`'s `pending` or
 * `signed`). Counting only: who signed is the reader's answer, and the job's own counts are the rulebook's
 * (`toolboxTalkAwaitingCount`, `toolboxTalkSignOffTotals`).
 */
internal object HsSignatureCounts {
    const val SIGNED = "signed"

    data class Progress(val signed: Int, val total: Int)

    /** For each issue id, its rows (iOS `signatures(for:)`, matched by the stored issue id) and the signed ones. */
    fun perIssue(issueIds: List<String>, signatures: List<JsonObject>): List<Progress> {
        val byIssue = signatures.groupBy { it.text("issueId").orEmpty() }
        return issueIds.map { id ->
            val rows = byIssue[id].orEmpty()
            Progress(rows.count { it.text("status") == SIGNED }, rows.size)
        }
    }
}
