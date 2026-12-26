package us.projectplanner.android.di

import android.content.Context
import android.os.SystemClock
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.waitingChangesKeptText
import us.projectplanner.android.ui.applock.AndroidDeviceLock
import us.projectplanner.android.ui.applock.AppLockService
import us.projectplanner.android.ui.applock.SharedPreferencesAppLockStore
import us.projectplanner.android.ui.auth.SignedOutNotice
import us.projectplanner.android.ui.session.OneSignOut

/** The app lock (parity A6): one per app, as iOS `AppLockService.shared`. */
@Module
@InstallIn(SingletonComponent::class)
object AppLockModule {
    @Provides @Singleton
    fun provideDeviceLock(@ApplicationContext context: Context): AndroidDeviceLock = AndroidDeviceLock(context)

    /** The grace period is timed on the elapsed-time clock, never the wall clock or the phone's time zone. */
    @Provides @Singleton
    fun provideAppLockService(@ApplicationContext context: Context, device: AndroidDeviceLock): AppLockService =
        AppLockService(SharedPreferencesAppLockStore(context), device) { SystemClock.elapsedRealtime() }

    /**
     * The one sign-out (iOS `AppSignOut.perform`, and `signOutRemovingPushToken` for one the app makes by itself), whoever asked
     * for it: the phone's queue goes first, so nothing replays as the next account, then Firebase signs out, and the lock lets
     * go at once. It lives as long as the app, so the lock's page, the page under it and a turned phone all know that it is on
     * its way.
     */
    @Provides @Singleton
    fun provideOneSignOut(
        offlineSync: OfflineSyncControl,
        auth: AuthRepository,
        appLock: AppLockService,
        engine: RulebookEngine,
        notice: SignedOutNotice,
    ): OneSignOut =
        OneSignOut(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), onFailed = { logAfterwards("A sign-out failed", it) }) { chosen ->
            // One the app makes by itself keeps what they changed without a signal, and the sign-in page says so.
            val kept = offlineSync.clearOnSignOut(chosen)
            if (kept > 0) notice.sayKept(engine.waitingChangesKeptText(kept)?.text)
            auth.signOut()
            appLock.deactivate()
        }
}
