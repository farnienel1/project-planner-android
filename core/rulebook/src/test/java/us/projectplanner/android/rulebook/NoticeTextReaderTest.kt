package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [readNoticeText] (NoticeRules.kt): a well-formed `NoticeText` reads whole; anything malformed is no answer (null),
 * never a row to write. The well-formed answer is a `ruleCalls` answer of CrossPlatformContract.json (rulebook 1.123.0,
 * `bookingCreatedNotice` "three days in one save"); the malformed ones are each a single change of it.
 */
class NoticeTextReaderTest {
    private val ok =
        """{"id":"6365EC94-DFFB-410D-BFDA-A9D64A2CB8EB","title":"You've Been Booked","message":"Sam Lee booked you for C123 Station Rd on 14 Dec 2026, 15 Dec 2026, 16 Dec 2026.","dayKey":"2026-12-14","relatedId":"job-1"}"""

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun okWith(key: String, value: JsonElement?): JsonObject =
        JsonObject(obj(ok).toMutableMap().apply { if (value == null) remove(key) else put(key, value) })

    @Test fun aWellFormedAnswerReadsWhole() {
        assertEquals(
            NoticeText(
                "6365EC94-DFFB-410D-BFDA-A9D64A2CB8EB", "You've Been Booked",
                "Sam Lee booked you for C123 Station Rd on 14 Dec 2026, 15 Dec 2026, 16 Dec 2026.", "2026-12-14", "job-1",
            ),
            readNoticeText(obj(ok)),
        )
    }

    @Test fun aMissingOrNullDayKeyAndRelatedIdReadAsNone() {
        val row = readNoticeText(okWith("dayKey", JsonNull).let { JsonObject(it - "relatedId") })
        assertNull(row?.dayKey)
        assertNull(row?.relatedId)
        assertEquals("You've Been Booked", row?.title)
    }

    @Test fun aMalformedAnswerIsNoAnswer() {
        assertNull(readNoticeText(null))
        assertNull(readNoticeText(JsonPrimitive("row")))
        assertNull(readNoticeText(okWith("id", null)))
        assertNull(readNoticeText(okWith("id", JsonPrimitive(" "))))
        assertNull(readNoticeText(okWith("id", JsonPrimitive(7))))
        assertNull(readNoticeText(okWith("title", null)))
        assertNull(readNoticeText(okWith("message", JsonNull)))
        assertNull(readNoticeText(okWith("dayKey", JsonPrimitive(20261214))))
        assertNull(readNoticeText(okWith("relatedId", JsonObject(emptyMap()))))
    }
}
