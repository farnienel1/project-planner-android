package us.projectplanner.android.ui.reminders

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.MainActivity
import us.projectplanner.android.ProjectPlannerApp
import us.projectplanner.android.R
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.reminders.LocalReminder
import us.projectplanner.android.data.reminders.LocalReminderSchedule
import us.projectplanner.android.data.reminders.ReminderAlarm
import us.projectplanner.android.data.reminders.ReminderPoster
import us.projectplanner.android.ui.push.AppIconNumber
import us.projectplanner.android.ui.push.PushChannel
import us.projectplanner.android.ui.push.withAppIconNumber
import javax.inject.Inject

/**
 * The next reminder's alarm (parity A77): one inexact alarm, which needs no permission. Android may ring it some minutes
 * late, never early; it also rings while the phone sleeps. iOS: `UNUserNotificationCenter.add` (`LocalNotificationService`).
 */
class AndroidReminderAlarm(private val context: Context) : ReminderAlarm {
    private val manager get() = context.getSystemService(AlarmManager::class.java)

    override fun set(atMs: Long) = manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, ring())

    override fun cancel() = manager.cancel(ring())

    private fun ring() = PendingIntent.getBroadcast(
        context, 0, Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/**
 * A reminder on the phone, on the channel pushes use, stamped with the moment it was due. Until when a late one may show is
 * the rulebook's (`endsAtMs`). Nothing shows while the person
 * has the app's notifications off. A tap opens the app, and for a deadline its page, routed as a push's tap is
 * (`PushTapInbox`, the rulebook's `notificationDestination`). iOS: `LocalNotificationService`'s notification contents.
 */
class AndroidReminderPoster(private val context: Context, private val iconNumber: AppIconNumber) : ReminderPoster {
    // The permission is checked just above `notify`; lint can't see the SDK guard on the check.
    @SuppressLint("MissingPermission")
    override fun post(reminder: LocalReminder) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            PushChannel.ensure(context)
            // Extras do not tell two of these apart, so each reminder has its own number.
            val tap = PendingIntent.getActivity(
                context, reminder.key.hashCode(), reminderTap(context, reminder), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, context.getString(R.string.push_channel_id))
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(reminder.title)
                .setContentText(reminder.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(reminder.body))
                // Android 16 drops one dated more than two weeks back, so one as late as that (the phone was off) carries no moment.
                .apply { if (System.currentTimeMillis() - reminder.fireAtMs < DATED_FOR_MS) setWhen(reminder.fireAtMs).setShowWhen(true) else setShowWhen(false) }
                .setContentIntent(tap)
                .setAutoCancel(true)
                .withAppIconNumber(iconNumber)
                .build()
            manager.notify(reminder.key, NOTIFICATION_ID, notification)
        } catch (e: RuntimeException) {
            // The phone refused it (the permission was taken back this moment): nothing to retry.
        }
    }

    private companion object {
        /** With the reminder's key as its tag, so each is its own notification and never "Not synced" (4186). */
        const val NOTIFICATION_ID = 4_187

        /** 13 days: a day inside Android's own limit. */
        const val DATED_FOR_MS = 13 * 24 * 3_600_000L
    }
}

/** What a tap on [reminder] opens: the app, with its [LocalReminder.tap] as a push's data arrives (`MainActivity`). */
internal fun reminderTap(context: Context, reminder: LocalReminder): Intent =
    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        .apply { reminder.tap.forEach { (name, value) -> putExtra(name, value) } }

/**
 * The alarm's receiver, also run after a restart of the phone and an update of the app, which both drop alarms: shows what is
 * due and sets the next alarm. Not exported: only this app and the system start it.
 */
@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var schedule: LocalReminderSchedule
    @Inject lateinit var auth: AuthRepository

    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        (context.applicationContext as ProjectPlannerApp).appScope.launch {
            try {
                wakeReminders(auth.user.map { it?.uid }, schedule::wake)
            } finally {
                done.finish()
            }
        }
    }
}

/**
 * [wake] for the account signed in. A moment after the app starts Firebase may not have read who that is, so no account yet
 * is waited for; none within [ACCOUNT_WAIT_MS] shows nothing and leaves the reminders for the next time (signing out has
 * already removed them: `clearWhenSignedOut`).
 */
internal suspend fun wakeReminders(uid: Flow<String?>, wake: suspend (String) -> Unit) {
    withTimeoutOrNull(ACCOUNT_WAIT_MS) { uid.filterNotNull().firstOrNull() }?.let { wake(it) }
}

private const val ACCOUNT_WAIT_MS = 5_000L
