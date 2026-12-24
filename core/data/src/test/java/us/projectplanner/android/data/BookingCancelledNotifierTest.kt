package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import us.projectplanner.android.data.offline.OpenSessionReads
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger

/**
 * "Booking cancelled" ([BookingCancelledNotifier], RULEBOOK §13 1.138.0 / 1.138.1): Kotlin gathers the inputs of
 * `bookingCancelledNotices` and writes the rows it gives, deciding nothing. Canned rulebook answers (BookingEditorTest's
 * `cannedEditRules` for the readers, `bookingJobId` and the day); the real `bookingCancelledNotices` is tested on the
 * emulator (core/rulebook BookingCancelledNoticeRulesTest).
 */
class BookingCancelledNotifierTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Each `bookingCancelledNotices` input. */
    private val asked = mutableListOf<JsonObject>()
    private var answer: (JsonObject) -> JsonElement = { input ->
        JsonArray(listOf(JsonObject(mapOf(
            "recipientUserId" to JsonPrimitive("u-kim"),
            "id" to JsonPrimitive("N-1"),
            "type" to JsonPrimitive("booking_cancelled"),
            "title" to JsonPrimitive("Booking cancelled"),
            "message" to JsonPrimitive("Pat Lee has cancelled Sam Smith's booking for C123 Station Rd on 24 Nov 2026."),
            "dayKey" to (input.getValue("booking").jsonObject["dayKey"] ?: JsonNull),
            "relatedId" to (input["job"]?.let { (it as? JsonObject)?.get("id") } ?: JsonNull),
            "catalogue" to JsonPrimitive("projects"),
        ))))
    }

    private val engine = CannedEngine(cannedEditRules + mapOf(
        "bookingCancelledNotices" to { a -> asked += a[0].jsonObject; answer(a[0].jsonObject) },
        "normalizeDocumentId" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) },
        // As the packed reader, the collection of the booking's job is kept (`jobCollection`).
        "parseBookingDocument" to { a ->
            val read = cannedEditRules.getValue("parseBookingDocument")(a).jsonObject
            val named = a[1].jsonObject["jobCollection"]
            val booking = read["booking"] as? JsonObject
            if (named == null || booking == null) read else JsonObject(read + ("booking" to JsonObject(booking + ("jobCollection" to named))))
        },
        "parseJobDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0]) + ("collection" to a[2].jsonObject.getValue("kind"))) },
    ))

    private val roster = listOf(JsonObject(mapOf("id" to JsonPrimitive("u-pat"))), JsonObject(mapOf("id" to JsonPrimitive("u-kim"))))
    private var rosterAnswer: List<JsonObject>? = roster
    private val rosters = NoticeRosterSource { org -> if (org == "o1") rosterAnswer else null }

    private val stored = mutableMapOf<String, DocumentRead>()
    private val reads = mutableListOf<String>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead {
            reads += path
            return stored[path] ?: DocumentRead.Missing
        }
        override suspend fun serverOnly(path: String): DocumentRead = serverThenCache(path)
    }

    private val written = mutableListOf<Triple<String, List<JsonObject>, String>>()
    private val rows = NoticeRowWriter { org, actor, inputs, trigger ->
        written += Triple(org, inputs, trigger)
        assertEquals("u-pat", actor)
        NoticeReport(written = inputs.size)
    }

    private val context = ReplaySessionContext()
    private val session = Session(
        uid = "u-pat", email = "pat@example.test", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "admin", user = JsonObject(mapOf("id" to JsonPrimitive("u-pat"), "firstName" to JsonPrimitive("Pat"))),
        userDocument = JsonObject(emptyMap()),
    )

    private val job = JsonObject(mapOf("id" to JsonPrimitive("J1"), "collection" to JsonPrimitive("projects"), "managerUserIds" to JsonArray(listOf(JsonPrimitive("u-mia")))))
    private val operatives = listOf(JsonObject(mapOf("id" to JsonPrimitive("op-sam"))))
    private val managers = listOf(JsonObject(mapOf("id" to JsonPrimitive("mgr-1"))))

    private inner class Open(
        private val access: ReplayBookingAccess? = ReplayBookingAccess(JsonObject(emptyMap()), listOf(job), managers),
        private val catalogue: List<JsonObject>? = operatives,
    ) : OpenSessionReads {
        override val session: Session get() = this@BookingCancelledNotifierTest.session
        override suspend fun bookingAccess(): ReplayBookingAccess? = access
        override suspend fun linkedRowInputs(): LinkedRowInputs? = null
        override suspend fun operatives(): List<JsonObject>? = catalogue
    }

    // 2026-11-24 00:00 UTC (the canned day is the instant's first ten characters).
    private val notifier = BookingCancelledNotifier(engine, context, rosters, reader, rows, CoroutineScope(Dispatchers.Unconfined), now = { 1_795_478_400_000L })

    private fun labour(projectId: String? = "j1", extra: Map<String, JsonElement> = emptyMap()) = JsonObject(mapOf(
        "operativeId" to JsonPrimitive("op-sam"),
        "date" to JsonObject(mapOf("seconds" to JsonPrimitive(1_795_996_800L), "nanoseconds" to JsonPrimitive(0))),
        "timeSlot" to JsonPrimitive("FULL DAY"),
        "status" to JsonPrimitive("Confirmed"),
    ) + (projectId?.let { mapOf("projectId" to JsonPrimitive(it)) } ?: emptyMap()) + extra)

    private fun removed(collection: String = "bookings", stored: JsonObject = labour(), trigger: String = SyncWriteTrigger.USER_ACTION, already: List<String> = emptyList()) =
        CancelledBooking("o1", "u-pat", collection, "b1", stored, "Europe/London", trigger, already)

    @Test fun theRulebookIsAskedWithTheBookingTheJobThePeopleAndToday() = runTest {
        context.opened(Open())
        assertEquals(NoticeReport(written = 1), notifier.send(removed()))
        val input = asked.single()
        // The booking as `CancelledBooking` names its fields: the stored operative, the organisation day, the status.
        assertEquals("b1", text(input.getValue("booking").jsonObject["id"]))
        assertEquals("bookings", text(input.getValue("booking").jsonObject["collection"]))
        assertEquals("op-sam", text(input.getValue("booking").jsonObject["personId"]))
        assertEquals("2026-11-30", text(input.getValue("booking").jsonObject["dayKey"]))
        assertEquals("Confirmed", text(input.getValue("booking").jsonObject["status"]))
        // The loaded job, matched as the rulebook normalises ids; every users document; the session's lists.
        assertEquals(job, input["job"])
        assertEquals(JsonArray(roster), input["roster"])
        assertEquals(JsonArray(operatives), input["operatives"])
        assertEquals(JsonArray(managers), input["managers"])
        assertEquals(session.user, input["actor"])
        assertEquals("2026-11-24", text(input["todayDayKey"]))
        assertTrue(reads.isEmpty())
    }

    @Test fun eachRowIsWrittenWholeWithTheActor() = runTest {
        context.opened(Open())
        notifier.send(removed(trigger = SyncWriteTrigger.OFFLINE_REPLAY))
        val (org, inputs, trigger) = written.single()
        assertEquals("o1", org)
        assertEquals(SyncWriteTrigger.OFFLINE_REPLAY, trigger)
        val row = inputs.single()
        assertEquals("N-1", text(row["id"]))
        assertEquals("o1", text(row["organizationId"]))
        assertEquals("booking_cancelled", text(row["type"]))
        assertEquals("Booking cancelled", text(row["title"]))
        assertEquals("u-kim", text(row["userId"]))
        assertEquals("u-pat", text(row["actorUserId"]))
        assertEquals("J1", text(row["relatedId"]))
        assertEquals("2026-11-30", text(row["dayKey"]))
        assertEquals("projects", text(row["catalogue"]))
    }

    /** A job stored in both collections: the small work's managers hear of a booking made on the small work. */
    @Test fun aSmallWorkWhoseIdAProjectHasIsTheOneTheBookingNames() = runTest {
        val small = JsonObject(job + ("collection" to JsonPrimitive("smallWorks")) + ("managerUserIds" to JsonArray(listOf(JsonPrimitive("u-lou")))))
        context.opened(Open(access = ReplayBookingAccess(JsonObject(emptyMap()), listOf(job), managers, twinSmallWorks = listOf(small))))
        for (named in listOf("smallWorks", "projects", null)) {
            notifier.send(removed(stored = labour(extra = named?.let { mapOf("jobCollection" to JsonPrimitive(it)) } ?: emptyMap())))
        }
        assertEquals(listOf(small, job, job), asked.map { it["job"] })
        assertTrue(reads.isEmpty())
    }

    @Test fun aJobTheScreenDidNotLoadIsReadOnce() = runTest {
        context.opened(Open(access = ReplayBookingAccess(JsonObject(emptyMap()), emptyList(), managers)))
        stored["organizations/o1/smallWorks/j1"] = DocumentRead.Found(mapOf("jobNumber" to "S9"), fromCache = false)
        notifier.send(removed())
        assertEquals(listOf("organizations/o1/projects/j1", "organizations/o1/smallWorks/j1"), reads)
        val passed = asked.single().getValue("job").jsonObject
        assertEquals("S9", text(passed["jobNumber"]))
        assertEquals("smallWorks", text(passed["collection"]))
    }

    @Test fun aJobThatCannotBeReadIsPassedByItsId() = runTest {
        context.opened(Open(access = ReplayBookingAccess(JsonObject(emptyMap()), emptyList(), managers)))
        notifier.send(removed())
        assertEquals(listOf("organizations/o1/projects/j1", "organizations/o1/smallWorks/j1"), reads)
        assertEquals(JsonObject(mapOf("id" to JsonPrimitive("j1"), "collection" to JsonNull)), asked.single()["job"])
    }

    @Test fun offAJobThereIsNoJob() = runTest {
        context.opened(Open())
        val office = JsonObject(mapOf(
            "userId" to JsonPrimitive("u-mia"),
            "date" to JsonObject(mapOf("seconds" to JsonPrimitive(1_795_996_800L), "nanoseconds" to JsonPrimitive(0))),
            "locationType" to JsonPrimitive("office"),
        ))
        notifier.send(removed(collection = "managerSiteBookings", stored = office))
        val input = asked.single()
        assertEquals(JsonNull, input["job"])
        assertEquals("u-mia", text(input.getValue("booking").jsonObject["personId"]))
        assertEquals("office", text(input.getValue("booking").jsonObject["locationType"]))
        assertTrue(reads.isEmpty())
    }

    @Test fun anotherOrganisationsOrAccountsDeleteReadsOnlyTheUsers() = runTest {
        // No open session for this account: the people lists are passed empty; the actor is their id.
        notifier.send(removed())
        val input = asked.single()
        assertEquals(JsonArray(roster), input["roster"])
        assertEquals(JsonArray(emptyList()), input["operatives"])
        assertEquals(JsonArray(emptyList()), input["managers"])
        assertEquals(JsonObject(mapOf("id" to JsonPrimitive("u-pat"))), input["actor"])
    }

    /** The session's lists, unread for the first [unread] times each is asked. */
    private inner class Slow(private val unread: Int) : OpenSessionReads {
        var accessAsked = 0
        var operativesAsked = 0
        override val session: Session get() = this@BookingCancelledNotifierTest.session
        override suspend fun bookingAccess(): ReplayBookingAccess? {
            accessAsked++
            return if (accessAsked > unread) ReplayBookingAccess(JsonObject(emptyMap()), listOf(job), managers) else null
        }
        override suspend fun linkedRowInputs(): LinkedRowInputs? = null
        override suspend fun operatives(): List<JsonObject>? {
            operativesAsked++
            return if (operativesAsked > unread) this@BookingCancelledNotifierTest.operatives else null
        }
    }

    /** Taken as empty, a booker or manager stored under one of those lists' rows would not be told. */
    @Test fun aListStillLoadingIsAskedForOnceMore() = runTest {
        val slow = Slow(unread = 1)
        context.opened(slow)
        assertEquals(NoticeReport(written = 1), notifier.send(removed()))
        assertEquals(JsonArray(operatives), asked.single()["operatives"])
        assertEquals(JsonArray(managers), asked.single()["managers"])
        assertEquals(listOf(2, 2), listOf(slow.accessAsked, slow.operativesAsked))
    }

    /** As web: the people already known are still told, once. */
    @Test fun aListThatNeverLoadsStillTellsThePeopleAlreadyKnown() = runTest {
        val slow = Slow(unread = Int.MAX_VALUE)
        context.opened(slow)
        assertEquals(NoticeReport(written = 1), notifier.send(removed()))
        assertEquals(JsonArray(roster), asked.single()["roster"])
        assertEquals(JsonArray(emptyList()), asked.single()["operatives"])
        assertEquals(JsonArray(emptyList()), asked.single()["managers"])
        assertEquals(listOf(2, 2), listOf(slow.accessAsked, slow.operativesAsked))
    }

    @Test fun whoAnotherNoticeAlreadyToldIsPassed() = runTest {
        context.opened(Open())
        notifier.send(removed(already = listOf("u-sam")))
        assertEquals(JsonArray(listOf(JsonPrimitive("u-sam"))), asked.single()["alreadyNotifiedUserIds"])
    }

    @Test fun noRosterNoRulebookAnswerOrNobodyWritesNothing() = runTest {
        context.opened(Open())
        rosterAnswer = null
        assertEquals(NoticeReport(notWritten = 1), notifier.send(removed()))
        assertTrue(asked.isEmpty())
        rosterAnswer = roster
        answer = { JsonArray(emptyList()) }
        assertEquals(NoticeReport(), notifier.send(removed()))
        answer = { JsonNull }
        assertEquals(NoticeReport(rulesUnavailable = true), notifier.send(removed()))
        assertTrue(written.isEmpty())
    }

    @Test fun aSubcontractorBookingIsNeverToldAbout() = runTest {
        context.opened(Open())
        assertEquals(NoticeReport(), notifier.send(removed(collection = "subcontractorBookings")))
        assertTrue(asked.isEmpty())
    }

    @Test fun anUnreadableBookingTellsNobody() = runTest {
        context.opened(Open())
        assertEquals(NoticeReport(rulesUnavailable = true), notifier.send(removed(stored = JsonObject(mapOf("unreadable" to JsonPrimitive(true))))))
        assertTrue(asked.isEmpty())
    }

    @Test fun aReplaceTellsForEachReplacedBookingWithAStoredCopy() = runTest {
        val told = mutableListOf<CancelledBooking>()
        val followUps = BookingCancelledNotices { told += it }.replaceFollowUps()
        val copy = labour()
        followUps.replaced(session, listOf(
            BookingSaveExisting(id = "b1", collection = "bookings", personId = "op-sam", dayKey = "2026-11-30", stored = copy),
            BookingSaveExisting(id = "b2", collection = "bookings", personId = "op-sam", dayKey = "2026-11-30", stored = null),
        ))
        assertEquals(listOf(CancelledBooking("o1", "u-pat", "bookings", "b1", copy, "Europe/London")), told)
    }
}
