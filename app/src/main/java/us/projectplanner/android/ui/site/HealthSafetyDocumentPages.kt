package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsOtherView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.viewer.FileShareRequest
import us.projectplanner.android.ui.viewer.FileViewerRequest

/*
 * A RAMS or other H&S document's own page (parity A54), opened by a tap on its row. iOS: `HSHealthSafetyDocuments.swift`
 * `HSRamsDocumentDetailView` and `HSOtherDocumentDetailView`. Everything on it is `parseHealthSafetyDocument`'s row, with
 * the upload's day and time as `savedReportTimeText` says them. "Send for signatures" on a RAMS (P710) opens the people list of
 * [ToolboxIssueController.openSign].
 */

/** What a document page does with the file. */
internal class HsDocumentActions(
    val onClose: () -> Unit = {},
    val onOpen: (FileViewerRequest) -> Unit = {},
    /** iOS "Download / share": the file is fetched, whatever kind it is, then the share sheet opens. */
    val onShare: (FileShareRequest) -> Unit = {},
    val onReport: (FileReportTarget) -> Unit = {},
    /** `RAMS_SIGNATURE_COPY.button`; null until the rulebook has answered: no button then. */
    val signLabel: String? = null,
    val onSign: (HsRamsView) -> Unit = {},
)

/** The open document's page over Health & Safety; [key] is `rams:{id}` or `other:{id}`, so the live page's copy is shown. */
@Composable
internal fun HsDocumentDialog(page: HealthSafetyPage, key: String, actions: HsDocumentActions) {
    val rams = page.rams.firstOrNull { ramsKey(it) == key }
    val other = page.others.firstOrNull { otherKey(it) == key }
    if (rams == null && other == null) return
    Dialog(onDismissRequest = actions.onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        if (rams != null) RamsDocumentContent(rams, actions, maySend = !page.operativeMode) else if (other != null) OtherDocumentContent(other, actions)
    }
}

internal fun ramsKey(doc: HsRamsView) = "rams:${doc.id}"

internal fun otherKey(doc: HsOtherView) = "other:${doc.id}"

/** iOS `HSRamsDocumentDetailView` (tests drive this). [maySend]: the person may send a talk, so a RAMS too. */
@Composable
internal fun RamsDocumentContent(doc: HsRamsView, actions: HsDocumentActions, maySend: Boolean = false) {
    val status = doc.status
    DocumentPage(
        title = stringResource(R.string.hs_rams), icon = Icons.Rounded.Description, tint = HS.Blue, tile = HS.BlueBg,
        name = doc.title, fileName = doc.fileName, noFileName = stringResource(R.string.hsd_rams_document), badge = status, badgeActive = doc.active,
        details = listOfNotNull(
            stringResource(R.string.hsd_trade_area) to doc.trade,
            stringResource(R.string.hsd_version) to stringResource(R.string.hsd_version_number, doc.version),
            stringResource(R.string.hsd_status) to status,
            doc.uploadedTimeText?.let { stringResource(R.string.hsd_uploaded) to it },
            doc.reviewText?.let { stringResource(R.string.hsd_review_date) to it },
        ),
        url = doc.url, documentId = doc.id, noFile = stringResource(R.string.hsd_no_file_rams), shareName = "RAMS.pdf",
        preview = stringResource(R.string.hs_preview_rams), noun = stringResource(R.string.viewer_noun_rams), actions = actions,
        sign = actions.signLabel?.takeIf { maySend }?.let { label -> label to { actions.onSign(doc) } },
    )
}

/** iOS `HSOtherDocumentDetailView` (tests drive this). */
@Composable
internal fun OtherDocumentContent(doc: HsOtherView, actions: HsDocumentActions) = DocumentPage(
    title = stringResource(R.string.hsd_other_page), icon = Icons.Rounded.Folder, tint = HS.NavyIcon, tile = PPInk.SlateTint,
    name = doc.title, fileName = doc.fileName, noFileName = stringResource(R.string.hsd_other_page), badge = null,
    details = listOfNotNull(
        stringResource(R.string.hsd_trade) to (doc.trade ?: stringResource(R.string.hs_general)),
        stringResource(R.string.hsd_category) to categoryText(doc.category),
        doc.uploadedTimeText?.let { stringResource(R.string.hsd_uploaded) to it },
        stringResource(R.string.hsd_issuable) to stringResource(if (doc.issuableToClient) R.string.hsd_yes else R.string.hsd_no),
    ),
    url = doc.url, documentId = doc.id, noFile = stringResource(R.string.hsd_no_file_other), shareName = "HS-Document.pdf",
    preview = stringResource(R.string.hsd_preview_document), noun = stringResource(R.string.viewer_noun_document), actions = actions,
)

/** [shareName]: what iOS calls a shared file whose record holds no file name. */
@Composable
private fun DocumentPage(
    title: String,
    icon: ImageVector,
    tint: Color,
    tile: Color,
    name: String,
    fileName: String?,
    noFileName: String,
    badge: String?,
    badgeActive: Boolean = true,
    details: List<Pair<String, String>>,
    url: String?,
    documentId: String,
    noFile: String,
    shareName: String,
    preview: String,
    noun: String,
    actions: HsDocumentActions,
    /** "Send for signatures" and what it does; null: not offered. */
    sign: Pair<String, () -> Unit>? = null,
) {
    val report = url?.let { FileReportTarget(HEALTH_SAFETY_REPORT_SURFACE, documentId, it, fileName.orEmpty()) }
    val more = rememberFileReportMenu(report)
    PPPage(
        title = title, tag = "hsDocument", onBack = actions.onClose, inlineTitle = true, plainBar = true,
        actions = {
            // iOS's "…" with "Report a problem with this file"; none without the rulebook's words for it.
            if (more.offered) Box {
                IconButton(onClick = { more.open = true }, modifier = Modifier.testTag("hsDocument.more")) {
                    Icon(Icons.Rounded.MoreHoriz, contentDescription = stringResource(R.string.hsd_more), tint = Color.White)
                }
                FileReportMenu(more, "hsDocument.more", actions.onReport)
            }
        },
    ) {
        item {
            val stacked = LocalDensity.current.fontScale > 1.3f
            val status = @Composable { if (badge != null) HsBadge(badge, Icons.Rounded.CheckCircle.takeIf { badgeActive }, if (badgeActive) HS.Green else HS.Amber, if (badgeActive) HS.GreenBg else HS.AmberBg, tag = "hsDocument.status") }
            PPCard(radius = HS.CardRadius, tag = "hsDocument.header") {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                    IconTile(icon, tint, tile, size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                        Text(fileName?.takeIf { it.isNotEmpty() } ?: noFileName, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                        if (stacked) status()
                    }
                    if (!stacked && badge != null) {
                        Spacer(Modifier.width(6.dp))
                        status()
                    }
                }
            }
        }
        item {
            PPCard(radius = HS.CardRadius, tag = "hsDocument.details") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(R.string.hsd_form_details), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink,
                        modifier = Modifier.semantics { heading() },
                    )
                    (details + listOfNotNull(fileName?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.hsd_file) to it })).forEach { (label, value) -> DetailRow(label, value) }
                }
            }
        }
        if (url == null) {
            item { Empty(stringResource(R.string.hsd_no_file), noFile, "hsDocument.noFile", Icons.Rounded.Description) }
        } else {
            val file = FileViewerRequest(url, name, noun)
            item { PreviewButton(preview, file, report, "hsDocument.preview", actions.onOpen, actions.onReport, filled = true) }
            item { BlueGhostButton(stringResource(R.string.hsd_share), Icons.Rounded.IosShare, "hsDocument.share") { actions.onShare(FileShareRequest(file, fileName?.takeIf { it.isNotEmpty() } ?: shareName)) } }
        }
        sign?.let { (label, press) -> item { SendForSignaturesButton(label, press) } }
    }
}

/** iOS `HSFilledButton(tone: .teal)` with its paper plane, under the file's buttons and also without a file. */
@Composable
private fun SendForSignaturesButton(label: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).clip(RoundedCornerShape(14.dp)).background(HS.TealButton)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp).testTag("hsDocument.sign"),
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, tint = Color.White)
    Spacer(Modifier.width(8.dp))
    Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center)
}

/** iOS `detailRow`: a small label in capitals with what it says under it; read out as one. */
@Composable
private fun DetailRow(label: String, value: String) = Column(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp),
) {
    Text(label.uppercase(Locale.UK), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink2)
    Text(value, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink)
}
