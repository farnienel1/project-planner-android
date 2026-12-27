package us.projectplanner.android.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.AttachableAudit
import us.projectplanner.android.data.AttachableAudits
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RulesUnavailableRow

/** "Attach site audit" (iOS `DLSiteAuditAttachSheet`): the job's site audits, one of them chosen. [note]: "One per deadline". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AttachAuditSheet(audits: AttachableAudits, chosen: String?, note: String, onChoose: (AttachableAudit?) -> Unit, onDone: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = PPInk.Page, modifier = Modifier.testTag("attachAudit")) {
        AttachAuditContent(audits, chosen, note, onChoose, onDone)
    }
}

@Composable
internal fun AttachAuditContent(audits: AttachableAudits, chosen: String?, note: String, onChoose: (AttachableAudit?) -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
            Text(stringResource(R.string.attach_audit_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
            Text(note, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            when (audits) {
                AttachableAudits.Loading -> LoadingRow("attachAudit")
                AttachableAudits.NotLoaded -> Text(stringResource(R.string.attach_audit_not_loaded), color = PPInk.Ink2, modifier = Modifier.padding(24.dp).testTag("attachAudit.notLoaded"))
                AttachableAudits.RulesUnavailable -> RulesUnavailableRow("attachAudit", modifier = Modifier.padding(24.dp))
                is AttachableAudits.Ready -> if (audits.audits.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(24.dp).testTag("attachAudit.empty"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        // iOS `HSEmptyState(icon: "clipboard")`.
                        Box(Modifier.padding(bottom = 6.dp).testTag("attachAudit.empty.icon")) { IconTile(Icons.Rounded.ContentPaste, PPInk.Slate, PPInk.SlateTint, size = 54.dp) }
                        Text(stringResource(R.string.attach_audit_empty), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = TextAlign.Center)
                        Text(stringResource(R.string.attach_audit_empty_why), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                    }
                } else audits.audits.forEach { audit -> AuditRow(audit, audit.id == chosen) { onChoose(if (audit.id == chosen) null else audit) } }
            }
        }
        Button(onClick = onDone, shape = CircleShape, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("attachAudit.done")) {
            Text(stringResource(if (chosen == null) R.string.attach_audit_done else R.string.attach_audit_use), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun AuditRow(audit: AttachableAudit, on: Boolean, onTap: () -> Unit) {
    PPCard {
        Row(
            Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { onTap() }.padding(16.dp).testTag("attachAudit.row.${audit.id}"),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.attach_audit_named, audit.type, audit.title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                Text(audit.jobLine, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                Text(pluralStringResource(R.plurals.attach_audit_line, audit.items, audit.author, audit.items, audit.dayText), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
            Icon(
                if (on) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircle, tint = if (on) PPInk.Blue else PPInk.Slate, modifier = Modifier.size(28.dp),
                contentDescription = stringResource(if (on) R.string.attach_audit_remove else R.string.attach_audit_add),
            )
        }
    }
}
