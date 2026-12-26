package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import us.projectplanner.android.R
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage

/*
 * Reading a library talk as a page before signing it (parity A54, known issue #260). iOS: `HSSignTalkView`'s "Preview /
 * download talk", which draws the talk as a PDF in Swift (`HSTalkPDFBuilder`): title, reference, trade, week, Purpose and
 * Key control points. Every word on the page is the rulebook's talk ([HsIssueView.purpose], [HsIssueView.keyPoints]).
 * The page offers the PDF itself ([ToolboxTalkPdf]).
 */

/** Whether [issue] has the talk's own text and no file: then the page is the way to read it. */
internal fun hasTalkPage(issue: HsIssueView): Boolean =
    issue.fileUrl == null && !issue.rams && !issue.customTalk && (issue.purpose.isNotBlank() || issue.keyPoints.isNotEmpty())

/** The sign page's "Preview / download talk" and the page it opens. Nothing for a talk without its text ([hasTalkPage]). */
@Composable
internal fun PreviewTalkButton(issue: HsIssueView) {
    var open by rememberSaveable(issue.id) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).clip(RoundedCornerShape(14.dp)).background(HS.BlueBg)
            .clickable(role = Role.Button, onClick = hsTap { open = true }).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp).testTag("hsSignTalk.previewTalk"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Visibility, contentDescription = null, tint = HS.Blue)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.hsu_preview_talk), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.textFor(HS.Blue))
    }
    if (open) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            ToolboxTalkPageContent(issue, onClose = { open = false })
        }
    }
}

/** The page itself (tests drive this). */
@Composable
internal fun ToolboxTalkPageContent(issue: HsIssueView, onClose: () -> Unit) {
    PPPage(title = stringResource(R.string.hsu_talk_page), tag = "hsTalkPage", onBack = onClose, inlineTitle = true, plainBar = true) {
        item {
            PPCard(radius = HS.CardRadius, tag = "hsTalkPage.header") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(issue.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                    issue.weekText?.let { Text(stringResource(R.string.hs_week, it), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                    val reference = issue.reference?.takeIf { it.isNotEmpty() }
                    val trade = issue.trade?.takeIf { it.isNotEmpty() }
                    if (reference != null || trade != null) {
                        // The next chip goes on a line of its own where the text is too large for both.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            reference?.let { SiteChip(it) }
                            trade?.let { SitePill(it, HS.Blue, HS.BlueBg) }
                        }
                    }
                }
            }
        }
        if (issue.purpose.isNotBlank()) {
            item {
                PPCard(radius = HS.CardRadius, tag = "hsTalkPage.purpose") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallHeading(stringResource(R.string.hs_purpose))
                        Text(issue.purpose, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
                    }
                }
            }
        }
        if (issue.keyPoints.isNotEmpty()) {
            item {
                PPCard(radius = HS.CardRadius, tag = "hsTalkPage.keyPoints") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SmallHeading(stringResource(R.string.hs_key_points))
                        KeyPoints(issue.keyPoints)
                    }
                }
            }
        }
        ToolboxTalkDocument.of(issue)?.let { talk ->
            item {
                val pdfs = LocalTalkPdfs.current
                BlueGhostButton(stringResource(R.string.hsp_share_pdf), Icons.Rounded.IosShare, "hsTalkPage.share") { pdfs(talk, null) }
            }
        }
    }
}
