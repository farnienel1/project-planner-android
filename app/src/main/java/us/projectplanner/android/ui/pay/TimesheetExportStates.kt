package us.projectplanner.android.ui.pay

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import us.projectplanner.android.data.ExportSheet
import us.projectplanner.android.data.UnfinishedExports

/** What the export parts of User timesheets show. */
data class TimesheetExportUi(
    val exporting: Boolean = false,
    /** The document whose PDF is being made. */
    val downloading: String? = null,
    /** The last export's or download's words; [failed] draws them red. */
    val message: String? = null,
    val failed: Boolean = false,
    /** [message] is about an export the app was closed in: it stays until it is dismissed, as on web. */
    val unfinished: Boolean = false,
    /** Who was left out of the last export, and why. */
    val left: List<String> = emptyList(),
    /** "Rebuild this PDF?" is open: the row and the rulebook's words. */
    val rebuild: Pair<ExportSheet, String>? = null,
    /** A PDF ready for the share sheet; taken once. */
    val share: File? = null,
    /** Sheets were just exported: the page goes to Exported once, as iOS does. */
    val showExported: Boolean = false,
) {
    val busy: Boolean get() = exporting || downloading != null

    companion object {
        /**
         * Download PDF has made its file: [kept] goes to the share sheet, or [notKept] says that the phone could not keep it
         * (null). [note]: what the PDF is without, said on the page ([ExportDownload.Ready.note]).
         */
        fun downloaded(kept: File?, notKept: String, note: String? = null) =
            if (kept == null) TimesheetExportUi(message = notKept, failed = true) else TimesheetExportUi(message = note, failed = note != null, share = kept)
    }
}

/**
 * One state for each person and organisation (`UnfinishedExports.owner`), and one run at a time on the phone.
 * [interruptedWords] says that an export of these people never came to its end.
 */
class TimesheetExportStates(private val unfinished: UnfinishedExports, private val interruptedWords: (names: List<String>) -> String) {
    private val states = MutableStateFlow<Map<String, TimesheetExportUi>>(emptyMap())
    val all: StateFlow<Map<String, TimesheetExportUi>> = states.asStateFlow()

    /**
     * [owner]'s run starts as [next]. False while one is going: their own is on their page already; another account's or
     * organisation's is not, so the press is answered with [held].
     */
    fun begin(owner: String, next: TimesheetExportUi, held: () -> String): Boolean {
        while (true) {
            val now = states.value
            val running = now.entries.firstOrNull { it.value.busy }?.key
            if (running == owner) return false
            val then = if (running == null) next else TimesheetExportUi(message = held(), failed = true)
            if (states.compareAndSet(now, now + (owner to then))) return running == null
        }
    }

    fun end(owner: String, last: TimesheetExportUi) = states.update { it + (owner to last) }

    /** Changes what [owner]'s page shows, unless a run is going. */
    fun changeIfIdle(owner: String, change: (TimesheetExportUi) -> TimesheetExportUi) = states.update { now ->
        val ui = now[owner] ?: TimesheetExportUi()
        if (ui.busy) now else now + (owner to change(ui))
    }

    /** What is said of an export that never came to its end (the app was closed, or something broke), or null when there is none. */
    fun interrupted(owner: String): TimesheetExportUi? =
        unfinished.names(owner)?.let { TimesheetExportUi(message = interruptedWords(it), failed = true, unfinished = true) }

    /** The page opened: tells an interrupted export. Asked only while no run is going, which has then removed its own entry. */
    fun tellInterrupted(owner: String) = changeIfIdle(owner) { ui -> interrupted(owner) ?: if (ui.unfinished) TimesheetExportUi() else ui }

    fun dismiss(owner: String) {
        unfinished.end(owner)
        changeIfIdle(owner) { TimesheetExportUi() }
    }
}
