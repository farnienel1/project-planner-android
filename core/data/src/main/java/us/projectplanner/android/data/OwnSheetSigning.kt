package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TIMESHEET_REVISION_DRAFT_REFUSED
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.signedTimesheetBookingRecord
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetBookingDocuments
import us.projectplanner.android.rulebook.timesheetPersonMaySign
import us.projectplanner.android.rulebook.timesheetReviewerChangesForPerson
import us.projectplanner.android.rulebook.timesheetSignedLiveLines

/** One booking the line manager changed (iOS `RulebookTimesheetChangeRow`), every word the rulebook's. */
data class SheetChangeRow(
    val dayLabel: String,
    val title: String,
    val beforeText: String?,
    val afterText: String?,
    val chipLabel: String,
    /** `green`, `red`, else orange. */
    val tone: String,
    val accessibilityLabel: String,
)

/** "Changed by your line manager" (`timesheetReviewerChangesForPerson`, iOS `TimesheetChangesCard`). */
data class SheetChanges(
    val heading: String,
    val summary: String,
    val rows: List<SheetChangeRow>,
    /** How many rows show before [showAllLabel] is pressed. */
    val collapsedCount: Int,
    /** "Show all (N)", or null when every row already shows. */
    val showAllLabel: String?,
)

/** What the Sign Timesheet page shows and asks for (iOS `SignTimesheetView`). Amounts are formatted. */
data class SignPage(
    /** `personSignatureName`; '' when the person has neither a name nor an email. */
    val signerName: String,
    val labour: String,
    val priceWork: String,
    val expenses: String,
    val total: String,
    /** Null when the line manager changed nothing. */
    val changes: SheetChanges?,
    val request: OwnSignRequest,
    /** The sheet and bookings those figures are of: kept as they were when the page opened, for the save to compare. */
    val shown: SignShown,
    /** [SheetLabour.Ready.rateNote]: read before signing; it stops nothing. */
    val rateNote: String? = null,
)

/** What stands at the bottom of the person's own sheet (iOS `MyTimesheetView`). */
sealed interface SignOffer {
    /** No signing now, and why: loading words, lines that could not be worked out, or a line manager's draft revision. */
    data class Held(val message: String, val failed: Boolean) : SignOffer

    /**
     * "Continue to sign", or, once the signed bookings changed ([again]), [againLabel]: "Review and sign again"
     * (`TIMESHEET_REVIEW_AND_SIGN_REVISION_LABEL`).
     */
    data class Open(val again: Boolean, val page: SignPage, val againLabel: String? = null) : SignOffer

    /** Signed, and not waiting for the person. */
    data object Signed : SignOffer
}

/** The signing part of the person's own sheet. */
data class SheetSigning(
    /** Their line manager signs after them (not self-signed): the note, the button's words and the "Manager:" line. */
    val counterSigned: Boolean,
    val offer: SignOffer,
    /**
     * What builds their signed copy again when it was frozen with no labour lines ([signedCopyNeedsRebuild]) and they sign their
     * own sheet: their own visit saves it ([OwnTimesheetSaver.rebuildSignedCopy]). Else null.
     */
    val rebuild: OwnSignRequest? = null,
)

/**
 * Works out [SheetSigning] (parity A65; iOS `MyTimesheetView`'s sign area and `SignTimesheetView`). Which of the three
 * states it is comes from the rulebook: `timesheetRevisionDraftState` (a draft revision is never offered), the sheet's
 * own signature and `signedTimesheetActions` ([SheetLabour.Ready.mustSignAgain]); the figures are the sheet's own
 * `timesheetTotals`, so the page never disagrees with the sheet above it. Null: no rulebook answer.
 */
class OwnSheetSigning(private val engine: RulebookEngine, private val timeZone: String) {

    /**
     * [sheet] is the sheet on the page (`timesheetLoadedSheet`); [roster] every users row, for the line manager's name on a
     * change.
     */
    suspend fun build(
        request: OwnSignRequest, sheet: JsonObject, labour: SheetLabour, operativeSigned: Boolean, selfSigned: Boolean, roster: List<JsonObject>,
    ): SheetSigning? {
        // With a line manager it is theirs to save ([ManagerSheet.rebuildsSignedCopy]), as on the web and the iPhone.
        val rebuild = if (selfSigned && (labour as? SheetLabour.Ready)?.copyBeingRebuilt == true) request else null
        fun signing(offer: SignOffer) = SheetSigning(counterSigned = !selfSigned, offer = offer, rebuild = rebuild)
        val maySign = engine.timesheetPersonMaySign(sheet) ?: return null
        if (!maySign) return signing(SignOffer.Held(engine.textConstant(TIMESHEET_REVISION_DRAFT_REFUSED) ?: return null, failed = false))
        val again = (labour as? SheetLabour.Ready)?.mustSignAgain == true
        if (operativeSigned && !again) return signing(SignOffer.Signed)
        return when (labour) {
            is SheetLabour.Waiting -> signing(SignOffer.Held(labour.message, labour.failed))
            is SheetLabour.Failed -> signing(SignOffer.Held(labour.message, failed = true))
            is SheetLabour.Ready -> if (labour.held != null) signing(SignOffer.Held(labour.held.message, labour.held.failed))
            else signing(SignOffer.Open(
                again, page(request, sheet, labour, roster) ?: return null,
                againLabel = if (again) engine.textConstant("TIMESHEET_REVIEW_AND_SIGN_REVISION_LABEL") ?: return null else null,
            ))
        }
    }

    private suspend fun page(request: OwnSignRequest, sheet: JsonObject, labour: SheetLabour.Ready, roster: List<JsonObject>): SignPage? {
        val bookings = bookings(request) ?: return null
        val changes = changes(request, sheet, bookings, roster) ?: return null
        val liveLines = engine.timesheetSignedLiveLines(JsonArray(labour.payrollLines)) ?: return null
        val totals = labour.totals
        return SignPage(
            signerName = engine.personSignatureName(request.inputs.person) ?: return null,
            labour = totals.labour,
            priceWork = totals.priceWork,
            expenses = totals.expenses,
            total = totals.total,
            changes = changes.takeIf { it.rows.isNotEmpty() },
            request = request,
            shown = SignShown(sheet, engine.signedTimesheetBookingRecord(liveLines, bookings) ?: return null),
            rateNote = labour.rateNote,
        )
    }

    private suspend fun bookings(request: OwnSignRequest): JsonArray? = engine.timesheetBookingDocuments(
        JsonArray(request.inputs.bookings.map(OwnTimesheetLabour::withInstants)),
        JsonArray(request.inputs.managerSiteBookings.map(OwnTimesheetLabour::withInstants)),
        timeZone,
    )

    private suspend fun changes(request: OwnSignRequest, sheet: JsonObject, bookings: JsonArray, roster: List<JsonObject>): SheetChanges? {
        val inputs = request.inputs
        val answer = engine.timesheetReviewerChangesForPerson(
            sheet = sheet,
            liveBookings = bookings,
            // The rule names a job by `name`; the readers call it `siteName`.
            jobs = inputs.jobs.map { job ->
                JsonObject(mapOf("id" to (job["id"] ?: JsonNull), "jobNumber" to (job["jobNumber"] ?: JsonNull), "name" to (job["siteName"] ?: JsonNull)))
            },
            roster = roster.map { user ->
                JsonObject(mapOf("id" to (user["id"] ?: JsonNull), "firstName" to (user["firstName"] ?: JsonNull), "surname" to (user["surname"] ?: JsonNull)))
            },
            timeZone = timeZone,
        ) ?: return null
        return sheetChangesOf(answer)
    }
}
