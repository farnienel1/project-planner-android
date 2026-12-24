package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.claimEvidenceCountText
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.formatPayePayrunDay
import us.projectplanner.android.rulebook.latestTimesheetVersions
import us.projectplanner.android.rulebook.payeClaimsTotal
import us.projectplanner.android.rulebook.payeRangeText
import us.projectplanner.android.rulebook.priceWorkJobNumberText
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetClaimRows
import us.projectplanner.android.rulebook.timesheetClaimSheets

/** One price work or expense entry on a self-employed person's timesheet (`timesheetClaimRows`), read only. */
data class TimesheetClaim(
    /** The sheet and the entry: an entry's id alone can be on two sheets. */
    val key: String,
    val title: String,
    val figure: String,
    /** "16 Nov", or "16 Nov – 18 Nov" for price work over several days. */
    val dates: String,
    /** Price work: `priceWorkJobNumberText` ("—" for an entry stored before job numbers). An expense's as stored. */
    val jobNumber: String,
    /** Who agreed the price work; "" for none. */
    val agreedBy: String,
    /** The line manager's decision on the entry, as the rulebook gives it. */
    val decision: String,
    /** `claimEvidenceCountText`; "" for none. */
    val evidenceText: String,
    val details: String,
    /** The files the page opens (`parsePayeClaimEvidence`: the sheet owner's own claim files only). */
    val evidence: List<JsonObject> = emptyList(),
    /** A receipt was noted before files were stored, and there is no file (`CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE`). */
    val receiptOnlyNoted: Boolean = false,
)

/**
 * A self-employed person's price work or expenses in a range, from their timesheets (iOS `PayeClaimsRangeView`'s
 * `timesheetList`). [failed]: the timesheets could not be read, and nothing else is filled.
 */
data class TimesheetClaims(val rows: List<TimesheetClaim>, val total: String?, val failed: Boolean = false)

/**
 * The stored [sheets] of a person who goes by [ownerIds], as `timesheetClaimRows` lists them for [kind] and the range. Null:
 * no rulebook answer. iOS: `FirebaseBackend.loadTimesheetClaimSheets` and `timesheetClaimRows`.
 */
internal suspend fun RulebookEngine.timesheetClaims(
    sheets: List<StoredDocument>, ownerIds: List<String>, kind: String, start: String, end: String, currency: String, timeZone: String, organizationId: String,
): TimesheetClaims? {
    // Documents that are not timesheets, and the versions a revision replaced, are left out by the rulebook.
    val latest = latestTimesheetVersions(sheets)?.mapNotNull { it.text("documentId") }?.toSet() ?: return null
    val read = timesheetClaimSheets(sheets.filter { it.id in latest }, timeZone, organizationId, ownerIds) ?: return null
    val rows = timesheetClaimRows(read, kind, start, end) ?: return null
    val total = payeClaimsTotal(rows)?.let { formatMoney(it, currency) } ?: return null
    return TimesheetClaims(rows.map { row -> timesheetClaim(row, kind, currency) ?: return null }, total)
}

private suspend fun RulebookEngine.timesheetClaim(row: JsonObject, kind: String, currency: String): TimesheetClaim? {
    val from = row.text("startDate").orEmpty()
    val to = row.text("endDate").orEmpty()
    val job = row.text("jobNumber").orEmpty()
    val evidence = (row["evidence"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    return TimesheetClaim(
        key = "${row.text("sheetId")}|${row.text("id")}",
        title = row.text("title").orEmpty(),
        figure = (row["amount"] as? JsonPrimitive)?.doubleOrNull?.let { formatMoney(it, currency) } ?: return null,
        dates = (if (from == to) formatPayePayrunDay(from) else payeRangeText(from, to)) ?: return null,
        jobNumber = if (kind == PayeClaimKinds.PRICE_WORK) priceWorkJobNumberText(job) ?: return null else job,
        agreedBy = row.text("approvedByName").orEmpty(),
        decision = row.text("managerDecision").orEmpty(),
        evidenceText = claimEvidenceCountText(evidence.size) ?: return null,
        details = row.text("details").orEmpty(),
        evidence = evidence,
        receiptOnlyNoted = evidence.isEmpty() && !row.text("receiptName").isNullOrBlank(),
    )
}
