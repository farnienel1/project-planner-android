package us.projectplanner.android.di

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck
import com.google.firebase.auth.auth
import com.google.firebase.firestore.firestore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import us.projectplanner.android.data.offline.WaitingChanges
import us.projectplanner.android.data.phoneAppCheck
import us.projectplanner.android.data.AccountDeleter
import us.projectplanner.android.data.AccountDeletionHandover
import us.projectplanner.android.data.AccountDeletionRunner
import us.projectplanner.android.data.AccountHandingOver
import us.projectplanner.android.data.AddressSearch
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.PasswordResetSender
import us.projectplanner.android.data.StaffPasswordResetSender
import us.projectplanner.android.data.WebPasswordResetRoute
import us.projectplanner.android.data.push.OpenAppPush
import us.projectplanner.android.data.push.PushRegistrationStatus
import us.projectplanner.android.data.push.PushTestSender
import us.projectplanner.android.data.push.PushTokenRegistrar
import us.projectplanner.android.rulebook.waitingChangesKeptText
import us.projectplanner.android.ui.auth.SignedOutNotice
import us.projectplanner.android.ui.pay.SharedPreferencesNoteDrafts
import us.projectplanner.android.ui.push.SharedPreferencesPushTokenMemory
import us.projectplanner.android.ui.push.firebaseMessagingToken
import us.projectplanner.android.data.AuthClaimsMarker
import us.projectplanner.android.data.AuthClaimsRefreshes
import us.projectplanner.android.data.AppForegrounds
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.listenerReattachTriggers
import us.projectplanner.android.data.FirebaseIdTokenSource
import us.projectplanner.android.data.FirebaseAccountDeletionBackend
import us.projectplanner.android.data.FirebaseInviteEmailSender
import us.projectplanner.android.data.BookingCancelledNotifier
import us.projectplanner.android.data.FirestoreOvertimeRecords
import us.projectplanner.android.data.FirestoreSavedOvertimeReads
import us.projectplanner.android.data.SavedOvertimeReads
import us.projectplanner.android.data.OvertimeReopenNotifier
import us.projectplanner.android.data.and
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.BookingPersonPay
import us.projectplanner.android.data.AnnualLeaveAdjuster
import us.projectplanner.android.data.BookingLeaveNotices
import us.projectplanner.android.data.DeferredLeaveNoticeQueue
import us.projectplanner.android.data.ClientCreatedNotifier
import us.projectplanner.android.data.ClientEditing
import us.projectplanner.android.data.ClientEditor
import us.projectplanner.android.data.DeadlineEditor
import us.projectplanner.android.data.JobTypesEditing
import us.projectplanner.android.data.JobTypesEditor
import us.projectplanner.android.data.DeadlineNotifier
import us.projectplanner.android.data.FirestoreOrganizationUsersQuery
import us.projectplanner.android.data.LeaveRequester
import us.projectplanner.android.data.LastSeenHeartbeat
import us.projectplanner.android.data.recordLastSeen
import us.projectplanner.android.data.OwnEmailChange
import us.projectplanner.android.data.OwnLeaveChanger
import us.projectplanner.android.data.SessionNoticeRosters
import us.projectplanner.android.data.ClashApprovals
import us.projectplanner.android.data.WarningDismissals
import us.projectplanner.android.ui.home.HomeMetricsStore
import us.projectplanner.android.ui.people.LateInvitations
import us.projectplanner.android.ui.people.LateInviteWords
import us.projectplanner.android.ui.people.ResourceAccountActionWords
import us.projectplanner.android.ui.people.UserDeleteNotices
import us.projectplanner.android.ui.home.SharedPreferencesHomeMetricsStore
import us.projectplanner.android.ui.home.HomeQuickActionStore
import us.projectplanner.android.ui.home.SharedPreferencesHomeQuickActionStore
import us.projectplanner.android.ui.site.SharedPreferencesKeptSignatures
import us.projectplanner.android.ui.warnings.SharedPreferencesWarningsSortStore
import us.projectplanner.android.ui.warnings.WarningsSortStore
import us.projectplanner.android.ui.settings.AppearancePreference
import us.projectplanner.android.ui.feedback.FeedbackCenter
import us.projectplanner.android.ui.feedback.SharedPreferencesFeedbackSettings
import us.projectplanner.android.ui.feedback.SoundPoolFeedbackOutput
import us.projectplanner.android.ui.feedback.ViewHapticOutput
import us.projectplanner.android.ui.settings.SharedPreferencesAppearanceStore
import us.projectplanner.android.data.offline.LastSynced
import us.projectplanner.android.ui.offline.SharedPreferencesLastSyncedStore
import us.projectplanner.android.ui.people.SharedPreferencesPendingSignInEmail
import us.projectplanner.android.ui.tabs.SharedPreferencesTabOrderStore
import us.projectplanner.android.ui.tabs.TabOrderPreference
import us.projectplanner.android.ui.tasks.SharedPreferencesTaskFilterStore
import us.projectplanner.android.ui.tasks.TaskFilterStore
import us.projectplanner.android.data.FirestorePersonTimesheetReads
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.CompanyAccess
import us.projectplanner.android.data.CompanyAccessReader
import us.projectplanner.android.data.ComplianceEditor
import us.projectplanner.android.data.ComplianceSharer
import us.projectplanner.android.data.ComplianceZipper
import us.projectplanner.android.data.WebComplianceShareWebsite
import us.projectplanner.android.data.FileLinks
import us.projectplanner.android.data.FileReporter
import us.projectplanner.android.data.OrganisationSettingsEditor
import us.projectplanner.android.data.OrgSettingsSaves
import us.projectplanner.android.data.HealthSafetyUploads
import us.projectplanner.android.data.HttpDownloader
import us.projectplanner.android.data.SiteAuditDraftStore
import us.projectplanner.android.data.SiteAuditSender
import us.projectplanner.android.data.StorageFileLinks
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.FirestoreDocumentReader
import us.projectplanner.android.data.FirestoreLinkedRowReads
import us.projectplanner.android.data.LinkedRowCopier
import us.projectplanner.android.data.FirestoreMembershipQueries
import us.projectplanner.android.data.MembershipQueries
import us.projectplanner.android.data.OrganizationMemberships
import us.projectplanner.android.data.OrganizationSwitcher
import us.projectplanner.android.data.FirestorePlannedListener
import us.projectplanner.android.data.DataParityLogStore
import us.projectplanner.android.data.DataParityServer
import us.projectplanner.android.data.FirestoreDataParityServer
import us.projectplanner.android.ui.settings.SharedPreferencesDataParityLogStore
import us.projectplanner.android.data.HttpNagerDateSource
import us.projectplanner.android.data.MapTileSource
import us.projectplanner.android.data.NagerDateSource
import us.projectplanner.android.data.OsmTileSource
import us.projectplanner.android.data.PostcodeLookup
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.LegalPackWriter
import us.projectplanner.android.data.CatalogueUploadRunner
import us.projectplanner.android.data.FirestoreCatalogueReads
import us.projectplanner.android.data.ManagerRemovedNotices
import us.projectplanner.android.data.OperativeDeletedNotifier
import us.projectplanner.android.data.MaterialCatalogueCsv
import us.projectplanner.android.data.JobEditor
import us.projectplanner.android.data.MaterialCatalogueUpload
import us.projectplanner.android.data.MaterialCatalogueEditor
import us.projectplanner.android.data.MaterialLineEditor
import us.projectplanner.android.data.MaterialNotifier
import us.projectplanner.android.data.WholesalerEditor
import us.projectplanner.android.data.LeaveDecider
import us.projectplanner.android.data.PersonLeaveBooker
import us.projectplanner.android.data.TaskEditor
import us.projectplanner.android.data.TaskNotifier
import us.projectplanner.android.data.NotificationReadWriter
import us.projectplanner.android.data.OnboardingDismisser
import us.projectplanner.android.data.ToolboxIssuer
import us.projectplanner.android.data.ToolboxRecipientRemover
import us.projectplanner.android.data.ToolboxReminderSender
import us.projectplanner.android.data.ToolboxSigner
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.UserAdder
import us.projectplanner.android.data.UserEditor
import us.projectplanner.android.data.FirestoreUserDeleteReads
import us.projectplanner.android.data.UserDeleteReads
import us.projectplanner.android.data.UserDeleter
import us.projectplanner.android.data.PushTapResolver
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.offline.OfflineSyncResultStore
import us.projectplanner.android.ui.offline.AndroidSyncResultNotifier
import us.projectplanner.android.ui.offline.ownChangeTitle
import us.projectplanner.android.ui.push.AndroidPostedNotifications
import us.projectplanner.android.ui.push.AppIconNumber
import us.projectplanner.android.data.reminders.LocalReminderSchedule
import us.projectplanner.android.data.reminders.nextCutOffReminders
import us.projectplanner.android.data.DeadlineReminderPeople
import us.projectplanner.android.data.DeadlineReminderRows
import us.projectplanner.android.data.DeadlineReminderWriting
import us.projectplanner.android.ui.reminders.AndroidReminderAlarm
import us.projectplanner.android.ui.reminders.AndroidReminderPoster
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.offline.AndroidConnectivity
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.FirebaseObjectStore
import us.projectplanner.android.data.PayeClaimEditor
import us.projectplanner.android.data.TimesheetEntryReviewer
import us.projectplanner.android.data.TimesheetNotSaved
import us.projectplanner.android.data.OwnTimesheetEntriesSaver
import us.projectplanner.android.data.OwnTimesheetNotes
import us.projectplanner.android.data.OwnTimesheetRevisions
import us.projectplanner.android.data.OwnTimesheetSaver
import us.projectplanner.android.data.DeclinedEntryNotifier
import us.projectplanner.android.data.TimesheetEntryAmountEditor
import us.projectplanner.android.data.TimesheetSubmittedNotifier
import us.projectplanner.android.data.PersonalSiteAuditEditor
import us.projectplanner.android.data.PhoneAddressSearch
import us.projectplanner.android.data.AttachmentUploader
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.SubcontractorDocumentEditor
import us.projectplanner.android.data.QualificationsEditor
import us.projectplanner.android.data.ProfilePhotoSaver
import us.projectplanner.android.data.offline.AtomicOutboxFile
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.data.offline.OutboxReplayer
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.BookingSaver
import us.projectplanner.android.data.replaceFollowUps
import us.projectplanner.android.data.FirestoreSubcontractorBookingReads
import us.projectplanner.android.data.SubcontractorBookingSaver
import us.projectplanner.android.data.LateBookingRefusals
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.ReplaceQuestions
import us.projectplanner.android.data.offline.OutboxSync
import us.projectplanner.android.data.offline.ReplaySessionContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import us.projectplanner.android.data.write.afterwardsScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import us.projectplanner.android.ui.legal.LegalPack
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.SessionAccessWatch
import us.projectplanner.android.data.SessionRepository
import us.projectplanner.android.data.SessionStore
import us.projectplanner.android.data.SignUpEmailResender
import us.projectplanner.android.data.SuperAdminTransfer
import us.projectplanner.android.rulebook.lastSeenTimings
import us.projectplanner.android.rulebook.offlineRetryDelaySeconds
import us.projectplanner.android.data.VariationEditor
import us.projectplanner.android.data.VariationNotices
import us.projectplanner.android.data.VariationNotifier
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.session.OneSignOut
import us.projectplanner.android.R
import us.projectplanner.android.ui.site.redrawSiteAuditPhoto
import kotlinx.coroutines.withContext
import javax.inject.Singleton

/** Logcat tag for a held save's clean-up that failed after its page had gone (known issue #128). */
private const val AFTERWARDS_LOG_TAG = "ProjectPlanner"

/** Says what failed and the error's kind only: the release app logs this too, and an error's own words can hold a document's path. */
internal fun logAfterwards(what: String, error: Throwable) {
    Log.w(AFTERWARDS_LOG_TAG, "$what (${error.javaClass.simpleName})")
}

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    /**
     * The one sign-out path (RULEBOOK §13): this phone's push token is removed from the signed-in account first
     * ([PushTokenRegistrar.removeBeforeSignOut], bounded by `WRITE_TIMINGS.signOutCleanupSeconds`).
     */
    @Provides @Singleton
    fun provideAuthRepository(engine: RulebookEngine, pushTokens: PushTokenRegistrar): AuthRepository =
        AuthRepository(Firebase.auth, engine, pushTokens::removeBeforeSignOut, log = { Log.w("SignIn", it) })

    /**
     * A person's own sign-in email (parity A56, RULEBOOK §14): Edit user asks for another one, and [ProjectPlannerApp] starts
     * the part after they have signed in with it (iOS `syncSignedInEmailToProfileIfNeeded`).
     */
    @Provides @Singleton
    fun provideOwnEmailChange(
        @ApplicationContext context: Context,
        engine: RulebookEngine,
        writer: FirestoreWriter,
        reads: UserDeleteReads,
        auth: AuthRepository,
    ): OwnEmailChange = OwnEmailChange(engine, writer, reads, auth, SharedPreferencesPendingSignInEmail(context))

    /** "Forgot password?" and More's "Reset password": the website's reset route, and Firebase's own email only when the route says it cannot send. */
    @Provides @Singleton
    fun providePasswordResetSender(auth: AuthRepository): PasswordResetSender =
        PasswordResetSender(WebPasswordResetRoute(), auth::sendPasswordReset)

    /** "Send password reset" on Edit user and on a row of Manage users: the website's route for somebody else's password. */
    @Provides @Singleton
    fun provideStaffPasswordResetSender(): StaffPasswordResetSender = StaffPasswordResetSender.of(Firebase.auth)

    /** What this phone knows of its push set-up (iOS `PushRegistrationStatus.shared`), for the Notifications check. */
    @Provides @Singleton
    fun providePushRegistrationStatus(): PushRegistrationStatus = PushRegistrationStatus()

    /**
     * Saves this phone's FCM token to the signed-in Firebase Auth account and removes it on sign-out (parity A15,
     * RULEBOOK §13 / P41; iOS `FirebaseBackend.registerPushToken`). The uid is read from Firebase Auth directly, so the
     * sign-out path above can depend on this without a cycle.
     */
    @Provides @Singleton
    fun providePushTokenRegistrar(
        @ApplicationContext context: Context,
        engine: RulebookEngine,
        writer: FirestoreWriter,
        status: PushRegistrationStatus,
        reader: DocumentReader,
    ): PushTokenRegistrar = PushTokenRegistrar(
        engine = engine,
        writer = writer,
        memory = SharedPreferencesPushTokenMemory(context),
        status = status,
        currentUid = { Firebase.auth.currentUser?.uid },
        deviceToken = { firebaseMessagingToken() },
        reader = reader,
    )

    /**
     * "Send test notification" on the Notifications check (parity A19, RULEBOOK §13 `push_test`; iOS
     * `NotificationService.sendTemporaryPushDiagnosticToCurrentUser`).
     */
    @Provides @Singleton
    fun providePushTestSender(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        registrar: PushTokenRegistrar,
        connectivity: Connectivity,
    ): PushTestSender = PushTestSender(
        engine = engine,
        writer = writer,
        registrar = registrar,
        online = connectivity.isOnline,
        currentUid = { Firebase.auth.currentUser?.uid },
    )

    /** Whether a push that arrives while the app is open is shown (parity A15). */
    @Provides @Singleton
    fun provideOpenAppPush(engine: RulebookEngine, reader: DocumentReader): OpenAppPush =
        OpenAppPush(engine, reader) { Firebase.auth.currentUser?.uid }

    @Provides @Singleton
    fun provideDocumentReader(): DocumentReader = FirestoreDocumentReader(Firebase.firestore)

    @Provides @Singleton
    fun provideSessionStore(@ApplicationContext context: Context): SessionStore = SessionStore(context)

    @Provides @Singleton
    fun provideSessionRepository(
        engine: RulebookEngine,
        reader: DocumentReader,
        store: SessionStore,
        legalPack: LegalPack,
        memberships: OrganizationMemberships,
    ): SessionRepository = SessionRepository(engine, reader, store, legalPack.version, companies = { uid, id -> memberships.load(uid, id, null) })

    /** Follows the open session's own documents, so changed access shows at once (known issue #93). Read only. */
    @Provides @Singleton
    fun provideSessionAccessWatch(
        engine: RulebookEngine,
        listener: PlannedListener,
        reader: DocumentReader,
        sessions: SessionRepository,
    ): SessionAccessWatch = SessionAccessWatch(engine, listener, reader, sessions::reopen)

    /** The reads that find a person's companies (iOS `fetchOrganizationsForCurrentUser`). */
    @Provides @Singleton
    fun provideMembershipQueries(): MembershipQueries = FirestoreMembershipQueries(Firebase.firestore)

    /** The Switch organisation list (parity A8), one for the app so a short scan keeps what was known. */
    @Provides @Singleton
    fun provideOrganizationMemberships(
        engine: RulebookEngine,
        reader: DocumentReader,
        queries: MembershipQueries,
        store: SessionStore,
    ): OrganizationMemberships = OrganizationMemberships(engine, reader, queries, store::rememberedOrganizationId)

    /** One switch at a time, carried out by the app root (iOS `queueOrganizationSwitch`). */
    @Provides @Singleton
    fun provideOrganizationSwitcher(sessions: SessionRepository): OrganizationSwitcher = OrganizationSwitcher(sessions)

    @Provides @Singleton
    fun provideLegalPack(@ApplicationContext context: Context): LegalPack = LegalPack.load(context)

    @Provides @Singleton
    fun provideLegalPackWriter(engine: RulebookEngine, writer: FirestoreWriter): LegalPackWriter = LegalPackWriter(engine, writer)

    /** The one place shared documents are written (parity A80): rulebook write discipline, bounded wait, Pending sync. */
    @Provides @Singleton
    fun providePendingWrites(): PendingWrites = PendingWrites()

    @Provides @Singleton
    fun provideFirestoreWriter(engine: RulebookEngine, pending: PendingWrites): FirestoreWriter =
        // The signed-in uid is read only by the device-owned writes (this phone's push token, RULEBOOK §1 / §13).
        FirestoreWriter(engine, FirestoreWriteSink(Firebase.firestore), pending, authUid = { Firebase.auth.currentUser?.uid }, log = { Log.w("Saves", it) })

    /** The phone's connection (parity A16), one listener for the whole app. */
    @Provides @Singleton
    fun provideConnectivity(@ApplicationContext context: Context): Connectivity =
        AndroidConnectivity(context, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /** When the server last answered with an organisation's bookings: "Last updated …" offline (RULEBOOK §2). */
    @Provides @Singleton
    fun provideLastSynced(@ApplicationContext context: Context): LastSynced = LastSynced(SharedPreferencesLastSyncedStore(context))

    /** The queue of changes made offline (parity A81), kept in the app's private files across restarts. */
    @Provides @Singleton
    fun provideOutboxStore(@ApplicationContext context: Context, engine: RulebookEngine, auth: AuthRepository): OutboxStore =
        OutboxStore(engine, AtomicOutboxFile(File(context.filesDir, "offline-outbox.json")))
            // From the first screen on, nobody sees what is kept for somebody else; [OutboxSync] follows who signs in after.
            .also { it.showOnly(auth.currentUid) }

    /** Refused booking changes kept for "Not synced" (RULEBOOK §2 1.86.0): on this phone only, never Firestore. */
    @Provides @Singleton
    fun provideOfflineSyncResultStore(@ApplicationContext context: Context, engine: RulebookEngine): OfflineSyncResultStore =
        OfflineSyncResultStore(engine, AtomicOutboxFile(File(context.filesDir, "offline-sync-results.json")))

    @Provides @Singleton
    fun provideOutboxReplayer(
        @ApplicationContext context: Context,
        store: OutboxStore,
        writer: FirestoreWriter,
        engine: RulebookEngine,
        results: OfflineSyncResultStore,
        iconNumber: AppIconNumber,
        replayContext: ReplaySessionContext,
        rowCopier: LinkedRowCopier,
        notices: BookingLeaveNotices,
        cancelled: BookingCancelledNotifier,
        reopened: OvertimeReopenNotifier,
        memberships: OrganizationMemberships,
    ): OutboxReplayer = OutboxReplayer(
        store, writer, engine, CoroutineScope(SupervisorJob() + Dispatchers.Default),
        results = results,
        notifier = AndroidSyncResultNotifier(context, iconNumber),
        context = replayContext,
        rowCopier = rowCopier,
        // A leave request queued offline tells its approvers once the server confirms it (iOS `DeferredLeaveNoticeQueue`).
        followUps = notices,
        // A queued delete or Replace tells the booker and the job's managers once its replay is applied (RULEBOOK §13).
        cancelled = cancelled,
        // A queued edit, delete or Replace that reopens an overtime line tells the person (RULEBOOK §25).
        reopened = reopened,
        // What waited for somebody who was signed out by the app (RULEBOOK §2, 1.190.0). A short list of companies is no list.
        waiting = WaitingChanges(engine, replayContext::openOrganizationId, {
            replayContext.session?.let { memberships.membershipIds(it) }?.takeIf { it.complete }?.ids
        }),
        // "Not synced" names a change as the sync list does.
        titleOf = { entry -> ownChangeTitle(entry.actionId)?.let(context::getString) },
    )

    /**
     * The booking and leave request notices (plan 1.123.0 S2, S3; iOS `NotificationService`): a leave request's
     * notices held on this phone ("deferred-leave-notices.json", iOS `deferred_leave_notices_v1`) until the server
     * confirms it, sent from the app's scope, never a screen's.
     */
    @Provides @Singleton
    fun provideBookingLeaveNotices(
        @ApplicationContext context: Context,
        engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
    ): BookingLeaveNotices = BookingLeaveNotices(
        engine, writer, reader,
        SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
        DeferredLeaveNoticeQueue(AtomicOutboxFile(File(context.filesDir, "deferred-leave-notices.json"))),
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
        { auth.currentUid },
    )

    /**
     * "Booking cancelled" (RULEBOOK §13 1.138.0 / 1.138.1; web `notifyBookingCancelled`): after a confirmed delete or
     * Replace, the rows `bookingCancelledNotices` gives, written as every other notice ([BookingLeaveNotices]), from the
     * app's scope so a closing screen never stops them.
     */
    @Provides @Singleton
    fun provideBookingCancelledNotifier(
        engine: RulebookEngine,
        reader: DocumentReader,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
    ): BookingCancelledNotifier = BookingCancelledNotifier(
        engine = engine,
        context = replayContext,
        rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
        reader = reader,
        rows = notices,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    /** A person's saved overtime reports from the server, read again right before Generate overtime report makes another. */
    @Provides @Singleton
    fun provideSavedOvertimeReads(): SavedOvertimeReads = FirestoreSavedOvertimeReads(Firebase.firestore)

    /**
     * The overtime reopen notice (RULEBOOK §25; iOS `notifyOvertimeLineReopened`): after a confirmed booking edit, delete
     * or Replace, the rows `overtimeReopenedNotifications` gives, written as every other notice ([BookingLeaveNotices]),
     * from the app's scope so a closing screen never stops them.
     */
    @Provides @Singleton
    fun provideOvertimeReopenNotifier(
        engine: RulebookEngine,
        reader: DocumentReader,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
    ): OvertimeReopenNotifier = OvertimeReopenNotifier(
        engine = engine,
        context = replayContext,
        rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
        reader = reader,
        records = FirestoreOvertimeRecords(Firebase.firestore),
        rows = notices,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    /**
     * "New variation added" and "Variation numbers updated" (RULEBOOK §22 "Notices"), through the notice writer every
     * other notice uses, from the app's scope.
     */
    @Provides @Singleton
    fun provideVariationNotices(
        engine: RulebookEngine,
        reader: DocumentReader,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
    ): VariationNotices = VariationNotifier(
        engine = engine,
        context = replayContext,
        rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
        reader = reader,
        rows = notices,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    /**
     * Adding, editing and changing the status of a variation (parity A52, RULEBOOK §22; iOS `FirebaseBackend.saveVariation`):
     * the variation and its two settings copies in one transaction, online only, then its notice ([VariationNotices]).
     */
    @Provides @Singleton
    fun provideVariationEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        gate: OfflineGate,
        connectivity: Connectivity,
        notices: VariationNotices,
        reads: UserDeleteReads,
    ): VariationEditor = VariationEditor(engine, writer, reader, reads, gate, connectivity.isOnline, notices)

    /**
     * Changing a job's deadlines (parity A43, RULEBOOK §23; iOS `ProjectDeadlinesView.persistDeadlines`): one transaction
     * on the job's stored list, online only, then the notice to the people added ([DeadlineNotifier]) through the notice
     * writer every other notice uses, from the app's scope.
     */
    @Provides @Singleton
    fun provideDeadlineEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        connectivity: Connectivity,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
        reminders: DeadlineReminderRows,
    ): DeadlineEditor = DeadlineEditor(
        engine, writer, connectivity.isOnline, CoroutineScope(SupervisorJob() + Dispatchers.Default),
        DeadlineNotifier(
            engine = engine,
            rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
            rows = notices,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            log = { Log.w("DeadlineNotices", it) },
        ),
        signedIn = { auth.currentUid },
        reminders = reminders,
    )

    /**
     * Book time off (plan 1.123.0 S3; iOS `HolidayView.submitHoliday`): the person's own leave, online through the
     * writer, offline through the queue when the rulebook allows it.
     */
    @Provides @Singleton
    fun provideLeaveRequester(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        store: OutboxStore,
        connectivity: Connectivity,
        notices: BookingLeaveNotices,
    ): LeaveRequester = LeaveRequester(engine, writer, store, connectivity.isOnline, notices, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /**
     * New documents the security rules let the app add but never change (RULEBOOK §1 "A save whose answer was lost"): one
     * for the whole app, so a form opened again still has its document's id and the answer nobody saw.
     */
    @Provides @Singleton
    fun provideNewRecordSaver(engine: RulebookEngine, writer: FirestoreWriter, connectivity: Connectivity): NewRecordSaver = NewRecordSaver(
        engine, writer, afterwardsScope { logAfterwards("A new record's answer was not dealt with", it) },
        signalBack = { uid -> connectivity.isOnline.first { it }; Firebase.auth.currentUser?.uid == uid },
    )

    /**
     * The manager's annual leave adjustment (parity A63; iOS `addAnnualLeaveAdjustment` + `notifyAnnualLeaveAdjusted`):
     * online through the writer when the rulebook allows it, the admins told through [BookingLeaveNotices].
     */
    @Provides @Singleton
    fun provideAnnualLeaveAdjuster(
        @ForPages engine: RulebookEngine,
        records: NewRecordSaver,
        connectivity: Connectivity,
        notices: BookingLeaveNotices,
        lateBookings: LateBookingRefusals,
    ): AnnualLeaveAdjuster = AnnualLeaveAdjuster(
        engine = engine,
        records = records,
        online = connectivity.isOnline,
        notices = notices,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        lateRefusal = lateBookings::refused,
    )

    /**
     * Your own leave changes (web P57, rulebook 1.124.0; iOS `HolidayView.requestCancellation`,
     * `HalfDayHolidayBookingEditorSheet`): Request cancellation and a booked day's slot, online only as the rulebook says.
     */
    @Provides @Singleton
    fun provideOwnLeaveChanger(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        connectivity: Connectivity,
        notices: BookingLeaveNotices,
        lateBookings: LateBookingRefusals,
        replayer: OutboxReplayer,
    ): OwnLeaveChanger = OwnLeaveChanger(
        engine, writer, connectivity.isOnline, notices, CoroutineScope(SupervisorJob() + Dispatchers.Default),
        lateRefused = lateBookings::refused,
        // A request made without a signal is taken out of this phone's queue, never sent (known issue #382).
        queued = replayer,
    )

    /** The question before a Replace of a booking on a signed timesheet: one for the whole app, over whichever page is open. */
    @Provides @Singleton
    fun provideReplaceQuestions(): ReplaceQuestions = ReplaceQuestions()

    /** Late refusals of booking writes, for the app-wide "Change not saved" alert (iOS `SDKPendingWrites.lateRefusal`). */
    @Provides @Singleton
    fun provideLateRefusals(replayContext: ReplaySessionContext): LateRefusals =
        LateRefusals(signedInUid = { Firebase.auth.currentUser?.uid }, openOrganizationId = replayContext::openOrganizationId)

    /** The same for a booking or a change to annual leave, which it names. */
    @Provides @Singleton
    fun provideLateBookingRefusals(engine: RulebookEngine, lateRefusals: LateRefusals): LateBookingRefusals =
        LateBookingRefusals(engine, lateRefusals, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /**
     * A booking save (S4, wired by the Schedule booking wizard, S5; iOS `ScheduleOperativeView.proceedWithBooking`):
     * the "You've Been Booked" notices ([BookingLeaveNotices]), the question before a Replace on a signed
     * timesheet ([SignedTimesheetSheets], [ReplaceQuestions]), the company-switch check (the open session's organisation), the account check and a
     * late refusal's alert. One for the whole app: its saves run one after the other.
     * What a Replace deletes is told as "Booking cancelled" and the overtime reopen notice. Notices run in the app's scope.
     */
    @Provides @Singleton
    fun provideBookingSaver(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        store: OutboxStore,
        connectivity: Connectivity,
        notices: BookingLeaveNotices,
        sheets: SignedTimesheetSheets,
        replayContext: ReplaySessionContext,
        lateBookings: LateBookingRefusals,
        cancelled: BookingCancelledNotifier,
        reopened: OvertimeReopenNotifier,
        replaceQuestions: ReplaceQuestions,
    ): BookingSaver = BookingSaver(
        engine = engine,
        writer = writer,
        outbox = store,
        notices = notices,
        online = connectivity.isOnline,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        signedSheets = sheets,
        askReplace = replaceQuestions::ask,
        // For each booking a Replace deletes: "Booking cancelled" (RULEBOOK §13) and the overtime reopen notice (§25).
        replaceFollowUps = cancelled.replaceFollowUps().and(reopened.replaceFollowUps()),
        openOrganizationId = replayContext::openOrganizationId,
        lateRefusal = lateBookings::refused,
        signedInUid = { Firebase.auth.currentUser?.uid },
        accessNow = { session -> replayContext.current(session.organizationId, session.uid)?.bookingAccess() },
    )

    /**
     * A new firm booking (S8; iOS `ScheduleSubcontractorView.save` → `SubcontractorStore.saveBooking`): online only
     * ([OfflineGate], `booking.create_subcontractor`), with a late refusal's alert as [provideBookingSaver].
     */
    @Provides @Singleton
    fun provideSubcontractorBookingSaver(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        connectivity: Connectivity,
        gate: OfflineGate,
        lateBookings: LateBookingRefusals,
    ): SubcontractorBookingSaver = SubcontractorBookingSaver(
        engine = engine,
        writer = writer,
        online = connectivity.isOnline,
        reads = FirestoreSubcontractorBookingReads(engine, Firebase.firestore),
        gate = gate,
        lateRefusal = lateBookings::refused,
        signedInUid = { Firebase.auth.currentUser?.uid },
    )

    /**
     * The open session as the offline replay reads it (known issues #47, #50; iOS `JobAccessContext` and `UserStore`):
     * set by `SessionDataViewModel` while a session is open.
     */
    @Provides @Singleton
    fun provideReplaySessionContext(): ReplaySessionContext = ReplaySessionContext()

    /**
     * The number the app's own notifications carry (wave 8 slice 6, `unreadNotificationBadgeCount`); one per app, as
     * iOS `NotificationService` sets the one app-icon badge. Sign-out clears the app's posted notifications through it.
     */
    @Provides @Singleton
    fun provideAppIconNumber(@ApplicationContext context: Context): AppIconNumber =
        AppIconNumber(AndroidPostedNotifications(context))

    /** The reminders this phone sets on itself (parity A77), kept in the app's private files across restarts. */
    @Provides @Singleton
    fun provideLocalReminderSchedule(@ApplicationContext context: Context, iconNumber: AppIconNumber, engine: RulebookEngine): LocalReminderSchedule =
        LocalReminderSchedule(
            AtomicOutboxFile(File(context.filesDir, "phone-reminders.json")),
            AndroidReminderAlarm(context),
            AndroidReminderPoster(context, iconNumber),
            nextCutOffs = engine::nextCutOffReminders,
        )

    /** The lines "Deadline reminder" and "Deadline due today" in Notifications (parity A77, RULEBOOK §13), from the app's scope. */
    @Provides @Singleton
    fun provideDeadlineReminderRows(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        reads: UserDeleteReads,
        connectivity: Connectivity,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
    ): DeadlineReminderRows = DeadlineReminderRows(
        engine, writer, connectivity.isOnline, CoroutineScope(SupervisorJob() + Dispatchers.Default),
        DeadlineReminderPeople(
            rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
            operatives = { session -> replayContext.current(session.organizationId, session.uid)?.let { it.operatives() ?: it.operatives() } },
            reads = reads,
        ),
        signedIn = { auth.currentUid }, log = { Log.w("DeadlineReminders", it) },
    )

    /** The page's side of [provideDeadlineReminderRows]: one for both, so the page and a save never write over each other. */
    @Provides
    fun provideDeadlineReminderWriting(rows: DeadlineReminderRows): DeadlineReminderWriting = rows

    /**
     * What the sync list and sign-out do with the queue; passes run on the app's scope, never a screen's. A sign-out also
     * deletes that person's site audit drafts (RULEBOOK §29).
     */
    @Provides @Singleton
    fun provideOfflineSyncControl(
        store: OutboxStore,
        replayer: OutboxReplayer,
        connectivity: Connectivity,
        results: OfflineSyncResultStore,
        siteAudits: SiteAuditSender,
    ): OfflineSyncControl = OfflineSyncControl(
        store, replayer, connectivity.isOnline, CoroutineScope(SupervisorJob() + Dispatchers.Default),
        results = results,
        alsoClear = siteAudits::clearOnSignOut,
        others = siteAudits,
    )

    /** New site audits on jobs (parity A53): drafts under `files/site-audit-drafts`, sent on the app's scope. */
    @Provides @Singleton
    fun provideSiteAuditSender(
        @ApplicationContext context: Context,
        engine: RulebookEngine,
        @ForPages pages: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        uploader: StorageUploader,
        links: FileLinks,
        gate: OfflineGate,
        connectivity: Connectivity,
        auth: AuthRepository,
        sessions: SessionRepository,
    ): SiteAuditSender = SiteAuditSender(
        engine, writer, reader, uploader, links, gate, connectivity.isOnline,
        store = SiteAuditDraftStore({ File(context.filesDir, "site-audit-drafts") }),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        signedIn = { auth.currentUid },
        retryDelayMs = { pass -> engine.offlineRetryDelaySeconds(pass)?.let { (it * 1000).toLong() } },
        redraw = { file, spec, stamp -> withContext(Dispatchers.IO) { redrawSiteAuditPhoto(file, spec, stamp) } },
        // The photo as the audit's own list numbers it, "#2 Loose hinge".
        photoUnreadable = { number, title ->
            context.getString(R.string.site_audit_item_number, number, title.ifBlank { context.getString(R.string.site_audit_untitled_item) }) + ": " + context.getString(R.string.personal_audit_photo_failed)
        },
        companyAccess = { owner ->
            auth.user.first()?.takeIf { it.uid == owner.uid }?.let { CompanyAccessReader(reader, sessions::reopen).read(it, owner.organizationId) } ?: CompanyAccess.NotKnown
        },
        pages = pages,
    )

    /** Marks an inbox row read (parity A14); the write outlives the inbox page. */
    @Provides @Singleton
    fun provideNotificationReadWriter(engine: RulebookEngine, writer: FirestoreWriter, connectivity: Connectivity): NotificationReadWriter =
        NotificationReadWriter(engine, writer, connectivity.isOnline, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /** Home's Getting started "Hide" (parity A13): one partial update of the organisation document. */
    @Provides @Singleton
    fun provideOnboardingDismisser(engine: RulebookEngine, writer: FirestoreWriter): OnboardingDismisser =
        OnboardingDismisser(engine, writer)

    /** The signed-in person's own account writes (parity A18, A19, A38): profile, billing, notification switches, My list. */
    @Provides @Singleton
    fun provideOwnAccountWriter(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        store: OutboxStore,
        connectivity: Connectivity,
        lateRefusals: LateRefusals,
        @ApplicationContext context: Context,
    ): OwnAccountWriter = OwnAccountWriter(
        engine, writer, store, connectivity.isOnline,
        // The page may be closed by then: "Change not saved" over the app, under the change's name on the sync list.
        lateRefused = { session, change, why ->
            val about = ownChangeTitle(change)?.let { context.getString(it) }
            lateRefusals.refusedFor(session, if (why == null) LateReason.NoRules(about) else LateReason.Words(why, about))
        },
    )

    /**
     * Edits and deletes existing bookings (wave 3 slice 3B; parity A26, A29, A32, A33): rulebook permission, builders
     * and tombstones; online through the writer, offline through the queue.
     */
    @Provides @Singleton
    fun provideBookingEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        store: OutboxStore,
        connectivity: Connectivity,
        cancelled: BookingCancelledNotifier,
        reopened: OvertimeReopenNotifier,
        context: ReplaySessionContext,
        lateBookings: LateBookingRefusals,
    ): BookingEditor = BookingEditor(
        engine, writer, store, connectivity.isOnline, cancelled = cancelled, reopened = reopened, signedInUid = { Firebase.auth.currentUser?.uid },
        loadedJobs = { session -> context.current(session.organizationId, session.uid)?.bookingAccess() },
        lateRefusal = lateBookings::refused,
    )

    /**
     * The material catalogue editor (wave 4 slice 3; parity A50): New item, Edit item and Remove, admins only
     * (`canManageMaterialCatalogue`), online only, through the rulebook's builders and the writer.
     */
    @Provides @Singleton
    fun provideMaterialCatalogueEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        connectivity: Connectivity,
    ): MaterialCatalogueEditor = MaterialCatalogueEditor(engine, writer, reader, connectivity.isOnline)

    /**
     * A job's material lines (parity A48): Add material, Edit material and Delete, online only, through
     * `materialQuantityError`, `materialContentError`, `materialLineFields`, `materialLineWriteFields` and the writer.
     * "Material added" goes to the job's managers once a new line is saved ([MaterialNotifier]).
     */
    @Provides @Singleton
    fun provideMaterialLineEditor(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        connectivity: Connectivity,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
    ): MaterialLineEditor = MaterialLineEditor(
        engine, writer, reader, connectivity.isOnline,
        MaterialNotifier(
            engine = engine,
            context = replayContext,
            rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
            rows = notices,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            log = { Log.w("MaterialNotices", it) },
        ),
    )

    /**
     * Signing a toolbox talk or RAMS (parity A54): `healthSafetySignatureWriteFields` through the writer, allowed offline
     * by `offlineAvailability('health_safety.sign_toolbox_talk')`; the issue statuses are saved from the app's scope once
     * the server has the signature.
     */
    @Provides @Singleton
    fun provideToolboxSigner(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        connectivity: Connectivity,
        @ApplicationContext context: Context,
    ): ToolboxSigner = ToolboxSigner(
        engine, writer, connectivity.isOnline, CoroutineScope(SupervisorJob() + Dispatchers.Default), SharedPreferencesKeptSignatures(context),
    )

    /**
     * Issuing a toolbox talk and sending it to more people (parity A54, RULEBOOK §39): `toolboxTalkIssueWrite` /
     * `toolboxTalkAddRecipientsWrite` in one transaction, online only, then the rulebook's notices ([BookingLeaveNotices])
     * from the app's scope so a closing page never cuts them.
     */
    @Provides @Singleton
    fun provideToolboxIssuer(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        connectivity: Connectivity,
        notices: BookingLeaveNotices,
    ): ToolboxIssuer = ToolboxIssuer(engine, writer, connectivity.isOnline, notices, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /**
     * "Remind pending" on an issued talk (parity A54, RULEBOOK §39): `toolboxTalkReminder` in one transaction, online
     * only, then its notices ([BookingLeaveNotices]) from the app's scope.
     */
    @Provides @Singleton
    fun provideToolboxReminderSender(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        connectivity: Connectivity,
        notices: BookingLeaveNotices,
    ): ToolboxReminderSender = ToolboxReminderSender(engine, writer, connectivity.isOnline, notices, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /**
     * A new RAMS, H&S document or company toolbox talk on a job (parity A54; iOS `uploadHealthSafetyFile` and
     * `saveHealthSafetyData`): online only, through `healthSafetyFileStoragePath` and `healthSafetyDocumentWriteFields`.
     */
    @Provides @Singleton
    fun provideHealthSafetyUploads(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        uploader: StorageUploader,
        links: FileLinks,
        gate: OfflineGate,
        connectivity: Connectivity,
    ): HealthSafetyUploads = HealthSafetyUploads(engine, writer, reader, uploader, links, gate, connectivity.isOnline)

    /** One person taken off a scheduled toolbox talk (known issue #580; iOS `removeRecipient`). */
    @Provides @Singleton
    fun provideToolboxRecipientRemover(engine: RulebookEngine, writer: FirestoreWriter): ToolboxRecipientRemover = ToolboxRecipientRemover(engine, writer)

    /**
     * The wholesaler editor (parity A51): Add, Edit and Delete Wholesaler, online only, through `canManageWholesalers`,
     * `wholesalerFields`, `wholesalerWriteFields` and the writer.
     */
    @Provides @Singleton
    fun provideWholesalerEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        connectivity: Connectivity,
    ): WholesalerEditor = WholesalerEditor(engine, writer, reader, connectivity.isOnline)

    /**
     * A manager's leave decisions (parity A62, A63): Approve, Decline, Approve Cancellation and Keep Booking through the
     * rulebook (`leaveDecisionActions`, `holidayDecisionWriteFields`, `holidayCancellationRefusalWriteFields`), online
     * only; the requester told with `holidayDecisionNotice` through [BookingLeaveNotices].
     */
    @Provides @Singleton
    fun provideLeaveDecider(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        connectivity: Connectivity,
        notices: BookingLeaveNotices,
    ): LeaveDecider = LeaveDecider(engine, writer, connectivity.isOnline, signedInUid = { Firebase.auth.currentUser?.uid }, notices)

    /**
     * Booking or changing a Team person's leave from their calendar (parity A63; iOS `bookSelectedDay`,
     * `saveBookingChange`): `canBookLeaveFor`, `holidayRequestCreateDocument` (approved) and
     * `holidaySlotChangeWriteFields`, online only as `offlineAvailability('annual_leave.book_for_other')` says; removing
     * approved leave (`canDecideLeave`, `annual_leave.remove_for_other`) and the person's notices
     * (`holidayBookedForYouNotice`, `holidayCancelledByManagerNotice`, 1.137.0 P410, P411).
     */
    @Provides @Singleton
    fun providePersonLeaveBooker(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        connectivity: Connectivity,
        lateBookings: LateBookingRefusals,
        notices: BookingLeaveNotices,
    ): PersonLeaveBooker = PersonLeaveBooker(engine, writer, connectivity.isOnline, lateRefused = lateBookings::refused, notices = notices)

    /**
     * Edit user's and Change user type's writes (parity A56, A60): the rulebook's builders (`userProfileWriteFields`,
     * `accountTypeChangeWrites`, `userActiveWrites`, `memberLineManagerWriteFields`, `jobManagerRemovalWrites`,
     * `sensitiveProfileWriteFields`) through the writer, online only, as iOS. The admins are told when a person came off
     * their jobs ([ManagerRemovedNotices]), after Delete user too ([provideUserDeleter]).
     */
    @Provides @Singleton
    fun provideUserEditor(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        listener: PlannedListener,
        connectivity: Connectivity,
        rowCopier: LinkedRowCopier,
        reader: DocumentReader,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
        reads: UserDeleteReads,
    ): UserEditor = UserEditor(
        engine, writer, listener, connectivity.isOnline, rowCopier = rowCopier,
        removed = ManagerRemovedNotices(
            engine,
            rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
            notices = notices,
        ),
        reads = reads,
    )

    /**
     * Delete user (parity A55, A56): `userDeleteRefusal`, `lineManagerChangeBlock`, the server reads iOS
     * `UserStore.deleteUser` makes, `formerPersonRecordNeeded` / `formerPersonRecordFields`, then `userDeleteWrites` step
     * by step, and the person's jobs through [UserEditor] (`jobManagerRemovalWrites`), then the admins' "Operative deleted"
     * (`operativeDeletedNotice`) from the app's scope. Online only.
     */
    @Provides @Singleton
    fun provideUserDeleter(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        editor: UserEditor,
        connectivity: Connectivity,
        reads: UserDeleteReads,
        reader: DocumentReader,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
        deleteNotices: UserDeleteNotices,
    ): UserDeleter = UserDeleter(
        engine, writer, reads, editor, connectivity.isOnline,
        deletedNotices = OperativeDeletedNotifier(
            engine,
            rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
            notices = notices,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        ),
        afterwards = afterwardsScope { logAfterwards("The late answer to a delete was not told", it) },
        lateWords = deleteNotices::late,
        signedIn = { auth.currentUid == it.uid },
    )

    /** "Resend sign-up email" (parity A55, A56): `pickOpenInvitation` (or a new one, `resendInvitationPlan`), then Add user's set-up email for that invitation. Online only. */
    @Provides @Singleton
    fun provideSignUpEmailResender(
        engine: RulebookEngine, reads: UserDeleteReads, adder: UserAdder, connectivity: Connectivity, newRecords: NewRecordSaver,
    ): SignUpEmailResender = SignUpEmailResender(engine, reads, adder::resendSetupEmail, connectivity.isOnline, newRecords)

    /** Change Super Admin (parity A56): `canChangeSuperAdmin`, `superAdminSuccessors`, `superAdminTransferWrites`. Online only. */
    @Provides @Singleton
    fun provideSuperAdminTransfer(engine: RulebookEngine, writer: FirestoreWriter, reads: UserDeleteReads, connectivity: Connectivity): SuperAdminTransfer =
        SuperAdminTransfer(engine, writer, reads, connectivity.isOnline)

    /** One-off reads from the server, never the phone's copy: a person's delete, a link of old records, the Weekly report and the Payrun Snapshot. */
    @Provides @Singleton
    fun provideServerReads(engine: RulebookEngine): UserDeleteReads = FirestoreUserDeleteReads(engine, Firebase.firestore)

    /**
     * The Add user writes (parity A57): the invitation, the placeholder (`invitePlaceholderUserCreateFields`, 1.128.0
     * P229) and the email claim in one batch, the pay profile and tax ids, then the set-up email through the `sendEmail`
     * function iOS calls (`invite_setup`, rendered by the function from the stored invitation); a ghost from
     * `ghostCreateWrites`; "Operative added" to the admins through [BookingLeaveNotices] (`operativeCreatedNotices`, P231).
     * Online only.
     */
    @Provides @Singleton
    fun provideUserAdder(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        listener: PlannedListener,
        connectivity: Connectivity,
        notices: BookingLeaveNotices,
        reads: UserDeleteReads,
        records: NewRecordSaver,
        lateRefusals: LateRefusals,
        lateInvitations: LateInvitations,
        @ApplicationContext context: Context,
    ): UserAdder = UserAdder(
        engine, writer, listener, connectivity.isOnline,
        FirebaseInviteEmailSender(
            Firebase.auth,
            projectId = { runCatching { com.google.firebase.FirebaseApp.getInstance().options.projectId }.getOrNull() },
            // iOS `AppEmailClient`: the App Check token when one comes, else no header.
            appCheck = phoneAppCheck(engine) { Firebase.appCheck.getAppCheckToken(false).continueWith { it.result.token } }::header,
        ),
        reads = reads,
        records = records,
        newId = { java.util.UUID.randomUUID().toString() },
        notices = notices,
        late = LateInviteWords(lateRefusals, lateInvitations, ResourceAccountActionWords(context.resources)),
        signedInUid = { Firebase.auth.currentUser?.uid },
        afterwards = afterwardsScope { logAfterwards("What follows an invitation answered late was not done", it) },
    )

    /**
     * Create project, Create small works and Edit job (parity A40, rulebook 1.128.0 P222–P224): `jobCreateDocument` /
     * `jobSaveFields` plus `writeMetadataFields(uid, 'android')` through the one writer, the admins told through
     * [BookingLeaveNotices] (`jobCreatedNotices`), online only as `OFFLINE_ACTIONS` says (P225).
     */
    @Provides @Singleton
    fun provideJobEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        gate: OfflineGate,
        connectivity: Connectivity,
        notices: BookingLeaveNotices,
        lateRefusals: LateRefusals,
    ): JobEditor = JobEditor(
        engine = engine,
        writer = writer,
        gate = gate,
        online = connectivity.isOnline,
        notices = notices,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        // The form has closed by then: "Change not saved" over the app.
        lateRefused = lateRefusals::refusedFor,
    )

    /**
     * New, Edit and Delete Client (parity A45, rulebook 1.158.0), online only, then "New Client Created" to the admins
     * ([ClientCreatedNotifier]) through the notice writer every other notice uses, from the app's scope.
     */
    @Provides @Singleton
    fun provideClientEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        gate: OfflineGate,
        reader: DocumentReader,
        connectivity: Connectivity,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
    ): ClientEditing = ClientEditor(
        engine, writer, gate, connectivity.isOnline,
        ClientCreatedNotifier(
            engine = engine,
            rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
            rows = notices,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            log = { Log.w("ClientNotices", it) },
        ),
    )

    /** Adding and removing job types (parity A45): one transaction on `settings/jobTypes`, online only. */
    @Provides @Singleton
    fun provideJobTypesEditor(@ForPages engine: RulebookEngine, writer: FirestoreWriter, gate: OfflineGate, connectivity: Connectivity): JobTypesEditing =
        JobTypesEditor(engine, writer, gate, connectivity.isOnline)

    /**
     * The task writes (parity A42): New task, Edit task, Start / Complete / Reopen, Save progress and Delete, through
     * the rulebook's `taskAccess`, `taskFields`, `taskEditFields` / `taskWriteFields` and the writer; online only (`offlineAvailability`).
     * "New Task Assigned" and "Task Completed" go out once the task is saved ([TaskNotifier]).
     */
    @Provides @Singleton
    fun provideTaskEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        connectivity: Connectivity,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
    ): TaskEditor = TaskEditor(
        engine, writer, connectivity.isOnline, CoroutineScope(SupervisorJob() + Dispatchers.Default), { auth.currentUid },
        TaskNotifier(
            engine = engine,
            context = replayContext,
            rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
            rows = notices,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            log = { Log.w("TaskNotices", it) },
        ),
    )

    /** The catalogue CSV download and the picked file's checks (parity A50), read on the phone only. */
    @Provides @Singleton
    fun provideMaterialCatalogueCsv(@ForPages engine: RulebookEngine): MaterialCatalogueCsv = MaterialCatalogueCsv(engine)

    /**
     * Saving a catalogue CSV, Update or "Replace entire catalogue" (parity A50): admins only, online only, the whole
     * catalogue read from the server first, then `materialCatalogueImportPlan` in batches. One run at a time for the whole
     * app, on the app's scope, so turning the phone or leaving the page never stops it half way.
     */
    @Provides @Singleton
    fun provideCatalogueUploadRunner(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        editor: MaterialCatalogueEditor,
    ): CatalogueUploadRunner = CatalogueUploadRunner(
        MaterialCatalogueUpload(engine, writer, editor, FirestoreCatalogueReads(Firebase.firestore)),
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    /**
     * Warnings' Approve for weekly report, Un-approve and the dismissal after a clash row's delete (wave 4 slice 2,
     * parity A34): the rulebook's documents in one batch each, online only, staff only.
     */
    @Provides @Singleton
    fun provideClashApprovals(engine: RulebookEngine, writer: FirestoreWriter, connectivity: Connectivity): ClashApprovals =
        ClashApprovals(engine, writer, connectivity.isOnline)

    /**
     * Warnings' Dismiss (parity A34, rulebook 1.149.0): `warningDismissWrites` in one batch, or
     * `qualificationDismissWriteFields`, online only, staff only; then the admins' `warningRemovedNotice` through
     * [BookingLeaveNotices], from the app's scope so a closing page never stops it.
     */
    @Provides @Singleton
    fun provideWarningDismissals(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        connectivity: Connectivity,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
    ): WarningDismissals = WarningDismissals(
        engine, writer, connectivity.isOnline,
        rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore)),
        notices = notices,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    /** Each person's Warnings sort on this phone (iOS `WarningsSortPreference`). */
    @Provides @Singleton
    fun provideWarningsSortStore(@ApplicationContext context: Context): WarningsSortStore = SharedPreferencesWarningsSortStore(context)

    /** An admin's chosen Home figures on this phone (iOS `UserDefaults` `homeOverviewMetrics.v1.{uid}`; never Firestore). */
    @Provides @Singleton
    fun provideHomeMetricsStore(@ApplicationContext context: Context): HomeMetricsStore = SharedPreferencesHomeMetricsStore(context)

    /** A person's Home quick-action order on this phone (iOS `UserDefaults` `homeQuickActionOrder.{uid}`; never Firestore). */
    @Provides @Singleton
    fun provideHomeQuickActionStore(@ApplicationContext context: Context): HomeQuickActionStore = SharedPreferencesHomeQuickActionStore(context)

    /** Light / Dark / System on this phone (iOS `UserDefaults` `appAppearanceMode`; RULEBOOK §15, device only). */
    @Provides @Singleton
    fun provideAppearancePreference(@ApplicationContext context: Context): AppearancePreference =
        AppearancePreference(SharedPreferencesAppearanceStore(context))

    /**
     * Feedback sounds and haptics (iOS `FeedbackCenter.shared`; guide v1.3): the Sounds and Haptics switches on this
     * phone only (RULEBOOK §15, device only). Installed as `Feedback.player` at start-up (`ProjectPlannerApp`).
     */
    @Provides @Singleton
    fun provideFeedbackCenter(@ApplicationContext context: Context): FeedbackCenter =
        FeedbackCenter(SharedPreferencesFeedbackSettings(context), SoundPoolFeedbackOutput(context), ViewHapticOutput())

    /** Each account's bottom bar order on this phone (iOS `LocalLayoutPreferences.saveTabOrder`; display only). */
    @Provides @Singleton
    fun provideTabOrderPreference(@ApplicationContext context: Context): TabOrderPreference =
        TabOrderPreference(SharedPreferencesTabOrderStore(context))

    /** The Tasks filters and sort on this phone, per organisation and screen (iOS `pp.tasks.{filters|sort}.{scope}.{org}`; RULEBOOK §34, device only). */
    @Provides @Singleton
    fun provideTaskFilterStore(@ApplicationContext context: Context): TaskFilterStore = SharedPreferencesTaskFilterStore(context)

    /**
     * The booked person's timesheets for the signed-timesheet warning after a booking delete (known issue #57; iOS
     * `SignedTimesheetPeople` + `FirebaseBackend.signedTimesheetCandidates`).
     */
    @Provides @Singleton
    fun provideSignedTimesheetSheets(@ForPages engine: RulebookEngine): SignedTimesheetSheets =
        SignedTimesheetSheets(engine, FirestorePersonTimesheetReads(Firebase.firestore))

    /** Whether a booking's person is PAYE that day, for Edit booking's note (P73; `bookingPersonIsPayeOnDay`). */
    @Provides
    @Singleton
    fun provideBookingPersonPay(@ForPages engine: RulebookEngine, reader: DocumentReader): BookingPersonPay = BookingPersonPay(engine, reader)

    /**
     * My Profile's copy of a saved mobile number onto the person's own Operatives row (parity A18, known issue #47;
     * iOS `UserStore.linkedRowCopy`).
     */
    @Provides @Singleton
    fun provideLinkedRowCopier(engine: RulebookEngine, writer: FirestoreWriter, reader: DocumentReader): LinkedRowCopier =
        LinkedRowCopier(engine, writer, FirestoreLinkedRowReads(engine, reader))

    /** Where a tapped push opens (parity A15). */
    @Provides @Singleton
    fun providePushTapResolver(engine: RulebookEngine, memberships: OrganizationMemberships): PushTapResolver =
        PushTapResolver(engine, memberships)

    /**
     * Records the signed-in person's `lastSeenAt` while the app is open (parity A79; started by `ProjectPlannerApp`): a
     * device-owned write (RULEBOOK §1) through [FirestoreWriter.deviceOwnedTransaction].
     */
    @Provides @Singleton
    fun provideLastSeenHeartbeat(writer: FirestoreWriter, engine: RulebookEngine): LastSeenHeartbeat =
        LastSeenHeartbeat({ uid, atMs -> writer.recordLastSeen(uid, atMs) }, timings = { engine.lastSeenTimings() })

    /**
     * Sends the queue whenever the phone is online with someone signed in (started by `ProjectPlannerApp`), and on the
     * retry timer while changes wait ([us.projectplanner.android.data.offline.OutboxRetryTimer], the rulebook's
     * `offlineRetryDelaySeconds`).
     */
    @Provides @Singleton
    fun provideOutboxSync(
        connectivity: Connectivity,
        auth: AuthRepository,
        engine: RulebookEngine,
        store: OutboxStore,
        replayer: OutboxReplayer,
        replayContext: ReplaySessionContext,
        notice: SignedOutNotice,
        siteAudits: SiteAuditSender,
    ): OutboxSync = OutboxSync(
        connectivity.isOnline,
        auth.user.map { it?.uid },
        engine.state.map { it is EngineState.Ready },
        store.changes,
        replayer,
        entries = store.entries,
        openOrganizationId = replayContext.openOrganization,
        others = siteAudits,
        onKept = { count -> notice.sayKept(engine.waitingChangesKeptText(count)) },
        // RULEBOOK §2 1.147.0 (P150): the waits are the rulebook's; no answer, no timer pass.
        retryDelayMillis = { pass -> engine.offlineRetryDelaySeconds(pass)?.let { (it * 1000).toLong() } },
    )

    /**
     * Delete my account (parity A22): the rulebook's `accountDeletionPath` and checks, Firebase reauthentication, and
     * the web account-deletion service iOS calls (`POST /api/account/delete`). Android writes nothing to Firestore.
     */
    @Provides @Singleton
    fun provideAccountDeleter(engine: RulebookEngine): AccountDeleter =
        AccountDeleter(
            engine,
            FirebaseAccountDeletionBackend(
                Firebase.auth,
                appCheck = phoneAppCheck(engine) { Firebase.appCheck.getAppCheckToken(false).continueWith { it.result.token } }::header,
            ),
        )

    /** A Super Admin chooses the next one on Delete my account (parity A22), then what the server has now is looked up. */
    @Provides @Singleton
    fun provideAccountHandingOver(engine: RulebookEngine, deleter: AccountDeleter, transfers: SuperAdminTransfer, reads: UserDeleteReads): AccountHandingOver =
        AccountDeletionHandover(engine, deleter, transfers, reads)

    /**
     * Sends Delete my account one press at a time, in a scope that lives as long as the app, so leaving the page cannot
     * cancel the request or the clean-up after the server deleted the login: the app's one sign-out ([OneSignOut]), waited for
     * (iOS `finishDeletedLogin`, whose `signOut` is `AppSignOut.perform`).
     */
    @Provides @Singleton
    fun provideAccountDeletionRunner(deleter: AccountDeleter, oneSignOut: OneSignOut): AccountDeletionRunner =
        AccountDeletionRunner(deleter, CoroutineScope(SupervisorJob() + Dispatchers.Default)) { oneSignOut.finish() }

    /** Whether a write control may be used offline: the rulebook's `offlineAvailability` (RULEBOOK §2). */
    @Provides @Singleton
    fun provideOfflineGate(@ForPages engine: RulebookEngine): OfflineGate = OfflineGate(engine)

    @Provides @Singleton
    fun providePlatformConfigRepository(): PlatformConfigRepository = PlatformConfigRepository(Firebase.firestore)

    /**
     * Runs rulebook read plans as live listeners (`OrganizationData`, built per session by the screens that need it).
     * Failed sources are attached again at once on new claims, on each return to the app (parity A79) and on Retry, pull to
     * refresh and Warnings' Refresh ([ReadRetries]).
     */
    @Provides @Singleton
    fun providePlannedListener(claims: AuthClaimsRefreshes, foregrounds: AppForegrounds, retries: ReadRetries): PlannedListener =
        FirestorePlannedListener(Firebase.firestore, reattachNow = listenerReattachTriggers(claims, foregrounds), retries = retries)

    /** The one way a page asks again: Retry, Try again and pull to refresh through `ConnectionRefresh`, and Warnings' Refresh. */
    @Provides @Singleton
    fun provideReadRetries(): ReadRetries = ReadRetries()

    /** Said each time the app comes back to the foreground (iOS `willEnterForegroundNotification`). */
    @Provides @Singleton
    fun provideAppForegrounds(): AppForegrounds = AppForegrounds()

    /** Said each time the ID token was refreshed for newer claims (iOS `.authClaimsDidRefresh`, RULEBOOK §16). */
    @Provides @Singleton
    fun provideAuthClaimsRefreshes(): AuthClaimsRefreshes = AuthClaimsRefreshes()

    /**
     * The signed-in person's auth-claims marker listener (iOS `watchAuthClaimsMarker`), started by the app for the
     * whole process ([us.projectplanner.android.ProjectPlannerApp]). Read only.
     */
    @Provides @Singleton
    fun provideAuthClaimsMarker(engine: RulebookEngine, listener: PlannedListener, claims: AuthClaimsRefreshes): AuthClaimsMarker =
        AuthClaimsMarker(engine, listener, FirebaseIdTokenSource(Firebase.auth), claims)

    /**
     * The data check's server counts (parity A25, RULEBOOK §27; owner Q51): `count()` of the listeners' own queries,
     * server only. Read only.
     */
    @Provides @Singleton
    fun provideDataParityServer(): DataParityServer = FirestoreDataParityServer(Firebase.firestore)

    /** The data check's log, on this phone only (iOS `UserDefaults`), never Firestore. */
    @Provides @Singleton
    fun provideDataParityLogStore(@ApplicationContext context: Context): DataParityLogStore = SharedPreferencesDataParityLogStore(context)

    /** Stored files' download links (read only), opened only after `safeExternalUrl` accepts them. */
    @Provides @Singleton
    fun provideFileLinks(): FileLinks = StorageFileLinks()

    /**
     * The in-app viewers' file fetcher (parity A24): links and Storage objects only as the rulebook allows them
     * (`safeExternalUrl`, `fileReportStoragePath`, `storedFileKind`), downloaded into `cache/viewer` (shared through the
     * viewer's FileProvider), deleted when the viewer closes. Read only.
     */
    @Provides @Singleton
    fun provideStoredFileFetcher(@ApplicationContext context: Context, @ForPages engine: RulebookEngine, links: FileLinks): StoredFileFetcher =
        StoredFileFetcher(engine, links, HttpDownloader(), { File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER) })

    /**
     * "Report a problem with this file" (parity A24, iOS `FirebaseBackend.submitFileReport`): the rulebook's link, builder
     * and collection; one create with the server's `createdAt` and no write metadata (web `firestore.rules` `fileReports`).
     */
    @Provides @Singleton
    fun provideFileReporter(@ForPages engine: RulebookEngine, records: NewRecordSaver, gate: OfflineGate, connectivity: Connectivity): FileReporter =
        FileReporter(engine, records, gate, connectivity.isOnline)

    /**
     * The shared Storage upload helper (wave 5 claim evidence; wave 6 reuses it): `uploadAllowed`, `detectUploadContentType`,
     * `photoPrepareRefusal`, a path from the caller's rulebook export, cancellable.
     */
    @Provides @Singleton
    fun provideStorageUploader(engine: RulebookEngine): StorageUploader = StorageUploader(engine, FirebaseObjectStore())

    /**
     * Files and photos put on a deadline or a task (parity A42, A43): the shared upload helper, then the file's download
     * link. A file nothing uses is taken back from the app's scope, only while the person who sent it is signed in.
     */
    @Provides @Singleton
    fun provideAttachmentUploader(engine: RulebookEngine, uploader: StorageUploader, links: FileLinks, auth: AuthRepository): AttachmentUploader =
        AttachmentUploader(engine, uploader, links, afterwardsScope { logAfterwards("An unused upload was not taken back", it) }, { auth.currentUid })

    /** PAYE price work and expenses (parity A69, iOS `FirebaseBackend+PayeClaims.swift`): online only, server times, no notices. */
    @Provides @Singleton
    fun providePayeClaimEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        records: NewRecordSaver,
        reader: DocumentReader,
        uploader: StorageUploader,
        gate: OfflineGate,
        connectivity: Connectivity,
        auth: AuthRepository,
    ): PayeClaimEditor = PayeClaimEditor(
        engine, writer, records, reader, uploader, gate, connectivity.isOnline,
        // App-wide, so a held claim's late refusal still deletes its uploads after the form is closed (known issue #128),
        // but only while the person who saved is still signed in. A clean-up that throws is logged, never a crash.
        afterwards = afterwardsScope { logAfterwards("A clean-up after a held save failed", it) },
        signedInUid = { auth.currentUid },
    )

    /**
     * A reviewer's ✓ / ✕ on a timesheet's price work and expenses (parity A67; iOS `OperativeTimesheetReviewView`):
     * `timesheetEntryReviewWriteFields` in one transaction, online only (`approvals.timesheet_signing`).
     */
    @Provides @Singleton
    fun provideTimesheetEntryReviewer(engine: RulebookEngine, writer: FirestoreWriter, gate: OfflineGate, connectivity: Connectivity, notSaved: TimesheetNotSaved): TimesheetEntryReviewer =
        TimesheetEntryReviewer(engine, writer, gate, connectivity.isOnline, notSaved = notSaved)

    /**
     * A reviewer's ⚙ (a new amount) on a timesheet's price work and expenses (parity A67): `timesheetReviewAmountEdit`
     * then `timesheetSavePlan` in one transaction, online only (`approvals.timesheet_signing`).
     */
    @Provides @Singleton
    fun provideTimesheetEntryAmountEditor(engine: RulebookEngine, writer: FirestoreWriter, gate: OfflineGate, connectivity: Connectivity, notSaved: TimesheetNotSaved): TimesheetEntryAmountEditor =
        TimesheetEntryAmountEditor(engine, writer, gate, connectivity.isOnline, notSaved = notSaved)

    /**
     * Signing your own timesheet (parity A65; iOS `MyTimesheetView.markTimesheetSigned`): the rulebook's signing steps and
     * `timesheetSavePlan` in one transaction, online only, then "Timesheet needs sign-off" to the line manager
     * ([TimesheetSubmittedNotifier]) through the notice writer every other notice uses, from the app's scope.
     */
    @Provides @Singleton
    fun provideOwnTimesheetSaver(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        gate: OfflineGate,
        connectivity: Connectivity,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
    ): OwnTimesheetSaver {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore))
        return OwnTimesheetSaver(engine, writer, gate, connectivity.isOnline, scope, TimesheetSubmittedNotifier(engine, rosters, notices, scope))
    }

    /**
     * The price work, expenses and late extras of your own timesheet (parity A65; iOS `MyTimesheetView.applyEntryChangeSaving`):
     * `timesheetOwnerEntriesNext` then `timesheetSavePlan` in one transaction, online only (`timesheets.save`), evidence through
     * the shared upload helper. A save under way finishes in the app's scope; a clean-up that throws is logged, never a crash.
     */
    @Provides @Singleton
    fun provideOwnTimesheetEntriesSaver(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        uploader: StorageUploader,
        gate: OfflineGate,
        connectivity: Connectivity,
        auth: AuthRepository,
        reader: DocumentReader,
        replayContext: ReplaySessionContext,
        notices: BookingLeaveNotices,
        notSaved: TimesheetNotSaved,
    ): OwnTimesheetEntriesSaver {
        val scope = afterwardsScope { logAfterwards("A clean-up after a timesheet entry save failed", it) }
        val rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore))
        return OwnTimesheetEntriesSaver(
            engine, writer, uploader, gate, connectivity.isOnline, scope = scope, signedInUid = { auth.currentUid }, notSaved = notSaved,
            declined = DeclinedEntryNotifier(engine, rosters, notices, scope),
        )
    }

    /** The "Note to manager" while it is typed (parity A65): kept on this phone until it is saved, gone with the account ([ProjectPlannerApp]). */
    @Provides @Singleton
    fun provideOwnTimesheetNotes(@ApplicationContext context: Context, saver: OwnTimesheetEntriesSaver): OwnTimesheetNotes =
        OwnTimesheetNotes(saver, SharedPreferencesNoteDrafts(context), CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /**
     * The person's own update to an exported timesheet (parity A65; iOS `MyTimesheetView.createRevisionAndOpen`):
     * `timesheetRevisionCreateFields` in one transaction, online only, finished in the app's scope.
     */
    @Provides @Singleton
    fun provideOwnTimesheetRevisions(engine: RulebookEngine, writer: FirestoreWriter, gate: OfflineGate, connectivity: Connectivity): OwnTimesheetRevisions =
        OwnTimesheetRevisions(engine, writer, gate, connectivity.isOnline, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /**
     * Create Personal Site Audit (wave 7 slice 1, A53; iOS `PersonalSiteAuditViews.swift`, `FirebaseBackend+PayeClaims.swift`):
     * the shared upload helper, one new document with server `createdAt`, no notices; without a signal it waits on this phone
     * with the job audits (`site_audit.submit`, 1.190.0 point 64).
     */
    @Provides @Singleton
    fun providePersonalSiteAuditEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        uploader: StorageUploader,
        gate: OfflineGate,
        connectivity: Connectivity,
        auth: AuthRepository,
        siteAudits: SiteAuditSender,
    ): PersonalSiteAuditEditor = PersonalSiteAuditEditor(
        engine, writer, uploader, gate, connectivity.isOnline,
        // App-wide, so a held audit's late refusal still deletes its photos after the form is closed (known issue #128),
        // but only while the person who saved is still signed in. A clean-up that throws is logged, never a crash.
        afterwards = afterwardsScope { logAfterwards("A clean-up after a held save failed", it) },
        signedInUid = { auth.currentUid },
        keep = siteAudits::keepPersonal,
    )

    /**
     * Insurance & accreditations writes (wave 6 slice 3, A47; iOS `FirebaseBackend+OrgCompliance.swift`): the shared
     * upload helper, one transaction per save, online only (`compliance.save`).
     */
    @Provides @Singleton
    fun provideComplianceEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        uploader: StorageUploader,
        gate: OfflineGate,
        connectivity: Connectivity,
    ): ComplianceEditor = ComplianceEditor(engine, writer, reader, uploader, gate, connectivity.isOnline)

    /**
     * Download zip of insurance & accreditations (iOS `orgComplianceZip`): parts in `cache/compliance-zip`, deleted at
     * once; the zip in `cache/viewer` (the viewers' FileProvider, swept after an hour). Online only (`compliance.zip`).
     */
    @Provides @Singleton
    fun provideComplianceZipper(@ApplicationContext context: Context, engine: RulebookEngine, links: FileLinks, gate: OfflineGate, connectivity: Connectivity): ComplianceZipper =
        ComplianceZipper(
            engine, links, HttpDownloader(), gate, connectivity.isOnline,
            workFolder = { File(context.cacheDir, "compliance-zip") }, shareFolder = { File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER) },
        )

    /** Share links of insurance & accreditations (iOS `OrgComplianceShareClient`), made by the website's server. Online only (`compliance.share`). */
    @Provides @Singleton
    fun provideComplianceSharer(engine: RulebookEngine, gate: OfflineGate, connectivity: Connectivity): ComplianceSharer =
        ComplianceSharer(engine, gate, connectivity.isOnline, WebComplianceShareWebsite.of(Firebase.auth))

    /** A sub contractor's Insurance and RAMS documents (parity A46, wave 6 slice 4a; iOS `FirebaseBackend+SubcontractorDocuments.swift`): online only. */
    @Provides @Singleton
    fun provideSubcontractorDocumentEditor(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        uploader: StorageUploader,
        gate: OfflineGate,
        connectivity: Connectivity,
    ): SubcontractorDocumentEditor = SubcontractorDocumentEditor(engine, writer, reader, uploader, gate, connectivity.isOnline)

    /** A person's qualifications, expiry dates and certificates, and the company's library (parity A59): online only. */
    @Provides @Singleton
    fun provideQualificationsEditor(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        uploader: StorageUploader,
        links: FileLinks,
        gate: OfflineGate,
        connectivity: Connectivity,
    ): QualificationsEditor = QualificationsEditor(
        engine, writer, reader, uploader, links, gate, connectivity.isOnline,
        afterwards = afterwardsScope { logAfterwards("A held qualifications save failed", it) },
    )

    /**
     * My Profile's photo Change (parity A18, RULEBOOK §12 P58; iOS `UserStore.updateUserProfilePhoto`): the shared upload
     * helper to `profilePhotoStoragePath`, its download link, then `profilePhotoWriteFields` on `users/{uid}`. Online only.
     */
    @Provides @Singleton
    fun provideProfilePhotoSaver(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        uploader: StorageUploader,
        links: FileLinks,
        gate: OfflineGate,
        connectivity: Connectivity,
    ): ProfilePhotoSaver = ProfilePhotoSaver(engine, writer, uploader, links, gate, connectivity.isOnline)

    /** The Organisation settings saves (wave 6 slice 1, A70–A76), online only through [OfflineGate]. */
    @Provides @Singleton
    fun provideOrgSettingsSaves(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        gate: OfflineGate,
        connectivity: Connectivity,
        uploader: StorageUploader,
        links: FileLinks,
        addresses: AddressSearch,
    ): OrgSettingsSaves =
        OrganisationSettingsEditor(engine, writer, gate, connectivity.isOnline, uploader = uploader, links = links, addresses = addresses)

    /** Public holidays from Nager.Date (no key), saved in the app's cache folder for offline use, as iOS does. */
    @Provides @Singleton
    fun provideNagerDateSource(@ForPages engine: RulebookEngine, @ApplicationContext context: Context): NagerDateSource = HttpNagerDateSource(engine, context.cacheDir)

    /** The maps' pictures from OpenStreetMap (no key), kept in the app's cache folder as its tile policy asks. */
    @Provides @Singleton
    fun provideMapTiles(@ApplicationContext context: Context): MapTileSource = OsmTileSource(context.cacheDir)

    /** The site map's postcode lookups on postcodes.io (no key; only the postcode is sent), as iOS and web. */
    @Provides @Singleton
    fun providePostcodeLookup(@ApplicationContext context: Context, @ForPages engine: RulebookEngine): PostcodeLookup = PostcodeLookup(engine, context.filesDir)

    /** Where a company's address is, for its map: the phone's own map service (no key), as the iPhone asks Apple's. */
    @Provides @Singleton
    fun provideAddressSearch(@ApplicationContext context: Context): AddressSearch = PhoneAddressSearch(context)
}
