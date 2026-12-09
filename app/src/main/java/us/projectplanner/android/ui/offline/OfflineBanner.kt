package us.projectplanner.android.ui.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import us.projectplanner.android.R
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.ui.theme.PPColor
import javax.inject.Inject

/** The phone's connection for the shell (parity A16). */
@HiltViewModel
class ConnectivityViewModel @Inject constructor(connectivity: Connectivity) : ViewModel() {
    val isOnline: StateFlow<Boolean> = connectivity.isOnline
}

/**
 * The offline row at the top of the app, as iOS `OfflineStatusBanner` shows it while the phone has no connection
 * (orange, `wifi.slash`). It sits under the status bar. The tap to the sync list comes with the outbox (wave 1
 * slice 4); until then it says only the first sentence of iOS's text, since nothing is queued on this phone yet.
 */
@Composable
fun OfflineBanner(modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(PPColor.WarningAmber.copy(alpha = 0.18f))
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("offlineBanner"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.WifiOff, contentDescription = null, tint = PPColor.WarningAmber, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.offline_banner), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Draws [content] under the offline banner while [online] is false. The banner takes the status bar space, so the
 * screens below must not pad for it again (their headers use the status bar insets, consumed here).
 */
@Composable
fun OfflineFrame(online: Boolean, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        if (!online) OfflineBanner()
        Box(
            Modifier
                .weight(1f)
                .then(if (online) Modifier else Modifier.consumeWindowInsets(WindowInsets.statusBars)),
        ) { content() }
    }
}
