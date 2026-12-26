package us.projectplanner.android.ui.warnings

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest
import us.projectplanner.android.data.WarningsState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.WarningsLoadingCopy
import us.projectplanner.android.rulebook.WarningsWaitNote
import us.projectplanner.android.rulebook.warningsWaitNote
import us.projectplanner.android.rulebook.warningsWaitRecheckSeconds
import us.projectplanner.android.rulebook.warningsWeakSignalSeconds

/** The page while its scan has not finished: `WARNINGS_LOADING_COPY` ([words], null until it answers) and the [note] with it. */
data class WarningsWaiting(val words: WarningsLoadingCopy? = null, val note: WarningsWaitNote? = null)

/** What the rule needs to know of the page at one moment. Data readiness only (iOS `isWaitingForServer`); the words are the rule's. */
internal data class WarningsWait(val online: Boolean, val liveScanDone: Boolean, val waitingForServer: Boolean, val refreshing: Boolean, val savedListShown: Boolean) {
    /** The note can still change with nothing but time. */
    val changesWithTime: Boolean get() = online && !liveScanDone && waitingForServer && !refreshing

    companion object {
        /**
         * [scan]: the last answer of the scan under way, null before its first; [onScreen]: the list on the page. A list from
         * this phone's copy alone ([WarningsState.Ready.cacheOnly]) is a saved one, and one with nothing in it is never shown
         * as such. A scan that has not said anything yet is working, not waiting for the server.
         */
        fun of(scan: WarningsState?, onScreen: WarningsState.Ready?, online: Boolean, refreshing: Boolean) = WarningsWait(
            online = online,
            liveScanDone = onScreen != null && !onScreen.cacheOnly,
            waitingForServer = scan == WarningsState.Loading || (scan as? WarningsState.Ready)?.cacheOnly == true,
            refreshing = refreshing,
            savedListShown = onScreen != null && onScreen.cacheOnly && onScreen.active.isNotEmpty(),
        )
    }
}

/**
 * The note on the page until its first live scan is done (`warningsWaitNote`, 1.196.0): asked on every change, once the wait
 * reaches `WARNINGS_WEAK_SIGNAL_SECONDS`, and every `WARNINGS_WAIT_RECHECK_SECONDS` after that. Null: nothing to say, or no answer.
 */
internal class WarningsWaitNotes(private val engine: RulebookEngine, private val timeZone: String, private val clock: TimeSource = TimeSource.Monotonic) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun of(waits: Flow<WarningsWait>): Flow<WarningsWaitNote?> = flow {
        val opened = clock.markNow()
        emitAll(
            waits.distinctUntilChanged().transformLatest { wait ->
                while (true) {
                    val waited = opened.elapsedNow()
                    val note = engine.warningsWaitNote(
                        online = wait.online, liveScanDone = wait.liveScanDone, waitingForServer = wait.waitingForServer, waitedSeconds = waited.inWholeSeconds,
                        refreshing = wait.refreshing, savedAt = NOT_KNOWN.takeIf { wait.savedListShown }, timeZone = timeZone,
                    )
                    emit(note?.takeIf { it.text.isNotEmpty() })
                    if (!wait.changesWithTime) return@transformLatest
                    val weak = (engine.warningsWeakSignalSeconds() ?: return@transformLatest).seconds
                    delay(if (waited < weak) weak - waited else (engine.warningsWaitRecheckSeconds() ?: return@transformLatest).seconds)
                }
            },
        )
    }.distinctUntilChanged()

    private companion object {
        /** The phone's copy keeps no moment for the whole list, so the words say no time rather than one that may be too new. */
        const val NOT_KNOWN = "not known"
    }
}
