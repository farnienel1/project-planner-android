package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LookBy
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.OvertimeReadState
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text

/**
 * The overtime page and its writes (wave 5 slice 3, parity A68) against the rulebook's own answers
 * ([OvertimeCanned]). Nothing here decides a rule: the tests check that each write is the builder's answer, written
 * where and how iOS `FirebaseBackend+Overtime.swift` writes it (one batch for Send, one transaction for Return, server
 * times, write metadata or none), that the notices go to the rulebook's recipients with its words, and that no answer
 * writes nothing.
 */
class OvertimeWorkTest {
    private val zone = "Europe/London"
    private val start = "2026-11-26"
    private val end = "2026-12-25"

    private val userDocs = mapOf(
        "sam" to """{"email":"sam@test.example","firstName":"Sam","lastName":"Smith","role":"operative","employmentType":"paye","assignedManagerUserIds":["lee"],"isActive":true,"organizationId":"o1"}""",
        "lee" to """{"email":"lee@test.example","firstName":"Lee","lastName":"Jones","role":"manager","isActive":true,"organizationId":"o1"}""",
        "ann" to """{"email":"ann@test.example","firstName":"Ann","lastName":"Admin","role":"admin","isActive":true,"organizationId":"o1"}""",
    ).mapValues { Json.parseToJsonElement(it.value).jsonObject }

    private fun booking(id: String, day: Long, startTime: String, endTime: String) = StoredDocument(id, Json.parseToJsonElement(
        """{"operativeId":"sam","projectId":"j1","date":{"seconds":$day,"nanoseconds":0},"timeSlot":"CUSTOM_HOURS","workStartTime":"$startTime","workEndTime":"$endTime","status":"Confirmed","bookedBy":"lee"}""",
    ).jsonObject)

    /** Mon 7 Dec 07:30–19:00 (overtime after the working day: a ✕ trims it). */
    private val b1 = booking("b1", 1796601600, "07:30", "19:00")
    /** Sun 6 Dec 08:00–12:00 (all overtime: a ✕ removes the booking). */
    private val b2 = booking("b2", 1796515200, "08:00", "12:00")
    private val job = StoredDocument("j1", Json.parseToJsonElement("""{"id":"j1","jobNumber":"P-1","siteName":"Acme House"}""").jsonObject)

    /** Pending, sent before b1 changed (its line's fingerprint is 07:30–18:00). Made by `overtimeRequestWriteFields`. */
    private val r0 = StoredDocument("r0", Json.parseToJsonElement(
        """{"userId":"sam","rangeStart":"2026-11-26","rangeEnd":"2026-12-25","status":"pending","lines":[{"bookingId":"b1","collection":"bookings","dayKey":"2026-12-07","jobId":"j1","fingerprint":"2026-12-07|CUSTOM HOURS|07:30|18:00|||confirmed","action":"keep","proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":false,"overtimeHoursBefore":3,"overtimeHoursAfter":3}],"createdAt":{"seconds":1765440000,"nanoseconds":0}}""",
    ).jsonObject)

    /** Pending: b1 kept, b2 not worked (an all-overtime day). Made by `overtimeRequestWriteFields`. */
    private val r1 = StoredDocument("r1", Json.parseToJsonElement(
        """{"userId":"sam","rangeStart":"2026-11-26","rangeEnd":"2026-12-25","status":"pending","lines":[{"bookingId":"b1","collection":"bookings","dayKey":"2026-12-07","jobId":"j1","fingerprint":"2026-12-07|CUSTOM HOURS|07:30|19:00|||confirmed","action":"keep","proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":false,"overtimeHoursBefore":4.5,"overtimeHoursAfter":4.5},{"bookingId":"b2","collection":"bookings","dayKey":"2026-12-06","jobId":"j1","fingerprint":"2026-12-06|CUSTOM HOURS|08:00|12:00|||confirmed","action":"strike","proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":true,"overtimeHoursBefore":8,"overtimeHoursAfter":0}],"createdAt":{"seconds":1765440000,"nanoseconds":0}}""",
    ).jsonObject)

    private object NoListener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private class World(val engine: RulebookEngine, val session: Session, val roster: List<JsonObject>)

    private suspend fun world(uid: String, engine: RulebookEngine = OvertimeCanned.engine()): World {
        val roster = engine.parseUsers(userDocs.map { (id, data) -> StoredDocument(id, data) }, null, zone)!!
        val user = roster.first { it.text("id") == uid }
        return World(engine, Session(uid, user.text("email"), "o1", "TEST Electrical", zone, "operative", user, userDocs.getValue(uid)), roster)
    }

    private fun rows(vararg docs: StoredDocument) = PlannedRows(docs.toList(), fromCache = false, failedSources = 0)

    /** The page as [OvertimeWork.build] makes it from the listeners' documents. */
    private suspend fun page(w: World, personId: String, requests: List<StoredDocument>, reports: List<StoredDocument> = emptyList(), bookings: List<StoredDocument> = listOf(b1, b2)): OvertimePage =
        (load(w, personId, requests, reports, bookings) as PayLoad.Ready).value

    private suspend fun load(
        w: World, personId: String, requests: List<StoredDocument>, reports: List<StoredDocument> = emptyList(), bookings: List<StoredDocument> = listOf(b1, b2),
        labour: PlannedRows = rows(*bookings.toTypedArray()), site: PlannedRows = rows(),
        /** What the saved reports are checked against: made of what the page read. */
        evidence: (ReportEvidence) -> ReportEvidence = { it },
    ): PayLoad<OvertimePage> {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val org = OrganizationData(w.engine, NoListener, w.session, flowOf(null), flowOf(emptyList()), scope)
        val pay = PayData(w.engine, org, NoListener, w.session, scope)
        val work = OvertimeWork(w.engine, pay, org, NoListener, w.session, nowMs = { NOW })
        val base = PayData.Base(
            nowIso = "2026-12-11T10:00:00.000Z", today = "2026-12-11", organization = JsonObject(emptyMap()), organizationLoaded = true,
            currency = "GBP", invoicing = JsonObject(emptyMap()), run = PayRun(start, end, ""), role = JsonObject(emptyMap()),
            timesheetViewer = JsonObject(emptyMap()), users = w.roster, members = w.roster, operatives = emptyList(), bookingPlan = listOf(PlannedQuery.All("bookings")), offline = false,
        )
        val person = w.roster.first { it.text("id") == personId }
        val viewer = JsonObject(mapOf(
            "role" to w.engine.taskViewerRole(w.session.userDocument)!!,
            "toggles" to JsonObject(mapOf("projects" to JsonPrimitive(false), "smallWorks" to JsonPrimitive(false))),
            "uid" to JsonPrimitive(w.session.uid),
            "ids" to JsonArray(listOf(JsonPrimitive(w.session.uid))),
            "email" to JsonPrimitive(w.session.email!!),
        ))
        val shell = OvertimePage(personId, person.text("displayName")!!, true, personId == w.session.uid, start, end, "26 Nov – 25 Dec")
        val jobs = listOf(JsonObject(mapOf("id" to JsonPrimitive("j1"), "jobNumber" to JsonPrimitive("P-1"), "siteName" to JsonPrimitive("Acme House"))))
        val built = work.build(
            base, shell, person, listOf(personId),
            listOf(labour, site, rows(*requests.toTypedArray()), rows(), rows(*reports.toTypedArray())),
            PayData.ReportBasis(OvertimeReadState.Read, OvertimeReadState.Read), jobs, emptyList(), viewer, "Total overtime", "There is no overtime in this range.", offline = false,
        )
        return work.checked(if (built !is PayLoad.Ready) built else PayLoad.Ready(built.value.let { it.copy(page = it.page.copy(evidence = evidence(it.page.evidence))) }, built.offline, built.unread))
    }

    private class Writes(val sink: FakeSink, val actions: OvertimeActions)

    /** [engine], with every line of the range finished: whether a report may be made then hangs on the saved ones only. */
    private fun finished(engine: RulebookEngine): RulebookEngine = object : RulebookEngine by engine {
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            if (function == "overtimeGenerateReady") RuleAnswer.Value(OvertimeCanned.generateReady(args)) else engine.call(function, args, memo)
    }

    /** [saved]: this person's reports as the server has them when one is generated; null: it does not answer. */
    private fun actions(
        w: World, online: Boolean = true, engine: RulebookEngine = w.engine, late: (LateReason) -> Unit = {}, signedIn: () -> String? = { w.session.uid },
        unconfirmed: (String) -> Unit = {},
        saved: () -> List<StoredDocument>? = { emptyList() },
    ): Writes {
        val sink = FakeSink()
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        var id = 0
        var notice = 0
        val actions = OvertimeActions(
            finished(engine), w.session, writer,
            NewRecordSaver(engine, writer, CoroutineScope(Dispatchers.Unconfined), newId = { "new-${++id}" }), OfflineGate(engine), MutableStateFlow(online),
            nowMs = { NOW }, newId = { "new-${++id}" }, newNoticeId = { "NOTICE-${++notice}" }, savedReports = { _, _ -> saved() },
            late = late, lateUnconfirmed = unconfirmed, signedInUid = signedIn, afterwards = CoroutineScope(Dispatchers.Unconfined),
        )
        return Writes(sink, actions)
    }

    private fun choice(mark: String) = JsonObject(mapOf("mark" to JsonPrimitive(mark), "edit" to JsonNull))

    // MARK: - The page

    @Test fun thePersonsOwnLinesAreRequestsWithALineManager() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        assertEquals(listOf("b1", "b2"), p.lines.map { it.bookingId }.sorted())
        assertTrue(p.lines.all { it.mode == OvertimeWork.REQUEST })
        assertTrue(p.hasLineManager)
        assertFalse(p.canDecide)
        assertTrue(p.pending.isEmpty())
    }

    @Test fun theLineManagerSeesThePendingRequestAndMayDecide() = runTest {
        val w = world("lee")
        val p = page(w, "sam", listOf(r1))
        assertTrue(p.canDecide)
        assertTrue(p.lines.all { it.mode == OvertimeWork.NONE })
        val card = p.pending.single()
        assertEquals("r1", card.id)
        assertEquals(listOf("b1", "b2"), card.lines.map { it.bookingId })
        assertTrue(card.lines.all { it.theirs && !it.stale })
        assertTrue(card.skipBookingIds.isEmpty())
    }

    /** P769: every line says its day, times and working day, and every line of a request what it asks, in the rulebook's words. */
    @Test fun everyLineCarriesTheRulebooksWords() = runTest {
        val w = world("lee")
        val p = page(w, "sam", listOf(r1))
        assertEquals(setOf("detail of b1, slot words of CUSTOM_HOURS", "detail of b2, slot words of CUSTOM_HOURS"), p.lines.map { it.detail }.toSet())
        assertEquals(listOf("b1 asks to keep", "b2 asks to strike"), p.pending.single().lines.map { it.text })
    }

    /** 1.194.2: overtime before and after the working day, a line each, under the person's line and in their line manager's review. */
    @Test fun aLineAndItsRequestListTheParts() = runTest {
        val asked = mutableListOf<JsonObject>()
        val given = mapOf<String, (JsonArray) -> JsonElement>(
            "overtimePartLines" to { a -> if (a[0].jsonObject.text("text") == "3h × 1.5 = 4.5h") JsonArray(listOf(JsonPrimitive("before"), JsonPrimitive("after"))) else JsonArray(emptyList()) },
            "overtimeRequestPartLines" to { a ->
                asked += a[0].jsonObject
                JsonArray(listOf(JsonPrimitive("asked of ${a[0].jsonObject.getValue("line").jsonObject.text("bookingId")}")))
            },
        )
        val p = page(world("lee", OvertimeCanned.engine(given = given)), "sam", listOf(r1))
        assertEquals("one line, one total, whatever its parts", mapOf("b1" to listOf("before", "after"), "b2" to emptyList()), p.lines.associate { it.bookingId to it.parts })
        assertEquals(listOf(listOf("asked of b1"), listOf("asked of b2")), p.pending.single().lines.map { it.parts })
        assertEquals("with its own booking and the company's zone", listOf("b1" to zone, "b2" to zone), asked.map { it.getValue("booking").jsonObject.text("id") to it.text("timeZone") })
        // Their bookings are gone: a line that is left out lists nothing, and nothing is asked about it.
        asked.clear()
        val gone = page(world("lee", OvertimeCanned.engine(given = given + nothingBooked)), "sam", listOf(r1), bookings = emptyList())
        assertEquals(listOf(emptyList<String>(), emptyList()), gone.pending.single().lines.map { it.parts })
        assertTrue(asked.isEmpty())
    }

    @Test fun noWordsNoPage() = runTest {
        for (function in listOf("overtimePartLines", "overtimeRequestPartLines", "overtimeLineDetailText", "bookingShiftLabel", "overtimeRequestLineText", "overtimePendingRequests", "formatOverviewHours")) {
            val w = world("lee", OvertimeCanned.engine(silent = setOf(function)))
            assertEquals(function, PayLoad.RulesUnavailable, load(w, "sam", listOf(r1)))
        }
    }

    /** The total is written by the rulebook (`formatOverviewHours`; its own answers, node): 1.005 is "1", not "1.01". */
    @Test fun theTotalIsWrittenByTheRulebook() = runTest {
        assertEquals("12.5h", page(world("sam"), "sam", emptyList()).totalText)
        for ((total, text) in listOf(22.125 to "22.13", 22.135 to "22.14", 1.005 to "1")) {
            val given = mapOf<String, (JsonArray) -> JsonElement>(
                "overtimeLinesTotal" to { JsonPrimitive(total) },
                "formatOverviewHours" to { a -> JsonPrimitive(if (a[0] == JsonPrimitive(total)) text else "not asked about the total: $a") },
            )
            assertEquals("${text}h", page(world("sam", OvertimeCanned.engine(given = given)), "sam", emptyList()).totalText)
        }
    }

    // MARK: - A request whose bookings are gone (P97, known issue #72 (8))

    /** The rulebook's answers when nothing is booked: no lines, and a Return that leaves every line of the request out. */
    private val nothingBooked = mapOf<String, (JsonArray) -> JsonElement>(
        "payeOvertimeLines" to { JsonArray(emptyList()) },
        "overtimeLinesTotal" to { JsonPrimitive(0) },
        "overtimeReturnReady" to { Json.parseToJsonElement("""{"ready":true,"undecidedCount":0,"message":null}""") },
        "overtimeReturnWrites" to {
            Json.parseToJsonElement(
                """{"ok":true,"bookingWrites":[],"bookingDeletes":[],"reviewWrites":[],"message":"Returned 0 lines. 2 bookings you can't read left out.",
                    "requestFields":{"status":"approved","decisions":{},"decidedBy":"lee","appliedBookingIds":[],"droppedBookingIds":["b1","b2"],
                    "staleBookingIds":[],"deletedBookingIds":[]}}""",
            )
        },
    )

    @Test fun aRequestWhoseBookingsWereAllDeletedHasItsCardAndIsReturned() = runTest {
        val w = world("lee", OvertimeCanned.engine(given = nothingBooked))
        val p = page(w, "sam", listOf(r1), bookings = emptyList())
        assertTrue(p.lines.isEmpty())
        val card = OvertimeChoices(w.engine).view(p, JsonObject(emptyMap()), JsonObject(emptyMap()))!!.cards.single()
        assertEquals("Overtime request · 26 Nov – 25 Dec", card.card.title)
        assertEquals(listOf("b1 asks to keep", "b2 asks to strike"), card.lines.map { it.item.text })
        assertTrue("nothing to mark", card.lines.all { it.look == null })
        assertEquals(setOf("Can't read this booking — it is left out of this Return."), card.lines.map { it.note }.toSet())
        assertEquals("left out, so they do not block the Return", listOf("b1", "b2"), card.card.skipBookingIds)
        assertTrue(card.ready)

        val writes = actions(w)
        writes.sink.docs["organizations/o1/overtimeRequests/r1"] = r1.data
        // The security rules refuse a line manager a booking that is not there.
        writes.sink.refusesMissingRead = { "/bookings/" in it }
        assertEquals(OvertimeWriteResult.Saved("Returned 0 lines. 2 bookings you can't read left out."), writes.actions.returnRequest(p, "r1", card.decisions))
        assertTrue("no booking, review or tombstone", writes.sink.committed.all { it.isEmpty() })
        val (path, fields) = writes.sink.committedUpdates.single()
        assertEquals("organizations/o1/overtimeRequests/r1", path)
        assertEquals(listOf("approved", "SERVER_TIME", listOf("b1", "b2")), listOf("status", "decidedAt", "droppedBookingIds").map { fields[it] })
        assertEquals(listOf("sam"), writes.sink.sets.filter { it.first.contains("/notifications/") }.map { it.second["userId"] })
    }

    @Test fun thePersonCanWithdrawARequestWhoseBookingsWereAllDeleted() = runTest {
        val w = world("sam", OvertimeCanned.engine(given = nothingBooked))
        val p = page(w, "sam", listOf(r1), bookings = emptyList())
        assertTrue(p.lines.isEmpty())
        // The page has a Withdraw button for each of these.
        assertEquals(listOf("r1" to "26 Nov – 25 Dec"), p.pending.map { it.id to it.rangeTitle })
        val writes = actions(w)
        assertEquals(OvertimeWriteResult.Saved(), writes.actions.withdraw(p, "r1"))
        assertEquals("withdrawn", writes.sink.written.single().second["status"])
    }

    /** Known issue #1410: bookings nobody had read were "There is no overtime in this range". */
    @Test fun noLinesIsNoOvertimeOnlyOnceTheBookingsWereRead() = runTest {
        val w = world("sam", OvertimeCanned.engine(given = nothingBooked))
        val none = emptyList<StoredDocument>()
        suspend fun unread(labour: PlannedRows, site: PlannedRows = rows()) = (load(w, "sam", listOf(r1), labour = labour, site = site) as PayLoad.Ready).unread
        assertNull("the server says there is none", unread(rows()))
        assertEquals(NotRead.WAITING, unread(PlannedRows(none, fromCache = true, failedSources = 0)))
        assertEquals(NotRead.FAILED, unread(PlannedRows(none, fromCache = true, failedSources = 1)))
        assertEquals("their site days", NotRead.WAITING, unread(rows(), PlannedRows(none, fromCache = true, failedSources = 0)))
        // Row 1763: other pages keep some days of theirs on this phone, which says nothing of this range.
        val kept = listOf(b1)
        assertEquals(NotRead.WAITING, unread(PlannedRows(kept, fromCache = true, failedSources = 0)))
        assertEquals(NotRead.FAILED, unread(PlannedRows(kept, fromCache = true, failedSources = 1)))
        assertNull("the server says there is none in the range", unread(rows(b1)))
        // 1.190.0: a booking on a day no calendar has may be in the range or not.
        assertEquals(NotRead.FAILED, unread(rows(), rows(StoredDocument("odd", figuresObj("userId" to "sam", "date" to ODD_DATE)))))
    }

    /** Which requests wait, and in what order, is the rulebook's answer for the page's own days. */
    @Test fun theCardsAreTheRulebooksForThePagesDays() = runTest {
        val asked = mutableListOf<JsonArray>()
        val w = world("lee", OvertimeCanned.engine(given = nothingBooked + ("overtimePendingRequests" to { a: JsonArray -> asked.add(a); JsonArray((a[0] as JsonArray).reversed()) })))
        val p = page(w, "sam", listOf(r1, r0), bookings = emptyList())
        assertEquals(listOf("r0", "r1"), p.pending.map { it.id })
        assertEquals(listOf(Json.parseToJsonElement("""{"start":"$start","end":"$end"}""")), asked.map { it[1] })
        assertEquals(listOf("r1", "r0"), (asked.single()[0] as JsonArray).map { it.jsonObject.text("id") })
    }

    // MARK: - Choices

    @Test fun choicesFollowTheRulebookAndSendIsReadyOnceEveryLineIsMarked() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val model = OvertimeChoices(w.engine)
        val first = model.view(p, JsonObject(emptyMap()), JsonObject(emptyMap()))!!
        assertFalse(first.submit!!.ready)
        assertNotNull(first.submit!!.message)
        val l1 = p.lines.first { it.bookingId == "b1" }
        val l2 = p.lines.first { it.bookingId == "b2" }
        val ticked = (model.tick(l1, JsonObject(emptyMap())) as OvertimeChoiceStep.Updated).choices
        // A red ✕ on an all-overtime day asks first (`OVERTIME_DELETE_WARNING`).
        val confirm = model.cross(p, l2, ticked) as OvertimeChoiceStep.Confirm
        assertEquals("Remove this booking?", confirm.warning.text("title"))
        val ready = model.view(p, confirm.choices, JsonObject(emptyMap()))!!
        assertTrue(ready.submit!!.ready)
        val crossed = ready.lines.first { it.item.bookingId == "b2" }
        assertTrue(crossed.struck)
        assertTrue(crossed.unsent)
        // A ✕ that trims needs no warning.
        assertTrue(model.cross(p, l1, JsonObject(emptyMap())) is OvertimeChoiceStep.Updated)
    }

    // MARK: - Send for approval

    @Test fun sendWritesTheRequestInOneBatchThenTellsTheLineManagerAndAdmins() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val choices = JsonObject(mapOf("b1" to choice("tick"), "b2" to choice("cross")))
        val writes = actions(w)
        val result = writes.actions.send(p, choices, null)
        assertEquals(OvertimeWriteResult.Saved(documentId = "new-1"), result)
        val batch = writes.sink.batches.single()
        val create = batch.single() as SinkOp.SetDoc
        assertEquals("organizations/o1/overtimeRequests/new-1", create.path)
        assertFalse(create.merge)
        assertEquals("sam", create.fields["userId"])
        assertEquals("pending", create.fields["status"])
        assertEquals("SERVER_TIME", create.fields["createdAt"])
        assertEquals("android", create.fields["updatedFrom"])
        assertEquals(2, (create.fields["lines"] as List<*>).size)
        // `overtimeRequestRecipients`: the line manager and the admin; words `overtimeRequestSubmittedMessage`.
        val notices = writes.sink.sets.filter { it.first.contains("/notifications/") }
        assertEquals(listOf("organizations/o1/notifications/NOTICE-1", "organizations/o1/notifications/NOTICE-2"), notices.map { it.first })
        assertEquals(listOf("lee", "ann"), notices.map { it.second["userId"] })
        val first = notices.first().second
        assertEquals("overtime_request_submitted", first["type"])
        assertEquals("Overtime request from Sam Smith", first["title"])
        assertEquals("new-1", first["relatedId"])
        assertEquals("sam", first["deepLinkUserId"])
        assertEquals("sam", first["actorUserId"])
        assertEquals("2026-11-26", first["dayKey"])
        assertEquals("SERVER_TIME", first["createdAt"])
        assertNull(first["updatedFrom"])
    }

    /**
     * No answer in time: "Pending sync", and the managers hear of the request once the server has it, never of one it refused: then the
     * person does. Fails without the cure: they were told at once, and a refusal was told to nobody.
     */
    @Test fun theManagersHearOfASlowRequestOnlyOnceTheServerHasIt() = runTest {
        val w = world("sam", OvertimeCanned.engine(given = listOf("newRecordSaveOutcome", "editOfMissingDocumentIsRefused", "serverErrorReason").associateWith { cannedWriteRules.getValue(it) }))
        val p = page(w, "sam", emptyList())
        val choices = JsonObject(mapOf("b1" to choice("tick"), "b2" to choice("cross")))
        val refusal = Refusal("permission-denied", "NOT ALLOWED")
        for (case in listOf("yes", "no", "stored, its answer lost", "yes, somebody else signed in", "refused, and cannot be looked for")) {
            val heard = mutableListOf<LateReason>()
            val unconfirmed = mutableListOf<String>()
            var signedIn = "sam"
            val writes = actions(w, late = { heard += it }, signedIn = { signedIn }, unconfirmed = { unconfirmed += it })
            fun told() = writes.sink.sets.filter { it.first.contains("/notifications/") }.map { it.second["userId"] }
            writes.sink.answerAtOnce = null
            assertEquals(OvertimeWriteResult.PendingSync, writes.actions.send(p, choices, null))
            assertEquals(case, emptyList<Any?>(), told())
            writes.sink.answerAtOnce = Result.success(Unit)
            if (case.startsWith("stored")) writes.sink.onServer["organizations/o1/overtimeRequests/new-1"] = JsonObject(mapOf("userId" to JsonPrimitive("sam")))
            if (case.endsWith("signed in")) signedIn = "lee"
            if (case.endsWith("looked for")) writes.sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
            writes.sink.finish!!(if (case.startsWith("yes")) null else refusal)
            assertEquals(case, if (case == "yes" || case.startsWith("stored")) listOf("lee", "ann") else emptyList(), told())
            assertEquals(case, if (case == "no") listOf(LateReason.Words("The server refused it.", "Overtime request · 26 Nov – 25 Dec")) else emptyList(), heard)
            assertEquals(case, if (case.endsWith("looked for")) listOf("Overtime request · 26 Nov – 25 Dec") else emptyList(), unconfirmed)
        }
    }

    @Test fun sendWithdrawsTheRequestItReplacesInTheSameBatch() = runTest {
        val w = world("sam")
        val p = page(w, "sam", listOf(r0))
        assertEquals("changedSinceRequest", p.lines.first { it.bookingId == "b1" }.line.text("state"))
        val choices = JsonObject(mapOf("b1" to choice("tick"), "b2" to choice("tick")))
        // The same request and marks the emulator test sends: the rulebook says Send is ready.
        assertTrue(OvertimeChoices(w.engine).view(p, choices, JsonObject(emptyMap()))!!.submit!!.ready)
        val writes = actions(w)
        assertEquals(OvertimeWriteResult.Saved(documentId = "new-1"), writes.actions.send(p, choices, null))
        val batch = writes.sink.batches.single()
        val withdraw = batch.first() as SinkOp.UpdateDoc
        assertEquals("organizations/o1/overtimeRequests/r0", withdraw.path)
        assertEquals("withdrawn", withdraw.fields["status"])
        assertEquals("SERVER_TIME", withdraw.fields["withdrawnAt"])
        assertEquals("sam", withdraw.fields["updatedBy"])
        val created = batch.last() as SinkOp.SetDoc
        assertEquals("organizations/o1/overtimeRequests/new-1", created.path)
        assertEquals(2, (created.fields["lines"] as List<*>).size)
    }

    @Test fun nothingMarkedSendsNothing() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val writes = actions(w)
        assertTrue(writes.actions.send(p, JsonObject(emptyMap()), "Mark every line") is OvertimeWriteResult.Refused)
        assertTrue(writes.sink.written.isEmpty())
    }

    @Test fun offlineSendIsOnlineOnly() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val writes = actions(w, online = false)
        val result = writes.actions.send(p, JsonObject(mapOf("b1" to choice("tick"), "b2" to choice("tick"))), null)
        assertTrue(result is OvertimeWriteResult.OnlineOnly)
        assertTrue(writes.sink.written.isEmpty())
    }

    // MARK: - Withdraw

    @Test fun withdrawIsTheBuildersStatusWithTheServerTime() = runTest {
        val w = world("sam")
        val p = page(w, "sam", listOf(r1))
        val writes = actions(w)
        assertEquals(OvertimeWriteResult.Saved(), writes.actions.withdraw(p, "r1"))
        val (path, fields) = writes.sink.written.single()
        assertEquals("organizations/o1/overtimeRequests/r1", path)
        assertEquals(setOf("status", "withdrawnAt", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("withdrawn", fields["status"])
    }

    // MARK: - Return overtime

    private fun stored(w: Writes) {
        w.sink.docs["organizations/o1/overtimeRequests/r1"] = r1.data
        w.sink.docs["organizations/o1/bookings/b1"] = b1.data
        w.sink.docs["organizations/o1/bookings/b2"] = b2.data
    }

    @Test fun returnWritesEverythingInOneTransactionThenTellsThePerson() = runTest {
        val w = world("lee")
        val p = page(w, "sam", listOf(r1))
        val model = OvertimeChoices(w.engine)
        var choices = JsonObject(emptyMap())
        choices = model.decide(choices, "b1", "tick")!!
        choices = model.decide(choices, "b2", "tick")!!
        val card = model.view(p, JsonObject(emptyMap()), choices)!!.cards.single()
        assertTrue(card.ready)
        val writes = actions(w)
        stored(writes)
        val result = writes.actions.returnRequest(p, "r1", card.decisions)
        assertTrue(result is OvertimeWriteResult.Saved)
        // Two reads first (each booking), then the Return itself.
        assertEquals(3, writes.sink.transactionRuns)
        val tx = writes.sink.committed.last().toMap()
        // The approved red ✕ on the all-overtime day: the booking deleted and its tombstone naming the request.
        assertTrue(tx.containsKey("organizations/o1/bookings/b2") && tx["organizations/o1/bookings/b2"] == null)
        val tombstone = tx.getValue("organizations/o1/deletedBookings/b2")!!
        assertEquals("r1", tombstone["overtimeRequestId"])
        assertEquals("SERVER_TIME", tombstone["deletedAt"])
        assertEquals("android", tombstone["deletedFrom"])
        assertNull(tombstone["updatedBy"])
        val review = tx.getValue("organizations/o1/overtimeReviews/sam_b1")!!
        assertEquals("SERVER_TIME", review["reviewedAt"])
        assertEquals("lee", review["reviewedBy"])
        assertEquals("r1", review["requestId"])
        // The request is a partial update in the same commit.
        val request = writes.sink.committedUpdates.last { it.first == "organizations/o1/overtimeRequests/r1" }.second
        assertEquals("approved", request["status"])
        assertEquals("lee", request["decidedBy"])
        assertEquals("SERVER_TIME", request["decidedAt"])
        // `overtimeReturnedRecipients` → the person; `overtimeReturnedMessage` with the line manager's name.
        val notice = writes.sink.sets.single { it.first.contains("/notifications/") }.second
        assertEquals("sam", notice["userId"])
        assertEquals("overtime_request_reviewed", notice["type"])
        assertEquals("r1", notice["relatedId"])
        assertTrue((notice["message"] as String).contains("Lee Jones"))
    }

    /** Lee's Return of both lines of [r1]. Runs 1 and 2 look at each booking, run 3 is the Return itself; [before] is called before each. */
    private suspend fun returned(decisions: JsonObject? = null, given: Map<String, (JsonArray) -> JsonElement> = emptyMap(), before: (sink: FakeSink, run: Int) -> Unit): Pair<Writes, OvertimeWriteResult> {
        val w = world("lee", OvertimeCanned.engine(given = given))
        val p = page(w, "sam", listOf(r1))
        val writes = actions(w)
        stored(writes)
        // A booking that is gone may no longer be read.
        writes.sink.refusesMissingRead = { "/bookings/" in it }
        writes.sink.keepsMaps = true
        writes.sink.beforeTransaction = { run -> before(writes.sink, run) }
        val approve = JsonObject(mapOf("action" to JsonPrimitive("approve")))
        return writes to writes.actions.returnRequest(p, "r1", decisions ?: JsonObject(mapOf("b1" to approve, "b2" to approve)))
    }

    /**
     * The server has the Return and only its answer was lost, so Firestore runs the transaction again: the request is decided and b2
     * is gone. Fails without the fix: the line manager was told that it was not saved, and Sam was never told that it is back.
     */
    @Test fun aReturnWhoseAnswerWasLostIsReturnedAndThePersonIsTold() = runTest {
        val asUsual = returned { _, _ -> }.second
        assertTrue(asUsual is OvertimeWriteResult.Saved)
        val (writes, result) = returned { sink, run -> if (run == 3) sink.lostReplies += null }
        assertEquals("the same words as when the answer comes", asUsual, result)
        assertEquals(4, writes.sink.transactionRuns)
        assertEquals("written once", 1, writes.sink.committedUpdates.count { it.first == "organizations/o1/overtimeRequests/r1" })
        val notice = writes.sink.sets.single { it.first.contains("/notifications/") }.second
        assertEquals("sam" to "overtime_request_reviewed", notice["userId"] to notice["type"])
    }

    /** Ann returned it while Lee's was on its way: Lee's was not saved, and Sam does not hear of it from Lee. */
    @Test fun aReturnSomebodyElseMadeMeanwhileIsNotOurs() = runTest {
        val (writes, result) = returned { sink, run ->
            if (run == 3) sink.clashes = 1
            if (run == 4) sink.docs["organizations/o1/overtimeRequests/r1"] = JsonObject(r1.data + mapOf("status" to JsonPrimitive("approved"), "decidedBy" to JsonPrimitive("ann")))
        }
        assertFalse(result is OvertimeWriteResult.Saved)
        assertTrue(writes.sink.committedUpdates.isEmpty())
        assertTrue(writes.sink.sets.none { it.first.contains("/notifications/") })
    }

    /** Lee returned it on a second device meanwhile, with another decision on a line: that one stands, and this press was not saved. */
    @Test fun aReturnWithAnotherDecisionByTheSameManagerIsNotOurs() = runTest {
        val strike = JsonObject(mapOf("action" to JsonPrimitive("strike")))
        val (writes, result) = returned { sink, run ->
            if (run == 3) sink.clashes = 1
            if (run == 4) sink.docs["organizations/o1/overtimeRequests/r1"] = JsonObject(
                r1.data + mapOf("status" to JsonPrimitive("approved"), "decidedBy" to JsonPrimitive("lee"), "decisions" to JsonObject(mapOf("b1" to strike, "b2" to strike))),
            )
        }
        assertFalse("said to be saved", result is OvertimeWriteResult.Saved)
        assertTrue(writes.sink.committedUpdates.isEmpty())
        assertTrue(writes.sink.sets.none { it.first.contains("/notifications/") })
    }

    /**
     * Lines changed with the cog: times and a rate (whole or not), and one with no rate of its own (null). Read back as they were
     * stored they are this press's own; another rate for one line is not.
     */
    @Test fun aReturnWithChangedTimesAndRatesIsKnownAgain() = runTest {
        fun decisions(rate: String) = Json.parseToJsonElement(
            """{"b1":{"action":"edit","start":"07:30","end":"18:00","multiplier":$rate},"b2":{"action":"edit","start":"08:00","end":"11:00","multiplier":null}}""",
        ).jsonObject
        fun fields(rate: String) = JsonObject(mapOf("status" to JsonPrimitive("approved"), "decidedBy" to JsonPrimitive("lee"), "decisions" to decisions(rate)))
        // The rulebook stores an edit as it was given (`overtimeReturnWrites`); the bookings' own writes are not looked at here.
        fun rulebook(rate: String) = mapOf<String, (JsonArray) -> JsonElement>("overtimeReturnWrites" to { a ->
            assertEquals(decisions(rate), a[0].jsonObject["decisions"])
            JsonObject(mapOf("ok" to JsonPrimitive(true), "message" to JsonPrimitive("Returned 2 lines."), "requestFields" to fields(rate)))
        })
        for (rate in listOf("1.5", "2")) {
            val (writes, result) = returned(decisions(rate), rulebook(rate)) { sink, run -> if (run == 3) sink.lostReplies += null }
            assertEquals(rate, OvertimeWriteResult.Saved("Returned 2 lines."), result)
            assertEquals("run again, and written once", 4 to 1, writes.sink.transactionRuns to writes.sink.committedUpdates.size)
        }
        val (writes, result) = returned(decisions("1.5"), rulebook("1.5")) { sink, run ->
            if (run == 3) sink.clashes = 1
            if (run == 4) sink.docs["organizations/o1/overtimeRequests/r1"] = JsonObject(r1.data + fields("2"))
        }
        assertFalse("another rate", result is OvertimeWriteResult.Saved)
        assertTrue(writes.sink.committedUpdates.isEmpty())
    }

    /** A booking that could not be read stops the Return: what was not saved, then why. */
    @Test fun aReturnWhoseFirstReadFailsSaysItWasNotSavedAndWhy() = runTest {
        val given = listOf("serverErrorReason", "failureMessage").associateWith { cannedWriteRules.getValue(it) } + ("offlineDeleteRefusalDecision" to { _: JsonArray -> JsonPrimitive("retry") })
        val w = world("lee", OvertimeCanned.engine(given = given))
        val writes = actions(w)
        stored(writes)
        writes.sink.transactionErrors += Refusal("unavailable")
        assertEquals(
            OvertimeWriteResult.Failed("This could not be saved. Check your connection and try again.", "unavailable"),
            writes.actions.returnRequest(page(w, "sam", listOf(r1)), "r1", JsonObject(emptyMap())),
        )
        assertTrue(writes.sink.committedUpdates.isEmpty())
    }

    @Test fun aBookingTheDeciderCannotReadIsLeftOutAndNamed() = runTest {
        val w = world("lee")
        val p = page(w, "sam", listOf(r1))
        val writes = actions(w)
        stored(writes)
        writes.sink.transactionErrors += Refusal("permission-denied")
        val decisions = JsonObject(mapOf("b2" to JsonObject(mapOf("action" to JsonPrimitive("approve")))))
        assertTrue(writes.actions.returnRequest(p, "r1", decisions) is OvertimeWriteResult.Saved)
        val tx = writes.sink.committed.last().toMap()
        assertFalse(tx.containsKey("organizations/o1/overtimeReviews/sam_b1"))
        val dropped = writes.sink.committedUpdates.last { it.first == "organizations/o1/overtimeRequests/r1" }.second["droppedBookingIds"] as List<*>
        assertEquals(listOf("b1"), dropped)
    }

    @Test fun anUndecidedLineIsRefusedAndNothingIsWritten() = runTest {
        val w = world("lee")
        val p = page(w, "sam", listOf(r1))
        val writes = actions(w)
        stored(writes)
        val decisions = JsonObject(mapOf("b1" to JsonObject(mapOf("action" to JsonPrimitive("approve")))))
        val result = writes.actions.returnRequest(p, "r1", decisions)
        assertTrue(result is OvertimeWriteResult.Refused)
        assertTrue(writes.sink.committed.all { it.isEmpty() })
        assertTrue(writes.sink.sets.isEmpty())
    }

    @Test fun noRulebookAnswerReturnsNothing() = runTest {
        val w = world("lee", OvertimeCanned.engine(silent = setOf("overtimeReturnWrites")))
        val p = page(w, "sam", listOf(r1))
        val writes = actions(w)
        stored(writes)
        val decisions = JsonObject(mapOf("b1" to JsonObject(mapOf("action" to JsonPrimitive("approve")))))
        assertEquals(OvertimeWriteResult.RulesUnavailable, writes.actions.returnRequest(p, "r1", decisions))
        assertTrue(writes.sink.committed.all { it.isEmpty() })
    }

    /** A booking whose organisation day the rulebook did not answer (`dayKeysInOrganizationZone`) is not "gone": the whole Return stops. */
    @Test fun noDayAnswerForABookingReturnsNothing() = runTest {
        val w = world("lee")
        val p = page(w, "sam", listOf(r1))
        val asked = mutableListOf<String>()
        val silent = OvertimeCanned.engine(silent = setOf("dayKeyInOrganizationZone"))
        val recording = object : RulebookEngine by silent {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
                silent.call(function, args, memo).also { asked += function }
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
                silent.batch(calls).also { asked += calls.map { it.function } }
        }
        val writes = actions(w, engine = recording)
        stored(writes)
        val decisions = JsonObject(mapOf("b1" to JsonObject(mapOf("action" to JsonPrimitive("approve"))), "b2" to JsonObject(mapOf("action" to JsonPrimitive("approve")))))
        assertEquals(OvertimeWriteResult.RulesUnavailable, writes.actions.returnRequest(p, "r1", decisions))
        assertTrue(writes.sink.committed.all { it.isEmpty() })
        assertTrue(writes.sink.committedUpdates.isEmpty())
        // It stopped at the missing day: the plan was never asked for (the old code went on and dropped the booking).
        assertTrue("dayKeyInOrganizationZone" in asked)
        assertFalse("overtimeReturnWrites" in asked)
    }

    @Test fun thePersonMayNotReturnTheirOwnRequest() = runTest {
        val w = world("sam")
        val p = page(w, "sam", listOf(r1))
        val writes = actions(w)
        assertEquals(OvertimeWriteResult.NotAllowed, writes.actions.returnRequest(p, "r1", JsonObject(emptyMap())))
        assertEquals(0, writes.sink.transactionRuns)
    }

    // MARK: - Generate overtime report

    @Test fun generateSavesTheSnapshotOnceWithTheServerTimeAndGivesItsRows() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val writes = actions(w)
        val generated = writes.actions.generateReport(p)
        assertEquals(OvertimeWriteResult.Saved(documentId = "new-1"), generated.result)
        val (path, fields, merge) = writes.sink.sets.single()
        assertEquals("organizations/o1/overtimeReports/new-1", path)
        assertFalse(merge)
        assertEquals("overtime", fields["kind"])
        assertEquals("Sam Smith", fields["userName"])
        assertEquals("sam", fields["generatedBy"])
        assertEquals("SERVER_TIME", fields["generatedAt"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("Overtime report", generated.rows!!.text("documentTitle"))
        assertEquals(listOf("Day", "Job", "Start–Finish", "Overtime"), (generated.rows!!["columns"] as JsonArray).map { (it as JsonPrimitive).content })
    }

    /** RULEBOOK §1 "A save whose answer was lost": the words, the look by person, one document until it is seen. */
    @Test fun aReportWhoseAnswerWasLostIsNeverSavedTwice() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val writes = actions(w, engine = OvertimeCanned.engine(given = lostAnswerRules))
        val sink = writes.sink
        fun ids() = sink.sets.map { it.first.substringAfterLast('/') }
        // Refused, and nobody can tell: no rows, so no PDF is made.
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        assertEquals(OvertimeActions.GeneratedReport(OvertimeWriteResult.Unknown("not known"), null), writes.actions.generateReport(p))
        assertEquals(LookBy("userId", "sam"), sink.looked.single().second)
        // Its late answer comes with nobody looking: the next press gets it and writes nothing.
        sink.answerAtOnce = null
        assertEquals(OvertimeWriteResult.Unknown("not known"), writes.actions.generateReport(p).result)
        sink.finish!!(null)
        val late = writes.actions.generateReport(p, onScreen = { false })
        assertEquals(OvertimeWriteResult.Saved(documentId = "new-1"), late.result)
        assertEquals("Overtime report", late.rows!!.text("documentTitle"))
        assertEquals("the page had closed", OvertimeWriteResult.Saved(documentId = "new-1"), writes.actions.generateReport(p).result)
        assertEquals(listOf("new-1", "new-1"), ids())
        // Seen: a new report. Refused, and not there: not saved, and the press after it starts anew.
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        sink.serverSays = null
        assertEquals(OvertimeActions.GeneratedReport(OvertimeWriteResult.Failed("not saved"), null), writes.actions.generateReport(p))
        sink.answerAtOnce = Result.success(Unit)
        assertEquals(OvertimeWriteResult.Saved(documentId = "new-3"), writes.actions.generateReport(p).result)
        assertEquals(listOf("new-1", "new-1", "new-2", "new-3"), ids())
    }

    /**
     * 1.198.0: the saved reports are read again from the server at the press. The page said there was none; another phone made one
     * meanwhile, or the server does not answer: nothing is written, in the rulebook's words. One of another range stops nothing.
     */
    @Test fun aReportIsMadeOnlyOnceTheServerSaysThereIsNone() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val made = actions(w)
        assertEquals(OvertimeWriteResult.Saved(documentId = "new-1"), made.actions.generateReport(p).result)
        val fields = made.sink.sets.single().second.filterKeys { it != "generatedAt" && !it.startsWith("updated") }
        val saved = StoredDocument("new-1", JsonObject(fields.mapValues { Json.parseToJsonElement(JsonEncode.encode(it.value)) }))
        for ((server, said) in listOf(listOf(saved) to "already saved", null to "not loaded")) {
            val writes = actions(w, saved = { server })
            assertEquals(OvertimeActions.GeneratedReport(OvertimeWriteResult.Refused(said), null), writes.actions.generateReport(p))
            assertTrue(said, writes.sink.sets.isEmpty())
        }
        val other = StoredDocument("old-1", JsonObject(saved.data + ("rangeStart" to JsonPrimitive("2026-10-26")) + ("rangeEnd" to JsonPrimitive("2026-11-25"))))
        assertEquals(OvertimeWriteResult.Saved(documentId = "new-1"), actions(w, saved = { listOf(other) }).actions.generateReport(p).result)
    }

    /** The first press was saved and only its answer got lost: the next one finds that very report on the server, and it counts as saved, with its PDF. */
    @Test fun aReportOfThisPhoneWhoseAnswerWasLostCountsAsSaved() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        var server = emptyList<StoredDocument>()
        val writes = actions(w, engine = OvertimeCanned.engine(given = lostAnswerRules), saved = { server })
        writes.sink.answerAtOnce = null
        assertEquals(OvertimeWriteResult.Unknown("not known"), writes.actions.generateReport(p).result)
        val fields = writes.sink.sets.single().second.filterKeys { it != "generatedAt" && !it.startsWith("updated") }
        server = listOf(StoredDocument("new-1", JsonObject(fields.mapValues { Json.parseToJsonElement(JsonEncode.encode(it.value)) })))
        writes.sink.finish!!(null)
        val again = writes.actions.generateReport(p)
        assertEquals(OvertimeWriteResult.Saved(documentId = "new-1"), again.result)
        assertEquals("Overtime report", again.rows!!.text("documentTitle"))
        assertEquals("written once", 1, writes.sink.sets.size)
        assertEquals("another phone's stops it", OvertimeWriteResult.Refused("already saved"), writes.actions.generateReport(p).result)
    }

    private val lostAnswerRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "newRecordSaveOutcome" to cannedWriteRules.getValue("newRecordSaveOutcome"),
        "CLAIM_REPORT_NOT_SAVED_MESSAGE" to { _ -> JsonPrimitive("not saved") },
        "CLAIM_REPORT_UNKNOWN_MESSAGE" to { _ -> JsonPrimitive("not known") },
    )

    /** P79 (a): the name stored on a report is `personSignatureName`, so a person with no name is named by their email. */
    @Test fun aReportOfAPersonWithNoNameCarriesTheirEmail() = runTest {
        val w = world("sam")
        val nameless = JsonObject(userDocs.getValue("sam") - "firstName" - "lastName")
        val person = w.engine.parseUsers(listOf(StoredDocument("sam", nameless)), null, zone)!!.single()
        val writes = actions(w)
        val generated = writes.actions.generateReport(page(w, "sam", emptyList()).copy(person = person))
        assertEquals(OvertimeWriteResult.Saved(documentId = "new-1"), generated.result)
        assertEquals("sam@test.example", writes.sink.sets.single().second["userName"])
        assertEquals("Overtime report · sam@test.example", generated.rows!!.text("title"))
    }

    @Test fun withoutTheNameNoReportIsSaved() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val writes = actions(w, engine = OvertimeCanned.engine(setOf("personSignatureName")))
        assertEquals(OvertimeWriteResult.RulesUnavailable, writes.actions.generateReport(p).result)
        assertTrue(writes.sink.sets.isEmpty())
    }

    /** 1.194.2: asked on the company's day when it is pressed; no answer is not "nothing to ask". */
    @Test fun whetherToAskBeforeAReportIsTheRulebooksForTheCompanysDay() = runTest {
        val asked = mutableListOf<JsonArray>()
        val question = """{"title":"This period hasn't ended yet","message":"It runs on.","confirm":"Generate anyway","cancel":"Cancel"}"""
        fun engine(answer: JsonElement, silent: Set<String> = emptySet()) = OvertimeCanned.engine(silent, mapOf(
            "dayKeyInOrganizationZone" to { a -> asked += a; JsonPrimitive("2026-12-11") },
            "overtimeReportEarlyWarning" to { a -> asked += a; answer },
        ))
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val early = actions(w, engine = engine(Json.parseToJsonElement(question))).actions.earlyWarning(p)!!.value!!
        assertEquals(listOf("This period hasn't ended yet", "It runs on.", "Generate anyway", "Cancel"), listOf(early.title, early.message, early.confirm, early.cancel))
        assertEquals(listOf("""["2026-12-11T12:00:00Z","$zone"]""", """[{"rangeEnd":"$end","todayKey":"2026-12-11"}]"""), asked.map { it.toString() })
        assertNull("nothing to ask", actions(w, engine = engine(JsonNull)).actions.earlyWarning(p)!!.value)
        for (function in listOf("dayKeyInOrganizationZone", "overtimeReportEarlyWarning")) {
            assertNull(function, actions(w, engine = engine(JsonNull, silent = setOf(function))).actions.earlyWarning(p))
        }
        assertNull("half a question is none", actions(w, engine = engine(Json.parseToJsonElement("""{"title":"This period"}"""))).actions.earlyWarning(p))
    }

    /** 1.194.2: the PDF of a report just made has the times of the working hours that were read, and never an empty map's. */
    @Test fun aNewReportIsMadeWithTheWorkingHoursOnceTheyWereRead() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val organization = Json.parseToJsonElement("""{"name":"TEST Electrical"}""").jsonObject
        suspend fun options(evidence: ReportEvidence, check: String): JsonObject {
            val asked = mutableListOf<JsonObject>()
            val engine = OvertimeCanned.engine(given = mapOf(
                "overtimeReportCheck" to { a -> asked += a[0].jsonObject; JsonPrimitive(check) },
                "overtimeReportRows" to { a -> asked += a[1].jsonObject; JsonObject(emptyMap()) },
            ))
            assertEquals(OvertimeWriteResult.Saved(documentId = "new-1"), actions(w, engine = engine).actions.generateReport(p.copy(evidence = evidence)).result)
            assertEquals(evidence.organization ?: JsonNull, asked.first().getValue("organization"))
            return asked.last()
        }
        val read = options(p.evidence.copy(organization = organization), "upToDate")
        assertEquals(organization, read["organization"])
        assertFalse("outOfDate" in read)
        assertEquals(JsonPrimitive(true), options(p.evidence.copy(organization = organization), "outOfDate")["outOfDate"])
        assertEquals(setOf("timeZone", "generatedByName", "nowMs"), options(ReportEvidence.NOTHING_READ, "checking").keys)
        for (state in listOf(OvertimeReadState.Reading, OvertimeReadState.Failed)) {
            val stored = p.evidence.copy(reads = p.evidence.reads.copy(workingHours = state), organization = organization)
            assertFalse("only the phone's copy: $state", "organization" in options(stored, "unread"))
        }
    }

    @Test fun onlySavedReportsOfThisRangeAreListedWithTheRulebooksOutOfDate() = runTest {
        val w = world("sam")
        val p = page(w, "sam", emptyList())
        val writes = actions(w)
        writes.actions.generateReport(p)
        val fields = writes.sink.sets.single().second.filterKeys { it != "generatedAt" && !it.startsWith("updated") }
        val saved = StoredDocument("new-1", JsonObject(fields.mapValues { Json.parseToJsonElement(JsonEncode.encode(it.value)) }))
        val other = StoredDocument("old-1", JsonObject(saved.data + ("rangeStart" to JsonPrimitive("2026-10-26")) + ("rangeEnd" to JsonPrimitive("2026-11-25"))))
        val organization = Json.parseToJsonElement("""{"name":"TEST Electrical"}""").jsonObject
        val listed = (load(w, "sam", emptyList(), reports = listOf(saved, other)) { it.copy(organization = organization) } as PayLoad.Ready).value.reports
        assertEquals(listOf("new-1"), listed.map { it.id })
        // `overtimeReportCheck`: lines still waiting to be marked make any saved copy out of date.
        assertEquals(OvertimeReportCheck.OutOfDate, listed.single().check)
        assertTrue(listed.single().rows.text("outOfDateNote")!!.startsWith("Out of date: "))
        assertEquals("Total overtime", listed.single().rows.text("totalLabel"))
    }

    private companion object {
        const val NOW = 1796990400000L
    }
}

/** The values a [FakeSink] write holds back as JSON (lists, maps, numbers, text, booleans). */
private object JsonEncode {
    fun encode(value: Any?): String = when (value) {
        null -> "null"
        is String -> JsonPrimitive(value).toString()
        is Number, is Boolean -> value.toString()
        is List<*> -> value.joinToString(",", "[", "]") { encode(it) }
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) -> JsonPrimitive(k.toString()).toString() + ":" + encode(v) }
        else -> JsonPrimitive(value.toString()).toString()
    }
}
