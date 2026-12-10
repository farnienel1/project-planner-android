package us.projectplanner.android.ui.applock

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import java.lang.ref.WeakReference
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import us.projectplanner.android.R

/**
 * The phone's lock through `androidx.biometric`, the Android twin of iOS's `LAContext` with
 * `.deviceOwnerAuthentication`: a fingerprint or face, with the phone's PIN, pattern or password as the fallback
 * (iOS "Use Passcode").
 *
 * Which kinds are accepted: Android 11 and later, a strong (class 3) biometric or the screen lock; Android 10 cannot
 * combine "strong" with the screen lock, so there a weak (class 2) biometric or the screen lock (androidx.biometric's
 * documented limit). No key or crypto object is used: like iOS, the check only gates the screen.
 *
 * The prompt needs the activity on screen: [MainActivity][us.projectplanner.android.MainActivity] calls [attach] and
 * [detach]. A prompt still open when its activity goes (for example a rotation) ends as cancelled, so nothing waits on it.
 */
class AndroidDeviceLock(context: Context) : DeviceLock {
    private val context = context.applicationContext
    private var activity: WeakReference<FragmentActivity>? = null
    private var pending: Pending? = null

    private class Pending(val activity: FragmentActivity, val prompt: BiometricPrompt, val finish: (DeviceAuthResult) -> Unit)

    fun attach(activity: FragmentActivity) {
        this.activity = WeakReference(activity)
    }

    fun detach(activity: FragmentActivity) {
        if (this.activity?.get() === activity) this.activity = null
        pending?.takeIf { it.activity === activity }?.let {
            pending = null
            it.prompt.cancelAuthentication()
            it.finish(DeviceAuthResult.Cancelled)
        }
    }

    override fun biometry(): Biometry {
        val manager = BiometricManager.from(context)
        if (manager.canAuthenticate(ALLOWED) != BiometricManager.BIOMETRIC_SUCCESS) return Biometry.Unavailable
        if (manager.canAuthenticate(BIOMETRIC_CLASS) != BiometricManager.BIOMETRIC_SUCCESS) return Biometry.ScreenLockOnly
        val pm = context.packageManager
        val fingerprint = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        val face = pm.hasSystemFeature(PackageManager.FEATURE_FACE)
        val iris = pm.hasSystemFeature(PackageManager.FEATURE_IRIS)
        return when {
            fingerprint && !face && !iris -> Biometry.Fingerprint
            face && !fingerprint && !iris -> Biometry.Face
            else -> Biometry.Biometrics
        }
    }

    override suspend fun authenticate(reason: AuthReason): DeviceAuthResult {
        val host = activity?.get() ?: return DeviceAuthResult.Cancelled
        // A prompt asked for after the activity saved its state would never open (and never answer).
        if (host.isFinishing || host.supportFragmentManager.isStateSaved) return DeviceAuthResult.Cancelled
        return suspendCancellableCoroutine { continuation ->
            var done = false
            fun finish(result: DeviceAuthResult) {
                if (done) return
                done = true
                if (pending?.activity === host) pending = null
                if (continuation.isActive) continuation.resume(result)
            }
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finish(DeviceAuthResult.Success)

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = finish(resultFor(errorCode))

                // One unrecognised finger is not the end: the prompt stays open and says so itself.
                override fun onAuthenticationFailed() = Unit
            }
            val prompt = BiometricPrompt(host, ContextCompat.getMainExecutor(context), callback)
            pending = Pending(host, prompt, ::finish)
            continuation.invokeOnCancellation {
                if (pending?.prompt === prompt) pending = null
                ContextCompat.getMainExecutor(context).execute { prompt.cancelAuthentication() }
            }
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(context.getString(titleFor(reason)))
                // No "Cancel" button may be set when the screen lock is allowed; the system's own back / cancel ends it.
                .setAllowedAuthenticators(ALLOWED)
                .build()
            prompt.authenticate(info)
        }
    }

    companion object {
        /** iOS `.deviceOwnerAuthentication`: a biometric or the screen lock. */
        val ALLOWED: Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK or DEVICE_CREDENTIAL

        /** The biometric class [ALLOWED] accepts, to tell "a fingerprint or face is set up" from "screen lock only". */
        private val BIOMETRIC_CLASS: Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG else BIOMETRIC_WEAK

        /** iOS's `authenticate(reason:)` strings. */
        fun titleFor(reason: AuthReason): Int = when (reason) {
            AuthReason.Unlock -> R.string.app_lock_reason_unlock
            AuthReason.TurnOn -> R.string.app_lock_reason_turn_on
            AuthReason.TurnOff -> R.string.app_lock_reason_turn_off
        }

        /** iOS's `LAError` groups: cancelled (no message), no passcode / biometry set up, anything else. */
        fun resultFor(errorCode: Int): DeviceAuthResult = when (errorCode) {
            BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_CANCELED -> DeviceAuthResult.Cancelled
            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL, BiometricPrompt.ERROR_NO_BIOMETRICS, BiometricPrompt.ERROR_HW_NOT_PRESENT -> DeviceAuthResult.NoScreenLock
            else -> DeviceAuthResult.Failed
        }
    }
}

/** The two flags in the app's own preferences file on this phone (never backed up: `allowBackup` is off). */
class SharedPreferencesAppLockStore(context: Context) : AppLockStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun get(key: String): Boolean = prefs.getBoolean(key, false)

    override fun set(key: String, value: Boolean) {
        prefs.edit { putBoolean(key, value) }
    }

    private companion object {
        const val FILE = "appLock"
    }
}
