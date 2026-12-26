package us.projectplanner.android.data.offline

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LinkedRowInputs
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.rulebook.OfflineSyncResultKind
import us.projectplanner.android.rulebook.OfflineSyncResultReason
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState

/**
 * RULEBOOK §2 "Signed out by the app" (1.190.0, point 46): what happens to changes waiting on a phone that several people sign
 * in to. One account's change is never shown to, sent as or removed by another, and none goes without a word. The rules' real
 * answers are asked in core/rulebook KeepingWorkRulesTest.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WaitingChangesTest {
    /** What the leave reader was last asked. */
    private var asked = emptyList<String>()
    private val engine = CannedEngine(cannedWaitingRules + cannedBookingRules + mapOf(
        "parseHolidayDocuments" to { a ->
            asked = listOf(a[0].jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content, a[1].jsonPrimitive.content)
            JsonArray(listOf(JsonObject(mapOf("startDayKey" to JsonPrimitive("2027-01-05")))))
        },
    ))
    private val sink = FakeSink()
    private val file = MemoryOutboxFile()
    private val store = OutboxStore(engine, file, Dispatchers.Unconfined)
    private val results = OfflineSyncResultStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private var openCompany: String? = "o1"
    private var companies: List<String>? = null
    private var now = 1_000L

    private val context = ReplaySessionContext()

    private fun TestScope.replayer(rules: CannedEngine = engine) = OutboxReplayer(
        store, FirestoreWriter(rules, sink, PendingWrites(), waitMillis = 1_000), rules, backgroundScope, results = results, context = context,
        waiting = WaitingChanges(rules, { openCompany }, { companies }, now = { now }), titleOf = { titles[it.actionId] },
    ) { now }

    /** As the sync list words them (`ownChangeTitle`). */
    private var titles = mapOf(
        "profile.own_fields" to "My profile", "notifications.own_toggles" to "My notifications", "annual_leave.request" to "Annual leave request", "works.my_list" to "My list",
    )

    private fun name(value: String) = JsonObject(mapOf("firstName" to JsonPrimitive(value)))

    /** Ann's name typed without a signal, over "Old". */
    private fun mine(id: String = "a", path: String = "users/u1", company: String = "o1") = partialEntry(path = path, id = id, organizationId = company, before = mapOf("firstName" to "Old"))

    private fun reasons() = results.records.value.map { it.id to it.reason }

    @Test fun anothersChangeIsNeverShownCountedSentOrRemoved() = runTest {
        val r = replayer()
        store.enqueue(mine())
        r.signedIn("u1")
        assertEquals(1, r.keepForLater())
        r.signedIn("u2")
        assertTrue(store.entries.value.isEmpty())
        store.enqueue(partialEntry(id = "b", path = "users/u2", userId = "u2"))
        assertEquals("only their own", listOf("b"), store.entries.value.map { it.id })
        assertEquals(1, r.replay("u2").synced)
        assertEquals(listOf("users/u2"), sink.written.map { it.first })
        store.enqueue(partialEntry(id = "c", path = "users/u2", userId = "u2"))
        r.signedOutByPerson()
        assertEquals("only what they made goes", listOf("a"), store.everyEntry.value.map { it.id })
        assertEquals(1_000L, store.everyEntry.value.single().keptSinceMs)
    }

    /** Saved again to the same account on another start of the app: the file says when it was put aside, and by whose sign-out. */
    @Test fun whatIsKeptSurvivesTheAppClosing() = runTest {
        val r = replayer()
        store.enqueue(mine())
        r.putAside("u1", null)
        now = 5_000L
        r.putAside(null, null)
        val again = OutboxStore(engine, file, Dispatchers.Unconfined).also { it.showOnly("u1"); it.load() }
        assertEquals(listOf(1_000L to true), again.entries.value.map { it.keptSinceMs to it.kept })
    }

    @Test fun backInTimeItIsSentOverWhatThePhoneHadShown() = runTest {
        sink.docs["users/u1"] = name("Old")
        val r = replayer()
        store.enqueue(mine())
        r.putAside("u1", null)
        now += KEPT_DAYS_MS
        assertEquals(1, r.replay("u1").synced)
        assertEquals("Ann", sink.written.single().second["firstName"])
        assertTrue(store.everyEntry.value.isEmpty() && results.records.value.isEmpty())
    }

    @Test fun oneThatWaitedTooLongIsToldAndNotSent() = runTest {
        sink.docs["users/u1"] = name("Old")
        val r = replayer()
        store.enqueue(mine())
        r.putAside("u1", null)
        now += KEPT_DAYS_MS + 1
        assertEquals(1, r.replay("u1").refused)
        assertEquals(listOf("a" to OfflineSyncResultReason.WAITED_TOO_LONG), reasons())
        assertTrue(sink.written.isEmpty() && store.everyEntry.value.isEmpty())
    }

    @Test fun oneForACompanyTheyLeftIsToldAndOneForAnotherOfTheirsWaits() = runTest {
        companies = listOf("o1", "o2")
        val r = replayer()
        store.enqueue(mine(id = "left", path = "users/x", company = "gone"))
        store.enqueue(mine(id = "later", path = "users/y", company = "o2"))
        r.replay("u1")
        assertEquals(listOf("left" to OfflineSyncResultReason.LEFT_COMPANY), reasons())
        assertEquals(listOf("later"), store.everyEntry.value.map { it.id })
        // Which companies are theirs could not be read: nobody is told that they left one.
        companies = null
        store.enqueue(mine(id = "unknown", path = "users/z", company = "gone"))
        r.replay("u1")
        assertEquals(listOf("later", "unknown"), store.everyEntry.value.map { it.id })
        assertTrue(sink.written.isEmpty())
    }

    /** What Not synced is given for one that waited too long: the sync list's own title for it, and never what was typed. */
    private suspend fun TestScope.toldFor(entry: OutboxEntry): SyncSummaryBooking? {
        val r = replayer()
        store.enqueue(entry)
        r.putAside("u1", null)
        now += KEPT_DAYS_MS + 1
        r.replay("u1")
        assertTrue(store.everyEntry.value.isEmpty() && sink.written.isEmpty())
        return results.records.value.single { it.id == entry.id }.attempted
    }

    private fun titled(action: String, field: String) = partialEntry(id = action, actionId = action, set = mapOf(field to "TYPED"), before = mapOf(field to ""))

    @Test fun aProfileChangeNotSentIsNamed() = runTest {
        assertEquals(SyncSummaryBooking(place = "My profile"), toldFor(titled("profile.own_fields", "phone")))
    }

    /** VAT and UTR numbers are queued as the profile's, and only that is said. */
    @Test fun aTaxNumberNotSentIsNamedWithoutTheNumber() = runTest {
        val typed = PartialUpdatePayload(
            "users/u1/private/sensitive", JsonObject(mapOf("vatNumber" to JsonPrimitive("TYPED"))), emptyList(), withMetadata = false, replacesDocument = true, taxNumbersOnly = true,
        )
        val entry = partialEntry(id = "tax").copy(payload = Json.encodeToJsonElement(PartialUpdatePayload.serializer(), typed) as JsonObject)
        assertEquals(SyncSummaryBooking(place = "My profile"), toldFor(entry))
    }

    @Test fun aNotificationSwitchNotSentIsNamed() = runTest {
        assertEquals(SyncSummaryBooking(place = "My notifications"), toldFor(titled("notifications.own_toggles", "push")))
    }

    @Test fun myListNotSentIsNamed() = runTest {
        assertEquals(SyncSummaryBooking(place = "My list"), toldFor(titled("works.my_list", "myList")))
    }

    /** A leave request also says its first day, read by the rulebook in the open company's zone; without one, only its title. */
    @Test fun aLeaveRequestNotSentIsNamedWithItsFirstDay() = runTest {
        val request = DocumentCreatePayload("organizations/o1/holidayBookings/H-1", JsonObject(mapOf("startDate" to JsonPrimitive(1L))))
        fun entry(id: String) = bookingEntry(OutboxOperation.LEAVE_CREATE, "annual_leave.request", Json.encodeToJsonElement(DocumentCreatePayload.serializer(), request) as JsonObject, id, 1L)
        assertEquals(SyncSummaryBooking(place = "Annual leave request"), toldFor(entry("closed")))
        context.opened(object : OpenSessionReads {
            override val session = Session("u1", null, "o1", "Acme", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
            override suspend fun bookingAccess(): ReplayBookingAccess? = null
            override suspend fun linkedRowInputs(): LinkedRowInputs? = null
        })
        assertEquals(SyncSummaryBooking(dayKey = "2027-01-05", place = "Annual leave request"), toldFor(entry("open")))
        assertEquals(listOf("H-1", "Europe/London"), asked)
    }

    @Test fun oneWithoutATitleIsLeftToTheRulebooksWords() = runTest {
        titles = emptyMap()
        assertEquals(null, toldFor(titled("works.my_list", "myList")))
    }

    /** 1.195.0: their number in a company that is not their own is compared with that company's record of them, not their account. */
    @Test fun aNumberKeptInAnotherCompanyIsComparedWithItsRecord() = runTest {
        fun number(value: String) = JsonObject(mapOf("mobileNumber" to JsonPrimitive(value)))
        val record = "organizations/o1/memberDetails/u1"
        val account = JsonObject(number("0999") + ("homeOrganizationId" to JsonPrimitive("o2")))
        sink.docs["users/u1"] = account
        sink.onServer["users/u1"] = account
        for ((there, reasons) in listOf("0700" to emptyList(), "0800" to listOf(OfflineSyncResultReason.CHANGED))) {
            sink.docs[record] = number(there)
            sink.written.clear()
            val r = replayer()
            store.enqueue(partialEntry(id = there, set = mapOf("mobileNumber" to "0712"), before = mapOf("mobileNumber" to "0700")))
            r.putAside("u1", null)
            r.replay("u1")
            assertEquals(there, if (reasons.isEmpty()) listOf(record) else emptyList(), sink.written.map { it.first })
            assertEquals(there, reasons, reasons().map { it.second })
            assertTrue(there, store.everyEntry.value.isEmpty())
        }
    }

    /** Known issue #1612: each company that is not their own keeps its own number of them, so one waiting for its company holds back none of another's. */
    @Test fun aNumberWaitingForOneCompanyHoldsBackNoneOfAnother() = runTest {
        fun number(id: String, company: String) = partialEntry(id = id, organizationId = company, set = mapOf("mobileNumber" to "0712 $company"))
        val record = "organizations/o1/memberDetails/u1"
        // The company their account names, and where the open company's (o1) number goes then.
        for ((own, place) in listOf("o2" to record, "o1" to "users/u1", "o3" to record)) {
            sink.written.clear()
            sink.onServer["users/u1"] = JsonObject(mapOf("organizationId" to JsonPrimitive(own)))
            store.enqueue(number("there $own", "o2"))
            store.enqueue(number("here $own", "o1"))
            assertEquals(own, ReplayReport(1, 0, 0, waiting = 1), replayer().replay("u1"))
            assertEquals(own, listOf(place to "0712 o1"), sink.written.map { it.first to it.second["mobileNumber"] })
            assertEquals(own, listOf("there $own"), store.everyEntry.value.map { it.id })
            store.remove("there $own")
        }
    }

    /** What ends up in one document still goes in the order it was made. */
    @Test fun whatTwoCompaniesWriteInOneDocumentStillWaits() = runTest {
        // An account that names no company keeps one number for them all; the switches are the account's own in every company.
        sink.onServer["users/u1"] = name("Ann")
        for ((action, field) in listOf("profile.own_fields" to "mobileNumber", "notifications.own_toggles" to "notificationPreferences.bookedOntoJob")) {
            for (company in listOf("o2", "o1")) store.enqueue(partialEntry(id = "$action $company", actionId = action, organizationId = company, set = mapOf(field to company)))
            assertEquals(action, ReplayReport(0, 0, 0, waiting = 2), replayer().replay("u1"))
            for (company in listOf("o2", "o1")) store.remove("$action $company")
        }
        // Nor while the server can't say which company is their own.
        sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        for (company in listOf("o2", "o1")) store.enqueue(partialEntry(id = company, organizationId = company, set = mapOf("mobileNumber" to company)))
        assertEquals(ReplayReport(0, 0, 0, waiting = 2), replayer().replay("u1"))
        assertTrue(sink.written.isEmpty())
    }

    /** Somebody else changed or deleted it meanwhile: their work stays, and the person is told. */
    @Test fun oneThatWasOvertakenIsNeverWritten() = runTest {
        for ((server, reason) in listOf(name("Theirs") to OfflineSyncResultReason.CHANGED, null to OfflineSyncResultReason.MISSING)) {
            results.records.value.forEach { results.dismiss(it.id) }
            if (server == null) sink.docs.remove("users/u1") else sink.docs["users/u1"] = server
            val r = replayer()
            store.enqueue(mine())
            r.putAside("u1", null)
            assertEquals(reason, 1, r.replay("u1").refused)
            assertEquals(listOf("a" to reason), reasons())
            assertTrue(store.everyEntry.value.isEmpty())
        }
        // Saved already, by the send whose answer the sign-out cut off: nothing more to write or to say.
        sink.docs["users/u1"] = name("Ann")
        val r = replayer()
        store.enqueue(mine(id = "done"))
        r.putAside("u1", null)
        assertEquals(1, r.replay("u1").synced)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aNewBookingDeletedMeanwhileIsNotMadeAgain() = runTest {
        val r = replayer()
        store.enqueue(saveEntry(savePayload(isCreate = true), id = "new"))
        sink.docs["organizations/o1/deletedBookings/b1"] = JsonObject(mapOf("bookingId" to JsonPrimitive("b1")))
        r.putAside("u1", null)
        assertEquals(1, r.replay("u1").refused)
        assertEquals(listOf("new" to OfflineSyncResultReason.MISSING), reasons())
        assertEquals("said as a new booking, not a change of one", OfflineSyncResultKind.CREATE, results.records.value.single().kind)
        assertTrue(sink.written.isEmpty() && sink.batches.isEmpty())
    }

    @Test fun withoutAnAnswerNothingIsSentAndNothingIsLost() = runTest {
        for (silent in listOf("waitingChangesPlan", "keptChangeDecision")) {
            sink.docs["users/u1"] = name("Old")
            val r = replayer(CannedEngine(cannedWaitingRules + cannedBookingRules - silent))
            store.enqueue(mine(id = silent))
            r.signedIn("u1")
            r.keepForLater()
            r.replay("u1")
            assertEquals(silent, listOf(silent), store.everyEntry.value.map { it.id })
            if (silent == "waitingChangesPlan") {
                // Even a sign-out they chose: they were told how many would go, and the rulebook could not say which.
                r.signedOutByPerson()
                assertEquals(silent, listOf(silent), store.everyEntry.value.map { it.id })
            }
            store.removeAll(listOf(silent))
        }
        assertTrue(sink.written.isEmpty())
    }

    /** The server refuses what a signed-out account sends: the change is kept for them, not refused for good. */
    @Test fun oneRefusedWhileTheyAreBeingSignedOutIsKept() = runTest {
        val r = replayer()
        store.enqueue(partialEntry(id = "a"))
        r.signedIn("u1")
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val out = CompletableDeferred<Unit>()
        sink.onUpdate = { r.signedIn(null); out.complete(Unit) }
        val pass = async { r.replay("u1") }
        runCurrent()
        assertTrue(out.isCompleted)
        assertEquals(0, pass.await().refused)
        assertEquals(listOf("a"), store.everyEntry.value.map { it.id })
        assertTrue(results.records.value.isEmpty() && r.refused.value.isEmpty())
    }
}
