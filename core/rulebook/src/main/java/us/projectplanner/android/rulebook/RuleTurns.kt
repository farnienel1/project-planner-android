package us.projectplanner.android.rulebook

import androidx.javascriptengine.EvaluationFailedException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/** One of the engine's own time limits ran out. Deliberately NOT a CancellationException, so it is never mistaken for
 *  the caller cancelling, and never escapes as one. */
class EngineTimeoutException(what: String, limit: Duration) : Exception("$what took longer than $limit")

/** Runs [block] within [limit]; on overrun throws [EngineTimeoutException], never a cancellation. */
internal suspend fun <T : Any> engineTimeout(what: String, limit: Duration, block: suspend () -> T): T =
    withTimeoutOrNull(limit) { block() } ?: throw EngineTimeoutException(what, limit)

/** The isolate rule calls go to now. [generation] goes up by one each time the engine is started or rebuilt. */
internal class RunningIsolate<I : Any>(val isolate: I, val generation: Int)

/**
 * The queue of rule calls. An isolate runs one script at a time, so calls sent together only wait inside it, where their
 * time limits were already running: on a slow phone one page's long trip made another page's short one "take too long".
 * Here a trip is sent when the isolate is free, first come first served, and its time starts then.
 *
 * - Waiting for the turn has no limit of its own: each trip before it is stopped by its own limit. A caller that goes away
 *   while waiting leaves the queue at once.
 * - An evaluation cannot be stopped, so one that is running keeps the turn until it ends or its time is up, even when its
 *   caller has gone (the caller itself is free at once). The next trip's time then never pays for it.
 * - The isolate is read once the turn has come, never before, so a trip that waited while the engine was rebuilt goes to the
 *   new one. An isolate that died or hung is never sent another trip ([lost]).
 * - Rebuilding is done without the turn. A dead isolate's trip is sent once more, one that took too long is not.
 *
 * Nothing here knows Android, so the JVM tests run it with a stand-in isolate (`RuleTurnsTest`).
 */
internal class RuleTurns<I : Any>(
    /** The engine's own: it outlives the callers, and its clock is the one the limits use. */
    private val scope: CoroutineScope,
    private val running: suspend () -> RunningIsolate<I>?,
    private val evaluate: suspend (isolate: I, code: String) -> String,
    private val limit: () -> Duration,
    /** Replaces the isolate of this generation, once however many ask; afterwards [running] gives a newer one, or none. */
    private val rebuild: suspend (generation: Int) -> Unit,
    private val notRunning: () -> String,
) {
    private val turn = Mutex()

    /** The generation whose isolate died or hung: no trip goes to it any more. Generations start at 1. */
    @Volatile private var lost = 0

    /** One trip to the isolate, and what came of it. */
    private sealed interface Trip {
        class Answered(val text: String) : Trip

        /** The script itself refused (each call already catches its own errors, so this is rare). */
        class Refused(val why: String?) : Trip
        class TooSlow(val why: String?, val generation: Int) : Trip
        class Died(val why: String, val generation: Int) : Trip
    }

    /** All of [calls] in one trip: an answer for each, in the same order. */
    suspend fun ask(calls: List<RuleCall>): List<RuleAnswer> {
        val code = JsCalls.batch(calls)
        for (attempt in 0..1) {
            when (val came = trip(code)) {
                null -> return calls.noAnswer(notRunning())
                is Trip.Answered -> return JsCalls.parseBatch(came.text, calls)
                is Trip.Refused -> return calls.noAnswer("script error: ${came.why}")
                is Trip.TooSlow -> {
                    // A call that hangs would block every later call, so rebuild the engine, but don't retry the call.
                    rebuild(came.generation)
                    return calls.noAnswer(came.why ?: "timed out")
                }
                is Trip.Died -> {
                    if (attempt == 1) return calls.noAnswer("engine died twice: ${came.why}")
                    rebuild(came.generation)
                }
            }
        }
        return calls.noAnswer("unreachable")
    }

    /** Null: the engine isn't running. */
    private suspend fun trip(code: String): Trip? {
        val current = myTurn() ?: return null
        // In the engine's scope, not the caller's: the turn is given up when the isolate is free, not when the caller goes.
        val evaluation = scope.async<Trip> {
            try {
                Trip.Answered(engineTimeout("a rule call", limit()) { evaluate(current.isolate, code) })
            } catch (e: EngineTimeoutException) {
                lost = current.generation
                Trip.TooSlow(e.message, current.generation)
            } catch (e: EvaluationFailedException) {
                Trip.Refused(e.message)
            } catch (e: Exception) {
                // IsolateTerminatedException, SandboxDeadException, a closed isolate. Also a cancellation: no caller can
                // cancel this, so it could only be the isolate giving up (or the engine's scope ending, which ends this too).
                lost = current.generation
                Trip.Died(e.javaClass.simpleName, current.generation)
            }
        }
        evaluation.invokeOnCompletion { turn.unlock() }
        return evaluation.await()
    }

    /** Waits for the turn and keeps it, with the isolate as it is by then. Null, and the turn given up: there is none. */
    private suspend fun myTurn(): RunningIsolate<I>? {
        while (true) {
            turn.lock()
            val current = try {
                running()
            } catch (e: Throwable) {
                turn.unlock()
                throw e
            }
            if (current != null && current.generation != lost) return current
            turn.unlock()
            if (current == null) return null
            // Whoever lost it may still be on the way to rebuild it, or have gone away: whoever is first does it.
            rebuild(current.generation)
        }
    }

    private fun List<RuleCall>.noAnswer(reason: String): List<RuleAnswer> = map { RuleAnswer.NoAnswer(reason) }
}
