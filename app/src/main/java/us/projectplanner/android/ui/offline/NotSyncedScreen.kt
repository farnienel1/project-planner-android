package us.projectplanner.android.ui.offline

import us.projectplanner.android.ui.applock.LocalAppLockCovering
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.OfflineSyncResultRow
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes

/**
 * Opens "Not synced" when asked (the notification, the red banner, the sync list's row). It sits under the navigator,
 * so "Open day" opens Daily Overview on that day (iOS `navigationDestination` to `DailyOverviewView`).
 */
@Composable
fun NotSyncedHost(sync: OfflineSyncViewModel) {
    val open by sync.notSyncedOpen.collectAsStateWithLifecycle()
    // Waits while the app lock is over the app (a notification tap can open it then), so it never sits above the lock.
    if (!open || LocalAppLockCovering.current) return
    val ui by sync.notSynced.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    // iOS `onAppear`: the banner has done its job.
    LaunchedEffect(Unit) { sync.notSyncedShown() }
    Dialog(
        onDismissRequest = sync::closeNotSynced,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        NotSyncedPage(
            ui = ui,
            onOpenDay = { dayKey ->
                sync.closeNotSynced()
                nav.open(Routes.DAILY_OVERVIEW, "dayKey" to dayKey)
            },
            onGotIt = sync::dismissNotSynced,
            onDone = sync::closeNotSynced,
        )
    }
}

/**
 * "Not synced" (iOS `NotSyncedView`, RULEBOOK §2 1.86.0): one row per refused change, newest first, with what was
 * tried, what changed, when, "Open day" and "Got it". Every word but "Done" is the rulebook's (`offlineSyncResultRows`,
 * `OFFLINE_SYNC_RESULT_TITLE`, `_EMPTY`); without its answer the page says "Couldn't load the rules — try again".
 */
@Composable
fun NotSyncedPage(
    ui: NotSyncedUi,
    onOpenDay: (String) -> Unit,
    onGotIt: (String) -> Unit,
    onDone: () -> Unit,
) {
    Surface(Modifier.fillMaxSize().testTag("notSynced")) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text(
                    (ui as? NotSyncedUi.Ready)?.texts?.title.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).testTag("notSynced.title"),
                )
                TextButton(onClick = onDone, modifier = Modifier.align(Alignment.CenterEnd).testTag("notSynced.done")) {
                    Text(stringResource(R.string.not_synced_done), fontWeight = FontWeight.SemiBold)
                }
            }
            HorizontalDivider()
            when (ui) {
                NotSyncedUi.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                NotSyncedUi.NoRules -> Text(
                    stringResource(R.string.engine_failed),
                    modifier = Modifier.padding(24.dp).testTag("notSynced.rulesUnavailable"),
                )
                is NotSyncedUi.Ready -> if (ui.rows.isEmpty()) {
                    Text(
                        ui.texts.empty,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp).testTag("notSynced.empty"),
                    )
                } else {
                    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                        items(ui.rows, key = { it.id }) { row ->
                            NotSyncedRow(row, onOpenDay, onGotIt)
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotSyncedRow(row: OfflineSyncResultRow, onOpenDay: (String) -> Unit, onGotIt: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("notSynced.${row.id}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(row.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        // iOS writes the detail in orange; the app's amber is too pale for text on white (see PendingSyncBadge), so
        // the detail keeps the body colour.
        Text(row.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        if (row.whenText.isNotEmpty()) {
            Text(row.whenText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            row.dayKey?.let { day ->
                TextButton(onClick = { onOpenDay(day) }, modifier = Modifier.testTag("notSynced.${row.id}.openDay")) {
                    Text(row.openDayLabel, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onGotIt(row.id) }, modifier = Modifier.testTag("notSynced.${row.id}.gotIt")) {
                Text(row.dismissLabel, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
