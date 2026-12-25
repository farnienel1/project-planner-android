package us.projectplanner.android.ui.offline

import us.projectplanner.android.ui.applock.LocalAppLockCovering
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.Flow
import us.projectplanner.android.R
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile
import us.projectplanner.android.ui.components.IosRowChevron
import us.projectplanner.android.ui.components.LastUpdatedLabel
import us.projectplanner.android.ui.components.LocalLastUpdated
import us.projectplanner.android.ui.components.LocalPhoneOnline
import us.projectplanner.android.ui.settings.SettingsText

/** iOS's banner tints (system `.blue`, `.red`, light or dark with the app): blue while sending, red when changes stopped trying. */
private val SyncBlue: Color get() = PPSystem.Blue
private val FailedRed: Color get() = PPSystem.Red

/**
 * The row at the top of the app, as iOS `OfflineStatusBanner` shows it (parity A16): offline, syncing, changes
 * waiting, or changes that could not sync, one row at a time, in iOS's order. A tap opens the sync list. It sits under
 * the status bar.
 */
@Composable
fun OfflineBanner(ui: OfflineSyncUi, onOpenQueue: () -> Unit, modifier: Modifier = Modifier, padStatusBar: Boolean = true) {
    val row = bannerRow(ui) ?: return
    BannerLine(row, onOpenQueue, modifier, padStatusBar)
}

/**
 * The red "Not synced" row (iOS `offlineStatusBanner.notSynced`): shown first, above the other row, while refused
 * changes wait and notifications were off. Its text is the rulebook's (`OFFLINE_SYNC_RESULT_BANNER`).
 */
@Composable
fun NotSyncedBanner(text: String, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    BannerLine(BannerRow(Icons.Rounded.SyncProblem, FailedRed, text, "offlineBanner.notSynced"), onOpen, modifier, padStatusBar = true)
}

/** iOS `statusRow`: 14 / 10 of padding, everything from the top, the row's tint at 12 % and a hairline under it. */
@Composable
private fun BannerLine(row: BannerRow, onClick: () -> Unit, modifier: Modifier, padStatusBar: Boolean) {
    Column(modifier.fillMaxWidth().background(row.tint.copy(alpha = 0.12f))) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (padStatusBar) Modifier.statusBarsPadding() else Modifier)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .testTag(row.tag),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Icon and chevron grow with the words, as iOS's symbols do.
            Icon(row.icon, contentDescription = null, tint = row.tint, modifier = Modifier.size(with(LocalDensity.current) { 18.sp.toDp() }))
            // The colour is set here because no Surface above gives one.
            Text(row.text, style = SettingsText.Footnote, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
            Box(Modifier.padding(top = 2.dp)) { IosRowChevron() }
        }
        HorizontalDivider(thickness = 0.5.dp, color = PPSystem.Separator)
    }
}

/**
 * The app's status bar text is white for the navy headers (MainActivity); over a pale banner (light mode) it turns dark
 * while any banner shows, as iOS's status bar adapts. One effect for every banner, keyed on whether any shows, so one banner
 * going while another stays never turns the text white over a pale row.
 */
@Composable
private fun StatusBarOverBanner(bannerShows: Boolean) {
    // In dark mode the banner row is dark too, so the text stays white (Settings → Appearance).
    DarkStatusBarIconsWhile(bannerShows)
}

private class BannerRow(val icon: ImageVector, val tint: Color, val text: String, val tag: String)

/** iOS `bannerContent`'s order: syncing, then offline, then waiting, then could not sync. */
@Composable
private fun bannerRow(ui: OfflineSyncUi): BannerRow? = when {
    ui.syncing -> BannerRow(
        Icons.Rounded.Sync, SyncBlue,
        if (ui.pendingCount > 0) pluralStringResource(R.plurals.offline_banner_syncing_count, ui.pendingCount, ui.pendingCount)
        else stringResource(R.string.offline_banner_syncing),
        "offlineBanner.syncing",
    )
    !ui.online -> BannerRow(
        Icons.Rounded.WifiOff, PPColor.WarningAmber,
        if (ui.pendingCount > 0) pluralStringResource(R.plurals.offline_banner_waiting_offline, ui.pendingCount, ui.pendingCount)
        else stringResource(R.string.offline_banner),
        "offlineBanner",
    )
    ui.pendingCount > 0 -> BannerRow(
        Icons.Rounded.CloudUpload, PPColor.WarningAmber,
        pluralStringResource(R.plurals.offline_banner_waiting, ui.pendingCount, ui.pendingCount),
        "offlineBanner.waiting",
    )
    ui.failedCount > 0 -> BannerRow(
        Icons.Rounded.Warning, FailedRed,
        pluralStringResource(R.plurals.offline_banner_failed, ui.failedCount, ui.failedCount),
        "offlineBanner.failed",
    )
    else -> null
}

/**
 * Draws [content] under the banner while it shows, with the sync list and the one-time "Change not saved" message.
 * The banner takes the status bar space, so the screens below must not pad for it again (their headers use the
 * status bar insets, consumed here).
 */
@Composable
fun OfflineFrame(
    ui: OfflineSyncUi,
    pendingSyncLabel: String?,
    onRetryNow: () -> Unit,
    onRetry: (String) -> Unit,
    onDiscard: (String) -> Unit,
    onAcknowledge: (Set<String>) -> Unit,
    onUndo: (String) -> Unit = {},
    onOpenNotSynced: () -> Unit = {},
    /** [OfflineSyncViewModel.lastUpdated], for the pages' [LastUpdatedLabel]. */
    lastUpdated: String? = null,
    /** [OfflineSyncViewModel.onlineOnly], for the forms' [onlineOnlyReason]. */
    onlineOnly: ((actionId: String) -> Flow<ActionGate>)? = null,
    content: @Composable () -> Unit,
) {
    var showingQueue by rememberSaveable { mutableStateOf(false) }
    val notSyncedBanner = ui.notSyncedBanner
    val shows = ui.showsBanner || notSyncedBanner != null
    // Whether a banner row is really drawn (the offline row draws nothing when it has no row to show).
    StatusBarOverBanner(notSyncedBanner != null || (ui.showsBanner && bannerRow(ui) != null))
    Column(Modifier.fillMaxSize()) {
        // iOS: the red "Not synced" row first, then the offline row.
        if (notSyncedBanner != null) NotSyncedBanner(notSyncedBanner, onOpen = onOpenNotSynced)
        if (ui.showsBanner) OfflineBanner(ui, onOpenQueue = { showingQueue = true }, padStatusBar = notSyncedBanner == null)
        Box(
            Modifier
                .weight(1f)
                .then(if (shows) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier),
        ) { CompositionLocalProvider(LocalLastUpdated provides lastUpdated, LocalPhoneOnline provides ui.online, LocalOnlineOnly provides onlineOnly, content = content) }
    }
    // The sheet and the refusal alert wait while the app lock is over the app, so they never sit above it.
    if (showingQueue && !LocalAppLockCovering.current) {
        SyncQueueSheet(
            ui, pendingSyncLabel, onRetryNow, onRetry, onDiscard,
            onDismiss = { showingQueue = false },
            onUndo = onUndo,
            // One sheet at a time: the sync list closes, then "Not synced" opens (iOS).
            onOpenNotSynced = { showingQueue = false; onOpenNotSynced() },
        )
    }
    // RULEBOOK §2: a refused replay is final; the person is told once (iOS `lastRefusalMessage`).
    ui.refusalToTell?.takeIf { !LocalAppLockCovering.current }?.let { refusal ->
        AlertDialog(
            onDismissRequest = { onAcknowledge(setOf(refusal.entry.id)) },
            title = { Text(ui.refusedTitle ?: stringResource(R.string.engine_failed)) },
            text = { Text(refusal.message ?: stringResource(R.string.sync_refused_fallback)) },
            confirmButton = {
                TextButton(
                    onClick = { onAcknowledge(setOf(refusal.entry.id)) },
                    modifier = Modifier.testTag("offlineBanner.refusedOK"),
                ) { Text(stringResource(R.string.ok)) }
            },
        )
    }
}
