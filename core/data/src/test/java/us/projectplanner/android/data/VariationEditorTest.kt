package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OpenSessionReads
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.text

/**
 * Adding, editing and changing the status of a variation (parity A52) against canned rulebook answers.
 * `variation-save-canned.json` was made by running web's `lib/canonical` at 1.146.0 with node (its variation files are the same in 1.147.0): a function, the exact
 * arguments Android must pass and the rulebook's answer. The fake engine answers only a call whose arguments match, so
 * these tests also prove what Android passes. The real engine is tested on the emulator (`VariationSaveRulesTest`).
 */
class VariationEditorTest {
    private val canned: JsonObject = Json.parseToJsonElement(javaClass.getResource("/variation-save-canned.json")!!.readText()).jsonObject
    private fun ref(name: String): JsonElement = canned["refs"]!!.jsonObject[name]!!
    private val now = 1_797_861_900_000L

    /** Numbers by value: the packed script writes 4 where Kotlin passes 4.0. */
    private fun normal(value: JsonElement): JsonElement = when (value) {
        is JsonNull -> value
        is JsonPrimitive -> if (value.isString || value.booleanOrNull != null) value else JsonPrimitive(value.content.toDouble())
        is JsonObject -> JsonObject(value.mapValues { normal(it.value) })
        is JsonArray -> JsonArray(value.map(::normal))
    }

    private inner class Canned(private val silent: Set<String> = emptySet(), private val also: Map<String, (JsonArray) -> JsonElement> = emptyMap()) : RulebookEngine {
        val missed = mutableListOf<String>()
        /** The job's log, read inside the transaction, holds what the page shows unless a test says otherwise. */
        private val pageLog = mapOf<String, (JsonArray) -> JsonElement>("parseVariationLogDocument" to { _ -> JsonArray(existing) })
        private val calls = canned["calls"]!!.jsonArray.map { it.jsonObject }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val given = normal(args)
            calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && normal(it["args"]!!) == given }
                ?.let { return RuleAnswer.Value(it["answer"]!!) }
            (also[function] ?: pageLog[function] ?: cannedWriteRules[function])?.let { return RuleAnswer.Value(it(args)) }
            missed += "$function $args"
            return RuleAnswer.NoAnswer("not canned: $function")
        }
    }

    private class Reader(val docs: Map<String, DocumentRead>) : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = docs[path] ?: DocumentRead.Missing
        override suspend fun serverOnly(path: String): DocumentRead = serverThenCache(path)
    }

    private fun plain(value: JsonElement): Any? = when (value) {
        JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.longOrNull ?: value.content.toDouble()
        is JsonObject -> value.mapValues { plain(it.value) }
        is JsonArray -> value.map { plain(it) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun found(document: JsonElement) = DocumentRead.Found(plain(document) as Map<String, Any?>, false)

    private val session = Session(
        uid = "u1", email = "s@x.test", organizationId = "org1", organizationName = "Test organisation", timeZone = "Europe/London",
        permissionLevel = "admin", user = JsonObject(mapOf("displayName" to JsonPrimitive("Sam Lee"))), userDocument = JsonObject(emptyMap()),
    )
    private val job = VariationJob("j1", "projects", "J-1 · Station Road")

    private val base = "organizations/org1"
    private val told = mutableListOf<Pair<VariationJob, JsonObject>>()

    private fun editor(engine: Canned, sink: FakeSink, reader: DocumentReader = Reader(mapOf("$base/variations/v1" to found(ref("stored")))), online: Boolean = true): VariationEditor {
        val connected = MutableStateFlow(online)
        // Web's rules: `variations/{id}` reads its own `parentId`, so a read of one that is not there is refused.
        sink.refusesMissingRead = { it.startsWith("$base/variations/") }
        return VariationEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reader, OfflineGate(engine), connected,
            { _, j, row -> told += j to row }, nowMs = { now },
        )
    }

    private fun rows(vararg names: String) = names.map { ref(it).jsonObject }

    private val form = VariationFormInput(
        voNumber = "VO-002", heading = "Extra lighting", description = "Asked for by the client.",
        labour = rows("labour"), materials = rows("material"), customLines = rows("custom"), subcontractorLines = rows("sub"),
    )

    /** As `mergeVariationSources` gives it to the page: more fields than a new number needs. */
    private val existing = listOf(Json.parseToJsonElement("""{"id":"v1","voNumber":"VO-001","sequence":1,"numberHistory":[],"heading":"Extra socket"}""").jsonObject)

    private suspend fun VariationEditor.addTo(j: VariationJob = job, f: VariationFormInput = form, others: List<JsonObject> = existing) =
        add(session, "NEW-1", j, f, others, "VO-", 3)

    // MARK: - Add

    private val stamped = mapOf("updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")

    /** The whole document of `variations/{id}`, every date a Timestamp. */
    private val newDocument: Map<String, Any?> = mapOf(
        "id" to "NEW-1", "orgId" to "org1", "parentType" to "project", "parentId" to "j1", "parentName" to "J-1 · Station Road", "origin" to "app",
        "voNumber" to "VO-002", "sequence" to 2L, "voNumberLocked" to false, "numberHistory" to emptyList<Any>(),
        "heading" to "Extra lighting", "description" to "Asked for by the client.", "status" to "open",
        "labour" to listOf(mapOf("id" to "L1", "trade" to "Electrician", "hours" to 8L, "operatives" to 2L, "hoursEach" to 4L)),
        "materials" to listOf(mapOf("id" to "M1", "name" to "Cable", "quantity" to "2.5m", "quantityValue" to 2.5, "unit" to "m")),
        "customLines" to listOf(mapOf("id" to "C1", "name" to "Skip", "description" to "Eight yard", "quantity" to 1L, "cost" to 250L)),
        "subcontractorLines" to listOf(mapOf("id" to "S1", "subcontractorId" to "f1", "name" to "Acme", "quoteNumber" to "Q-9", "quantity" to 2L, "cost" to 99.5)),
        "evidence" to emptyList<Any>(), "totalLabourHours" to 8L, "materialLineCount" to 1L, "evidenceCount" to 0L,
        "createdByUid" to "u1", "createdByName" to "Sam Lee", "createdAt" to "TIMESTAMP($now)", "updatedByUid" to "u1",
        "statusHistory" to listOf(mapOf("status" to "open", "byUid" to "u1", "byName" to "Sam Lee", "at" to "TIMESTAMP($now)")),
        "submittedAt" to null, "closedAt" to null, "isDeleted" to false,
    )

    @Test fun addWritesTheVariationItsCopyAndTheLogTogether() = runTest {
        val engine = Canned()
        val sink = FakeSink().apply { docs["$base/settings/variations_j1"] = ref("log").jsonObject }
        assertEquals(VariationSave.Saved("NEW-1"), editor(engine, sink).addTo())
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals("one transaction", 1, sink.transactionRuns)
        val created = sink.committed.single().toMap()
        assertEquals(setOf("$base/variations/NEW-1", "$base/settings/variationItem_NEW-1"), created.keys)
        assertEquals(newDocument + stamped, created["$base/variations/NEW-1"])
        val copy = mapOf("recordType" to "variationItem", "parentId" to "j1", "parentType" to "project", "organizationId" to "org1")
        assertEquals(newDocument + copy + stamped, created["$base/settings/variationItem_NEW-1"])
        // The log keeps the job's other variation, its stored date still a Timestamp.
        val (path, log) = sink.committedUpdates.single()
        assertEquals("$base/settings/variations_j1", path)
        val items = log["items"] as List<*>
        assertEquals(setOf("v1", "NEW-1"), items.map { (it as Map<*, *>)["id"] }.toSet())
        val other = items.first { (it as Map<*, *>)["id"] == "v1" } as Map<*, *>
        assertEquals("TIMESTAMP(1797000000123)", other["createdAt"])
        assertEquals(newDocument + ("updatedAt" to "TIMESTAMP($now)"), items.first { (it as Map<*, *>)["id"] == "NEW-1" })
        assertEquals("SERVER_TIME", log["updatedAt"])
        // Told once it is saved, with the row as saved.
        assertEquals(listOf(job to ref("added")), told)
    }

    /** What is stored for a person with no name is not in the rulebook (P596): not their email, not "Unknown". */
    @Test fun aPersonWithNoNameSavesNothingThatStoresOne() = runTest {
        val engine = Canned()
        val sink = storedSink()
        val editor = editor(engine, sink)
        for (user in listOf("{}", """{"displayName":" ","email":"s@x.test"}""")) {
            val nameless = session.copy(user = Json.parseToJsonElement(user).jsonObject)
            assertEquals(VariationSave.NoName, editor.add(nameless, "NEW-1", job, form, existing, "VO-", 3))
            assertEquals(VariationSave.NoName, editor.setStatus(nameless, "v1", "submitted"))
        }
        assertEquals(0, sink.transactionRuns)
        assertTrue(told.isEmpty())
        // An edit stores the person's id only.
        val opened = editor.opened()
        val nameless = session.copy(user = JsonObject(emptyMap()))
        assertEquals(VariationSave.Saved("v1"), editor.edit(nameless, opened, opened.form().copy(heading = "Extra double socket")))
    }

    @Test fun theFirstVariationOfAJobStartsItsLog() = runTest {
        val engine = Canned()
        val sink = FakeSink()
        assertEquals(VariationSave.Saved("NEW-1"), editor(engine, sink).addTo())
        val log = sink.committed.single().toMap()["$base/settings/variations_j1"]!!
        assertEquals("j1", log["parentId"])
        assertEquals("project", log["parentType"])
        assertEquals("org1", log["organizationId"])
        assertEquals(1, (log["items"] as List<*>).size)
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aSmallWorksJobIsStoredAsSmallWork() = runTest {
        val engine = Canned()
        val sink = FakeSink()
        val plain = form.copy(labour = emptyList(), materials = emptyList(), customLines = emptyList(), subcontractorLines = emptyList())
        assertEquals(VariationSave.Saved("NEW-1"), editor(engine, sink).addTo(job.copy(kind = "smallWorks"), plain))
        assertEquals("smallWork", sink.committed.single().toMap()["$base/variations/NEW-1"]!!["parentType"])
    }

    @Test fun aNumberAlreadyUsedIsRefusedInTheRulebooksWords() = runTest {
        val sink = FakeSink()
        val result = editor(Canned(), sink).addTo(f = form.copy(voNumber = "VO-001"))
        val words = canned["calls"]!!.jsonArray.map { it.jsonObject }.first { it["function"] == JsonPrimitive("newVariationRow") && it["answer"]!!.jsonObject["row"] is JsonNull }["answer"]!!.jsonObject.text("error")!!
        assertEquals(VariationSave.Refused(words), result)
        assertEquals(0, sink.transactionRuns)
        assertTrue(told.isEmpty())
    }

    /** The job's log as another person's Add of `v9` leaves it: VO-002, the number this page also shows. */
    private val otherAdded = Json.parseToJsonElement("""{"parentId":"j1","items":[{"id":"v1","voNumber":"VO-001","sequence":1,"numberHistory":[]},{"id":"v9","voNumber":"VO-002","sequence":2,"numberHistory":[]}]}""").jsonObject
    private val taken = "VO-002 is already used on this job. Pick another number."
    private val asked = mutableListOf<JsonObject>()

    /** `newVariationRow` with someone else's VO-002 among the job's variations, as the rulebook refuses it. */
    private fun twoPeople(): Canned = Canned(
        also = mapOf(
            "parseVariationLogDocument" to { a -> a[1].jsonObject["items"]!! },
            "newVariationRow" to { a ->
                asked += a[0].jsonObject
                JsonObject(mapOf("row" to JsonNull, "error" to JsonPrimitive(taken)))
            },
        ),
    )

    @Test fun twoPeopleAddingAtOnceNeverGetTheSameNumber() = runTest {
        // The other person's save lands after this page worked out its number, before the transaction reads.
        val sink = FakeSink().apply { beforeTransaction = { docs["$base/settings/variations_j1"] = otherAdded } }
        val engine = twoPeople()
        assertEquals(VariationSave.Refused(taken), editor(engine, sink).addTo())
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals("both people's numbers are asked about", listOf("v1", "v9"), asked.single()["existing"]!!.jsonArray.map { it.jsonObject.text("id") })
        assertEquals(emptyList<Any>(), sink.committed.flatten() + sink.committedUpdates)
        assertTrue(told.isEmpty())
    }

    @Test fun aTransactionRunAgainAsksAgain() = runTest {
        // Firestore throws the first run away because the other person's save touched the log, and runs it again.
        val sink = FakeSink().apply { transactionErrors += Refusal("aborted") }
        val editor = editor(twoPeople(), sink)
        assertTrue(editor.addTo() is VariationSave.Failed)
        sink.docs["$base/settings/variations_j1"] = otherAdded
        assertEquals(VariationSave.Refused(taken), editor.addTo())
        assertEquals(emptyList<Any>(), sink.committed.flatten() + sink.committedUpdates)
    }

    @Test fun ourOwnSaveRunAgainAfterALostReplyIsNotRefusedNorSavedTwice() = runTest {
        val engine = twoPeople()
        val sink = FakeSink().apply {
            lostReplies += null
            // The second run finds this person's own variation, in the log too, and by then the other person's.
            beforeTransaction = { run -> if (run == 2) docs.putAll(savedAlready().docs + ("$base/settings/variations_j1" to otherAdded)) }
        }
        assertEquals(VariationSave.Saved("NEW-1"), editor(engine, sink).addTo())
        assertEquals(2, sink.transactionRuns)
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals("created once", 1, sink.committed.flatten().count { it.first == "$base/variations/NEW-1" })
        assertTrue("its own number is not asked about again", asked.isEmpty())
        assertEquals(1, told.size)
    }

    /** The first Save reached the server and its reply was lost; the page may show the variation by now. */
    private fun savedAlready() = FakeSink().apply {
        docs["$base/variations/NEW-1"] = ref("savedNew").jsonObject
        docs["$base/settings/variationItem_NEW-1"] = ref("savedNew").jsonObject
        docs["$base/settings/variations_j1"] = ref("log").jsonObject
    }

    private val shownToo = existing + JsonObject(mapOf("id" to JsonPrimitive("new-1"), "voNumber" to JsonPrimitive("VO-002"), "sequence" to JsonPrimitive(2), "numberHistory" to JsonArray(emptyList())))

    @Test fun saveAgainAfterALostReplyIsTheSameVariation() = runTest {
        val engine = Canned()
        val sink = savedAlready().apply { transactionErrors += Refusal("deadline-exceeded") }
        val editor = editor(engine, sink)
        assertTrue(editor.addTo() is VariationSave.Failed)
        assertTrue("nobody is told of a save that is not confirmed", told.isEmpty())
        assertEquals(VariationSave.Saved("NEW-1"), editor.addTo(others = shownToo))
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals("nothing is written over it", emptyList<Any>(), sink.committed.flatten() + sink.committedUpdates)
        assertEquals(setOf("$base/variations/NEW-1"), sink.docs.keys.filter { "/variations/" in it }.toSet())
        assertEquals(listOf(job to ref("added")), told)
    }

    @Test fun whatWasTypedAfterALostReplyGoesInAsAnEdit() = runTest {
        val engine = Canned()
        val sink = savedAlready()
        assertEquals(VariationSave.Saved("NEW-1"), editor(engine, sink).addTo(f = form.copy(heading = "Extra lighting, hall"), others = shownToo))
        assertEquals(emptyList<String>(), engine.missed)
        assertTrue("nothing is written whole", sink.committed.flatten().isEmpty())
        val updates = sink.committedUpdates.toMap()
        val change = mapOf("heading" to "Extra lighting, hall") + stamped
        assertEquals(change, updates["$base/variations/NEW-1"])
        assertEquals(change, updates["$base/settings/variationItem_NEW-1"])
        assertEquals("Extra lighting, hall", told.single().second.text("heading"))
    }

    @Test fun aRefusedAddWritesNothingAndTellsNobody() = runTest {
        val sink = FakeSink().apply { transactionErrors += Refusal("permission-denied") }
        val result = editor(Canned(), sink).addTo()
        assertTrue("$result", result is VariationSave.Failed)
        assertTrue(sink.docs.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun offlineNothingIsSavedOrQueued() = runTest {
        val sink = FakeSink()
        val editor = editor(Canned(), sink, online = false)
        val opened = ref("stored").jsonObject
        for (result in listOf(editor.addTo(), editor.edit(session, opened, form), editor.setStatus(session, "v1", "closed"))) {
            assertTrue("$result", result is VariationSave.Offline)
        }
        assertEquals(0, sink.transactionRuns)
        assertTrue(told.isEmpty())
    }

    @Test fun withoutTheRulesNothingIsWritten() = runTest {
        for (silent in listOf("newVariationRow", "variationFields", "variationItemCopyFields", "variationCopyDocumentIds", "variationLogEntryFields", "variationLogSave")) {
            val sink = FakeSink()
            assertEquals(silent, VariationSave.RulesUnavailable, editor(Canned(setOf(silent)), sink).addTo())
            assertTrue(silent, sink.docs.isEmpty())
        }
        // Without the numbers in the job's log it could hand one out twice.
        val logged = FakeSink().apply { docs["$base/settings/variations_j1"] = ref("log").jsonObject }
        assertEquals(VariationSave.RulesUnavailable, editor(Canned(setOf("parseVariationLogDocument")), logged).addTo())
        assertEquals(1, logged.docs.size)
        assertTrue(told.isEmpty())
    }

    // MARK: - Edit

    private suspend fun VariationEditor.opened(): JsonObject = (open(session, "v1") as VariationOpened.Ready).row

    private fun JsonObject.form() = VariationFormInput(
        voNumber = text("voNumber")!!, heading = text("heading")!!, description = text("description")!!,
        labour = list("labour"), materials = list("materials"), customLines = list("customLines"), subcontractorLines = list("subcontractorLines"),
    )

    private fun JsonObject.list(name: String) = this[name]!!.jsonArray.map { it.jsonObject }

    private fun storedSink(withItem: Boolean = true) = FakeSink().apply {
        docs["$base/variations/v1"] = ref("stored").jsonObject
        if (withItem) docs["$base/settings/variationItem_v1"] = ref("stored").jsonObject
        docs["$base/settings/variations_j1"] = ref("log").jsonObject
    }

    @Test fun anEditWritesOnlyWhatChangedOnAllThree() = runTest {
        val engine = Canned()
        val sink = storedSink()
        val editor = editor(engine, sink)
        val opened = editor.opened()
        assertEquals(VariationSave.Saved("v1"), editor.edit(session, opened, opened.form().copy(heading = "  Extra double socket ")))
        assertEquals(emptyList<String>(), engine.missed)
        val updates = sink.committedUpdates.toMap()
        val change = mapOf("heading" to "Extra double socket", "updatedByUid" to "u1") + stamped
        assertEquals(change, updates["$base/variations/v1"])
        assertEquals(change, updates["$base/settings/variationItem_v1"])
        val entry = (updates["$base/settings/variations_j1"]!!["items"] as List<*>).single() as Map<*, *>
        assertEquals("Extra double socket", entry["heading"])
        assertEquals("the rest of the entry as stored", "VO-001", entry["voNumber"])
        assertEquals("TIMESTAMP(1797000000123)", entry["createdAt"])
        assertTrue("nothing written whole", sink.committed.single().isEmpty())
        assertTrue("an edit tells nobody, as web and iOS", told.isEmpty())
    }

    @Test fun anOldLabourLineKeepsItsHoursBesideANewOne() = runTest {
        val sink = storedSink()
        val editor = editor(Canned(), sink)
        val opened = editor.opened()
        assertEquals(VariationSave.Saved("v1"), editor.edit(session, opened, opened.form().copy(labour = opened.list("labour") + rows("labour"))))
        val update = sink.committedUpdates.toMap()["$base/variations/v1"]!!
        assertEquals(
            listOf(mapOf("id" to "L0", "trade" to "Plasterer", "hours" to 3L), mapOf("id" to "L1", "trade" to "Electrician", "hours" to 8L, "operatives" to 2L, "hoursEach" to 4L)),
            update["labour"],
        )
        assertEquals(11L, update["totalLabourHours"])
    }

    @Test fun anUntouchedEditWritesNothing() = runTest {
        val sink = storedSink()
        val editor = editor(Canned(), sink)
        val opened = editor.opened()
        assertEquals(VariationSave.Unchanged, editor.edit(session, opened, opened.form()))
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun aMissingItemCopyIsWrittenWhole() = runTest {
        val engine = Canned()
        val sink = storedSink(withItem = false)
        val editor = editor(engine, sink)
        val opened = editor.opened()
        assertEquals(VariationSave.Saved("v1"), editor.edit(session, opened, opened.form().copy(heading = "Extra double socket")))
        assertEquals(emptyList<String>(), engine.missed)
        val copy = sink.committed.single().toMap().getValue("$base/settings/variationItem_v1")!!
        assertEquals("Extra double socket", copy["heading"])
        assertEquals("variationItem", copy["recordType"])
        assertEquals("the job's name as the variation has it", ref("stored").jsonObject.text("parentName"), copy["parentName"])
        assertEquals("VO-001", copy["voNumber"])
        assertEquals("TIMESTAMP(1797000000123)", copy["createdAt"])
    }

    @Test fun aVariationThatIsGoneIsNeverWrittenAgain() = runTest {
        val sink = FakeSink()
        val editor = editor(Canned(), sink)
        val opened = editor.opened()
        val refused = editor.edit(session, opened, opened.form().copy(heading = "Extra double socket"))
        assertTrue("web's rules refuse the read itself: $refused", refused is VariationSave.Failed)
        sink.refusesMissingRead = { false }
        val gone = canned["calls"]!!.jsonArray.map { it.jsonObject }.first { it["function"] == JsonPrimitive("EDIT_OF_MISSING_DOCUMENT_MESSAGE") }["answer"]!!.jsonPrimitive.content
        assertEquals(VariationSave.Refused(gone), editor.edit(session, opened, opened.form().copy(heading = "Extra double socket")))
        assertTrue(sink.docs.isEmpty())
    }

    @Test fun aVariationThatCannotBeReadIsNotOpened() = runTest {
        assertEquals(VariationOpened.NotRead, editor(Canned(), FakeSink(), Reader(emptyMap())).open(session, "v1"))
        assertEquals(VariationOpened.RulesUnavailable, editor(Canned(setOf("variationSaveRow")), FakeSink()).open(session, "v1"))
    }

    // MARK: - Status

    @Test fun submittedLocksTheNumberOnAllThree() = runTest {
        val engine = Canned()
        val sink = storedSink()
        assertEquals(VariationSave.Saved("v1"), editor(engine, sink).setStatus(session, "v1", "submitted"))
        assertEquals(emptyList<String>(), engine.missed)
        val updates = sink.committedUpdates.toMap()
        val change = mapOf(
            "status" to "submitted", "voNumberLocked" to true, "updatedByUid" to "u1", "submittedAt" to "TIMESTAMP($now)",
            "statusHistory" to listOf(
                mapOf("status" to "open", "byUid" to "u2", "byName" to "Al", "at" to "TIMESTAMP(1797000000123)"),
                mapOf("status" to "submitted", "byUid" to "u1", "byName" to "Sam Lee", "at" to "TIMESTAMP($now)"),
            ),
        )
        assertEquals(change + stamped, updates["$base/variations/v1"])
        assertEquals(change + stamped, updates["$base/settings/variationItem_v1"])
        val entry = (updates["$base/settings/variations_j1"]!!["items"] as List<*>).single() as Map<*, *>
        assertEquals(change, change.keys.associateWith { entry[it] })
    }

    @Test fun reopeningUnlocksTheNumberAndKeepsTheDateSent() = runTest {
        val sink = storedSink().apply { docs["$base/variations/v1"] = ref("sent").jsonObject }
        assertEquals(VariationSave.Saved("v1"), editor(Canned(), sink).setStatus(session, "v1", "open"))
        val update = sink.committedUpdates.toMap()["$base/variations/v1"]!!
        assertEquals("open", update["status"])
        assertEquals(false, update["voNumberLocked"])
        assertEquals("TIMESTAMP(1797000000123)", update["submittedAt"])
        assertEquals(3, (update["statusHistory"] as List<*>).size)
    }

    @Test fun theSameStatusAgainWritesNothing() = runTest {
        val sink = storedSink()
        assertEquals(VariationSave.Unchanged, editor(Canned(), sink).setStatus(session, "v1", "open"))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    // MARK: - The organisation's trades

    @Test fun theSavedTradesAreTheRulebooksReading() = runTest {
        val stored = Json.parseToJsonElement("""{"customTrades":["Roofer","roofer","Glazier"]}""")
        val path = "$base/settings/variationTrades"
        assertEquals(listOf("Roofer", "Glazier"), editor(Canned(), FakeSink(), Reader(mapOf(path to found(stored)))).savedTrades(session))
        assertEquals(emptyList<String>(), editor(Canned(), FakeSink(), Reader(emptyMap())).savedTrades(session))
        assertNull(editor(Canned(), FakeSink(), Reader(mapOf(path to DocumentRead.Failed(Refusal("unavailable"))))).savedTrades(session))
    }

    // MARK: - Notices

    private inner class Open(val access: ReplayBookingAccess?) : OpenSessionReads {
        override val session: Session get() = this@VariationEditorTest.session
        override suspend fun bookingAccess(): ReplayBookingAccess? = access
        override suspend fun linkedRowInputs(): LinkedRowInputs? = null
    }

    private val roster = ref("roster").jsonArray.map { it.jsonObject }
    private val written = mutableListOf<List<JsonObject>>()

    private fun notifier(engine: Canned, roster: List<JsonObject>? = this.roster): VariationNotifier {
        val context = ReplaySessionContext().apply {
            opened(Open(ReplayBookingAccess(JsonObject(emptyMap()), listOf(ref("job").jsonObject), ref("managers").jsonArray.map { it.jsonObject })))
        }
        var id = 0
        return VariationNotifier(engine, context, { roster }, Reader(emptyMap()), { org, actor, inputs, trigger ->
            assertEquals(listOf("org1", "u1", SyncWriteTrigger.USER_ACTION), listOf(org, actor, trigger))
            written += inputs
            NoticeReport(written = inputs.size)
        }, CoroutineScope(Dispatchers.Unconfined), newId = { "N${++id}" })
    }

    @Test fun addingTellsTheOtherAdminAndTheJobsManagerOnly() = runTest {
        val engine = Canned()
        assertEquals(2, notifier(engine).sendAdded(session, job, ref("added").jsonObject).written)
        assertEquals(emptyList<String>(), engine.missed)
        fun row(id: String, user: String) = Json.parseToJsonElement(
            """{"organizationId":"org1","type":"variation","title":"New variation added","message":"New variation added to J-1 · Station Road",
                "userId":"$user","relatedId":"NEW-1","catalogue":"projects","actorUserId":"u1","id":"$id"}""",
        )
        // u2 is the other admin, u3 the job's manager; never u1 (who added it), u4 (another manager) or u5 (an operative).
        assertEquals(listOf(row("N1", "u2"), row("N2", "u3")), written.single())
    }

    @Test fun changedNumbersTellTheSamePeopleNamingTheOneWhoChangedThem() = runTest {
        var given: JsonObject? = null
        val renumbered = Json.parseToJsonElement(
            """[{"organizationId":"org1","type":"variation_renumbered","title":"Variation numbers updated","message":"Variation numbers updated on J-1 · Station Road by Sam Lee",
                "userId":"u2","relatedId":"j1","actorUserId":"u1"}]""",
        )
        val engine = Canned(also = mapOf("noticePersonName" to { _ -> JsonPrimitive("Sam Lee") }, "variationRenumberedNotices" to { a -> renumbered.also { given = a[0].jsonObject } }))
        assertEquals(1, notifier(engine).sendRenumbered(session, job).written)
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals(listOf(JsonObject(renumbered.jsonArray.single().jsonObject + ("id" to JsonPrimitive("N1")))), written.single())
        assertEquals(listOf("org1", "j1", "J-1 · Station Road", "Sam Lee", "u1"), listOf("organizationId", "parentId", "parentName", "actorName", "actorUserId").map { given!!.text(it) })
        assertEquals(JsonArray(roster), given!!["roster"])
        // No name stored on the job's variations: the rulebook words it.
        notifier(engine).sendRenumbered(session, job.copy(name = ""))
        assertEquals(JsonNull, given!!["parentName"])
        assertTrue(notifier(Canned()).sendRenumbered(session, job).rulesUnavailable)
        assertEquals(1, notifier(engine, roster = null).sendRenumbered(session, job).notWritten)
    }

    @Test fun withoutARosterOrTheRulesNobodyIsTold() = runTest {
        assertEquals(1, notifier(Canned(), roster = null).sendAdded(session, job, ref("added").jsonObject).notWritten)
        assertTrue(notifier(Canned(setOf("variationAddedNotices"))).sendAdded(session, job, ref("added").jsonObject).rulesUnavailable)
        assertTrue(notifier(Canned(setOf("jobManagerUserIds"))).sendAdded(session, job, ref("added").jsonObject).rulesUnavailable)
        assertTrue(written.isEmpty())
    }
}
