package us.projectplanner.android.ui.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import us.projectplanner.android.MainActivity
import us.projectplanner.android.R
import javax.inject.Inject

/**
 * Shows a push that arrived while the app is open, as iOS does (`[.banner, .sound, .list]`): Firebase only shows pushes
 * itself while the app is in the background. Whether it is shown is [us.projectplanner.android.data.push.OpenAppPush]'s
 * answer. The words are the push's own; a tap carries the push's data to [MainActivity] as Firebase's own notification
 * does, so it is routed the same way ([PushTapInbox]).
 */
class OpenAppPushNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val iconNumber: AppIconNumber,
) {
    // The permission is checked just above `notify`; lint can't see the SDK guard on the check.
    @SuppressLint("MissingPermission")
    fun show(title: String?, body: String?, data: Map<String, String>) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        PushChannel.ensure(context)
        try {
            // One notification per notice (the payload's id), so the same push twice replaces itself.
            manager.notify(tag(data), NOTIFICATION_ID, notification(title, body, data))
        } catch (_: SecurityException) {
            // The permission was taken away meanwhile: the notice is in the inbox.
        }
    }

    internal fun notification(title: String?, body: String?, data: Map<String, String>): Notification {
        val tap = PendingIntent.getActivity(
            context, tag(data).hashCode(), tapIntent(context, data), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, context.getString(R.string.push_channel_id))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .withAppIconNumber(iconNumber)
            .build()
    }

    private fun tag(data: Map<String, String>): String = "push:" + data.entries.sortedBy { it.key }.joinToString("|") { "${it.key}=${it.value}" }

    companion object {
        private const val NOTIFICATION_ID = 4_187

        /** The push's data as text extras, as Firebase's own notification opens the app. */
        internal fun tapIntent(context: Context, data: Map<String, String>): Intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .apply { data.forEach { (key, value) -> putExtra(key, value) } }
    }
}
