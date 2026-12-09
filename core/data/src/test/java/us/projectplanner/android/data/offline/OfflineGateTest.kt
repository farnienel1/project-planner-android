package us.projectplanner.android.data.offline

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The gate's plumbing with canned answers copied from web lib/canonical/offlinePolicy.ts. The real rulebook is
 * tested on the emulator (core/rulebook OfflineRulesTest).
 */
class OfflineGateTest {
    private class Canned(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "offlineAvailability" to { a ->
            JsonPrimitive(
                when (a[0].jsonPrimitive.content) {
                    "booking.create" -> "allowedOffline"
                    "view.warnings" -> "readOnlyOffline"
                    else -> "onlineOnly"
                },
            )
        },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
    )

    @Test fun onlineEveryControlWorks() = runTest {
        assertEquals(ActionGate.Enabled, OfflineGate(Canned(rules)).gate("users.pay_rate", online = true))
    }

    @Test fun offlineAnAllowedActionWorks() = runTest {
        assertEquals(ActionGate.Enabled, OfflineGate(Canned(rules)).gate("booking.create", online = false))
    }

    @Test fun offlineAReadOnlyViewIsNotGreyed() = runTest {
        assertEquals(ActionGate.Enabled, OfflineGate(Canned(rules)).gate("view.warnings", online = false))
    }

    @Test fun offlineAnOnlineOnlyActionIsGreyedWithTheRulebooksMessage() = runTest {
        assertEquals(
            ActionGate.Disabled("Connect to the internet to change this"),
            OfflineGate(Canned(rules)).gate("users.pay_rate", online = false),
        )
    }

    @Test fun noAnswerIsNeverAGuess() = runTest {
        assertEquals(ActionGate.RulesUnavailable, OfflineGate(Canned(emptyMap())).gate("booking.create", online = true))
        assertEquals(
            ActionGate.RulesUnavailable,
            OfflineGate(Canned(rules - "OFFLINE_ONLINE_ONLY_MESSAGE")).gate("users.pay_rate", online = false),
        )
    }
}
