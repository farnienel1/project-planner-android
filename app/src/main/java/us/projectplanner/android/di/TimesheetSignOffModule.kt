package us.projectplanner.android.di

import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.BookingCancelledNotifier
import us.projectplanner.android.data.BookingLeaveNotices
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.FirestoreOrganizationUsersQuery
import us.projectplanner.android.data.ManagerBookingEditor
import us.projectplanner.android.data.ManagerTimesheetSaver
import us.projectplanner.android.data.ReviewerChangesUndo
import us.projectplanner.android.data.SessionNoticeRosters
import us.projectplanner.android.data.TimesheetNotSaved
import us.projectplanner.android.data.TimesheetRevisionNotifier
import us.projectplanner.android.data.TimesheetRevisions
import us.projectplanner.android.data.TimesheetSignedNotifier
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * A line manager signing off somebody's timesheet and deciding its lines (parity A67): one transaction, online only, then
 * the notice to the person through the notice writer every other notice uses, from the app's scope.
 */
@Module
@InstallIn(SingletonComponent::class)
object TimesheetSignOffModule {
    /** What saves of a timesheet could not keep: one for every saver, so each page shows it and a later save settles it. */
    @Provides @Singleton
    fun provideTimesheetNotSaved(@ForPages engine: RulebookEngine): TimesheetNotSaved = TimesheetNotSaved(engine)

    @Provides @Singleton
    fun provideManagerTimesheetSaver(
        engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        gate: OfflineGate,
        connectivity: Connectivity,
        replayContext: ReplaySessionContext,
        auth: AuthRepository,
        notices: BookingLeaveNotices,
        notSaved: TimesheetNotSaved,
    ): ManagerTimesheetSaver {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore))
        return ManagerTimesheetSaver(engine, writer, gate, connectivity.isOnline, scope, TimesheetSignedNotifier(engine, rosters, notices, scope), notSaved = notSaved)
    }

    /** ✕ on a labour line under review: the booking and the sheet's record of it in one transaction, then "Booking cancelled". */
    @Provides @Singleton
    fun provideManagerBookingEditor(
        @ForPages engine: RulebookEngine, writer: FirestoreWriter, gate: OfflineGate, connectivity: Connectivity, replayContext: ReplaySessionContext, cancelled: BookingCancelledNotifier,
    ): ManagerBookingEditor = ManagerBookingEditor(
        engine, writer, gate, connectivity.isOnline, replayContext, CoroutineScope(SupervisorJob() + Dispatchers.Default), cancelled,
    )

    /** Cancel changes on a signed-off timesheet: each booking the reviewer changed goes back in a transaction of its own. */
    @Provides @Singleton
    fun provideReviewerChangesUndo(engine: RulebookEngine, writer: FirestoreWriter, gate: OfflineGate, connectivity: Connectivity): ReviewerChangesUndo =
        ReviewerChangesUndo(engine, writer, gate, connectivity.isOnline, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /** A revision of an exported timesheet: created as a draft, sent with its notice, or cancelled. */
    @Provides @Singleton
    fun provideTimesheetRevisions(
        engine: RulebookEngine, writer: FirestoreWriter, gate: OfflineGate, connectivity: Connectivity, replayContext: ReplaySessionContext, reader: DocumentReader,
        auth: AuthRepository, notices: BookingLeaveNotices, changes: ReviewerChangesUndo,
    ): TimesheetRevisions {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val rosters = SessionNoticeRosters(engine, replayContext, { auth.currentUid }, reader, FirestoreOrganizationUsersQuery(Firebase.firestore))
        return TimesheetRevisions(engine, writer, gate, connectivity.isOnline, scope, changes, TimesheetRevisionNotifier(engine, rosters, notices, scope))
    }
}
