package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.rulebook.TimesheetLineAmount
import us.projectplanner.android.rulebook.canEditTimesheetEntry
import us.projectplanner.android.rulebook.claimEvidenceCountText
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.priceWorkJobNumberText
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetEntryChangeWarning
import us.projectplanner.android.rulebook.timesheetEntryEffectiveAmount
import us.projectplanner.android.rulebook.timesheetEntryStartDayKey
import us.projectplanner.android.rulebook.timesheetLateExtraLabel
import us.projectplanner.android.rulebook.timesheetLateExtraSignedAmount
import us.projectplanner.android.rulebook.timesheetLineAmountsShown
import us.projectplanner.android.rulebook.timesheetOwnerCanAddExtras
import us.projectplanner.android.rulebook.timesheetOwnerCanAddLateExtras

/** One late extra on the person's own sheet: price work or an expense added after the line manager signed. */
data class LateExtraRow(
    val ref: OwnEntryRef,
    val title: String,
    /** Price work: `priceWorkJobNumberText` ("—" for none); an expense: its job number as stored, '' for none. */
    val jobNumber: String,
    val evidenceCount: String,
    /** `timesheetLateExtraLabel`, with the amount the signed copy still pays when it changed since it was approved. */
    val label: String?,
    /** `approved`, `declined`, `pending` or `ignored`. */
    val state: String,
    /** `timesheetLineAmountShown`: the amount entered, or what the line manager's decision pays with the old one beside it. */
    val amount: String,
    val amountWas: String?,
    /** `pending`, `approved`, `declined` or `edited`. */
    val decision: String,
    /** False for a later row with an earlier row's id (the rulebook ignores it): Edit and Delete would change the first one. */
    val actionable: Boolean = true,
)

/** What the Edit form of one entry opens with. */
data class OwnEntryStart(val input: OwnEntryInput, val evidence: List<JsonObject>)

/** What the person may change on their own sheet, and the rulebook's words around it. */
data class OwnSheetEntries(
    val request: OwnEntriesRequest,
    /** `timesheetOwnerCanAddExtras`: price work and expenses may be added. */
    val mayAdd: Boolean,
    /** `timesheetOwnerCanAddLateExtras`: from the line manager's signature until the export, a late extra instead. */
    val mayAddLate: Boolean,
    /** `canEditTimesheetEntry`: Edit and Delete on an entry. */
    val mayEdit: Boolean,
    /** Why neither may be added, in the rulebook's words; null when one may. */
    val lockedMessage: String?,
    /** `timesheetEntryChangeWarning`: the question before a change that takes a signature off; null when none goes. */
    val changeWarning: String?,
    val words: OwnEntryWords,
    val late: List<LateExtraRow>,
    /** The form's start for each entry on the sheet, its evidence included. */
    val starts: Map<OwnEntryRef, OwnEntryStart>,
    val form: OwnEntryFormData,
)

/** The rulebook's words for the entries' buttons and questions. */
data class OwnEntryWords(
    /** `TIMESHEET_LATE_EXTRA_ADD_CONFIRM_MESSAGE`. */
    val lateConfirm: String,
    /** `TIMESHEET_ENTRY_DELETE_CONFIRM_MESSAGE`. */
    val deleteConfirm: String,
    val edit: String,
    val delete: String,
    /** `CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE`: an older expense stored a receipt's name and no file. */
    val legacyReceipt: String,
)

/** What the Add / Edit form asks the rulebook with: who offers a name, the jobs, and where a new entry's day starts. */
data class OwnEntryFormData(
    /** The person and everyone, each with the organisation they were read in (iOS `PayeClaimPeople.approverRow`). */
    val person: JsonObject,
    val roster: List<JsonObject>,
    /** `{ jobNumber, siteName }` of every job, for the job numbers offered. */
    val jobs: List<JsonObject>,
    /** Today in the organisation's zone. */
    val today: String,
    /** The day a new entry starts on (`timesheetEntryStartDayKey`): one that counts on the sheet it is added to. */
    val startDay: String = today,
)

/**
 * Works out [OwnSheetEntries] for the sheet on the page (parity A65; iOS `MyTimesheetView`'s entry cards, "Added after
 * sign-off" and "Add to this timesheet"). Every permission, word and amount is the rulebook's. Null: no answer.
 */
class OwnSheetEntriesBuilder(private val engine: RulebookEngine, private val timeZone: String) {

    /**
     * [sheet] is `timesheetLoadedSheet`'s answer; [days] the days of its pay run that count for the person
     * (`timesheetDaysForPerson`, as [OwnTimesheetLabour.days] asks it); [money] formats an amount (null: no answer).
     */
    suspend fun build(request: OwnEntriesRequest, sheet: JsonObject, form: OwnEntryFormData, days: List<String>, money: suspend (Double) -> String?): OwnSheetEntries? {
        val add = engine.timesheetOwnerCanAddExtras(sheet, request.selfSigned) ?: return null
        val late = engine.timesheetOwnerCanAddLateExtras(sheet, request.selfSigned) ?: return null
        val edit = engine.canEditTimesheetEntry(sheet, viewerIsOwner = true, selfSigned = request.selfSigned) ?: return null
        val warning = (engine.timesheetEntryChangeWarning(sheet, request.selfSigned) ?: return null).value
        suspend fun words(name: String) = engine.textConstant(name)
        val lateRows = rows(sheet, TimesheetAmountEditLists.LATE_EXTRAS)
        val starts = buildMap {
            for ((kind, list) in listOf(TimesheetEntryKinds.PRICE_WORK to TimesheetAmountEditLists.PRICE_WORK, TimesheetEntryKinds.EXPENSE to TimesheetAmountEditLists.EXPENSES)) {
                for (row in rows(sheet, list)) first(OwnEntryRef(kind, row.text("id").orEmpty())) { start(row, kind) ?: return null }
            }
            for (row in lateRows) lateRef(row).let { ref -> first(ref) { start(row, ref.kind) ?: return null } }
        }
        return OwnSheetEntries(
            request = request.copy(warned = warning != null),
            mayAdd = add.allowed,
            mayAddLate = late.allowed,
            mayEdit = edit.allowed,
            // iOS: the late extras' reason first (an exported sheet), else the entries'.
            lockedMessage = if (add.allowed || late.allowed) null else late.message ?: add.message,
            changeWarning = warning,
            words = OwnEntryWords(
                lateConfirm = words("TIMESHEET_LATE_EXTRA_ADD_CONFIRM_MESSAGE") ?: return null,
                deleteConfirm = words("TIMESHEET_ENTRY_DELETE_CONFIRM_MESSAGE") ?: return null,
                edit = words("TIMESHEET_ENTRY_EDIT_LABEL") ?: return null,
                delete = words("TIMESHEET_ENTRY_DELETE_LABEL") ?: return null,
                legacyReceipt = words("CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE") ?: return null,
            ),
            late = lateRows.mapIndexed { i, row ->
                val first = lateRows.indexOfFirst { it.text("id") == row.text("id") } == i
                (lateRow(sheet, row, money) ?: return null).copy(actionable = first)
            },
            starts = starts,
            form = form.copy(startDay = engine.timesheetEntryStartDayKey(form.today, days) ?: return null),
        )
    }

    /** Two stored entries may share an id: Edit and Delete act on the first, as iOS. */
    private inline fun MutableMap<OwnEntryRef, OwnEntryStart>.first(ref: OwnEntryRef, start: () -> OwnEntryStart) {
        if (ref !in this) put(ref, start())
    }

    private fun rows(sheet: JsonObject, list: String): List<JsonObject> = (sheet[list] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun lateRef(row: JsonObject) = OwnEntryRef(row.text("kind").orEmpty(), row.text("id").orEmpty(), late = true)

    private suspend fun start(row: JsonObject, kind: String): OwnEntryStart? {
        suspend fun day(field: String): String? = row.text(field)?.let { engine.dayKeyInOrganizationZone(it, timeZone) }
        val priceWork = kind == TimesheetEntryKinds.PRICE_WORK
        return OwnEntryStart(
            OwnEntryInput(
                title = row.text("title").orEmpty(),
                details = row.text("details").orEmpty(),
                jobNumber = row.text("jobNumber").orEmpty(),
                // The stored number as text, as the rulebook reads a typed amount.
                amount = (row["amount"] as? JsonPrimitive)?.content.orEmpty(),
                dateKey = day(if (priceWork) "startDate" else "date") ?: return null,
                endDateKey = if (priceWork && row.text("endDate") != null) day("endDate") ?: return null else null,
                agreedManagerName = row.text("agreedManagerName").orEmpty(),
                receiptName = row.text("receiptName"),
                storedAmount = (row["amount"] as? JsonPrimitive)?.doubleOrNull,
            ),
            rows(row, "evidence"),
        )
    }

    private suspend fun lateRow(sheet: JsonObject, row: JsonObject, money: suspend (Double) -> String?): LateExtraRow? {
        val ref = lateRef(row)
        val state = row.text("lateState") ?: return null
        val reason = row.text("lateReason")
        val decision = row.text("managerDecision") ?: return null
        val amount = (row["amount"] as? JsonPrimitive)?.doubleOrNull ?: return null
        val paid = engine.timesheetEntryEffectiveAmount(decision, (row["managerRevisedAmount"] as? JsonPrimitive)?.doubleOrNull, amount) ?: return null
        val shown = engine.timesheetLineAmountsShown(listOf(TimesheetLineAmount(amount, paid, decision)), decisionsApply = true)?.single() ?: return null
        val label = (engine.timesheetLateExtraLabel(state, reason) ?: return null).value
        // Changed since it was approved: the amount the signed copy still pays (iOS `lateExtraLabelText`), never £0.
        val signed = if (state == "pending" && reason == "stale-review") {
            (engine.timesheetLateExtraSignedAmount(sheet, ref.id) ?: return null).value?.let { money(it) ?: return null }
        } else null
        val job = row.text("jobNumber").orEmpty()
        return LateExtraRow(
            ref = ref,
            title = row.text("title").orEmpty(),
            jobNumber = if (ref.kind == TimesheetEntryKinds.PRICE_WORK) engine.priceWorkJobNumberText(job) ?: return null else job,
            evidenceCount = engine.claimEvidenceCountText(rows(row, "evidence").size) ?: return null,
            label = if (signed == null) label else label?.let { "$it · $signed" },
            state = state,
            amount = money(shown.amount) ?: return null,
            amountWas = shown.was?.let { money(it) ?: return null },
            decision = decision,
        )
    }
}
