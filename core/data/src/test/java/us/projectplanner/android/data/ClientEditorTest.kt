package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.SyncWriteTrigger

/**
 * New, Edit and Delete Client ([ClientEditor], parity A45) against canned rulebook answers (the contract's own samples of
 * `clientCreateDocument` and `clientEditFields`): what is written is the answer plus the write metadata, and nothing is
 * written on a no, offline, or without an answer. The real engine is `ClientsJobTypesRulesTest`, web's security rules
 * `ClientsJobTypesRulesEmulatorTest` (emulator).
 */
class ClientEditorTest {
    private val asked = mutableListOf<Pair<String, JsonArray>>()

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun rules(mayOpen: Boolean = true, mayDelete: Boolean = true): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive(OFFLINE) },
        "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION" to { _ -> JsonPrimitive(NO_PERMISSION) },
        "canOpenClients" to { a -> asked += "canOpenClients" to a; JsonPrimitive(mayOpen) },
        "canDeleteClient" to { a -> asked += "canDeleteClient" to a; JsonPrimitive(mayDelete) },
        "clientCreateDocument" to { a -> asked += "clientCreateDocument" to a; CREATED },
        "clientEditFields" to { a -> asked += "clientEditFields" to a; if (a[1] == JsonObject(OPENED.filterKeys { it != "id" })) UNCHANGED else CHANGED },
    )

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val user = obj("""{"id":"u1","role":"admin"}""")
    private val typed = ClientInput("  Acme Ltd ", "office@acme.test", "020", "1 High St")
    private val told = mutableListOf<Pair<String, String>>()

    private fun editor(sink: FakeSink, rules: Map<String, (JsonArray) -> JsonElement> = rules(), online: Boolean = true): ClientEditor {
        val engine = CannedEngine(rules)
        return ClientEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), OfflineGate(engine), MutableStateFlow(online),
            notices = { _, id, name -> told += id to name }, newId = { ID }, nowMs = { 1766482200000 },
        )
    }

    private fun args(function: String) = asked.last { it.first == function }.second

    @Test fun aNewClientIsWrittenWholeThenTheAdminsHear() = runTest {
        val sink = FakeSink()
        val editor = editor(sink)
        assertEquals(ClientSave.Saved(ID), editor.create(session, user, editor.newClientId(), typed))
        assertEquals(
            JsonArray(listOf(
                obj("""{"name":"  Acme Ltd ","email":"office@acme.test","phone":"020","address":"1 High St"}"""),
                obj("""{"id":"$ID","organizationId":"org1","createdAtMs":1766482200000}"""),
            )),
            args("clientCreateDocument"),
        )
        assertEquals(JsonArray(listOf(user, obj("""{"profileLoading":false}"""))), args("canOpenClients"))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/org1/clients/$ID", path)
        assertEquals(
            mapOf(
                "id" to ID, "name" to "Acme Ltd", "contactPerson" to "", "email" to "office@acme.test", "phone" to "020", "address" to "1 High St",
                "organizationId" to "org1", "createdAt" to "TIMESTAMP(1766482200000)", "updatedAt" to "SERVER_TIME", "updatedBy" to "u1", "updatedFrom" to "android",
            ),
            fields,
        )
        assertEquals(listOf(ID to "Acme Ltd"), told)
    }

    @Test fun anEditWritesOnlyWhatChanged() = runTest {
        val sink = FakeSink()
        val input = ClientInput("Acme Group", "office@acme.test", "020", "1 High St")
        assertEquals(ClientSave.Saved("C1"), editor(sink).edit(session, user, OPENED, input))
        assertEquals("the client as the form was opened, then the boxes", JsonArray(listOf(OPENED, input.json())), args("clientEditFields"))
        assertEquals(
            listOf("organizations/org1/clients/C1" to mapOf("name" to "Acme Group", "updatedAt" to "SERVER_TIME", "updatedBy" to "u1", "updatedFrom" to "android")),
            sink.written,
        )
        assertTrue("nobody is told of an edit", told.isEmpty())
    }

    @Test fun anEditThatChangesNothingWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(ClientSave.NothingToSave, editor(sink).edit(session, user, OPENED, ClientInput("Acme Ltd", "office@acme.test", "020", "1 High St")))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aClientDeletedMeanwhileIsNotBroughtBack() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("not-found")) }
        assertEquals(ClientSave.Failed("This was deleted on another device."), editor(sink).edit(session, user, OPENED, typed))
    }

    @Test fun deleteIsOneDeleteAskedOfTheRulebookFirst() = runTest {
        val sink = FakeSink()
        assertEquals(ClientSave.Saved("C1"), editor(sink).delete(session, user, "C1"))
        assertEquals(listOf(listOf("organizations/org1/clients/C1" to null)), sink.committed)

        val kept = FakeSink()
        assertEquals(ClientSave.Failed(NO_PERMISSION), editor(kept, rules(mayDelete = false)).delete(session, user, "C1"))
        assertTrue(kept.committed.isEmpty())
    }

    /** `canDeleteClient` is not the whole server rule (it also wants the home company), so its refusal is told plainly. */
    @Test fun theServersRefusalIsInTheRulebooksWords() = runTest {
        val sink = FakeSink().apply { transactionErrors += Refusal("permission-denied") }
        assertEquals(ClientSave.Failed(NO_PERMISSION), editor(sink).delete(session, user, "C1"))
        val create = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        assertEquals(ClientSave.Failed(NO_PERMISSION), editor(create).create(session, user, ID, typed))
        assertTrue("nothing was saved, so nobody is told", told.isEmpty())
    }

    @Test fun offlineNothingIsSavedOrDeleted() = runTest {
        val sink = FakeSink()
        val editor = editor(sink, online = false)
        assertEquals(ClientSave.OnlineOnly(OFFLINE), editor.blocked())
        assertEquals(ClientSave.OnlineOnly(OFFLINE), editor.create(session, user, ID, typed))
        assertEquals(ClientSave.OnlineOnly(OFFLINE), editor.edit(session, user, OPENED, typed))
        assertEquals(ClientSave.OnlineOnly(OFFLINE), editor.delete(session, user, "C1"))
        assertTrue(sink.written.isEmpty() && sink.committed.isEmpty())
    }

    @Test fun somebodyTheRulebookKeepsOutSavesNothing() = runTest {
        val sink = FakeSink()
        val editor = editor(sink, rules(mayOpen = false))
        assertEquals(ClientSave.Failed(NO_PERMISSION), editor.create(session, user, ID, typed))
        assertEquals(ClientSave.Failed(NO_PERMISSION), editor.edit(session, user, OPENED, typed))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withoutAnAnswerNothingIsWritten() = runTest {
        for (silent in listOf("canOpenClients", "offlineAvailability", "clientCreateDocument", "syncWriteAllowed", "writeMetadataFields")) {
            val sink = FakeSink()
            assertEquals(silent, ClientSave.RulesUnavailable, editor(sink, rules() - silent).create(session, user, ID, typed))
            assertTrue(silent, sink.written.isEmpty())
        }
        val sink = FakeSink()
        assertEquals(ClientSave.RulesUnavailable, editor(sink, rules() - "clientEditFields").edit(session, user, OPENED, typed))
        assertEquals(ClientSave.RulesUnavailable, editor(sink, rules() - "canDeleteClient").delete(session, user, "C1"))
        assertTrue(sink.written.isEmpty() && sink.committed.isEmpty())
    }

    /** A slow server: the form waits, and the admins hear only once the server has the client. */
    @Test fun aLateAnswerIsFollowed() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val waiting = editor(sink).create(session, user, ID, typed) as ClientSave.WaitingForServer
        assertTrue(told.isEmpty())
        sink.finish!!(null)
        assertEquals(ClientSave.Saved(ID), waiting.confirmation.outcome())
        assertEquals(listOf(ID to "Acme Ltd"), told)
    }

    // MARK: - "New Client Created"

    private val roster = listOf(obj("""{"id":"u2","role":"admin","isActive":true}"""))
    private val rows = listOf(obj("""{"id":"N1","type":"client_created","userId":"u2","actorUserId":"u1","organizationId":"org1"}"""))

    @Test fun theNoticesAreTheRulebooksRows() = runTest {
        val sent = mutableListOf<List<Any>>()
        val engine = CannedEngine(mapOf("clientCreatedNotices" to { a -> asked += "clientCreatedNotices" to a; JsonArray(rows) }))
        val notifier = ClientCreatedNotifier(engine, { roster }, { org, uid, inputs, trigger -> sent += listOf(org, uid, inputs, trigger); NoticeReport(written = inputs.size) }, this)
        assertEquals(NoticeReport(written = 1), notifier.send(session.copy(email = "ann@example.test", userDocument = obj("""{"firstName":"Ann"}""")), ID, "Acme Ltd"))
        val (client, context) = args("clientCreatedNotices")
        assertEquals(obj("""{"id":"$ID","name":"Acme Ltd"}"""), client)
        assertEquals(JsonPrimitive("org1"), context.jsonObject["organizationId"])
        assertEquals(JsonArray(roster), context.jsonObject["roster"])
        val actor = context.jsonObject["actor"]!!.jsonObject
        assertEquals(listOf("u1", "Ann", "ann@example.test"), listOf("id", "firstName", "email").map { (actor[it] as JsonPrimitive).content })
        assertEquals(listOf(listOf("org1", "u1", rows, SyncWriteTrigger.USER_ACTION)), sent)
    }

    @Test fun withoutAnAnswerOrARosterNobodyIsTold() = runTest {
        val never = NoticeRowWriter { _, _, _, _ -> error("nothing to send") }
        assertEquals(NoticeReport(rulesUnavailable = true), ClientCreatedNotifier(CannedEngine(emptyMap()), { roster }, never, this).send(session, ID, "Acme Ltd"))
        assertEquals(NoticeReport(notWritten = 1), ClientCreatedNotifier(CannedEngine(emptyMap()), { null }, never, this).send(session, ID, "Acme Ltd"))
    }

    private companion object {
        const val ID = "0F8FAD5B-D9CB-469F-A165-70867728950E"
        const val OFFLINE = "Connect to the internet to change this"
        const val NO_PERMISSION = "You don't have permission"

        fun parse(text: String) = Json.parseToJsonElement(text).jsonObject
        val OPENED = parse("""{"id":"C1","name":"Acme Ltd","email":"office@acme.test","phone":"020","address":"1 High St"}""")
        val CREATED = parse(
            """{"ok":true,"documentId":"$ID","set":{"id":"$ID","name":"Acme Ltd","contactPerson":"","email":"office@acme.test","phone":"020",
               "address":"1 High St","organizationId":"org1","createdAt":1766482200000},"timestampFields":["createdAt"],"serverTimeFields":["updatedAt"],"withWriteMetadata":true}""",
        )
        val UNCHANGED = parse("""{"set":{},"remove":[],"serverTimeFields":[],"changed":false}""")
        val CHANGED = parse("""{"set":{"name":"Acme Group"},"remove":[],"serverTimeFields":["updatedAt"],"changed":true}""")
    }
}
