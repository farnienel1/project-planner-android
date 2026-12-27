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
import us.projectplanner.android.rulebook.VariationTrackerText
import us.projectplanner.android.rulebook.canRenumberVariations
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.isJobManager
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.variationDateTextEach
import us.projectplanner.android.rulebook.variationHoursText
import us.projectplanner.android.rulebook.variationPinnedMoveTextEach
import us.projectplanner.android.rulebook.variationRenumberPlan
import us.projectplanner.android.rulebook.variationReopenedMessage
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
 * A job's variation tracker (RULEBOOK §22): the stored order and numbers, the order lock and who may change them. iOS:
 * `VariationTrackerView` over `VariationStore`'s variations and `observeVariationTracker`.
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
    /** The hours as the rulebook writes them (`variationHoursText`). */
    val hours: String,
    val materials: Int,
    val evidence: Int,
    /** `VARIATION_ORDER_LOCKED_MESSAGE`. */
    val lockedMessage: String,
    /** `VARIATION_UNLOCK_ORDER_BUTTON_LABEL`. */
    val unlockLabel: String,
    /** `VARIATION_TRACKER_NUMBER_NOTE`. */
    val numberNote: String,
    /** What a new order or number is worked out from; null when the person may not reorder ([canReorder]) or the tracker's settings were not read yet. */
    val base: VariationTrackerBase? = null,
    /** The tracker's number form (`parseVariationTrackerDocument` `prefix`, `padding`). */
    val prefix: String = "",
    val padding: Int = 0,
    val labels: VariationTrackerLabels = VariationTrackerLabels("", "", ""),
) {
    /** The open variations in the tracker's order: the ones that move. */
    val openIds: List<String> get() = rows.filterNot { it.pinned }.map { it.id }
}

/** `VARIATION_REOPEN_BUTTON_LABEL`, `VARIATION_NUMBER_CHANGE_BUTTON_LABEL` and `VARIATION_NUMBER_REUSE_CONFIRM_BUTTON_LABEL`. */
data class VariationTrackerLabels(val reopen: String, val changeNumber: String, val useAgain: String)

/**
 * Builds the Tracker page from what [VariationsData] already read (iOS `VariationTrackerView`). Every decision is the
 * rulebook's: who may reorder (`isJobManager`, then `canRenumberVariations`, iOS `UserStore.canRenumberVariations(on:)`),
 * the stored order and numbers (`variationRenumberPlan` over every stored variation, removed ones included, with no new
 * order, iOS `planRows`), the pinned text (`variationPinnedMoveText`), the lock date (`variationDateText`) and the words.
 */
class VariationTrackerBuilder(private val engine: RulebookEngine, private val timeZone: String) {
    /**
     * [kind] is the job's collection; [viewer] the job-access viewer (`OrganizationData.viewer`), [role] its role; [jobs] `OrganizationData.jobs`
     * (the job is the one of [kind]: a small work whose id a project has too is managed by its own managers, iOS
     * `VariationsListView` `project`); [managers] the `managers` catalogue; [merged] every variation of the job
     * (`mergeVariationSources`), [live] those not removed; [trackerRow] `parseVariationTrackerDocument`'s answer;
     * [listTotals] `variationListTotals(live)`. Null when the engine did not answer.
     */
    suspend fun build(
        jobId: String,
        kind: String,
        viewer: JsonObject,
        role: JsonObject,
        jobs: Live.Rows,
        managers: List<JsonObject>,
        merged: List<JsonObject>,
        live: List<JsonObject>,
        trackerRow: JsonObject,
        listTotals: JsonObject,
    ): VariationTracker? {
        // iOS passes the job itself (`Project`); without it the tracker is read only (`canReorder` false).
        val jobRow = SiteJob.row(jobs.jobsKindFirst(kind), jobId)
        val managesJob = if (jobRow == null) false else {
            val catalogue = managers.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }
            engine.isJobManager(viewer, jobRow, catalogue) ?: return null
        }
        val canReorder = jobRow != null && engine.canRenumberVariations(role, managesJob) ?: return null
        val orderLocked = trackerRow.flag("orderLocked") ?: return null
        val prefix = trackerRow.text("prefix") ?: return null
        val padding = trackerRow.siteNumber("padding")?.toInt() ?: return null
        val plan = engine.variationRenumberPlan(merged, prefix, padding, orderLocked)?.rows ?: return null
        // iOS shows the plan's rows of the variations not removed (`byId` over `liveVariations`).
        val byId = live.associateBy { it.text("id").orEmpty().lowercase() }
        val shown = plan.mapNotNull { row -> byId[row.id.lowercase()]?.let { row to it } }
        val pinnedTexts = if (canReorder) {
            // iOS passes `canEditVariation`: whoever may see variations may set a status, so everyone on this page may reopen.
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
            hours = engine.variationHoursText(listTotals.siteNumber("labourHours") ?: 0.0) ?: return null,
            materials = (listTotals.siteNumber("materialsCount") ?: 0.0).toInt(),
            evidence = (listTotals.siteNumber("evidenceCount") ?: 0.0).toInt(),
            lockedMessage = engine.textConstant(VariationTrackerText.ORDER_LOCKED_MESSAGE) ?: return null,
            unlockLabel = engine.textConstant(VariationTrackerText.UNLOCK_ORDER_BUTTON_LABEL) ?: return null,
            numberNote = engine.textConstant(VariationTrackerText.NUMBER_NOTE) ?: return null,
            base = if (!canReorder) null else {
                val storedName = merged.firstNotNullOfOrNull { row -> row.text("parentName")?.takeIf { it.isNotBlank() } }
                VariationTrackerBase(VariationJob(jobId, kind, storedName.orEmpty()), merged, role, managesJob)
            },
            prefix = prefix,
            padding = padding,
            labels = VariationTrackerLabels(
                reopen = engine.textConstant(VariationTrackerText.REOPEN_BUTTON_LABEL) ?: return null,
                changeNumber = engine.textConstant(VariationTrackerText.CHANGE_NUMBER_BUTTON_LABEL) ?: return null,
                useAgain = engine.textConstant(VariationTrackerText.USE_AGAIN_BUTTON_LABEL) ?: return null,
            ),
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
     * The server refused it or it could not run; [message] is why in plain words.
     * Null when the writer refused the write before sending it: the screen words it.
     */
    data class Failed(val message: String?) : TrackerUnlockResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : TrackerUnlockResult
}

/** The Tracker page's changes, as its controller uses them (a fake in its tests). */
interface VariationTrackerSaving {
    suspend fun unlockOrder(jobId: String): TrackerUnlockResult

    /** The rows as [order] (the open ids) would leave them, numbers included; null without an answer. Nothing is written. */
    suspend fun preview(tracker: VariationTracker, order: List<String>): List<VariationTrackerRow>?

    suspend fun saveOrder(base: VariationTrackerBase, order: List<String>): TrackerChange

    suspend fun changeNumber(base: VariationTrackerBase, variationId: String, typed: String, confirmed: Boolean): TrackerChange

    /** A Submitted or Closed variation back to Open (the status control's write). */
    suspend fun reopen(row: VariationTrackerRow): TrackerChange
}

/**
 * The Tracker page's writes. A new order and a new number are [VariationRenumbering]'s, Reopen is [VariationSaving]'s
 * status change (iOS `VariationTrackerView.reopen`), each online only.
 *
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
    private val renumbering: VariationRenumbering,
    private val variations: VariationSaving,
    /** The page's job, for Reopen on a variation that is only in the older settings copies. */
    private val jobId: String? = null,
) : VariationTrackerSaving {
    /** `offlineAvailability('variations.renumber')` with the connection now. */
    suspend fun gate(): ActionGate = gate.gate(OFFLINE_ACTION, online.value)

    override suspend fun preview(tracker: VariationTracker, order: List<String>): List<VariationTrackerRow>? {
        val base = tracker.base ?: return null
        val plan = engine.variationRenumberPlan(base.rows, tracker.prefix, tracker.padding, tracker.orderLocked, order) ?: return null
        val byId = tracker.rows.associateBy { it.id.lowercase() }
        return plan.rows.mapNotNull { row -> byId[row.id.lowercase()]?.copy(number = row.to) }
    }

    override suspend fun saveOrder(base: VariationTrackerBase, order: List<String>): TrackerChange =
        blocked() ?: renumbering.saveOrder(base, order)

    override suspend fun changeNumber(base: VariationTrackerBase, variationId: String, typed: String, confirmed: Boolean): TrackerChange =
        blocked() ?: renumbering.changeNumber(base, variationId, typed, confirmed)

    override suspend fun reopen(row: VariationTrackerRow): TrackerChange {
        blocked()?.let { return it }
        val done = engine.variationReopenedMessage(row.number) ?: return TrackerChange.RulesUnavailable
        return when (val result = variations.setStatus(session, row.id, "open", jobId)) {
            is VariationSave.Saved -> TrackerChange.Saved(listOfNotNull(done, result.copyNote).joinToString(" "), copiesFailed = result.copyNote != null)
            VariationSave.Unchanged -> TrackerChange.Unchanged
            is VariationSave.Offline -> TrackerChange.NotSaved(result.message)
            is VariationSave.Refused -> TrackerChange.NotSaved(result.message)
            is VariationSave.Failed -> TrackerChange.NotSaved(result.message)
            VariationSave.NoName -> TrackerChange.NoName
            VariationSave.RulesUnavailable -> TrackerChange.RulesUnavailable
        }
    }

    private suspend fun blocked(): TrackerChange? = when (val g = gate()) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> TrackerChange.NotSaved(g.message)
        ActionGate.RulesUnavailable -> TrackerChange.RulesUnavailable
    }

    override suspend fun unlockOrder(jobId: String): TrackerUnlockResult {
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
            is TransactionResult.Failed -> TrackerUnlockResult.Failed(engine.failureWords(NotSaved.TRACKER_UNLOCK, result))
        }
    }

    companion object {
        /** iOS `UnlistedOfflineAction.renumberVariations` (`OfflinePolicy.swift`); not in the offline matrix, so online only. */
        const val OFFLINE_ACTION = "variations.renumber"
    }
}
