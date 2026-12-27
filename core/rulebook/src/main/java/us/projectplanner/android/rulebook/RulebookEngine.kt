package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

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
     *   in an in-memory cache keyed by function and arguments (as the iOS memo), bounded in number and in size.
     */
    suspend fun call(function: String, args: JsonArray, memo: Boolean = false): RuleAnswer

    /** Many calls in one trip to the engine. A screen asks for everything it needs this way. */
    suspend fun batch(calls: List<RuleCall>): List<RuleAnswer>

    /**
     * Where the list wrappers measure what they are about to send ([batchInTrips]): a page may ask from the main thread, and a long list takes
     * a moment to go through. A stand-in with no threads of its own measures where it is asked.
     */
    val measuresOn: CoroutineContext get() = EmptyCoroutineContext
}

/**
 * One function call for [RulebookEngine.batch]. With [constant] true, [function] names an exported value instead (for
 * example `SUBSCRIPTION_LAPSED_MESSAGE`), read like iOS `CanonicalBusinessEngine.constant`, and [args] is ignored.
 *
 * [mapKeys]: for a rule whose one input object holds a JavaScript `Map` (web passes `Map<string, string>`, which JSON
 * cannot carry), the keys of `args[0]` whose JSON-object value becomes `new Map(Object.entries(value))` inside the
 * engine before the call. Nothing else is changed; a `null` or an array is left as it is. The twin of iOS
 * `CanonicalBusinessEngine.callJSON(_:input:mapKeys:)`. Empty (the default) for every other call.
 *
 * [sortWith]: [function] names an exported comparator and `args[0]` is a list; the answer is a copy of that list sorted
 * inside the engine with the comparator itself, `args[0].slice().sort(ProjectPlannerCanonical[function])`, as iOS sorts
 * with a rulebook comparator in its script (for example `visibleSortedInboxNotifications`'
 * `.sort(ProjectPlannerCanonical.compareInboxNotificationsByCreatedAt)`). Kotlin never sorts by a rule itself. Not a
 * list: no answer. False (the default) for every other call.
 *
 * [dateArgs]: for a rule that takes a JavaScript `Date` (JSON cannot carry one), the indexes of [args] that hold an
 * ISO-8601 instant; each becomes `new Date(value)` inside the engine before the call, as iOS builds
 * `new Date(<iso>)` in its script (for example `CanonicalBusinessEngine.clockMinutesFromDeliveryInstant` and
 * `formatMaterialDeliveryRequired`). A value that is not a string or not a valid instant is no answer (iOS returns nil).
 * Empty (the default) for every other call.
 *
 * At most one of [constant], [mapKeys], [sortWith] and [dateArgs] is set: the script can read a call only one way, so a
 * call that asks for two is refused when it is built instead of one silently winning.
 */
data class RuleCall(
    val function: String,
    val args: JsonArray,
    val constant: Boolean = false,
    val mapKeys: List<String> = emptyList(),
    val sortWith: Boolean = false,
    val dateArgs: List<Int> = emptyList(),
) {
    init {
        require(listOf(constant, mapKeys.isNotEmpty(), sortWith, dateArgs.isNotEmpty()).count { it } <= 1) {
            "RuleCall $function: set only one of constant, mapKeys, sortWith or dateArgs"
        }
    }
}

/** An exported constant of the rulebook, such as `SUBSCRIPTION_LAPSED_MESSAGE`. iOS: `CanonicalBusinessEngine.constant`. */
suspend fun RulebookEngine.constant(name: String): RuleAnswer =
    batch(listOf(RuleCall(name, JsonArray(emptyList()), constant = true))).single()

/**
 * Calls `ProjectPlannerCanonical[function](input)` after turning each key of [input] named in [mapKeys] whose value is a
 * JSON object into a JavaScript `Map` ([RuleCall.mapKeys]). iOS: `CanonicalBusinessEngine.callJSON(_:input:mapKeys:)`
 * (for example `linkedRosterRowFor`'s `emailClaims`, which the rule reads with `.get(email)`). Never memoised, as on
 * iOS. No answer when the engine has none, as for [RulebookEngine.call].
 */
suspend fun RulebookEngine.callWithMaps(function: String, input: JsonObject, mapKeys: List<String>): RuleAnswer =
    batch(listOf(RuleCall(function, JsonArray(listOf(input)), mapKeys = mapKeys))).single()

/**
 * Calls `ProjectPlannerCanonical[function].apply(null, args)` after turning each argument at [dateArgs] (an ISO-8601
 * instant) into a JavaScript `Date` ([RuleCall.dateArgs]), as iOS passes `new Date(<iso>)` in its script. Never
 * memoised. No answer when the engine has none or a value is not an instant.
 */
suspend fun RulebookEngine.callWithDates(function: String, args: JsonArray, dateArgs: List<Int>): RuleAnswer =
    batch(listOf(RuleCall(function, args, dateArgs = dateArgs))).single()

/** The answer to one call. */
sealed interface RuleAnswer {
    /** The function's result, as JSON. A function that returned `undefined` gives JSON `null`, as on iOS. */
    data class Value(val json: JsonElement) : RuleAnswer

    /**
     * No answer: the engine isn't ready, the function is missing, it threw, or it timed out. Never guess. [threw]: the
     * engine is well and the function itself failed on what this call gave it, so asking again changes nothing and the
     * other calls of the list still have their answers (known issue #824).
     */
    data class NoAnswer(val reason: String, val threw: Boolean = false) : RuleAnswer
}

/** Whether the function itself failed on what this call gave it ([RuleAnswer.NoAnswer.threw]). */
val RuleAnswer.threw: Boolean get() = (this as? RuleAnswer.NoAnswer)?.threw == true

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
