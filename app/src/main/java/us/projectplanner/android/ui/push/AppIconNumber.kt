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
 * - the unread count is `unreadNotificationBadgeCount` for the open session (`AccountData.unreadCount`, the same
 *   answer as the Home bell; iOS `NotificationService.setUnreadCount(from:)`). It is held only while that session's
 *   inbox is followed: it goes when the session ends (a switch of organisation, a gate, sign-out, or the screen going
 *   away), as iOS `resetInbox()` sets `unreadCount = 0` when a switch starts. Sessions are told apart by [sessionKey]
 *   (account and organisation, so both a change of account and a change of company are a new session), and each start
 *   gets its own token: a late answer, or a late end, from an earlier start (another company, or the same session
 *   before the Activity was recreated by a rotation, dark mode or font change) never touches the current one;
 * - `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND` (iOS `clearAppIconBadgeIfNeeded`): false today. If it ever says true,
 *   a notification posted while the app is open carries no number (iOS sets the badge to 0 while active). Notifications
 *   already posted are left alone: iOS only zeroes its badge and never removes "Not synced" or any other notification.
 *
 * With no answer for either, a notification is posted without a number (never a guessed one). Every notification the
 * app posts itself uses [withAppIconNumber]: today "Not synced"; wave 4 slice 10's local reminders when they land.
 * Every caller of [sessionStarted], [sessionEnded], [unreadChanged], [clearsOnForegroundRead], [foregroundChanged] and
 * [signedOut] is on the main thread; [numberForPost] is also read from sync passes, so the fields are volatile.
 */
class AppIconNumber(private val posted: PostedNotifications) {
    /** The start whose count is held; null while no session's inbox is followed. */
    @Volatile private var current: Start? = null

    /** Counts starts, so two starts of the same [sessionKey] are told apart. Main thread only. */
    private var starts = 0L

    /** `unreadNotificationBadgeCount` for [current]; null until it answers (iOS `hasLoadedNotificationsThisSession`). */
    @Volatile private var unread: Int? = null

    /** `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND`; null until read, or when the rulebook gave no answer. */
    @Volatile private var clearsOnForeground: Boolean? = null

    @Volatile private var inForeground = false

    /**
     * A session's inbox is followed from now (sign-in, a switch of organisation, the signed-in screen coming back). Any
     * previous count is dropped until this session's inbox answers. Returns this start's token, for [unreadChanged] and
     * [sessionEnded].
     */
    fun sessionStarted(key: String): Start {
        val start = Start(key, ++starts)
        current = start
        unread = null
        return start
    }

    /**
     * [key]'s inbox is no longer followed (iOS `resetInbox()`): its count goes, so a notification posted during a switch,
     * behind a gate or with the screen gone has no number rather than the previous company's. Ignored if another start
     * (even of the same session, after the Activity was recreated) has already happened.
     */
    fun sessionEnded(start: Start) {
        if (current != start) return
        current = null
        unread = null
    }

    /** The rulebook's count for [start]. Ignored unless [start] is the current start. */
    fun unreadChanged(start: Start, count: Int?) {
        if (current != start) return
        unread = count
    }

    /** The rulebook's `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND` (null: no answer). */
    fun clearsOnForegroundRead(clears: Boolean?) {
        clearsOnForeground = clears
    }

    /** The app came to the front or left it. Nothing posted is removed (iOS only changes its badge number). */
    fun foregroundChanged(foreground: Boolean) {
        inForeground = foreground
    }

    /**
     * Signed out (any sign-out: iOS `.appDidSignOut` → `resetInbox(clearIconBadge: true)`, after Firebase Auth signed
     * out): nobody's count belongs on the icon any more, so the app's posted notifications go too.
     */
    fun signedOut() {
        current = null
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

    /** One start of following a session's inbox: its [key] and a number no other start has. */
    data class Start(val key: String, val number: Long)

    companion object {
        /** One session: the account and the organisation it is open in (a switch is a new session). */
        fun sessionKey(uid: String, organizationId: String): String = "$uid/$organizationId"
    }
}

/** Sets the app-icon number on a notification the app posts itself; leaves it unset when the rulebook has no answer. */
fun NotificationCompat.Builder.withAppIconNumber(number: AppIconNumber): NotificationCompat.Builder = apply {
    number.numberForPost()?.let(::setNumber)
}
