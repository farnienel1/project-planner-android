package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.MemoryOutboxFile
import us.projectplanner.android.data.offline.OpenSessionReads
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.offline.storedAfter
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger

/**
 * The overtime reopen notice ([OvertimeReopenNotifier], RULEBOOK §25, P72) down to the documents written through the
 * app's notice writer ([BookingLeaveNotices]). `overtime-reopen-canned.json` holds the packed canonical-business.js's own
 * answers (1.147.0, run with node) for every call these tests make, by exact arguments: a call that drifts from what
 * was recorded gets no answer and the test fails. The real engine answers `overtimeReopenedNotifications` on the
 * emulator (core/rulebook OvertimeReopenNoticeRulesTest).
 */
class OvertimeReopenNotifierTest {
    private val canned = Json.parseToJsonElement(javaClass.getResource("/overtime-reopen-canned.json")!!.readText()).jsonObject
    private val answers = canned.getValue("calls").jsonArray.map { it.jsonObject }
        .associate { (it.getValue("function").jsonPrimitive.content to it.getValue("args").jsonArray) to it.getValue("answer") }

    /** Where a person's pay is kept (1.189.0). */
    private val otherCompany = otherCompanyAnswers.toMap()
    private val silent = mutableSetOf<String>()
    private val unanswered = mutableListOf<String>()
    private val engine: RulebookEngine = object : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            (cannedWriteRules[function] ?: otherCompany[function])?.let { return RuleAnswer.Value(it(args)) }
            if (function == "overtimeReopenedNotifications") return reopened(args.single().jsonObject)
            val hit = answers[function to args]
            if (hit == null) unanswered += "$function $args"
            return hit?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: $function $args")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    /** The change ids the rule was given, one per question. */
    private val changeIds = mutableListOf<String?>()

    /**
     * The recorded answer, asked without a change id, with the row ids the rule gives when it has one (web
     * `overtimeReopenNotice.ts`: `overtimeReopened|{changeId}|{booking}|{user}`), themselves recorded.
     */
    private suspend fun reopened(input: JsonObject): RuleAnswer {
        val changeId = input["changeId"]?.jsonPrimitive?.content.also(changeIds::add)
        val plainInput = JsonArray(listOf(JsonObject(input - "changeId")))
        val rows = answers["overtimeReopenedNotifications" to plainInput]?.jsonArray
            ?: return RuleAnswer.NoAnswer("not canned: overtimeReopenedNotifications").also { unanswered += "overtimeReopenedNotifications $plainInput" }
        if (changeId == null) return RuleAnswer.Value(rows)
        val booking = input.getValue("before").jsonObject.getValue("id").jsonPrimitive.content
        return RuleAnswer.Value(JsonArray(rows.map { row ->
            val key = "overtimeReopened|$changeId|$booking|" + row.jsonObject.getValue("userId").jsonPrimitive.content
            val id = engine.call("notificationDocumentId", JsonArray(listOf(JsonPrimitive(key))), false) as? RuleAnswer.Value
            JsonObject(row.jsonObject + id?.let { mapOf("id" to it.json) }.orEmpty())
        }))
    }

    private fun rows(name: String) = canned.getValue(name).jsonArray.map { it.jsonObject }
    private fun booking(name: String) = canned.getValue("bookings").jsonObject.getValue(name).jsonObject
    private fun plain(e: JsonElement): Any? = when (e) {
        JsonNull -> null
        is JsonObject -> e.mapValues { plain(it.value) }
        is JsonArray -> e.map { plain(it) }
        is JsonPrimitive -> if (e.isString) e.content else e.booleanOrNull ?: e.longOrNull ?: e.doubleOrNull
    }
    @Suppress("UNCHECKED_CAST")
    private fun found(e: JsonElement) = DocumentRead.Found(plain(e) as Map<String, Any?>, fromCache = false)

    /** What the server holds, read by path; a row [sink] wrote is found there afterwards. */
    private val stored = mutableMapOf<String, DocumentRead>("organizations/org" to found(canned.getValue("organization")))
    private val sink = FakeSink()
    private val reads = mutableListOf<String>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead {
            reads += path
            sink.written.firstOrNull { it.first == path }?.let { return DocumentRead.Found(it.second, fromCache = false) }
            return stored[path] ?: DocumentRead.Missing
        }
        override suspend fun serverOnly(path: String): DocumentRead = serverThenCache(path)
    }

    private var roster: List<JsonObject>? = rows("roster")
    private val rosters = NoticeRosterSource { org -> if (org == "org") roster else null }

    /** The person's overtime records: null when this viewer may not read them. */
    private var records: OvertimeRecords? = null
    private val recordReads = mutableListOf<String>()

    private val context = ReplaySessionContext()
    private fun sessionOf(uid: String) = Session(
        uid = uid, email = "$uid@site.test", organizationId = "org", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "admin", user = JsonObject(mapOf("id" to JsonPrimitive(uid))), userDocument = JsonObject(emptyMap()),
    )

    /** The open session's Operatives list: null when it could not be read. */
    private var operatives: List<JsonObject>? = rows("operatives")

    private inner class Open(uid: String) : OpenSessionReads {
        override val session: Session = sessionOf(uid)
        override suspend fun bookingAccess() = ReplayBookingAccess(JsonObject(emptyMap()), listOf(canned.getValue("job").jsonObject), emptyList())
        override suspend fun linkedRowInputs(): LinkedRowInputs? = null
        override suspend fun operatives(): List<JsonObject>? = this@OvertimeReopenNotifierTest.operatives
    }

    private fun TestScope.notifier(): OvertimeReopenNotifier {
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return OvertimeReopenNotifier(
            engine, context, rosters, reader,
            records = { _, userId -> recordReads += userId; records },
            rows = BookingLeaveNotices(engine, writer, reader, rosters, DeferredLeaveNoticeQueue(MemoryOutboxFile()), backgroundScope, { "ADM" }),
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
    }

    private fun set(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })
    private val later = set("workEndTime" to "19:00")

    private fun reviews(name: String) = canned.getValue("reviews").jsonObject.getValue(name).jsonObject.let {
        OvertimeRecords(listOf(StoredDocument(it.getValue("id").jsonPrimitive.content, it.getValue("data").jsonObject)), emptyList())
    }

    private fun change(
        before: JsonObject = booking("labour"),
        after: JsonObject? = storedAfter(before, later, emptyList()),
        collection: String = "bookings",
        actor: String = "ADM",
        changeId: String = "q1",
    ) = ChangedBooking("org", actor, collection, "b9", before, after, "Europe/London", changeId)

    private val toThePerson = mapOf(
        "organizationId" to "org",
        "type" to "overtime_request_reviewed",
        "title" to "Overtime line reopened",
        "message" to "Your booking on Tue 22 Dec (C1) changed. Check that overtime line and send it again.",
        "userId" to "U-1",
        "relatedId" to "b9",
        "requiresPermission" to null,
        "deepLinkUserId" to null,
        "isRead" to false,
        "actorUserId" to "ADM",
        "dayKey" to "2026-12-22",
        "createdAt" to "SERVER_TIME",
    )
    private val toTheLineManager = toThePerson + mapOf(
        "type" to "overtime_request_submitted",
        "message" to "Ann Lee's booking on Tue 22 Dec (C1) changed after you returned their overtime. They need to check it and send it again.",
        "userId" to "BOSS",
        "deepLinkUserId" to "U-1",
    )
    private val personRow = "organizations/org/notifications/B03243BF-D16E-4887-B8FC-629D25C5BC39"
    private val lineManagerRow = "organizations/org/notifications/A6BE36BA-FA9F-47B7-AB99-24687D7661DA"

    @Test fun aReturnedLineChangedByAnAdminTellsThePersonAndTheirLineManager() = runTest {
        context.opened(Open("ADM"))
        records = reviews("labour")
        assertEquals(NoticeReport(written = 2), notifier().send(change()))
        // The exact documents: whole new rows, `createdAt` the server's time, no write metadata.
        assertEquals(listOf(personRow to toThePerson, lineManagerRow to toTheLineManager), sink.written)
        assertEquals(listOf(false, false), sink.sets.map { it.third })
        assertEquals(listOf("U-1"), recordReads)
        assertEquals(emptyList<String>(), unanswered)
    }

    @Test fun theLineManagersOwnChangeTellsOnlyThePerson() = runTest {
        context.opened(Open("BOSS"))
        records = reviews("labour")
        assertEquals(NoticeReport(written = 1), notifier().send(change(actor = "BOSS")))
        assertEquals(listOf(personRow to toThePerson + ("actorUserId" to "BOSS")), sink.written)
    }

    @Test fun aDeletedBookingWhoseRecordsCannotBeReadTellsThePerson() = runTest {
        context.opened(Open("ADM"))
        assertEquals(NoticeReport(written = 1), notifier().send(change(after = null)))
        assertEquals(listOf(personRow to toThePerson), sink.written)
    }

    @Test fun aManagerScheduleBookingIsToldTheSameWay() = runTest {
        context.opened(Open("ADM"))
        records = reviews("site")
        assertEquals(NoticeReport(written = 2), notifier().send(change(before = booking("site"), collection = "managerSiteBookings")))
        assertEquals(listOf(personRow to toThePerson, lineManagerRow to toTheLineManager), sink.written)
    }

    /** The same change told twice (a replay that ran again, or a retry) finds its rows and writes nothing. */
    @Test fun oneChangeIsWrittenOnce() = runTest {
        context.opened(Open("ADM"))
        records = reviews("labour")
        val notifier = notifier()
        val once = change().copy(trigger = SyncWriteTrigger.OFFLINE_REPLAY)
        assertEquals(NoticeReport(written = 2), notifier.send(once))
        assertEquals(NoticeReport(alreadyStored = 2), notifier.send(once))
        assertEquals(listOf(personRow, lineManagerRow), sink.written.map { it.first })
        // The rule makes the row ids, from the change's own id each time.
        assertEquals(listOf<String?>(once.changeId, once.changeId), changeIds)
    }

    @Test fun aChangeThatDoesNotTouchTheHoursTellsNobody() = runTest {
        context.opened(Open("ADM"))
        records = reviews("labour")
        val notes = storedAfter(booking("labour"), set("notes" to "Bring keys"), emptyList())
        assertEquals(NoticeReport(), notifier().send(change(after = notes)))
        assertTrue(sink.written.isEmpty())
        assertEquals(emptyList<String>(), unanswered)
    }

    @Test fun someoneWhoIsNotPayeIsNotToldAndTheirRecordsAreNotRead() = runTest {
        context.opened(Open("ADM"))
        val cis = JsonObject(booking("labour") + ("operativeId" to JsonPrimitive("CIS")))
        assertEquals(NoticeReport(), notifier().send(change(before = cis)))
        assertTrue(recordReads.isEmpty())
        // An id that is nobody's account.
        val gone = JsonObject(booking("labour") + ("operativeId" to JsonPrimitive("gone")))
        assertEquals(NoticeReport(), notifier().send(change(before = gone, after = null)))
        assertTrue(sink.written.isEmpty())
        assertEquals(emptyList<String>(), unanswered)
    }

    /** While pay is private the pay type is in the person's pay profile, not on their row. */
    @Test fun whilePayIsPrivateThePayProfileSaysWhoIsPaye() = runTest {
        context.opened(Open("ADM"))
        records = reviews("bea")
        stored["platformConfig/app"] = found(Json.parseToJsonElement("""{"privatePayOrganizationIds":["org"]}"""))
        val bea = JsonObject(booking("labour") + ("operativeId" to JsonPrimitive("U-2")))
        // No profile stored: the row as it is, and nobody is told.
        assertEquals(NoticeReport(), notifier().send(change(before = bea)))
        assertTrue(sink.written.isEmpty())
        val profile = engine.call("payProfilePath", JsonArray(listOf(JsonPrimitive("org"), JsonPrimitive("U-2"))), false)
        stored[(profile as RuleAnswer.Value).json.jsonPrimitive.content] = found(Json.parseToJsonElement("""{"subjectId":"U-2","employmentType":"paye"}"""))
        assertEquals(NoticeReport(written = 1), notifier().send(change(before = bea)))
        assertEquals(toThePerson + ("userId" to "U-2"), sink.written.single().second)
        assertEquals(emptyList<String>(), unanswered)
    }

    /**
     * A pay type that could not be read is not known: the row (which has none for somebody whose pay is private, or whose own
     * company is another one) decides nothing. Failed before: the first change was told, the second read as self-employed.
     */
    @Test fun aPayTypeThatCannotBeReadDecidesNothing() = runTest {
        context.opened(Open("ADM"))
        records = reviews("labour")
        val offline = DocumentRead.Failed(IllegalStateException("offline"))
        stored["platformConfig/app"] = offline
        assertEquals("the switch", NoticeReport(rulesUnavailable = true), notifier().send(change()))
        stored["platformConfig/app"] = found(Json.parseToJsonElement("""{"privatePayOrganizationIds":["org"]}"""))
        stored["organizations/org/payProfiles/U-2"] = offline
        val bea = JsonObject(booking("labour") + ("operativeId" to JsonPrimitive("U-2")))
        assertEquals("their pay profile", NoticeReport(rulesUnavailable = true), notifier().send(change(before = bea)))
        assertTrue(recordReads.isEmpty() && sink.written.isEmpty())
        assertEquals(emptyList<String>(), unanswered)
    }

    @Test fun aSubcontractorBookingIsNeverToldAbout() = runTest {
        context.opened(Open("ADM"))
        assertEquals(NoticeReport(), notifier().send(change(collection = "subcontractorBookings")))
        assertTrue(reads.isEmpty() && sink.written.isEmpty())
    }

    /** iOS `noticeMayBeSent`: a change that landed in another company than the open one, or after signing out. */
    @Test fun anotherCompanysOrAccountsChangeTellsNobody() = runTest {
        assertEquals(NoticeReport(), notifier().send(change()))
        context.opened(Open("BOSS"))
        assertEquals(NoticeReport(), notifier().send(change()))
        assertEquals(NoticeReport(), notifier().send(change(actor = "BOSS").copy(organizationId = "other")))
        assertTrue(reads.isEmpty() && sink.written.isEmpty())
    }

    @Test fun withoutThePeopleTheOrganisationTheOperativesOrAnAnswerNothingIsWritten() = runTest {
        context.opened(Open("ADM"))
        records = reviews("labour")
        val people = roster
        roster = null
        assertEquals(NoticeReport(notWritten = 1), notifier().send(change()))
        roster = people
        val organisation = stored.remove("organizations/org")!!
        assertEquals(NoticeReport(notWritten = 1), notifier().send(change()))
        stored["organizations/org"] = organisation
        // An Operatives list that could not be read is not an empty one.
        val catalogue = operatives
        operatives = null
        assertEquals(NoticeReport(notWritten = 1), notifier().send(change()))
        operatives = catalogue
        for (rule in listOf(
            "parseBookingDocument", "dayKeyInOrganizationZone", "notificationRecipientAccountId", "securitySwitchOn",
            "overtimeReopenedRecipients", "parseOvertimeReviewDocument", "overtimeReopenedNotifications", "notificationDocumentId",
        )) {
            silent += rule
            assertEquals(rule, NoticeReport(rulesUnavailable = true), notifier().send(change()))
            silent.clear()
        }
        assertTrue(sink.written.isEmpty())
        assertEquals(emptyList<String>(), unanswered)
    }

    /** The after copy its reader rejects is not a deleted booking: nothing is said. */
    @Test fun anUnreadableAfterCopyIsNotADelete() = runTest {
        context.opened(Open("ADM"))
        val broken = JsonObject(emptyMap())
        assertEquals(NoticeReport(rulesUnavailable = true), notifier().send(change(after = broken)))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aReplaceTellsForEachReplacedBookingWithAStoredCopyAfterTheOtherFollowUp() = runTest {
        val told = mutableListOf<ChangedBooking>()
        val order = mutableListOf<String>()
        val first = BookingReplaceFollowUps { _, _ -> order += "cancelled" }
        val followUps = first.and(OvertimeReopenNotices { told += it; order += "reopened" }.replaceFollowUps())
        val copy = booking("labour")
        followUps.replaced(sessionOf("ADM"), listOf(
            BookingSaveExisting(id = "b9", collection = "bookings", personId = "op-ann", dayKey = "2026-12-22", stored = copy),
            BookingSaveExisting(id = "b2", collection = "bookings", personId = "op-ann", dayKey = "2026-12-22", stored = null),
        ))
        assertEquals(listOf("cancelled", "reopened"), order)
        assertEquals(ChangedBooking("org", "ADM", "bookings", "b9", copy, null, "Europe/London", told.single().changeId), told.single())
    }
}
