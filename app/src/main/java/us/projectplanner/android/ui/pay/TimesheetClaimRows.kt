package us.projectplanner.android.ui.pay

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.TimesheetClaim
import us.projectplanner.android.data.TimesheetClaims
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.viewer.FileViewerRequest

/** The name of a piece of saved evidence, marked when it is a copy of a personal site audit (iOS `ClaimEvidenceLinks`). */
@Composable
internal fun evidenceName(entry: JsonObject): String {
    val name = entry.text("name").orEmpty()
    return if (entry.text("kind") == "personalSiteAudit") stringResource(R.string.pay_claims_audit_copy_name, name) else name
}

/**
 * A self-employed person's price work or expenses, read only (iOS `PayeClaimsRangeView.timesheetList`). [empty]
 * (`PRICE_WORK_EMPTY_MESSAGE`, `EXPENSES_EMPTY_MESSAGE`) and [legacyReceiptNote] (`CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE`) are
 * null until the page's words have loaded.
 */
internal fun LazyListScope.timesheetClaimItems(claims: TimesheetClaims, empty: String?, legacyReceiptNote: String?, missing: NotRead?, onOpen: (FileViewerRequest) -> Unit) {
    if (claims.failed) {
        item { ClaimNote(stringResource(R.string.pay_claims_timesheets_failed), "pay.claims.timesheets.failed") }
        return
    }
    // Not every sheet of theirs was read: neither "none" nor a total can be said.
    if (claims.rows.isEmpty() && missing == null) {
        empty?.let { item { EmptyCard(it, "pay.claims.timesheets.empty") } }
        return
    }
    claims.rows.forEachIndexed { i, row -> item { TimesheetClaimCard(row, "pay.claims.timesheets.$i", legacyReceiptNote, onOpen) } }
    if (missing != null) item { NotReadCard(missing, "pay.claims.timesheets") }
    claims.total?.takeIf { missing == null }?.let { total ->
        item { ClaimNote(stringResource(R.string.pay_claims_timesheet_total, total), "pay.claims.timesheets.total", PPInk.Ink) }
    }
}

/** Opening one piece of evidence (iOS `InAppRemoteDocumentViewer(title: "Evidence", noun: "evidence")`): never under the file's own name. */
internal fun evidenceRequest(path: String) = FileViewerRequest(path, "Evidence", noun = "evidence")

@Composable
private fun TimesheetClaimCard(row: TimesheetClaim, tag: String, legacyReceiptNote: String?, onOpen: (FileViewerRequest) -> Unit) {
    PPCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), tag = tag) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
                Text(row.figure, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.figure"))
            }
            val line = listOf(
                row.dates, row.jobNumber,
                if (row.agreedBy.isBlank()) "" else stringResource(R.string.pay_claims_agreed_by, row.agreedBy),
                stringResource(R.string.pay_claims_timesheet_decision, row.decision),
                row.evidenceText,
            ).filter(String::isNotBlank).joinToString(" · ")
            Text(line, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.line"))
            if (row.details.isNotBlank()) Text(row.details, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink)
            row.evidence.forEachIndexed { i, entry ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { entry.text("path")?.let { onOpen(evidenceRequest(it)) } }
                        .testTag("$tag.evidence.$i"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = PPInk.BlueText)
                    Text(evidenceName(entry), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.BlueText)
                }
            }
            if (row.receiptOnlyNoted && legacyReceiptNote != null) {
                Text(legacyReceiptNote, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.receipt"))
            }
        }
    }
}
