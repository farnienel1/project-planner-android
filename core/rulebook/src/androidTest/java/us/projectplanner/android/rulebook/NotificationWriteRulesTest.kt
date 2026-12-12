package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Mark as read, the bell count and the app-icon number (AccountRules.kt, RULEBOOK §13) answer from the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class NotificationWriteRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun anUnreadRowWritesIsReadOnly() = runTest {
        assertEquals(
            NotificationReadWrite.Write(JsonObject(mapOf("set" to JsonObject(mapOf("isRead" to JsonPrimitive(true)))))),
            engine.notificationReadWriteFields(wasRead = false),
        )
    }

    @Test fun anAlreadyReadRowWritesNothing() = runTest {
        assertEquals(NotificationReadWrite.AlreadyRead, engine.notificationReadWriteFields(wasRead = true))
    }

    @Test fun theBellCountsUnreadRowsOfThePerson() = runTest {
        fun row(user: String, read: Boolean) = JsonObject(mapOf(
            "userId" to JsonPrimitive(user),
            "type" to JsonPrimitive("holiday_request_approved"),
            "isRead" to JsonPrimitive(read),
            "createdAtMs" to JsonPrimitive(1_700_000_000_000L),
        ))
        val rows = listOf(row("u1", false), row("U1", false), row("u1", true), row("someone", false))
        assertEquals(2, engine.unreadNotificationBadgeCount(rows, listOf("u1"), 1_800_000_000_000L))
        assertEquals(0, engine.unreadNotificationBadgeCount(rows, emptyList(), 1_800_000_000_000L))
    }

    @Test fun theIconNumberDoesNotClearOnForeground() = runTest {
        // RULEBOOK 1.79.0 §13 (owner decision 24 Nov): the icon is the unread inbox count, always.
        assertEquals(false, engine.notificationIconBadgeClearsOnForeground())
    }

    @Test fun theIconNumberIsZeroWithNothingUnreadYet() = runTest {
        val read = JsonObject(mapOf(
            "userId" to JsonPrimitive("u1"),
            "type" to JsonPrimitive("booking_created"),
            "isRead" to JsonPrimitive(true),
            "createdAtMs" to JsonPrimitive(1_700_000_000_000L),
        ))
        assertEquals(0, engine.unreadNotificationBadgeCount(listOf(read), listOf("u1"), 1_800_000_000_000L))
        assertEquals(0, engine.unreadNotificationBadgeCount(emptyList(), listOf("u1"), 1_800_000_000_000L))
        // A reminder dated after now is not counted yet (`inboxNotificationVisibleToUser`).
        val later = JsonObject(mapOf(
            "userId" to JsonPrimitive("u1"),
            "type" to JsonPrimitive("deadline_reminder"),
            "isRead" to JsonPrimitive(false),
            "createdAtMs" to JsonPrimitive(1_900_000_000_000L),
        ))
        assertEquals(0, engine.unreadNotificationBadgeCount(listOf(later), listOf("u1"), 1_800_000_000_000L))
    }
}
