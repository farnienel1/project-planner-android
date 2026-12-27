package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SubcontractorContactForm

/**
 * The sub contractor firm editor's writes (parity A46) against canned rulebook answers
 * (`subcontractor-firm-canned.json`, the packed rulebook run with node; an edit's answers were changed by hand for
 * 1.174.0). The fake engine answers only a call whose arguments match exactly, so these tests also prove what Android
 * passes: the firm as typed, the stored operatives exactly as stored and the whole firm as the editor opened it. The real engine: `SubcontractorFormRulesTest`; web's security rules:
 * `SubcontractorFirmEmulatorTest`.
 */
class SubcontractorFirmEditorTest {
    private val canned = Json.parseToJsonElement(javaClass.getResource("/subcontractor-firm-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject
    private val now = refs["now"]!!.jsonPrimitive.longOrNull!!
    private val stored = refs["stored"]!!.jsonObject
    /** The firm as the editor opened it: before Cy was added on another device. */
    private val opened = refs["opened"]!!.jsonObject

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String>) : RulebookEngine {
        val missed = mutableListOf<String>()
        val asked = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function $args")
            }
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private fun engine(vararg silent: String) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent.toSet())

    private fun session(user: String) = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = refs[user]!!.jsonObject,
    )
    private val manager = session("manager")

    /** The server holding [firm] (null: deleted) and the company's trade types. */
    private fun server(firm: JsonObject? = stored) = FakeSink().apply {
        firm?.let { docs[FIRM] = it }
        docs[TRADES] = refs["trades"]!!.jsonObject
    }

    private fun editor(engine: Canned, sink: FakeSink, online: Boolean = true) = SubcontractorFirmEditor(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reader(DocumentRead.Missing), MutableStateFlow(online),
        newId = { "n1" }, nowMs = { now }, scope = CoroutineScope(Dispatchers.Unconfined),
    )

    /** The company's stored trade types read as [answer], and nothing else read. */
    private fun reader(answer: DocumentRead) = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = if (path == TRADES) answer else error("not read: $path")
        override suspend fun serverOnly(path: String): DocumentRead = error("not read: $path")
    }

    private val dee = SubcontractorContactForm("n1", " Dee ", "Dale", "dee@x.test ", "", "Installer", "")
    private val asOpened = SubcontractorFirmInput(
        name = "Bolt Ltd", trade = "Electrical", website = "", address = "1 High Street", contacts = opened["contacts"]!!.jsonArray.map { it.jsonObject },
    )
    private val saved = mapOf("updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")

    @Suppress("UNCHECKED_CAST")
    private fun contacts(fields: Map<String, Any?>) = fields["contacts"] as List<Map<String, Any?>>

    @Test fun aNewFirmIsWrittenWholeWithTheServersTimes() = runTest {
        val engine = engine()
        val sink = server()
        val e = editor(engine, sink)
        val input = SubcontractorFirmInput(" Acme Ltd ", "Roofing", " ", "2 Low Road", e.contactsWith(emptyList(), dee)!!)
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, null, input))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/org1/subcontractors/n1", path)
        assertFalse(merge)
        assertEquals(
            saved + mapOf(
                "id" to "n1", "name" to "Acme Ltd", "subcontractorType" to "Roofing", "address" to "2 Low Road", "createdAt" to "SERVER_TIME",
                "contacts" to listOf(mapOf(
                    "id" to "n1", "name" to "Dee Dale", "email" to "dee@x.test", "contactNumber" to "", "position" to "Installer", "tradeType" to null,
                    "createdAt" to "TIMESTAMP($now)",
                )),
            ),
            fields,
        )
    }

    /** RULEBOOK §30: an edit never loses a stored operative, and a changed one keeps its time and unknown fields. */
    @Test fun aChangedOperativeIsLaidOverTheStoredList() = runTest {
        val engine = engine()
        val sink = server()
        val e = editor(engine, sink)
        val bea = opened["contacts"]!!.jsonArray[1].jsonObject
        val form = SubcontractorContactForm("c2", "Bea", "Birch", "bea@bolt.test", "", "Installer", "", createdAtMs = bea["createdAtMs"])
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, opened, asOpened.copy(contacts = e.contactsWith(asOpened.contacts, form)!!)))
        val (path, fields) = sink.committedUpdates.single()
        assertEquals(FIRM, path)
        assertTrue("a partial update, never a set", sink.sets.isEmpty() && sink.committed.flatten().isEmpty())
        assertEquals("only the operatives changed; the documents are never written", saved.keys + "contacts", fields.keys)
        val (al, bea2, cy) = contacts(fields)
        assertEquals("TIMESTAMP(1700000100123)", al["createdAt"])
        assertEquals("another app's field stays", "kept", al["webNote"])
        assertEquals("and stays a Timestamp", "TIMESTAMP(1700000500000)", al["seenAt"])
        assertEquals("bea@bolt.test", bea2["email"])
        assertEquals("TIMESTAMP(1700000200000)", bea2["createdAt"])
        assertEquals("added on another device meanwhile", "Cy Cole", cy["name"])
    }

    @Test fun aNewOperativeGoesAtTheEnd() = runTest {
        val engine = engine()
        val sink = server()
        val e = editor(engine, sink)
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, opened, asOpened.copy(contacts = e.contactsWith(asOpened.contacts, dee)!!)))
        assertEquals(listOf("c1", "c2", "c3", "n1"), contacts(sink.committedUpdates.single().second).map { it["id"] })
    }

    /**
     * A colleague renamed the firm and changed its trade, website and address since it was opened: adding an operative
     * writes the operatives alone, and changing the address writes the address alone. Before, the opened name, trade,
     * website and address were written back over theirs. The firm as opened goes to the rulebook, which leaves out what
     * this person did not change (RULEBOOK §1 "Two people edit one document", 1.174.0).
     */
    @Test fun aColleaguesChangeSinceItWasOpenedStays() = runTest {
        val changed = refs["changed"]!!.jsonObject
        val engine = engine()
        val sink = server(changed)
        val e = editor(engine, sink)
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, opened, asOpened.copy(contacts = e.contactsWith(asOpened.contacts, dee)!!)))
        assertEquals(saved.keys + "contacts", sink.committedUpdates.single().second.keys)

        val again = server(changed)
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, editor(engine, again).save(manager, opened, asOpened.copy(address = "9 New Road")))
        assertEquals(saved + ("address" to "9 New Road"), again.committedUpdates.single().second)
    }

    /**
     * A colleague added Bea's phone number since the firm was opened; this person changed her email: both stay.
     * Before 1.174.0 the whole operative was written as this person had it, so the number was emptied again.
     */
    @Test fun anOperativesEmailHereAndTheirNumberMeanwhileBothStay() = runTest {
        val engine = engine()
        val sink = server(refs["changedOperative"]!!.jsonObject)
        val e = editor(engine, sink)
        val bea = opened["contacts"]!!.jsonArray[1].jsonObject
        val form = SubcontractorContactForm("c2", "Bea", "Birch", "bea@bolt.test", "", "Installer", "", createdAtMs = bea["createdAtMs"])
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, opened, asOpened.copy(contacts = e.contactsWith(asOpened.contacts, form)!!)))
        val row = contacts(sink.committedUpdates.single().second)[1]
        assertEquals("bea@bolt.test" to "0161 496 0000", row["email"] to row["contactNumber"])
    }

    /** Firestore runs a transaction again when its answer is lost: the operative is there once, and it is saved. */
    @Test fun aLostAnswerAddsNobodyTwice() = runTest {
        val engine = engine()
        val sink = server()
        sink.beforeTransaction = { run -> if (run == 2) sink.docs[FIRM] = refs["storedWithDee"]!!.jsonObject }
        sink.lostReplies.add(null)
        val e = editor(engine, sink)
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, opened, asOpened.copy(contacts = e.contactsWith(asOpened.contacts, dee)!!)))
        assertEquals("written once", 1, sink.committedUpdates.size)
    }

    // MARK: - The company's trade types (`tradeTypeInventoryWriteFields`)

    @Test fun aNewTradeJoinsTheCompanysTradeTypesOnceTheFirmIsSaved() = runTest {
        val engine = engine()
        val sink = server()
        val e = editor(engine, sink)
        val input = SubcontractorFirmInput(" Acme Ltd ", "Roofing", " ", "2 Low Road", e.contactsWith(emptyList(), dee)!!)
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, null, input))
        assertEquals(TRADES to saved + ("trades" to listOf("Electrical", "Fixer", "Roofing")), sink.committedMerges.single())
        assertEquals("nothing canned was missed", emptyList<String>(), engine.missed)
    }

    @Test fun aTradeTheCompanyHasIsNotWrittenAgain() = runTest {
        val engine = engine()
        val sink = server()
        val e = editor(engine, sink)
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, opened, asOpened.copy(contacts = e.contactsWith(asOpened.contacts, dee)!!)))
        assertTrue("tradeTypeInventoryWriteFields" in engine.asked)
        assertTrue(sink.committedMerges.isEmpty())
    }

    @Test fun theFirmIsSavedWithoutTheTradeTypes() = runTest {
        for (silent in listOf("TRADE_TYPE_INVENTORY_DOCUMENT_ID", "tradeTypeInventoryWriteFields")) {
            val sink = server()
            val e = editor(engine(silent), sink)
            assertEquals(silent, SubcontractorFirmSave.Saved, e.save(manager, null, SubcontractorFirmInput(" Acme Ltd ", "Roofing", " ", "2 Low Road", e.contactsWith(emptyList(), dee)!!)))
            assertTrue(silent, sink.committedMerges.isEmpty())
        }
    }

    /** Known issue #682 (2): the trades colleagues added, through `parseTradeTypeInventory`. */
    @Test fun theCompanysTradeTypesAreRead() = runTest {
        suspend fun read(answer: DocumentRead, vararg silent: String): List<String>? {
            val engine = engine(*silent)
            val editor = SubcontractorFirmEditor(engine, FirestoreWriter(engine, server(), PendingWrites()), reader(answer), MutableStateFlow(true))
            return editor.companyTrades(manager).also { assertEquals(emptyList<String>(), engine.missed) }
        }
        val stored = DocumentRead.Found(mapOf("trades" to listOf("Fixer", " fixer ", "Electrical")), fromCache = false)
        assertEquals(listOf("Fixer", "Electrical"), read(stored))
        assertEquals("none stored yet", emptyList<String>(), read(DocumentRead.Missing))
        assertNull("not read", read(DocumentRead.Failed(IllegalStateException("refused"))))
        for (silent in listOf("TRADE_TYPE_INVENTORY_DOCUMENT_ID", "parseTradeTypeInventory")) assertNull(silent, read(stored, silent))
    }

    @Test fun oneTakenOffGoesAndABlankAddressIsRemoved() = runTest {
        val engine = engine()
        val sink = server()
        val result = editor(engine, sink).save(manager, opened, asOpened.copy(address = " ", contacts = asOpened.contacts.take(1)))
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, result)
        val fields = sink.committedUpdates.single().second
        assertEquals("DELETE", fields["address"])
        assertEquals(listOf("c1", "c3"), contacts(fields).map { it["id"] })
    }

    @Test fun nothingChangedWritesNothing() = runTest {
        val sink = server()
        assertEquals(SubcontractorFirmSave.NothingToSave, editor(engine(), sink).save(manager, opened, asOpened))
        assertNothingWritten("nothing changed", sink)
    }

    @Test fun nothingIsWrittenWhenItMayNotBe() = runTest {
        val offline = SubcontractorFirmSave.OnlineOnly("Connect to the internet to change this")
        // A change, so that something would be written if it might be.
        val moved = asOpened.copy(address = "9 New Road")
        for ((expected, sink, run) in listOf<Triple<SubcontractorFirmSave, FakeSink, suspend (FakeSink) -> SubcontractorFirmSave>>(
            Triple(SubcontractorFirmSave.Failed("you no longer have permission"), server()) { editor(engine(), it).save(session("operative"), opened, moved) },
            Triple(offline, server()) { editor(engine(), it, online = false).save(manager, opened, moved) },
            Triple(SubcontractorFirmSave.Failed("This was deleted on another device."), server(firm = null)) { editor(engine(), it).save(manager, opened, moved) },
            Triple(SubcontractorFirmSave.Failed("Check your connection and try again."), server().apply { transactionErrors.add(Refusal("unavailable")) }) { editor(engine(), it).save(manager, opened, moved) },
        )) {
            assertEquals(expected, run(sink))
            assertNothingWritten("$expected", sink)
        }
        for (silent in listOf("canManageSubcontractors", "offlineAvailability", "subcontractorFirmFields", "subcontractorWriteFields")) {
            val sink = server()
            assertEquals(silent, SubcontractorFirmSave.RulesUnavailable, editor(engine(silent), sink).save(manager, opened, moved))
            assertNothingWritten(silent, sink)
        }
    }

    private fun assertNothingWritten(message: String, sink: FakeSink) =
        assertTrue(message, sink.written.isEmpty() && sink.committedUpdates.isEmpty() && sink.committedMerges.isEmpty() && sink.committed.flatten().isEmpty())

    @Test fun whatMayBeSavedIsTheRulebooks() = runTest {
        val e = editor(engine(), FakeSink())
        assertEquals(true, e.firmReady(SubcontractorFirmInput(" Acme Ltd ", "Roofing")))
        assertEquals(false, e.firmReady(SubcontractorFirmInput("Acme", " ")))
        assertEquals(true, e.contactReady(dee))
        assertEquals(false, e.contactReady(dee.copy(firstName = "Dee", lastName = " ")))
        assertNull("no last name, no operative", e.contactsWith(emptyList(), dee.copy(lastName = " ")))
    }

    private companion object {
        const val FIRM = "organizations/org1/subcontractors/f1"
        const val TRADES = "organizations/org1/settings/tradeTypeInventory"
    }
}
