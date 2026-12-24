package us.projectplanner.android.data.push

import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.FirestoreJson
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.devicePushAllowed
import us.projectplanner.android.rulebook.parseUserNotificationPreferences

/**
 * Whether a push that arrives while the app is open is shown as a banner (parity A15, iOS
 * `NotificationService.foregroundPresentationOptions(isRemote: true, type:)`): only when the rulebook's
 * `devicePushAllowed` says so for the signed-in person's My notifications toggles. In the background Firebase shows the
 * push itself; the push function has asked the same rule before sending it.
 *
 * Not shown, as iOS: a push with no `type`. Also not shown: nobody signed in, the toggles can't be read, or no rulebook
 * answer (nothing is guessed; the notice is in the inbox either way).
 */
class OpenAppPush(
    private val engine: RulebookEngine,
    private val reader: DocumentReader,
    private val currentUid: () -> String?,
) {
    suspend fun shows(type: String?): Boolean {
        val notice = type?.trim()?.ifEmpty { null } ?: return false
        val uid = currentUid() ?: return false
        val user = when (val read = reader.serverThenCache("users/$uid")) {
            is DocumentRead.Found -> FirestoreJson.document(read.data)
            else -> return false
        }
        val prefs = engine.parseUserNotificationPreferences(user["notificationPreferences"] as? JsonObject) ?: return false
        return engine.devicePushAllowed(prefs, notice) == true
    }
}
