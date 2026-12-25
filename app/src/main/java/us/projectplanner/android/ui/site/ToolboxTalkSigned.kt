package us.projectplanner.android.ui.site

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import us.projectplanner.android.R
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage

/**
 * iOS `HSCustomSignedTalkView`: who has signed a talk the organisation uploaded, each with their signature and time, and
 * the signature sheet as a PDF. Opened from the tracking page's "View signed toolbox talk".
 */
@Composable
internal fun CustomSignedTalkDialog(issue: HsIssueView, onClose: () -> Unit, onPreview: () -> Unit, onShare: () -> Unit) =
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) { CustomSignedTalkContent(issue, onClose, onPreview, onShare) }

/** The page itself (tests drive this). */
@Composable
internal fun CustomSignedTalkContent(issue: HsIssueView, onClose: () -> Unit, onPreview: () -> Unit, onShare: () -> Unit) {
    val (signed, awaiting) = signerGroups(issue)
    PPPage(title = stringResource(R.string.hsp_signed_page), tag = "hsCustomSigned", onBack = onClose, inlineTitle = true, plainBar = true) {
        item {
            PPCard(radius = HS.CardRadius, tag = "hsCustomSigned.header") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SitePill(stringResource(R.string.hsp_custom_talk), HS.Violet, HS.VioletBg)
                    Text(issue.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                    issue.trade?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.textFor(HS.Blue)) }
                    if (issue.purpose.isNotBlank()) Text(issue.purpose, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                    issue.weekText?.let { Text(stringResource(R.string.hs_week, it), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                }
            }
        }
        item { HsSectionHeader(stringResource(R.string.hsp_acknowledgements), tag = "hsCustomSigned.acknowledgements") }
        item {
            PPCard(radius = HS.CardRadius, tag = "hsCustomSigned.people") {
                val people = signed + awaiting
                if (people.isEmpty()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.hsp_no_signatures), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                        Text(stringResource(R.string.hsp_no_signatures_message), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                    }
                }
                people.forEachIndexed { index, signer ->
                    Acknowledgement(signer, "hsCustomSigned.person.$index")
                    if (index < people.size - 1) Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(1.dp).background(PPInk.SlateTint))
                }
            }
        }
        item {
            Button(
                onClick = onPreview,
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.BlueFill, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).heightIn(min = 48.dp).testTag("hsCustomSigned.preview"),
            ) {
                Icon(Icons.Rounded.Visibility, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.hsp_preview_signatures), fontWeight = FontWeight.SemiBold)
            }
        }
        item { BlueGhostButton(stringResource(R.string.hsp_share_pdf), Icons.Rounded.IosShare, "hsCustomSigned.share", onClick = onShare) }
    }
}

/** iOS `signatureBlock`: the name with Signed / Awaiting, the signature, and its day and time. */
@Composable
private fun Acknowledgement(signer: HsSignerView, tag: String) {
    val image = remember(signer.imageBase64) { if (signer.signed) ToolboxTalkPdf.signature(signer.imageBase64)?.asImageBitmap() else null }
    Column(Modifier.fillMaxWidth().padding(14.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(signer.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            SitePill(
                stringResource(if (signer.signed) R.string.hs_status_signed else R.string.hs_status_awaiting),
                if (signer.signed) HS.Green else HS.Amber, if (signer.signed) HS.GreenBg else HS.AmberBg,
            )
        }
        image?.let {
            // White in dark mode too: the ink is dark.
            Image(
                it, contentDescription = stringResource(R.string.hs_signature_image), contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).testTag("$tag.image"),
            )
        }
        signer.signedText?.takeIf { signer.signed }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
    }
}
