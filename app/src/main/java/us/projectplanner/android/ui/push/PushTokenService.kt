package us.projectplanner.android.ui.push

import com.google.firebase.messaging.FirebaseMessagingService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import us.projectplanner.android.ProjectPlannerApp
import us.projectplanner.android.data.push.PushTokenRegistrar
import javax.inject.Inject

/**
 * Firebase's callbacks for this phone's push set-up (iOS `AppDelegate.messaging(_:didReceiveRegistrationToken:)` →
 * `onPushToken` → `FirebaseBackend.registerPushToken`). Only [onNewToken] is ours: a new token is saved to the signed-in
 * account (or kept until sign-in) by [PushTokenRegistrar]. Messages are shown by Firebase itself on the push channel, as
 * before this service existed (the default `onMessageReceived` does nothing).
 */
@AndroidEntryPoint
class PushTokenService : FirebaseMessagingService() {
    @Inject lateinit var registrar: PushTokenRegistrar

    override fun onNewToken(token: String) {
        // The app's scope, not the service's: Firebase may stop this service as soon as the callback returns.
        (application as ProjectPlannerApp).appScope.launch { registrar.register(token) }
    }
}
