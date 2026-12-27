package us.projectplanner.android.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.ServerConfirmation

/**
 * Follows a save that is waiting for the server (known issue #128): calls [onRed] once
 * [ServerConfirmation.NOT_CONFIRMED_AFTER_MILLIS] has passed since the write was sent with no answer (the save already waited
 * [FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS]), and returns the save's final outcome when the server answers. Screen
 * timing only; the outcome is the editor's.
 *
 * The answer is waited for even when the page's model goes meanwhile (the person's access changed, or another company was
 * opened; known issue #1341): the save was sent, and its refusal is still to be told. The caller goes on after it with its
 * scope cancelled, so what it asks the rulebook then has to be asked under [NonCancellable] too. An answer that must not be
 * told any more is dropped by the caller (`ensureActive`).
 */
suspend fun <T> followServerAnswer(confirmation: ServerConfirmation<T>, onRed: () -> Unit): T {
    val page = currentCoroutineContext()[Job]
    return withContext(NonCancellable) {
        val red = launch {
            delay(ServerConfirmation.NOT_CONFIRMED_AFTER_MILLIS - FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS)
            if (page?.isActive != false) onRed()
        }
        try {
            confirmation.outcome()
        } finally {
            // Joined too: a block that ends while a child of it still runs comes back through the caller's own scope, where the
            // answer would be thrown away once that is cancelled.
            red.cancelAndJoin()
        }
    }
}

/** How long a save has waited for the server (known issue #128): amber [WAITING], red [NOT_CONFIRMED] after about 90 s. */
enum class ServerWaitState { WAITING, NOT_CONFIRMED }

/**
 * The note of a save waiting for the server: amber "Saved on this phone, waiting for the server to confirm…" (iOS
 * `waitingForServerMessage`), red "Not confirmed — reload and check." once [red] (owner decision 17 Nov).
 */
@Composable
fun ServerWaitNote(state: ServerWaitState, tag: String, modifier: Modifier = Modifier) {
    val red = state == ServerWaitState.NOT_CONFIRMED
    Text(
        stringResource(if (red) R.string.server_wait_not_confirmed else R.string.server_wait_saved_on_phone),
        style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
        color = if (red) PPInk.RedText else PPInk.AmberText,
        modifier = modifier.testTag(if (red) "$tag.notConfirmed" else "$tag.waitingForServer"),
    )
}

/** An alert's title, with the [record] it is about when its sheet has closed ("Not saved: Acme Ltd"). */
@Composable
fun namedAlertTitle(title: String, record: String?): String =
    if (record.isNullOrBlank()) title else stringResource(R.string.late_alert_title, title, record)
