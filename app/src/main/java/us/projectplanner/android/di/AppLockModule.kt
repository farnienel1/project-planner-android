package us.projectplanner.android.di

import android.content.Context
import android.os.SystemClock
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import us.projectplanner.android.ui.applock.AndroidDeviceLock
import us.projectplanner.android.ui.applock.AppLockService
import us.projectplanner.android.ui.applock.SharedPreferencesAppLockStore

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
}
