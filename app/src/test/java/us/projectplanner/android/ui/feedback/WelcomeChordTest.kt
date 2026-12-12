package us.projectplanner.android.ui.feedback

import android.os.Build
import android.view.HapticFeedbackConstants
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sign-in chord's numbers (guide §2.1, iOS `WelcomeChordTests`), its once-per-sign-in gate, and the haptic map. */
class WelcomeChordTest {
    @Test fun chordIsDMajorNine() {
        assertEquals(listOf(146.83, 220.0, 369.99, 554.37, 659.25), WelcomeChord.notes.toList())
        assertEquals(listOf(0.55, 0.70, 0.85, 0.80, 0.65), WelcomeChord.levels.toList())
        assertEquals(0.45, WelcomeChord.MASTER_GAIN, 1e-12)
    }

    @Test fun envelopeEntersRisesAndFades() {
        // Voice 1 enters at 0.16 s: silent before it, at its peak (0.70 ÷ 5) after 0.55 s, 0.0001 at 2.6 s, off after 2.65 s.
        assertEquals(0.0, WelcomeChord.envelope(1, 0.15), 0.0)
        assertEquals(0.14, WelcomeChord.envelope(1, 0.71), 1e-9)
        assertEquals(WelcomeChord.SILENCE, WelcomeChord.envelope(1, 2.6), 1e-12)
        assertEquals(0.0, WelcomeChord.envelope(1, 2.65), 0.0)
        assertTrue(WelcomeChord.envelope(1, 1.5) < 0.14)
    }

    @Test fun renderIsTheWholeChordAndNeverClips() {
        val samples = WelcomeChord.render()
        assertEquals(116_865, samples.size)
        assertEquals(0f, samples[0], 0f)
        assertTrue(samples.all { abs(it) < 1f })
        assertTrue(samples.any { abs(it) > 0.05f })
    }

    @Test fun gatePlaysOncePerFreshSignInWithSoundsOn() {
        val gate = SignInWelcomeGate()
        assertFalse(gate.take(now = 0, soundsOn = true))
        gate.markSignedIn(now = 1_000)
        assertTrue(gate.take(now = 2_000, soundsOn = true))
        assertFalse(gate.take(now = 2_001, soundsOn = true))
        gate.markSignedIn(now = 1_000)
        assertFalse(gate.take(now = 1_000 + SignInWelcomeGate.MAX_AGE_MS + 1, soundsOn = true))
        gate.markSignedIn(now = 1_000)
        assertFalse(gate.take(now = 1_500, soundsOn = false))
        // The mark went with the "sounds off" answer.
        assertFalse(gate.take(now = 1_600, soundsOn = true))
    }

    @Test fun hapticsUseTheClosestSystemHaptic() {
        val r = Build.VERSION_CODES.R
        assertEquals(HapticFeedbackConstants.CONFIRM, AndroidHaptics.constant(FeedbackHaptic.SUCCESS, r))
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, AndroidHaptics.constant(FeedbackHaptic.SUCCESS, r - 1))
        assertEquals(HapticFeedbackConstants.REJECT, AndroidHaptics.constant(FeedbackHaptic.ERROR, r))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, AndroidHaptics.constant(FeedbackHaptic.ERROR, r - 1))
        assertEquals(HapticFeedbackConstants.KEYBOARD_TAP, AndroidHaptics.constant(FeedbackHaptic.SENT, r))
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, AndroidHaptics.constant(FeedbackHaptic.REMOVED, r))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, AndroidHaptics.constant(FeedbackHaptic.WARN, r))
    }
}
