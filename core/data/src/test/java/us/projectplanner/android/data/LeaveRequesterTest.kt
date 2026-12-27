package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.DocumentCreatePayload
import us.projectplanner.android.data.offline.MemoryOutboxFile
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.LeavePick
import us.projectplanner.android.rulebook.MemberDetailsHere

/**
 * Book time off with a stand-in engine. The canned answers copy web lib/canonical (leaveRequestCheck.ts,
 * leaveRequests.ts `holidayRequestRanges`, recordsDocuments.ts `holidayRequestCreateDocument`, offline.ts) for the cases
 * used here; core/rulebook LeaveRequestRulesTest runs the real pack on the emulator.
 */
class LeaveRequesterTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    private var refusal: String? = null
    private var warning: String? = null
    private var leaveOffline = "allowedOffline"
    private var rangesAnswer = true
    private var requesterNameAnswer = true
    /** What `leaveRequesterName` was given. */
    private val requesterNameAsked = mutableListOf<JsonObject>()
    /** The `status` each create was asked for. */
    private val createdStatus = mutableListOf<String?>()

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "leaveRequestCheck" to { a ->
            checksAsked += a[0].jsonObject
            JsonObject(mapOf("refusal" to (refusal?.let(::JsonPrimitive) ?: JsonNull), "warning" to (warning?.let(::JsonPrimitive) ?: JsonNull)))
        },
        // As the rulebook for the cases here: consecutive picks of one slot make one range (14 + 15 Dec), the rest one each.
        "holidayRequestRanges" to { a ->
            if (!rangesAnswer) JsonPrimitive("not a list")
            else {
                val picks = a[0].jsonArray.map { text(it.jsonObject["dayKey"])!! to text(it.jsonObject["timeSlot"])!! }.sortedBy { it.first }
                val ranges = mutableListOf<Triple<String, String, String>>()
                for ((day, slot) in picks) {
                    val last = ranges.lastOrNull()
                    if (last != null && last.third == slot && day == "2026-12-15" && last.second == "2026-12-14") ranges[ranges.lastIndex] = Triple(last.first, day, slot)
                    else ranges += Triple(day, day, slot)
                }
                JsonArray(ranges.map { (s, e, slot) -> JsonObject(mapOf("startDayKey" to JsonPrimitive(s), "endDayKey" to JsonPrimitive(e), "timeSlot" to JsonPrimitive(slot))) })
            }
        },
        "holidayRequestCreateDocument" to { a ->
            val i = a[0].jsonObject
            createdStatus += text(i["status"])
            val id = text(i["id"])!!
            JsonObject(mapOf(
                "ok" to JsonPrimitive(true),
                "documentId" to JsonPrimitive(id),
                "set" to JsonObject(mapOf(
                    "id" to JsonPrimitive(id),
                    "organizationId" to i["organizationId"]!!,
                    "userId" to i["userId"]!!,
                    "operativeId" to JsonNull,
                    "startDate" to JsonPrimitive(1_797_811_200_000L),
                    "endDate" to JsonPrimitive(1_797_811_200_000L),
                    "status" to i["status"]!!,
                    "timeSlot" to i["timeSlot"]!!,
                    "approvedByUserId" to i["approvedByUserId"]!!,
                )),
                "timestampFields" to JsonArray(listOf(JsonPrimitive("startDate"), JsonPrimitive("endDate"))),
                "serverTimeFields" to JsonArray(listOf(JsonPrimitive("createdAt"), JsonPrimitive("updatedAt"))),
                "withWriteMetadata" to JsonPrimitive(true),
            ))
        },
        "offlineAvailability" to { a -> JsonPrimitive(if (a[0].jsonPrimitive.content == "annual_leave.request") leaveOffline else "onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "LATE_REFUSAL_MESSAGE" to { _ -> JsonPrimitive(NOT_SAVED) },
        "replayRefusedIsFinal" to { _ -> JsonPrimitive(true) },
        // The two-day range used here, else its first day.
        "leaveRecordDayKeys" to { a ->
            val r = a[0].jsonObject
            val start = text(r["startDayKey"])!!
            JsonArray((if (start == "2026-12-14" && text(r["endDayKey"]) == "2026-12-15") listOf(start, "2026-12-15") else listOf(start)).map(::JsonPrimitive))
        },
        // The pack's answer (1.125.0) for Ann: her account's own name; while [requesterNameAnswer] is off, an answer that is no name (read as none).
        "leaveRequesterName" to { a ->
            requesterNameAsked += a[0].jsonObject
            if (requesterNameAnswer) JsonPrimitive("Ann Lee") else JsonPrimitive(5)
        },
        "canSelfBookAnnualLeave" to { _ -> JsonPrimitive(false) },
        "leaveSubmitLabel" to { _ -> JsonPrimitive("Submit request") },
        "lineManagerRequiredError" to { _ -> JsonNull },
        // The pack's answers (1.125.0) for the picks used here; the figure after them is `leavePicksAfter`'s.
        "leavePicksSummary" to { a ->
            val i = a[0].jsonObject
            val slots = i["picks"]!!.jsonArray.map { text(it.jsonObject["timeSlot"]) }
            when {
                slots == listOf("FULL DAY", "AM") && i["remaining"] is JsonNull -> Json.parseToJsonElement(
                    """{"total":1.5,"totalText":"1.5","unit":"days","remainingAfter":null,"remainingAfterText":null,"over":false}""",
                )
                slots == listOf("FULL DAY") && i["remaining"] is JsonNull -> Json.parseToJsonElement(
                    """{"total":1,"totalText":"1","unit":"day","remainingAfter":null,"remainingAfterText":null,"over":false}""",
                )
                slots == listOf("AM") && i["remaining"] is JsonNull -> Json.parseToJsonElement(
                    """{"total":0.5,"totalText":"0.5","unit":"days","remainingAfter":null,"remainingAfterText":null,"over":false}""",
                )
                else -> error("no recorded answer for $i")
            }
        },
        // The pack's words for those days.
        "leaveDaysText" to { a -> mapOf(0.5 to "0.5 days", 1.0 to "1 day")[a[0].jsonPrimitive.content.toDouble()]?.let(::JsonPrimitive) ?: error("no recorded answer for ${a[0]}") },
        "leavePicksAfter" to { a ->
            picksAfterAsked += a[0].jsonObject
            picksAfter?.let(Json::parseToJsonElement) ?: JsonPrimitive("not an answer")
        },
    )
    /** `leavePicksAfter`'s answer, and what it was asked with. Null: none that can be read. */
    private var picksAfter: String? = """{"hasAllowance":true,"text":"-0.5","over":true}"""
    private val picksAfterAsked = mutableListOf<JsonObject>()
    private val checksAsked = mutableListOf<JsonObject>()
    private val engine = CannedEngine(rules)
    private val sink = FakeSink()
    private val queueFile = MemoryOutboxFile()
    private val store = OutboxStore(engine, queueFile, Dispatchers.Unconfined)
    private val online = MutableStateFlow(true)

    /** What the requester handed the notices, in order. */
    private val told = mutableListOf<String>()
    private var holdRequested: CompletableDeferred<Unit>? = null
    private var queuedWhenHeld: Int? = null
    private val notices = object : LeaveRequestNotices {
        override suspend fun leaveRequested(notice: DeferredLeaveNotice, pendingSync: Boolean): NoticeReport {
            queuedWhenHeld = store.entries.value.size
            holdRequested?.await()
            told += "requested:${notice.holidayId}:${notice.startDayKey}-${notice.endDayKey}:$pendingSync"
            return NoticeReport()
        }
        override fun settled(entityId: String, organizationId: String, confirmed: Boolean) {
            told += "settled:$entityId:$organizationId:$confirmed"
        }
    }

    private var ids = 0
    private fun TestScope.requester() = LeaveRequester(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), store, online, notices, backgroundScope,
        now = { 42L }, newId = { "ID-${++ids}" },
    )

    private fun basis(selfBooks: Boolean = false, balance: JsonObject? = JsonObject(mapOf("timeZone" to JsonPrimitive("Europe/London")))) = LeaveRequestBasis(
        organizationId = "o1",
        uid = "uid-ann",
        timeZone = "Europe/London",
        todayKey = "2026-12-14",
        person = JsonObject(mapOf("id" to JsonPrimitive("uid-ann"), "displayName" to JsonPrimitive("Ann Lee"))),
        roster = emptyList(),
        records = emptyList(),
        nonWorkingDayKeys = emptyList(),
        balance = balance,
        selfBooks = selfBooks,
        submitLabel = if (selfBooks) "Submit" else "Submit request",
        noLineManagerNotice = false,
        requesterName = "Ann Lee",
    )

    private val picks = listOf(LeavePick("2026-12-15", "FULL DAY"), LeavePick("2026-12-14", "FULL DAY"), LeavePick("2026-12-17", "AM"))

    /** The documents of the one batch a request goes in, as handed to Firestore. */
    private fun requested() = sink.batches.single().map { it as SinkOp.SetDoc }

    @Test fun aRequestIsOneDocumentPerRangeAndTellsTheApprovers() = runTest {
        assertEquals(LeaveRequestResult.Sent(selfBooked = false, pendingSync = false), requester().submit(basis(), picks))
        assertEquals(listOf("organizations/o1/holidayBookings/ID-1", "organizations/o1/holidayBookings/ID-2"), requested().map { it.path })
        assertTrue("written whole, never merged", requested().none { it.merge })
        val first = requested().first().fields
        assertEquals("pending", first["status"])
        assertEquals("TIMESTAMP(1797811200000)", first["startDate"])
        assertEquals("SERVER_TIME", first["createdAt"])
        assertEquals("uid-ann", first["updatedBy"])
        assertEquals(listOf("pending", "pending"), createdStatus)
        assertEquals(listOf("requested:ID-1:2026-12-14-2026-12-15:false", "requested:ID-2:2026-12-17-2026-12-17:false"), told)
    }

    @Test fun selfBookedLeaveIsApprovedAndTellsNobody() = runTest {
        assertEquals(LeaveRequestResult.Sent(selfBooked = true, pendingSync = false), requester().submit(basis(selfBooks = true), picks))
        assertEquals(listOf("approved", "approved"), createdStatus)
        assertEquals("uid-ann", requested().first().fields["approvedByUserId"])
        assertTrue(told.isEmpty())
    }

    @Test fun aDayAlreadyTakenIsRefusedAndNothingIsWritten() = runTest {
        refusal = "One or more selected days already have an annual leave booking or request."
        assertEquals(LeaveRequestResult.Refused(refusal!!), requester().submit(basis(), picks))
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    /**
     * Known issue #1227: whether a day is taken cannot be asked of leave that was not read, so with a signal nothing is sent.
     * Without one the request waits, and is checked against the server's leave before it is sent.
     */
    @Test fun leaveThatWasNotReadSendsNothingWithASignal() = runTest {
        val unread = basis().copy(leaveUnread = NotRead.WAITING)
        assertEquals(LeaveRequestResult.LeaveNotRead, requester().submit(unread, picks))
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
        online.value = false
        assertEquals(LeaveRequestResult.Sent(selfBooked = false, pendingSync = true), requester().submit(unread, picks))
    }

    @Test fun theAllowanceWarningNeverStopsTheRequest() = runTest {
        warning = "In Jan 2026 – Dec 2026 you have 0 days of annual leave left (after booked and pending), but this selection needs 2 days. You can still send it, and your line manager can allow it."
        assertEquals(LeaveRequestResult.Sent(selfBooked = false, pendingSync = false), requester().submit(basis(), picks))
        assertEquals(2, requested().size)
    }

    @Test fun withoutRangesNothingIsWritten() = runTest {
        rangesAnswer = false
        assertEquals(LeaveRequestResult.RulesUnavailable, requester().submit(basis(), picks))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aServerRefusalIsShownAndTellsNobody() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(LeaveRequestResult.Failed("Annual leave could not be booked. The server refused it."), requester().submit(basis(), picks))
        assertEquals(1, sink.batches.size)
        assertTrue(told.isEmpty())
    }

    /** A write that could not even start: its own words ("null cannot be cast…") are for developers. */
    @Test fun aWriteThatThrowsIsSaidInPlainWords() = runTest {
        sink.throwing = IllegalStateException("Invalid document reference. Document references must have an even number of segments")
        assertEquals(LeaveRequestResult.Failed("Annual leave could not be booked. Try again."), requester().submit(basis(), picks))
    }

    /**
     * Audit, 26 Dec: a request over several ranges was written one range at a time, so a connection lost in between left half of
     * it saved. Web writes one batch: all of it or none. The second range stops it, so the first is not there either.
     */
    @Test fun aRequestOverSeveralRangesIsSavedWholeOrNotAtAll() = runTest {
        sink.onUpdate = { path -> if (path.endsWith("/ID-2")) sink.answerAtOnce = Result.failure(Refusal("unavailable")) }
        assertEquals(LeaveRequestResult.Failed("Annual leave could not be booked. Check your connection and try again."), requester().submit(basis(), picks))
        assertEquals("nothing goes on its own", emptyList<Any>(), sink.sets)
        assertEquals(2, requested().size)
        assertTrue(told.toString(), told.isEmpty())
    }

    /** Known issue #1493 for the whole request: saved, its answer lost, and Firestore's second send refused. */
    @Test fun aRequestSavedWithItsAnswerLostIsSent() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals("not there: refused", LeaveRequestResult.Failed("Annual leave could not be booked. The server refused it."), requester().submit(basis(), picks))
        for (op in requested()) {
            sink.onServer[op.path] = JsonObject(op.fields.mapValues { (_, v) -> (v as? String)?.let(::JsonPrimitive) ?: JsonNull })
        }
        ids = 0
        assertEquals(LeaveRequestResult.Sent(selfBooked = false, pendingSync = false), requester().submit(basis(), picks))
        assertEquals(listOf("requested:ID-1:2026-12-14-2026-12-15:false", "requested:ID-2:2026-12-17-2026-12-17:false"), told)
    }

    @Test fun aSlowServerSettlesEveryRangesNotice() = runTest {
        sink.answerAtOnce = null
        val r = requester()
        val save = async { r.submit(basis(), picks) }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS + 1)
        testScheduler.runCurrent()
        assertEquals(LeaveRequestResult.Sent(selfBooked = false, pendingSync = true), save.await())
        sink.finish!!(null)
        testScheduler.runCurrent()
        assertEquals(
            listOf("requested:ID-1:2026-12-14-2026-12-15:true", "requested:ID-2:2026-12-17-2026-12-17:true", "settled:ID-1:o1:true", "settled:ID-2:o1:true"),
            told,
        )
    }

    @Test fun aQueueFileThatCannotBeWrittenIsAFailedSaveAndReleasesTheNotice() = runTest {
        online.value = false
        queueFile.full = true
        val result = requester().submit(basis(), listOf(LeavePick("2026-12-17", "AM")))
        assertEquals("the rulebook's words, never the phone's own", LeaveRequestResult.Failed(NOT_SAVED), result)
        assertTrue(store.entries.value.isEmpty())
        assertEquals(listOf("requested:ID-1:2026-12-17-2026-12-17:true", "settled:ID-1:o1:false"), told)
    }

    /** [requester] with the real queue of held notices on [noticeFile], as the app makes it; what would close the app goes to [crashes]. */
    private fun TestScope.withRealNotices(noticeFile: MemoryOutboxFile, crashes: MutableList<Throwable>): Pair<LeaveRequester, DeferredLeaveNoticeQueue> {
        val held = DeferredLeaveNoticeQueue(noticeFile, Dispatchers.Unconfined)
        val appScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, e -> crashes += e })
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val noReads = object : DocumentReader {
            override suspend fun serverThenCache(path: String): DocumentRead = error("nothing is sent here")
            override suspend fun serverOnly(path: String): DocumentRead = error("nothing is sent here")
        }
        val real = BookingLeaveNotices(engine, writer, noReads, { error("nothing is sent here") }, held, appScope) { "uid-ann" }
        return LeaveRequester(engine, writer, store, online, real, appScope, now = { 42L }, newId = { "ID-${++ids}" }) to held
    }

    private val keptOffline = LeaveRequestResult.Sent(selfBooked = false, pendingSync = true)

    /**
     * The same with the real queue of held notices, on the same phone: the notice is the last thing that fits, so both the request
     * and the notice's own dropping are refused. Nothing reaches the app, and with space again the same request is kept.
     */
    @Test fun aFullPhoneNeverClosesTheAppWithTheRealNotices() = runTest {
        online.value = false
        val noticeFile = MemoryOutboxFile()
        val crashes = mutableListOf<Throwable>()
        val (requester, held) = withRealNotices(noticeFile, crashes)
        noticeFile.onWrite = { noticeFile.full = true }
        queueFile.full = true
        assertEquals(LeaveRequestResult.Failed(NOT_SAVED), requester.submit(basis(), listOf(LeavePick("2026-12-17", "AM"))))
        testScheduler.runCurrent()
        assertTrue(crashes.toString(), crashes.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertEquals("the notices are what the file holds", DeferredLeaveNoticeQueue(MemoryOutboxFile(noticeFile.text)).all(), held.all())
        noticeFile.onWrite = {}
        noticeFile.full = false
        queueFile.full = false
        assertEquals(keptOffline, requester.submit(basis(), listOf(LeavePick("2026-12-17", "AM"))))
        assertEquals(1, store.entries.value.size)
        assertTrue(sink.written.isEmpty())
    }

    /** The approvers' notice cannot be held, though the request itself would fit: sent later nobody would be told, so it is not kept. */
    @Test fun aRequestWhoseNoticeCannotBeHeldIsNotKept() = runTest {
        online.value = false
        val noticeFile = MemoryOutboxFile()
        val crashes = mutableListOf<Throwable>()
        val (requester, held) = withRealNotices(noticeFile, crashes)
        assertEquals(keptOffline, requester.submit(basis(), listOf(LeavePick("2026-12-18", "AM"))))
        noticeFile.full = true
        assertEquals(LeaveRequestResult.Failed(NOT_SAVED), requester.submit(basis(), listOf(LeavePick("2026-12-17", "AM"))))
        testScheduler.runCurrent()
        assertTrue(crashes.toString(), crashes.isEmpty())
        assertEquals("only the first, with its notice", listOf(1, 1), listOf(store.entries.value.size, held.all().size))
        // A person who books their own leave has no approvers: nothing to hold, so nothing stops it.
        assertEquals(LeaveRequestResult.Sent(selfBooked = true, pendingSync = true), requester.submit(basis(selfBooks = true), listOf(LeavePick("2026-12-17", "AM"))))
        assertEquals(2, store.entries.value.size)
    }

    /** The first part is kept and the phone is full for the second: what was kept is named, the rest is not told as kept. */
    @Test fun aPhoneThatFillsUpHalfwayNamesWhatWasKept() = runTest {
        online.value = false
        queueFile.onWrite = { queueFile.full = true }
        val result = requester().submit(basis(), picks) as LeaveRequestResult.PartlySent
        assertEquals(LeaveRequestResult.Failed(NOT_SAVED), result.problem)
        assertEquals(setOf("2026-12-14", "2026-12-15"), result.savedDayKeys)
        assertEquals(1, store.entries.value.size)
    }

    @Test fun aSlowServerLeavesItPendingAndTheNoticeIsHeldBeforeTheLateAnswerIsPassedOn() = runTest {
        sink.answerAtOnce = null
        val held = CompletableDeferred<Unit>()
        holdRequested = held
        val r = requester()
        val save = async { r.submit(basis(), listOf(LeavePick("2026-12-17", "AM"))) }
        // The writer gives up waiting after FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS: Pending sync.
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS + 1)
        testScheduler.runCurrent()
        // The server answers while the notice is still being handed over: the answer waits for it.
        sink.finish!!(null)
        testScheduler.runCurrent()
        assertTrue(told.toString(), told.isEmpty())
        held.complete(Unit)
        assertEquals(LeaveRequestResult.Sent(selfBooked = false, pendingSync = true), save.await())
        testScheduler.runCurrent()
        assertEquals(listOf("requested:ID-1:2026-12-17-2026-12-17:true", "settled:ID-1:o1:true"), told)
    }

    @Test fun offlineARequestIsQueuedAndItsNoticeHeldFirst() = runTest {
        online.value = false
        assertEquals(LeaveRequestResult.Sent(selfBooked = false, pendingSync = true), requester().submit(basis(), listOf(LeavePick("2026-12-17", "AM"))))
        assertTrue(sink.written.isEmpty())
        val entry = store.entries.value.single()
        assertEquals(OutboxOperation.LEAVE_CREATE, entry.operation)
        assertEquals("annual_leave.request", entry.actionId)
        assertEquals("ID-1", entry.entityId)
        assertEquals("uid-ann", entry.userId)
        val payload = Json.decodeFromJsonElement(DocumentCreatePayload.serializer(), entry.payload)
        assertEquals("organizations/o1/holidayBookings/ID-1", payload.documentPath)
        assertEquals("holidayRequestCreateDocument", payload.builder)
        assertEquals(listOf("requested:ID-1:2026-12-17-2026-12-17:true"), told)
        assertEquals("held before the entry existed", 0, queuedWhenHeld)
    }

    @Test fun offlineAnOnlineOnlyRuleQueuesNothingAndTellsNobody() = runTest {
        online.value = false
        leaveOffline = "onlineOnly"
        assertEquals(LeaveRequestResult.OnlineOnly("Connect to the internet to change this"), requester().submit(basis(), picks))
        assertTrue(store.entries.value.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun thePreviewIsTheRulebooksFigures() = runTest {
        warning = "Over"
        val preview = requester().preview(basis(), listOf(LeavePick("2026-12-14", "FULL DAY"), LeavePick("2026-12-15", "AM")))!!
        assertEquals("1.5", preview.total)
        assertEquals(false, preview.oneDay)
        assertEquals("-0.5", preview.remainingAfter)
        assertTrue(preview.over)
        assertEquals("Over", preview.warning)
    }

    /**
     * 1.201.0, point 7: days of another leave year were taken off this year's days left. The figure is `leavePicksAfter`'s,
     * asked with exactly what `leaveRequestCheck` is, and today.
     */
    @Test fun daysOfNextYearAreTakenFromThatYear() = runTest {
        picksAfter = """{"hasAllowance":true,"text":"0.5 in Jan 2026 – Dec 2026, 24 in Jan 2027 – Dec 2027","over":false}"""
        val taken = JsonObject(mapOf("startDayKey" to JsonPrimitive("2026-12-01"), "endDayKey" to JsonPrimitive("2026-12-01"), "timeSlot" to JsonPrimitive("FULL DAY"), "status" to JsonPrimitive("approved")))
        val preview = requester().preview(basis().copy(records = listOf(taken)), listOf(LeavePick("2026-12-31", "FULL DAY"), LeavePick("2027-02-01", "AM")))!!
        assertEquals("0.5 in Jan 2026 – Dec 2026, 24 in Jan 2027 – Dec 2027" to false, preview.remainingAfter to preview.over)
        assertEquals(checksAsked.single() + ("todayKey" to JsonPrimitive("2026-12-14")), picksAfterAsked.single().toMap())
    }

    /** Without an allowance the rulebook's figure is the days taken, which this page does not show; no answer is no summary. */
    @Test fun withoutAnAllowanceNothingIsLeftToSay() = runTest {
        picksAfter = """{"hasAllowance":false,"text":"24.5","over":false}"""
        val pick = listOf(LeavePick("2026-12-14", "FULL DAY"))
        val preview = requester().preview(basis(), pick)!!
        assertEquals(listOf("1", null, false), listOf(preview.total, preview.remainingAfter, preview.over))
        picksAfter = null
        assertNull(requester().preview(basis(), pick))
    }

    /** What the message after a request says: one morning is half a day, not "1 day". */
    @Test fun aMorningIsHalfADayInTheMessage() = runTest {
        assertEquals("0.5 days", requester().daysText(listOf(LeavePick("2026-12-14", "AM"))))
        assertEquals("1 day", requester().daysText(listOf(LeavePick("2026-12-14", "FULL DAY"))))
    }

    @Test fun thePreviewShowsNoRemainingWhileTheBalanceLoads() = runTest {
        val preview = requester().preview(basis(balance = null), listOf(LeavePick("2026-12-14", "FULL DAY")))!!
        assertEquals("1", preview.total)
        assertEquals(true, preview.oneDay)
        assertNull(preview.remainingAfter)
    }

    private val session = Session("uid-ann", "ann@test.example", "o1", "TEST", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val annAccount = JsonObject(mapOf("id" to JsonPrimitive("uid-ann"), "firstName" to JsonPrimitive("Ann"), "surname" to JsonPrimitive("Lee")))
    private val annOperative = JsonObject(mapOf("id" to JsonPrimitive("OP-1"), "userId" to JsonPrimitive("uid-ann"), "firstName" to JsonPrimitive("Annie")))

    private suspend fun basisOf() = LeaveRequestBasis.of(
        engine = engine, session = session, todayKey = "2026-12-14", person = annAccount, roster = listOf(annAccount),
        operatives = listOf(annOperative), records = emptyList(), nonWorkingDayKeys = emptyList(), balanceBase = null, adjustments = null,
    )

    /** #235 review L3: the leave request notice's name is the rulebook's `leaveRequesterName`, given the person, the operatives and the roster. */
    @Test fun theRequesterNameIsTheRulebooksAnswer() = runTest {
        val basis = basisOf()!!
        assertEquals("Ann Lee", basis.requesterName)
        val asked = requesterNameAsked.single()
        assertEquals(annAccount, asked["user"])
        assertEquals(JsonArray(listOf(annOperative)), asked["operatives"])
        assertEquals(JsonArray(listOf(annAccount)), asked["roster"])
    }

    /** What a longer day is checked with: waits for a figure on its way, never for one that could not be read (web "Save change", iOS `leaveFiguresWaitMessage`). */
    @Test fun aLongerDayIsCheckedWithWhatIsKnown() {
        val base = mapOf<String, JsonElement>("onDayKey" to JsonPrimitive("2026-12-14"), "daysPerYear" to JsonPrimitive(25))
        val row = JsonObject(mapOf("days" to JsonPrimitive(2), "yearKey" to JsonPrimitive("2026-01-01"), "reason" to JsonPrimitive("Extra")))
        val read = LeaveAdjustments.Rows(listOf(row), failed = false)
        fun of(
            base: Map<String, JsonElement>? = null, adjustments: LeaveAdjustments? = read, unread: NotRead? = null, details: OwnDetailsRead? = null, pay: LeavePayRecord = LeavePayRecord.Off,
        ) = slotCheckBasis(details, unread, pay, base, adjustments, listOf("2026-12-25"))
        fun with(rows: List<JsonObject>) = SlotCheckBasis.Known(leaveCheckBalance(base, rows, listOf("2026-12-25"))!!)
        assertEquals(with(listOf(row)), of(base))
        assertEquals("the pay record or the settings", SlotCheckBasis.Loading, of(null))
        assertEquals("the adjustments", SlotCheckBasis.Loading, of(base, LeaveAdjustments.Loading))
        assertEquals("the leave", SlotCheckBasis.Loading, of(base, unread = NotRead.WAITING))
        assertEquals("the leave was refused", with(listOf(row)), of(base, unread = NotRead.FAILED))
        assertEquals("refused adjustments", with(emptyList()), of(base, LeaveAdjustments.Rows(emptyList(), failed = true)))
        assertEquals("no answer in time", SlotCheckBasis.Loading, of(base, LeaveAdjustments.Rows(emptyList(), failed = true, timedOut = true)))
        assertEquals("a refused pay record", with(listOf(row)), of(base, pay = LeavePayRecord.Unread))
        assertEquals("one with no answer in time", SlotCheckBasis.Loading, of(base, pay = LeavePayRecord.On(null, read = false, timedOut = true)))
        assertEquals(SlotCheckBasis.SettingsNotRead, of(null, details = OwnDetailsRead(MemberDetailsHere.Failed)))
        assertEquals(SlotCheckBasis.Loading, of(null, details = OwnDetailsRead(MemberDetailsHere.Failed, toCheck = MemberDetailsHere.Loading)))
        assertEquals("a silent rulebook", SlotCheckBasis.RulesUnavailable, of(null, details = OwnDetailsRead(MemberDetailsHere.Failed, noRules = true)))
    }

    /**
     * #235 review L3: without a `leaveRequesterName` answer there is no basis, so Book time off shows "Couldn't load the
     * rules — try again" (`AnnualLeaveViewModel` `bookUnavailable = request == null`, `R.string.engine_failed`) and
     * nothing can be sent; no name is guessed.
     */
    @Test fun withoutARequesterNameAnswerBookTimeOffHasNoBasis() = runTest {
        requesterNameAnswer = false
        assertNull(basisOf())
        assertTrue(sink.written.isEmpty())
    }

    private companion object {
        /** `LATE_REFUSAL_MESSAGE`, as the pack answers it (core/rulebook ScheduleWizardRulesTest). */
        const val NOT_SAVED = "This change couldn't be saved. Please check the booking and try again."
    }
}
