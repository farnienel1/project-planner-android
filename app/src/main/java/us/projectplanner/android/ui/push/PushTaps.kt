package us.projectplanner.android.ui.push

import us.projectplanner.android.ui.applock.LocalAppLockCovering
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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.mapNotNull
import us.projectplanner.android.R
import us.projectplanner.android.data.OrganizationSwitcher
import us.projectplanner.android.data.PushTapResolver
import us.projectplanner.android.data.SessionRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.notifications.InboxTarget
import us.projectplanner.android.ui.notifications.inboxTarget
import us.projectplanner.android.ui.notifications.openNotice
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

    /** A tap kept across a switch, and the account ([uid]) whose switch it started. */
    private data class AfterSwitch(val uid: String, val raw: Map<String, String>)

    /**
     * A tap from another of the person's companies, kept while the app switches to it (iOS
     * `NotificationDeepLink.pendingAfterOrganizationSwitch`). Routed once, by the next session that opens, and only if
     * that session is the same account's.
     */
    private val afterSwitch = MutableStateFlow<AfterSwitch?>(null)

    /** Nobody is signed in: a tap waiting now is dropped, never routed for whoever signs in next (iOS routes no tap without a user). */
    fun drop() {
        pending.value = null
        dropAfterSwitch()
    }

    /** Signed out: the tap kept across a switch belonged to that account and is never routed for the next one. */
    fun dropAfterSwitch() {
        afterSwitch.value = null
    }

    /** Keeps [raw] to route after the switch [uid] started. */
    fun routeAfterSwitch(uid: String, raw: Map<String, String>) {
        afterSwitch.value = AfterSwitch(uid, raw)
    }

    /**
     * The tap kept for after a switch, once (iOS `routePendingNotificationTapIfReady`), if [uid] is the account that
     * started the switch. Taken either way: another account's tap is dropped, never routed.
     */
    fun takeAfterSwitch(uid: String): Map<String, String>? = afterSwitch.getAndUpdate { null }?.takeIf { it.uid == uid }?.raw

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
    private val switcher: OrganizationSwitcher,
) : ViewModel() {
    /**
     * Each tap, once, for [session]. A tap from another of the person's companies switches to it first and is routed
     * by the session that opens next (iOS `pendingAfterOrganizationSwitch`), only if that session is the company's;
     * a refused switch, or no rulebook answer, routes nothing.
     */
    fun routes(session: Session): Flow<PushRoute> = flow {
        // A tap kept across a switch is tried once here. If this session is still not its company, it is dropped, so a
        // switch that lands elsewhere never loops.
        inbox.takeAfterSwitch(session.uid)?.let { raw ->
            val outcome = resolver.resolve(raw, session)
            (outcome as? PushTapResolver.Outcome.Route)?.let { emit(PushRoute(pushTarget(it.destination))) }
        }
        emitAll(inbox.taps.filterNotNull().mapNotNull { raw ->
            val outcome = resolver.resolve(raw, session)
            // Taken only once resolved: a screen change mid-way leaves the tap for the next collector.
            inbox.taken(raw)
            when (outcome) {
                is PushTapResolver.Outcome.Route -> PushRoute(pushTarget(outcome.destination))
                is PushTapResolver.Outcome.OtherCompany -> {
                    // Kept before the switch starts (it ends this session); dropped again if the switch is refused.
                    inbox.routeAfterSwitch(session.uid, raw)
                    val check = switcher.request(session.uid, outcome.organizationId)
                    if (check !is SessionRepository.SwitchCheck.Allowed) inbox.dropAfterSwitch()
                    null
                }
                else -> null
            }
        })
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
    PushTapRouting(session, routes = { viewModel.routes(session) })
}

/**
 * Opens each of [routes]' pages under the navigator, for as long as [key] (the session) stays. Split from the view model
 * so a screen test can feed it routes (`PushTapRoutingTest`); what each tap resolves to stays the rulebook's.
 */
@Composable
internal fun PushTapRouting(key: Any, routes: () -> Flow<PushRoute>) {
    val nav = LocalNavigator.current
    LaunchedEffect(key, nav) {
        routes().collect { route ->
            when (val target = route.target) {
                // Home first, then the page; over an open page's unsaved Settings draft, the page opens on top of it
                // with no question, so the draft survives and Back returns to it (Q134, known issue #48).
                is InboxTarget.Open -> nav.openNotice(target)
                // A main tab cannot open over a page: with a draft open it still asks first (#48); the question and
                // the tab behind it are saved with the page stack, so a rotation keeps them (Q134).
                is InboxTarget.Tab -> nav.openNotice(target)
                // Clients is not built: Home, and the notice stays in the inbox, where a tap says where to look (#37).
                InboxTarget.ClientsElsewhere, null -> nav.openPush(null)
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
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    NotificationPermissionPrompt(request = { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) })
}

/**
 * When to show the prompt ([request]): once per phone, only while the permission is not [granted], and never under the
 * app lock. Split from the system launcher so a screen test can see whether it asks (`NotificationPermissionPromptTest`).
 */
@Composable
internal fun NotificationPermissionPrompt(
    granted: (Context) -> Boolean = { ContextCompat.checkSelfPermission(it, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED },
    request: () -> Unit,
) {
    // The system's prompt waits until the app is unlocked (it would otherwise open over the lock screen).
    if (LocalAppLockCovering.current) return
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(PROMPT_PREFS, Context.MODE_PRIVATE)
        if (granted(context) || prefs.getBoolean(PROMPT_ASKED, false)) return@LaunchedEffect
        prefs.edit().putBoolean(PROMPT_ASKED, true).apply()
        request()
    }
}

/** The saved setting that records the prompt was shown: its file and key. */
internal const val PROMPT_PREFS = "push"
internal const val PROMPT_ASKED = "notificationPromptAsked"

/** The app has shown its one notification prompt on this phone (My notifications › Notifications check, A19). */
internal fun notificationPromptAsked(context: Context): Boolean =
    context.getSharedPreferences(PROMPT_PREFS, Context.MODE_PRIVATE).getBoolean(PROMPT_ASKED, false)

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
