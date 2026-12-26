package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewSensitiveProfile
import us.projectplanner.android.rulebook.isTimesheetFullySigned
import us.projectplanner.android.rulebook.parseTimesheetEntries
import us.projectplanner.android.rulebook.parseTimesheetStatusFields
import us.projectplanner.android.rulebook.signedTimesheetActions
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetEvidencePages
import us.projectplanner.android.rulebook.timesheetExportTaxNumbersUnreadText
import us.projectplanner.android.rulebook.timesheetGenerateButton
import us.projectplanner.android.rulebook.timesheetGeneratedFileName
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetRateChangeNotes

/** "Generate Timesheet" on the person's own sheet (iOS `MyTimesheetView`, below the signatures). */
sealed interface OwnDocumentOffer {
    /**
     * Grey: not signed off, to be signed again after a change, late extras waiting, or its empty signed copy is being built again.
     * [message] is the rulebook's line under it that says which (`timesheetGenerateButton`, P765).
     */
    data class Locked(val message: String) : OwnDocumentOffer

    /** Signed off, but its bookings or pay are not known yet (or could not be read): the button waits, with the rulebook's words. */
    data class Checking(val message: String, val failed: Boolean) : OwnDocumentOffer

    /** The rules gave no answer: the page says so in the button's place. */
    data object RulesUnavailable : OwnDocumentOffer

    data class Ready(
        val request: OwnDocumentRequest,
        /** `SENSITIVE_EXPORT_OPTION_LABEL`; null: they may not see the numbers (`canViewSensitiveProfile`), so no switch. */
        val taxIdsLabel: String?,
        /** A line manager signed it off: the page says where it is edited from. */
        val counterSigned: Boolean,
    ) : OwnDocumentOffer
}

/** The sheet as the page shows it: the PDF is made from exactly these figures. */
data class OwnDocumentRequest(
    val input: OwnCardsInput,
    val personName: String,
    /** The line manager's decisions count in its total ([SheetLabour.Ready.decidedInTotals]). */
    val decided: Boolean,
)

/** Decides [OwnDocumentOffer] for each state of the person's own page. */
internal class OwnDocumentOffers(private val engine: RulebookEngine, private val session: Session) {

    /**
     * [page] with [SheetDetail.ownDocument], where the person signs here ([SheetDetail.signing]). Only it is asked for again on each
     * ask while it had no answer, never the sheet.
     */
    fun with(page: Flow<PayLoad<SheetDetail>>, asked: Flow<Unit>? = null): Flow<PayLoad<SheetDetail>> =
        page.mapLatestAgain(asked, { (it as? PayLoad.Ready)?.value?.ownDocument == OwnDocumentOffer.RulesUnavailable }) { load ->
            val sheet = (load as? PayLoad.Ready)?.value?.takeIf { it.signing != null } ?: return@mapLatestAgain load
            load.copy(value = sheet.copy(ownDocument = offer(sheet) ?: OwnDocumentOffer.RulesUnavailable))
        }

    /** Null: the engine had no answer. */
    private suspend fun offer(sheet: SheetDetail): OwnDocumentOffer? {
        val counterSigned = sheet.signing?.counterSigned == true
        val labour = sheet.labour
        val input = sheet.cardsInput
        if (labour !is SheetLabour.Ready || input == null) {
            val waiting = (labour as? SheetLabour.Ready)?.held ?: labour
            val loading = when (waiting) {
                is SheetLabour.Waiting -> waiting.message
                is SheetLabour.Failed -> waiting.message
                else -> engine.textConstant("TIMESHEET_PAY_INPUTS_LOADING_MESSAGE") ?: return null
            }
            // Signed off as far as the signatures say; whether its bookings still agree is not known yet.
            val signedOff = sheet.operativeSigned && (!counterSigned || sheet.managerSigned)
            val why = engine.timesheetGenerateButton(
                signed = sheet.operativeSigned, lineManagerSigns = counterSigned, signedOff = signedOff, loadingText = loading, beingRebuilt = false, change = null,
            )?.reason ?: return null
            if (!signedOff) return OwnDocumentOffer.Locked(why)
            return OwnDocumentOffer.Checking(why, failed = waiting is SheetLabour.Failed || (waiting as? SheetLabour.Waiting)?.failed == true)
        }
        val fields = engine.parseTimesheetStatusFields(input.data) ?: return null
        val fullySigned = engine.isTimesheetFullySigned(fields, hasLineManager = counterSigned) ?: return null
        // Changed since it was signed, or late extras wait: not signed off, whatever the signatures say.
        val unchanged = (engine.signedTimesheetActions(labour.change ?: JsonNull) ?: return null).mayGenerateInvoice
        // Nothing is made from a signed copy with no labour lines either (web; the iPhone makes it, #778).
        val button = engine.timesheetGenerateButton(
            signed = sheet.operativeSigned, lineManagerSigns = counterSigned, signedOff = fullySigned && unchanged,
            loadingText = null, beingRebuilt = labour.copyBeingRebuilt, change = labour.change,
        ) ?: return null
        if (!button.enabled) return OwnDocumentOffer.Locked(button.reason ?: return null)
        val role = engine.taskViewerRole(session.userDocument) ?: return null
        val mayAddTaxIds = engine.canViewSensitiveProfile(session.uid, session.uid, role) ?: return null
        return OwnDocumentOffer.Ready(
            OwnDocumentRequest(input, sheet.personName, decided = labour.decidedInTotals),
            taxIdsLabel = if (mayAddTaxIds) engine.textConstant("SENSITIVE_EXPORT_OPTION_LABEL") ?: return null else null,
            counterSigned = counterSigned,
        )
    }
}

/** Draws the page and the evidence pages after it (the app's `OwnTimesheetPdf`); null when the page itself cannot be drawn. */
fun interface OwnTimesheetPdfMaker {
    suspend fun draw(document: JsonObject, evidence: List<JsonObject>, footer: String): ByteArray?
}

/** What a press of Generate Timesheet came to. The screen words each one. */
sealed interface OwnDocumentOutcome {
    class Ready(val fileName: String, val bytes: ByteArray) : OwnDocumentOutcome

    /** The UTR was asked for and is blank: said before anything is made; "Accept" makes it all the same. */
    data object BlankUtr : OwnDocumentOutcome

    /**
     * The tax numbers were asked for and could not be read ([message], `timesheetExportTaxNumbersUnreadText`): nobody knows that the
     * UTR is blank, so that is not said. Told before anything is made, as [BlankUtr]; "Accept" makes it without them.
     */
    data class TaxNumbersUnread(val message: String) : OwnDocumentOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : OwnDocumentOutcome

    /** An earlier version its number is read from could not be read, or the page could not be drawn. */
    data object Failed : OwnDocumentOutcome
}

/**
 * The person's own document (parity A65, RULEBOOK §8 1.45.0, 1.96.0, 1.142.0; web `runInvoiceGeneration`, iOS
 * `InvoicePDFGenerationSupport`): the same rulebook page as an export ([TimesheetExportPages]) with the figures the screen shows and
 * the pay run's rate changes as its notes (`timesheetRateChangeNotes`), then the evidence pages (`timesheetEvidencePages`). It only
 * makes a file: nothing is stored, sent or marked exported.
 */
class OwnTimesheetDocuments(
    private val engine: RulebookEngine,
    reader: DocumentReader,
    private val pdf: OwnTimesheetPdfMaker,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val pages = TimesheetExportPages(engine, reader)

    /** [includeTaxIds]: the switch; [acceptBlankUtr]: they were told their UTR is blank, or could not be read, and go on. */
    suspend fun make(session: Session, request: OwnDocumentRequest, includeTaxIds: Boolean, acceptBlankUtr: Boolean = false): OwnDocumentOutcome {
        val input = request.input
        val person = input.inputs.person
        val role = engine.taskViewerRole(session.userDocument) ?: return OwnDocumentOutcome.RulesUnavailable
        val read = pages.taxIds(session, role, session.uid, person, includeTaxIds) ?: return OwnDocumentOutcome.RulesUnavailable
        if (read.unread && !acceptBlankUtr) {
            return OwnDocumentOutcome.TaxNumbersUnread(engine.timesheetExportTaxNumbersUnreadText(listOf(request.personName)) ?: return OwnDocumentOutcome.RulesUnavailable)
        }
        val taxIds = read.ids
        if (includeTaxIds && taxIds?.utr.isNullOrBlank() && !acceptBlankUtr) return OwnDocumentOutcome.BlankUtr
        val at = nowMs()
        val sheet = engine.timesheetLoadedSheet(input.data, input.documentId, session.timeZone, input.ownerUserIds, at) ?: return OwnDocumentOutcome.RulesUnavailable
        val notes = engine.timesheetRateChangeNotes(JsonObject(mapOf(
            "history" to JsonArray(input.inputs.payRateHistory),
            "person" to person,
            "operatives" to JsonArray(input.inputs.operatives),
            "startDayKey" to JsonPrimitive(input.startDayKey),
            "endDayKey" to JsonPrimitive(input.endDayKey),
            "timeZone" to JsonPrimitive(session.timeZone),
            "currency" to JsonPrimitive(input.currency),
        ))) ?: return OwnDocumentOutcome.RulesUnavailable
        val earlier = pages.earlier(session, input.documentId) ?: return OwnDocumentOutcome.Failed
        val made = pages.make(session, ExportPage(
            documentId = input.documentId,
            sheet = sheet,
            startDayKey = input.startDayKey,
            endDayKey = input.endDayKey,
            personName = request.personName,
            inputs = input.inputs,
            organization = input.inputs.organization,
            currency = input.currency,
            lines = JsonArray(input.labour.payrollLines),
            taxIds = taxIds,
            versions = earlier + (input.documentId to input.data),
            generatedAtMs = at,
            decided = request.decided,
            notes = notes,
        )) ?: return OwnDocumentOutcome.RulesUnavailable
        val entries = engine.parseTimesheetEntries(input.documentId, input.data, session.timeZone, session.organizationId, input.ownerUserIds)
            ?: return OwnDocumentOutcome.RulesUnavailable
        val evidence = engine.timesheetEvidencePages(made.rows, entries, input.currency) ?: return OwnDocumentOutcome.RulesUnavailable
        val name = engine.timesheetGeneratedFileName(request.personName, at) ?: return OwnDocumentOutcome.RulesUnavailable
        // iOS and web: the company, the page's title and the person at the foot of each evidence page.
        val footer = listOf(session.organizationName, made.document.text("title").orEmpty(), request.personName).filter(String::isNotBlank).joinToString(" · ")
        return OwnDocumentOutcome.Ready(name, pdf.draw(made.document, evidence, footer) ?: return OwnDocumentOutcome.Failed)
    }
}
