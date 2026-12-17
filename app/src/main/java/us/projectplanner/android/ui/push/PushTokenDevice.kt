package us.projectplanner.android.ui.push

import android.content.Context
import androidx.core.content.edit
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.suspendCancellableCoroutine
import us.projectplanner.android.data.push.PushTokenMemory
import kotlin.coroutines.resume

/**
 * iOS `PushTokenDeviceMemory` with `KeychainPushTokenStore` (this device only): the token this phone last wrote for each
 * account, in its own preferences file, [FILE]. Never backed up and never moved to a new phone (`allowBackup` is off,
 * and `res/xml/backup_rules.xml` / `data_extraction_rules.xml` exclude every preferences file and name this one), so a
 * restored phone never removes the old phone's live token. A miss means no old token is replaced.
 */
class SharedPreferencesPushTokenMemory(context: Context) : PushTokenMemory {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun lastWrittenToken(uid: String): String? {
        val key = key(uid) ?: return null
        return prefs.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    override fun recordWritten(token: String, uid: String) {
        val key = key(uid) ?: return
        val trimmed = token.trim().takeIf { it.isNotEmpty() } ?: return
        prefs.edit { putString(key, trimmed) }
    }

    private fun key(uid: String): String? = uid.trim().takeIf { it.isNotEmpty() }?.let { "pushTokenLastWritten.$it" }

    companion object {
        /** The file's name, as excluded in the backup rules (`push_token_device.xml`). */
        const val FILE = "push_token_device"
    }
}

/**
 * This phone's FCM token from Firebase Messaging (iOS `Messaging.messaging().fcmToken`); null when Firebase has none or
 * could not say. Device state, not a business rule.
 */
suspend fun firebaseMessagingToken(): String? = suspendCancellableCoroutine { cont ->
    FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
        cont.resume(if (task.isSuccessful) task.result?.trim()?.takeIf { it.isNotEmpty() } else null)
    }
}
