package us.projectplanner.android.ui.feedback

/** Plays a sound. Returns false when it could not (no file, no audio, silent mode); never throws. */
fun interface FeedbackSoundOutput {
    fun play(sound: FeedbackSound): Boolean
}

/** Plays a haptic. Never throws. */
fun interface FeedbackHapticOutput {
    fun play(haptic: FeedbackHaptic)
}

/** The two switches, kept on this phone only (iOS `UserDefaults` `pp.feedback.sounds` / `pp.feedback.haptics`). */
interface FeedbackSettingsStore {
    /** The stored value, or null when never set (the default, on, applies). */
    fun get(key: String): Boolean?
    fun set(key: String, value: Boolean)
}

/** What [Feedback] talks to: the real [FeedbackCenter], or a spy in tests (iOS `FeedbackPlaying`). */
interface FeedbackPlaying {
    fun play(event: FeedbackEvent)

    /** A haptic with no sound ([SaveFeedback.SavedHaptic]), under the same Haptics switch and throttle. */
    fun playHaptic(haptic: FeedbackHaptic)

    /** The Sounds switch (the sign-in chord follows it). */
    fun soundsEnabled(): Boolean
}

/**
 * The real feedback service (iOS `FeedbackCenter`): the two switches, the 400 ms throttle, then the sound and the haptic.
 * [now] is a monotonic clock in milliseconds (never the wall clock or a time zone: it only spaces feedback apart).
 */
class FeedbackCenter(
    private val settings: FeedbackSettingsStore,
    private val sounds: FeedbackSoundOutput,
    private val haptics: FeedbackHapticOutput,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) : FeedbackPlaying {
    private val lock = Any()
    private var lastPlayedAt: Long? = null

    /** Default on (owner decision 1, 16 Nov); only an explicit false turns it off. */
    override fun soundsEnabled(): Boolean = settings.get(SOUNDS_KEY) ?: true

    fun hapticsEnabled(): Boolean = settings.get(HAPTICS_KEY) ?: true

    fun setSoundsEnabled(on: Boolean) = settings.set(SOUNDS_KEY, on)

    fun setHapticsEnabled(on: Boolean) = settings.set(HAPTICS_KEY, on)

    override fun play(event: FeedbackEvent) {
        // The switches first (iOS review of #239): with nothing to play, the throttle window is not started.
        val sound = if (soundsEnabled()) event.sound else null
        val playsHaptic = hapticsEnabled()
        if (sound == null && !playsHaptic) return
        if (!takeSlot()) return
        if (sound != null) safely { sounds.play(sound) }
        if (playsHaptic) safely { haptics.play(event.haptic) }
    }

    override fun playHaptic(haptic: FeedbackHaptic) {
        if (!hapticsEnabled()) return
        if (!takeSlot()) return
        safely { haptics.play(haptic) }
    }

    /** Settings → "Play a sample": the success feedback with the person's own switches, outside the throttle. */
    fun playSample() {
        if (soundsEnabled()) safely { sounds.play(FeedbackSound.SUCCESS) }
        if (hapticsEnabled()) safely { haptics.play(FeedbackHaptic.SUCCESS) }
    }

    /** Guide §1.3: at most one feedback every [THROTTLE_MS]. A clock that went backwards starts a new window. */
    private fun takeSlot(): Boolean = synchronized(lock) {
        val time = now()
        val last = lastPlayedAt
        if (last != null && time >= last && time - last < THROTTLE_MS) return false
        lastPlayedAt = time
        true
    }

    /** Guide §7: feedback can never break an action; a failure is swallowed. */
    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (e: RuntimeException) {
            // Nothing to do: the action already finished and its own message is on screen.
        }
    }

    companion object {
        const val SOUNDS_KEY = "pp.feedback.sounds"
        const val HAPTICS_KEY = "pp.feedback.haptics"

        /** Guide §1.3, iOS `throttleInterval` (0.4 s). */
        const val THROTTLE_MS = 400L
    }
}

/**
 * The one entry point for screens and view models (iOS `Feedback`). Call it once a save this person made on this phone
 * has its result, after the existing handling (message, alert); never on the button press, and never for listeners,
 * offline replay or automatic writes. Until the app installs the real center (`ProjectPlannerApp`), and in JVM tests,
 * it plays nothing.
 */
object Feedback {
    /** Replaced by the app at start-up, or by a spy in tests. */
    @Volatile
    var player: FeedbackPlaying = Silent

    fun play(event: FeedbackEvent?) {
        if (event != null) player.play(event)
    }

    /** iOS `Feedback.saved(_:)`. */
    fun saved(feedback: SaveFeedback?) {
        when (feedback) {
            null -> Unit
            SaveFeedback.SavedHaptic -> player.playHaptic(FeedbackHaptic.SUCCESS)
            is SaveFeedback.Event -> player.play(feedback.event)
        }
    }

    /** `true` when the save went through, `false` when it failed or was refused. */
    fun saved(succeeded: Boolean) = saved(FeedbackDecision.save(succeeded))

    private object Silent : FeedbackPlaying {
        override fun play(event: FeedbackEvent) = Unit
        override fun playHaptic(haptic: FeedbackHaptic) = Unit
        override fun soundsEnabled(): Boolean = false
    }
}
