package us.projectplanner.android.ui.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS `FeedbackCenterTests`: the switches (default on), the 400 ms throttle, the sample, and a failing output. */
class FeedbackCenterTest {
    private class MapSettings(val values: MutableMap<String, Boolean> = mutableMapOf()) : FeedbackSettingsStore {
        override fun get(key: String): Boolean? = values[key]
        override fun set(key: String, value: Boolean) {
            values[key] = value
        }
    }

    private val sounds = mutableListOf<FeedbackSound>()
    private val haptics = mutableListOf<FeedbackHaptic>()
    private var clock = 1_000L
    private val settings = MapSettings()
    private val center = FeedbackCenter(settings, { sounds += it; true }, { haptics += it }, { clock })

    @Test fun switchesAreOnUntilTurnedOff() {
        assertTrue(center.soundsEnabled())
        assertTrue(center.hapticsEnabled())
        center.setSoundsEnabled(false)
        assertFalse(center.soundsEnabled())
        assertEquals(false, settings.values[FeedbackCenter.SOUNDS_KEY])
        assertTrue(center.hapticsEnabled())
    }

    @Test fun anEventPlaysItsSoundAndHaptic() {
        center.play(FeedbackEvent.BOOKING_DELETED)
        assertEquals(listOf(FeedbackSound.REMOVED), sounds)
        assertEquals(listOf(FeedbackHaptic.REMOVED), haptics)
    }

    @Test fun warningShownIsHapticOnly() {
        center.play(FeedbackEvent.WARNING_SHOWN)
        assertEquals(emptyList<FeedbackSound>(), sounds)
        assertEquals(listOf(FeedbackHaptic.WARN), haptics)
    }

    @Test fun eachSwitchMutesItsOwnHalf() {
        center.setSoundsEnabled(false)
        center.play(FeedbackEvent.BOOKING_SAVED)
        assertEquals(emptyList<FeedbackSound>(), sounds)
        assertEquals(listOf(FeedbackHaptic.SUCCESS), haptics)
        clock += 1_000
        center.setSoundsEnabled(true)
        center.setHapticsEnabled(false)
        center.play(FeedbackEvent.BOOKING_SAVED)
        assertEquals(listOf(FeedbackSound.SUCCESS), sounds)
        assertEquals(1, haptics.size)
    }

    @Test fun throttleKeepsOneFeedbackEvery400Ms() {
        center.play(FeedbackEvent.BOOKING_SAVED)
        clock += 399
        center.play(FeedbackEvent.ACTION_REFUSED)
        assertEquals(listOf(FeedbackSound.SUCCESS), sounds)
        clock += 1
        center.play(FeedbackEvent.ACTION_REFUSED)
        assertEquals(listOf(FeedbackSound.SUCCESS, FeedbackSound.ERROR), sounds)
    }

    @Test fun savedHapticSharesTheThrottle() {
        center.playHaptic(FeedbackHaptic.SUCCESS)
        center.play(FeedbackEvent.BOOKING_SAVED)
        assertEquals(emptyList<FeedbackSound>(), sounds)
        assertEquals(listOf(FeedbackHaptic.SUCCESS), haptics)
    }

    @Test fun nothingToPlayStartsNoThrottleWindow() {
        center.setSoundsEnabled(false)
        center.setHapticsEnabled(false)
        center.play(FeedbackEvent.BOOKING_SAVED)
        center.setSoundsEnabled(true)
        center.play(FeedbackEvent.BOOKING_SAVED)
        assertEquals(listOf(FeedbackSound.SUCCESS), sounds)
    }

    @Test fun aClockThatWentBackStartsANewWindow() {
        center.play(FeedbackEvent.BOOKING_SAVED)
        clock -= 10
        center.play(FeedbackEvent.BOOKING_SAVED)
        assertEquals(2, sounds.size)
    }

    @Test fun sampleIgnoresTheThrottleButFollowsTheSwitches() {
        center.play(FeedbackEvent.BOOKING_SAVED)
        center.playSample()
        assertEquals(listOf(FeedbackSound.SUCCESS, FeedbackSound.SUCCESS), sounds)
        center.setSoundsEnabled(false)
        center.playSample()
        assertEquals(2, sounds.size)
        assertEquals(3, haptics.size)
    }

    @Test fun aFailingOutputNeverBreaksTheCaller() {
        val broken = FeedbackCenter(MapSettings(), { throw IllegalStateException("no audio") }, { throw IllegalStateException("no vibrator") }, { 0L })
        broken.play(FeedbackEvent.BOOKING_SAVED)
        broken.playSample()
    }

    @Test fun feedbackEntryRoutesSavesToThePlayer() {
        val events = mutableListOf<Any>()
        val spy = object : FeedbackPlaying {
            override fun play(event: FeedbackEvent) { events += event }
            override fun playHaptic(haptic: FeedbackHaptic) { events += haptic }
            override fun soundsEnabled() = true
        }
        val before = Feedback.player
        Feedback.player = spy
        try {
            Feedback.saved(true)
            Feedback.saved(false)
            Feedback.saved(null as SaveFeedback?)
            Feedback.play(null)
            Feedback.play(FeedbackEvent.USER_INVITED)
        } finally {
            Feedback.player = before
        }
        assertEquals(listOf(FeedbackHaptic.SUCCESS, FeedbackEvent.ACTION_REFUSED, FeedbackEvent.USER_INVITED), events)
    }
}
