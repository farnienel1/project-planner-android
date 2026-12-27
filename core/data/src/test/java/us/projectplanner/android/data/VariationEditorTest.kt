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
import us.projectplanner.android.rulebook.StoredDocument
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
    /** The calls for a variation that is only in the older settings copies, made with node from the packed rulebook 1.167.0. */
    private val cannedCopies: JsonObject = Json.parseToJsonElement(javaClass.getResource("/variation-copies-canned.json")!!.readText()).jsonObject
    private fun ref(name: String): JsonElement = canned["refs"]!!.jsonObject[name] ?: cannedCopies["refs"]!!.jsonObject[name]!!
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
        private val pageLog = mapOf<String, (JsonArray) -> JsonElement>("parseVariationLogDocument" to { _ -> JsonArray(existing) },
            // timesheetNotices.ts `personSignatureName`: first name and surname, else the email.
            "personSignatureName" to { a ->
                val user = a[0].jsonObject
                fun word(key: String) = (user[key] as? JsonPrimitive)?.content.orEmpty()
                JsonPrimitive("${word("firstName")} ${word("surname")}".trim().ifEmpty { word("email") })
            },
            // `variationParentIdForms`: the job's id as it is, in capitals and in small letters.
            "variationParentIdForms" to { a -> JsonArray(listOf(a[0], JsonPrimitive(a[0].jsonPrimitive.content.uppercase()))) },
            "parseVariationDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
            "VARIATION_RENUMBER_COPIES_FAILED_TEXT" to { _ -> JsonPrimitive(copyFailed) },
        )
        private val calls = (canned["calls"]!!.jsonArray + cannedCopies["calls"]!!.jsonArray).map { it.jsonObject }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            // The canned job's log was never saved before; when it was changes no answer here ([logFull]).
            val given = normal(JsonArray(args.map { if (it is JsonObject && "items" in it) JsonObject(it - "updatedAt") else it }))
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
        permissionLevel = "admin", user = JsonObject(mapOf("firstName" to JsonPrimitive("Sam"), "surname" to JsonPrimitive("Lee"))), userDocument = JsonObject(emptyMap()),
    )
    private val job = VariationJob("j1", "projects", "J-1 · Station Road")

    private val base = "organizations/org1"
    private val told = mutableListOf<Pair<VariationJob, JsonObject>>()

    private val copyFailed = "The copy older iPhone builds read did not all update — save again."

    /** The variations of `j1` the server has: [sink]'s. */
    private inner class Reads(private val sink: FakeSink, private val failing: String? = null) : UserDeleteReads {
        var asked = 0
        override suspend fun document(path: String): ServerRead<JsonObject?> = error("not read")
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            asked++
            assertEquals(Triple("$base/variations", "parentId", listOf("j1", "J1")), Triple(collectionPath, inField, inValues))
            assertEquals("never the page's own query, which Firestore answers from the listener's copy", 10_000L, limit)
            failing?.let { return ServerRead.Failed(it, "The connection was lost.") }
            return ServerRead.Found(sink.docs.filter { (path, data) -> path.startsWith("$collectionPath/") && data.text("parentId") in inValues }.map { (path, data) -> StoredDocument(path.substringAfterLast('/'), data) })
        }
    }

    private fun editor(
        engine: Canned, sink: FakeSink, reader: DocumentReader = Reader(mapOf("$base/variations/v1" to found(ref("stored")))),
        online: Boolean = true, reads: UserDeleteReads = Reads(sink),
    ): VariationEditor {
        val connected = MutableStateFlow(online)
        // Web's rules: `variations/{id}` reads its own `parentId`, so a read of one that is not there is refused.
        sink.refusesMissingRead = { it.startsWith("$base/variations/") }
        return VariationEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reader, reads, OfflineGate(engine), connected,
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

    /** As web and the iPhone: a person with no name is stored by their email (`personSignatureName`). */
    @Test fun aPersonWithNoNameIsStoredByTheirEmail() = runTest {
        val engine = Canned()
        assertEquals("Sam Lee", variationActorName(engine, session))
        assertEquals("s@x.test", variationActorName(engine, session.copy(user = JsonObject(mapOf("email" to JsonPrimitive("s@x.test"))))))
        val silent = Canned(silent = setOf("personSignatureName"))
        val sink = storedSink()
        assertEquals(VariationSave.RulesUnavailable, editor(silent, sink).addTo())
        assertEquals(VariationSave.RulesUnavailable, editor(silent, sink).setStatus(session, "v1", "submitted"))
        assertEquals(0, sink.transactionRuns)
    }

    /** With neither a name nor an email, web stores "Someone" and iOS "Unknown", and no rule says which (P596): nothing is saved. */
    @Test fun aPersonWithNeitherSavesNothingThatStoresOne() = runTest {
        val engine = Canned()
        val sink = storedSink()
        val editor = editor(engine, sink)
        for (user in listOf("{}", """{"firstName":" ","email":""}""")) {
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

    /** Known issue #1581: a colleague's VO-002 is in neither the page nor the job's log, only among the job's variations. */
    @Test fun aNumberThePageAndTheLogBothMissIsNotGivenAgain() = runTest {
        // Saved by an older iPhone, so under the job's id in capitals; and another job's, which never counts.
        fun theirs(parentId: String) = Json.parseToJsonElement("""{"voNumber":"VO-002","sequence":2,"numberHistory":[],"parentId":"$parentId"}""").jsonObject
        val sink = FakeSink().apply {
            docs["$base/variations/v9"] = theirs("J1")
            docs["$base/variations/vx"] = theirs("j2")
        }
        val engine = twoPeople()
        assertEquals(VariationSave.Refused(taken), editor(engine, sink).addTo())
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals(listOf("v1", "v9"), asked.single()["existing"]!!.jsonArray.map { it.jsonObject.text("id") })
        assertEquals(emptyList<Any>(), sink.committed.flatten() + sink.committedUpdates)
        assertTrue(told.isEmpty())
    }

    @Test fun withoutTheJobsVariationsNothingIsAdded() = runTest {
        val sink = FakeSink()
        val reads = Reads(sink, failing = "aborted")
        assertEquals(VariationSave.Failed("The connection was lost."), editor(Canned(), sink, reads = reads).addTo())
        assertEquals("asked once", 1 to 1, reads.asked to sink.transactionRuns)
        val offline = editor(Canned(), sink, reads = Reads(sink, failing = "unavailable")).addTo()
        assertTrue("$offline", offline is VariationSave.Offline)
        assertEquals(VariationSave.RulesUnavailable, editor(Canned(silent = setOf("variationParentIdForms")), sink).addTo())
        // A transaction that ends by itself is still committed, and can be run again with another wait for the list.
        assertEquals("each ended where the list failed", emptyList<Any>(), sink.committed)
        assertTrue(told.isEmpty())
    }

    // MARK: - A job's log with no room left (known issue #1582)

    /** Firestore refuses a document over 1 MiB, and everything saved with it. */
    private fun FakeSink.logFull() = apply {
        docs["$base/settings/variations_j1"] = JsonObject(ref("log").jsonObject + ("updatedAt" to JsonPrimitive(5)))
        transactionErrors += Refusal("invalid-argument")
    }

    private fun assertOnlyTheTimeOf(log: Map<String, Any?>?) = assertEquals("no entry, only when it was last saved", mapOf("updatedAt" to "SERVER_TIME"), log)

    @Test fun aFullLogStopsNoAdd() = runTest {
        val engine = Canned()
        val sink = FakeSink().logFull()
        assertEquals(VariationSave.Saved("NEW-1", copyFailed), editor(engine, sink).addTo())
        assertEquals(emptyList<String>(), engine.missed)
        val created = sink.committed.flatten().toMap()
        assertEquals(setOf("$base/variations/NEW-1", "$base/settings/variationItem_NEW-1"), created.keys)
        assertEquals(newDocument + stamped, created["$base/variations/NEW-1"])
        assertOnlyTheTimeOf(sink.committedUpdates.toMap()["$base/settings/variations_j1"])
        assertEquals("told once, as of any other", listOf(job to ref("added")), told)
    }

    /** The log could not take the first of the two entries either, so the colleague's number is in none: the second run reads the job's variations again. */
    @Test fun aNumberTakenBetweenTheTwoRunsIsRefused() = runTest {
        val sink = FakeSink().logFull()
        val engine = Canned(also = mapOf("newVariationRow" to { a ->
            val taken = a[0].jsonObject["existing"]!!.jsonArray.any { it.jsonObject.text("id") == "v9" }
            if (taken) JsonObject(mapOf("row" to JsonNull, "error" to JsonPrimitive(this@VariationEditorTest.taken))) else JsonObject(mapOf("row" to ref("added"), "error" to JsonNull))
        }))
        val colleague = Json.parseToJsonElement("""{"voNumber":"VO-002","sequence":2,"numberHistory":[],"parentId":"j1"}""").jsonObject
        sink.beforeTransaction = { run -> if (run == 2) sink.docs["$base/variations/v9"] = colleague }
        assertEquals(VariationSave.Refused(taken), editor(engine, sink).addTo(f = form.copy(heading = "Extra lighting, hall")))
        assertEquals(emptyList<Any>(), sink.committed.flatten() + sink.committedUpdates)
    }

    /**
     * Two people add to a job whose log is full. The other's save lands after this one was read and sent, so Firestore runs this
     * one again; the log cannot show their number, so the job's variations must be asked for again too.
     */
    @Test fun aNumberTakenWhileASaveWithoutItsLogRunsAgainIsRefused() = runTest {
        val colleague = Json.parseToJsonElement("""{"voNumber":"VO-002","sequence":2,"numberHistory":[],"parentId":"j1"}""").jsonObject
        val sink = FakeSink().logFull()
        // Their save arrives once this one has read what it asked for: before the repeated run only.
        sink.clashes = 1
        sink.beforeTransaction = { run -> if (run == 3) sink.docs["$base/variations/v9"] = colleague }
        val engine = Canned(also = mapOf("newVariationRow" to { a ->
            if (a[0].jsonObject["existing"]!!.jsonArray.any { it.jsonObject.text("id") == "v9" }) JsonObject(mapOf("row" to JsonNull, "error" to JsonPrimitive(taken)))
            else JsonObject(mapOf("row" to ref("added"), "error" to JsonNull))
        }))
        assertEquals(VariationSave.Refused(taken), editor(engine, sink).addTo())
        assertEquals("the full log's own second run, and the one after the clash", 3, sink.transactionRuns)
        assertEquals(emptyList<Any>(), sink.committed.flatten() + sink.committedUpdates)
        assertTrue(told.isEmpty())
    }

    /** Saved without its log, the reply lost: Save again finds the variation, and still says the copy did not update. */
    @Test fun saveAgainAfterALostReplyStillSaysTheLogIsWithoutIt() = runTest {
        val engine = Canned()
        val sink = FakeSink().logFull().apply { lostReplies += Refusal("deadline-exceeded") }
        val editor = editor(engine, sink)
        assertTrue(editor.addTo() is VariationSave.Failed)
        sink.docs.putAll(savedAlready().docs - "$base/settings/variations_j1")
        assertEquals(VariationSave.Saved("NEW-1", copyFailed), editor.addTo())
        assertEquals("saved once", 1, sink.committed.flatten().count { it.first == "$base/variations/NEW-1" })
        assertEquals(1, told.size)
    }

    @Test fun aFullLogStopsNoEditNorStatus() = runTest {
        val engine = Canned()
        for (change in listOf("edit", "status")) {
            val sink = storedSink().logFull()
            val editor = editor(engine, sink)
            val saved = if (change == "edit") editor.opened().let { editor.edit(session, it, it.form().copy(heading = "  Extra double socket ")) } else editor.setStatus(session, "v1", "submitted")
            assertEquals(change, VariationSave.Saved("v1", copyFailed), saved)
            assertEquals(change, emptyList<String>(), engine.missed)
            val updates = sink.committedUpdates.toMap()
            assertEquals(change, setOf("$base/variations/v1", "$base/settings/variationItem_v1", "$base/settings/variations_j1"), updates.keys)
            assertEquals(change, updates["$base/variations/v1"], updates["$base/settings/variationItem_v1"])
            assertOnlyTheTimeOf(updates["$base/settings/variations_j1"])
        }
    }

    /** Another refusal, and a second one of the save without the log, are said as before. Without the rulebook's words nothing is saved. */
    @Test fun onlyAFullLogIsLeftOut() = runTest {
        val refused = storedSink().apply { transactionErrors += Refusal("permission-denied") }
        assertTrue(editor(Canned(), refused).setStatus(session, "v1", "submitted") is VariationSave.Failed)
        assertEquals(1, refused.transactionRuns)
        val twice = storedSink().logFull().apply { transactionErrors += Refusal("invalid-argument") }
        assertTrue(editor(Canned(), twice).setStatus(session, "v1", "submitted") is VariationSave.Failed)
        assertEquals(2, twice.transactionRuns)
        val silent = storedSink().logFull()
        assertEquals(VariationSave.RulesUnavailable, editor(Canned(silent = setOf("VARIATION_RENUMBER_COPIES_FAILED_TEXT")), silent).setStatus(session, "v1", "submitted"))
        assertEquals(emptyList<Any>(), refused.committedUpdates + twice.committedUpdates + silent.committedUpdates)
    }

    @Test fun aSecondSaveAfterAFailedOneAsksAgain() = runTest {
        // The first Save fails, the other person's lands, then Save is pressed again.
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

    /** Saved, its files did not arrive and it could not be read again: Save on the same form is the same variation, told once (known issue #1261). */
    @Test fun aFormSavedAgainAfterItsFilesFailedTellsNobodyTwice() = runTest {
        val engine = Canned()
        val sink = FakeSink().apply { docs["$base/settings/variations_j1"] = ref("log").jsonObject }
        val editor = editor(engine, sink)
        assertEquals(VariationSave.Saved("NEW-1"), editor.addTo())
        sink.docs.putAll(savedAlready().docs)
        assertEquals(VariationSave.Saved("NEW-1"), editor.addTo(others = shownToo))
        assertEquals(emptyList<String>(), engine.missed)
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

    private fun labourOf(document: Any?) = ((document as Map<*, *>)["labour"] as List<*>).map { (it as Map<*, *>)["id"] }

    /** Known issue #1590: Al saved a painter's line after this form opened. Failed before: the second save dropped the first one's line. */
    @Test fun twoPeopleEachAddingALineKeepBoth() = runTest {
        val engine = Canned()
        val sink = storedSink()
        val editor = editor(engine, sink)
        val opened = editor.opened()
        sink.beforeTransaction = {
            for (path in listOf("variations/v1", "settings/variationItem_v1")) sink.docs["$base/$path"] = ref("theirs").jsonObject
            sink.docs["$base/settings/variations_j1"] = ref("theirLog").jsonObject
        }
        assertEquals(VariationSave.Saved("v1"), editor.edit(session, opened, opened.form().copy(labour = opened.list("labour") + rows("labour"))))
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals("one transaction for all three", 1, sink.transactionRuns)
        val updates = sink.committedUpdates.toMap()
        val entry = (updates["$base/settings/variations_j1"]!!["items"] as List<*>).single() as Map<*, *>
        for ((where, document) in mapOf("the variation" to updates["$base/variations/v1"], "its copy" to updates["$base/settings/variationItem_v1"], "the job's log" to entry)) {
            assertEquals(where, listOf("L0", "L9", "L1"), labourOf(document))
            assertEquals("$where: the hours of all three", 16L, (document as Map<*, *>)["totalLabourHours"])
        }
    }

    /** The first save went in and its reply was lost. The line it added is taken off before Save is pressed again: it goes, Al's stays. */
    @Test fun aLineTakenOffAfterALostReplyGoes() = runTest {
        val engine = Canned()
        val sink = storedSink().apply { lostReplies += Refusal("deadline-exceeded") }
        val editor = editor(engine, sink)
        val opened = editor.opened()
        assertTrue(editor.edit(session, opened, opened.form().copy(labour = opened.list("labour") + rows("labour"))) is VariationSave.Failed)
        for (path in listOf("variations/v1", "settings/variationItem_v1")) sink.docs["$base/$path"] = ref("both").jsonObject
        sink.docs["$base/settings/variations_j1"] = ref("bothLog").jsonObject
        assertEquals(VariationSave.Saved("v1"), editor.edit(session, opened, opened.form().copy(heading = "Extra double socket")))
        assertEquals(emptyList<String>(), engine.missed)
        val change = sink.committedUpdates.last { it.first == "$base/variations/v1" }.second
        assertEquals("Extra double socket" to listOf("L0", "L9"), change["heading"] to labourOf(change))
    }

    /** The same after a new variation's: Al's line on it, which this form never had, is not taken for one it took off. */
    @Test fun aLineSomebodyAddedToOurNewVariationStays() = runTest {
        val engine = Canned()
        val sink = FakeSink().apply {
            docs["$base/settings/variations_j1"] = ref("log").jsonObject
            lostReplies += Refusal("deadline-exceeded")
        }
        val editor = editor(engine, sink)
        assertTrue(editor.addTo() is VariationSave.Failed)
        sink.docs["$base/settings/variations_j1"] = ref("log").jsonObject
        for (path in listOf("variations/NEW-1", "settings/variationItem_NEW-1")) sink.docs["$base/$path"] = ref("newTheirs").jsonObject
        sink.committedUpdates.clear()
        assertEquals(VariationSave.Saved("NEW-1"), editor.addTo(f = form.copy(heading = "Extra lighting, hall"), others = shownToo))
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals(mapOf("heading" to "Extra lighting, hall") + stamped, sink.committedUpdates.toMap()["$base/variations/NEW-1"])
        assertEquals("told once", 1, told.size)
    }

    /** And when Android closed the app in between, so what was sent is not known: a line that is not on the form is left alone. */
    @Test fun aLineSomebodyAddedStaysAfterTheAppWasClosedToo() = runTest {
        val engine = Canned()
        val sink = FakeSink().apply {
            docs["$base/settings/variations_j1"] = ref("log").jsonObject
            for (path in listOf("variations/NEW-1", "settings/variationItem_NEW-1")) docs["$base/$path"] = ref("newTheirs").jsonObject
        }
        assertEquals(VariationSave.Saved("NEW-1"), editor(engine, sink).addTo(f = form.copy(heading = "Extra lighting, hall"), others = shownToo))
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals(mapOf("heading" to "Extra lighting, hall") + stamped, sink.committedUpdates.toMap()["$base/variations/NEW-1"])
    }

    /** Deleted on the website while it was open here. Failed before: "saved", on a record nobody sees any more. */
    @Test fun aVariationDeletedMeanwhileIsNotSaved() = runTest {
        val gone = VariationSave.Refused(canned["calls"]!!.jsonArray.map { it.jsonObject }.first { it["function"] == JsonPrimitive("EDIT_OF_MISSING_DOCUMENT_MESSAGE") }["answer"]!!.jsonPrimitive.content)
        fun deleted(name: String) = JsonObject(ref(name).jsonObject + ("isDeleted" to JsonPrimitive(true)))
        val sink = storedSink()
        val editor = editor(Canned(), sink)
        val opened = editor.opened()
        for (path in listOf("variations/v1", "settings/variationItem_v1")) sink.docs["$base/$path"] = deleted("stored")
        assertEquals(gone, editor.edit(session, opened, opened.form().copy(heading = "Extra double socket")))
        assertEquals("its status", gone, editor.setStatus(session, "v1", "submitted", "j1"))
        assertEquals("a file", gone, editor.removeEvidence(session, "v1", "E1", "j1"))
        // A new one that went in, its reply lost: Save again is not told that it is there.
        for (path in listOf("variations/NEW-1", "settings/variationItem_NEW-1")) sink.docs["$base/$path"] = deleted("savedNew")
        assertEquals(gone.copy(removed = true), editor.addTo(others = shownToo))
        assertEquals(emptyList<Any>(), sink.committed.flatten() + sink.committedUpdates)
        assertTrue(told.isEmpty())
    }

    /** Rulebook 1.201.0: removed between the read of a save and its commit, so Firestore runs it again: that run reads it as gone too. */
    @Test fun aVariationRemovedWhileAnEditIsBeingSavedIsNotSaved() = runTest {
        val gone = canned["calls"]!!.jsonArray.map { it.jsonObject }.first { it["function"] == JsonPrimitive("EDIT_OF_MISSING_DOCUMENT_MESSAGE") }["answer"]!!.jsonPrimitive.content
        val sink = storedSink().apply {
            clashes = 1
            beforeTransaction = { run -> if (run == 2) docs["$base/variations/v1"] = JsonObject(docs.getValue("$base/variations/v1") + ("isDeleted" to JsonPrimitive(true))) }
        }
        val editor = editor(Canned(), sink)
        val opened = editor.opened()
        assertEquals(VariationSave.Refused(gone), editor.edit(session, opened, opened.form().copy(heading = "Extra double socket")))
        assertEquals("the first run would have saved it", 2, sink.transactionRuns)
        assertEquals(emptyList<Any>(), sink.committed.flatten() + sink.committedUpdates)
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

    // MARK: - Only in the older settings copies (known issue #511)

    /** No `variations/v1`: the job's page shows it from its [item] copy and the job's [log]. */
    private fun copiesOnly(item: String?, log: String?): Pair<FakeSink, Reader> {
        val docs = listOfNotNull(item?.let { "$base/settings/variationItem_v1" to ref(it).jsonObject }, log?.let { "$base/settings/variations_j1" to ref(it).jsonObject }).toMap()
        return FakeSink().apply { this.docs += docs } to Reader(docs.mapValues { found(it.value) })
    }

    @Test fun aVariationOnlyInTheCopiesIsEditedAndGetsItsOwnDocument() = runTest {
        val engine = Canned()
        val (sink, reader) = copiesOnly(item = "stored", log = "log")
        val editor = editor(engine, sink, reader)
        assertEquals("the job is what says where its copies are", VariationOpened.NotRead, editor.open(session, "v1"))
        val opened = (editor.open(session, "v1", "j1") as VariationOpened.Ready).row
        assertEquals("Extra socket", opened.text("heading"))
        assertEquals(VariationSave.Saved("v1"), editor.edit(session, opened, opened.form().copy(heading = "Extra double socket")))
        assertEquals(emptyList<String>(), engine.missed)
        val (path, whole) = sink.committed.single().single()
        assertEquals("$base/variations/v1", path)
        assertEquals(listOf("v1", "org1", "j1", "project", "VO-001", "Extra double socket", false), listOf("id", "orgId", "parentId", "parentType", "voNumber", "heading", "isDeleted").map { whole!![it] })
        assertEquals("everything the copy held", listOf(wall + ("sizeBytes" to 0L)), whole!!["evidence"])
        assertEquals("TIMESTAMP(1797000000123)", whole["createdAt"])
        assertEquals(stamped, stamped.keys.associateWith { whole[it] })
        // Its copies take only what changed, as every edit's do.
        val updates = sink.committedUpdates.toMap()
        assertEquals(setOf("$base/settings/variationItem_v1", "$base/settings/variations_j1"), updates.keys)
        assertEquals(mapOf("heading" to "Extra double socket", "updatedByUid" to "u1") + stamped, updates["$base/settings/variationItem_v1"])
        val entry = (updates["$base/settings/variations_j1"]!!["items"] as List<*>).single() as Map<*, *>
        assertEquals("Extra double socket", entry["heading"])
        assertTrue("an edit tells nobody", told.isEmpty())
    }

    @Test fun aJobsLogWithoutTheVariationGetsItWhole() = runTest {
        val engine = Canned()
        val (sink, reader) = copiesOnly(item = "stored", log = "otherLog")
        val editor = editor(engine, sink, reader)
        val opened = (editor.open(session, "v1", "j1") as VariationOpened.Ready).row
        assertEquals(VariationSave.Saved("v1"), editor.edit(session, opened, opened.form().copy(heading = "Extra double socket")))
        assertEquals(emptyList<String>(), engine.missed)
        val entries = (sink.committedUpdates.toMap()["$base/settings/variations_j1"]!!["items"] as List<*>).map { it as Map<*, *> }
        assertEquals(setOf("v0", "v1"), entries.map { it["id"] }.toSet())
        val mine = entries.single { it["id"] == "v1" }
        assertEquals(listOf("VO-001", "Extra double socket", "By the door."), listOf("voNumber", "heading", "description").map { mine[it] })
    }

    @Test fun aVariationOnlyInTheJobsLogGetsAStatus() = runTest {
        val engine = Canned()
        val (sink, reader) = copiesOnly(item = null, log = "smallLog")
        val editor = editor(engine, sink, reader)
        assertEquals("small works, as its log says", "smallWork", (editor.open(session, "v1", "j1") as VariationOpened.Ready).row.text("parentType"))
        assertEquals(VariationSave.Saved("v1"), editor.setStatus(session, "v1", "submitted", "j1"))
        assertEquals(emptyList<String>(), engine.missed)
        val created = sink.committed.single().toMap()
        assertEquals(setOf("$base/variations/v1", "$base/settings/variationItem_v1"), created.keys)
        for (document in created.values) {
            assertEquals(listOf("submitted", true, "j1", "smallWork", "TIMESTAMP($now)"), listOf("status", "voNumberLocked", "parentId", "parentType", "submittedAt").map { document!![it] })
        }
        assertEquals("variationItem", created.getValue("$base/settings/variationItem_v1")!!["recordType"])
        val entry = (sink.committedUpdates.single().second["items"] as List<*>).single() as Map<*, *>
        assertEquals("submitted", entry["status"])
    }

    /** The page shows the newest copy, so that is the one that is changed (`mergeVariationSources`). */
    @Test fun theNewerOfTheTwoCopiesIsTheOneChanged() = runTest {
        val engine = Canned()
        val (sink, reader) = copiesOnly(item = "stored", log = "newerLog")
        val editor = editor(engine, sink, reader)
        assertEquals("Newer socket", (editor.open(session, "v1", "j1") as VariationOpened.Ready).row.text("heading"))
        assertEquals(VariationSave.Saved("v1"), editor.setStatus(session, "v1", "submitted", "j1"))
        assertEquals(emptyList<String>(), engine.missed)
        val created = sink.committed.single().toMap()
        assertEquals("the old copy is brought up to date", setOf("$base/variations/v1", "$base/settings/variationItem_v1"), created.keys)
        for (document in created.values) assertEquals(listOf("Newer socket", "submitted"), listOf("heading", "status").map { document!![it] })
    }

    /** Nothing leaves the list of removed files (§24), whichever copy is the newer one, and `variationFields` has no such field. */
    @Test fun theRecordOfRemovedFilesGoesIntoEveryWholeDocument() = runTest {
        val old = mapOf("path" to "p/old.jpg", "name" to "old.jpg", "removedBy" to "u9", "removedAt" to "TIMESTAMP(1796000000005)")
        val gone = mapOf("path" to "organizations/org1/variations/v1/wall.jpg", "name" to "wall.jpg", "removedBy" to "u1", "removedAt" to "TIMESTAMP($now)")

        // Its own copy is the newer one: that takes the change, and the new document the whole record.
        val engine = Canned()
        val (sink, reader) = copiesOnly(item = "itemRemoved", log = "log")
        assertEquals(VariationSave.Saved("v1"), editor(engine, sink, reader).removeEvidence(session, "v1", "E1", "j1"))
        assertEquals(emptyList<String>(), engine.missed)
        val (path, whole) = sink.committed.single().single()
        assertEquals("$base/variations/v1", path)
        for (document in listOf(whole!!, sink.committedUpdates.toMap().getValue("$base/settings/variationItem_v1"))) {
            assertEquals(listOf(emptyList<Any>(), 0L, listOf(old, gone)), listOf("evidence", "evidenceCount", "removedEvidence").map { document[it] })
        }

        // The job's log is the newer one and does not have the record: the copy written over keeps its own.
        for (removes in listOf(true, false)) {
            val asked = Canned()
            val (over, copies) = copiesOnly(item = "itemRemoved", log = "newerLog")
            val editor = editor(asked, over, copies)
            assertEquals(VariationSave.Saved("v1"), if (removes) editor.removeEvidence(session, "v1", "E1", "j1") else editor.setStatus(session, "v1", "submitted", "j1"))
            assertEquals(emptyList<String>(), asked.missed)
            val created = over.committed.single().toMap()
            assertEquals(setOf("$base/variations/v1", "$base/settings/variationItem_v1"), created.keys)
            for (document in created.values) assertEquals(if (removes) listOf(old, gone) else listOf(old), document!!["removedEvidence"])
        }
    }

    @Test fun withoutACopyOrWithARemovedOneNothingIsWritten() = runTest {
        val removed = JsonObject(ref("stored").jsonObject + ("isDeleted" to JsonPrimitive(true)))
        for (item in listOf(null, removed)) {
            val docs = listOfNotNull(item?.let { "$base/settings/variationItem_v1" to it }).toMap()
            val sink = FakeSink().apply { this.docs += docs }
            val editor = editor(Canned(), sink, Reader(docs.mapValues { found(it.value) }))
            assertEquals(VariationOpened.NotRead, editor.open(session, "v1", "j1"))
            assertTrue(editor.setStatus(session, "v1", "submitted", "j1") is VariationSave.Failed)
            assertEquals(docs, sink.docs.toMap())
        }
        // The variation itself could not be reached: an old copy never stands in for it.
        val (_, reader) = copiesOnly(item = "stored", log = "log")
        val unreached = Reader(reader.docs + ("$base/variations/v1" to DocumentRead.Failed(Refusal("unavailable"))))
        assertEquals(VariationOpened.NotRead, editor(Canned(), FakeSink(), unreached).open(session, "v1", "j1"))
        // One of its copies could not be reached: which is the newest is not known.
        val halfRead = Reader(reader.docs + ("$base/settings/variations_j1" to DocumentRead.Failed(Refusal("unavailable"))))
        assertEquals(VariationOpened.NotRead, editor(Canned(), FakeSink(), halfRead).open(session, "v1", "j1"))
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

    // MARK: - Evidence (hand-made answers; the rulebook's own: `VariationSaveRulesTest`, `AttachmentRulesEmulatorTest`)

    private fun file(id: String, at: Long) = VariationEvidenceFile(id, "$id.jpg", "image/jpeg", 6, "path/$id", "https://x.test/$id", at)

    private fun JsonObject.evidence() = (this["evidence"] as? JsonArray).orEmpty().map { it.jsonObject }

    private fun evidenceSet(files: List<JsonObject>, removed: JsonElement? = null) = JsonObject(
        listOfNotNull("evidence" to JsonArray(files), "evidenceCount" to JsonPrimitive(files.size), removed?.let { "removedEvidence" to JsonArray(listOf(it)) }).toMap(),
    )

    /** What the builders were given, by function; a list holds [room] files at most. */
    private inner class EvidenceRules(val room: Int = 10) {
        val given = mutableListOf<Pair<String, JsonArray>>()
        val answers: Map<String, (JsonArray) -> JsonElement> = mapOf(
            "variationEvidenceAddWriteFields" to { a ->
                given += "add" to a
                val stored = a[0].jsonObject.evidence()
                val on = stored.mapNotNull { it.text("storagePath") }
                val (linked, new) = a[1].jsonArray.map { it.jsonObject }.partition { it.text("storagePath") in on }
                val added = new.take((room - stored.size).coerceAtLeast(0))
                fun paths(files: List<JsonObject>) = JsonArray(files.map { it.getValue("storagePath") })
                JsonObject(mapOf(
                    "set" to if (added.isEmpty()) JsonNull else evidenceSet(stored + added),
                    "added" to paths(added), "alreadyLinked" to paths(linked), "refused" to paths(new - added.toSet()),
                ))
            },
            "variationEvidenceRemovalWriteFields" to { a ->
                given += "remove" to a
                val stored = a[0].jsonObject.evidence()
                val off = stored.firstOrNull { it.text("id") == a[1].jsonObject.text("evidenceId") }
                if (off == null) JsonNull else JsonObject(mapOf("set" to evidenceSet(stored - off, JsonObject(mapOf("path" to off.getValue("storagePath"), "removedAt" to a[1].jsonObject.getValue("removedAt"))))))
            },
            "variationEvidenceKeys" to { a -> JsonArray(a[0].jsonObject.evidence().map { it.getValue("storagePath") }) },
            "variationSaveRow" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
            "variationLogEntryFields" to { a -> JsonObject(mapOf("fields" to JsonObject(mapOf("id" to a[1].jsonObject.getValue("id"), "evidenceCount" to a[1].jsonObject.getValue("evidenceCount"))), "timestampFields" to JsonArray(emptyList()))) },
            "variationLogSave" to { a -> JsonObject(mapOf("fields" to JsonObject(mapOf("items" to JsonArray(listOf(a[1].jsonObject.getValue("fields"))))), "timestampFields" to JsonArray(emptyList()))) },
        )
    }

    /** As stored: every date a Timestamp to the nanosecond. */
    private val wall = mapOf(
        "id" to "E1", "fileName" to "wall.jpg", "contentType" to "image/jpeg", "storagePath" to "organizations/org1/variations/v1/wall.jpg",
        "downloadURL" to "https://x.test/wall.jpg", "uploadedByUid" to "u2", "uploadedAt" to "TIMESTAMP(1797000000123)",
    )

    @Test fun uploadedFilesGoOnTheVariationItsCopyAndTheLog() = runTest {
        val rules = EvidenceRules()
        val engine = Canned(also = rules.answers)
        // The copy has a file of its own: it is kept, as each document's list is worked out from its own.
        val old = JsonObject(ref("stored").jsonObject.evidence().single() + ("id" to JsonPrimitive("OLD")))
        val sink = storedSink().apply { docs["$base/settings/variationItem_v1"] = JsonObject(ref("stored").jsonObject + evidenceSet(listOf(old))) }
        val link = editor(engine, sink).linkEvidence(session, "v1", listOf(file("N1", now - 1_500), file("N2", now)))
        assertEquals(VariationEvidenceLink(linked = setOf("path/N1", "path/N2")), link)
        assertEquals("one transaction", 1, sink.transactionRuns)
        assertEquals(emptyList<String>(), engine.missed)
        val updates = sink.committedUpdates.toMap()
        fun stored(id: String, at: Long) = mapOf(
            "id" to id, "fileName" to "$id.jpg", "contentType" to "image/jpeg", "sizeBytes" to 6L, "storagePath" to "path/$id",
            "downloadURL" to "https://x.test/$id", "uploadedByUid" to "u1", "uploadedAt" to "TIMESTAMP($at)",
        )
        val new = listOf(stored("N1", now - 1_500), stored("N2", now))
        assertEquals(mapOf("evidence" to listOf(wall) + new, "evidenceCount" to 3L, "updatedByUid" to "u1") + stamped, updates["$base/variations/v1"])
        assertEquals(listOf(wall + ("id" to "OLD")) + new, updates["$base/settings/variationItem_v1"]!!["evidence"])
        assertEquals(listOf(mapOf("id" to "v1", "evidenceCount" to 3L)), updates["$base/settings/variations_j1"]!!["items"])
    }

    /** Known issue #1582. */
    @Test fun aFullLogStopsNoFile() = runTest {
        val sink = storedSink().logFull()
        val link = editor(Canned(also = EvidenceRules().answers), sink).linkEvidence(session, "v1", listOf(file("N1", now)))
        assertEquals(VariationEvidenceLink(linked = setOf("path/N1"), copyNote = copyFailed), link)
        assertOnlyTheTimeOf(sink.committedUpdates.toMap()["$base/settings/variations_j1"])
    }

    @Test fun aFileOverTheLimitMayBeDeletedAgain() = runTest {
        val sink = storedSink()
        val link = editor(Canned(also = EvidenceRules(room = 2).answers), sink).linkEvidence(session, "v1", listOf(file("N1", now), file("N2", now)))
        assertEquals(VariationEvidenceLink(linked = setOf("path/N1"), notLinked = setOf("path/N2"), overLimit = 1), link)
    }

    /** Tried twice; then a server read says which files are on it. A file nothing is known of is in neither list, so it is kept. */
    @Test fun aLinkThatFailsTwiceIsCheckedOnTheServer() = runTest {
        val files = listOf(file("N1", now), file("N2", now))
        fun failing() = storedSink().apply { repeat(2) { transactionErrors += Refusal("aborted") } }
        val rules = EvidenceRules()
        val onServer = JsonObject(ref("stored").jsonObject + evidenceSet(listOf(JsonObject(mapOf("id" to JsonPrimitive("N1"), "storagePath" to JsonPrimitive("path/N1"))))))
        val sink = failing()
        val link = editor(Canned(also = rules.answers), sink, Reader(mapOf("$base/variations/v1" to found(onServer)))).linkEvidence(session, "v1", files)
        assertEquals(2, sink.transactionRuns)
        assertEquals(setOf("path/N1") to setOf("path/N2"), link.linked to link.notLinked)
        assertTrue(link.problem is VariationSave.Failed)
        val unread = editor(Canned(also = rules.answers), failing(), Reader(mapOf("$base/variations/v1" to DocumentRead.Failed(Refusal("unavailable"))))).linkEvidence(session, "v1", files)
        assertEquals(emptySet<String>() to emptySet<String>(), unread.linked to unread.notLinked)
        // No answer from the rulebook: nothing is written, and nothing is called unlinked.
        val silent = editor(Canned(silent = setOf("variationEvidenceAddWriteFields", "variationEvidenceKeys"), also = rules.answers), storedSink()).linkEvidence(session, "v1", files)
        assertEquals(VariationEvidenceLink(problem = VariationSave.RulesUnavailable), silent)
    }

    @Test fun aRemovedFileIsRecordedOnTheVariationAndItsCopy() = runTest {
        val rules = EvidenceRules()
        val sink = storedSink()
        assertEquals(VariationSave.Saved("v1"), editor(Canned(also = rules.answers), sink).removeEvidence(session, "v1", "E1"))
        val updates = sink.committedUpdates.toMap()
        val change = mapOf(
            "evidence" to emptyList<Any>(), "evidenceCount" to 0L, "updatedByUid" to "u1",
            "removedEvidence" to listOf(mapOf("path" to "organizations/org1/variations/v1/wall.jpg", "removedAt" to "TIMESTAMP($now)")),
        )
        assertEquals(change + stamped, updates["$base/variations/v1"])
        assertEquals(change + stamped, updates["$base/settings/variationItem_v1"])
        val input = rules.given.first().second[1].jsonObject
        assertEquals(listOf("E1", "u1", "v1"), listOf("evidenceId", "removedBy", "variationId").map { input.text(it) })
    }

    @Test fun aFileNoLongerOnItOrNoAnswerWritesNothing() = runTest {
        val rules = EvidenceRules()
        val sink = storedSink()
        assertEquals(VariationSave.Unchanged, editor(Canned(also = rules.answers), sink).removeEvidence(session, "v1", "gone"))
        assertEquals(VariationSave.RulesUnavailable, editor(Canned(silent = setOf("variationEvidenceRemovalWriteFields")), sink).removeEvidence(session, "v1", "E1"))
        assertTrue(editor(Canned(also = rules.answers), sink, online = false).removeEvidence(session, "v1", "E1") is VariationSave.Offline)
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

    private val tradesPath = "$base/settings/variationTrades"

    /** The rulebook's answers for the trades, told in the test's own small way: two standard ones, then the list's own. */
    private val tradeRules = mapOf<String, (JsonArray) -> JsonElement>(
        "parseVariationTrades" to { a -> JsonObject(mapOf("customTrades" to ((a[0] as? JsonObject)?.get("customTrades") ?: JsonArray(emptyList())))) },
        "variationTradeOptions" to { a -> JsonArray((listOf("Electrician", "Plumber").map(::JsonPrimitive) + a[0].jsonArray).distinctBy { it.jsonPrimitive.content.lowercase() }) },
        "variationTradesWriteFields" to { a ->
            val own = ((a[0] as? JsonObject)?.get("customTrades") as? JsonArray).orEmpty()
            JsonObject(mapOf("set" to JsonObject(mapOf("customTrades" to JsonArray(own + a[1].jsonObject["add"]!!.jsonArray)))))
        },
    )

    /** iOS `addCustomVariationTrade`: against the list as it is stored now, so another phone's trade stays. */
    @Test fun aTypedTradeJoinsTheStoredList() = runTest {
        val sink = FakeSink().apply { docs[tradesPath] = Json.parseToJsonElement("""{"customTrades":["Roofer"]}""").jsonObject }
        assertEquals(VariationSave.Saved("variationTrades"), editor(Canned(also = tradeRules), sink).saveTrade(session, "Glazier"))
        assertEquals(tradesPath to mapOf("customTrades" to listOf("Roofer", "Glazier")) + stamped, sink.committedUpdates.single())
        assertTrue(sink.committedMerges.isEmpty())
        // The organisation's first one.
        val none = FakeSink()
        assertEquals(VariationSave.Saved("variationTrades"), editor(Canned(also = tradeRules), none).saveTrade(session, "Glazier"))
        assertEquals(tradesPath to mapOf("customTrades" to listOf("Glazier")) + stamped, none.committedMerges.single())
    }

    /** RULEBOOK §22: a typed trade that is in the list already, a standard one too, is never saved as an own one. */
    @Test fun aTradeInTheListAlreadyIsNotSavedAgain() = runTest {
        val sink = FakeSink().apply { docs[tradesPath] = Json.parseToJsonElement("""{"customTrades":["Roofer"]}""").jsonObject }
        for (trade in listOf("ELECTRICIAN", "roofer")) assertEquals(trade, VariationSave.Unchanged, editor(Canned(also = tradeRules), sink).saveTrade(session, trade))
        assertTrue(sink.committedUpdates.isEmpty() && sink.committedMerges.isEmpty())
    }

    @Test fun aTradeIsNotSavedOfflineOrWithoutTheRules() = runTest {
        val sink = FakeSink()
        assertTrue(editor(Canned(also = tradeRules), sink, online = false).saveTrade(session, "Glazier") is VariationSave.Offline)
        for (silent in listOf("variationTradeOptions", "variationTradesWriteFields", "parseVariationTrades")) {
            assertEquals(silent, VariationSave.RulesUnavailable, editor(Canned(silent = setOf(silent), also = tradeRules), sink).saveTrade(session, "Glazier"))
        }
        assertTrue(sink.committedUpdates.isEmpty() && sink.committedMerges.isEmpty())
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

    /** A job stored in both collections: a small work's variation is told to the small work's managers, not the project's. */
    @Test fun aSmallWorkWhoseIdAProjectHasTellsItsOwnManagers() = runTest {
        // Named apart from the recorded job, whose own answer is canned.
        val project = JsonObject(ref("job").jsonObject + ("siteName" to JsonPrimitive("Station Road")))
        val small = JsonObject(project + ("collection" to JsonPrimitive("smallWorks")))
        val asked = mutableListOf<JsonElement>()
        val engine = Canned(also = mapOf("jobManagerUserIds" to { a -> asked += a[0]; JsonArray(emptyList()) }))
        val context = ReplaySessionContext().apply {
            opened(Open(ReplayBookingAccess(JsonObject(emptyMap()), listOf(project), emptyList(), twinSmallWorks = listOf(small))))
        }
        val notifier = VariationNotifier(engine, context, { roster }, Reader(emptyMap()), { _, _, _, _ -> NoticeReport() }, CoroutineScope(Dispatchers.Unconfined), newId = { "N" })
        notifier.sendAdded(session, job.copy(kind = "smallWorks"), ref("added").jsonObject)
        notifier.sendAdded(session, job, ref("added").jsonObject)
        assertEquals(listOf<JsonElement>(small, project), asked)
    }

    /** 1.188.0, point 78: a manager stored on the job under a login of before is told, so the rule is given everybody's old ids. */
    @Test fun aManagersOldLoginsAreGivenForTheNotice() = runTest {
        val asked = mutableListOf<JsonElement>()
        val people = roster.map { JsonObject(it + ("formerUserIds" to JsonArray(listOf(JsonPrimitive("old-${it.text("id")}"))))) }
        val engine = Canned(also = mapOf("jobManagerUserIds" to { a -> asked += a[2]; JsonArray(emptyList()) }))
        notifier(engine, people).sendAdded(session, job, ref("added").jsonObject)
        assertEquals(people, asked.single().jsonArray.toList())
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
