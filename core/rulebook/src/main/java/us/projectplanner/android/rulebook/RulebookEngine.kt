package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/**
 * The one way Android asks the shared rulebook a question. It is the Android twin of iOS
 * `CanonicalBusinessEngine.swift`: a JSON array of arguments goes in, the packed function's JSON result comes out.
 *
 * Kotlin never works a business answer out itself (AGENTS.md, "Never write a second calculator"). When the engine
 * can't answer, the result is [RuleAnswer.NoAnswer] and the screen says "Couldn't load the rules — try again".
 * It never shows a guessed value.
 */
interface RulebookEngine {
    /** Where the engine is: starting, ready, unsupported on this phone, or failed. */
    val state: StateFlow<EngineState>

    /** Starts the engine if it isn't running. Safe to call many times; only the first call does the work. */
    suspend fun start()

    /**
     * Calls `ProjectPlannerCanonical[function].apply(null, args)`.
     *
     * @param memo true only for pure functions whose answer depends on nothing but [args]; the answer is then kept
     *   in a small in-memory cache keyed by function and arguments (like the iOS 64-entry memo).
     */
    suspend fun call(function: String, args: JsonArray, memo: Boolean = false): RuleAnswer

    /** Many calls in one trip to the engine. A screen asks for everything it needs this way. */
    suspend fun batch(calls: List<RuleCall>): List<RuleAnswer>
}

/**
 * One function call for [RulebookEngine.batch]. With [constant] true, [function] names an exported value instead (for
 * example `SUBSCRIPTION_LAPSED_MESSAGE`), read like iOS `CanonicalBusinessEngine.constant`, and [args] is ignored.
 */
data class RuleCall(val function: String, val args: JsonArray, val constant: Boolean = false)

/** An exported constant of the rulebook, such as `SUBSCRIPTION_LAPSED_MESSAGE`. iOS: `CanonicalBusinessEngine.constant`. */
suspend fun RulebookEngine.constant(name: String): RuleAnswer =
    batch(listOf(RuleCall(name, JsonArray(emptyList()), constant = true))).single()

/** The answer to one call. */
sealed interface RuleAnswer {
    /** The function's result, as JSON. A function that returned `undefined` gives JSON `null`, as on iOS. */
    data class Value(val json: JsonElement) : RuleAnswer

    /** No answer: the engine isn't ready, the function is missing, it threw, or it timed out. Never guess. */
    data class NoAnswer(val reason: String) : RuleAnswer
}

/** The answer's JSON, or null when there was no answer. */
fun RuleAnswer.valueOrNull(): JsonElement? = (this as? RuleAnswer.Value)?.json

sealed interface EngineState {
    data object Starting : EngineState

    /** Ready to answer. [stamp] is the rulebook the packed script reports about itself. */
    data class Ready(val stamp: RulebookStamp, val startupMillis: Long) : EngineState

    /**
     * This phone can't run the engine. The app shows "This phone needs Android System WebView updated" with a
     * Play Store button. [missing] names what was missing, for the error report.
     */
    data class Unsupported(val missing: String) : EngineState

    /** The engine could not start: the mirrored pack didn't match itself, or the script didn't load. */
    data class Failed(val reason: String) : EngineState
}
