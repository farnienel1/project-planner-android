package us.projectplanner.android.ui.notifications

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.push.notificationPromptAsked
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.theme.PPColor

/**
 * Whether this phone lets the app show notifications: the Android reading of iOS `UNAuthorizationStatus` in
 * `NotificationsCheckCard` (`.authorized` "Allowed", `.notDetermined` "Not asked yet", `.denied` "Turned off in iPhone
 * Settings"). Device state, not a business rule.
 */
enum class NotificationPermission { Allowed, NotAskedYet, TurnedOff }

/**
 * [enabled]: `NotificationManagerCompat.areNotificationsEnabled`. [runtimePermission]: Android 13 or later, where
 * `POST_NOTIFICATIONS` must be [granted]; [asked]: the app has shown its one prompt (`NotificationPermissionPrompt`).
 * [channelBlocked]: the push channel (`PushChannel`) is switched off in Android's Settings, so pushes don't show even
 * with the app allowed.
 *
 * Known gap: [asked] is saved when the prompt is launched, so a prompt dismissed without an answer (Android 13+ asks
 * again later) reads as "Turned off"; the card then offers the settings, which still lets the person allow them.
 */
internal fun notificationPermission(
    enabled: Boolean,
    runtimePermission: Boolean,
    granted: Boolean,
    asked: Boolean,
    channelBlocked: Boolean = false,
): NotificationPermission =
    when {
        runtimePermission && !granted -> if (asked) NotificationPermission.TurnedOff else NotificationPermission.NotAskedYet
        enabled && !channelBlocked -> NotificationPermission.Allowed
        else -> NotificationPermission.TurnedOff
    }

/** Reads [NotificationPermission] for this app now (on each return to the page, as iOS reads it on `.task`). */
internal fun readNotificationPermission(context: Context): NotificationPermission {
    val runtime = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val manager = NotificationManagerCompat.from(context)
    // A channel the app has not made yet is not blocked (it is made with high importance before the first post).
    val channel = manager.getNotificationChannelCompat(context.getString(R.string.push_channel_id))
    return notificationPermission(
        enabled = manager.areNotificationsEnabled(),
        channelBlocked = channel?.importance == NotificationManagerCompat.IMPORTANCE_NONE,
        runtimePermission = runtime,
        granted = !runtime || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        asked = notificationPromptAsked(context),
    )
}

/**
 * Opens this app's notification settings in Android's Settings (iOS `UIApplication.openNotificationSettingsURLString`),
 * or the app's info page where a phone has no notification settings screen.
 */
internal fun openNotificationSettings(context: Context) {
    val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    runCatching { context.startActivity(notifications) }.recoverCatching { context.startActivity(appInfo) }
}

/** What the card shows: the permission (null while it is read) and what "Open notification settings" does. */
data class NotificationsCheckUi(val permission: NotificationPermission?, val onOpenSettings: () -> Unit = {})

/**
 * iOS `NotificationsCheckCard`, the permission row only (parity A19): "Permission" with Allowed / Not asked yet / Turned
 * off in phone settings (red, as iOS's `ok == false`), and "Open notification settings" when it is off (iOS shows its
 * button only for `.denied`). iOS's Apple registration, Phone token, Saved to your account, Last saved, Send test
 * notification and Check again need the push token write (P41): one "later update" line stands in for them.
 */
@Composable
internal fun NotificationsCheckCard(check: NotificationsCheckUi) = Column {
    GroupTitle(stringResource(R.string.notifications_check_section))
    SettingsCard(tag = "notificationsCheck") {
        val value = when (check.permission) {
            NotificationPermission.Allowed -> R.string.notifications_check_allowed
            NotificationPermission.NotAskedYet -> R.string.notifications_check_not_asked
            NotificationPermission.TurnedOff -> R.string.notifications_check_turned_off
            null -> R.string.notifications_check_checking
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp).testTag("notificationsCheck.permission"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.notifications_check_permission), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            Spacer(Modifier.width(12.dp).weight(1f))
            Text(
                stringResource(value),
                style = MaterialTheme.typography.bodyMedium,
                color = if (check.permission == NotificationPermission.TurnedOff) PPInk.Red else PPInk.Ink3,
                textAlign = TextAlign.End,
                modifier = Modifier.testTag("notificationsCheck.permission.value"),
            )
        }
        CardDivider()
        Text(
            stringResource(R.string.notifications_check_later),
            style = MaterialTheme.typography.bodySmall,
            color = PPInk.Ink3,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("notificationsCheck.comingLater"),
        )
        if (check.permission == NotificationPermission.TurnedOff) {
            TextButton(
                onClick = check.onOpenSettings,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp).testTag("notificationsCheck.openSettings"),
            ) {
                Text(stringResource(R.string.notifications_check_open_settings), color = PPColor.BrandLight)
            }
        }
    }
}
