package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.watch
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewSensitiveProfile
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetExportOwnSheetNotice
import us.projectplanner.android.rulebook.valueOrNull

/** What User timesheets needs for its export parts, besides the lists. */
data class ExportOptions(
    /** `offlineAvailability('timesheets.export')`: whether the buttons may be pressed, or why not. */
    val gate: ActionGate,
    /** `SENSITIVE_EXPORT_OPTION_LABEL`; null: this person never sees the switch (`canViewSensitiveProfile`). */
    val taxIdsLabel: String?,
    /** `timesheetExportOwnSheetNotice`; null: nothing to say, or their own sheet could not be read (iOS and web say nothing then). */
    val ownSheetNotice: String?,
)

/**
 * The export parts of User timesheets that follow the page (parity A66; iOS `OperativeTimesheetsView`'s
 * `SensitiveExportToggle`, `.onlineOnly` and `refreshOwnSheetExportNotice`). Read only.
 */
class TimesheetExportPage(
    private val engine: RulebookEngine,
    private val gate: OfflineGate,
    private val session: Session,
    private val pay: PayData,
    private val online: Flow<Boolean>,
) {
    val options: Flow<ExportOptions> =
        combine(gate.watch(TimesheetExporter.ACTION, online.distinctUntilChanged(), pay.asked), taxIdsLabel(), ownSheetNotice(), ::ExportOptions)
            .distinctUntilChanged()

    private fun taxIdsLabel(): Flow<String?> = pay.base.map { load ->
        val role = (load as? PayLoad.Ready)?.value?.role ?: return@map null
        // iOS and web ask it of nobody in particular (""): the admin half of the rule.
        if (engine.canViewSensitiveProfile(session.uid, "", role) == true) engine.textConstant("SENSITIVE_EXPORT_OPTION_LABEL") else null
    }.distinctUntilChanged()

    /**
     * The viewer's own sheet of the current pay run: signed (not waiting for them to sign it again) and not exported. Their
     * sheet is read as their own page reads it ([PayData.sheet]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun ownSheetNotice(): Flow<String?> = pay.myTimesheets
        .map { load -> (load as? PayLoad.Ready)?.value?.takeUnless { it.runUnsure }?.let { it.currentDocumentId to it.run } }
        .distinctUntilChanged()
        .flatMapLatest { current ->
            if (current == null) flowOf(null)
            else pay.sheet(current.first, session.uid, current.second.startDayKey, current.second.endDayKey).map { load ->
                val sheet = (load as? PayLoad.Ready)?.value?.takeIf { it.exists } ?: return@map null
                // Until the labour is worked out nobody knows whether it waits to be signed again.
                val again = (sheet.labour as? SheetLabour.Ready)?.takeIf { it.held == null }?.mustSignAgain
                val signed = when {
                    !sheet.operativeSigned -> false
                    again == null && sheet.bucket != "exported" -> return@map null
                    else -> again != true
                }
                (engine.timesheetExportOwnSheetNotice(signed, sheet.bucket == "exported").valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
            }
        }
        .distinctUntilChanged()
}
