package us.projectplanner.android.ui.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

/** My notifications › Notifications check, the permission row (A19; iOS `NotificationsCheckCard.permissionText`). */
class NotificationPermissionTest {
    @Test fun android13AndLaterNeedTheRuntimePermission() {
        assertEquals(NotificationPermission.Allowed, notificationPermission(enabled = true, runtimePermission = true, granted = true, asked = true))
        assertEquals(NotificationPermission.NotAskedYet, notificationPermission(enabled = false, runtimePermission = true, granted = false, asked = false))
        assertEquals(NotificationPermission.TurnedOff, notificationPermission(enabled = false, runtimePermission = true, granted = false, asked = true))
        // Granted, then switched off for the app in Android's Settings.
        assertEquals(NotificationPermission.TurnedOff, notificationPermission(enabled = false, runtimePermission = true, granted = true, asked = true))
    }

    @Test fun aBlockedPushChannelIsOff() {
        assertEquals(NotificationPermission.TurnedOff, notificationPermission(enabled = true, runtimePermission = true, granted = true, asked = true, channelBlocked = true))
        assertEquals(NotificationPermission.TurnedOff, notificationPermission(enabled = true, runtimePermission = false, granted = true, asked = false, channelBlocked = true))
    }

    @Test fun olderAndroidOnlyHasTheAppSwitch() {
        assertEquals(NotificationPermission.Allowed, notificationPermission(enabled = true, runtimePermission = false, granted = true, asked = false))
        assertEquals(NotificationPermission.TurnedOff, notificationPermission(enabled = false, runtimePermission = false, granted = true, asked = false))
    }
}
