package us.projectplanner.android.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk

/**
 * "Preparing…" while a picked photo or file is on its way to a form, which Save waits for, and "Stop waiting", which goes on
 * without it: a photo out of the cloud may take minutes, or never come. What was typed and the other files stay.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreparingLine(tag: String, start: Dp = 20.dp, onStop: () -> Unit) {
    // The button goes under the words where the largest text leaves no room beside them.
    FlowRow(
        Modifier.fillMaxWidth().padding(start = start, end = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.site_audit_preparing), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag(tag))
        StopWaitingButton(tag, onStop)
    }
}

/** "Stop waiting" beside a row that says "Preparing…" itself. */
@Composable
internal fun StopWaitingButton(tag: String, onStop: () -> Unit) {
    TextButton(onClick = onStop, modifier = Modifier.testTag("$tag.stop")) { Text(stringResource(R.string.site_audit_stop_waiting)) }
}
