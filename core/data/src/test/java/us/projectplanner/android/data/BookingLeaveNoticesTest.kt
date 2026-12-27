package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.MemoryOutboxFile
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * The booking and leave request notices with a stand-in engine. The canned answers copy web lib/canonical
 * (bookingLeaveNotices.ts `bookingCreatedNotices`, notificationRecipients.ts, createWrites.ts
 * `notificationCreateDocument`) for the cases used here; the real rulebook answers the same calls on the emulator
 * (core/rulebook NoticeRulesTest, with the contract's ruleCalls).
 */
class BookingLeaveNoticesTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Who the roster says each booked id is (`bookingCreatedNotices`' account resolution), the booker left out. */
    private val accounts = mutableMapOf("op-ann" to "uid-ann", "uid-ann" to "uid-ann", "op-bob" to "uid-bob", "uid-boss" to "uid-boss")
    /** The leave saves approved (`canSelfBookAnnualLeave`): nobody is told. */
    private var selfBooks = false
    private var recipientsAnswer = true
    /** The requester each `holidayRequestRecipients` call was given. */
    private val requesters = mutableListOf<JsonObject>()
    /** The `booked` each `bookingCreatedNotices` call was given. */
    private val bookedArgs = mutableListOf<JsonArray>()
    /** The `stored` each `notificationCreateDocument` call was given. */
    private val storedArgs = mutableListOf<String>()

    private val noticeRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "bookingBookedByText" to { a ->
            val b = a[0].jsonObject
            val name = listOfNotNull(text(b["firstName"]), text(b["surname"])).joinToString(" ")
            JsonPrimitive(name.ifBlank { text(b["email"]) ?: "Unknown User" })
        },
        // As the rulebook (P191): no roster, nobody; each booked id to its account, never the booker; one row per
        // account listing all its days once, in order; the row id from the account.
        "bookingCreatedNotices" to { a ->
            val i = a[0].jsonObject
            bookedArgs += i.getValue("booked").jsonArray
            if (i["roster"]!!.jsonArray.isEmpty()) JsonArray(emptyList())
            else {
                val booker = text(i["booker"]!!.jsonObject["id"])
                val days = LinkedHashMap<String, MutableList<String>>()
                for (b in i["booked"]!!.jsonArray) {
                    val account = accounts[text(b.jsonObject["personId"])] ?: continue
                    if (account == booker) continue
                    days.getOrPut(account) { mutableListOf() } += b.jsonObject["dayKeys"]!!.jsonArray.map { it.jsonPrimitive.content }
                }
                JsonArray(days.map { (account, list) ->
                    val sorted = list.distinct().sorted()
                    JsonObject(mapOf(
                        "id" to JsonPrimitive("N-$account".uppercase()),
                        "title" to JsonPrimitive("You've Been Booked"),
                        "message" to JsonPrimitive("${text(i["bookedBy"])} booked you for ${text((i["place"] as? JsonObject)?.get("customLocationName")) ?: "C123 Station Rd"} on ${sorted.joinToString(", ")}."),
                        "dayKey" to (sorted.firstOrNull()?.let(::JsonPrimitive) ?: JsonNull),
                        "relatedId" to ((i["job"] as? JsonObject)?.get("id") ?: JsonNull),
                        "recipientUserId" to JsonPrimitive(account),
                    ))
                })
            }
        },
        "BOOKING_CREATED_NOTICE_TYPE" to { _ -> JsonPrimitive("booking_created") },
        // As the rulebook for the cases here: the person's own id and the ids listed on their roster row.
        "personIdSet" to { a ->
            val id = text(a[0].jsonObject["id"])!!
            val row = a[1].jsonArray.map { it.jsonObject }.firstOrNull { text(it["id"]).equals(id, ignoreCase = true) || (it["formerUserIds"] as? JsonArray)?.any { f -> text(f) == id } == true }
            JsonArray((listOfNotNull(id, row?.let { text(it["id"]) })).distinct().map(::JsonPrimitive))
        },
        "holidayRequestRecipients" to { a ->
            requesters += a[0].jsonObject
            if (!recipientsAnswer) JsonPrimitive("not a list")
            else if (selfBooks) JsonArray(emptyList())
            // The organisation's approvers are its roster here, never the requester.
            else JsonArray(a[1].jsonArray.mapNotNull { text(it.jsonObject["id"]) }.filter { it != text(a[0].jsonObject["id"]) }.map(::JsonPrimitive))
        },
        "holidayRequestNotice" to { a ->
            val i = a[0].jsonObject
            val cancellation = i["cancellation"]?.jsonPrimitive?.content == "true"
            val request = i["cancellationRequestedAtMs"]!!.jsonPrimitive.content.takeIf { it != "null" }?.let { "-$it" }.orEmpty()
            JsonObject(mapOf(
                "id" to JsonPrimitive("L-${text(i["holidayId"])}-${text(i["approverUserId"])}-$cancellation$request".uppercase()),
                "title" to JsonPrimitive(if (cancellation) "Annual Leave Cancellation" else "Annual Leave Request"),
                "message" to JsonPrimitive("${text(i["requesterName"]) ?: "Someone"} requested annual leave ${text(i["startDayKey"])} – ${text(i["endDayKey"])}. Tap to review."),
                "dayKey" to JsonNull,
                "relatedId" to i["holidayId"]!!,
            ))
        },
        // As the rulebook (P190): `exists` refused; otherwise the row whole, `createdAt` the server time, no metadata.
        "notificationCreateDocument" to { a ->
            val i = a[0].jsonObject
            val stored = a[1].jsonPrimitive.content
            storedArgs += stored
            if (stored == "exists") JsonObject(mapOf("ok" to JsonPrimitive(false), "errors" to JsonArray(listOf(JsonPrimitive("already_stored")))))
            else {
                val set = LinkedHashMap<String, JsonElement>()
                for (k in listOf("organizationId", "type", "title", "message", "userId")) set[k] = i[k]!!
                set["relatedId"] = i["relatedId"] ?: JsonNull
                set["requiresPermission"] = JsonNull
                set["deepLinkUserId"] = JsonNull
                set["isRead"] = JsonPrimitive(false)
                i["actorUserId"]?.let { set["actorUserId"] = it }
                i["dayKey"]?.let { set["dayKey"] = it }
                i["catalogue"]?.let { set["catalogue"] = it }
                i["detail"]?.let { set["detail"] = it }
                JsonObject(mapOf(
                    "ok" to JsonPrimitive(true),
                    "documentId" to i["id"]!!,
                    "set" to JsonObject(set),
                    "timestampFields" to JsonArray(emptyList()),
                    "serverTimeFields" to JsonArray(listOf(JsonPrimitive("createdAt"))),
                    "withWriteMetadata" to JsonPrimitive(false),
                ))
            }
        },
        "HOLIDAY_REQUEST_SUBMITTED_TYPE" to { _ -> JsonPrimitive("holiday_request_submitted") },
        // leaveDecisions.ts `annualLeaveAdjustedNotices` (1.131.0, P281) for the cases here: one row per roster row but
        // the actor, the reason as `detail`.
        "annualLeaveAdjustedNotices" to { a ->
            val i = a[0].jsonObject
            val actor = text(i["actorUserId"])
            JsonArray(i["roster"]!!.jsonArray.mapNotNull { text(it.jsonObject["id"]) }.filter { it != actor }.map { uid ->
                JsonObject(mapOf(
                    "id" to JsonPrimitive("ID(annualLeaveAdjusted|${text(i["adjustmentId"])}|$uid)"),
                    "type" to JsonPrimitive("annual_leave_adjusted"),
                    "title" to JsonPrimitive("Annual leave adjusted"),
                    "message" to JsonPrimitive("${text(i["actorName"])} adjusted ${text(i["personName"])}'s annual leave by +2 days this leave year."),
                    "userId" to JsonPrimitive(uid),
                    "actorUserId" to i["actorUserId"]!!,
                    "organizationId" to i["organizationId"]!!,
                    "relatedId" to i["personId"]!!,
                    "catalogue" to JsonNull,
                    "detail" to JsonPrimitive("Reason: ${text(i["reason"])}"),
                ))
            })
        },
        // leave.ts for the cases here: the roster row's first name and surname, else "Someone".
        "annualLeaveAdjustmentAuthorName" to { a ->
            val by = text(a[0].jsonObject["createdBy"])
            val row = a[1].jsonArray.map { it.jsonObject }.firstOrNull { text(it["id"]) == by }
            val name = row?.let { listOfNotNull(text(it["firstName"]), text(it["surname"])).joinToString(" ") }.orEmpty()
            JsonPrimitive(name.ifBlank { "Someone" })
        },
        // jobForm.ts `jobCreatedNotices` (1.128.0, P223) for the cases here: one row per roster row but the creator.
        "jobCreatedNotices" to { a ->
            val job = a[0].jsonObject
            val c = a[1].jsonObject
            val small = text(c["collection"]) == "smallWorks"
            val ids = c["roster"]!!.jsonArray.mapNotNull { text(it.jsonObject["id"]) }.filter { it != text(c["actorUserId"]) }
            JsonArray(ids.map { uid ->
                JsonObject(mapOf(
                    "id" to JsonPrimitive("ID(${if (small) "smallWorksCreated" else "projectCreated"}|${text(job["id"])}|$uid)"),
                    "type" to JsonPrimitive(if (small) "small_works_created" else "project_created"),
                    "title" to JsonPrimitive(if (small) "New Small Works" else "New Project"),
                    "message" to JsonPrimitive("${text(c["actorName"])} added ${if (small) "new small works" else "a new project"}: ${text(job["jobNumber"])} · ${text(job["siteName"])}"),
                    "userId" to JsonPrimitive(uid),
                    "actorUserId" to c["actorUserId"]!!,
                    "organizationId" to c["organizationId"]!!,
                    "relatedId" to job["id"]!!,
                    "catalogue" to JsonPrimitive(if (small) "smallWorks" else "projects"),
                ))
            })
        },
        "notificationDocumentId" to { a -> JsonPrimitive("ID(${text(a[0])})") },
    )

    private var engine = CannedEngine(cannedWriteRules + noticeRules)
    private val sink = FakeSink()
    private val stored = mutableMapOf<String, DocumentRead>()
    private val reads = mutableListOf<String>()
    /** This phone's own copies, which only the read that asks for them after a refusal gets. */
    private val copies = mutableMapOf<String, DocumentRead>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead {
            reads += path
            return stored[path] ?: DocumentRead.Missing
        }
        override suspend fun serverThenCacheEvenRefused(path: String) = serverThenCache(path).let { if ((it as? DocumentRead.Failed)?.refused == true) copies[path] ?: it else it }
        override suspend fun serverOnly(path: String): DocumentRead = serverThenCache(path)
    }
    private val rosters = mutableMapOf<String, List<JsonObject>>("o1" to listOf(person("uid-mgr")), "o2" to listOf(person("uid-mgr2")))
    private val queueFile = MemoryOutboxFile()
    private val queue = DeferredLeaveNoticeQueue(queueFile, Dispatchers.Unconfined)

    private fun person(id: String) = JsonObject(mapOf("id" to JsonPrimitive(id)))

    /** The account signed in now ([BookingLeaveNotices.settled] sends only while the asker is). */
    private var signedIn: String? = "uid-ann"

    private fun TestScope.notices(e: CannedEngine = engine) = BookingLeaveNotices(
        e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), reader,
        NoticeRosterSource { org -> rosters[org] }, queue, backgroundScope, { signedIn },
    )

    private val boss = JsonObject(mapOf(
        "id" to JsonPrimitive("uid-boss"), "firstName" to JsonPrimitive("Sam"), "surname" to JsonPrimitive("Lee"),
        "email" to JsonPrimitive("sam@example.test"),
    ))

    private fun save(vararg people: BookedPerson, booker: JsonObject = boss, roster: List<JsonObject> = listOf(person("uid-ann"), person("uid-bob"), person("uid-boss"))) = BookingNoticeSave(
        organizationId = "o1",
        actorUid = "uid-boss",
        booker = booker,
        roster = roster,
        catalogue = null,
        job = JsonObject(mapOf("id" to JsonPrimitive("job-1"), "jobNumber" to JsonPrimitive("C123"), "siteName" to JsonPrimitive("Station Rd"))),
        jobCatalogue = "projects",
        people = people.toList(),
    )

    private fun leave(holidayId: String = "H-1", org: String = "o1", cancellation: Boolean = false) = DeferredLeaveNotice(
        holidayId = holidayId,
        organizationId = org,
        actorUid = "uid-ann",
        requesterUserId = "uid-ann",
        assignedManagerUserId = "uid-old-mgr",
        requesterName = "Ann Lee",
        startDayKey = "2026-09-01",
        endDayKey = "2026-09-02",
        cancellation = cancellation,
    )

    // MARK: - Bookings

    /** 1.198.0 (P954): the ids the bookings are stored under are what tells a second booking of the same day and job apart. */
    @Test fun theRuleIsGivenTheIdsTheBookingsAreStoredUnder() = runTest {
        notices().bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-AM", "B-PM"))))
        val booked = bookedArgs.single().single().jsonObject
        assertEquals(listOf("B-AM", "B-PM"), booked.getValue("bookingIds").jsonArray.map { it.jsonPrimitive.content })
    }

    /** 1.188.0, point 66: a manager's booking on no job names its place, and opens no job. */
    @Test fun aManagersBookingOffAJobNamesItsPlace() = runTest {
        val place = JsonObject(mapOf("locationType" to JsonPrimitive("custom"), "customLocationName" to JsonPrimitive("Yard")))
        assertEquals(NoticeReport(written = 1), notices().bookingCreated(save(BookedPerson("op-bob", listOf("2026-12-14"), listOf("B-1"))).copy(job = null, jobCatalogue = null, place = place)))
        val fields = sink.sets.single().second
        assertEquals("Sam Lee booked you for Yard on 2026-12-14.", fields["message"])
        assertEquals("uid-bob" to null, fields["userId"] to fields["relatedId"])
        assertFalse(fields.containsKey("catalogue"))
    }

    @Test fun eachBookedPersonGetsOneRowWithTheRulebooksWordsAndNoMetadata() = runTest {
        val report = notices().bookingCreated(save(
            BookedPerson("op-ann", listOf("2026-12-15", "2026-12-14"), listOf("B-1")),
            BookedPerson("op-bob", listOf("2026-12-14"), listOf("B-1")),
        ))
        assertEquals(NoticeReport(written = 2), report)
        assertEquals(listOf("organizations/o1/notifications/N-UID-ANN", "organizations/o1/notifications/N-UID-BOB"), sink.sets.map { it.first })
        val (_, fields, merge) = sink.sets.first()
        assertFalse("a create is a plain set", merge)
        assertEquals("booking_created", fields["type"])
        assertEquals("You've Been Booked", fields["title"])
        // P53: bookedBy is the booker's name (bookingBookedByText); P55: every day of the save in one row.
        assertEquals("Sam Lee booked you for C123 Station Rd on 2026-12-14, 2026-12-15.", fields["message"])
        assertEquals("uid-ann", fields["userId"])
        assertEquals("uid-boss", fields["actorUserId"])
        assertEquals("job-1", fields["relatedId"])
        assertEquals("2026-12-14", fields["dayKey"])
        assertEquals("projects", fields["catalogue"])
        assertEquals(false, fields["isRead"])
        // `createdAt` is the server time; inbox rows carry no write metadata, and no `id` field.
        assertEquals("SERVER_TIME", fields["createdAt"])
        assertFalse(fields.containsKey("updatedBy"))
        assertFalse(fields.containsKey("updatedAt"))
        assertFalse(fields.containsKey("id"))
        assertEquals(listOf("missing", "missing"), storedArgs)
    }

    @Test fun twoIdsOfOnePersonGetOneRowWithAllTheirDays() = runTest {
        // P191: the rulebook joins the ids of one account; Kotlin writes the rows it gives.
        notices().bookingCreated(save(
            BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1")),
            BookedPerson("uid-ann", listOf("2026-12-16"), listOf("B-1")),
        ))
        assertEquals(listOf("organizations/o1/notifications/N-UID-ANN"), sink.sets.map { it.first })
        assertEquals("Sam Lee booked you for C123 Station Rd on 2026-12-14, 2026-12-16.", sink.sets.single().second["message"])
    }

    @Test fun withoutTheOrganisationsPeopleNobodyIsTold() = runTest {
        assertEquals(NoticeReport(), notices().bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1")), roster = emptyList())))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun bookingYourselfTellsNobody() = runTest {
        val report = notices().bookingCreated(save(BookedPerson("uid-boss", listOf("2026-12-14"), listOf("B-1"))))
        assertEquals(NoticeReport(), report)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withoutANameTheEmailIsBookedBy() = runTest {
        val noName = JsonObject(mapOf("id" to JsonPrimitive("uid-boss"), "email" to JsonPrimitive("sam@example.test")))
        notices().bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1")), booker = noName))
        assertEquals("sam@example.test booked you for C123 Station Rd on 2026-12-14.", sink.sets.single().second["message"])
    }

    @Test fun aRowAlreadyStoredIsLeftAloneByTheRulebook() = runTest {
        stored["organizations/o1/notifications/N-UID-ANN"] = DocumentRead.Found(mapOf("isRead" to true), fromCache = false)
        val report = notices().bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1"))))
        assertEquals(NoticeReport(alreadyStored = 1), report)
        assertTrue(sink.written.isEmpty())
        assertEquals("the rulebook was told the row is stored", listOf("exists"), storedArgs)
    }

    /** A manager may not read another person's notice: that this phone wrote it before is known from its own copy, as before. */
    @Test fun aRowThisPhoneWroteBeforeIsNotWrittenAgainThoughItsReadIsRefused() = runTest {
        val row = "organizations/o1/notifications/N-UID-ANN"
        stored[row] = DocumentRead.Failed(IllegalStateException("not allowed"), refused = true)
        copies[row] = DocumentRead.Found(mapOf("isRead" to false), fromCache = true)
        assertEquals(NoticeReport(alreadyStored = 1), notices().bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1")))))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRowThatCannotBeReadIsStillWritten() = runTest {
        // P190, owner decision 16 Dec: `unreadable` is written.
        stored["organizations/o1/notifications/N-UID-ANN"] = DocumentRead.Failed(IllegalStateException("offline"))
        assertEquals(NoticeReport(written = 1), notices().bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1")))))
        assertEquals(1, sink.sets.size)
        assertEquals(listOf("unreadable"), storedArgs)
    }

    /** Refused both to read and to write: the row may be somebody's already, so the report says so beside the failure. */
    @Test fun aRowRefusedBothWaysMayBeStoredAlready() = runTest {
        stored["organizations/o1/notifications/N-UID-ANN"] = DocumentRead.Failed(Refusal("permission-denied"))
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(NoticeReport(notWritten = 1, unreadable = 1), notices().bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1")))))
        sink.answerAtOnce = Result.failure(Refusal("invalid-argument"))
        assertEquals(NoticeReport(notWritten = 1), notices().bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1")))))
        stored.clear()
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(NoticeReport(notWritten = 1), notices().bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1")))))
    }

    @Test fun withoutARulebookAnswerNothingIsWritten() = runTest {
        for (missing in listOf("bookingBookedByText", "BOOKING_CREATED_NOTICE_TYPE", "bookingCreatedNotices", "notificationCreateDocument")) {
            val e = CannedEngine(cannedWriteRules + (noticeRules - missing))
            val report = notices(e).bookingCreated(save(BookedPerson("op-ann", listOf("2026-12-14"), listOf("B-1"))))
            assertTrue(missing, report.rulesUnavailable)
            assertEquals(missing, 0, report.written)
        }
        assertTrue(sink.written.isEmpty())
    }

    // MARK: - Leave requests

    @Test fun aRequestOnTheServerTellsItsApproversNow() = runTest {
        val report = notices().leaveRequested(leave(), pendingSync = false)
        assertEquals(NoticeReport(written = 1), report)
        val (path, fields) = sink.sets.single().let { it.first to it.second }
        assertEquals("organizations/o1/notifications/L-H-1-UID-MGR-FALSE", path)
        assertEquals("holiday_request_submitted", fields["type"])
        assertEquals("Annual Leave Request", fields["title"])
        assertEquals("Ann Lee requested annual leave 2026-09-01 – 2026-09-02. Tap to review.", fields["message"])
        assertEquals("uid-mgr", fields["userId"])
        assertEquals("uid-ann", fields["actorUserId"])
        assertEquals("H-1", fields["relatedId"])
        assertFalse(fields.containsKey("dayKey"))
        assertTrue(queue.all().isEmpty())
    }

    @Test fun leaveThatSavesApprovedTellsNobody() = runTest {
        selfBooks = true
        assertEquals(NoticeReport(), notices().leaveRequested(leave(), pendingSync = false))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aPendingRequestIsHeldUntilTheServerConfirmsIt() = runTest {
        val n = notices()
        assertEquals(NoticeReport(held = true), n.leaveRequested(leave(), pendingSync = true))
        assertTrue(sink.written.isEmpty())
        assertEquals(listOf(leave()), queue.all())
        n.settled("h-1", "o1", confirmed = true)
        testScheduler.runCurrent()
        assertEquals("organizations/o1/notifications/L-H-1-UID-MGR-FALSE", sink.sets.single().first)
        assertTrue(queue.all().isEmpty())
    }

    @Test fun aRefusedRequestTellsNobody() = runTest {
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        n.settled("H-1", "o1", confirmed = false)
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
        assertTrue(queue.all().isEmpty())
    }

    @Test fun anotherOrganisationsRecordReleasesNothing() = runTest {
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        n.settled("H-1", "o2", confirmed = true)
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
        assertEquals(1, queue.all().size)
    }

    @Test fun aHeldNoticeIsWrittenToItsOwnOrganisationWithItsRoster() = runTest {
        val n = notices()
        n.leaveRequested(leave(org = "o2"), pendingSync = true)
        n.settled("H-1", "o2", confirmed = true)
        testScheduler.runCurrent()
        val (path, fields) = sink.sets.single().let { it.first to it.second }
        assertEquals("organizations/o2/notifications/L-H-1-UID-MGR2-FALSE", path)
        assertEquals("o2", fields["organizationId"])
    }

    @Test fun theQueuedEntryOfALeaveRequestReleasesItsNotices() = runTest {
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        fun entry(operation: String) = OutboxEntry("e1", "annual_leave.request", operation, "o1", "uid-ann", "H-1", JsonObject(emptyMap()), 1L)
        n.settled(entry(OutboxOperation.BOOKING_SAVE), confirmed = true)
        testScheduler.runCurrent()
        assertTrue("other queued changes hold no notices", sink.written.isEmpty())
        n.settled(entry(OutboxOperation.LEAVE_CREATE), confirmed = true)
        testScheduler.runCurrent()
        assertEquals(1, sink.sets.size)
    }

    @Test fun aCancellationRequestIsHeldBesideTheRequestAndBothAreReleased() = runTest {
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        n.leaveRequested(leave(), pendingSync = true)
        n.leaveRequested(leave(cancellation = true), pendingSync = true)
        assertEquals(2, queue.all().size)
        n.settled("H-1", "o1", confirmed = true)
        testScheduler.runCurrent()
        assertEquals(
            listOf("organizations/o1/notifications/L-H-1-UID-MGR-FALSE", "organizations/o1/notifications/L-H-1-UID-MGR-TRUE"),
            sink.sets.map { it.first },
        )
        assertEquals("Annual Leave Cancellation", sink.sets.last().second["title"])
    }

    /** 1.188.0, point 80: asking again to cancel the same leave is a new notice, also when it was held through a restart. */
    @Test fun eachRequestToCancelIsANoticeOfItsOwn() = runTest {
        notices().leaveRequested(leave(cancellation = true).copy(cancellationRequestedAtMs = 1_000), pendingSync = false)
        notices().leaveRequested(leave(cancellation = true).copy(cancellationRequestedAtMs = 2_000), pendingSync = true)
        assertEquals(listOf(2_000L), DeferredLeaveNoticeQueue(MemoryOutboxFile(queueFile.text)).all().map { it.cancellationRequestedAtMs })
        notices().settled("H-1", "o1", confirmed = true)
        testScheduler.runCurrent()
        assertEquals(listOf("L-H-1-UID-MGR-TRUE-1000", "L-H-1-UID-MGR-TRUE-2000").map { "organizations/o1/notifications/$it" }, sink.sets.map { it.first })
    }

    /** One this phone kept before the update names no request: it still goes out. */
    @Test fun aNoticeHeldBeforeTheUpdateIsStillRead() = runTest {
        notices().leaveRequested(leave(cancellation = true), pendingSync = true)
        assertFalse("cancellationRequestedAtMs" in queueFile.text!!)
        assertEquals(listOf(leave(cancellation = true)), DeferredLeaveNoticeQueue(MemoryOutboxFile(queueFile.text)).all())
    }

    @Test fun heldNoticesSurviveARestart() = runTest {
        notices().leaveRequested(leave(), pendingSync = true)
        val reopened = DeferredLeaveNoticeQueue(MemoryOutboxFile(queueFile.text))
        assertEquals(listOf(leave()), reopened.all())
    }

    @Test fun anUnreadableQueueStartsEmptyAndIsKeptAside() = runTest {
        val file = MemoryOutboxFile("not json")
        assertTrue(DeferredLeaveNoticeQueue(file).all().isEmpty())
        assertEquals("not json", file.keptAside)
    }

    @Test fun signingOutClearsTheHeldNotices() = runTest {
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        n.forgotten(leave().actorUid)
        assertTrue(queue.all().isEmpty())
    }

    @Test fun theNextAccountsHeldNoticesSurviveTheLastSignOut() = runTest {
        // The sign-out's clear is awaited, so a notice the next account holds afterwards is never wiped by it.
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        n.forgotten(leave().actorUid)
        val next = leave(holidayId = "H-2").copy(actorUid = "uid-bob", requesterUserId = "uid-bob")
        n.leaveRequested(next, pendingSync = true)
        testScheduler.runCurrent()
        assertEquals(listOf(next), queue.all())
    }

    @Test fun settlingTheSameRecordTwiceSendsOnce() = runTest {
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        n.settled("H-1", "o1", confirmed = true)
        n.settled("H-1", "o1", confirmed = true)
        testScheduler.runCurrent()
        assertEquals(1, sink.sets.size)
    }

    /** A phone with no space left: the list is always what the file holds, and a confirmed request's approvers are still told. */
    @Test fun onAFullPhoneTheHeldNoticesAreWhatTheFileHolds() = runTest {
        suspend fun inTheFile() = DeferredLeaveNoticeQueue(MemoryOutboxFile(queueFile.text)).all()
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        queueFile.full = true
        val refused = runCatching { n.leaveRequested(leave(holidayId = "H-2"), pendingSync = true) }
        assertTrue("never told as held", refused.isFailure)
        assertEquals(listOf(leave()), queue.all())
        assertEquals(inTheFile(), queue.all())
        n.settled("H-1", "o1", confirmed = true)
        testScheduler.runCurrent()
        assertEquals(listOf("organizations/o1/notifications/L-H-1-UID-MGR-FALSE"), sink.sets.map { it.first })
        assertEquals(inTheFile(), queue.all())
        assertTrue(runCatching { n.forgotten(leave().actorUid) }.isFailure)
        assertEquals(inTheFile(), queue.all())
    }

    /** A file that cannot be read either: nothing is sent, and nothing reaches the app (an error in the scope fails this test). */
    @Test fun aHeldNoticeThatCannotBeReadNeverClosesTheApp() = runTest {
        val unreadable = object : OutboxFile {
            override fun read(): String? = throw java.io.IOException("I/O error")
            override fun write(text: String) = Unit
            override fun keepAside(text: String) = Unit
        }
        val crashes = mutableListOf<Throwable>()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, e -> crashes += e })
        BookingLeaveNotices(
            engine, FirestoreWriter(engine, sink, PendingWrites()), reader, NoticeRosterSource { org -> rosters[org] },
            DeferredLeaveNoticeQueue(unreadable, Dispatchers.Unconfined), appScope, { signedIn },
        ).settled("H-1", "o1", confirmed = true)
        assertTrue(crashes.toString(), crashes.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun onlyTheRequestersIdIsKeptOnThePhone() = runTest {
        notices().leaveRequested(leave(), pendingSync = true)
        val saved = queueFile.text!!
        assertTrue(saved, "\"requesterUserId\":\"uid-ann\"" in saved)
        assertFalse(saved, "\"requester\":" in saved)
    }

    @Test fun theRequesterIsReadFromTheRosterWhenTheNoticeIsSent() = runTest {
        val annRow = JsonObject(mapOf(
            "id" to JsonPrimitive("UID-ANN"), "assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive("uid-mgr"))),
        ))
        rosters["o1"] = listOf(person("uid-mgr"), annRow)
        notices().leaveRequested(leave(), pendingSync = false)
        // Their roster row as it is now, never the stored line manager fallback.
        assertEquals(annRow, requesters.single())
    }

    @Test fun aRequesterMissingFromTheRosterIsSentWithTheStoredManager() = runTest {
        notices().leaveRequested(leave(), pendingSync = false)
        assertEquals(
            JsonObject(mapOf("id" to JsonPrimitive("uid-ann"), "assignedManagerUserId" to JsonPrimitive("uid-old-mgr"))),
            requesters.single(),
        )
    }

    @Test fun withoutTheOrganisationsRosterNothingIsWritten() = runTest {
        rosters.remove("o1")
        assertEquals(NoticeReport(notWritten = 1), notices().leaveRequested(leave(), pendingSync = false))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withoutTheTypeNothingIsWritten() = runTest {
        val e = CannedEngine(cannedWriteRules + (noticeRules - "HOLIDAY_REQUEST_SUBMITTED_TYPE"))
        assertTrue(notices(e).leaveRequested(leave(), pendingSync = false).rulesUnavailable)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withoutARecipientsAnswerNothingIsWritten() = runTest {
        recipientsAnswer = false
        assertTrue(notices().leaveRequested(leave(), pendingSync = false).rulesUnavailable)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun theRequestersOwnRowComesBeforeARowThatListsTheirIdAsFormer() = runTest {
        val former = JsonObject(mapOf("id" to JsonPrimitive("uid-new"), "formerUserIds" to JsonArray(listOf(JsonPrimitive("uid-ann")))))
        val own = JsonObject(mapOf("id" to JsonPrimitive("uid-ann"), "firstName" to JsonPrimitive("Ann")))
        rosters["o1"] = listOf(person("uid-mgr"), former, own)
        notices().leaveRequested(leave(), pendingSync = false)
        assertEquals(own, requesters.single())
    }

    @Test fun aHeldNoticeIsDroppedWhenTheAskerSignedOutBeforeTheWriteSettled() = runTest {
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        signedIn = null
        n.settled("H-1", "o1", confirmed = true)
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
        assertTrue(queue.all().isEmpty())
    }

    @Test fun aHeldNoticeIsDroppedWhenAnotherAccountIsSignedIn() = runTest {
        val n = notices()
        n.leaveRequested(leave(), pendingSync = true)
        signedIn = "uid-bob"
        n.settled("H-1", "o1", confirmed = true)
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
    }

    // MARK: - Annual leave adjusted

    @Test fun anAdjustmentTellsEveryAdminButTheActorWithTheReasonInTheInboxOnly() = runTest {
        rosters["o1"] = listOf(person("uid-lee"), person("uid-admin"), person("uid-admin2"))
        val report = notices().annualLeaveAdjusted(AnnualLeaveAdjustedNotice(
            organizationId = "o1", actorUid = "uid-lee", actor = person("uid-lee"), adjustmentId = "ADJ-1", personUserId = "uid-sam",
            personName = "Sam Lee", actorName = "Lee Manager", days = 2.0, reason = "Long service",
        ))
        assertEquals(NoticeReport(written = 2), report)
        // iOS's row ids: the rulebook's id of `annualLeaveAdjusted|{adjustment}|{recipient}`.
        assertEquals(
            listOf("organizations/o1/notifications/ID(annualLeaveAdjusted|ADJ-1|uid-admin)", "organizations/o1/notifications/ID(annualLeaveAdjusted|ADJ-1|uid-admin2)"),
            sink.sets.map { it.first },
        )
        val fields = sink.sets.first().second
        assertEquals("annual_leave_adjusted", fields["type"])
        assertEquals("Lee Manager adjusted Sam Lee's annual leave by +2 days this leave year.", fields["message"])
        assertEquals("Reason: Long service", fields["detail"])
        assertEquals("uid-sam", fields["relatedId"])
        assertEquals("uid-lee", fields["actorUserId"])
    }

    @Test fun anAdjustmentWithNoRosterTellsNobody() = runTest {
        val report = notices().annualLeaveAdjusted(AnnualLeaveAdjustedNotice(
            organizationId = "o-none", actorUid = "uid-lee", actor = person("uid-lee"), adjustmentId = "ADJ-1", personUserId = "uid-sam",
            personName = "Sam Lee", actorName = "Lee Manager", days = 2.0, reason = "x",
        ))
        assertEquals(NoticeReport(notWritten = 1), report)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anAdjustmentWithoutTheRulebooksRowsWritesNothing() = runTest {
        rosters["o1"] = listOf(person("uid-lee"), person("uid-admin"))
        val e = CannedEngine(cannedWriteRules + (noticeRules - "annualLeaveAdjustedNotices"))
        val report = notices(e).annualLeaveAdjusted(AnnualLeaveAdjustedNotice(
            organizationId = "o1", actorUid = "uid-lee", actor = person("uid-lee"), adjustmentId = "ADJ-1", personUserId = "uid-sam",
            personName = "Sam Lee", actorName = "Lee Manager", days = 2.0, reason = "x",
        ))
        assertEquals(NoticeReport(rulesUnavailable = true), report)
        assertTrue(sink.written.isEmpty())
    }

    // MARK: - A leave decision (rows the rulebook worded)

    @Test fun aDecisionsRowIsWrittenWholeAtTheRulebooksId() = runTest {
        // `holidayDecisionNotice`'s row with where and by whom (LeaveDecider adds `organizationId` and `actorUserId`).
        val row = JsonObject(mapOf(
            "id" to JsonPrimitive("ID(holidayDecision|H-1|uid-ann|true)"),
            "type" to JsonPrimitive("holiday_request_approved"),
            "title" to JsonPrimitive("Annual Leave Approved"),
            "message" to JsonPrimitive("Lee Manager approved your annual leave request for 21 Dec 2026 (AM)."),
            "userId" to JsonPrimitive("uid-ann"),
            "relatedId" to JsonPrimitive("H-1"),
            "organizationId" to JsonPrimitive("o1"),
            "actorUserId" to JsonPrimitive("uid-lee"),
        ))
        assertEquals(NoticeReport(written = 1), notices().companyActivity(listOf(row), "uid-lee"))
        assertEquals(listOf("organizations/o1/notifications/ID(holidayDecision|H-1|uid-ann|true)"), sink.sets.map { it.first })
        val fields = sink.sets.single().second
        assertEquals("holiday_request_approved", fields["type"])
        assertEquals("Annual Leave Approved", fields["title"])
        assertEquals("uid-ann", fields["userId"])
        assertEquals("H-1", fields["relatedId"])
        assertEquals("uid-lee", fields["actorUserId"])
        assertFalse("no write metadata on an inbox row", "updatedBy" in fields)
    }

    // MARK: - New job

    private fun newJob(org: String = "o1", collection: String = "projects") = JobCreatedNotice(
        organizationId = org, actorUid = "uid-lee", actorEmail = "lee@example.test", collection = collection,
        jobId = "JOB-1", jobNumber = "C700", siteName = "Kings Road",
    )

    @Test fun aNewJobTellsEveryAdminButTheCreatorInTheRulebooksWords() = runTest {
        val lee = JsonObject(mapOf("id" to JsonPrimitive("uid-lee"), "firstName" to JsonPrimitive("Lee"), "surname" to JsonPrimitive("Manager")))
        rosters["o1"] = listOf(lee, person("uid-admin"))
        val report = notices().jobCreated(newJob())
        assertEquals(NoticeReport(written = 1), report)
        // The row id is the rulebook's (iOS's de-dupe key `projectCreated|{job id}|{recipient}`).
        assertEquals(listOf("organizations/o1/notifications/ID(projectCreated|JOB-1|uid-admin)"), sink.sets.map { it.first })
        val fields = sink.sets.single().second
        assertEquals("project_created", fields["type"])
        assertEquals("New Project", fields["title"])
        assertEquals("Lee Manager added a new project: C700 · Kings Road", fields["message"])
        assertEquals("JOB-1", fields["relatedId"])
        assertEquals("projects", fields["catalogue"])
        assertEquals("uid-lee", fields["actorUserId"])
        assertEquals("SERVER_TIME", fields["createdAt"])
        assertFalse("no write metadata on an inbox row", "updatedBy" in fields)
    }

    @Test fun aNewSmallWorksJobSaysSmallWorks() = runTest {
        rosters["o1"] = listOf(person("uid-lee"), person("uid-admin"))
        notices().jobCreated(newJob(collection = "smallWorks"))
        val fields = sink.sets.single().second
        assertEquals("small_works_created", fields["type"])
        assertEquals("Someone added new small works: C700 · Kings Road", fields["message"])
        assertEquals("smallWorks", fields["catalogue"])
    }

    @Test fun aNewJobWithNoRosterTellsNobody() = runTest {
        assertEquals(NoticeReport(notWritten = 1), notices().jobCreated(newJob(org = "o-none")))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aNewJobWithoutTheRulebooksRowsWritesNothing() = runTest {
        rosters["o1"] = listOf(person("uid-lee"), person("uid-admin"))
        val e = CannedEngine(cannedWriteRules + (noticeRules - "jobCreatedNotices"))
        assertEquals(NoticeReport(rulesUnavailable = true), notices(e).jobCreated(newJob()))
        assertTrue(sink.written.isEmpty())
    }
}
