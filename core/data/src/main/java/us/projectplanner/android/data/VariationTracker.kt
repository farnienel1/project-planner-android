package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.VariationNumbering
import us.projectplanner.android.rulebook.VariationTrackerText
import us.projectplanner.android.rulebook.canRenumberVariations
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.isJobManager
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.variationDateTextEach
import us.projectplanner.android.rulebook.variationPinnedMoveTextEach
import us.projectplanner.android.rulebook.variationRenumberInput
import us.projectplanner.android.rulebook.variationRenumberPlan
import us.projectplanner.android.rulebook.variationTrackerUnlockOrderFields

/**
 * One row of the Tracker page: `variationRenumberPlan`'s place and number of a variation not removed. [pinnedText] is
 * `variationPinnedMoveText(row)` for a Submitted or Closed row, shown when someone who may reorder taps it.
 */
data class VariationTrackerRow(
    val id: String,
    /** The plan's number (`to`), else the stored `voNumber`. */
    val number: String,
    /** `variationIsPinned` as the plan gives it: Submitted and Closed keep their numbers and places. */
    val pinned: Boolean,
    val status: String,
    val heading: String,
    val pinnedText: String?,
)

/**
 * A job's variation tracker (RULEBOOK §22): the stored order and numbers, the order lock and who may unlock it. iOS:
 * `VariationTrackerView` (its read side) over `VariationStore`'s variations and `observeVariationTracker`.
 */
data class VariationTracker(
    /** The job's row is loaded. Without it the iPhone shows the tracker read only, with its "Read-only tracker…" words. */
    val jobLoaded: Boolean,
    /** `canRenumberVariations(role, { managesJob: isJobManager(viewer, job, managers) })`; false when the job is not loaded. */
    val canReorder: Boolean,
    /** `parseVariationTrackerDocument(...).orderLocked`. */
    val orderLocked: Boolean,
    /** `orderLockedByName`, "" when not stored. */
    val lockedByName: String,
    /** `variationDateText(orderLockedAt)` in the organisation zone, "" when not stored. */
    val lockedOn: String,
    /** `variationRenumberPlan(...).rows`, with each variation's status and heading. */
    val rows: List<VariationTrackerRow>,
    /** `variationListTotals`: count, hours, material lines and evidence files of the variations not removed. */
    val count: Int,
    val hours: Double,
    val materials: Int,
    val evidence: Int,
    /** `VARIATION_ORDER_LOCKED_MESSAGE`. */
    val lockedMessage: String,
    /** `VARIATION_UNLOCK_ORDER_BUTTON_LABEL`. */
    val unlockLabel: String,
    /** `VARIATION_TRACKER_NUMBER_NOTE`. */
    val numberNote: String,
    /** Every variation of the job as read, removed ones included: what a new order or number is worked out from. */
    val variations: List<JsonObject> = emptyList(),
    /** The tracker's `prefix`, `padding` and `orderLocked`. */
    val numbering: VariationNumbering? = null,
    /** The viewer's role and `isJobManager`, as `variationNumberChangeChoice` takes them. */
    val role: JsonObject = JsonObject(emptyMap()),
    val managesJob: Boolean = false,
) {
    /** The Open variations in the tracker's order: the ones that move (iOS `storedOpenIds`). */
    val openIds: List<String> get() = rows.filterNot { it.pinned }.map { it.id }
}

/**
 * [tracker]'s rows with its Open variations in [order], numbered as saving that order would number them
 * (`variationRenumberPlan`; iOS `planRows` while dragging). Null without a rulebook answer.
 */
suspend fun RulebookEngine.reorderedRows(tracker: VariationTracker, order: List<String>): List<VariationTrackerRow>? {
    val numbering = tracker.numbering ?: return null
    val plan = variationRenumberPlan(tracker.variations.map(::variationRenumberInput), numbering.prefix, numbering.padding, numbering.orderLocked, order) ?: return null
    val byId = tracker.rows.associateBy { it.id.lowercase() }
    return plan.rows.mapNotNull { row -> byId[row.id.lowercase()]?.let { it.copy(number = row.to.ifEmpty { it.number }, pinned = row.pinned) } }
}

/**
 * Builds the Tracker page from what [VariationsData] already read (iOS `VariationTrackerView`). Every decision is the
 * rulebook's: who may reorder (`isJobManager`, then `canRenumberVariations`, iOS `UserStore.canRenumberVariations(on:)`),
 * the stored order and numbers (`variationRenumberPlan` over every stored variation, removed ones included, with no new
 * order, iOS `planRows`), the pinned text (`variationPinnedMoveText`), the lock date (`variationDateText`) and the words.
 */
class VariationTrackerBuilder(private val engine: RulebookEngine, private val timeZone: String) {
    /**
     * [viewer] is the job-access viewer (`OrganizationData.viewer`), [role] its role; [jobs] the organisation's jobs as
     * read; [managers] the `managers` catalogue; [merged] every variation of the job
     * (`mergeVariationSources`), [live] those not removed; [trackerRow] `parseVariationTrackerDocument`'s answer;
     * [listTotals] `variationListTotals(live)`. Null when the engine did not answer.
     */
    suspend fun build(
        jobId: String,
        viewer: JsonObject,
        role: JsonObject,
        jobs: List<JsonObject>,
        managers: List<JsonObject>,
        merged: List<JsonObject>,
        live: List<JsonObject>,
        trackerRow: JsonObject,
        listTotals: JsonObject,
    ): VariationTracker? {
        // iOS passes the job itself (`Project`); without it the tracker is read only (`canReorder` false).
        val jobRow = SiteJob.row(jobs, jobId)
        val managesJob = if (jobRow == null) false else {
            val catalogue = managers.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }
            engine.isJobManager(viewer, jobRow, catalogue) ?: return null
        }
        val canReorder = if (jobRow == null) false else engine.canRenumberVariations(role, managesJob) ?: return null
        val numbering = variationNumbering(trackerRow) ?: return null
        val orderLocked = numbering.orderLocked
        val plan = engine.variationRenumberPlan(merged.map(::variationRenumberInput), numbering.prefix, numbering.padding, orderLocked)?.rows ?: return null
        // iOS shows the plan's rows of the variations not removed (`byId` over `liveVariations`).
        val byId = live.associateBy { it.text("id").orEmpty().lowercase() }
        val shown = plan.mapNotNull { row -> byId[row.id.lowercase()]?.let { row to it } }
        val pinnedTexts = if (canReorder) {
            // iOS `mayReopen: canEditVariation`: who may change a status is who sees variations (`canSeeVariations`), and
            // this page is built for nobody else.
            engine.variationPinnedMoveTextEach(shown.filter { it.first.pinned }.map { it.second }, mayReopen = true) ?: return null
        } else emptyList()
        var pinnedAt = 0
        val rows = shown.map { (row, variation) ->
            VariationTrackerRow(
                id = row.id,
                number = row.to.ifEmpty { variation.text("voNumber").orEmpty() },
                pinned = row.pinned,
                status = variation.text("status").orEmpty(),
                heading = variation.text("heading").orEmpty(),
                pinnedText = if (row.pinned && canReorder) pinnedTexts[pinnedAt++] else null,
            )
        }
        val lockedOn = if (orderLocked) {
            engine.variationDateTextEach(listOf(trackerRow.siteNumber("orderLockedAtMs")), timeZone)?.singleOrNull() ?: return null
        } else ""
        return VariationTracker(
            jobLoaded = jobRow != null,
            canReorder = canReorder,
            orderLocked = orderLocked,
            lockedByName = trackerRow.text("orderLockedByName").orEmpty(),
            lockedOn = lockedOn,
            rows = rows,
            count = (listTotals.siteNumber("count") ?: 0.0).toInt(),
            hours = listTotals.siteNumber("labourHours") ?: 0.0,
            materials = (listTotals.siteNumber("materialsCount") ?: 0.0).toInt(),
            evidence = (listTotals.siteNumber("evidenceCount") ?: 0.0).toInt(),
            lockedMessage = engine.textConstant(VariationTrackerText.ORDER_LOCKED_MESSAGE) ?: return null,
            unlockLabel = engine.textConstant(VariationTrackerText.UNLOCK_ORDER_BUTTON_LABEL) ?: return null,
            numberNote = engine.textConstant(VariationTrackerText.NUMBER_NOTE) ?: return null,
            variations = merged,
            numbering = numbering,
            role = role,
            managesJob = managesJob,
        )
    }
}

/** What Unlock order came to. */
sealed interface TrackerUnlockResult {
    /** Done (or there was nothing to clear, as on iOS); [message] is `VARIATION_ORDER_UNLOCKED_MESSAGE`. */
    data class Unlocked(val message: String) : TrackerUnlockResult

    /** Offline: the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`; nothing was written. */
    data class OnlineOnly(val message: String) : TrackerUnlockResult

    /**
     * The server refused it or it could not run; [message] is Firestore's, shown as iOS shows `error.localizedDescription`.
     * Null when the writer refused the write before sending it: the screen words it.
     */
    data class Failed(val message: String?) : TrackerUnlockResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : TrackerUnlockResult
}

/**
 * Unlock order on the Tracker page (iOS `VariationTrackerView.unlockOrder` → `FirebaseBackend.unlockVariationTrackerOrder`
 * / `runVariationTrackerUnlock`): online only (`offlineAvailability('variations.renumber')`, iOS
 * `UnlistedOfflineAction.renumberVariations`), then ONE transaction reads `variationTrackers/{jobId}` and writes exactly
 * `variationTrackerWriteFields(stored, { kind: 'unlockOrder' })` as a partial update with `writeMetadataFields(uid,
 * 'android')`. Nothing is written when the document is missing or not locked. The screen offers it only to people
 * `canRenumberVariations` allows; the security rules decide the write.
 */
class VariationTrackerActions(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val session: Session,
) {
    /** `offlineAvailability('variations.renumber')` with the connection now. */
    suspend fun gate(): ActionGate = gate.gate(OFFLINE_ACTION, online.value)

    suspend fun unlockOrder(jobId: String): TrackerUnlockResult {
        when (val g = gate()) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return TrackerUnlockResult.OnlineOnly(g.message)
            ActionGate.RulesUnavailable -> return TrackerUnlockResult.RulesUnavailable
        }
        val done = engine.textConstant(VariationTrackerText.ORDER_UNLOCKED_MESSAGE) ?: return TrackerUnlockResult.RulesUnavailable
        val path = siteDocumentPath(session.organizationId, "variationTrackers", jobId)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            // iOS: a missing tracker document writes nothing.
            val stored = read(path) ?: return@transaction Unit
            val answer = engine.variationTrackerUnlockOrderFields(stored) ?: noAnswer()
            val fields = answer.value ?: return@transaction Unit
            update(path, RulebookWrite.fromAnswer(fields) ?: noAnswer(), withMetadata = true)
        }
        return when (result) {
            is TransactionResult.Committed -> TrackerUnlockResult.Unlocked(done)
            TransactionResult.RulesUnavailable -> TrackerUnlockResult.RulesUnavailable
            TransactionResult.NotAllowed -> TrackerUnlockResult.Failed(null)
            is TransactionResult.Failed -> TrackerUnlockResult.Failed(result.message)
        }
    }

    companion object {
        /** iOS `UnlistedOfflineAction.renumberVariations` (`OfflinePolicy.swift`); not in the offline matrix, so online only. */
        const val OFFLINE_ACTION = "variations.renumber"
    }
}
