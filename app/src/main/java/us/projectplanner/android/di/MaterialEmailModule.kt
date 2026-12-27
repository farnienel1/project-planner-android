package us.projectplanner.android.di

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck
import com.google.firebase.auth.auth
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import us.projectplanner.android.R
import us.projectplanner.android.data.phoneAppCheck
import us.projectplanner.android.data.FirebaseMaterialEmailTransport
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.MaterialEmailSending
import us.projectplanner.android.data.MaterialRequestSender
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.materials.MaterialRequestType
import us.projectplanner.android.ui.materials.notRecorded

/**
 * The materials quote and order emails (parity A49): the `sendEmail` function's `material_request` template, as iOS
 * `MaterialRequestEmailClient`, then the line statuses and the send record through the one writer. Online only.
 */
@Module
@InstallIn(SingletonComponent::class)
object MaterialEmailModule {
    @Provides @Singleton
    fun provideMaterialEmailSending(engine: RulebookEngine, @ForPages pages: RulebookEngine, writer: FirestoreWriter, connectivity: Connectivity, lateRefusals: LateRefusals): MaterialEmailSending =
        MaterialRequestSender(
            engine = engine,
            writer = writer,
            transport = FirebaseMaterialEmailTransport(
                Firebase.auth,
                projectId = { runCatching { com.google.firebase.FirebaseApp.getInstance().options.projectId }.getOrNull() },
                // iOS `MaterialRequestEmailClient`: the App Check token when one comes, else no header.
                appCheck = phoneAppCheck(engine) { Firebase.appCheck.getAppCheckToken(false).continueWith { it.result.token } }::header,
            ),
            online = connectivity.isOnline,
            log = { Log.w("MaterialEmail", it) },
            // The page has said "Order placed" by then: it is said over the app under those words and the job's name.
            lateRefused = { session, input ->
                val type = if (input.requestType == MaterialRequestType.Quote.script) MaterialRequestType.Quote else MaterialRequestType.Order
                lateRefusals.refusedFor(session, notRecorded(type, input.siteName.trim().ifEmpty { input.jobNumber }))
            },
            pages = pages,
        )
}
