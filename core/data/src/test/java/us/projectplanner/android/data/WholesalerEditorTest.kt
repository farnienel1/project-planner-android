package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The wholesaler editor's writes (parity A51) against canned rulebook answers. `wholesaler-editor-canned.json` was
 * produced by running the packed `canonical-business.js` 1.128.0 with node: each entry of `calls` is a function, the
 * exact arguments Android must pass and the rulebook's answer. The fake engine answers only a call whose arguments match
 * exactly, so these tests also prove the input Android builds: the sheet as typed and the stored contacts exactly as
 * stored to `wholesalerFields` (P68 a), the role to `canManageWholesalers` (P256), then `wholesalerWriteFields`. Nothing
 * here decides what is stored: the tests check the editor writes what the answers say, where they say, and nothing when
 * it may not. The real engine is tested on the emulator (`WholesalerRulesTest`).
 */
class WholesalerEditorTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/wholesaler-editor-canned.json")!!.readText()).jsonObject
    private val stored: JsonObject = canned["refs"]!!.jsonObject["stored"]!!.jsonObject
    private val now: Long = canned["refs"]!!.jsonObject["now"]!!.jsonPrimitive.longOrNull!!

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function $args")
            }
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private class FakeReader(var answer: DocumentRead) : DocumentReader {
        val asked = mutableListOf<String>()
        override suspend fun serverThenCache(path: String): DocumentRead = answer
        override suspend fun serverOnly(path: String): DocumentRead { asked += path; return answer }
    }

    private fun engine(silent: Set<String> = emptySet()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent)

    /** A manager (`taskViewerRole` of an empty user document): `canManageWholesalers` allows. */
    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    /** An operative: `canManageWholesalers` says no. */
    private val operative = session.copy(permissionLevel = "operative", userDocument = JsonObject(mapOf("role" to JsonPrimitive("operative"))))

    @Suppress("UNCHECKED_CAST")
    private fun plain(value: JsonElement): Any? = when (value) {
        JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.longOrNull ?: value.content.toDouble()
        is JsonObject -> value.mapValues { plain(it.value) }
        is JsonArray -> value.map { plain(it) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun storedRead(fromCache: Boolean = false) = DocumentRead.Found(plain(stored) as Map<String, Any?>, fromCache)

    private fun editor(engine: Canned, sink: FakeSink, reader: FakeReader = FakeReader(storedRead()), online: Boolean = true) = WholesalerEditor(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reader, MutableStateFlow(online),
        newId = { "w1" }, nowMs = { now },
    )

    private val newFirm = WholesalerInput(
        name = " Acme Supplies ", trade = "Electrical", address = "  ", accountNumber = " 123 ",
        contacts = listOf(
            WholesalerContactInput("n1", "Sam Supplies", "sam@acme.test", " 07700 900123 ", isPrimary = true),
            // No email: `wholesalerFields` leaves it out, as iOS and web.
            WholesalerContactInput("n9", "Bob", "", ""),
        ),
    )

    private val bolt = WholesalerInput(
        name = "Bolt Trade", trade = "Fixings", address = "1 High Street", accountNumber = "ACC-9",
        contacts = listOf(
            WholesalerContactInput("C1", "Al", "al@bolt.test", "07700 900001", isPrimary = true),
            WholesalerContactInput("C2", "Bea", "bea@bolt.test", "", isPrimary = false),
        ),
    )

    @Suppress("UNCHECKED_CAST")
    private fun contacts(fields: Map<String, Any?>) = fields["contacts"] as List<Map<String, Any?>>

    @Test fun aNewFirmIsTheRulebooksFieldsWithTheWriteMetadata() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).save(session, null, newFirm)
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/org1/wholesalers/w1", path)
        assertFalse("a new firm is written whole", merge)
        assertEquals(
            mapOf(
                "id" to "w1", "name" to "Acme Supplies", "trade" to "Electrical", "accountNumber" to "123", "primaryContactId" to "n1",
                "contacts" to listOf(mapOf(
                    "id" to "n1", "name" to "Sam Supplies", "email" to "sam@acme.test", "isPrimary" to true, "phone" to "07700 900123",
                    // A Firestore Timestamp of the moment it was added, as iOS writes `Timestamp(date:)`.
                    "createdAt" to "TIMESTAMP($now)",
                )),
                "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME", "createdAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    @Test fun anEditWritesTheContactsAndThePrimaryTogetherKeepingWhatOthersStored() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val reader = FakeReader(storedRead())
        val input = bolt.copy(contacts = listOf(
            bolt.contacts[0].copy(phone = "", isPrimary = false),
            bolt.contacts[1].copy(phone = "07700 900002", isPrimary = true),
            WholesalerContactInput("n2", "Cy", "cy@bolt.test"),
        ))
        val result = editor(engine, sink, reader).save(session, "w2", input)
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        assertEquals(listOf("organizations/org1/wholesalers/w2"), reader.asked)
        val (path, fields) = sink.written.single()
        assertEquals("organizations/org1/wholesalers/w2", path)
        assertTrue("a partial update, never a set", sink.sets.isEmpty())
        assertEquals(setOf("contacts", "primaryContactId", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("C2", fields["primaryContactId"])
        val (al, bea, cy) = contacts(fields)
        // The stored row's time and the field web wrote are kept; a cleared mobile is '' (`wholesalerFields`).
        assertEquals(mapOf(
            "id" to "C1", "name" to "Al", "email" to "al@bolt.test", "isPrimary" to false, "phone" to "",
            "createdAt" to "TIMESTAMP(1700000100123)", "webNote" to "kept",
        ), al)
        assertEquals(true, bea["isPrimary"])
        assertEquals("07700 900002", bea["phone"])
        assertEquals("TIMESTAMP(1700000200000)", bea["createdAt"])
        assertEquals("TIMESTAMP($now)", cy["createdAt"])
        assertEquals(false, cy["isPrimary"])
    }

    @Test fun whoMayIsTheRulebooks() = runTest {
        val e = editor(engine(), FakeSink())
        assertEquals(true, e.mayManage(session))
        assertEquals(false, e.mayManage(operative))
        assertEquals(null, editor(engine(setOf("canManageWholesalers")), FakeSink()).mayManage(session))
    }

    @Test fun someoneTheRulebookRefusesWritesNothing() = runTest {
        val sink = FakeSink()
        val e = editor(engine(), sink)
        val refused = WholesalerSave.Failed("you no longer have permission")
        assertEquals(refused, e.save(operative, null, newFirm))
        assertEquals(refused, e.delete(operative, "w2"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.committed.isEmpty())
    }

    @Test fun anEditOfTheTradeAloneLeavesTheContactsAsStored() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).save(session, "w2", bolt.copy(trade = "Electrical", address = " "))
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        assertEquals(
            mapOf("trade" to "Electrical", "address" to "DELETE", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            sink.written.single().second,
        )
    }

    @Test fun editingAFirmDeletedElsewhereIsRefusedNeverRecreated() = runTest {
        val sink = FakeSink()
        val result = editor(engine(), sink, FakeReader(DocumentRead.Missing)).save(session, "w2", bolt)
        assertEquals(WholesalerSave.Failed("This was deleted on another device."), result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noWriteIsBuiltOnThisPhonesCopy() = runTest {
        val sink = FakeSink()
        val result = editor(engine(), sink, FakeReader(storedRead(fromCache = true))).save(session, "w2", bolt)
        assertEquals(WholesalerSave.Failed("Please try again."), result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineNothingIsWrittenAndTheRulebookSaysWhy() = runTest {
        val sink = FakeSink()
        val e = editor(engine(), sink, online = false)
        val offline = WholesalerSave.OnlineOnly("Connect to the internet to change this")
        assertEquals(offline, e.blocked())
        assertEquals(offline, e.save(session, null, newFirm))
        assertEquals(offline, e.delete(session, "w2"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.committed.isEmpty())
    }

    @Test fun deleteIsOneDeleteOfTheFirm() = runTest {
        val sink = FakeSink()
        assertEquals(WholesalerSave.Saved, editor(engine(), sink).delete(session, "w2"))
        assertEquals(listOf(listOf("organizations/org1/wholesalers/w2" to null)), sink.committed)
    }

    @Test fun withoutARulebookAnswerNothingIsWritten() = runTest {
        for (silent in listOf("taskViewerRole", "canManageWholesalers", "wholesalerFields", "wholesalerWriteFields", "offlineAvailability")) {
            val sink = FakeSink()
            assertEquals(silent, WholesalerSave.RulesUnavailable, editor(engine(setOf(silent)), sink).save(session, null, newFirm))
            assertTrue(silent, sink.written.isEmpty())
        }
    }

    @Test fun theRulebookPicksThePrimaryWhenItGoes() = runTest {
        val e = editor(engine(), FakeSink())
        val left = listOf(WholesalerContactInput("C2", "Bea", "bea@bolt.test"), WholesalerContactInput("n2", "Cy", ""))
        assertEquals("C2", e.primaryContactId(left))
    }

    @Test fun theFormCheckIsTheRulebooks() = runTest {
        val e = editor(engine(), FakeSink())
        assertEquals(null, e.formCheck(newFirm, null))
        assertEquals(WholesalerSave.Incomplete("Add the wholesaler’s name."), e.formCheck(newFirm.copy(name = " "), null))
        assertEquals(WholesalerSave.RulesUnavailable, editor(engine(setOf("wholesalerFields")), FakeSink()).formCheck(newFirm, null))
    }

    /**
     * A firm whose only contact is stored without an id and with a name only. The sheet's form check is given the
     * stored contacts exactly as stored ([WholesalerEditor.storedContacts]), the same rows the save passes, so both ask
     * `wholesalerFields` the same question and give the same answer: Save is never on for a save that is refused.
     */
    @Test fun theFormCheckAndTheSaveAgreeOnAContactStoredWithoutAnId() = runTest {
        val refs = canned["refs"]!!.jsonObject
        @Suppress("UNCHECKED_CAST")
        val noId = DocumentRead.Found(plain(refs["storedNoId"]!!) as Map<String, Any?>, fromCache = false)
        val sink = FakeSink()
        val engine = engine()
        val e = editor(engine, sink, FakeReader(noId))
        val input = WholesalerInput(
            name = "Old Firm",
            contacts = listOf(WholesalerContactInput(refs["derivedNoId"]!!.jsonPrimitive.content, "Old", "", "", isPrimary = true)),
        )
        val stored = e.storedContacts(session, "w3")
        assertEquals(refs["storedNoId"]!!.jsonObject["contacts"], stored)
        val refused = WholesalerSave.Incomplete("Add at least one contact with name and email.")
        assertEquals(engine.missed.toString(), refused, e.formCheck(input, stored))
        assertEquals(engine.missed.toString(), refused, e.save(session, "w3", input))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun storedContactsThatCannotBeReadAreNoAnswer() = runTest {
        val e = editor(engine(), FakeSink(), FakeReader(DocumentRead.Failed(RuntimeException("offline"))))
        assertEquals(null, e.storedContacts(session, "w2"))
        assertEquals(JsonNull, editor(engine(), FakeSink(), FakeReader(DocumentRead.Missing)).storedContacts(session, "w2"))
    }

    @Test fun anIncompleteFirmIsNotWrittenAndTheRulebookSaysWhy() = runTest {
        val sink = FakeSink()
        assertEquals(
            WholesalerSave.Incomplete("Add the wholesaler’s name."),
            editor(engine(), sink).save(session, null, newFirm.copy(name = " ")),
        )
        assertTrue(sink.written.isEmpty())
    }
}
