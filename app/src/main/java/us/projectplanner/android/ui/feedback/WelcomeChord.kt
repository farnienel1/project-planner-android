package us.projectplanner.android.ui.feedback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.sin

/**
 * The sign-in chord (`signedIn`, guide §2.1; iOS `Core/Feedback/WelcomeChord.swift`): made in code, not a file. The
 * same numbers as web `WELCOME_CHORD` and iOS `WelcomeChord`: a plain D major 9 chord, no samples. Pure, so it is
 * JVM-tested. Not a business rule (RULEBOOK §15); nothing here reads or writes Firestore.
 */
object WelcomeChord {
    /** D3, A3, F♯4, C♯5, E5 (Hz), lowest first. */
    val notes = doubleArrayOf(146.83, 220.0, 369.99, 554.37, 659.25)

    /** Each voice's relative level; each voice peaks at level ÷ number of voices. */
    val levels = doubleArrayOf(0.55, 0.70, 0.85, 0.80, 0.65)
    const val STAGGER_SEC = 0.16
    const val ATTACK_SEC = 0.55
    const val OCTAVE_LEVEL = 0.12
    const val TOTAL_SEC = 2.6
    const val STOP_AFTER_SEC = 0.05
    const val MASTER_SCALE = 0.75
    const val SILENCE = 0.0001
    const val SAMPLES_PER_SECOND = 44_100

    /** The feedback sound volume (iOS `BundleFeedbackSoundOutput.volume`, owner decision 12; [SoundPoolFeedbackOutput.VOLUME]). */
    const val FEEDBACK_VOLUME = 0.6

    /** As iOS: the feedback sound volume × 0.75. */
    const val MASTER_GAIN = FEEDBACK_VOLUME * MASTER_SCALE

    /** iOS `envelope(voice:at:)`: hold silence until the voice enters, rise linearly, fall exponentially to 0.0001. */
    fun envelope(voice: Int, t: Double): Double {
        val enter = voice * STAGGER_SEC
        val level = levels[voice] / notes.size
        val peakAt = enter + ATTACK_SEC
        if (t < enter || t >= TOTAL_SEC + STOP_AFTER_SEC) return 0.0
        if (t >= TOTAL_SEC) return SILENCE
        if (t <= peakAt) return SILENCE + (level - SILENCE) * (t - enter) / ATTACK_SEC
        val progress = (t - peakAt) / (TOTAL_SEC - peakAt)
        return level * (SILENCE / level).pow(progress)
    }

    /** The whole chord as mono float samples at [samplesPerSecond], [gain] applied (iOS `render`). */
    fun render(samplesPerSecond: Int = SAMPLES_PER_SECOND, gain: Double = MASTER_GAIN): FloatArray {
        val count = ceil((TOTAL_SEC + STOP_AFTER_SEC) * samplesPerSecond).toInt()
        val out = FloatArray(count)
        notes.forEachIndexed { index, frequency ->
            val enter = index * STAGGER_SEC
            val first = ceil(enter * samplesPerSecond).toInt()
            for (sample in first until count) {
                val t = sample.toDouble() / samplesPerSecond
                val level = envelope(index, t)
                if (level <= 0.0) continue
                val phase = 2 * PI * frequency * (t - enter)
                val value = sin(phase) + OCTAVE_LEVEL * sin(2 * phase)
                out[sample] += (gain * level * value).toFloat()
            }
        }
        return out
    }
}

/**
 * "Play once per sign-in" (iOS `SignInWelcomeGate`): a password sign-in made on this phone marks it; the chord plays
 * when the mark is taken, once, within [MAX_AGE_MS], and only while Sounds is on. Opening an existing session never
 * marks it. [now] values are a monotonic clock in milliseconds.
 */
class SignInWelcomeGate {
    private var markedAt: Long? = null

    @Synchronized
    fun markSignedIn(now: Long) {
        markedAt = now
    }

    /** True once per mark: the mark is cleared whatever the answer. */
    @Synchronized
    fun take(now: Long, soundsOn: Boolean): Boolean {
        val marked = markedAt ?: return false
        markedAt = null
        val age = now - marked
        return soundsOn && age >= 0 && age <= MAX_AGE_MS
    }

    companion object {
        /** iOS `maxAge` (60 s), web `WELCOME_PENDING_MAX_AGE_MS`. */
        const val MAX_AGE_MS = 60_000L
    }
}

/**
 * The two calls (iOS `SignInWelcome`): [signedIn] after a successful password sign-in; [sessionReady] when Home first
 * draws, which plays the chord once if the mark is fresh and Sounds is on.
 */
object SignInWelcome {
    private val gate = SignInWelcomeGate()
    private fun now(): Long = System.nanoTime() / 1_000_000

    fun signedIn() = gate.markSignedIn(now())

    fun sessionReady(context: Context) {
        if (!gate.take(now(), Feedback.player.soundsEnabled())) return
        WelcomeChordPlayer.play(context)
    }
}

/** Plays the rendered chord once (iOS `WelcomeChordPlayer`), off the main thread; silent mode plays nothing. */
object WelcomeChordPlayer {
    fun play(context: Context) {
        val app = context.applicationContext
        val audio = app.getSystemService(AudioManager::class.java)
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        Thread {
            var track: AudioTrack? = null
            try {
                val samples = WelcomeChord.render()
                val built = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(WelcomeChord.SAMPLES_PER_SECOND)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(samples.size * Float.SIZE_BYTES)
                    .build()
                track = built
                built.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                built.play()
                // Let the chord finish, then let go of the track.
                Thread.sleep(((WelcomeChord.TOTAL_SEC + WelcomeChord.STOP_AFTER_SEC) * 1000).toLong() + RELEASE_DELAY_MS)
            } catch (e: Exception) {
                // Guide §7: feedback never breaks anything; no chord is fine.
            } finally {
                // Let go of the track whether the chord played or failed part-way.
                runCatching { track?.release() }
            }
        }.apply { name = "welcome-chord" }.start()
    }

    private const val RELEASE_DELAY_MS = 200L
}
