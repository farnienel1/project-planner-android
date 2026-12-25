package us.projectplanner.android.ui.people

import android.content.Context
import androidx.core.content.edit
import us.projectplanner.android.data.PendingSignInEmail

/** [PendingSignInEmail] in the app's own preferences on this phone. iOS: `UserDefaults`, `pending_signin_email_{uid}`. */
class SharedPreferencesPendingSignInEmail(context: Context) : PendingSignInEmail {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun get(uid: String): String? = prefs.getString(KEY + uid, null)

    override fun set(uid: String, email: String) = prefs.edit { putString(KEY + uid, email) }

    override fun clear(uid: String) = prefs.edit { remove(KEY + uid) }

    private companion object {
        const val FILE = "pending_sign_in_email"
        const val KEY = "pending_signin_email_"
    }
}
