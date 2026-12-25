package us.projectplanner.android.ui.people

import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RulesUnavailableRow

/**
 * The question before a person is deleted, the same on Edit user, Manage users and Operatives (P483): the rulebook's words
 * (`deleteUserQuestion`). [question] null: it gave none, so there is Try again ([onRetry]) and no Delete. [enabled] is Delete's.
 */
@Composable
internal fun DeleteQuestionDialog(question: DeleteUserQuestion?, enabled: Boolean, onConfirm: () -> Unit, onCancel: () -> Unit, onRetry: () -> Unit, tag: String) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = question?.let { { Text(it.title, modifier = Modifier.testTag("$tag.deleteTitle")) } },
        text = {
            if (question == null) RulesUnavailableRow("$tag.deleteQuestion", onRetry = onRetry, modifier = Modifier)
            else Text(question.message, modifier = Modifier.testTag("$tag.deleteMessage"))
        },
        confirmButton = {
            question?.let {
                TextButton(onClick = onConfirm, enabled = enabled, modifier = Modifier.testTag("$tag.deleteConfirm")) { Text(it.confirm, color = PPInk.RedText) }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("$tag.deleteCancel")) { Text(question?.cancel ?: stringResource(R.string.edit_user_cancel)) }
        },
        modifier = Modifier.testTag("$tag.deleteDialog"),
    )
}
