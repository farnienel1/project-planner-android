package us.projectplanner.android.ui.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import us.projectplanner.android.ProjectPlannerApp
import us.projectplanner.android.data.push.OpenAppPush
import us.projectplanner.android.data.push.PushTokenRegistrar
import javax.inject.Inject

/**
 * Firebase's callbacks for this phone's push set-up (iOS `AppDelegate.messaging(_:didReceiveRegistrationToken:)` →
 * `onPushToken` → `FirebaseBackend.registerPushToken`). A new token is saved to the signed-in account (or kept until
 * sign-in) by [PushTokenRegistrar]. While the app is in the background Firebase shows a push itself, on the push channel;
 * one that arrives while the app is open comes to [onMessageReceived] and is shown when [OpenAppPush] says so (iOS
 * `userNotificationCenter(_:willPresent:)` → `foregroundPresentationOptions`).
 */
@AndroidEntryPoint
class PushTokenService : FirebaseMessagingService() {
    @Inject lateinit var registrar: PushTokenRegistrar
    @Inject lateinit var openAppPush: OpenAppPush
    @Inject lateinit var notifier: OpenAppPushNotifier

    override fun onNewToken(token: String) {
        // The app's scope, not the service's: Firebase may stop this service as soon as the callback returns.
        (application as ProjectPlannerApp).appScope.launch { registrar.register(token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        // A push with no words has nothing to show (the push function always sends a title and a message).
        val words = message.notification ?: return
        val data = message.data.toMap()
        (application as ProjectPlannerApp).appScope.launch {
            if (openAppPush.shows(data["type"])) notifier.show(words.title, words.body, data)
        }
    }
}
