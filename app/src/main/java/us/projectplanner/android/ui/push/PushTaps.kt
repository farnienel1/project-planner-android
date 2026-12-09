package us.projectplanner.android.ui.push

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.mapNotNull
import us.projectplanner.android.R
import us.projectplanner.android.data.PushTapResolver
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.notifications.InboxTarget
import us.projectplanner.android.ui.notifications.inboxTarget
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The last push the person tapped, until the signed-in app routes it. A push's data keys arrive as the launch
 * intent's extras (the push function sends `pushPayloadFields` as its `data`); which of them count is the rulebook's
 * answer, so every text extra is kept here as it came.
 */
@Singleton
class PushTapInbox @Inject constructor() {
    private val pending = MutableStateFlow<Map<String, String>?>(null)
    val taps: StateFlow<Map<String, String>?> = pending.asStateFlow()

    fun offer(extras: Bundle?) {
        if (extras == null) return
        // Firebase also adds number extras (`google.sent_time`); only text values can be payload fields.
        @Suppress("DEPRECATION")
        val raw = extras.keySet().mapNotNull { key -> (extras.get(key) as? String)?.let { key to it } }.toMap()
        if (raw.isNotEmpty()) pending.value = raw
    }

    /** Nobody is signed in: a tap waiting now is dropped, never routed for whoever signs in next (iOS routes no tap without a user). */
    fun drop() {
        pending.value = null
    }

    /** Takes [raw] off the inbox, unless a newer tap has replaced it. */
    fun taken(raw: Map<String, String>) {
        pending.compareAndSet(raw, null)
    }
}

/** Where a routed tap goes: [target] null opens Home only. */
data class PushRoute(val target: InboxTarget?)

@HiltViewModel
class PushTapViewModel @Inject constructor(
    private val inbox: PushTapInbox,
    private val resolver: PushTapResolver,
) : ViewModel() {
    /** Each tap, once, for [session]; a tap from another company, or with no rulebook answer, routes nothing. */
    fun routes(session: Session): Flow<PushRoute> = inbox.taps.filterNotNull().mapNotNull { raw ->
        val outcome = resolver.resolve(raw, session)
        // Taken only once resolved: a screen change mid-way leaves the tap for the next collector.
        inbox.taken(raw)
        (outcome as? PushTapResolver.Outcome.Route)?.let { PushRoute(pushTarget(it.destination)) }
    }

    val taps: StateFlow<Map<String, String>?> = inbox.taps

    /** See [PushTapInbox.drop]. */
    fun drop() = inbox.drop()
}

/**
 * The page for a push's `notificationDestination`: the inbox's table, plus the inbox itself ("notifications"), which
 * iOS opens for a push it has no other page for (a tap from inside the inbox needs no such page).
 */
internal fun pushTarget(destination: kotlinx.serialization.json.JsonObject?): InboxTarget? =
    if (destination?.get("kind")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } == "notifications") {
        InboxTarget.Open(Routes.NOTIFICATIONS)
    } else {
        inboxTarget(destination)
    }

/** iOS `ContentView.routeNotificationTap`: Home first, then the page the notice points to. */
@Composable
internal fun PushTapRouting(session: Session, viewModel: PushTapViewModel = hiltViewModel(key = "push.taps")) {
    val nav = LocalNavigator.current
    LaunchedEffect(session, nav) {
        viewModel.routes(session).collect { route ->
            nav.showTab("Home")
            when (val target = route.target) {
                is InboxTarget.Open -> nav.open(target.route, *target.args.toList().toTypedArray())
                is InboxTarget.Tab -> nav.showTab(target.name)
                null -> Unit
            }
        }
    }
}

/** While signed out, a tapped push is dropped (see [PushTapInbox.drop]). */
@Composable
internal fun DropPushTaps(viewModel: PushTapViewModel = hiltViewModel(key = "push.signedOut")) {
    val taps by viewModel.taps.collectAsStateWithLifecycle()
    LaunchedEffect(taps) { if (taps != null) viewModel.drop() }
}

/**
 * iOS `ensureSystemNotificationAuthorizationIfNeeded`: once the signed-in app is on screen, the phone's own
 * notification prompt is shown if it has never been asked (Android 13 and later; earlier versions need no prompt).
 * The prompt is the system's, with no text of ours, as on iOS.
 */
@Composable
internal fun NotificationPermissionPrompt() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val prefs = context.getSharedPreferences(PROMPT_PREFS, Context.MODE_PRIVATE)
        if (granted || prefs.getBoolean(PROMPT_ASKED, false)) return@LaunchedEffect
        prefs.edit().putBoolean(PROMPT_ASKED, true).apply()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

private const val PROMPT_PREFS = "push"
private const val PROMPT_ASKED = "notificationPromptAsked"

/**
 * The channel pushes arrive on. The push function sends no Android block, so the manifest names this channel as the
 * default (`com.google.firebase.messaging.default_notification_channel_id`). High importance: shown as a banner with
 * sound, as iOS shows a push.
 */
object PushChannel {
    fun ensure(context: Context) {
        val channel = NotificationChannelCompat.Builder(context.getString(R.string.push_channel_id), NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(context.getString(R.string.push_channel_name))
            .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
    }
}
