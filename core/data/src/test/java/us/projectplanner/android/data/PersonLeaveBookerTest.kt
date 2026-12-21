package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Booking and changing a Team person's leave (parity A63) with a stand-in engine. The canned answers are the 1.131.0
 * pack's for these inputs (node run of canonical-business.js, 20 Dec: `canBookLeaveFor`, `holidayRequestCreateDocument`,
 * `leaveRequestCheck`, `holidaySlotChangeWriteFields`, `offlineAvailability`); core/rulebook LeaveBookForOtherRulesTest
 * runs the real pack on the emulator.
 */
class PersonLeaveBookerTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    private var mayBook = true
    private var availability = "onlineOnly"
    /** What `canBookLeaveFor` was asked about (the person's id). */
    private val askedAbout = mutableListOf<String?>()

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "offlineAvailability" to { a -> JsonPrimitive(if (a[0].jsonPrimitive.content == "annual_leave.book_for_other") availability else "allowedOffline") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "canBookLeaveFor" to { a ->
            askedAbout += text(a[1].jsonObject["id"])
            JsonPrimitive(mayBook)
        },
        // As the pack: a pick on a day one of the records already covers is refused.
        "leaveRequestCheck" to { a ->
            val i = a[0].jsonObject
            val day = text(i["picks"]!!.jsonArray.single().jsonObject["dayKey"])
            val taken = i["records"]!!.jsonArray.any { text(it.jsonObject["startDayKey"]) == day }
            JsonObject(mapOf(
                "refusal" to (if (taken) JsonPrimitive("One or more selected days already have an annual leave booking or request.") else JsonNull),
                "warning" to JsonNull,
            ))
        },
        "holidayRequestRanges" to { a ->
            val pick = a[0].jsonArray.single().jsonObject
            JsonArray(listOf(JsonObject(mapOf("startDayKey" to pick["dayKey"]!!, "endDayKey" to pick["dayKey"]!!, "timeSlot" to pick["timeSlot"]!!))))
        },
        "holidayRequestCreateDocument" to { a ->
            val i = a[0].jsonObject
            val id = text(i["id"])!!
            JsonObject(mapOf(
                "ok" to JsonPrimitive(true),
                "documentId" to JsonPrimitive(id),
                "set" to JsonObject(mapOf(
                    "id" to JsonPrimitive(id),
                    "organizationId" to i["organizationId"]!!,
                    "userId" to i["userId"]!!,
                    "operativeId" to i["operativeId"]!!,
                    "startDate" to JsonPrimitive(1_797_811_200_000L),
                    "endDate" to JsonPrimitive(1_797_811_200_000L),
                    "status" to i["status"]!!,
                    "timeSlot" to i["timeSlot"]!!,
                    "approvedByUserId" to i["approvedByUserId"]!!,
                    "cancellationRequestedAt" to JsonNull,
                    "cancellationRequestedByUserId" to JsonNull,
                    "decisionNote" to JsonNull,
                )),
                "timestampFields" to JsonArray(listOf(JsonPrimitive("startDate"), JsonPrimitive("endDate"))),
                "serverTimeFields" to JsonArray(listOf(JsonPrimitive("createdAt"), JsonPrimitive("updatedAt"), JsonPrimitive("approvedAt"))),
                "withWriteMetadata" to JsonPrimitive(true),
            ))
        },
        "holidaySlotChangeWriteFields" to { a ->
            val i = a[0].jsonObject
            if (text(i["newTimeSlot"]) == text(i["storedTimeSlot"])) JsonNull
            else JsonObject(mapOf("set" to JsonObject(mapOf("timeSlot" to i["newTimeSlot"]!!)), "withWriteMetadata" to JsonPrimitive(true)))
        },
    )
    private val engine = CannedEngine(rules)
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private var lateRefusals = 0

    private fun booker() = PersonLeaveBooker(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online, newId = { "B1" }, lateRefused = { lateRefusals++ },
    )

    private val held = JsonObject(mapOf(
        "id" to JsonPrimitive("H1"),
        "startDayKey" to JsonPrimitive("2026-12-22"),
        "endDayKey" to JsonPrimitive("2026-12-22"),
        "timeSlot" to JsonPrimitive("AM"),
        "status" to JsonPrimitive("approved"),
    ))

    private fun basis(userId: String? = "u1", operativeId: String? = null) = PersonLeaveBookBasis(
        organizationId = "o1",
        uid = "boss",
        timeZone = "Europe/London",
        viewer = JsonObject(mapOf("id" to JsonPrimitive("boss"))),
        person = JsonObject(mapOf("id" to JsonPrimitive(userId ?: operativeId!!))),
        roster = emptyList(),
        userId = userId,
        operativeId = operativeId,
        records = listOf(held),
        nonWorkingDayKeys = emptyList(),
        mayBook = true,
    )

    @Test fun aBookingIsOneApprovedDocumentByTheBooker() = runTest {
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().book(basis(), "2026-12-21", "PM"))
        val (path, fields) = sink.sets.single()
        assertEquals("organizations/o1/holidayBookings/B1", path)
        assertEquals("approved", fields["status"])
        assertEquals("boss", fields["approvedByUserId"])
        assertEquals("u1", fields["userId"])
        assertEquals(null, fields["operativeId"])
        assertEquals("PM", fields["timeSlot"])
        assertEquals("TIMESTAMP(1797811200000)", fields["startDate"])
        assertEquals("SERVER_TIME", fields["approvedAt"])
        assertEquals("boss", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals(listOf<String?>("u1"), askedAbout)
    }

    @Test fun aCatalogueRowsLeaveIsFiledUnderItsOperativeId() = runTest {
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().book(basis(userId = null, operativeId = "op-9"), "2026-12-21", "FULL DAY"))
        val fields = sink.sets.single().second
        assertEquals(null, fields["userId"])
        assertEquals("op-9", fields["operativeId"])
    }

    @Test fun whoTheRulebookDoesNotAllowWritesNothing() = runTest {
        mayBook = false
        val b = booker()
        assertEquals(PersonLeaveBookResult.NotAllowed, b.book(basis(), "2026-12-21", "PM"))
        assertEquals(PersonLeaveBookResult.NotAllowed, b.changeSlot(basis(), held, "PM"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.sets.isEmpty())
    }

    @Test fun aDayThatAlreadyHasLeaveIsRefused() = runTest {
        assertEquals(
            PersonLeaveBookResult.Refused("One or more selected days already have an annual leave booking or request."),
            booker().book(basis(), "2026-12-22", "PM"),
        )
        assertTrue(sink.sets.isEmpty())
    }

    @Test fun offlineNothingIsWritten() = runTest {
        online.value = false
        val b = booker()
        assertEquals(PersonLeaveBookResult.OnlineOnly("Connect to the internet to change this"), b.blocked())
        assertEquals(PersonLeaveBookResult.OnlineOnly("Connect to the internet to change this"), b.book(basis(), "2026-12-21", "PM"))
        assertEquals(PersonLeaveBookResult.OnlineOnly("Connect to the internet to change this"), b.changeSlot(basis(), held, "PM"))
        assertTrue(sink.sets.isEmpty())
        assertTrue(sink.written.isEmpty())
        // Online: nothing stands in the way.
        online.value = true
        assertEquals(null, b.blocked())
    }

    @Test fun withoutTheRulebooksAnswersNothingIsWritten() = runTest {
        val noAnswer = PersonLeaveBooker(CannedEngine(rules - "canBookLeaveFor"), FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online)
        assertEquals(PersonLeaveBookResult.RulesUnavailable, noAnswer.book(basis(), "2026-12-21", "PM"))
        assertEquals(PersonLeaveBookResult.RulesUnavailable, noAnswer.changeSlot(basis(), held, "PM"))
        val noOffline = PersonLeaveBooker(CannedEngine(rules - "offlineAvailability"), FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online)
        assertEquals(PersonLeaveBookResult.RulesUnavailable, noOffline.book(basis(), "2026-12-21", "PM"))
        assertTrue(sink.sets.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aSlotChangeWritesTheSlotOnly() = runTest {
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().changeSlot(basis(), held, "FULL DAY"))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/holidayBookings/H1", path)
        assertEquals(setOf("timeSlot", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("FULL DAY", fields["timeSlot"])
    }

    @Test fun theStoredSlotWritesNothing() = runTest {
        assertEquals(PersonLeaveBookResult.NothingToChange, booker().changeSlot(basis(), held, "AM"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aServerRefusalIsAFailedSave() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(PersonLeaveBookResult.Failed("refused: permission-denied"), booker().changeSlot(basis(), held, "PM"))
        assertEquals(0, lateRefusals)
    }
}
