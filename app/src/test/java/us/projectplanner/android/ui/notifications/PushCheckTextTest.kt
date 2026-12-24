package us.projectplanner.android.ui.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.push.PushTestResult
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** My notifications › Notifications check, "Saved to your account" (A15; iOS `NotificationsCheckCard.savedText`). */
class PushCheckTextTest {
    @Test fun savedReadsYes() {
        assertEquals(R.string.notifications_check_saved_yes to null, savedOnAccountText(PushCheckUi("…abc123", savedOnAccount = true)))
    }

    @Test fun notSavedShowsTheLastSaveError() {
        assertEquals(R.string.notifications_check_saved_no to null, savedOnAccountText(PushCheckUi("…abc123", savedOnAccount = false)))
        assertEquals(
            R.string.notifications_check_saved_no_error to "denied",
            savedOnAccountText(PushCheckUi("…abc123", savedOnAccount = false, saveError = "denied")),
        )
    }

    @Test fun aReadThatCouldNotBeMadeIsNeverShownAsAnAnswer() {
        assertEquals(R.string.notifications_check_no_token_yet to null, savedOnAccountText(PushCheckUi(null)))
        assertEquals(R.string.notifications_check_checking to null, savedOnAccountText(PushCheckUi("…abc123", checking = true)))
        assertEquals(R.string.notifications_check_cant_check_offline to null, savedOnAccountText(PushCheckUi("…abc123", saveError = "x")))
    }

    @Test fun theTestsResultUsesTheIPhonesWords() {
        // iOS `sendTemporaryPushDiagnosticToCurrentUser`'s words.
        assertEquals(null, pushTestText(null))
        assertEquals(R.string.notifications_check_test_sent to emptyList<String>(), pushTestText(PushTestResult.Sent))
        assertEquals(R.string.notifications_check_test_pending to listOf("Pending sync"), pushTestText(PushTestResult.PendingSync("Pending sync")))
        assertEquals(R.string.notifications_check_test_no_org to emptyList<String>(), pushTestText(PushTestResult.NoOrganisation))
        assertEquals(R.string.notifications_check_test_not_signed_in to emptyList<String>(), pushTestText(PushTestResult.NotSignedIn))
        assertEquals(
            R.string.notifications_check_test_mismatch to listOf("uid-a", "uid-b"),
            pushTestText(PushTestResult.AccountMismatch("uid-a", "uid-b")),
        )
        assertEquals(R.string.notifications_check_test_failed to listOf("denied"), pushTestText(PushTestResult.Failed("denied")))
        assertEquals(R.string.notifications_check_test_failed_plain to emptyList<String>(), pushTestText(PushTestResult.Failed(null)))
    }

    @Test fun noRulebookAnswerSaysSoAndOfflineShowsTheRulebooksWords() {
        assertEquals(R.string.engine_failed to emptyList<String>(), pushTestText(PushTestResult.RulesUnavailable))
        assertEquals(
            R.string.notifications_check_test_failed to listOf("Connect to the internet to change this"),
            pushTestText(PushTestResult.OnlineOnly("Connect to the internet to change this")),
        )
    }

    @Test fun lastSavedIsTheRulebooksWordsInTheOrganisationsZone() = runTest {
        val asked = mutableListOf<JsonArray>()
        val engine = stampEngine { asked += it; JsonPrimitive("24 Dec 2026, 09:05") }
        assertEquals(LastSavedText.At("24 Dec 2026, 09:05"), engine.lastSavedText(1_798_103_100_000, "Europe/London"))
        assertEquals(listOf(JsonArray(listOf(JsonPrimitive(1_798_103_100_000), JsonPrimitive("Europe/London")))), asked)
        assertEquals("not saved this session", null, engine.lastSavedText(null, "Europe/London"))
        assertEquals("nothing is asked for no time", 1, asked.size)
    }

    @Test fun lastSavedWithNoRulebookAnswerIsNeverGuessed() = runTest {
        assertEquals(LastSavedText.RulesUnavailable, stampEngine { null }.lastSavedText(1L, "Europe/London"))
    }

    private fun stampEngine(answer: (JsonArray) -> JsonElement?) = object : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            (if (function == "claimEvidencePhotoStampText") answer(args) else null)?.let { RuleAnswer.Value(it) }
                ?: RuleAnswer.NoAnswer("no stand-in for $function")
    }
}
