package us.projectplanner.android.ui.warnings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.ClashApprovalResult
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind
import us.projectplanner.android.ui.booking.BookingEditRouting.Outcome

/**
 * Warnings' words after Approve / Un-approve / the trash, the trash's order (the dismissal only after a delete that went
 * ahead), and each person's sort. `parseWarningsSortDirection` is canned as the packed canonical-business.js answered it
 * with node: null → `oldest`, `newest` → `newest`, `NEWEST` → `oldest`, `oldest` → `oldest`.
 */
class WarningsActionsTest {
    @Test fun approveSaysIosWords() {
        assertNull(WarningsActions.approveMessage(ClashApprovalResult.Saved))
        assertEquals(WarningsMessageKind.APPROVE_REFUSED, WarningsActions.approveMessage(ClashApprovalResult.NotAllowed))
        assertEquals(WarningsMessageKind.APPROVE_REFUSED, WarningsActions.approveMessage(ClashApprovalResult.Failed("x", "permission-denied")))
        assertEquals(WarningsMessageKind.APPROVE_FAILED, WarningsActions.approveMessage(ClashApprovalResult.Failed("x", "unavailable")))
        assertEquals(WarningsMessageKind.ONLINE_ONLY, WarningsActions.approveMessage(ClashApprovalResult.OnlineOnly))
        assertEquals(WarningsMessageKind.RULES_UNAVAILABLE, WarningsActions.approveMessage(ClashApprovalResult.RulesUnavailable))
        assertEquals(WarningsMessageKind.PENDING_SYNC, WarningsActions.approveMessage(ClashApprovalResult.PendingSync))
    }

    @Test fun unapproveSaysIosWords() {
        assertNull(WarningsActions.unapproveMessage(ClashApprovalResult.Saved))
        assertEquals(WarningsMessageKind.UNAPPROVE_REFUSED, WarningsActions.unapproveMessage(ClashApprovalResult.NotAllowed))
        // iOS: any error is "Could not un-approve this clash. …", a refusal included.
        assertEquals(WarningsMessageKind.UNAPPROVE_FAILED, WarningsActions.unapproveMessage(ClashApprovalResult.Failed("x", "permission-denied")))
        assertEquals(WarningsMessageKind.ONLINE_ONLY, WarningsActions.unapproveMessage(ClashApprovalResult.OnlineOnly))
    }

    @Test fun aSavedOrQueuedDismissalIsSilent() {
        assertNull(WarningsActions.dismissMessage(ClashApprovalResult.Saved))
        assertNull(WarningsActions.dismissMessage(ClashApprovalResult.PendingSync))
        assertEquals(WarningsMessageKind.DISMISS_FAILED, WarningsActions.dismissMessage(ClashApprovalResult.Failed("x", null)))
        assertEquals(WarningsMessageKind.DISMISS_FAILED, WarningsActions.dismissMessage(ClashApprovalResult.OnlineOnly))
        assertEquals(WarningsMessageKind.RULES_UNAVAILABLE, WarningsActions.dismissMessage(ClashApprovalResult.RulesUnavailable))
    }

    @Test fun theClashIsDismissedOnlyAfterTheDeleteWentAhead() = runTest {
        for (wentAhead in listOf(Outcome.Message(MessageKind.DELETED), Outcome.Message(MessageKind.PENDING_SYNC), Outcome.DeletedWithWarning("signed"))) {
            var dismissed = 0
            val (outcome, dismissal) = WarningsActions.removeThenDismiss({ wentAhead }, { dismissed++; ClashApprovalResult.Saved })
            assertEquals(wentAhead, outcome)
            assertEquals(ClashApprovalResult.Saved, dismissal)
            assertEquals(1, dismissed)
        }
        for (stopped in listOf<BookingEditRouting.Outcome>(
            Outcome.NotDeleted("refused"),
            Outcome.Message(MessageKind.NOT_ALLOWED),
            Outcome.Message(MessageKind.RULES_UNAVAILABLE),
            Outcome.Message(MessageKind.TEXT, "refused"),
        )) {
            var dismissed = 0
            val (outcome, dismissal) = WarningsActions.removeThenDismiss({ stopped }, { dismissed++; ClashApprovalResult.Saved })
            assertEquals(stopped, outcome)
            assertNull(dismissal)
            assertEquals(0, dismissed)
        }
    }

    private class Canned(private val answers: Boolean = true) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (!answers || function != "parseWarningsSortDirection") return RuleAnswer.NoAnswer("not canned")
            val raw = (args[0] as? JsonPrimitive)?.takeUnless { args[0] is JsonNull }?.content
            return RuleAnswer.Value(JsonPrimitive(if (raw == "newest") "newest" else "oldest"))
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private class MemoryStore : WarningsSortStore {
        val values = mutableMapOf<String, String>()
        override fun get(key: String): String? = values[key]
        override fun set(key: String, value: String) { values[key] = value }
    }

    @Test fun eachPersonKeepsTheirOwnSort() = runTest {
        val store = MemoryStore()
        val pref = WarningsSortPreference(Canned(), store)
        assertEquals("oldest", pref.direction("u1"))
        assertEquals("newest", pref.save("u1", "newest"))
        assertEquals(mapOf("warningsSortDirection:u1" to "newest"), store.values)
        assertEquals("newest", pref.direction("u1"))
        // Another person on this phone does not reuse it.
        assertEquals("oldest", pref.direction("u2"))
    }

    @Test fun aDirectionTheRulebookRewritesIsNotStored() = runTest {
        val store = MemoryStore()
        val pref = WarningsSortPreference(Canned(), store)
        pref.save("u1", "newest")
        assertNull(pref.save("u1", "NEWEST"))
        assertEquals("newest", store.values["warningsSortDirection:u1"])
        // A stored text the rulebook does not know reads as its default.
        store.values["warningsSortDirection:u1"] = "sideways"
        assertEquals("oldest", pref.direction("u1"))
    }

    @Test fun noAnswerIsNoDirectionAndNothingStored() = runTest {
        val store = MemoryStore()
        val pref = WarningsSortPreference(Canned(answers = false), store)
        assertNull(pref.direction("u1"))
        assertNull(pref.save("u1", "newest"))
        assertEquals(emptyMap<String, String>(), store.values)
    }

    @Test fun noSignedInPersonStoresNothing() = runTest {
        val store = MemoryStore()
        val pref = WarningsSortPreference(Canned(), store)
        assertEquals("oldest", pref.direction(" "))
        assertNull(pref.save(" ", "newest"))
        assertEquals(emptyMap<String, String>(), store.values)
    }
}
