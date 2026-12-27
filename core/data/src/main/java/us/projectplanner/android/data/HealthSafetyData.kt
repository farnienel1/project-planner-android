package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.HealthSafetyHubStats
import us.projectplanner.android.rulebook.HealthSafetySignatureImageSpec
import us.projectplanner.android.rulebook.HealthSafetySignaturePicture
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ToolboxSignerCopy
import us.projectplanner.android.rulebook.ToolboxTakeBackCopy
import us.projectplanner.android.rulebook.dayAndTimeTextEach
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.healthSafetyCategoryTexts
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.healthSafetyHubStats
import us.projectplanner.android.rulebook.healthSafetyIssuableText
import us.projectplanner.android.rulebook.healthSafetyIssueStatuses
import us.projectplanner.android.rulebook.healthSafetySignatureImageSpec
import us.projectplanner.android.rulebook.healthSafetySignaturePictures
import us.projectplanner.android.rulebook.healthSafetySignedOfflineLabel
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.rosterPersonName
import us.projectplanner.android.rulebook.mergeHealthSafetyRowCopies
import us.projectplanner.android.rulebook.parseHealthSafetyDocument
import us.projectplanner.android.rulebook.ramsDocumentStatuses
import us.projectplanner.android.rulebook.staffTradeLabels
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.toolboxScheduledTalks
import us.projectplanner.android.rulebook.toolboxIssueTitles
import us.projectplanner.android.rulebook.toolboxIssuesOverdue
import us.projectplanner.android.rulebook.toolboxLibraryTalks
import us.projectplanner.android.rulebook.toolboxOverdueLabel
import us.projectplanner.android.rulebook.toolboxSignerCopy
import us.projectplanner.android.rulebook.toolboxTakeBackCopy
import us.projectplanner.android.rulebook.toolboxTalkTakeBackRefusals
import us.projectplanner.android.rulebook.toolboxTalkTradeTexts
import us.projectplanner.android.rulebook.toolboxTalksToSign
import us.projectplanner.android.rulebook.toolboxTalksToSignInWeeks
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.ToolboxSignState
import us.projectplanner.android.rulebook.ToolboxSignerLists
import us.projectplanner.android.rulebook.variationDateTextEach
import java.util.concurrent.ConcurrentHashMap

/**
 * An issued toolbox talk or sent RAMS. [status] is `healthSafetyIssueStatus`: `complete`, `awaiting` or `scheduled`.
 * [title] is `toolboxIssueTitle`; [reference] and [trade] are the talk's (the job's stored copy, else the built-in one;
 * `toolboxTalkTradeText`), or the RAMS document's. [weekDayKey] is set for a talk ("W/C …"), [sentAtMs] for RAMS ("Sent …"). [weekText] is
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
    /** "Overdue" when `toolboxIssueIsOverdue`: its week is over and somebody has still to sign; null otherwise. */
    val overdueText: String? = null,
    /** The talk as its PDF is laid out from, with its week and signatures; null for RAMS and for a talk that is no longer found. */
    val talkPdf: HsTalkPdf? = null,
    /** Whether "Remove" is offered: a toolbox talk nobody has signed (`toolboxTalkTakeBackRefusal`), and any RAMS, which has no rule for it. */
    val mayTakeBack: Boolean = true,
)

/**
 * What the rulebook lays a talk's PDF out from (`toolboxTalkPdfLayout`, 1.188.0): the [talk] as its reader gives it and,
 * once it was sent, its [issue], every one of its [signatures] with the picture stored on it, the organisation's [users]
 * and the job as the page prints it.
 */
data class HsTalkPdf(
    val talk: JsonObject,
    val issue: JsonObject? = null,
    val signatures: List<Signature> = emptyList(),
    val users: List<JsonObject> = emptyList(),
    val projectLabel: String? = null,
) {
    /** The picture is [imageBase64], or a document of its own at [imagePath] ([SignaturePictures]); neither when there is none. */
    data class Signature(val row: JsonObject, val imageBase64: String?, val imagePath: String? = null)

    companion object {
        /** The talk alone: from the library, or read before signing it. */
        fun of(talk: JsonObject) = HsTalkPdf(slim(talk, PDF_TALK_FIELDS))

        /** The talk as [issue] sent it, with the [signatures] of that issue and where each one's picture is. */
        fun sent(talk: JsonObject, issue: JsonObject, signatures: List<Pair<JsonObject, HealthSafetySignaturePicture>>) = of(talk).copy(
            issue = slim(issue, setOf("weekCommencingMs")),
            signatures = signatures.map { (row, picture) -> Signature(slim(row, PDF_SIGNATURE_FIELDS), picture.base64, picture.path) },
        )
    }
}

/**
 * One signer on the sign-off tracking page (iOS `HSOperativeRow` in `HSTrackIssueView`). [name] is `rosterPersonName`
 * of the organisation's users document with that id, else its email, else the stored id (iOS `fullName`, `email`,
 * `signature.userId`). [trade] is `staffTradeLabel` of that document ("" when the person is not on the roster).
 * [signedText] is `savedReportTimeText` of [signedAtMs]: "1 Dec 2026, 14:05" in the organisation zone. The signature (PNG)
 * is [imageBase64], or a document of its own at [imagePath] (`healthSafetySignaturePicture`); neither when they signed without
 * one. [signed] never depends on it.
 */
data class HsSignerView(
    val userId: String,
    val name: String,
    val trade: String,
    val signed: Boolean,
    val signedText: String?,
    val signedAtMs: Long? = null,
    val imageBase64: String? = null,
    val imagePath: String? = null,
)

/**
 * The signed-in person's signature row on an issue: the one `toolboxTalksToSign` names (iOS `myIdKeys`). [signed] is the reader's `signed`
 * status. [signedText] is `savedReportTimeText` of [signedAtMs] in the organisation zone. [pendingSync]: signed, and the
 * health & safety document still holds this phone's unconfirmed write; the page keeps it only for the signatures
 * `ToolboxSigner.unconfirmed` holds (shown with `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL`). The picture is as [HsSignerView]'s.
 */
data class HsSignatureView(
    val id: String,
    val userId: String,
    val signed: Boolean,
    val signedAtMs: Long?,
    val signedText: String?,
    val imageBase64: String?,
    val pendingSync: Boolean,
    /** "Overdue" while they have not signed it and its week is over (`toolboxTalksToSign`'s state); null otherwise. */
    val overdueText: String? = null,
    val imagePath: String? = null,
    /** Their other rows on the issue, under another id they go by: signed with this one ([ToolboxSignRequest.others]). */
    val others: List<OwnSignatureRow> = emptyList(),
)

/** One chip of [HsYourTalks] ("7 Dec 2026") and the talks of that week, in order. */
data class HsTalkWeek(val dayKey: String, val label: String, val issueIds: List<String>)

/**
 * A person's own talks to sign, week by week (`toolboxTalksToSign`; iOS `operativeToolboxList`): the rulebook's title,
 * empty words and [weeks], newest first. [firstDayKey] and [first] are the week it opens on and its talks (a person whose
 * talks have no stored week has no chips, and [first] is all of them).
 */
data class HsYourTalks(
    val title: String = "",
    val emptyTitle: String = "",
    val emptyMessage: String = "",
    val weeks: List<HsTalkWeek> = emptyList(),
    val firstDayKey: String? = null,
    val first: List<String> = emptyList(),
) {
    /** The chip to show as chosen: [chosen] while its week is still there, else the first. */
    fun shownWeek(chosen: String?): String? = if (weeks.any { it.dayKey == chosen }) chosen else firstDayKey

    fun issueIds(chosen: String?): List<String> = weeks.firstOrNull { it.dayKey == shownWeek(chosen) }?.issueIds ?: first
}

/**
 * A RAMS document. [url] is the file reference a viewer may open (`openableStoredFileRefs`: a link, or a reference that is
 * read through Storage; null: "No file"). [status] is `ramsDocumentStatus`' word. [uploadedText] is `variationDateText`
 * of [uploadedAtMs] in the organisation zone (null when there is no upload moment); its own page says the time too
 * ([uploadedTimeText], `savedReportTimeText`) and the [reviewText] day, when it has one.
 */
@Serializable
data class HsRamsView(
    val id: String, val title: String, val trade: String, val version: String, val status: String, val uploadedAtMs: Long?, val uploadedText: String?, val fileName: String?, val url: String?,
    val uploadedTimeText: String? = null, val reviewText: String? = null,
    /** `ramsDocumentStatus(...).active`: green, else amber (iOS `shownStatus.active`). */
    val active: Boolean,
)

/**
 * Another H&S document (safe isolation, COSHH, permits…). [uploadedText] and [uploadedTimeText] as on [HsRamsView].
 * [categoryText]: `healthSafetyCategoryText`; [issuableLabel]: `HEALTH_SAFETY_ISSUABLE_TEXT`.
 */
data class HsOtherView(
    val id: String, val title: String, val trade: String?, val category: String, val uploadedAtMs: Long?, val uploadedText: String?, val fileName: String?, val url: String?,
    val uploadedTimeText: String? = null, val issuableToClient: Boolean = false, val categoryText: String = "", val issuableLabel: String = "",
)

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
     * How many talks this person can sign now: the rulebook's `openCount` (iOS `operativeSegments` / `operativeContent`
     * `pendingMine`). One still scheduled is left out, as in [issues] (1.188.0, point 135: on every app).
     */
    val pendingMine: Int = 0,
    /** This person's name for "Signed by …": `rosterPersonName` of their profile, else their email (iOS `signerName`). */
    val signerName: String? = null,
    /** `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL`, for a signature this phone has not had confirmed yet. */
    val signedOfflineLabel: String? = null,
    /** Every figure of the Hub and of Tracking (`healthSafetyHubStats`). */
    val stats: HealthSafetyHubStats = HealthSafetyHubStats(),
    /** The words on a talk to sign (`TOOLBOX_SIGNER_COPY`). */
    val signerCopy: ToolboxSignerCopy = ToolboxSignerCopy(),
    val scheduled: HsScheduledTalks = HsScheduledTalks(),
    /** The job's `talks` as stored, for the library's own talks (`toolboxTalkPicker`, `toolboxTalkById`). */
    val storedTalks: JsonArray = JsonArray(emptyList()),
    /** The operative Toolbox tab's week chips and lists; the talks themselves are in [issues]. */
    val yourTalks: HsYourTalks = HsYourTalks(),
    /** The organisation's people as a talk's PDF names them ([HsTalkPdf.users]). */
    val pdfPeople: List<JsonObject> = emptyList(),
    /** How a signature is drawn to be stored (`healthSafetySignatureImageSpec`); null only before the page is read. */
    val signatureImage: HealthSafetySignatureImageSpec? = null,
    /** The questions and words of taking a talk back (`TOOLBOX_TAKE_BACK_COPY`). */
    val takeBack: ToolboxTakeBackCopy = ToolboxTakeBackCopy(),
    /** These are the server's rows, with nothing of this phone's waiting to be sent ([ToolboxSigner.checkKept]). */
    val serverCopy: Boolean = false,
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
        data class Rows(val documents: List<JsonObject>, val failed: Boolean, val pendingWrites: Boolean = false, val unread: NotRead? = null, val serverAnswered: Boolean = false) : Docs
    }

    private val docs: Flow<Docs> = flow { emit(engine.healthSafetyDocumentIds(jobId, kind == "smallWorks")) }
        .flatMapLatest { ids ->
            if (ids.isNullOrEmpty()) flowOf(Docs.NoAnswer)
            else combine(ids.map { listener.listenDocument(siteDocumentPath(session.organizationId, "settings", it)) }) { all ->
                val documents = all.flatMap { rows -> rows.documents.map { it.data } }
                Docs.Rows(documents, all.any { it.failedSources > 0 }, all.any { it.pendingWrites }, if (documents.isEmpty()) notReadAmong(*all) else null, all.all { it.serverAnswered })
            }
        }

    val page: Flow<SiteState<HealthSafetyPage>> = combine(org.viewer, org.jobs, org.users, docs) { viewer, jobs, users, docs -> Inputs(viewer, jobs, users, docs) }
        .transformLatest {
            // Read again when the next scheduled talk's time comes, so it moves to the sent ones while the page is open.
            while (true) {
                val built = build(it.viewer, it.jobs, it.users, it.docs)
                emit(built.state)
                untilTheClockSays(built.nextPublishAtMs ?: break, nowMs)
            }
        }
        .startedAgain(org.asked) { it == SiteState.RulesUnavailable }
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
        // The rulebook names a talk by its id, title, trades and file; the rest of a row (key points, signature images) stays here.
        val library = libraryTalks(issues.mapNotNull { it.text("talkId")?.ifBlank { null } }) ?: return Built(SiteState.RulesUnavailable)
        val talkNames = talks.map { slim(it, TALK_FIELDS) }
        val libraryNames = library.map { slim(it, TALK_FIELDS) }
        val signerRows = signatures.map { slim(it, SIGNER_FIELDS) }
        val waiting = engine.toolboxScheduledTalks(issues, talkNames, ramsRows, at, session.timeZone, libraryNames) ?: return Built(SiteState.RulesUnavailable)
        val waitingIds = waiting.rows.map { it.issueId }.toSet()
        val statuses = engine.healthSafetyIssueStatuses(issues, signatures) ?: return Built(SiteState.RulesUnavailable)
        val ramsById = ramsRows.associateBy { it.text("id").orEmpty() }
        // As the rulebook looks a talk up: the job's stored copy, else the built-in one.
        val talkById = talks.associateBy { it.text("id").orEmpty() }
        // iOS `isCustomUpload`: an uploaded talk's own file is previewed; a library talk has none stored.
        val issueTalks = issues.map { issue -> issue.text("talkId")?.let { talkById[it] ?: builtIn[it]?.value } }
        val issueFiles = issues.mapIndexed { index, issue ->
            val rams = issue.text("ramsDocumentId")?.let { ramsById[it] }
            rams?.text("fileURL") ?: issueTalks[index]?.takeIf { it.text("source") == "uploaded" }?.text("fileURL")
        }
        val fileRefs = (ramsRows + otherRows).map { it.text("fileURL") } + issueFiles
        val urls = engine.openableStoredFileRefs(fileRefs) ?: return Built(SiteState.RulesUnavailable)

        // Day texts from the rulebook: `taskDateText` for the week's day key, `variationDateText` for moments.
        val weekKeys = issues.map { if (it.text("ramsDocumentId") == null) it.text("weekCommencingDayKey") else null }
        val weekTexts = engine.dayKeyTextEach(weekKeys.map { it.orEmpty() }) ?: return Built(SiteState.RulesUnavailable)
        val uploads = (ramsRows + otherRows).map { it.siteNumber("uploadedAtMs") }
        val moments = issues.map { it.siteNumber("issuedAtMs") } + uploads + ramsRows.map { it.siteNumber("reviewDateMs") }
        val momentTexts = engine.variationDateTextEach(moments, session.timeZone) ?: return Built(SiteState.RulesUnavailable)
        val uploadTimes = engine.dayAndTimeTextEach(uploads, session.timeZone) ?: return Built(SiteState.RulesUnavailable)

        val ownIds = ownIds(viewer.viewer.viewer)
        val lists = engine.toolboxTalksToSign(issues, signerRows, talkNames, libraryNames, ramsRows, ownIds, null, at, session.timeZone)
            ?: return Built(SiteState.RulesUnavailable)
        val yourTalks = yourTalks(lists, issues, signerRows, ownIds, at) ?: return Built(SiteState.RulesUnavailable)
        val assigned = lists.assigned.associateBy { it.issueId }
        val ownRows = ownRows(signatures, ownIds) ?: return Built(SiteState.RulesUnavailable)
        val pictures = engine.healthSafetySignaturePictures(signatures) ?: return Built(SiteState.RulesUnavailable)
        val talkIssues = issues.filter { it.text("ramsDocumentId") == null }
        val refusals = engine.toolboxTalkTakeBackRefusals(talkIssues, signerRows, at) ?: return Built(SiteState.RulesUnavailable)
        val refused = talkIssues.zip(refusals).filter { it.second != null }.map { it.first.text("id").orEmpty() }.toSet()
        val signatureImage = engine.healthSafetySignatureImageSpec() ?: return Built(SiteState.RulesUnavailable)
        val takeBack = engine.toolboxTakeBackCopy() ?: return Built(SiteState.RulesUnavailable)
        // The stored row behind each of the person's: it holds the signature's image and time.
        val mine = issues.map { issue ->
            assigned[issue.text("id").orEmpty()]?.let { row ->
                val rows = signatures.filter { it.text("id").orEmpty().trim() == row.signatureId && it.text("userId") == row.signatureUserId }
                rows.firstOrNull { it.text("issueId") == row.issueId } ?: rows.singleOrNull()
            }
        }
        val titles = engine.toolboxIssueTitles(issues.map { slim(it, ISSUE_NAME_FIELDS) }, talkNames, libraryNames, ramsRows.map { slim(it, RAMS_FIELDS) })
            ?: return Built(SiteState.RulesUnavailable)
        val tradeTexts = engine.toolboxTalkTradeTexts(issueTalks.map { talk -> talk?.let { slim(it, TALK_FIELDS) } ?: JsonObject(emptyMap()) })
            ?: return Built(SiteState.RulesUnavailable)
        // The status the page shows, which the stored one can be behind.
        val overdue = engine.toolboxIssuesOverdue(
            issues.mapIndexed { index, issue -> JsonObject(slim(issue, setOf("weekCommencingMs")) + ("status" to JsonPrimitive(statuses[index]))) }, at, session.timeZone,
        ) ?: return Built(SiteState.RulesUnavailable)
        val overdueLabel = engine.toolboxOverdueLabel() ?: return Built(SiteState.RulesUnavailable)
        val signedTexts = engine.dayAndTimeTextEach(mine.map { it?.siteNumber("signedAtMs") }, session.timeZone)
            ?: return Built(SiteState.RulesUnavailable)
        val signedOfflineLabel = engine.healthSafetySignedOfflineLabel() ?: return Built(SiteState.RulesUnavailable)
        val signerName = engine.rosterPersonName(session.user) ?: return Built(SiteState.RulesUnavailable)
        val stats = engine.healthSafetyHubStats(issues, signerRows, ramsRows.map { slim(it, RAMS_FIELDS) }, users.items, at) ?: return Built(SiteState.RulesUnavailable)
        val signerCopy = engine.toolboxSignerCopy() ?: return Built(SiteState.RulesUnavailable)
        val counts = HsSignatureCounts.perIssue(issues.map { it.text("id").orEmpty() }, signatures)
        val signerViews = signers(signatures, pictures, users.items) ?: return Built(SiteState.RulesUnavailable)
        val rowsByIssue = signatures.zip(pictures).groupBy { it.first.text("issueId").orEmpty() }
        val signersByIssue = signatures.indices.groupBy({ signatures[it].text("issueId").orEmpty() }, { signerViews[it] })
        val allIssues = issues.mapIndexed { index, issue ->
            val ramsId = issue.text("ramsDocumentId")
            val rams = ramsId?.let { ramsById[it] }
            val talk = issueTalks[index]
            val own = mine[index]
            val signed = own?.text("status") == HsSignatureCounts.SIGNED
            HsIssueView(
                id = issue.text("id").orEmpty(),
                title = titles[index],
                reference = talk?.text("id") ?: ramsId,
                trade = if (talk != null) tradeTexts[index] else rams?.text("trade"),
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
                    val picture = pictures[signatures.indexOfFirst { row -> row === it }]
                    HsSignatureView(
                        id = it.text("id").orEmpty(),
                        userId = it.text("userId").orEmpty(),
                        signed = signed,
                        signedAtMs = it.siteLong("signedAtMs"),
                        signedText = signedTexts[index].ifEmpty { null },
                        imageBase64 = picture.base64,
                        imagePath = picture.path,
                        others = ownRows.filter { row -> row !== it && row.text("issueId") == issue.text("id") }
                            .map { row -> OwnSignatureRow(row.text("id").orEmpty(), row.text("userId").orEmpty()) },
                        pendingSync = signed && docs.pendingWrites,
                        overdueText = assigned[issue.text("id").orEmpty()]?.takeIf { row -> row.state == ToolboxSignState.OVERDUE }?.stateText,
                    )
                },
                signatureCount = counts[index].total,
                signedCount = counts[index].signed,
                signers = signersByIssue[issue.text("id").orEmpty()].orEmpty(),
                recipientUserIds = (issue["recipientUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty(),
                overdueText = overdueLabel.takeIf { overdue[index] },
                talkPdf = talk?.takeIf { ramsId == null }?.let { HsTalkPdf.sent(it, issue, rowsByIssue[issue.text("id").orEmpty()].orEmpty()) },
                mayTakeBack = issue.text("id").orEmpty() !in refused,
            )
        }
        val ramsStatuses = engine.ramsDocumentStatuses(ramsRows.map { it.text("status").orEmpty() }) ?: return Built(SiteState.RulesUnavailable)
        val issueViews = allIssues.filter { it.id !in waitingIds }
        val viewById = allIssues.associateBy { it.id }
        val ramsViews = ramsRows.mapIndexed { index, row ->
            HsRamsView(
                id = row.text("id").orEmpty(),
                title = row.text("title").orEmpty(),
                trade = row.text("trade").orEmpty(),
                version = sitePlainNumber(row.siteNumber("version") ?: 1.0),
                status = ramsStatuses[index].text,
                active = ramsStatuses[index].active,
                uploadedAtMs = row.siteLong("uploadedAtMs"),
                uploadedText = momentTexts[issues.size + index].ifEmpty { null },
                fileName = row.text("fileName"),
                url = urls[index],
                uploadedTimeText = uploadTimes[index].ifEmpty { null },
                reviewText = momentTexts[issues.size + uploads.size + index].ifEmpty { null },
            )
        }
        val categoryTexts = engine.healthSafetyCategoryTexts(otherRows.map { it.text("category").orEmpty() }) ?: return Built(SiteState.RulesUnavailable)
        val issuableLabel = if (otherRows.isEmpty()) "" else engine.healthSafetyIssuableText() ?: return Built(SiteState.RulesUnavailable)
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
                uploadedTimeText = uploadTimes[ramsRows.size + index].ifEmpty { null },
                issuableToClient = (row["issuableToClient"] as? JsonPrimitive)?.booleanOrNull == true,
                categoryText = categoryTexts[index],
                issuableLabel = issuableLabel,
            )
        }
        val page = SiteState.Ready(
            HealthSafetyPage(
                SiteJob.find(jobs.jobsKindFirst(kind), jobId, kind), operativeMode, issueViews, ramsViews, otherViews,
                pendingMine = lists.openCount,
                signerName = signerName.ifEmpty { session.user.text("email")?.trim()?.ifEmpty { null } },
                signedOfflineLabel = signedOfflineLabel,
                stats = stats,
                signerCopy = signerCopy,
                scheduled = HsScheduledTalks(
                    waiting.title, waiting.emptyText,
                    waiting.rows.mapNotNull { row -> viewById[row.issueId]?.let { HsScheduledTalk(it, row.title, row.whenText, row.recipientsText) } },
                ),
                storedTalks = objectsOf(merged["talks"]),
                yourTalks = yourTalks,
                pdfPeople = users.items.map { slim(it, PDF_USER_FIELDS) },
                signatureImage = signatureImage,
                takeBack = takeBack,
                serverCopy = docs.serverAnswered && !docs.pendingWrites && !docs.failed,
            ),
            offline = docs.failed || jobs.failedSources > 0,
            unread = docs.unread,
        )
        return Built(page, issues.filter { it.text("id").orEmpty() in waitingIds }.mapNotNull { it.siteLong("publishAtMs") }.minOrNull())
    }

    /** Every id this person goes by: the viewer's `personIdSet` answer plus the sign-in uid (iOS `myIdKeys`). */
    private fun ownIds(viewer: JsonObject): List<String> =
        (viewer["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty() + session.uid

    /** The signature rows that are this person's, under any id they go by (`normalizeDocumentId` both sides). Null without an answer. */
    private suspend fun ownRows(signatures: List<JsonObject>, ownIds: List<String>): List<JsonObject>? {
        val keys = engine.normalizeDocumentIds(ownIds + signatures.map { it.text("userId").orEmpty() }) ?: return null
        val own = keys.take(ownIds.size).filter { it.isNotEmpty() }.toSet()
        return signatures.filterIndexed { index, _ -> keys[ownIds.size + index] in own }
    }

    /** The built-in talks behind [talkIds], each asked for once: the library is inside the packed script and never changes. */
    private suspend fun libraryTalks(talkIds: List<String>): List<JsonObject>? {
        val ids = talkIds.distinct()
        val missing = ids.filterNot(builtIn::containsKey)
        val found = engine.toolboxLibraryTalks(missing) ?: return null
        missing.forEachIndexed { index, id -> builtIn[id] = found[index] }
        return ids.mapNotNull { builtIn[it]?.value }
    }

    private val builtIn = ConcurrentHashMap<String, Maybe<JsonObject>>()

    /**
     * The person's talks week by week. The rulebook lists one week an answer: the newest is in [lists] already, and each
     * other chip's week is asked for with the person's own rows only, so choosing a chip never waits.
     */
    private suspend fun yourTalks(lists: ToolboxSignerLists, issues: List<JsonObject>, signerRows: List<JsonObject>, ownIds: List<String>, at: Long): HsYourTalks? {
        val first = lists.rows.map { it.issueId }
        val others = lists.weeks.map { it.dayKey } - setOfNotNull(lists.weekDayKey)
        val own = lists.assigned.map { it.issueId }.toSet()
        val ownRows = lists.assigned.map { it.signatureId to it.signatureUserId }.toSet()
        val answers = engine.toolboxTalksToSignInWeeks(
            issues.filter { it.text("id").orEmpty() in own }.map { slim(it, ISSUE_WEEK_FIELDS) },
            signerRows.filter { (it.text("id").orEmpty().trim() to it.text("userId")) in ownRows },
            ownIds, others, at, session.timeZone,
        ) ?: return null
        val byWeek = others.zip(answers).toMap()
        return HsYourTalks(
            lists.title, lists.emptyTitle, lists.emptyMessage,
            lists.weeks.map { HsTalkWeek(it.dayKey, it.label, byWeek[it.dayKey] ?: first) }, lists.weekDayKey, first,
        )
    }

    /**
     * Each signature row as the tracking page shows it (iOS `HSTrackIssueView`): the signer found on the organisation's
     * roster by id (`normalizeDocumentId` both sides; iOS compares the stored ids), named and traded by the rulebook,
     * and the signed day in the organisation zone. Null when the engine had no answer.
     */
    private suspend fun signers(signatures: List<JsonObject>, pictures: List<HealthSafetySignaturePicture>, roster: List<JsonObject>): List<HsSignerView>? {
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
        // Somebody no longer on the list has no name here: the rulebook's word for them, never their id.
        val someone = if (people.any { it == null }) engine.textConstant("NOTICE_PERSON_UNKNOWN_NAME") ?: return null else ""
        val signedTexts = engine.dayAndTimeTextEach(signatures.map { it.siteNumber("signedAtMs") }, session.timeZone) ?: return null
        return signatures.mapIndexed { index, row ->
            val person = people[index]
            val signed = row.text("status") == HsSignatureCounts.SIGNED
            HsSignerView(
                userId = userIds[index],
                name = person?.let { names[it]?.trim()?.ifEmpty { null } ?: it.text("email")?.trim()?.ifEmpty { null } ?: userIds[index] } ?: someone,
                trade = person?.let { tradeOf[it] }.orEmpty(),
                signed = signed,
                signedText = if (signed) signedTexts[index].ifEmpty { null } else null,
                signedAtMs = if (signed) row.siteLong("signedAtMs") else null,
                imageBase64 = pictures[index].base64,
                imagePath = pictures[index].path,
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

/** [row] with only [fields]: what a rulebook function reads of it, so signature images and key points never cross the bridge. */
private fun slim(row: JsonObject, fields: Set<String>) = JsonObject(row.filterKeys { it in fields })

// What `toolboxTalkSigning.ts` reads of each row (`ToolboxTalkRow`, `ToolboxSignatureRow`, `ToolboxIssueRow`, `ToolboxRamsRow`).
private val TALK_FIELDS = setOf("id", "title", "isGeneral", "trades", "fileURL")
private val PDF_TALK_FIELDS = setOf("id", "referenceCode", "title", "isGeneral", "trades", "purpose", "keyPoints", "status", "version")
private val PDF_SIGNATURE_FIELDS = setOf("id", "userId", "status", "signedAtMs")
private val PDF_USER_FIELDS = setOf("id", "firstName", "surname", "email", "tradeTypePreset", "tradeTypeCustom")
private val SIGNER_FIELDS = setOf("id", "issueId", "userId", "status")
private val ISSUE_NAME_FIELDS = setOf("id", "talkId", "ramsDocumentId")
private val ISSUE_WEEK_FIELDS = setOf("id", "status", "weekCommencingMs", "issuedAtMs", "publishAtMs", "ramsDocumentId")
private val RAMS_FIELDS = setOf("id", "title", "trade")

private fun objectsOf(value: kotlinx.serialization.json.JsonElement?) = JsonArray((value as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty())

private fun listOfArray(value: kotlinx.serialization.json.JsonElement?) = (value as? JsonArray)?.toList().orEmpty()

/**
 * "N of M operatives signed" on one issue's card: counts of the rulebook reader's signature rows
 * (`parseHealthSafetyDocument`'s folded `signatures`, each `status` already `normalizeHSSignatureStatus`'s `pending` or
 * `signed`). Counting only: who signed is the reader's answer, and the job's own counts are the rulebook's
 * (`healthSafetyHubStats`).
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
