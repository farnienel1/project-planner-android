package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Getting started's Hide with a stand-in engine, answering as web `onboardingDismissWriteFields(uid)` does
 * (`{ onboardingDismissedBy: uid }`, null without an id) and `ONBOARDING_DISMISSED_AT_FIELD` (`onboardingDismissedAt`).
 * iOS twin: `FirebaseBackend.dismissOnboardingChecklist`.
 */
class OnboardingDismisserTest {
    private val hideRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "onboardingDismissWriteFields" to { a ->
            val uid = a[0].jsonPrimitive.content.trim()
            if (uid.isEmpty()) JsonNull else JsonObject(mapOf("onboardingDismissedBy" to JsonPrimitive(uid)))
        },
        "ONBOARDING_DISMISSED_AT_FIELD" to { _ -> JsonPrimitive("onboardingDismissedAt") },
    )
    private val sink = FakeSink()

    private fun dismisser(rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + hideRules): OnboardingDismisser {
        val engine = CannedEngine(rules)
        return OnboardingDismisser(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, serverAnswerMillis = 1_000))
    }

    @Test fun hideWritesWhoHidItTheServerTimeAndTheMetadataToTheOrganisation() = runTest {
        var sending = 0
        assertEquals(OnboardingDismisser.Outcome.Saved, dismisser().dismiss("orgA", "ada") { sending++ })
        val (path, fields) = sink.written.single()
        assertEquals("organizations/orgA", path)
        assertEquals(
            mapOf(
                "onboardingDismissedBy" to "ada",
                "onboardingDismissedAt" to "SERVER_TIME",
                "updatedBy" to "ada",
                "updatedFrom" to "android",
                "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
        assertEquals("the card hides once the write is handed over", 1, sending)
    }

    /** Kept by company beyond the page that hid it (known issue #35), and gone after a refusal. */
    @Test fun aHideIsKeptForItsCompanyUntilItIsUndone() = runTest {
        val hides = dismisser().hidden
        hides.hide("orgA", 5L)
        assertEquals(5L, hides.at("orgA").first())
        assertEquals(null, hides.at("orgB").first())
        hides.undo("orgA")
        assertEquals(null, hides.at("orgA").first())
    }

    @Test fun aRefusalIsReportedSoTheCardComesBack() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        var sending = 0
        assertEquals(OnboardingDismisser.Outcome.Failed, dismisser().dismiss("orgA", "ada") { sending++ })
        assertEquals("it was sent (hidden first, as iOS)", 1, sending)
    }

    /** Offline: Firestore holds the write; the answer comes when the server has it, and the card stayed hidden meanwhile. */
    @Test fun offlineTheWriteIsHeldAndTheLateAnswerIsReported() = runTest {
        sink.answerAtOnce = null
        var sending = 0
        val outcome = async { dismisser().dismiss("orgA", "ada") { sending++ } }
        testScheduler.advanceTimeBy(5_000)
        testScheduler.runCurrent()
        assertFalse("still waiting for the server", outcome.isCompleted)
        assertEquals(1, sending)
        sink.deliverHeld(null)
        assertEquals(OnboardingDismisser.Outcome.Saved, outcome.await())
        assertEquals("sent once, never again", 1, sink.written.size)
    }

    @Test fun aLateRefusalIsReported() = runTest {
        sink.answerAtOnce = null
        val outcome = async { dismisser().dismiss("orgA", "ada") }
        testScheduler.advanceTimeBy(5_000)
        testScheduler.runCurrent()
        sink.deliverHeld(Refusal("permission-denied"))
        assertEquals(OnboardingDismisser.Outcome.Failed, outcome.await())
    }

    @Test fun withoutTheRulebooksFieldsNothingIsWritten() = runTest {
        var sending = 0
        assertEquals(OnboardingDismisser.Outcome.RulesUnavailable, dismisser(cannedWriteRules).dismiss("orgA", "ada") { sending++ })
        assertEquals(
            OnboardingDismisser.Outcome.RulesUnavailable,
            dismisser(cannedWriteRules + (hideRules - "ONBOARDING_DISMISSED_AT_FIELD")).dismiss("orgA", "ada") { sending++ },
        )
        assertTrue(sink.written.isEmpty())
        assertEquals(0, sending)
    }

    @Test fun noUserOrOrganisationWritesNothing() = runTest {
        assertEquals(OnboardingDismisser.Outcome.NotSent, dismisser().dismiss("", "ada"))
        assertEquals(OnboardingDismisser.Outcome.NotSent, dismisser().dismiss("orgA", " "))
        assertEquals(OnboardingDismisser.Outcome.NotSent, dismisser().dismiss("org/A", "ada"))
        assertTrue(sink.written.isEmpty())
    }
}
