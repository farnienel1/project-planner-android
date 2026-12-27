package us.projectplanner.android.ui.pay.claims

import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.ClaimOutcome
import us.projectplanner.android.data.OwnEntriesRequest
import us.projectplanner.android.data.OwnEntryFormData
import us.projectplanner.android.data.OwnEntryInput
import us.projectplanner.android.data.OwnEntryOutcome
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.data.OwnEntryStart
import us.projectplanner.android.data.OwnTimesheetEntriesSaver
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TimesheetEntryKinds
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.ownEntryDraft
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.agreedManagerSuggestions
import us.projectplanner.android.rulebook.formatPayePayrunDay
import us.projectplanner.android.rulebook.jobNumberSuggestions
import us.projectplanner.android.rulebook.payeClaimEvidenceMax

/**
 * Add / Edit of price work, an expense or a late extra on the person's own timesheet (parity A65; iOS
 * `TimesheetMoneyEntrySheet`), through [OwnTimesheetEntriesSaver]. The words under each field and the entry itself are
 * `timesheetEntryDraft`'s, the names offered `agreedManagerSuggestions`', the job numbers `jobNumberSuggestions`'.
 */
class OwnEntryFormWork(
    private val engine: RulebookEngine,
    private val saver: OwnTimesheetEntriesSaver,
    private val session: Session,
    private val request: OwnEntriesRequest,
    /** The entry: a new one's id is made once, so saving it again after a lost answer replaces it. */
    private val entry: OwnEntryRef,
    /** The entry as it stands; null: Add. */
    private val start: OwnEntryStart?,
    private val data: OwnEntryFormData,
    /** The save's words when its answer never came ([OwnEntryOutcome.Unconfirmed]). */
    private val unconfirmed: String,
    /** The server has it; the words to show on the sheet, if any ([OwnEntryOutcome.Saved]). */
    private val onSaved: (String?) -> Unit,
    /** Whether the last save of the sheet could not keep something ([us.projectplanner.android.data.TimesheetNotSaved.lastSaveLost]). */
    private val lastSaveLost: () -> Boolean,
) : ClaimFormWork {
    override val lost: Boolean get() = lastSaveLost()

    override var savedNote: String? = null
        private set

    /** The whole timesheet: its entries are saved one change at a time. */
    override val sendKind: String get() = "timesheet/${request.documentId}"

    /** An entry being added has no id yet that a form opened again could know. */
    override fun sends(editing: JsonObject?): String? = if (start == null) "new ${entry.kind}" else entry.id

    private val priceWork = entry.kind == TimesheetEntryKinds.PRICE_WORK

    override suspend fun start(editing: JsonObject?): ClaimFormUi {
        val input = start?.input
        val day = input?.dateKey ?: data.startDay
        val fields = ClaimFields(
            title = input?.title.orEmpty(),
            details = input?.details.orEmpty(),
            jobNumber = input?.jobNumber.orEmpty(),
            from = day,
            to = input?.endDateKey.orEmpty(),
            amount = input?.amount.orEmpty(),
            agreedManager = input?.agreedManagerName.orEmpty(),
            hasEnd = input?.endDateKey != null,
        )
        return ClaimFormUi(editing, fields, start?.evidence.orEmpty(), emptyList(), emptyList(), engine.payeClaimEvidenceMax())
    }

    override suspend fun gate(): ActionGate = saver.gate()

    private fun input(f: ClaimFields) = OwnEntryInput(
        title = f.title, details = f.details, jobNumber = f.jobNumber, amount = f.amount, dateKey = f.from,
        endDateKey = f.to.takeIf { priceWork && f.hasEnd }, agreedManagerName = f.agreedManager, receiptName = start?.input?.receiptName,
        storedAmount = start?.input?.storedAmount,
    )

    override suspend fun check(fields: ClaimFields, evidenceCount: Int): ClaimFormCheck? {
        // Not uploaded yet: the rule only counts the evidence of a form ("an expense needs at least one").
        val counted = List(evidenceCount) { JsonObject(emptyMap()) }
        val draft = engine.ownEntryDraft(entry, input(fields), counted, session.timeZone) ?: return null
        return ClaimFormCheck(
            error = draft.error,
            errors = ClaimFieldErrors(draft.jobNumberError, draft.amountError, draft.dateError, draft.endDateError, draft.evidenceError),
            jobNumbers = engine.jobNumberSuggestions(data.jobs, fields.jobNumber).orEmpty(),
            managers = if (priceWork) engine.agreedManagerSuggestions(fields.agreedManager, data.person, data.roster, session.organizationId).orEmpty() else emptyList(),
        )
    }

    override suspend fun dayText(dayKey: String): String? = engine.formatPayePayrunDay(dayKey)

    override suspend fun checkPick(source: UploadSource): UploadCheckResult = saver.checkPick(source)

    override suspend fun checkEvidence(source: UploadSource): UploadCheckResult = saver.checkEvidence(source)

    override suspend fun checkEvidenceBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        saver.checkEvidenceBeforeCopy(fileName, declaredType, sizeBytes)

    override suspend fun save(ui: ClaimFormUi, latest: () -> ClaimFormUi, onUpload: (done: Int, total: Int) -> Unit): ClaimOutcome {
        val outcome = saver.save(
            session, request, entry, isNew = start == null, input = input(ui.fields), kept = ui.kept, pending = ui.pending,
            afterUploads = { latest().let { now -> input(now.fields) to now.kept } }, onUpload = onUpload,
        )
        return when (outcome) {
            is OwnEntryOutcome.Saved -> {
                savedNote = outcome.message
                onSaved(outcome.message)
                ClaimOutcome.Saved
            }
            is OwnEntryOutcome.Offline -> ClaimOutcome.Offline(outcome.message)
            OwnEntryOutcome.RulesUnavailable -> ClaimOutcome.RulesUnavailable
            is OwnEntryOutcome.Refused -> outcome.message?.let(ClaimOutcome::Refused) ?: ClaimOutcome.Failed(null)
            is OwnEntryOutcome.Failed -> ClaimOutcome.Failed(outcome.message)
            OwnEntryOutcome.Unconfirmed -> ClaimOutcome.Refused(unconfirmed)
            OwnEntryOutcome.AlreadySaving -> ClaimOutcome.Failed(null)
        }
    }
}
