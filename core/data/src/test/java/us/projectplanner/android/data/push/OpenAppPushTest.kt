package us.projectplanner.android.data.push

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.write.CannedEngine

/**
 * A push that arrives while the app is open (parity A15). The canned answers copy web lib/canonical
 * (notificationPreferences.ts) for the types used; the real rulebook answers them on the emulator (PushTokenRulesTest).
 */
class OpenAppPushTest {
    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "parseUserNotificationPreferences" to { a -> JsonObject(mapOf("bookedOntoJob" to JsonPrimitive(true)) + (a[0] as? JsonObject).orEmpty()) },
        "devicePushAllowed" to { a ->
            JsonPrimitive(a[1] == JsonPrimitive("booked_onto_job") && a[0].jsonObject["bookedOntoJob"] == JsonPrimitive(true))
        },
    )

    private var stored: DocumentRead = DocumentRead.Found(emptyMap(), fromCache = false)
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = if (path == "users/u1") stored else DocumentRead.Missing
        override suspend fun serverOnly(path: String): DocumentRead = serverThenCache(path)
    }

    private fun push(uid: String? = "u1", without: String? = null) = OpenAppPush(CannedEngine(rules.filterKeys { it != without }), reader) { uid }

    @Test fun aPushedTypeWithItsToggleOnIsShown() = runTest {
        assertEquals(true, push().shows("booked_onto_job"))
    }

    @Test fun aToggleTurnedOffShowsNothing() = runTest {
        stored = DocumentRead.Found(mapOf("notificationPreferences" to mapOf("bookedOntoJob" to false)), fromCache = true)
        assertEquals(false, push().shows("booked_onto_job"))
    }

    @Test fun aTypeThatIsNeverPushedOrIsMissingShowsNothing() = runTest {
        assertEquals(false, push().shows("deadline_due"))
        assertEquals(false, push().shows(null))
        assertEquals(false, push().shows(" "))
    }

    @Test fun nothingIsGuessed() = runTest {
        assertEquals("nobody signed in", false, push(uid = null).shows("booked_onto_job"))
        for (rule in rules.keys) assertEquals("no answer for $rule", false, push(without = rule).shows("booked_onto_job"))
        stored = DocumentRead.Failed(IllegalStateException("offline"))
        assertEquals("the toggles can't be read", false, push().shows("booked_onto_job"))
    }
}
