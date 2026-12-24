package us.projectplanner.android.ui.push

import android.app.Notification
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** A push shown while the app is open: the push's own words, and a tap that is routed as Firebase's own notification. */
@RunWith(AndroidJUnit4::class)
class OpenAppPushNotifierTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val data = mapOf("type" to "booked_onto_job", "organizationId" to "org1", "notificationId" to "n1")

    @Test fun itShowsThePushsWordsAndOpensTheApp() {
        val posted = OpenAppPushNotifier(context, AppIconNumber {}).notification("Booked onto a job", "You are on Acme Street", data)
        assertEquals("Booked onto a job", posted.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("You are on Acme Street", posted.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertNotNull(posted.contentIntent)
    }

    @Test fun aTapGivesThePushsDataToTheTapInbox() {
        val inbox = PushTapInbox()
        inbox.offer(OpenAppPushNotifier.tapIntent(context, data).extras)
        assertEquals(data, inbox.taps.value)
    }
}
