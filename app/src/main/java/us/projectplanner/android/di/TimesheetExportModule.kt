package us.projectplanner.android.di

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.appCheck
import com.google.firebase.auth.auth
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.phoneAppCheck
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.FileLinks
import us.projectplanner.android.data.FirebaseTimesheetExportEmailTransport
import us.projectplanner.android.data.OwnTimesheetDocuments
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.TimesheetExporter
import us.projectplanner.android.data.TimesheetPdfMaker
import us.projectplanner.android.data.UnfinishedExports
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.pay.OwnTimesheetPdf
import us.projectplanner.android.ui.pay.SharedPreferencesUnfinishedExports
import us.projectplanner.android.ui.pay.TimesheetExportFiles
import us.projectplanner.android.ui.pay.TimesheetPdf
import us.projectplanner.android.ui.pay.TimesheetPdfPage

/** Email and export, and Download PDF, on User timesheets (parity A66): one exporter for the app. */
@Module
@InstallIn(SingletonComponent::class)
object TimesheetExportModule {
    @Provides @Singleton
    fun provideUnfinishedExports(@ApplicationContext context: Context): UnfinishedExports = SharedPreferencesUnfinishedExports(context)

    @Provides @Singleton
    fun provideTimesheetExporter(
        @ApplicationContext context: Context,
        engine: RulebookEngine,
        writer: FirestoreWriter,
        gate: OfflineGate,
        connectivity: Connectivity,
        reader: DocumentReader,
        uploader: StorageUploader,
        links: FileLinks,
        unfinished: UnfinishedExports,
    ): TimesheetExporter = TimesheetExporter(
        engine = engine,
        writer = writer,
        gate = gate,
        online = connectivity.isOnline,
        reader = reader,
        uploader = uploader,
        links = links,
        email = FirebaseTimesheetExportEmailTransport(
            Firebase.auth,
            projectId = { runCatching { FirebaseApp.getInstance().options.projectId }.getOrNull() },
            // As the quote emails: the App Check token when one comes, else no header.
            appCheck = phoneAppCheck(engine) { Firebase.appCheck.getAppCheckToken(false).continueWith { it.result.token } }::header,
        ),
        pdf = TimesheetPdfMaker { document -> withContext(Dispatchers.Default) { TimesheetPdfPage.from(document)?.let(TimesheetPdf::bytes) } },
        folder = { TimesheetExportFiles.uploads(context.cacheDir) },
        unfinished = unfinished,
    )

    /** The person's own document after sign-off (parity A65, iOS "Generate Timesheet"): a PDF for the share sheet, nothing stored. */
    @Provides @Singleton
    fun provideOwnTimesheetDocuments(engine: RulebookEngine, reader: DocumentReader, fetcher: StoredFileFetcher): OwnTimesheetDocuments =
        OwnTimesheetDocuments(engine, reader, OwnTimesheetPdf(engine, fetcher))
}
