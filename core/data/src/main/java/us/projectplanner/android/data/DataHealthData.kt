package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import us.projectplanner.android.rulebook.DataParitySummary
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dataParitySummary

/** Settings › Data health: whether the panel shows, and its text. */
data class DataHealth(
    /** `dataCheckPanelVisible({ viewerIsAdmin, dataCheckPanelEnabled })` (the Settings hub's own answer). */
    val panelVisible: Boolean,
    /** `dataParitySummary` of this device's last check; null when the panel is hidden. */
    val summary: DataParitySummary?,
)

/**
 * Settings › Data health (RULEBOOK §27), read only. iOS: `DataHealthView` / `DataParityPanel` through
 * `CanonicalBusinessEngine.dataCheckPanelVisible` and `dataParitySummary` (organisation zone). The panel shows only while
 * the Settings hub's `dataCheckPanelVisible` answer is true; otherwise the page is empty, as iOS.
 *
 * Android has no data check yet (iOS `DataParityMonitor`: the server `count()` probes, the two-look confirm, the reloads
 * and the device log), so there is no last check: the text is the rulebook's answer for no entry, and "Check now" is
 * left out (known issue #36).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DataHealthData(
    private val engine: RulebookEngine,
    hub: Flow<AccountLoad<SettingsHub>>,
    private val session: Session,
) {
    val state: Flow<AccountLoad<DataHealth>> = hub.mapLatest { load ->
        when (load) {
            AccountLoad.Loading -> AccountLoad.Loading
            AccountLoad.RulesUnavailable -> AccountLoad.RulesUnavailable
            is AccountLoad.Ready -> if (!load.value.dataHealth) {
                AccountLoad.Ready(DataHealth(panelVisible = false, summary = null), load.offline)
            } else {
                engine.dataParitySummary(entry = null, timeZone = session.timeZone)
                    ?.let { AccountLoad.Ready(DataHealth(panelVisible = true, summary = it), load.offline) }
                    ?: AccountLoad.RulesUnavailable
            }
        }
    }.distinctUntilChanged()
}
