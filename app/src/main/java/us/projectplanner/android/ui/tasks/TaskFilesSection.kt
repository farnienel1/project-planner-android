package us.projectplanner.android.ui.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.files.AttachAuditSheet
import us.projectplanner.android.ui.files.PreparingLine
import us.projectplanner.android.ui.files.rememberAttachmentPicker

/** [ui] wired to [c]: the camera, the photo library, the phone's files and the job's site audits. */
@Composable
internal fun TaskFilesHost(c: TaskFilesController, ui: TaskFilesUi, enabled: Boolean) {
    val picker = rememberAttachmentPicker(c::bring, c::mayPick, c::pick, c::pickFailed)
    var auditing by rememberSaveable { mutableStateOf(false) }
    TaskFilesSection(
        ui, enabled = enabled && !ui.uploading,
        onSource = { source ->
            when (source) {
                TaskFilesController.CAMERA -> picker.camera()
                TaskFilesController.LIBRARY -> picker.library()
                TaskFilesController.FILES -> picker.files()
                TaskFilesController.AUDIT -> auditing = true
            }
        },
        onRemove = c::remove, onRetry = c::retry, onRemoveAudit = { c.pickAudit(null) }, onStopWaiting = c::stopWaiting,
    )
    if (auditing) c.audits?.let { audits ->
        AttachAuditSheet(audits.collectAsStateWithLifecycle().value, ui.audit?.id, stringResource(R.string.attach_audit_task_note), c::pickAudit) { auditing = false }
    }
}

/** "Attachments" (iOS `AddProjectTaskView`) or "Proof of work" (`TaskCompletionPopupView.proofOfWorkBlock`): the ways to add one, then what is there. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskFilesSection(ui: TaskFilesUi, enabled: Boolean, onSource: (String) -> Unit, onRemove: (String) -> Unit, onRetry: (String) -> Unit, onRemoveAudit: () -> Unit, onStopWaiting: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().testTag("taskFiles")) {
        SectionTitle(ui.title)
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ui.sources.forEach { (token, label) ->
                OutlinedButton(onClick = { onSource(token) }, enabled = enabled, shape = CircleShape, modifier = Modifier.testTag("taskFiles.add.$token")) {
                    Icon(sourceIcon(token), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(label)
                }
            }
        }
        HelperText(ui.help, "taskFiles.help")
        if (ui.files.isNotEmpty() || ui.audit != null) PPCard {
            ui.files.forEachIndexed { index, file ->
                if (index > 0) RowDivider(start = 14.dp)
                FileRow(file, "taskFiles.file.$index", ui, enabled, onRemove = { onRemove(file.key) }, onRetry = { onRetry(file.key) })
            }
            ui.audit?.let { audit ->
                if (ui.files.isNotEmpty()) RowDivider(start = 14.dp)
                AttachedRow(Icons.AutoMirrored.Rounded.Assignment, audit.title, "taskFiles.audit", ui.remove, enabled, onRemoveAudit)
            }
        }
        if (ui.coming) PreparingLine("taskFiles.coming", onStop = onStopWaiting)
        ui.progress?.let { HelperText(it, "taskFiles.progress") }
    }
}

private fun sourceIcon(token: String): ImageVector = when (token) {
    TaskFilesController.CAMERA -> Icons.Rounded.PhotoCamera
    TaskFilesController.LIBRARY -> Icons.Rounded.Image
    TaskFilesController.AUDIT -> Icons.AutoMirrored.Rounded.Assignment
    else -> Icons.Rounded.AttachFile
}

@Composable
private fun FileRow(file: TaskFileUi, tag: String, ui: TaskFilesUi, enabled: Boolean, onRemove: () -> Unit, onRetry: () -> Unit) {
    val name = when {
        file.number > 0 -> stringResource(R.string.task_files_photo, file.number)
        else -> file.name.ifBlank { stringResource(R.string.task_files_document) }
    }
    Column(Modifier.fillMaxWidth()) {
        AttachedRow(if (file.image) Icons.Rounded.Image else Icons.Rounded.AttachFile, name, tag, ui.remove, enabled, onRemove, state = when (file.state) {
            TaskFileUi.State.UPLOADING -> stringResource(R.string.task_files_uploading, file.percent)
            TaskFileUi.State.UPLOADED -> stringResource(R.string.task_files_uploaded)
            else -> null
        })
        if (file.state == TaskFileUi.State.UPLOADING) LinearProgressIndicator(progress = { file.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(start = 44.dp, end = 14.dp, bottom = 10.dp))
        if (file.state == TaskFileUi.State.FAILED) {
            Text(file.error.orEmpty(), style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(start = 44.dp, end = 14.dp).spokenWhenItAppears().testTag("$tag.error"))
            TextButton(onClick = onRetry, enabled = enabled && !ui.coming, modifier = Modifier.padding(start = 32.dp).testTag("$tag.retry")) { Text(ui.retry, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun AttachedRow(icon: ImageVector, name: String, tag: String, remove: String, enabled: Boolean, onRemove: () -> Unit, state: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 4.dp, bottom = 4.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("$tag.name"))
            state?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        }
        IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.testTag("$tag.remove")) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.task_files_remove_named, remove, name), tint = PPInk.Ink2)
        }
    }
}
