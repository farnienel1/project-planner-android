package us.projectplanner.android.ui.notifications

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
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
import us.projectplanner.android.data.push.PushTestResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.claimEvidencePhotoStampTextEach
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.TwoSides
import us.projectplanner.android.ui.push.notificationPromptAsked
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter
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

/**
 * The push rows (parity A15, iOS `PushRegistrationStatus`): [tokenSuffix] the last six characters of this phone's FCM
 * token ("…abc123"), null when it has none; [savedOnAccount] whether it is in `pushTokens` on the signed-in account,
 * read from the server (null: not told yet or can't tell); [saveError] the last save's error; [checking] while a check
 * runs; [lastSaved] when the token was last saved in this run of the app (null: not this session); [sending] while "Send test notification" runs (A19) and [testResult] what the last one came to (null: none
 * this visit).
 */
data class PushCheckUi(
    val tokenSuffix: String? = null,
    val savedOnAccount: Boolean? = null,
    val saveError: String? = null,
    val lastSaved: LastSavedText? = null,
    val checking: Boolean = false,
    val sending: Boolean = false,
    val testResult: PushTestResult? = null,
)

/**
 * What the card shows: the permission (null while it is read), what "Open notification settings" does, and the push
 * rows ([push]; null leaves them out, as before A15) with "Send test notification" and "Check again".
 */
data class NotificationsCheckUi(
    val permission: NotificationPermission?,
    val onOpenSettings: () -> Unit = {},
    val push: PushCheckUi? = null,
    val onCheckAgain: () -> Unit = {},
    val onSendTest: () -> Unit = {},
)

/** "Last saved": the rulebook's words for the moment, or that it could not word it. */
sealed interface LastSavedText {
    data class At(val text: String) : LastSavedText
    data object RulesUnavailable : LastSavedText
}

/**
 * [atMs] in the organisation's zone ("24 Dec 2026, 09:05"): `claimEvidencePhotoStampText`, the rulebook's one date and
 * time text, as the sync list words when a change was queued. iOS `NotificationsCheckCard.lastSavedText` formats it in
 * Swift with the phone's own zone. Null for a token not saved this session.
 */
internal suspend fun RulebookEngine.lastSavedText(atMs: Long?, timeZone: String): LastSavedText? {
    if (atMs == null) return null
    return claimEvidencePhotoStampTextEach(listOf(atMs), timeZone)?.single()?.let { LastSavedText.At(it) } ?: LastSavedText.RulesUnavailable
}

/** iOS `NotificationsCheckCard.savedText`, as a string resource and its argument. */
internal fun savedOnAccountText(push: PushCheckUi): Pair<Int, String?> = when (push.savedOnAccount) {
    true -> R.string.notifications_check_saved_yes to null
    false -> if (push.saveError != null) R.string.notifications_check_saved_no_error to push.saveError else R.string.notifications_check_saved_no to null
    null -> when {
        push.tokenSuffix == null -> R.string.notifications_check_no_token_yet to null
        // The server read failed (usually offline): never show a save error as if it were the answer.
        push.checking -> R.string.notifications_check_checking to null
        else -> R.string.notifications_check_cant_check_offline to null
    }
}

/**
 * The line under the buttons for [result] (iOS `sendTemporaryPushDiagnosticToCurrentUser`'s words), as a string
 * resource and its arguments. Null for no result.
 */
internal fun pushTestText(result: PushTestResult?): Pair<Int, List<String>>? = when (result) {
    null -> null
    PushTestResult.Sent -> R.string.notifications_check_test_sent to emptyList()
    is PushTestResult.PendingSync -> R.string.notifications_check_test_pending to listOf(result.label)
    // The rulebook's own words (`OFFLINE_ONLINE_ONLY_MESSAGE`).
    is PushTestResult.OnlineOnly -> R.string.notifications_check_test_failed to listOf(result.message)
    PushTestResult.NoOrganisation -> R.string.notifications_check_test_no_org to emptyList()
    PushTestResult.NotSignedIn -> R.string.notifications_check_test_not_signed_in to emptyList()
    is PushTestResult.AccountMismatch -> R.string.notifications_check_test_mismatch to listOf(result.authUid, result.profileId)
    PushTestResult.RulesUnavailable -> R.string.engine_failed to emptyList()
    is PushTestResult.Failed ->
        result.message?.takeIf { it.isNotBlank() }?.let { R.string.notifications_check_test_failed to listOf(it) }
            ?: (R.string.notifications_check_test_failed_plain to emptyList())
}

/**
 * iOS `NotificationsCheckCard` (parity A19, A15): "Permission" with Allowed / Not asked yet / Turned off in phone
 * settings (red, as iOS's `ok == false`), "Phone token" (Present …abc123 / Missing, red), "Saved to your account" (Yes /
 * No, red), "Last saved" ([lastSavedText]), "Send test notification" and "Check again" side by side with the test's result under them, "Open
 * notification settings" when the permission is off (iOS shows its button only for `.denied`), and iOS's footer under
 * the card. Not shown: "Apple registration" (Android has no separate step: Firebase gives the token itself). Without the push rows ([push]
 * null) one "later update" line stands in for them.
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
                color = if (check.permission == NotificationPermission.TurnedOff) PPInk.RedText else PPInk.Ink2,
                textAlign = TextAlign.End,
                modifier = Modifier.testTag("notificationsCheck.permission.value"),
            )
        }
        check.push?.let { push ->
            CardDivider()
            CheckRow(
                title = stringResource(R.string.notifications_check_phone_token),
                value = push.tokenSuffix?.let { stringResource(R.string.notifications_check_token_present, it) }
                    ?: stringResource(R.string.notifications_check_token_missing),
                bad = push.tokenSuffix == null,
                tag = "notificationsCheck.token",
            )
            CardDivider()
            val (saved, savedArg) = savedOnAccountText(push)
            CheckRow(
                title = stringResource(R.string.notifications_check_saved),
                value = if (savedArg != null) stringResource(saved, savedArg) else stringResource(saved),
                bad = push.savedOnAccount == false,
                tag = "notificationsCheck.saved",
            )
            CardDivider()
            CheckRow(
                title = stringResource(R.string.notifications_check_last_saved),
                value = when (val last = push.lastSaved) {
                    is LastSavedText.At -> last.text
                    LastSavedText.RulesUnavailable -> stringResource(R.string.engine_failed)
                    null -> stringResource(R.string.notifications_check_not_this_session)
                },
                bad = false,
                tag = "notificationsCheck.lastSaved",
            )
            CardDivider()
            // iOS: "Send test notification" on the left, "Check again" on the right.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = check.onSendTest,
                    enabled = !push.sending,
                    modifier = Modifier.weight(1f, fill = false).testTag("notificationsCheck.sendTest"),
                ) {
                    Text(
                        stringResource(if (push.sending) R.string.notifications_check_sending else R.string.notifications_check_send_test),
                        color = PPColor.Brand,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                TextButton(
                    onClick = check.onCheckAgain,
                    enabled = !push.checking,
                    modifier = Modifier.testTag("notificationsCheck.refresh"),
                ) {
                    Text(
                        stringResource(if (push.checking) R.string.notifications_check_checking else R.string.notifications_check_again),
                        color = PPColor.Brand,
                    )
                }
            }
            pushTestText(push.testResult)?.let { (res, args) ->
                Text(
                    stringResource(res, *args.toTypedArray()),
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.Ink2,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("notificationsCheck.result"),
                )
            }
        }
        if (check.push == null) {
            CardDivider()
            Text(
                stringResource(R.string.notifications_check_later),
                style = MaterialTheme.typography.bodySmall,
                color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("notificationsCheck.comingLater"),
            )
        }
        if (check.permission == NotificationPermission.TurnedOff) {
            TextButton(
                onClick = check.onOpenSettings,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp).testTag("notificationsCheck.openSettings"),
            ) {
                Text(stringResource(R.string.notifications_check_open_settings), color = PPColor.Brand)
            }
        }
    }
    if (check.push != null) SettingsFooter(stringResource(R.string.notifications_check_footer), tag = "notificationsCheck.footer")
}

/** One "title … value" row of the card (iOS `NotificationsCheckCard.row`): the value red when [bad]. */
@Composable
private fun CheckRow(title: String, value: String, bad: Boolean, tag: String) {
    TwoSides(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        title = { Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink) },
    ) {
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (bad) PPInk.RedText else PPInk.Ink2,
            textAlign = TextAlign.End,
            modifier = Modifier.testTag("$tag.value"),
        )
    }
}
