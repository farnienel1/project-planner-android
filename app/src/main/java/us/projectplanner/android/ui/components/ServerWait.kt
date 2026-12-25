package us.projectplanner.android.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.ServerConfirmation

/**
 * Follows a save that is waiting for the server (known issue #128): calls [onRed] once
 * [ServerConfirmation.NOT_CONFIRMED_AFTER_MILLIS] has passed since the write was sent with no answer (the save already waited
 * [FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS]), and returns the save's final outcome when the server answers. Screen
 * timing only; the outcome is the editor's.
 */
suspend fun <T> followServerAnswer(confirmation: ServerConfirmation<T>, onRed: () -> Unit): T = coroutineScope {
    val red = launch {
        delay(ServerConfirmation.NOT_CONFIRMED_AFTER_MILLIS - FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS)
        onRed()
    }
    try {
        confirmation.outcome()
    } finally {
        red.cancel()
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

/** An alert's title, with the [record] it is about when its sheet has closed ("Could not save client: Acme Ltd"). */
@Composable
fun namedAlertTitle(title: String, record: String?): String =
    if (record.isNullOrBlank()) title else stringResource(R.string.late_alert_title, title, record)
