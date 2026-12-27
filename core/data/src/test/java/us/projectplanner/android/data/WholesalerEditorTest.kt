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
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.ServerReason
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The wholesaler editor's writes (parity A51) against canned rulebook answers. `wholesaler-editor-canned.json` was
 * produced by running the packed `canonical-business.js` 1.128.0 with node: each entry of `calls` is a function, the
 * exact arguments Android must pass and the rulebook's answer. The fake engine answers only a call whose arguments match
 * exactly, so these tests also prove the input Android builds: the sheet as typed and the stored contacts exactly as
 * stored to `wholesalerFields` (P68 a), an edit with the firm as the sheet opened it (1.174.0; those answers were written
 * by hand from web's `lib/canonical`), the role to `canManageWholesalers` (P256), then `wholesalerWriteFields`. Nothing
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
        override suspend fun serverThenCache(path: String): DocumentRead { asked += path; return answer }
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

    /** The server holding [firm] as `wholesalers/w2` (null: deleted). */
    private fun server(firm: JsonObject? = stored) = FakeSink().apply { firm?.let { docs[FIRM] = it } }

    private fun assertNothingWritten(message: String, sink: FakeSink) =
        assertTrue(message, sink.written.isEmpty() && sink.committedUpdates.isEmpty() && sink.committed.flatten().isEmpty())

    private val newFirm = WholesalerInput(
        name = " Acme Supplies ", trade = "Electrical", address = "  ", accountNumber = " 123 ",
        contacts = listOf(
            WholesalerContactInput("n1", "Sam Supplies", "sam@acme.test", " 07700 900123 ", isPrimary = true),
            // Left empty: `wholesalerFields` leaves it out, as iOS and web.
            WholesalerContactInput("n9"),
        ),
    )

    private val bolt = WholesalerInput(
        name = "Bolt Trade", trade = "Fixings", address = "1 High Street", accountNumber = "ACC-9",
        contacts = listOf(
            WholesalerContactInput("C1", "Al", "al@bolt.test", "07700 900001", isPrimary = true),
            WholesalerContactInput("C2", "Bea", "bea@bolt.test", "", isPrimary = false),
        ),
    )

    /** Bolt Trade as the sheet opened it. */
    private val opened = WholesalerOpened("w2", bolt)

    /** What a colleague saved since: another address and account number, Al's email, and Cy, who is the primary contact now. */
    private val changed = canned["refs"]!!.jsonObject["changed"]!!.jsonObject

    private val saved = mapOf("updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")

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
        val sink = server()
        val input = bolt.copy(contacts = listOf(
            bolt.contacts[0].copy(phone = "", isPrimary = false),
            bolt.contacts[1].copy(phone = "07700 900002", isPrimary = true),
            WholesalerContactInput("n2", "Cy", "cy@bolt.test"),
        ))
        val result = editor(engine, sink).save(session, opened, input)
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        val (path, fields) = sink.committedUpdates.single()
        assertEquals(FIRM, path)
        assertTrue("a partial update, never a set", sink.sets.isEmpty() && sink.committed.flatten().isEmpty())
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
        val sink = server()
        val result = editor(engine, sink).save(session, opened, bolt.copy(trade = "Electrical", address = " "))
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        assertEquals(saved + mapOf("trade" to "Electrical", "address" to "DELETE"), sink.committedUpdates.single().second)
    }

    /**
     * RULEBOOK §1 "Two people edit one document": a colleague changed the address, the account number and Al's email, and
     * added Cy as the primary contact, since the sheet opened. Changing the trade writes the trade alone. Before, the
     * opened address, account number and contacts were written back over theirs.
     */
    @Test fun aColleaguesChangeSinceItWasOpenedStays() = runTest {
        val engine = engine()
        val sink = server(changed)
        val result = editor(engine, sink).save(session, opened, bolt.copy(trade = "Electrical"))
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        assertEquals(saved + ("trade" to "Electrical"), sink.committedUpdates.single().second)
    }

    /** And Al's phone changed here goes beside the email they changed; Cy stays, still the primary contact, as stored. */
    @Test fun oneContactsPhoneHereAndTheirEmailMeanwhileBothStay() = runTest {
        val engine = engine()
        val sink = server(changed)
        val input = bolt.copy(trade = "Electrical", contacts = listOf(bolt.contacts[0].copy(phone = "07700 900009"), bolt.contacts[1]))
        val result = editor(engine, sink).save(session, opened, input)
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        val fields = sink.committedUpdates.single().second
        assertEquals("the address and account number are not written", saved.keys + setOf("trade", "contacts", "primaryContactId"), fields.keys)
        assertEquals("C3", fields["primaryContactId"])
        val (al, bea, cy) = contacts(fields)
        assertEquals("new@bolt.test" to "07700 900009", al["email"] to al["phone"])
        assertEquals("another app's field stays", "kept", al["webNote"])
        assertEquals("Bea", bea["name"])
        assertEquals(mapOf("id" to "C3", "name" to "Cy", "email" to "cy@bolt.test", "isPrimary" to true, "createdAt" to "TIMESTAMP(1700000300123)"), cy)
    }

    @Test fun nothingChangedWritesNothing() = runTest {
        val engine = engine()
        val sink = server()
        val result = editor(engine, sink).save(session, opened, bolt)
        assertEquals(engine.missed.toString(), WholesalerSave.NothingToSave, result)
        assertNothingWritten("nothing changed", sink)
    }

    /** Firestore runs a transaction again when its answer is lost: nothing is left to write, and it is saved. */
    @Test fun aLostAnswerIsStillSaved() = runTest {
        val engine = engine()
        val sink = server()
        sink.beforeTransaction = { run -> if (run == 2) sink.docs[FIRM] = canned["refs"]!!.jsonObject["storedWithTrade"]!!.jsonObject }
        sink.lostReplies.add(null)
        val result = editor(engine, sink).save(session, opened, bolt.copy(trade = "Electrical"))
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        assertEquals("written once", 1, sink.committedUpdates.size)
    }

    @Test fun editingAFirmDeletedElsewhereIsRefusedNeverRecreated() = runTest {
        val sink = server(firm = null)
        val result = editor(engine(), sink).save(session, opened, bolt.copy(trade = "Electrical"))
        assertEquals(WholesalerSave.Failed("This was deleted on another device."), result)
        assertNothingWritten("deleted", sink)
    }

    /** The firm is read inside the transaction that writes it: this phone's copy (an older one here) is never asked. */
    @Test fun noWriteIsBuiltOnThisPhonesCopy() = runTest {
        val engine = engine()
        val sink = server(changed)
        val reader = FakeReader(storedRead(fromCache = true))
        val result = editor(engine, sink, reader).save(session, opened, bolt.copy(trade = "Electrical"))
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        assertTrue(reader.asked.isEmpty())
        assertEquals("one transaction", 1, sink.transactionRuns)
        assertTrue("and no write beside it", sink.written.isEmpty())
    }

    @Test fun aRefusedEditSaysWhy() = runTest {
        val sink = server().apply { transactionErrors.add(Refusal("unavailable")) }
        assertEquals(WholesalerSave.Failed("Check your connection and try again.", ServerReason("Check your connection and try again.")), editor(engine(), sink).save(session, opened, bolt.copy(trade = "Electrical")))
        assertNothingWritten("refused", sink)
        val left = bolt.copy(contacts = listOf(WholesalerContactInput("n9", "Bob", "", "", isPrimary = true)))
        val engine = engine()
        val incomplete = server()
        val result = editor(engine, incomplete).save(session, opened, left)
        assertEquals(engine.missed.toString(), WholesalerSave.Incomplete("Add at least one contact with name and email."), result)
        assertNothingWritten("no complete contact", incomplete)
    }

    @Test fun offlineNothingIsWrittenAndTheRulebookSaysWhy() = runTest {
        val sink = FakeSink()
        val e = editor(engine(), sink, online = false)
        val offline = WholesalerSave.OnlineOnly("Connect to the internet to change this")
        assertEquals(offline, e.blocked())
        assertEquals(offline, e.save(session, null, newFirm))
        assertEquals(offline, e.save(session, opened, bolt.copy(trade = "Electrical")))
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
            val edited = server()
            assertEquals(silent, WholesalerSave.RulesUnavailable, editor(engine(setOf(silent)), edited).save(session, opened, bolt.copy(trade = "Electrical")))
            assertNothingWritten(silent, edited)
        }
    }

    @Test fun theRulebookPicksThePrimaryWhenItGoes() = runTest {
        val e = editor(engine(), FakeSink())
        val left = listOf(WholesalerContactInput("C2", "Bea", "bea@bolt.test"), WholesalerContactInput("n2", "Cy", ""))
        assertEquals("C2", e.primaryContactId(left))
    }

    @Test fun theFormCheckIsTheRulebooks() = runTest {
        val e = editor(engine(), FakeSink())
        assertEquals(null, e.formCheck(null, newFirm, null))
        assertEquals(WholesalerSave.Incomplete("Add the wholesaler’s name."), e.formCheck(null, newFirm.copy(name = " "), null))
        assertEquals(WholesalerSave.RulesUnavailable, editor(engine(setOf("wholesalerFields")), FakeSink()).formCheck(null, newFirm, null))
    }

    /**
     * A firm whose only contact is stored without an id and with a name only. The sheet's form check is given the firm as
     * opened and the stored contacts exactly as stored ([WholesalerEditor.storedContacts]), the same as the save, so both
     * ask `wholesalerFields` the same question and give the same answer: Save is never on for a save that is refused.
     * The contact is found by the id the reader gave it (1.156.0, P290), so changing the trade keeps it.
     */
    @Test fun theFormCheckAndTheSaveAgreeOnAContactStoredWithoutAnId() = runTest {
        val refs = canned["refs"]!!.jsonObject
        val storedNoId = refs["storedNoId"]!!.jsonObject
        val id = refs["derivedNoId"]!!.jsonPrimitive.content
        @Suppress("UNCHECKED_CAST")
        val noId = DocumentRead.Found(plain(storedNoId) as Map<String, Any?>, fromCache = false)
        val path = "organizations/org1/wholesalers/w3"
        val sink = FakeSink().apply { docs[path] = storedNoId }
        val engine = engine()
        val e = editor(engine, sink, FakeReader(noId))
        val old = WholesalerInput(name = "Old Firm", contacts = listOf(WholesalerContactInput(id, "Old", "", "", isPrimary = true)))
        val opened = WholesalerOpened("w3", old)
        val stored = e.storedContacts(session, "w3")
        assertEquals(storedNoId["contacts"], stored)
        assertEquals(engine.missed.toString(), null, e.formCheck(opened, old.copy(trade = "Fixings"), stored))
        val result = e.save(session, opened, old.copy(trade = "Fixings"))
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        val fields = sink.committedUpdates.single { it.first == path }.second
        assertEquals("Fixings", fields["trade"])
        assertEquals(listOf(id to "Old"), contacts(fields).map { it["id"] to it["name"] })
    }

    @Test fun storedContactsThatCannotBeReadAreNoAnswer() = runTest {
        val e = editor(engine(), FakeSink(), FakeReader(DocumentRead.Failed(RuntimeException("offline"))))
        assertEquals(null, e.storedContacts(session, "w2"))
        assertEquals(JsonNull, editor(engine(), FakeSink(), FakeReader(DocumentRead.Missing)).storedContacts(session, "w2"))
    }

    /**
     * A contact with something typed in it that `wholesalerFields` would drop beside a complete one: nothing is saved, and
     * the answer names it. Before, Bob was never stored and clearing Bea's email removed her, each called saved.
     */
    @Test fun aContactTheSaveWouldLeaveOutIsRefusedByName() = runTest {
        suspend fun assertRefused(why: String, id: String, opened: WholesalerOpened?, input: WholesalerInput) {
            val engine = engine()
            val sink = server()
            val result = editor(engine, sink).save(session, opened, input)
            assertEquals("$why ${engine.missed}", WholesalerSave.Incomplete("Add at least one contact with name and email.", id), result)
            assertNothingWritten(why, sink)
        }
        val (al, bea) = bolt.contacts
        assertRefused("no email, in a new firm", "n9", null, newFirm.copy(contacts = listOf(newFirm.contacts[0], WholesalerContactInput("n9", "Bob"))))
        assertRefused("a stored contact's email cleared", "C2", opened, bolt.copy(contacts = listOf(al, bea.copy(email = ""))))
        assertRefused("a stored contact's name cleared", "C2", opened, bolt.copy(contacts = listOf(al, bea.copy(name = " "))))
        assertRefused("only a mobile", "n9", opened, bolt.copy(contacts = bolt.contacts + WholesalerContactInput("n9", phone = "07700 900123")))
    }

    /** Bea was stored without an email before: a mobile typed for her is saved, and she is no reason to refuse. */
    @Test fun aContactStoredWithoutAnEmailStillSaves() = runTest {
        val engine = engine()
        val sink = server(canned["refs"]!!.jsonObject["storedHalf"]!!.jsonObject)
        val half = bolt.copy(contacts = listOf(bolt.contacts[0], bolt.contacts[1].copy(email = "")))
        val input = half.copy(contacts = listOf(half.contacts[0], half.contacts[1].copy(phone = "07700 900002")))
        val result = editor(engine, sink).save(session, WholesalerOpened("w2", half), input)
        assertEquals(engine.missed.toString(), WholesalerSave.Saved, result)
        val (al, bea) = contacts(sink.committedUpdates.single().second)
        assertEquals("al@bolt.test", al["email"])
        assertEquals(listOf("C2", "Bea", "", "07700 900002"), listOf("id", "name", "email", "phone").map { bea[it] })
    }

    /** "Add contact" pressed and nothing typed: the row is left out without a word, as before. */
    @Test fun aRowLeftEmptyIsNoReasonToRefuse() = runTest {
        val engine = engine()
        val sink = server()
        val result = editor(engine, sink).save(session, opened, bolt.copy(contacts = bolt.contacts + WholesalerContactInput("n9", name = " ")))
        assertEquals(engine.missed.toString(), WholesalerSave.NothingToSave, result)
        assertNothingWritten("nothing changed", sink)
    }

    @Test fun anIncompleteFirmIsNotWrittenAndTheRulebookSaysWhy() = runTest {
        val sink = FakeSink()
        assertEquals(
            WholesalerSave.Incomplete("Add the wholesaler’s name."),
            editor(engine(), sink).save(session, null, newFirm.copy(name = " ")),
        )
        assertTrue(sink.written.isEmpty())
    }

    private companion object {
        const val FIRM = "organizations/org1/wholesalers/w2"
    }
}
