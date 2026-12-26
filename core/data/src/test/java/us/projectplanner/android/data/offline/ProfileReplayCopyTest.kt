package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LinkedRowClaims
import us.projectplanner.android.data.LinkedRowCopier
import us.projectplanner.android.data.LinkedRowInputs
import us.projectplanner.android.data.LinkedRowReads
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredRowRead
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState

/**
 * Known issue #47: a queued `profile.own_fields` change of the person's own mobile number, once the server has it,
 * is copied onto their own Operatives row through [LinkedRowCopier] (`linkedRosterRowFor`,
 * `linkedRosterRowProfileFields`, a partial update with `writeMetadataFields`), as iOS `saveOwnProfileThenCopy` copies
 * after its awaited profile write. Canned rulebook answers; which row and which fields are tested against the real
 * rulebook on the emulator (core/rulebook LinkedRosterRowRulesTest).
 */
class ProfileReplayCopyTest {
    private val fieldsInputs = mutableListOf<JsonObject>()
    private val engine = CannedEngine(
        cannedOfflineRules + mapOf(
            "linkedRosterRowFor" to { _: JsonArray -> JsonObject(mapOf("id" to JsonPrimitive("R-jo"), "data" to JsonObject(emptyMap()))) },
            "linkedRosterRowProfileFields" to { a: JsonArray ->
                fieldsInputs += a[0].jsonObject
                JsonObject(mapOf(
                    "set" to JsonObject(mapOf("phone" to JsonPrimitive("0712"))),
                    "remove" to JsonArray(emptyList()),
                ))
            },
        ),
    )
    private val sink = FakeSink()
    private val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val context = ReplaySessionContext()

    private class Reads : LinkedRowReads {
        var row: StoredRowRead = StoredRowRead.Found(JsonObject(mapOf("phone" to JsonPrimitive("0700"), "email" to JsonPrimitive("jo@example.test"))))
        override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims = LinkedRowClaims.Read(mapOf("jo@example.test" to "u1"))
        override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead = row
    }

    private val rowReads = Reads()

    private val session = Session(
        uid = "u1", email = "jo@example.test", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "operative", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private val inputs = LinkedRowInputs(
        profile = JsonObject(mapOf(
            "id" to JsonPrimitive("u1"),
            "email" to JsonPrimitive("jo@example.test"),
            "mobileNumber" to JsonPrimitive("0700"),
            "permissions" to JsonObject(mapOf("operativeMode" to JsonPrimitive(true))),
        )),
        roster = emptyList(),
        rows = listOf(JsonObject(mapOf("id" to JsonPrimitive("R-jo"), "email" to JsonPrimitive("jo@example.test")))),
        privatePay = true,
    )

    private inner class Open(var linked: LinkedRowInputs? = inputs) : OpenSessionReads {
        override val session: Session = this@ProfileReplayCopyTest.session
        override suspend fun bookingAccess(): ReplayBookingAccess? = null
        override suspend fun linkedRowInputs(): LinkedRowInputs? = linked
    }

    private fun TestScope.replayer(): OutboxReplayer {
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return OutboxReplayer(
            store, writer, engine, backgroundScope,
            context = context,
            rowCopier = LinkedRowCopier(engine, writer, rowReads),
        ) { 42L }
    }

    private val rowPath = "organizations/o1/operatives/R-jo"

    @Test fun aReplayedMobileNumberIsCopiedOntoTheOwnOperativesRow() = runTest {
        context.opened(Open())
        store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0712")))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf("users/u1", rowPath), sink.written.map { it.first })
        // The copy: the rulebook's fields only, a partial update with the write metadata.
        assertEquals(
            mapOf("phone" to "0712", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            sink.written[1].second,
        )
        assertEquals(JsonPrimitive("0712"), fieldsInputs.single()["user"]!!.jsonObject["mobileNumber"])
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aRemovedNumberIsCopiedAsNoNumber() = runTest {
        context.opened(Open())
        store.enqueue(partialEntry(set = emptyMap(), remove = listOf("mobileNumber")))
        replayer().replay("u1")
        assertEquals(JsonNull, fieldsInputs.single()["user"]!!.jsonObject["mobileNumber"])
    }

    @Test fun otherProfileChangesCopyNothing() = runTest {
        context.opened(Open())
        store.enqueue(partialEntry(set = mapOf("firstName" to "Jo")))
        store.enqueue(partialEntry(path = "users/u1", actionId = "notifications.own_toggles", set = mapOf("mobileNumber" to "0712")))
        store.enqueue(partialEntry(path = "users/someone-else", set = mapOf("mobileNumber" to "0712")))
        replayer().replay("u1")
        assertTrue(sink.written.none { it.first == rowPath })
        assertTrue(fieldsInputs.isEmpty())
    }

    @Test fun withNoSessionOpenTheChangeIsStillSentAndNothingIsCopied() = runTest {
        store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0712")))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
    }

    @Test fun anotherOrganisationsSessionIsNotUsed() = runTest {
        context.opened(object : OpenSessionReads {
            override val session = this@ProfileReplayCopyTest.session.copy(organizationId = "o2")
            override suspend fun bookingAccess(): ReplayBookingAccess? = null
            override suspend fun linkedRowInputs(): LinkedRowInputs? = inputs
        })
        store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0712")))
        replayer().replay("u1")
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
    }

    @Test fun aFailedCopyNeverPutsTheChangeBack() = runTest {
        context.opened(Open())
        rowReads.row = StoredRowRead.Failed("unavailable")
        store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0712")))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertTrue(store.entries.value.isEmpty())
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
    }

    @Test fun aProfileWriteFirestoreHoldsIsCopiedOnceTheServerConfirmsIt() = runTest {
        context.opened(Open())
        store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0712")))
        sink.answerAtOnce = null
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
        // Firestore confirms the held write later: then the copy (iOS copies after the awaited write, even late).
        val confirm = sink.finish!!
        sink.answerAtOnce = Result.success(Unit)
        confirm(null)
        testScheduler.runCurrent()
        assertEquals(listOf("users/u1", rowPath), sink.written.map { it.first })
    }

    @Test fun aHeldProfileWriteRefusedLaterCopiesNothing() = runTest {
        context.opened(Open())
        store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0712")))
        sink.answerAtOnce = null
        replayer().replay("u1")
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
    }

    private val record = "organizations/o1/memberDetails/u1"
    private fun account(home: String) = JsonObject(mapOf("homeOrganizationId" to JsonPrimitive(home), "mobileNumber" to JsonPrimitive("0999")))

    /** 1.195.0: a number queued in a company that is not their own is split when it is sent, by the company their account names then. */
    @Test fun aQueuedNumberGoesOnTheRecordOfTheCompanyItWasTypedIn() = runTest {
        context.opened(Open())
        sink.onServer["users/u1"] = account("o2")
        store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0712"), before = mapOf("mobileNumber" to "0700")))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf(record, rowPath), sink.written.map { it.first })
        assertEquals(mapOf("mobileNumber" to "0712", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), sink.written[0].second)
        assertEquals("the row still on the old one follows", JsonPrimitive("0700"), fieldsInputs.single()["previousMobile"])
        // The person of this company: their account, as before.
        sink.written.clear()
        sink.onServer["users/u1"] = account("o1")
        store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0713")))
        replayer().replay("u1")
        assertEquals("users/u1", sink.written.first().first)
        assertTrue(store.entries.value.isEmpty())
    }

    /** The account could not be read, or the rules do not say: the number waits, and is written nowhere. */
    @Test fun aNumberWhoseCompanyIsNotKnownStaysQueued() = runTest {
        for (state in listOf(ServerCopyState.UNREACHED, ServerCopyState.REFUSED)) {
            sink.serverSays = ServerCopy(state)
            store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0712")))
            replayer().replay("u1")
            assertEquals("$state", 1, store.entries.value.size)
        }
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noLinkedRowInputsCopyNothing() = runTest {
        context.opened(Open(linked = null))
        store.enqueue(partialEntry(set = mapOf("mobileNumber" to "0712")))
        replayer().replay("u1")
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
    }
}
