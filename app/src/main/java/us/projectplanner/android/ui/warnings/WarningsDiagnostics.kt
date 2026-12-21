package us.projectplanner.android.ui.warnings

import android.util.Log

/**
 * Why Warnings could not load, or which checks could not run, written to the device log once each time it changes
 * (owner report 21 Dec: the page said only "Couldn't load the rules"). The words are the data layer's developer names
 * ([us.projectplanner.android.data.WarningsState.RulesUnavailable.failed]); nothing here decides a warning.
 */
internal object WarningsDiagnostics {
    private const val TAG = "Warnings"

    /** The gate (`taskViewerRole`, `canViewStaffWarnings`) had no answer. */
    const val GATE = "canViewStaffWarnings"

    @Volatile private var lastFailed: String? = null
    @Volatile private var lastSkipped: List<String> = emptyList()

    /** [failed], logged when it differs from the last one logged. */
    fun logged(failed: String): String {
        if (lastFailed != failed) {
            lastFailed = failed
            log("Couldn't load the rules: $failed")
        }
        return failed
    }

    /** [skipped], logged when it differs from the last list logged. */
    fun loggedSkipped(skipped: List<String>): List<String> {
        if (lastSkipped != skipped) {
            lastSkipped = skipped
            lastFailed = null
            if (skipped.isNotEmpty()) log("Some checks could not run: ${skipped.joinToString()}")
        }
        return skipped
    }

    // `Log` is a stub off the device (JVM tests): never let the log break the page.
    private fun log(text: String) {
        runCatching { Log.w(TAG, text) }
    }
}
