package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The notice wrappers (NoticeRules.kt, RULEBOOK §13 "Booking and leave request notice words", 1.123.0 P55; §36
 * 1.124.0) answer from the real packed rulebook. Where CrossPlatformContract.json has `ruleCalls` for a function, each
 * entry goes through the typed wrapper and must give the contract's answer; the other cases are the answers node
 * printed from the same packed script. The owner decisions of 14 Dec are checked here: P55 (organisation days written
 * "11 Dec 2026", one row per person per save, "C123 Station Rd"), P53 (`bookedBy` the name, else the email) and P39
 * (marking a notification read is allowed offline).
 */
@RunWith(AndroidJUnit4::class)
class NoticeRulesTest {
    private val engine get() = TestEngine.engine

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.textOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun noticeOf(expected: JsonObject) = NoticeText(
        id = expected.getValue("id").jsonPrimitive.content,
        title = expected.getValue("title").jsonPrimitive.content,
        message = expected.getValue("message").jsonPrimitive.content,
        dayKey = expected.textOrNull("dayKey"),
        relatedId = expected.textOrNull("relatedId"),
    )

    // MARK: - The contract's ruleCalls, through the wrappers

    @Test fun notificationDocumentIdGivesTheContractsIds() = runTest {
        val calls = ruleCalls("notificationDocumentId")
        assertTrue("ruleCalls for notificationDocumentId", calls.isNotEmpty())
        for (c in calls) {
            assertEquals(c["name"].toString(), c.getValue("expected").jsonPrimitive.content, engine.notificationDocumentId(c.getValue("input").jsonPrimitive.content))
        }
    }

    @Test fun bookingCreatedNoticeGivesTheContractsRows() = runTest {
        val calls = ruleCalls("bookingCreatedNotice")
        assertTrue("ruleCalls for bookingCreatedNotice", calls.isNotEmpty())
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val answer = engine.bookingCreatedNotice(
                recipientUserId = input.getValue("recipientUserId").jsonPrimitive.content,
                bookedPersonId = input.getValue("bookedPersonId").jsonPrimitive.content,
                bookedBy = input.getValue("bookedBy").jsonPrimitive.content,
                job = input["job"] as? JsonObject,
                dayKeys = input.getValue("dayKeys").jsonArray.map { it.jsonPrimitive.content },
            )
            assertEquals(c["name"].toString(), Answered(noticeOf(c.getValue("expected").jsonObject)), answer)
        }
    }

    @Test fun holidayRequestNoticeGivesTheContractsRows() = runTest {
        val calls = ruleCalls("holidayRequestNotice")
        assertTrue("ruleCalls for holidayRequestNotice", calls.isNotEmpty())
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val answer = engine.holidayRequestNotice(
                approverUserId = input.getValue("approverUserId").jsonPrimitive.content,
                holidayId = input.getValue("holidayId").jsonPrimitive.content,
                requesterName = input.textOrNull("requesterName"),
                startDayKey = input.getValue("startDayKey").jsonPrimitive.content,
                endDayKey = input.textOrNull("endDayKey"),
                cancellation = (input["cancellation"] as? JsonPrimitive)?.booleanOrNull == true,
            )
            assertEquals(c["name"].toString(), Answered(noticeOf(c.getValue("expected").jsonObject)), answer)
        }
    }

    // MARK: - Owner decisions 14 Dec (P55, P53, P39)

    @Test fun p55OrganisationDaysInElevenDecStyleOneRowPerPersonAndTheJobNumberWithTheSite() = runTest {
        // Every day of one save in one row, repeats and order ignored, days as the organisation's day keys.
        val row = answered(engine.bookingCreatedNotice(
            "uid-ann", "op-ann", "Sam Lee",
            objOf("""{"id":"job-1","jobNumber":"C123","siteName":"Station Rd"}"""),
            listOf("2026-12-12", "2026-12-11", "2026-12-11"),
        )?.value)
        assertEquals("Sam Lee booked you for C123 Station Rd on 11 Dec 2026, 12 Dec 2026.", row.message)
        assertEquals("2026-12-11", row.dayKey)
        assertEquals("job-1", row.relatedId)
        assertEquals("C123 Station Rd", engine.bookingNoticeJobText("C123", "Station Rd"))
        assertEquals("Station Rd", engine.bookingNoticeJobText(null, "Station Rd"))
        assertEquals("a job", engine.bookingNoticeJobText(null, null))
        // The booked id is part of the key without case (iOS wrote its UUID upper case).
        assertEquals(
            engine.bookingCreatedNotice("uid-ann", "op-ann", "Sam Lee", null, listOf("2026-12-11"))?.value?.id,
            engine.bookingCreatedNotice("uid-ann", "OP-ANN", "Sam Lee", null, listOf("2026-12-11"))?.value?.id,
        )
    }

    @Test fun p53BookedByIsTheNameElseTheEmail() = runTest {
        assertEquals("Sam Lee", engine.bookingBookedByText(objOf("""{"firstName":"Sam","surname":"Lee","email":"sam@example.test"}""")))
        assertEquals("sam@example.test", engine.bookingBookedByText(objOf("""{"email":"sam@example.test"}""")))
        assertEquals("Unknown User", engine.bookingBookedByText(JsonObject(emptyMap())))
    }

    @Test fun p39MarkingANotificationReadIsAllowedOffline() = runTest {
        assertEquals(OfflineAvailability.ALLOWED_OFFLINE, engine.offlineAvailability("notifications.mark_read"))
    }

    // MARK: - Titles, type, empties

    @Test fun theTitlesAndTypeAreTheRulebooks() = runTest {
        assertEquals("You've Been Booked", engine.bookingCreatedNoticeTitle())
        assertEquals("Annual Leave Request", engine.holidayRequestNoticeTitle())
        assertEquals("Annual Leave Cancellation", engine.holidayCancellationNoticeTitle())
        assertEquals("holiday_request_submitted", engine.holidayRequestSubmittedType())
        // The booking notice's stored type is in the catalogue the rulebook keeps.
        assertEquals("booking_created", engine.bookingCreatedNoticeType())
        val row = engine.call("notificationCatalogRow", JsonArray(listOf(JsonPrimitive(engine.bookingCreatedNoticeType()!!)))).valueOrNull()
        assertEquals("bookingCreatedRecipients", (row as JsonObject).textOrNull("recipients"))
    }

    @Test fun noRecipientOrNoRecordGivesNoRow() = runTest {
        assertEquals(Answered<NoticeText>(null), engine.bookingCreatedNotice(" ", "op", "Sam Lee", null, listOf("2026-12-11")))
        assertEquals(Answered<NoticeText>(null), engine.holidayRequestNotice("uid-mgr", "", "Ann", "2026-12-11", null, false))
    }

    // MARK: - Recipients

    private val roster = objsOf(
        """[
          {"id":"uid-boss","email":"boss@x.test","firstName":"Sam","surname":"Lee","role":"admin","isActive":true,"passwordSet":true},
          {"id":"uid-ann","email":"ann@x.test","firstName":"Ann","surname":"Lee","role":"operative","isActive":true,"passwordSet":true,"assignedManagerUserIds":["uid-mgr"]},
          {"id":"uid-mgr","email":"mgr@x.test","firstName":"Mo","surname":"Green","role":"manager","isActive":true,"passwordSet":true}
        ]""",
    )

    @Test fun bookedPeopleAreToldOnTheirAccountNeverTheBooker() = runTest {
        val catalogue = objsOf("""[{"id":"OP-ANN","email":"ann@x.test"}]""")
        val boss = objOf("""{"id":"uid-boss"}""")
        assertEquals(listOf("uid-ann"), engine.bookingCreatedRecipients(listOf("OP-ANN"), boss, roster, catalogue))
        assertEquals(listOf("uid-ann"), engine.bookingCreatedRecipients(listOf("uid-ann", "UID-ANN"), boss, roster, catalogue))
        assertEquals(emptyList<String>(), engine.bookingCreatedRecipients(listOf("uid-boss"), boss, roster, catalogue))
    }

    @Test fun leaveRequestsGoToTheLineManagerElseTheAdmins() = runTest {
        assertEquals(listOf("uid-mgr"), engine.holidayRequestRecipients(objOf("""{"id":"uid-ann"}"""), roster))
        assertEquals(listOf("uid-boss"), engine.holidayRequestRecipients(objOf("""{"id":"uid-mgr"}"""), roster))
        val row = answered(engine.holidayRequestNotice("uid-mgr", "H-1", "Ann Lee", "2026-12-11", "2026-12-12", false)?.value)
        assertEquals("Ann Lee requested annual leave 11 Dec 2026 – 12 Dec 2026. Tap to review.", row.message)
        assertEquals("446C9135-A91D-49AE-BBDB-B7D9CDBA1CE3", row.id)
        assertNull(row.dayKey)
        assertEquals("H-1", row.relatedId)
    }

    // MARK: - The row and its write metadata

    @Test fun inboxRowsCarryNoWriteMetadata() = runTest {
        assertEquals(false, engine.builderWritesMetadata("notificationCreateFields"))
        assertEquals(false, engine.builderWritesMetadata("notificationReadWriteFields"))
        assertEquals(true, engine.builderWritesMetadata("bookingCreateDocument"))
    }

    @Test fun aStoredRowIsNeverRewritten() = runTest {
        val input = objOf(
            """{"organizationId":"o1","type":"booking_created","title":"t","message":"m","userId":"u","actorUserId":"a",
               "relatedId":"job-1","dayKey":"2026-12-11","catalogue":"projects","createdAt":"2026-12-14T00:00:00.000Z","serverTimestamp":"TOKEN"}""",
        )
        val fields = answered(engine.notificationCreateFields(input, null)?.value)
        assertEquals("TOKEN", fields.textOrNull("createdAt"))
        assertEquals("2026-12-11", fields.textOrNull("dayKey"))
        assertEquals(JsonPrimitive(false), fields["isRead"])
        assertNotNull(engine.notificationCreateFields(input, JsonObject(emptyMap())))
        assertEquals(Answered<JsonObject>(null), engine.notificationCreateFields(input, JsonObject(emptyMap())))
    }

    // MARK: - 1.125.0 (P189 a, P190, P191 / P192)

    @Test fun bookingCreatedNoticesGivesTheContractsRows() = runTest {
        val calls = ruleCalls("bookingCreatedNotices")
        assertTrue("ruleCalls for bookingCreatedNotices", calls.isNotEmpty())
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val rows = engine.bookingCreatedNotices(
                booked = input.getValue("booked").jsonArray.map { b ->
                    b.jsonObject.getValue("personId").jsonPrimitive.content to b.jsonObject.getValue("dayKeys").jsonArray.map { it.jsonPrimitive.content }
                },
                booker = input.getValue("booker").jsonObject,
                roster = input.getValue("roster").jsonArray.map { it.jsonObject },
                operatives = input["operatives"]?.jsonArray?.map { it.jsonObject },
                bookedBy = input.getValue("bookedBy").jsonPrimitive.content,
                job = input["job"] as? JsonObject,
            )
            val expected = c.getValue("expected").jsonArray.map { e ->
                BookingCreatedNoticeRow(e.jsonObject.getValue("recipientUserId").jsonPrimitive.content, noticeOf(e.jsonObject))
            }
            assertEquals(c["name"].toString(), expected, rows)
        }
    }

    @Test fun withNoRosterNobodyIsTold() = runTest {
        assertEquals(
            emptyList<BookingCreatedNoticeRow>(),
            engine.bookingCreatedNotices(listOf("uid-ann" to listOf("2026-12-14")), objOf("""{"id":"uid-boss"}"""), emptyList(), null, "Sam Lee", null),
        )
    }

    @Test fun notificationCreateDocumentGivesTheContractsAnswers() = runTest {
        val calls = ruleCalls("notificationCreateDocument")
        assertTrue("ruleCalls for notificationCreateDocument", calls.isNotEmpty())
        for (c in calls) {
            val args = c.getValue("args").jsonArray
            val answer = engine.notificationCreateDocument(args[0].jsonObject, args[1].jsonPrimitive.content)
            val expected = c.getValue("expected").jsonObject
            if (expected.getValue("ok").jsonPrimitive.booleanOrNull == true) {
                val doc = (answer as CreateDocumentAnswer.Ok).document
                assertEquals(c["name"].toString(), expected.getValue("documentId").jsonPrimitive.content, doc.documentId)
                assertEquals(c["name"].toString(), expected.getValue("set").jsonObject, doc.set)
                assertEquals(c["name"].toString(), expected.getValue("serverTimeFields").jsonArray.map { it.jsonPrimitive.content }, doc.serverTimeFields)
                assertEquals(c["name"].toString(), expected.getValue("timestampFields").jsonArray.map { it.jsonPrimitive.content }, doc.timestampFields)
                assertEquals(false, doc.withWriteMetadata)
            } else {
                assertEquals(c["name"].toString(), expected.getValue("errors").jsonArray.map { it.jsonPrimitive.content }, (answer as CreateDocumentAnswer.Refused).errors)
            }
        }
    }

    @Test fun leaveRequesterNameGivesTheContractsNames() = runTest {
        val calls = ruleCalls("leaveRequesterName")
        assertTrue("ruleCalls for leaveRequesterName", calls.isNotEmpty())
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            assertEquals(
                c["name"].toString(),
                c.getValue("expected").jsonPrimitive.content,
                engine.leaveRequesterName(input["user"] as? JsonObject, input["operatives"]?.jsonArray?.map { it.jsonObject }, input["roster"]?.jsonArray?.map { it.jsonObject }),
            )
        }
        // Node, same pack: the email without a name; "Someone" without a person.
        assertEquals("ann@x.test", engine.leaveRequesterName(objOf("""{"id":"uid-ann","email":"ann@x.test"}"""), emptyList(), null))
        assertEquals("Someone", engine.leaveRequesterName(null, null, null))
    }
}
