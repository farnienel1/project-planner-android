package us.projectplanner.android.data

import com.google.android.gms.tasks.Task
import kotlinx.coroutines.tasks.await
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.appCheckPhoneHeader

/** The App Check header of one request: the rulebook's [name] and Firebase's [token]. */
data class AppCheckHeader(val name: String, val token: String)

/**
 * App Check on the app's own requests (rulebook 1.185.0, P149). The Firebase SDK's requests carry it by themselves.
 * [token] is Firebase's (iOS `AppCheck.appCheck().token(forcingRefresh: false)`).
 */
class PhoneAppCheck(private val engine: RulebookEngine, private val token: suspend () -> String?) {
    /**
     * [route]'s header, or null when the rulebook names no header for it or no token came. The request then goes without
     * one: nothing is refused for that today.
     */
    suspend fun header(route: String): AppCheckHeader? {
        val name = engine.appCheckPhoneHeader(route) ?: return null
        return token()?.takeIf(String::isNotBlank)?.let { AppCheckHeader(name, it) }
    }
}

/** [PhoneAppCheck] with Firebase's own token task ([token]; null when there is no App Check). */
fun phoneAppCheck(engine: RulebookEngine, token: () -> Task<String>?): PhoneAppCheck = PhoneAppCheck(engine) { token()?.await() }
