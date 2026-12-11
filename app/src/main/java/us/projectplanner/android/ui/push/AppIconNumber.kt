package us.projectplanner.android.ui.push

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** The notifications this app has posted itself (not the FCM SDK's background pushes, which it can't number). */
fun interface PostedNotifications {
    /** Takes every one of the app's posted notifications off the phone. */
    fun cancelAll()
}

/** [PostedNotifications] through `NotificationManagerCompat`. A failure leaves them as they are (nothing to retry). */
class AndroidPostedNotifications(private val context: Context) : PostedNotifications {
    override fun cancelAll() {
        try {
            NotificationManagerCompat.from(context).cancelAll()
        } catch (e: RuntimeException) {
            // Nothing to retry: the notifications stay until the person or the next sign-out clears them.
        }
    }
}

/**
 * The number on the app icon (wave 8 slice 6, RULEBOOK §13; iOS `NotificationService.setAppIconBadge`). Android has no
 * app-wide icon number: a launcher shows a dot, or a number, only from the app's posted notifications, so every
 * notification the app posts itself carries the number through [withAppIconNumber] (`NotificationCompat.setNumber`).
 * Known issue #81 says where this differs from iOS.
 *
 * Holds the rulebook's answers only, never a count of its own:
 * - the unread count is `unreadNotificationBadgeCount` for the signed-in session (`AccountData.unreadCount`, the same
 *   answer as the Home bell; iOS `NotificationService.setUnreadCount(from:)`);
 * - `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND` (iOS `clearAppIconBadgeIfNeeded`): false today. If it ever says true,
 *   a notification posted while the app is open carries no number (iOS sets 0 while active), and the app's posted
 *   notifications are cleared when it comes to the front.
 *
 * With no answer for either, a notification is posted without a number (never a guessed one). Every notification the
 * app posts itself uses [withAppIconNumber]: today "Not synced"; wave 4 slice 10's local reminders when they land.
 * Called from the main thread and from sync passes, so its fields are volatile.
 */
class AppIconNumber(private val posted: PostedNotifications) {
    /** The session whose count is held; null while signed out. */
    @Volatile private var sessionUid: String? = null

    /** `unreadNotificationBadgeCount` for [sessionUid]; null until it answers (iOS `hasLoadedNotificationsThisSession`). */
    @Volatile private var unread: Int? = null

    /** `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND`; null until read, or when the rulebook gave no answer. */
    @Volatile private var clearsOnForeground: Boolean? = null

    @Volatile private var inForeground = false

    /**
     * A session opened (sign-in, or a switch of organisation). The previous count is dropped until this session's
     * inbox answers, so another company's or account's count is never put on a notification.
     */
    fun sessionStarted(uid: String) {
        sessionUid = uid
        unread = null
    }

    /** The rulebook's count for [uid]'s session. Ignored when that session is no longer the open one. */
    fun unreadChanged(uid: String, count: Int?) {
        if (uid != sessionUid) return
        unread = count
    }

    /** The rulebook's `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND` (null: no answer). */
    fun clearsOnForegroundRead(clears: Boolean?) {
        clearsOnForeground = clears
        if (clears == true && inForeground) posted.cancelAll()
    }

    /** The app came to the front or left it. Only when the rulebook says the number clears, coming back clears it. */
    fun foregroundChanged(foreground: Boolean) {
        inForeground = foreground
        if (foreground && clearsOnForeground == true) posted.cancelAll()
    }

    /**
     * Signed out (any sign-out: iOS `.appDidSignOut` → `resetInbox(clearIconBadge: true)`, after Firebase Auth signed
     * out): nobody's count belongs on the icon any more, so the app's posted notifications go too.
     */
    fun signedOut() {
        sessionUid = null
        unread = null
        posted.cancelAll()
    }

    /** The number for a notification posted now; null: post it without one. */
    fun numberForPost(): Int? {
        val clears = clearsOnForeground ?: return null
        if (clears && inForeground) return null
        // A count of 0 would show no number on any launcher; it is left unset.
        return unread?.takeIf { it > 0 }
    }
}

/** Sets the app-icon number on a notification the app posts itself; leaves it unset when the rulebook has no answer. */
fun NotificationCompat.Builder.withAppIconNumber(number: AppIconNumber): NotificationCompat.Builder = apply {
    number.numberForPost()?.let(::setNumber)
}
