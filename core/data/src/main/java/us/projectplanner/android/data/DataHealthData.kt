package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.DataParitySummary
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dataCheckPanelEnabled
import us.projectplanner.android.rulebook.dataCheckPanelVisible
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
 * `CanonicalBusinessEngine.dataCheckPanelEnabled`, `dataCheckPanelVisible` and `dataParitySummary` (organisation zone).
 * The panel shows only while `dataCheckPanelVisible` is true and the organisation document is read, as the Settings hub;
 * otherwise the page is empty, as iOS.
 *
 * The page stays Loading until both inputs have really answered, so a switch that is on is never shown as off:
 * - `platformConfig/app` ([platformConfig]): a document (from the server or the phone's cache), the server's "no
 *   document", or a failed read (the rulebook's switch reads a missing config as off). A "no document" from the phone's
 *   cache only is not an answer.
 * - The organisation document: the server's answer or a failed read. A cached document is not final.
 *
 * If either has not answered after [waitMs] (offline with nothing saved), the page uses a cached organisation document
 * if there is one; with nothing to go on it says "Couldn't load the rules — try again", never a silent blank page.
 *
 * Android has no data check yet (iOS `DataParityMonitor`: the server `count()` probes, the two-look confirm, the reloads
 * and the device log), so there is no last check: the text is the rulebook's answer for no entry, and "Check now" is
 * left out (known issue #36).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DataHealthData(
    private val engine: RulebookEngine,
    listener: PlannedListener,
    platformConfig: Flow<PlatformConfigSnapshot>,
    private val session: Session,
    private val waitMs: Long = 5_000,
) {
    private val isAdmin = session.permissionLevel == "admin"

    /** `platformConfig/app` once it has answered ([Read]); null until then. */
    private data class ConfigRead(val config: JsonObject?)

    private val config: Flow<ConfigRead?> = platformConfig
        .map { snap -> if (!snap.failed && snap.fromCache && snap.config == null) null else ConfigRead(snap.config) }
        .onStart { emit(null) }
        .distinctUntilChanged()

    /** The organisation document's latest rows (null before the first). */
    private val organization: Flow<PlannedRows?> = listener.listenOrganization(session.organizationId)
        .map<PlannedRows, PlannedRows?> { it }
        .onStart { emit(null) }
        .distinctUntilChanged()

    private val waited: Flow<Boolean> = flow { emit(false); delay(waitMs); emit(true) }

    val state: Flow<AccountLoad<DataHealth>> = combine(config, organization, waited) { cfg, rows, waited -> Triple(cfg, rows, waited) }
        .mapLatest { (cfg, rows, waited) -> build(cfg, rows, waited) }
        .distinctUntilChanged()

    private suspend fun build(cfg: ConfigRead?, rows: PlannedRows?, waited: Boolean): AccountLoad<DataHealth> {
        val orgAnswered = rows != null && (!rows.fromCache || rows.failedSources > 0)
        val orgCached = rows?.documents?.firstOrNull()?.data
        if (cfg == null || !orgAnswered) {
            if (!waited) return AccountLoad.Loading
            // Offline after the wait: a cached organisation document and config are still worth showing; nothing is not.
            if (cfg == null || orgCached == null) return AccountLoad.RulesUnavailable
        }
        val orgDoc = rows?.documents?.firstOrNull()?.data
        val offline = rows == null || rows.fromCache || rows.failedSources > 0
        val enabled = engine.dataCheckPanelEnabled(cfg.config, session.organizationId) ?: return AccountLoad.RulesUnavailable
        val visible = orgDoc != null && (engine.dataCheckPanelVisible(isAdmin, enabled) ?: return AccountLoad.RulesUnavailable)
        if (!visible) return AccountLoad.Ready(DataHealth(panelVisible = false, summary = null), offline)
        val summary = engine.dataParitySummary(entry = null, timeZone = session.timeZone) ?: return AccountLoad.RulesUnavailable
        return AccountLoad.Ready(DataHealth(panelVisible = true, summary = summary), offline)
    }
}
