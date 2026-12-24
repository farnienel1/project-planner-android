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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SubcontractorContactForm

/**
 * The sub contractor firm editor's writes (parity A46) against canned rulebook answers
 * (`subcontractor-firm-canned.json`, the packed rulebook 1.164.0 run with node). The fake engine answers only a call
 * whose arguments match exactly, so these tests also prove what Android passes: the firm as typed, the stored operatives
 * exactly as stored and the ones the editor opened. The real engine: `SubcontractorFormRulesTest`; web's security rules:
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
        override suspend fun serverThenCache(path: String): DocumentRead = answer
        override suspend fun serverOnly(path: String): DocumentRead = answer
    }

    private fun engine(vararg silent: String) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent.toSet())

    private fun session(user: String) = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = refs[user]!!.jsonObject,
    )
    private val manager = session("manager")

    private fun plain(value: JsonElement): Any? = when (value) {
        JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.longOrNull ?: value.content.toDouble()
        is JsonObject -> value.mapValues { plain(it.value) }
        is JsonArray -> value.map { plain(it) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun storedRead(fromCache: Boolean = false) = DocumentRead.Found(plain(stored) as Map<String, Any?>, fromCache)

    private fun editor(engine: Canned, sink: FakeSink, read: DocumentRead = storedRead(), online: Boolean = true) = SubcontractorFirmEditor(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), FakeReader(read), MutableStateFlow(online),
        newId = { "n1" }, nowMs = { now },
    )

    private val dee = SubcontractorContactForm("n1", " Dee ", "Dale", "dee@x.test ", "", "Installer", "")
    private val asOpened = SubcontractorFirmInput(
        name = "Bolt Ltd", trade = "Electrical", website = "", address = "1 High Street", contacts = opened["contacts"]!!.jsonArray.map { it.jsonObject },
    )
    private val saved = mapOf("updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")

    @Suppress("UNCHECKED_CAST")
    private fun contacts(fields: Map<String, Any?>) = fields["contacts"] as List<Map<String, Any?>>

    @Test fun aNewFirmIsWrittenWholeWithTheServersTimes() = runTest {
        val engine = engine()
        val sink = FakeSink()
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
        val sink = FakeSink()
        val e = editor(engine, sink)
        val bea = opened["contacts"]!!.jsonArray[1].jsonObject
        val form = SubcontractorContactForm("c2", "Bea", "Birch", "bea@bolt.test", "", "Installer", "", createdAtMs = bea["createdAtMs"])
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, opened, asOpened.copy(contacts = e.contactsWith(asOpened.contacts, form)!!)))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/org1/subcontractors/f1", path)
        assertTrue("a partial update, never a set", sink.sets.isEmpty())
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
        val sink = FakeSink()
        val e = editor(engine, sink)
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, e.save(manager, opened, asOpened.copy(contacts = e.contactsWith(asOpened.contacts, dee)!!)))
        assertEquals(listOf("c1", "c2", "c3", "n1"), contacts(sink.written.single().second).map { it["id"] })
    }

    @Test fun oneTakenOffGoesAndABlankAddressIsRemoved() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).save(manager, opened, asOpened.copy(address = " ", contacts = asOpened.contacts.take(1)))
        assertEquals(engine.missed.toString(), SubcontractorFirmSave.Saved, result)
        val fields = sink.written.single().second
        assertEquals("DELETE", fields["address"])
        assertEquals(listOf("c1", "c3"), contacts(fields).map { it["id"] })
    }

    @Test fun nothingChangedWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(SubcontractorFirmSave.NothingToSave, editor(engine(), sink).save(manager, opened, asOpened))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun nothingIsWrittenWhenItMayNotBe() = runTest {
        val offline = SubcontractorFirmSave.OnlineOnly("Connect to the internet to change this")
        for ((expected, run) in listOf<Pair<SubcontractorFirmSave, suspend (FakeSink) -> SubcontractorFirmSave>>(
            SubcontractorFirmSave.Failed("you no longer have permission") to { editor(engine(), it).save(session("operative"), opened, asOpened) },
            offline to { editor(engine(), it, online = false).save(manager, opened, asOpened) },
            SubcontractorFirmSave.Failed("This was deleted on another device.") to { editor(engine(), it, DocumentRead.Missing).save(manager, opened, asOpened) },
            SubcontractorFirmSave.Failed("Please try again.") to { editor(engine(), it, storedRead(fromCache = true)).save(manager, opened, asOpened) },
        )) {
            val sink = FakeSink()
            assertEquals(expected, run(sink))
            assertTrue("$expected", sink.written.isEmpty())
        }
        for (silent in listOf("canManageSubcontractors", "offlineAvailability", "subcontractorFirmFields", "subcontractorWriteFields")) {
            val sink = FakeSink()
            assertEquals(silent, SubcontractorFirmSave.RulesUnavailable, editor(engine(silent), sink).save(manager, opened, asOpened))
            assertTrue(silent, sink.written.isEmpty())
        }
    }

    @Test fun whatMayBeSavedIsTheRulebooks() = runTest {
        val e = editor(engine(), FakeSink())
        assertEquals(true, e.firmReady(SubcontractorFirmInput(" Acme Ltd ", "Roofing")))
        assertEquals(false, e.firmReady(SubcontractorFirmInput("Acme", " ")))
        assertEquals(true, e.contactReady(dee))
        assertEquals(false, e.contactReady(dee.copy(firstName = "Dee", lastName = " ")))
        assertNull("no last name, no operative", e.contactsWith(emptyList(), dee.copy(lastName = " ")))
    }
}
