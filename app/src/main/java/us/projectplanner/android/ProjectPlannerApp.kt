package us.projectplanner.android

import android.app.Application
import com.google.firebase.crashlytics.FirebaseCrashlytics
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import us.projectplanner.android.crash.CrashReportScrub
import us.projectplanner.android.data.AppForegrounds
import us.projectplanner.android.data.AuthClaimsMarker
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.LastSeenHeartbeat
import us.projectplanner.android.data.OrganizationSwitcher
import us.projectplanner.android.data.OwnEmailChange
import us.projectplanner.android.data.OwnTimesheetNotes
import us.projectplanner.android.data.PostcodeLookup
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.UnfinishedExports
import us.projectplanner.android.data.headStart
import us.projectplanner.android.data.offline.OutboxSync
import us.projectplanner.android.data.push.PushTokenRegistrar
import us.projectplanner.android.data.reminders.LocalReminderSchedule
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackCenter
import us.projectplanner.android.ui.files.SignedOutFiles
import us.projectplanner.android.ui.pay.TimesheetExportFiles
import us.projectplanner.android.ui.push.PushChannel
import us.projectplanner.android.ui.reminders.cancelWithTheAccount
import us.projectplanner.android.ui.report.CacheWeeklyReportFiles
import us.projectplanner.android.ui.site.ToolboxTalkPdfFiles
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class ProjectPlannerApp : Application() {
    @Inject lateinit var engine: RulebookEngine
    @Inject lateinit var outboxSync: OutboxSync
    @Inject lateinit var storedFiles: StoredFileFetcher
    @Inject lateinit var auth: AuthRepository
    @Inject lateinit var authClaims: AuthClaimsMarker
    @Inject lateinit var feedback: FeedbackCenter
    @Inject lateinit var pushTokens: PushTokenRegistrar
    @Inject lateinit var lastSeen: LastSeenHeartbeat
    @Inject lateinit var ownEmail: OwnEmailChange
    @Inject lateinit var foregrounds: AppForegrounds
    @Inject lateinit var unfinishedExports: UnfinishedExports
    @Inject lateinit var reminders: LocalReminderSchedule
    @Inject lateinit var switcher: dagger.Lazy<OrganizationSwitcher>
    @Inject lateinit var ownNotes: dagger.Lazy<OwnTimesheetNotes>
    @Inject lateinit var documents: dagger.Lazy<DocumentReader>
    @Inject lateinit var postcodes: dagger.Lazy<PostcodeLookup>

    /** Lives as long as the app. */
    val appScope = CoroutineScope(SupervisorJob())

    override fun onCreate() {
        // First of all: crash reports carry no error messages, which can hold names, ids or amounts (owner's request of
        // 23 Dec 2026). Crashlytics installs its crash handler as it starts, so it is asked for first; release only.
        CrashReportScrub.install(FirebaseCrashlytics.getInstance())
        super.onCreate()
        // Firebase itself starts from google-services.json before this runs; App Check goes in before any read.
        installAppCheck()
        // Feedback sounds and haptics (iOS `Feedback.player = FeedbackCenter.shared`). Nothing loads until the first one plays.
        Feedback.player = feedback
        // Warm the rule engine in the background at launch (about 0.6–0.7 s); screens wait for it to be ready.
        appScope.launch { engine.start() }
        // Meanwhile the first wait for the server begins too, instead of after it: every page's reads come once the rules are up.
        // Only when the person is opening the app; one started by a push shows nothing. App Check is in already (above).
        val startedInForeground = processStartedInForeground()
        if (startedInForeground) appScope.launch(Dispatchers.IO) { headStart(auth.currentUid) { documents.get() } }
        // Changes made offline are sent when the phone is online with their account signed in (wave 1 slice 3).
        outboxSync.start(appScope)
        // RULEBOOK 1.32.4 §16: follow the signed-in person's auth-claims marker and refresh the ID token when it names
        // newer claims (iOS `watchAuthClaimsMarker`, from its auth state listener): replaced on another account, stopped
        // on sign-out, kept across a switch of organisation.
        authClaims.start(appScope, auth.user.map { it?.uid })
        // RULEBOOK §1 / §13 (parity A15): at launch with an account signed in and on every sign-in, save this phone's
        // push token to that account's own users document (iOS `reregisterPushTokenIfAvailable` on the signed-in user
        // loading). A device-owned field, so a launch may write it; a save that changes nothing writes nothing.
        appScope.launch {
            auth.user.map { it?.uid }.distinctUntilChanged().collect { uid ->
                if (uid != null) pushTokens.reregisterIfAvailable()
            }
        }
        // RULEBOOK §14 (parity A56): a person who asked for another sign-in email on this phone and has now signed in with it
        // gets it on their record (iOS `syncSignedInEmailToProfileIfNeeded`); nothing for anybody else, and no page waits.
        ownEmail.start(appScope, auth.user)
        // Whether the app is on screen now: set by the activity callbacks below (a rotation changes nothing).
        val inForeground = MutableStateFlow(startedInForeground)
        // RULEBOOK §1's device-owned `lastSeenAt` (parity A79): on launch, sign-in and each return to the app, then every
        // 15 minutes while it stays open (iOS `recordCurrentUserLastSeenIfDue` and the `LastSeenHeartbeat` loop).
        lastSeen.start(appScope, auth.user.map { it?.uid }, inForeground, engine.state.map { it is EngineState.Ready })
        // Each time the app comes back to the foreground (iOS `willEnterForegroundNotification`, parity A81): the queue is
        // sent and the push token saved again; leaving the app stops the heartbeat above.
        registerActivityLifecycleCallbacks(
            AppForegroundCallbacks(
                AppForegroundTracker(startedInForeground, onBackground = { inForeground.value = false }) {
                    inForeground.value = true
                    outboxSync.appForegrounded()
                    // Parity A79: every live listener that failed is attached again now, not at its next retry (up to
                    // a minute away); working listeners are untouched (iOS `ReloadOnForeground.swift`).
                    foregrounds.post()
                    // Parity A15: save this phone's push token again (an Android addition, known issue #166 f): a token
                    // removal queued by an offline sign-out may have landed after the last save. Writes nothing when
                    // the stored list is already right; does nothing signed out.
                    appScope.launch { pushTokens.reregisterIfAvailable() }
                },
            ),
        )
        // The channel pushes arrive on (wave 1 slice 6); creating it again changes nothing.
        PushChannel.ensure(this)
        // The reminders this phone has set (A77) go with the account and the company they were made for.
        // The switcher is made off the main thread: it reads files, and a launch must not wait for them.
        reminders.cancelWithTheAccount(appScope, auth.user.map { it?.uid }, flow { emitAll(switcher.get().target) })
        // Exported timesheets' PDFs hold pay: they go with every sign-out, ours or Firebase's, and so does the note of an
        // export that did not finish (A66).
        appScope.launch { TimesheetExportFiles.clearWhenSignedOut(auth.user.map { it?.uid }, cacheDir, unfinishedExports) }
        // A note to the line manager not saved yet goes with the account that typed it (A65).
        appScope.launch { OwnTimesheetNotes.clearWithTheAccount(auth.user.map { it?.uid }) { ownNotes.get().clear() } }
        // The in-app viewers' temporary files left by a killed process or kept after Share, older than an hour (A24).
        appScope.launch(Dispatchers.IO) { storedFiles.sweepStale() }
        // A Weekly report's files hold everyone's pay: they go with every sign-out, ours or Firebase's (A35).
        appScope.launch { CacheWeeklyReportFiles.clearWhenSignedOut(auth.user.map { it?.uid }) { File(cacheDir, StoredFileFetcher.VIEWER_FOLDER) } }
        // A toolbox talk's PDF holds signatures (A54).
        appScope.launch { ToolboxTalkPdfFiles.clearWhenSignedOut(auth.user.map { it?.uid }) { File(cacheDir, StoredFileFetcher.VIEWER_FOLDER) } }
        // The overtime, price work, expense and site audit reports, the variations workbook, the week's calendar, the maps'
        // pictures and postcodes, and the copies of photos and documents taken or picked.
        appScope.launch {
            SignedOutFiles.clearWithTheAccount(auth.user.map { it?.uid }, cacheDir, PostcodeLookup.savedIn(filesDir)) { postcodes.get().forget() }
        }
    }
}
