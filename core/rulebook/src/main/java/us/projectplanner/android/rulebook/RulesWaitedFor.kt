package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray

/**
 * The rules as a page asks them: a question that has no answer because the engine was lost waits until the engine is back
 * ([EngineState.Ready]) and is put to it again. Most pages ask what they need once, as they open or as something is typed, and
 * keep the answer; while "Couldn't load the rules" lay over the open app they would keep "no answer" for good (known issue
 * #1761). A page that is left stops asking, as with any question.
 *
 * Any other silence is handed on at once, as [engine] gives it: a function that failed on what it was given, or a well engine
 * that took too long. So is the lost engine's when the person who asked goes ([person] is somebody else than [whoAsks] gave):
 * a save of theirs is never taken up for the next one.
 *
 * Only for what a page asks. What runs without one (a sign-out, the lock, a send in the background) must not wait for somebody
 * to press "Try again".
 */
class RulesWaitedFor(
    private val engine: RulebookEngine,
    private val whoAsks: () -> String?,
    private val person: Flow<String?>,
) : RulebookEngine by engine {
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
        onceThereIsAnEngine({ engine.call(function, args, memo) }) { it.lost }

    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
        onceThereIsAnEngine({ engine.batch(calls) }) { answers -> answers.any { it.lost } }

    private suspend fun <A> onceThereIsAnEngine(ask: suspend () -> A, unanswered: (A) -> Boolean): A {
        val asker = whoAsks()
        while (true) {
            val before = engine.state.value
            val answer = ask()
            if (!unanswered(answer)) return answer
            // The same engine all along: it is well, and this is its answer.
            if (before is EngineState.Ready && engine.state.value === before) return answer
            val back = combine(engine.state, person) { state, now -> if (now != asker) false else if (state is EngineState.Ready) true else null }.first { it != null }
            if (back != true) return answer
        }
    }

    private val RuleAnswer.lost get() = this is RuleAnswer.NoAnswer && !threw
}
