package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TIMESHEET_REVISION_DRAFT_REFUSED
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetBookingDocuments
import us.projectplanner.android.rulebook.timesheetPersonMaySign
import us.projectplanner.android.rulebook.timesheetReviewerChangesForPerson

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
)

/** What stands at the bottom of the person's own sheet (iOS `MyTimesheetView`). */
sealed interface SignOffer {
    /** No signing now, and why: loading words, lines that could not be worked out, or a line manager's draft revision. */
    data class Held(val message: String, val failed: Boolean) : SignOffer

    /** "Continue to sign", or "Review and sign again" ([again]) once the signed bookings changed. */
    data class Open(val again: Boolean, val page: SignPage) : SignOffer

    /** Signed, and not waiting for the person. */
    data object Signed : SignOffer
}

/** The signing part of the person's own sheet. */
data class SheetSigning(
    /** Their line manager signs after them (not self-signed): the note, the button's words and the "Manager:" line. */
    val counterSigned: Boolean,
    val offer: SignOffer,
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
        fun signing(offer: SignOffer) = SheetSigning(counterSigned = !selfSigned, offer = offer)
        val maySign = engine.timesheetPersonMaySign(sheet) ?: return null
        if (!maySign) return signing(SignOffer.Held(engine.textConstant(TIMESHEET_REVISION_DRAFT_REFUSED) ?: return null, failed = false))
        val again = (labour as? SheetLabour.Ready)?.mustSignAgain == true
        if (operativeSigned && !again) return signing(SignOffer.Signed)
        return when (labour) {
            is SheetLabour.Waiting -> signing(SignOffer.Held(labour.message, labour.failed))
            is SheetLabour.Failed -> signing(SignOffer.Held(labour.message, failed = true))
            is SheetLabour.Ready -> signing(SignOffer.Open(again, page(request, sheet, labour.totals, roster) ?: return null))
        }
    }

    private suspend fun page(request: OwnSignRequest, sheet: JsonObject, totals: SheetLabourTotals, roster: List<JsonObject>): SignPage? {
        val changes = changes(request, sheet, roster) ?: return null
        return SignPage(
            signerName = engine.personSignatureName(request.inputs.person) ?: return null,
            labour = totals.labour,
            priceWork = totals.priceWork,
            expenses = totals.expenses,
            total = totals.total,
            changes = changes.takeIf { it.rows.isNotEmpty() },
            request = request,
        )
    }

    private suspend fun changes(request: OwnSignRequest, sheet: JsonObject, roster: List<JsonObject>): SheetChanges? {
        val inputs = request.inputs
        val bookings = engine.timesheetBookingDocuments(
            JsonArray(inputs.bookings.map(OwnTimesheetLabour::withInstants)),
            JsonArray(inputs.managerSiteBookings.map(OwnTimesheetLabour::withInstants)),
            timeZone,
        ) ?: return null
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
        val rows = (answer["rows"] as? JsonArray)?.map { raw ->
            val row = raw as? JsonObject ?: return null
            SheetChangeRow(
                dayLabel = row.text("dayLabel").orEmpty(),
                title = row.text("title").orEmpty(),
                beforeText = row.text("beforeText"),
                afterText = row.text("afterText"),
                chipLabel = row.text("chipLabel").orEmpty(),
                tone = row.text("tone").orEmpty(),
                accessibilityLabel = row.text("accessibilityLabel").orEmpty(),
            )
        } ?: return null
        return SheetChanges(
            heading = answer.text("heading").orEmpty(),
            summary = answer.text("summary").orEmpty(),
            rows = rows,
            collapsedCount = (answer["collapsedCount"] as? JsonPrimitive)?.intOrNull ?: return null,
            showAllLabel = answer.text("showAllLabel"),
        )
    }
}
