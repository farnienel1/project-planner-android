package us.projectplanner.android.ui.offline

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import us.projectplanner.android.MainActivity
import us.projectplanner.android.R
import us.projectplanner.android.data.offline.SyncResultNotifier
import us.projectplanner.android.ui.push.AppIconNumber
import us.projectplanner.android.ui.push.PushChannel
import us.projectplanner.android.ui.push.withAppIconNumber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A request to open "Not synced" (RULEBOOK §2 1.86.0), from a tap on its local notification or the sync list (iOS
 * `OfflineSyncResultNotification.pendingOpen` and `.openOfflineSyncResults`). Kept until the signed-in app opens it.
 */
@Singleton
class NotSyncedOpener @Inject constructor() {
    private val pending = MutableStateFlow(false)
    val requested: StateFlow<Boolean> = pending.asStateFlow()

    fun request() {
        pending.value = true
    }

    fun opened() {
        pending.value = false
    }

    /**
     * A launch [intent] from the "Not synced" notification: it asks to open the page and is not a push tap. One whose extras
     * can't be read (see [us.projectplanner.android.ui.push.PushTapInbox.offer]) is not from it.
     */
    fun offer(intent: Intent?): Boolean {
        if (runCatching { intent?.getBooleanExtra(EXTRA_OPEN_NOT_SYNCED, false) }.getOrNull() != true) return false
        request()
        return true
    }

    companion object {
        const val EXTRA_OPEN_NOT_SYNCED = "us.projectplanner.android.openNotSynced"
    }
}

/**
 * The one local notification after a sync pass that recorded refused changes (iOS `OfflineSyncResultNotification`
 * through `UNUserNotificationCenter`). Title and body are the rulebook's (`offlineSyncResultNotificationText`). A tap
 * opens "Not synced". Returns false when notifications are off or posting failed: the banner shows instead. It carries
 * the app-icon number (`unreadNotificationBadgeCount`, [AppIconNumber]; none without an answer).
 */
class AndroidSyncResultNotifier(
    private val context: Context,
    private val iconNumber: AppIconNumber,
) : SyncResultNotifier {
    // The permission is checked just above `notify`; lint can't see the SDK guard on the check.
    @SuppressLint("MissingPermission")
    override fun notify(title: String, body: String): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return try {
            PushChannel.ensure(context)
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(NotSyncedOpener.EXTRA_OPEN_NOT_SYNCED, true)
            val tap = PendingIntent.getActivity(
                context, NOTIFICATION_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, context.getString(R.string.push_channel_id))
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .withAppIconNumber(iconNumber)
                .build()
            manager.notify(NOTIFICATION_ID, notification)
            true
        } catch (e: SecurityException) {
            false
        } catch (e: RuntimeException) {
            false
        }
    }

    private companion object {
        /** One notification at a time: a newer pass replaces it, as iOS uses one identifier. */
        const val NOTIFICATION_ID = 4_186
    }
}
