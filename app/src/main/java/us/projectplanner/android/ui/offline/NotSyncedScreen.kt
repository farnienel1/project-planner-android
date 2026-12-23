package us.projectplanner.android.ui.offline

import us.projectplanner.android.ui.applock.LocalAppLockCovering
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.OfflineSyncResultRow
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.theme.PPSystem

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
    Surface(color = PPSystem.GroupedBackground, modifier = Modifier.fillMaxSize().testTag("notSynced")) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            OfflineListBar((ui as? NotSyncedUi.Ready)?.texts?.title.orEmpty(), "notSynced.title") {
                OfflineBarButton(stringResource(R.string.not_synced_done), "notSynced.done", onDone, semibold = true)
            }
            when (ui) {
                NotSyncedUi.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                NotSyncedUi.NoRules -> Text(
                    stringResource(R.string.engine_failed),
                    modifier = Modifier.padding(24.dp).testTag("notSynced.rulesUnavailable"),
                )
                is NotSyncedUi.Ready -> LazyColumn(
                    Modifier.fillMaxSize().testTag("notSynced.list"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                ) {
                    item {
                        GroupedCard {
                            if (ui.rows.isEmpty()) {
                                Text(
                                    ui.texts.empty,
                                    style = SettingsText.Body,
                                    color = PPInk.Ink2,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp).testTag("notSynced.empty"),
                                )
                            }
                            ui.rows.forEachIndexed { index, row ->
                                if (index > 0) GroupedDivider()
                                NotSyncedRow(row, onOpenDay, onGotIt)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotSyncedRow(row: OfflineSyncResultRow, onOpenDay: (String) -> Unit, onGotIt: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).testTag("notSynced.${row.id}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(row.title, style = SettingsText.Subheadline, fontWeight = FontWeight.SemiBold, color = PPSystem.Label)
        // iOS writes the detail in `.orange` (2.2:1 on white); small words here use the readable amber (known issue #23).
        Text(row.detail, style = SettingsText.Subheadline, color = PPInk.AmberText)
        if (row.whenText.isNotEmpty()) {
            Text(row.whenText, style = SettingsText.Caption, color = PPInk.Ink2)
        }
        // "Open day" at the start and "Got it" at the end; one under the other when the phone's text is too large for both.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val day = row.dayKey
            if (day != null) RowAction(row.openDayLabel, "notSynced.${row.id}.openDay") { onOpenDay(day) } else Spacer(Modifier)
            RowAction(row.dismissLabel, "notSynced.${row.id}.gotIt") { onGotIt(row.id) }
        }
    }
}

/** iOS `.buttonStyle(.borderless)` in `.subheadline.weight(.semibold)`, starting at the row's own text edge. */
@Composable
private fun RowAction(label: String, tag: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = ListTint),
        // Material's 58 dp minimum width would centre a short label away from the row's text edge.
        modifier = Modifier.defaultMinSize(minWidth = 1.dp).testTag(tag),
    ) { Text(label, style = SettingsText.Subheadline, fontWeight = FontWeight.SemiBold) }
}
