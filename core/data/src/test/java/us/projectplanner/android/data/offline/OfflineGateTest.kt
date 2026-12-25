package us.projectplanner.android.data.offline

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The gate's plumbing with canned answers copied from web lib/canonical/offlinePolicy.ts. The real rulebook is
 * tested on the emulator (core/rulebook OfflineRulesTest).
 */
@OptIn(ExperimentalCoroutinesApi::class)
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
                // The 1.124.0 pack's answers (node run, 14 Dec) for these ids.
                when (a[0].jsonPrimitive.content) {
                    "booking.create", "works.my_list", "notifications.mark_read" -> "allowedOffline"
                    "view.warnings" -> "readOnlyOffline"
                    "annual_leave.cancel_request", "annual_leave.change_slot" -> "onlineOnly"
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

    @Test fun offlineMyListAndMarkReadWork() = runTest {
        assertEquals(ActionGate.Enabled, OfflineGate(Canned(rules)).gate("works.my_list", online = false))
        assertEquals(ActionGate.Enabled, OfflineGate(Canned(rules)).gate("notifications.mark_read", online = false))
    }

    @Test fun offlineALeaveCancelOrSlotChangeIsGreyed() = runTest {
        for (id in listOf("annual_leave.cancel_request", "annual_leave.change_slot")) {
            assertEquals(ActionGate.Disabled("Connect to the internet to change this"), OfflineGate(Canned(rules)).gate(id, online = false))
        }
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

    /** Known issue #792: a held button's Try again asks the table again while it had no answer, and never once it has. */
    @Test fun tryAgainAsksTheTableAgainWhileItHadNoAnswer() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        val asks = mutableListOf<String>()
        var answers = false
        val engine = Canned(rules + ("offlineAvailability" to { a: JsonArray -> asks += a[0].jsonPrimitive.content; if (answers) JsonPrimitive("onlineOnly") else JsonNull }))
        val seen = mutableListOf<ActionGate>()
        backgroundScope.launch { OfflineGate(engine).watch("users.pay_rate", MutableStateFlow(false), retries.asked).collect { seen += it } }
        assertEquals(listOf<ActionGate>(ActionGate.RulesUnavailable), seen)
        answers = true
        retries.askAndWait()
        assertEquals(ActionGate.Disabled("Connect to the internet to change this"), seen.last())
        val asked = asks.size
        retries.askAndWait()
        assertEquals("it has its answer", asked, asks.size)
    }
}
