package us.projectplanner.android.ui.feedback

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.core.content.edit
import java.lang.ref.WeakReference
import us.projectplanner.android.R

/** The switches in this phone's own preferences file (iOS `UserDefaults`), never in Firestore and never backed up. */
class SharedPreferencesFeedbackSettings(context: Context) : FeedbackSettingsStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun get(key: String): Boolean? = if (prefs.contains(key)) prefs.getBoolean(key, true) else null

    override fun set(key: String, value: Boolean) {
        prefs.edit { putBoolean(key, value) }
    }

    private companion object {
        const val FILE = "feedback"
    }
}

/**
 * The seven sounds through a [SoundPool] (iOS `BundleFeedbackSoundOutput`). Nothing loads until the first sound plays;
 * then all seven load once, and the first sound plays as soon as it is ready.
 *
 * iOS uses the `.ambient` session: the silent switch mutes it and the person's music keeps playing. Here the sounds are
 * "sonification" (the system's touch-sound kind of audio), which asks for no audio focus, so music keeps playing; and
 * nothing plays while the phone is on silent or vibrate (the closest Android has to the silent switch).
 */
class SoundPoolFeedbackOutput(context: Context) : FeedbackSoundOutput {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val lock = Any()
    private var pool: SoundPool? = null
    private val ids = HashMap<FeedbackSound, Int>()
    private val ready = HashSet<Int>()
    private var waiting: Int? = null

    override fun play(sound: FeedbackSound): Boolean {
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        // Like the haptics, and like iOS (the system stops ambient audio in the background): nothing plays once the
        // person has left the app, e.g. when a slow save finishes after they switched away.
        if (FeedbackHost.current() == null) return false
        synchronized(lock) {
            val sounds = pool ?: makePool().also { pool = it }
            val id = ids[sound] ?: return false
            if (id in ready) {
                sounds.play(id, VOLUME, VOLUME, 1, 0, 1f)
            } else {
                // Still loading (the very first sound): play it once it is ready.
                waiting = id
            }
            return true
        }
    }

    private fun makePool(): SoundPool {
        val pool = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
        pool.setOnLoadCompleteListener { loaded, id, status ->
            synchronized(lock) {
                if (status != 0) return@synchronized
                ready += id
                if (waiting == id) {
                    waiting = null
                    loaded.play(id, VOLUME, VOLUME, 1, 0, 1f)
                }
            }
        }
        FILES.forEach { (sound, res) -> ids[sound] = pool.load(app, res, 1) }
        return pool
    }

    companion object {
        /** iOS volume 0.6 (owner decision 12, 16 Nov). */
        const val VOLUME = 0.6f

        /** `res/raw/pp_<name>.wav`: web's `docs/design/feedback/sounds/pp-<name>.wav`, byte for byte. */
        val FILES: Map<FeedbackSound, Int> = mapOf(
            FeedbackSound.SUCCESS to R.raw.pp_success,
            FeedbackSound.SENT to R.raw.pp_sent,
            FeedbackSound.APPROVED to R.raw.pp_approved,
            FeedbackSound.RESOLVED to R.raw.pp_resolved,
            FeedbackSound.REMOVED to R.raw.pp_removed,
            FeedbackSound.ERROR to R.raw.pp_error,
            FeedbackSound.QUEUED to R.raw.pp_queued,
        )
    }
}

/**
 * The window that haptics play on: the resumed activity's own view (MainActivity sets and clears it). A haptic with no
 * window showing plays nothing.
 */
object FeedbackHost {
    @Volatile
    private var view: WeakReference<View>? = null

    fun attach(view: View) {
        this.view = WeakReference(view)
    }

    fun detach(view: View) {
        if (this.view?.get() === view) this.view = null
    }

    fun current(): View? = view?.get()
}

/**
 * The closest Android system haptic to each iOS one (guide §3), through [View.performHapticFeedback], which follows the
 * phone's own "Touch feedback" / "Vibration & haptics" setting (iOS: "System Haptics"). Android 10 has no CONFIRM or
 * REJECT, so it uses the nearest older ones.
 */
object AndroidHaptics {
    /** iOS → Android: success → CONFIRM; sent (light impact) → KEYBOARD_TAP; removed (rigid, 0.6) → CONTEXT_CLICK;
     * error → REJECT; warn (notification warning) → LONG_PRESS. */
    // CONFIRM and REJECT are only used from Android 11 (R) on, checked through [sdk].
    @SuppressLint("InlinedApi")
    fun constant(haptic: FeedbackHaptic, sdk: Int = Build.VERSION.SDK_INT): Int = when (haptic) {
        FeedbackHaptic.SUCCESS -> if (sdk >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        FeedbackHaptic.SENT -> HapticFeedbackConstants.KEYBOARD_TAP
        FeedbackHaptic.REMOVED -> HapticFeedbackConstants.CONTEXT_CLICK
        FeedbackHaptic.ERROR -> if (sdk >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        FeedbackHaptic.WARN -> HapticFeedbackConstants.LONG_PRESS
    }

    /** iOS `HSHaptic.select()` (`UISelectionFeedbackGenerator`, `.sensoryFeedback(.selection)`). */
    const val SELECT = HapticFeedbackConstants.CLOCK_TICK

    /** iOS `HSHaptic.tap()` (`UIImpactFeedbackGenerator(.light)`). */
    const val TAP = HapticFeedbackConstants.VIRTUAL_KEY
}

/** Outcome haptics on the [FeedbackHost] window, on its own thread. */
class ViewHapticOutput : FeedbackHapticOutput {
    override fun play(haptic: FeedbackHaptic) {
        val view = FeedbackHost.current() ?: return
        val constant = AndroidHaptics.constant(haptic)
        view.post { view.performHapticFeedback(constant) }
    }
}
