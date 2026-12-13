package us.projectplanner.android.ui.push

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.notificationIconBadgeClearsOnForeground
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.accountData
import javax.inject.Inject

/** Feeds [AppIconNumber] from the signed-in session: the rulebook's unread count, its foreground switch, the app's state. */
@HiltViewModel
class AppIconNumberViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    val number: AppIconNumber,
) : ViewModel() {
    /** `unreadNotificationBadgeCount` over the session's inbox rows (`AccountData.unreadCount`, as the Home bell). */
    fun unread(session: Session, shared: SessionDataViewModel): Flow<Int?> =
        accountData(session, shared, config, viewModelScope).unreadCount
}

/**
 * Keeps the app-icon number current while a session is open (iOS `NotificationService.setUnreadCount` and its
 * foreground / background observers). Draws nothing.
 */
@Composable
internal fun AppIconNumberHost(session: Session, viewModel: AppIconNumberViewModel = hiltViewModel(key = "push.iconNumber")) {
    val shared: SessionDataViewModel = hiltViewModel()
    AppIconNumberHost(
        key = session,
        sessionKey = AppIconNumber.sessionKey(session.uid, session.organizationId),
        number = viewModel.number,
        clearsOnForeground = { shared.engine.notificationIconBadgeClearsOnForeground() },
        unread = { viewModel.unread(session, shared) },
    )
}

/**
 * The host's work, split from Hilt so a screen test can feed it answers (`AppIconNumberHostTest`): while composed,
 * follows [unread] for [sessionKey]'s start (restarted when [key], the session, changes) and tells [number] when the app
 * comes to the front or leaves it. [clearsOnForeground] and [unread] are the rulebook's answers, passed through.
 */
@Composable
internal fun AppIconNumberHost(
    key: Any,
    sessionKey: String,
    number: AppIconNumber,
    clearsOnForeground: suspend () -> Boolean?,
    unread: () -> Flow<Int?>,
) {
    LaunchedEffect(key) {
        // Main thread (the composition's dispatcher), as every [AppIconNumber] caller.
        val start = number.sessionStarted(sessionKey)
        try {
            number.clearsOnForegroundRead(clearsOnForeground())
            unread().collect { number.unreadChanged(start, it) }
        } finally {
            // The host left the screen (switch, gate, sign-out, Activity gone): this start's count goes with it. A
            // recreated Activity has already started again with a new token, which this late end leaves alone.
            number.sessionEnded(start)
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, number) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> number.foregroundChanged(true)
                Lifecycle.Event.ON_STOP -> number.foregroundChanged(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}
