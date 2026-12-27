package us.projectplanner.android.ui.push

import us.projectplanner.android.ui.applock.LocalAppLockCovering
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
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
import kotlinx.coroutines.flow.updateAndGet
import us.projectplanner.android.R
import us.projectplanner.android.data.OrganizationSwitcher
import us.projectplanner.android.data.PushTapResolver
import us.projectplanner.android.data.SessionRepository.SwitchCheck
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.AlertDialog
import us.projectplanner.android.ui.components.WholePageDialog
import us.projectplanner.android.ui.gates.OpeningScreen
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.notifications.InboxTarget
import us.projectplanner.android.ui.notifications.inboxTarget
import us.projectplanner.android.ui.notifications.openNotice
import us.projectplanner.android.ui.switchorg.SwitchOrganisationViewModel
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

    /** Extras that Android cannot read are no tap: the app opens as it would without them. */
    fun offer(extras: Bundle?) {
        if (extras == null) return
        // Firebase also adds number extras (`google.sent_time`); only text values can be payload fields.
        @Suppress("DEPRECATION")
        val raw = runCatching { extras.keySet().mapNotNull { key -> (extras.get(key) as? String)?.let { key to it } }.toMap() }.getOrNull() ?: return
        offer(raw)
    }

    /** A tap's text values as they came. */
    internal fun offer(raw: Map<String, String>) {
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

    /** That tap, left where it is until it has been answered ([takeAfterSwitch]), so one cut short is tried again; another account's is dropped. */
    fun keptAfterSwitch(uid: String): Map<String, String>? = afterSwitch.updateAndGet { kept -> kept?.takeIf { it.uid == uid } }?.raw

    /** Takes [raw] off the inbox, unless a newer tap has replaced it. */
    fun taken(raw: Map<String, String>) {
        pending.compareAndSet(raw, null)
    }
}

/** Where a routed tap goes: [target] null opens Home only. */
data class PushRoute(val target: InboxTarget?)

@HiltViewModel
class PushTapViewModel internal constructor(
    private val inbox: PushTapInbox,
    /** [PushTapResolver.resolve]. */
    private val resolve: suspend (raw: Map<String, String>, session: Session) -> PushTapResolver.Outcome,
    /** [OrganizationSwitcher.request]. */
    private val request: suspend (uid: String, organizationId: String) -> SwitchCheck,
) : ViewModel() {
    @Inject constructor(inbox: PushTapInbox, resolver: PushTapResolver, switcher: OrganizationSwitcher) :
        this(inbox, resolver::resolve, switcher::request)

    private val refused = MutableStateFlow<SwitchCheck?>(null)

    /**
     * Why the company of the last tapped notice did not open, until the person has read it (iOS
     * `organizationSwitchErrorMessage`); null when there is nothing to say.
     */
    val notOpened: StateFlow<SwitchCheck?> = refused.asStateFlow()

    fun dismissNotOpened() {
        refused.value = null
    }

    private val asking = MutableStateFlow(false)

    /** The company of the last tapped notice is being asked about: the app is covered, as the iPhone's is (iOS `isSwitchingOrganization`). */
    val opening: StateFlow<Boolean> = asking.asStateFlow()

    /**
     * Each tap, once, for [session]. A tap from another of the person's companies switches to it first and is routed
     * by the session that opens next (iOS `pendingAfterOrganizationSwitch`), only if that session is the company's;
     * a refused switch routes nothing and says why ([notOpened]), and so does a notice of another company when nobody can tell
     * whether it is one of theirs: Home then, when their companies could not be read. No rulebook answer routes nothing.
     */
    fun routes(session: Session): Flow<PushRoute> = flow {
        // A tap kept across a switch is tried once here. If this session is still not its company, it is dropped, so a
        // switch that lands elsewhere never loops. One still in the inbox was cut short before its answer: asked below.
        // Taken only once answered, as below: the phone turned while the rulebook is asked leaves it for the next collector.
        inbox.keptAfterSwitch(session.uid)?.let { raw ->
            val outcome = if (raw == inbox.taps.value) null else resolve(raw, session)
            inbox.takeAfterSwitch(session.uid)
            (outcome as? PushTapResolver.Outcome.Route)?.let { emit(PushRoute(pushTarget(it.destination, it.weekStartMs))) }
        }
        emitAll(inbox.taps.filterNotNull().mapNotNull { raw ->
            val route = when (val outcome = resolve(raw, session)) {
                is PushTapResolver.Outcome.Route -> PushRoute(pushTarget(outcome.destination, outcome.weekStartMs))
                is PushTapResolver.Outcome.OtherCompany -> {
                    refused.value = null
                    // Kept before the switch starts (it ends this session); dropped again if the switch is refused.
                    inbox.routeAfterSwitch(session.uid, raw)
                    asking.value = true
                    val check = try {
                        request(session.uid, outcome.organizationId)
                    } finally {
                        asking.value = false
                    }
                    if (check !is SwitchCheck.Allowed) {
                        inbox.dropAfterSwitch()
                        refused.value = check
                    }
                    null
                }
                is PushTapResolver.Outcome.CompanyNotKnown -> {
                    refused.value = outcome.why
                    PushRoute(null).takeIf { outcome.why == SwitchCheck.Unreadable }
                }
                else -> null
            }
            // Taken only once answered: the phone turned mid-way (the other company's check reads the server) leaves the
            // tap for the next collector.
            inbox.taken(raw)
            route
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
internal fun pushTarget(destination: kotlinx.serialization.json.JsonObject?, weekStartMs: Long? = null): InboxTarget? =
    if (destination?.get("kind")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } == "notifications") {
        InboxTarget.Open(Routes.NOTIFICATIONS)
    } else {
        inboxTarget(destination, weekStartMs)
    }

/** iOS `ContentView.routeNotificationTap`: Home first, then the page the notice points to. */
@Composable
internal fun PushTapRouting(session: Session, viewModel: PushTapViewModel = hiltViewModel(key = "push.taps")) {
    PushTapRouting(session, routes = { viewModel.routes(session) })
    val opening by viewModel.opening.collectAsStateWithLifecycle()
    if (opening) NoticeCompanyOpeningCover()
    val notOpened by viewModel.notOpened.collectAsStateWithLifecycle()
    notOpened?.let { NoticeCompanyNotOpenedAlert(it, onDismiss = viewModel::dismissNotOpened) }
}

/**
 * "Loading your jobs" over the whole app from the tap on a notice of another of the person's companies until that company has
 * answered; the page of the switch itself (`SessionUi.Switching`) then goes on with the same words. What is open under it stays
 * as it was, for when the company does not open. It waits while the app lock is over the app.
 */
@Composable
internal fun NoticeCompanyOpeningCover() {
    if (LocalAppLockCovering.current) return
    WholePageDialog(onDismissRequest = {}, dismissOnBackPress = false, dismissOnClickOutside = false) {
        OpeningScreen(switching = true)
    }
}

/**
 * iOS `ProjectPlannerRootView`'s "Couldn't switch organisation", for a tapped notice of another of the person's companies and
 * for a company chosen on a Switch organisation page that was left before the answer: the reason as that page words it. It
 * waits while the app lock is over the app.
 */
@Composable
internal fun NoticeCompanyNotOpenedAlert(check: SwitchCheck, onDismiss: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val reason = (check as? SwitchCheck.Refused)?.message ?: SwitchOrganisationViewModel.errorFor(check)?.let { stringResource(it) }.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.switch_org_failed_title)) },
        text = { Text(reason, modifier = Modifier.testTag("pushTap.notOpened")) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("projectPlannerRoot.ok")) { Text(stringResource(R.string.ok)) } },
    )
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
                null -> nav.openPush(null)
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
    val activity = LocalActivity.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val refused = activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
        notificationPromptClosed(context, granted, refused)
    }
    NotificationPermissionPrompt(request = { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) })
}

/**
 * When to show the prompt ([request]): once per phone, only while the permission is not [granted], and never under the
 * app lock; again only after it was put away without an answer ([notificationPromptClosed]), and then not before the
 * signed-in app is opened anew. Split from the system launcher so a screen test can see whether it asks
 * (`NotificationPermissionPromptTest`).
 */
@Composable
internal fun NotificationPermissionPrompt(
    granted: (Context) -> Boolean = { ContextCompat.checkSelfPermission(it, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED },
    request: () -> Unit,
) {
    // Looked at once. The phone's prompt pauses the app, so with the app lock on the privacy cover comes and goes around it:
    // without this, a prompt put away with Back would come straight back, each time. A turned phone doesn't ask again either.
    var looked by rememberSaveable { mutableStateOf(false) }
    // The system's prompt waits until the app is unlocked (it would otherwise open over the lock screen).
    if (LocalAppLockCovering.current) return
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        if (looked) return@LaunchedEffect
        looked = true
        val prefs = context.getSharedPreferences(PROMPT_PREFS, Context.MODE_PRIVATE)
        if (granted(context)) {
            // Allowed since, in the phone's settings: turned off there later, that is the person's answer.
            prefs.edit().remove(PROMPT_PUT_AWAY).apply()
            return@LaunchedEffect
        }
        if (prefs.getBoolean(PROMPT_ASKED, false) && !prefs.getBoolean(PROMPT_PUT_AWAY, false)) return@LaunchedEffect
        prefs.edit().putBoolean(PROMPT_ASKED, true).remove(PROMPT_PUT_AWAY).apply()
        request()
    }
}

/**
 * The prompt closed. Put away with Back nothing was chosen: the phone then says neither allowed ([granted]) nor refused
 * ([refused]: `shouldShowRequestPermissionRationale`, true after "Don't allow"), and the prompt shows again the next time the
 * signed-in app is opened anew. The iPhone's prompt can't be put away.
 */
internal fun notificationPromptClosed(context: Context, granted: Boolean, refused: Boolean) {
    if (granted || refused) return
    context.getSharedPreferences(PROMPT_PREFS, Context.MODE_PRIVATE).edit().putBoolean(PROMPT_PUT_AWAY, true).apply()
}

/** The saved settings that record the prompt was shown, and that it was put away without an answer: their file and keys. */
internal const val PROMPT_PREFS = "push"
internal const val PROMPT_ASKED = "notificationPromptAsked"
internal const val PROMPT_PUT_AWAY = "notificationPromptPutAway"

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
