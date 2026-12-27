package us.projectplanner.android.ui.reminders

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.data.reminders.LocalReminder
import us.projectplanner.android.data.reminders.ReminderKind
import us.projectplanner.android.ui.push.AppIconNumber
import us.projectplanner.android.ui.push.PushTapInbox

/** A reminder as the phone shows it (A77): its words, the moment it was due, and what a tap opens. */
@RunWith(AndroidJUnit4::class)
class ReminderNotificationTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val poster = AndroidReminderPoster(context, AppIconNumber {})

    /** An hour ago: Android 16 drops a notification whose `when` is more than two weeks old, so a fixed day fails once it is. */
    private val dueAt = System.currentTimeMillis() - 3_600_000
    private val due = LocalReminder(
        "deadline_due/D1", ReminderKind.DEADLINE, "Deadline due today", "Lancelot Place · Level 2: First fix", dueAt,
        mapOf("type" to "deadline_due", "relatedId" to "D1", "userId" to "u-pat", "organizationId" to "org1"),
    )
    private val cutOff = LocalReminder("material_order_cut_off", ReminderKind.MATERIAL_CUT_OFF, "Material order cut off", "Material order cut off", dueAt)

    @Before fun mayNotify() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        manager.cancelAll()
    }

    @After fun tidy() = manager.cancelAll()

    /** What the app posted: Android 16 puts a heading of its own (a group summary, which the app never posts) over two that alert. */
    private fun posted() = manager.activeNotifications.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }

    /** The notifications shown, by key; the phone lists one a moment after it is posted. */
    private fun shown(count: Int, ready: (List<Notification>) -> Boolean = { true }): Map<String?, Notification> {
        repeat(50) {
            val now = posted().map { it.notification }
            if (now.size < count || !ready(now)) Thread.sleep(100)
        }
        return posted().associate { it.tag to it.notification }
    }

    @Test fun eachShowsItsWordsAndTheMomentItWasDue() {
        poster.post(due)
        poster.post(cutOff)
        val shown = shown(2)
        assertEquals(setOf(due.key, cutOff.key), shown.keys)
        val deadline = shown.getValue(due.key)
        assertEquals("Deadline due today", deadline.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Lancelot Place · Level 2: First fix", deadline.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(dueAt, deadline.`when`)
        assertEquals("the channel pushes use, so one switch turns both off", context.getString(R.string.push_channel_id), deadline.channelId)
        assertNotNull(deadline.contentIntent)
    }

    @Test fun theSameOneAgainReplacesTheEarlierOne() {
        poster.post(cutOff)
        poster.post(cutOff.copy(fireAtMs = dueAt + 86_400_000))
        // The first is still listed for a moment after the second is posted.
        assertEquals(listOf(dueAt + 86_400_000), shown(1) { list -> list.any { it.`when` != dueAt } }.values.map { it.`when` })
    }

    /** The phone was off for a month: still true by the rulebook, so it shows; the phone would drop it with its own moment on it. */
    @Test fun oneMoreThanTwoWeeksLateIsShownWithoutItsMoment() {
        val late = due.copy(fireAtMs = System.currentTimeMillis() - 30 * 86_400_000L)
        poster.post(late)
        val shown = shown(1).getValue(late.key)
        assertEquals("Lancelot Place · Level 2: First fix", shown.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("no time is shown on it", false, shown.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
    }

    /** A deadline's tap is read as a push's; the other two only open the app, as on the iPhone. */
    @Test fun aTapCarriesWhatAPushWouldAndNothingElse() {
        val inbox = PushTapInbox()
        inbox.offer(reminderTap(context, cutOff).extras)
        assertNull(inbox.taps.value)
        inbox.offer(reminderTap(context, due).extras)
        assertEquals(due.tap, inbox.taps.value)
    }
}
