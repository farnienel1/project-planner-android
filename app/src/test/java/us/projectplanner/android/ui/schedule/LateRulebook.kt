package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonArray
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * [rules], busy: from [holds] until [answers] nothing asked of [late] is answered. The other stand-ins answer at once, so a second
 * tap never meets a first one that is still waiting, as it does on a phone.
 */
internal class LateRulebook(private val rules: RulebookEngine, private vararg val late: String) : RulebookEngine by rules {
    private var gate: CompletableDeferred<Unit>? = null

    fun holds() {
        gate = CompletableDeferred()
    }

    fun answers() {
        gate?.complete(Unit)
    }

    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
        if (function in late) gate?.await()
        return rules.call(function, args, memo)
    }

    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
        if (calls.any { it.function in late }) gate?.await()
        return rules.batch(calls)
    }
}
