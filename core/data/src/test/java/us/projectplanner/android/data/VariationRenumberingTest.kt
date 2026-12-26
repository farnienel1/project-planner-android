package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.cannedOfflineRules
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * Saving a new tracker order, a changed number and Reopen (parity A52, iOS `applyVariationOrder`, `changeVariationNumber`,
 * `VariationTrackerView.reopen`) with a stand-in engine: what is read, asked, written and told. The stand-in's answers
 * follow web's `lib/canonical` for these inputs; the wrappers run on the real rulebook in core/rulebook
 * `VariationTrackerRulesTest` and `VariationSaveRulesTest`, and the writes on web's own rules in `VariationRulesEmulatorTest`.
 */
class VariationRenumberingTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun value(text: String): JsonElement = Json.parseToJsonElement(text)
    private fun JsonElement?.string() = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
    private fun obj(vararg f: Pair<String, JsonElement>) = JsonObject(mapOf(*f))

    private val now = 1_797_861_900_123L
    private val instant = value("""{"seconds":1797861900,"nanoseconds":123000000}""")
    private val stale = "Someone else changed the variations — reload"
    private val pinned = "Submitted and closed variations keep their numbers. They cannot be moved."
    private val gone = "This variation was removed or has not loaded yet. Reload and try again."
    private val offline = "Connect to the internet to change this"
    private val copyFailed = "The copy older iPhone builds read did not all update — save again."

    private val asked = mutableMapOf<String, MutableList<JsonArray>>()

    /** The reordered plan: v3 above v2, with v1 (submitted) where it was. */
    private val swapped = value(
        """{"rows":[
            {"id":"v1","from":"VO-001","to":"VO-001","changed":false,"pinned":true,"sequence":1},
            {"id":"v3","from":"VO-003","to":"VO-002","changed":true,"pinned":false,"sequence":2},
            {"id":"v2","from":"VO-002","to":"VO-003","changed":true,"pinned":false,"sequence":3}],
          "changes":[
            {"id":"v3","from":"VO-003","to":"VO-002","changed":true,"pinned":false,"sequence":2},
            {"id":"v2","from":"VO-002","to":"VO-003","changed":true,"pinned":false,"sequence":3}],"refused":null}""",
    )
    private val answers = mutableMapOf<String, (JsonArray) -> JsonElement>(
        "VARIATION_RENUMBER_STALE_MESSAGE" to { _ -> JsonPrimitive(stale) },
        "VARIATION_PINNED_MESSAGE" to { _ -> JsonPrimitive(pinned) },
        "VARIATION_NUMBER_CHANGE_NOT_FOUND_MESSAGE" to { _ -> JsonPrimitive(gone) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive(offline) },
        "variationParentIdForms" to { a -> JsonArray(listOf(a[0], JsonPrimitive("J1"))) },
        "parseVariationDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "parseVariationLogDocument" to { a -> a[1].jsonObject["items"]!! },
        "variationStaleNumberLocks" to { a ->
            JsonArray(a[0].jsonArray.map { it.jsonObject }.filter { it["voNumberLocked"].string() == "true" && it["status"].string() == "open" }.map { it["id"]!! })
        },
        "variationRenumberConflict" to { a ->
            fun print(rows: JsonElement) = rows.jsonArray.map { row -> listOf("id", "voNumber", "sequence", "status").map { row.jsonObject[it].string() } }.toSet()
            JsonPrimitive(print(a[0]) != print(a[1]))
        },
        "parseVariationTrackerDocument" to { a ->
            val stored = a[1] as? JsonObject
            obj("prefix" to JsonPrimitive("VO-"), "padding" to JsonPrimitive(3), "orderLocked" to JsonPrimitive(stored?.get("orderLocked").string() == "true"))
        },
        "variationRenumberPlan" to { _ -> swapped },
        "variationRenumberMissingRefusal" to { a ->
            val stored = a[1].jsonArray.map { it.string() }
            a[0].jsonArray.map { it.jsonObject }.firstOrNull { it["id"].string() !in stored }?.let { JsonPrimitive("${it["from"].string()} has no main record yet.") } ?: JsonNull
        },
        "variationRenumberWriteFields" to { a -> obj("set" to renumberSet(a[0].jsonObject)) },
        "variationRenumberSavedMessage" to { a ->
            val rows = a[0].jsonArray.map { it.jsonObject }
            JsonPrimitive((if (rows.isEmpty()) "Order saved. No numbers changed." else "Saved: " + rows.joinToString { "${it["from"].string()} → ${it["to"].string()}" } + ".") + if (a.getOrNull(1).string() == "true") " $copyFailed" else "")
        },
        "VARIATION_RENUMBER_COPIES_FAILED_TEXT" to { _ -> JsonPrimitive(copyFailed) },
        "variationRenumberFailedMessage" to { a -> JsonPrimitive(if (a[0].string().isNullOrBlank()) "Nothing was renumbered." else "Nothing was renumbered: ${a[0].string()}") },
        "variationReopenedMessage" to { a -> JsonPrimitive("${a[0].string()} is open again. Drag it to its new place.") },
        "variationTrackerWriteFields" to { _ -> value("""{"set":{"version":5},"remove":["lockedByUid"]}""") },
        "variationCopyDocumentIds" to { a ->
            obj("item" to JsonPrimitive("variationItem_${a[0].jsonObject["variationId"].string()}"), "log" to JsonPrimitive("variations_${a[0].jsonObject["parentId"].string()}"))
        },
        // The item takes the same number and place, its dates in milliseconds; the log's entry is the variation.
        "variationRenumberCopyWrites" to { a ->
            val input = a[0].jsonObject
            val set = input["set"]!!.jsonObject
            val entry = obj(
                "id" to input["variationId"]!!, "voNumber" to (set["voNumber"] ?: input["stored"]!!.jsonObject["voNumber"]!!), "sequence" to (set["sequence"] ?: JsonNull),
                "createdAt" to JsonPrimitive(1_797_000_000_123L), "submittedAt" to JsonNull,
            )
            val copy = obj("voNumber" to set["voNumber"]!!, "numberHistory" to JsonArray(listOf(obj("to" to set["voNumber"]!!, "at" to input["atMs"]!!))), "updatedAt" to input["atMs"]!!, "updatedByUid" to input["actorUserId"]!!)
            obj(
                "item" to if (input["item"] is JsonObject) obj("fields" to copy, "timestampFields" to value("""["updatedAt","numberHistory.0.at"]""")) else JsonNull,
                "log" to obj("fields" to entry, "timestampFields" to value("""["createdAt"]""")),
            )
        },
        // The entry over the stored log's own, the others kept.
        "variationLogSave" to { a ->
            val entry = a[1].jsonObject["fields"]!!.jsonObject
            val items = ((a[0] as? JsonObject)?.get("items") as? JsonArray).orEmpty().map { it.jsonObject }
            val next = items.filter { it["id"] != entry["id"] } + entry
            val at = next.indexOf(entry)
            obj(
                "fields" to obj("parentId" to a[2].jsonObject["parentId"]!!, "parentType" to a[2].jsonObject["parentType"]!!, "items" to JsonArray(next)),
                "timestampFields" to JsonArray((listOf("items.$at.createdAt") + next.indices.filter { it != at }.map { "items.$it.createdAt" }).map(::JsonPrimitive)),
            )
        },
        "variationNumberChangeChoice" to { _ -> value("""{"ok":true,"number":"VO-009","needsConfirm":null}""") },
        "variationNumberChangeWriteFields" to { a ->
            val input = a[0].jsonObject
            val stored = input["stored"]!!.jsonObject
            obj(
                "set" to JsonObject(numberSet(input["number"]!!, stored["voNumber"]!!, input["at"]!!) + mapOf("sequence" to JsonPrimitive(3), "updatedAt" to input["at"]!!, "updatedByUid" to input["byUid"]!!)),
                "clearStaleLockFirst" to JsonPrimitive(stored["voNumberLocked"].string() == "true"),
            )
        },
        "variationNumberChangeTrackerWriteFields" to { a ->
            if (a[0] is JsonObject) value("""{"set":{"version":5},"remove":["lockedByUid"],"create":false}""")
            else obj(
                "set" to obj("parentId" to a[1].jsonObject["parentId"]!!, "parentType" to a[1].jsonObject["parentType"]!!, "enabled" to JsonPrimitive(true), "enabledAt" to a[1].jsonObject["at"]!!, "version" to JsonPrimitive(1)),
                "remove" to JsonArray(emptyList()), "create" to JsonPrimitive(true),
            )
        },
    )

    private fun numberSet(to: JsonElement, from: JsonElement, at: JsonElement) =
        mapOf("voNumber" to to, "numberHistory" to JsonArray(listOf(obj("from" to from, "to" to to, "at" to at, "byUid" to JsonPrimitive("u1")))))

    private fun renumberSet(input: JsonObject) = JsonObject(numberSet(input["to"]!!, input["stored"]!!.jsonObject["voNumber"]!!, input["at"]!!) + ("sequence" to input["sequence"]!!))

    private fun engine(silent: Set<String> = emptySet()): CannedEngine {
        val all = (cannedOfflineRules + cannedWriteRules + answers).filterKeys { it !in silent }
        return CannedEngine(all.mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } })
    }

    // MARK: - The job

    private val org = "organizations/org1"
    private val trackerPath = "$org/variationTrackers/j1"
    private fun row(id: String, number: String, status: String, sequence: Int) =
        json("""{"voNumber":"$number","status":"$status","sequence":"$sequence","parentId":"j1","parentName":"J-1 · Station Road"}""")

    private val rows = linkedMapOf("v1" to row("v1", "VO-001", "submitted", 1), "v2" to row("v2", "VO-002", "open", 2), "v3" to row("v3", "VO-003", "open", 3))
    private val job = VariationJob("j1", "projects", "J-1 · Station Road")
    private val base = VariationTrackerBase(job, rows.map { (id, row) -> JsonObject(row + ("id" to JsonPrimitive(id))) }, json("""{"isManager":true}"""), managesJob = true)
    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private val sink = FakeSink().apply {
        rows.forEach { (id, row) -> docs["$org/variations/$id"] = row }
        docs[trackerPath] = json("""{"version":4,"lockedByUid":"u9"}""")
        docs["$org/settings/variationItem_v2"] = json("""{"voNumber":"VO-002"}""")
        docs["$org/settings/variations_j1"] = json("""{"items":[{"id":"v1","voNumber":"VO-001","createdAt":{"seconds":1797000000,"nanoseconds":123000000}}]}""")
        // Web's rules: `variations/{id}` reads its own `parentId`, so a read of one that is not there is refused.
        refusesMissingRead = { it.startsWith("$org/variations/") }
    }

    /** The server's own copies, as the query and the tracker's read find them before the transaction. */
    private inner class Reads(val failing: String? = null, val failingFrom: Int = 1) : UserDeleteReads {
        var asked = 0
        override suspend fun document(path: String): ServerRead<JsonObject?> = failing?.takeIf { failingFrom == 1 }?.let { ServerRead.Failed(it, "no") } ?: ServerRead.Found(sink.docs[path])
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            assertEquals("$org/variations", collectionPath)
            assertEquals("the job's id and its old capital form", Triple(emptyList<Any>(), "parentId", listOf("j1", "J1")), Triple(equals, inField, inValues))
            assertEquals("never the page's own query, which Firestore answers from the listener's copy", 10_000L, limit)
            if (++asked >= failingFrom) failing?.let { return ServerRead.Failed(it, "The connection was lost.") }
            return ServerRead.Found(sink.docs.filter { (path, data) -> path.startsWith("$collectionPath/") && data.text("parentId") in inValues }.map { (path, data) -> StoredDocument(path.substringAfterLast('/'), data) })
        }
    }

    private val told = mutableListOf<VariationJob>()
    private val notices = object : VariationNotices {
        override fun added(session: Session, job: VariationJob, row: JsonObject) = error("nothing is added here")
        override fun renumbered(session: Session, job: VariationJob) { told += job }
    }

    private fun renumbering(e: CannedEngine = engine(), reads: UserDeleteReads = Reads()) =
        VariationRenumbering(e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), reads, notices, session, nowMs = { now })

    private val stamped = mapOf("updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")
    private fun history(from: String, to: String) = listOf(mapOf("from" to from, "to" to to, "at" to "TIMESTAMP($now)", "byUid" to "u1"))
    private fun nothingWritten() {
        assertTrue(sink.committedUpdates.isEmpty() && sink.committed.flatten().isEmpty())
        assertTrue(told.isEmpty())
    }

    // MARK: - A new order

    @Test fun aNewOrderWritesOnlyWhatChangedInOneTransaction() = runTest {
        assertEquals(TrackerChange.Saved("Saved: VO-003 → VO-002, VO-002 → VO-003."), renumbering().saveOrder(base, listOf("v3", "v2")))
        assertEquals(1, sink.transactionRuns)
        val updates = sink.committedUpdates.toMap()
        assertEquals(setOf("$org/variations/v2", "$org/variations/v3", "$org/settings/variationItem_v2", "$org/settings/variations_j1", trackerPath), updates.keys)
        assertEquals(mapOf("voNumber" to "VO-003", "sequence" to 3L, "numberHistory" to history("VO-002", "VO-003"), "updatedByUid" to "u1") + stamped, updates["$org/variations/v2"])
        assertEquals(mapOf("voNumber" to "VO-002", "sequence" to 2L, "numberHistory" to history("VO-003", "VO-002"), "updatedByUid" to "u1") + stamped, updates["$org/variations/v3"])
        // The copy older phones read; v3 has none, so none is made.
        assertEquals(mapOf("voNumber" to "VO-003", "numberHistory" to listOf(mapOf("to" to "VO-003", "at" to "TIMESTAMP($now)")), "updatedByUid" to "u1") + stamped, updates["$org/settings/variationItem_v2"])
        // The log has both changes and keeps the entry nobody moved, with every date a Timestamp.
        val log = (updates["$org/settings/variations_j1"]!!["items"] as List<*>).map { it as Map<*, *> }
        assertEquals(listOf("v1" to "VO-001", "v3" to "VO-002", "v2" to "VO-003"), log.map { it["id"] to it["voNumber"] })
        assertEquals(List(3) { "TIMESTAMP(1797000000123)" }, log.map { it["createdAt"] })
        assertEquals(mapOf("version" to 5L, "lockedByUid" to "DELETE") + stamped, updates[trackerPath])
        assertEquals("the numbers changed: told once", listOf(job), told)
    }

    @Test fun theRulebookPlansTheStoredRowsInTheOrderAsked() = runTest {
        renumbering().saveOrder(base, listOf("v3", "v2"))
        val input = asked.getValue("variationRenumberPlan").single()[0].jsonObject
        assertEquals(value("""["v3","v2"]"""), input["order"])
        assertEquals(listOf("v1", "v2", "v3"), input["rows"]!!.jsonArray.map { it.jsonObject.text("id") })
        assertEquals(listOf("VO-", "3", "false"), listOf("prefix", "padding", "orderLocked").map { input[it].string() })
        assertEquals("the save's own instant", instant, asked.getValue("variationRenumberWriteFields").first()[0].jsonObject["at"])
        assertEquals("renumbered", asked.getValue("variationTrackerWriteFields").single()[1].jsonObject.text("kind"))
    }

    @Test fun onlyPlacesChangedTellsNobody() = runTest {
        answers["variationRenumberPlan"] = { _ -> value("""{"rows":[{"id":"v2","from":"VO-002","to":"VO-002","changed":false,"pinned":false,"sequence":4}],"changes":[{"id":"v2","from":"VO-002","to":"VO-002","changed":false,"pinned":false,"sequence":4}],"refused":null}""") }
        answers["variationRenumberWriteFields"] = { _ -> value("""{"set":{"sequence":4}}""") }
        answers["variationRenumberCopyWrites"] = { _ -> value("""{"item":null,"log":{"fields":{"id":"v2","createdAt":5},"timestampFields":["createdAt"]}}""") }
        assertEquals(TrackerChange.Saved("Order saved. No numbers changed."), renumbering().saveOrder(base, listOf("v3", "v2")))
        assertEquals(mapOf("sequence" to 4L, "updatedByUid" to "u1") + stamped, sink.committedUpdates.toMap()["$org/variations/v2"])
        assertTrue(told.isEmpty())
    }

    @Test fun oneChangedOrAddedSinceThePageLoadedStopsTheSave() = runTest {
        sink.beforeTransaction = { sink.docs["$org/variations/v2"] = row("v2", "VO-002", "submitted", 2) }
        assertEquals(TrackerChange.NotSaved(stale), renumbering().saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
        sink.beforeTransaction = null
        sink.docs["$org/variations/v2"] = rows.getValue("v2")
        sink.docs["$org/variations/v4"] = row("v4", "VO-004", "open", 4)
        assertEquals(TrackerChange.NotSaved(stale), renumbering().saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
    }

    /** `variations/v4`, saved by an older iPhone build: its `parentId` is the job's id in capitals. */
    private fun oldIphoneVariation() {
        sink.docs["$org/variations/v4"] = JsonObject(row("v4", "VO-009", "open", 4) + ("parentId" to JsonPrimitive("J1")))
        // Another job's number never counts.
        sink.docs["$org/variations/vx"] = JsonObject(row("vx", "VO-008", "open", 8) + ("parentId" to JsonPrimitive("j2")))
        answers["variationNumberChangeChoice"] = { a ->
            val typed = "VO-00${a[0].jsonObject["typed"].string()}"
            val taken = a[0].jsonObject["variations"]!!.jsonArray.any { it.jsonObject.text("voNumber") == typed }
            if (taken) value("""{"ok":false,"message":"$typed is already used."}""") else value("""{"ok":true,"number":"$typed","needsConfirm":null}""")
        }
    }

    @Test fun oneStoredUnderTheJobsOldCapitalIdCountsWhenNumbering() = runTest {
        oldIphoneVariation()
        assertEquals(TrackerChange.NotSaved("VO-009 is already used."), renumbering().changeNumber(base, "v2", "9", confirmed = false))
        assertEquals("the page did not show it", TrackerChange.NotSaved(stale), renumbering().saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
        assertTrue(renumbering().changeNumber(base, "v2", "8", confirmed = false) is TrackerChange.Saved)
    }

    @Test fun oneStoredUnderTheJobsOldCapitalIdTakesANewNumberAndKeepsItsId() = runTest {
        oldIphoneVariation()
        val shown = base.copy(rows = base.rows + JsonObject(sink.docs.getValue("$org/variations/v4") + ("id" to JsonPrimitive("v4"))))
        assertTrue(renumbering().changeNumber(shown, "v4", "7", confirmed = false) is TrackerChange.Saved)
        val updates = sink.committedUpdates.toMap()
        assertEquals("VO-007", updates.getValue("$org/variations/v4")["voNumber"])
        assertTrue("web's rules refuse a changed parentId", "parentId" !in updates.getValue("$org/variations/v4"))
        assertTrue("the job's own log", "$org/settings/variations_j1" in updates)
    }

    /** Someone's Add lands after the job's variations were read: only the log, which every save writes, shows it. */
    private fun addedMeanwhile() {
        sink.beforeTransaction = { sink.docs["$org/settings/variations_j1"] = json("""{"items":[{"id":"v1","voNumber":"VO-001"},{"id":"v9","voNumber":"VO-009","status":"open","sequence":4}]}""") }
    }

    @Test fun oneAddedWhileTheOrderSavesStopsIt() = runTest {
        addedMeanwhile()
        assertEquals(TrackerChange.NotSaved(stale), renumbering().saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
    }

    @Test fun oneAddedWhileANumberSavesCounts() = runTest {
        addedMeanwhile()
        answers["variationNumberChangeChoice"] = { a ->
            val taken = a[0].jsonObject["variations"]!!.jsonArray.any { it.jsonObject.text("voNumber") == "VO-009" }
            if (taken) value("""{"ok":false,"message":"VO-009 is already used."}""") else value("""{"ok":true,"number":"VO-009","needsConfirm":null}""")
        }
        assertEquals(TrackerChange.NotSaved("VO-009 is already used."), renumbering().changeNumber(base, "v2", "9", confirmed = false))
        nothingWritten()
    }

    @Test fun thePlansRefusalsAreShown() = runTest {
        answers["variationRenumberPlan"] = { _ -> value("""{"rows":[],"changes":[],"refused":"$pinned"}""") }
        assertEquals("shown alone, as a lock", TrackerChange.NotSaved(pinned, pinned = true), renumbering().saveOrder(base, listOf("v3", "v2")))
        answers["variationRenumberPlan"] = { _ -> value("""{"rows":[],"changes":[],"refused":"The order is locked."}""") }
        assertEquals(TrackerChange.NotSaved("Nothing was renumbered: The order is locked."), renumbering().saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
    }

    @Test fun oneWithoutItsMainRecordIsNamedAndNothingIsWritten() = runTest {
        sink.docs.remove("$org/variations/v3")
        assertEquals(TrackerChange.NotSaved("Nothing was renumbered: VO-003 has no main record yet."), renumbering().saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
    }

    @Test fun anOldNumberLockIsClearedOnItsOwnFirst() = runTest {
        sink.docs["$org/variations/v2"] = JsonObject(rows.getValue("v2") + ("voNumberLocked" to JsonPrimitive(true)))
        assertTrue(renumbering().saveOrder(base, listOf("v3", "v2")) is TrackerChange.Saved)
        assertEquals(2, sink.transactionRuns)
        assertEquals("$org/variations/v2" to mapOf("voNumberLocked" to false, "updatedByUid" to "u1") + stamped, sink.committedUpdates.first())
    }

    @Test fun oneSubmittedMeanwhileKeepsItsLock() = runTest {
        sink.docs["$org/variations/v2"] = JsonObject(rows.getValue("v2") + ("voNumberLocked" to JsonPrimitive(true)))
        sink.beforeTransaction = { sink.docs["$org/variations/v2"] = JsonObject(row("v2", "VO-002", "submitted", 2) + ("voNumberLocked" to JsonPrimitive(true))) }
        assertEquals(TrackerChange.NotSaved(stale), renumbering().saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
    }

    @Test fun theSameTransactionRunAgainIsTheSameSave() = runTest {
        sink.lostReplies += null
        assertEquals(TrackerChange.Saved("Saved: VO-003 → VO-002, VO-002 → VO-003."), renumbering().saveOrder(base, listOf("v3", "v2")))
        assertEquals(2, sink.transactionRuns)
        assertEquals("written once", 1, sink.committedUpdates.count { it.first == trackerPath })
        assertEquals(listOf(job), told)
    }

    @Test fun aRefusalSaysNothingWasRenumbered() = runTest {
        sink.transactionErrors += Refusal("permission-denied")
        val refused = renumbering().saveOrder(base, listOf("v3", "v2"))
        assertTrue("$refused", refused is TrackerChange.NotSaved && refused.message.startsWith("Nothing was renumbered"))
        assertEquals(TrackerChange.NotSaved("Nothing was renumbered: The connection was lost."), renumbering(reads = Reads("internal")).saveOrder(base, listOf("v3", "v2")))
        assertEquals(TrackerChange.NotSaved(offline), renumbering(reads = Reads("unavailable")).saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
    }

    // MARK: - A job's log with no room left (known issue #1582)

    private val logPath = "$org/settings/variations_j1"

    private fun logFull() {
        sink.docs[logPath] = JsonObject(sink.docs.getValue(logPath) + ("updatedAt" to JsonPrimitive(5)))
        sink.transactionErrors += Refusal("invalid-argument")
    }

    @Test fun aFullLogStopsNoNewOrder() = runTest {
        logFull()
        assertEquals(TrackerChange.Saved("Saved: VO-003 → VO-002, VO-002 → VO-003. $copyFailed", copiesFailed = true), renumbering().saveOrder(base, listOf("v3", "v2")))
        val updates = sink.committedUpdates.toMap()
        assertEquals(setOf("$org/variations/v2", "$org/variations/v3", "$org/settings/variationItem_v2", logPath, trackerPath), updates.keys)
        assertEquals("no entry, only when it was last saved", mapOf("updatedAt" to "SERVER_TIME"), updates[logPath])
        assertEquals("VO-003", updates.getValue("$org/variations/v2")["voNumber"])
        assertEquals("told once", listOf(job), told)
    }

    @Test fun aFullLogStopsNoTypedNumber() = runTest {
        logFull()
        assertEquals(TrackerChange.Saved("Saved: VO-002 → VO-009. $copyFailed", copiesFailed = true), renumbering().changeNumber(base, "v2", "9", confirmed = false))
        assertEquals(mapOf("updatedAt" to "SERVER_TIME"), sink.committedUpdates.toMap()[logPath])
        assertEquals("VO-009", sink.committedUpdates.toMap().getValue("$org/variations/v2")["voNumber"])
        assertEquals(listOf(job), told)
    }

    /** What a full log cannot tell the second run, the job's variations read again do. */
    @Test fun oneAddedBetweenTheTwoRunsStopsTheSave() = runTest {
        logFull()
        sink.beforeTransaction = { run -> if (run == 2) sink.docs["$org/variations/v4"] = row("v4", "VO-004", "open", 4) }
        assertEquals(TrackerChange.NotSaved(stale), renumbering().saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
    }

    /** The list read again while saving fails: the transaction ends there, with nothing written and no other try. */
    @Test fun aListThatFailsWhileSavingEndsTheSave() = runTest {
        for ((code, words) in listOf("aborted" to "Nothing was renumbered: The connection was lost.", "unavailable" to offline)) for (typed in listOf(false, true)) {
            val reads = Reads(code, failingFrom = 2)
            val saves = renumbering(reads = reads)
            val runs = sink.transactionRuns
            val change = if (typed) saves.changeNumber(base, "v2", "9", confirmed = false) else saves.saveOrder(base, listOf("v3", "v2"))
            assertEquals("$code, typed: $typed", TrackerChange.NotSaved(words), change)
            assertEquals("$code, typed: $typed", 2 to 1, reads.asked to sink.transactionRuns - runs)
            assertEquals("$code, typed: $typed", emptyList<Any>(), sink.committed)
            nothingWritten()
        }
    }

    /** A clash with a save that is not in the log either: the job's variations are asked for again each time the save runs. */
    @Test fun oneAddedWhileASaveWithoutItsLogRunsAgainStopsIt() = runTest {
        logFull()
        sink.clashes = 1
        sink.beforeTransaction = { run -> if (run == 3) sink.docs["$org/variations/v4"] = row("v4", "VO-004", "open", 4) }
        assertEquals(TrackerChange.NotSaved(stale), renumbering().saveOrder(base, listOf("v3", "v2")))
        assertEquals(3, sink.transactionRuns)
        nothingWritten()
    }

    @Test fun aNumberTakenWhileASaveWithoutItsLogRunsAgainIsRefused() = runTest {
        logFull()
        sink.clashes = 1
        answers["variationNumberChangeChoice"] = { a ->
            val taken = a[0].jsonObject["variations"]!!.jsonArray.any { it.jsonObject.text("voNumber") == "VO-009" }
            if (taken) value("""{"ok":false,"message":"VO-009 is already used."}""") else value("""{"ok":true,"number":"VO-009","needsConfirm":null}""")
        }
        sink.beforeTransaction = { run -> if (run == 3) sink.docs["$org/variations/v4"] = row("v4", "VO-009", "open", 4) }
        assertEquals(TrackerChange.NotSaved("VO-009 is already used."), renumbering().changeNumber(base, "v2", "9", confirmed = false))
        assertEquals(3, sink.transactionRuns)
        nothingWritten()
    }

    @Test fun aFullLogStopsNoReopen() = runTest {
        reopened = VariationSave.Saved("v1", copyFailed)
        assertEquals(TrackerChange.Saved("VO-001 is open again. Drag it to its new place. $copyFailed", copiesFailed = true), actions().reopen(pinnedRow))
    }

    @Test fun withoutTheRulesNoOrderIsWritten() = runTest {
        val needed = listOf(
            "VARIATION_RENUMBER_STALE_MESSAGE", "VARIATION_PINNED_MESSAGE", "variationParentIdForms", "parseVariationDocument", "variationStaleNumberLocks", "variationRenumberConflict", "parseVariationTrackerDocument",
            "variationRenumberPlan", "variationRenumberMissingRefusal", "variationRenumberWriteFields", "variationRenumberSavedMessage", "variationTrackerWriteFields",
            "variationCopyDocumentIds", "parseVariationLogDocument", "variationRenumberCopyWrites", "variationLogSave",
        )
        for (silent in needed) assertEquals(silent, TrackerChange.RulesUnavailable, renumbering(engine(setOf(silent))).saveOrder(base, listOf("v3", "v2")))
        nothingWritten()
    }

    // MARK: - Change number

    @Test fun aNewNumberIsWrittenWithTheTrackersStamp() = runTest {
        assertEquals(TrackerChange.Saved("Saved: VO-002 → VO-009."), renumbering().changeNumber(base, "v2", "9", confirmed = false))
        val updates = sink.committedUpdates.toMap()
        assertEquals(setOf("$org/variations/v2", "$org/settings/variationItem_v2", "$org/settings/variations_j1", trackerPath), updates.keys)
        assertEquals(mapOf("voNumber" to "VO-009", "sequence" to 3L, "numberHistory" to history("VO-002", "VO-009"), "updatedByUid" to "u1") + stamped, updates["$org/variations/v2"])
        assertEquals("VO-009", updates["$org/settings/variationItem_v2"]!!["voNumber"])
        assertEquals(mapOf("version" to 5L, "lockedByUid" to "DELETE") + stamped, updates[trackerPath])
        assertEquals(listOf(job), told)
        // Asked on the screen's text, the stored rows and who is asking; again inside the transaction.
        val choices = asked.getValue("variationNumberChangeChoice").map { it[0].jsonObject }
        assertEquals(2, choices.size)
        for (input in choices) {
            assertEquals(listOf("9", "v2", "true"), listOf("typed", "variationId", "managesJob").map { input[it].string() })
            assertEquals(3, input["variations"]!!.jsonArray.size)
            assertEquals(base.role, input["role"])
        }
        assertEquals(value("""{"prefix":"VO-","padding":3}"""), asked.getValue("variationRenumberCopyWrites").single()[0].jsonObject["numberChange"]!!.jsonObject["tracker"])
    }

    @Test fun aJobWithNoTrackerDocumentGetsOne() = runTest {
        sink.docs.remove(trackerPath)
        assertTrue(renumbering().changeNumber(base.copy(job = job.copy(kind = "smallWorks")), "v2", "9", confirmed = false) is TrackerChange.Saved)
        val created = sink.committed.single().toMap().getValue(trackerPath)!!
        assertEquals(mapOf("parentId" to "j1", "parentType" to "smallWork", "enabled" to true, "enabledAt" to "TIMESTAMP($now)", "version" to 1L) + stamped, created)
    }

    @Test fun usingANumberAgainIsAskedFirst() = runTest {
        answers["variationNumberChangeChoice"] = { _ -> value("""{"ok":true,"number":"VO-009","needsConfirm":"VO-009 was used before. Use it again?"}""") }
        assertEquals(TrackerChange.Ask("VO-009 was used before. Use it again?"), renumbering().changeNumber(base, "v2", "9", confirmed = false))
        assertEquals(0, sink.transactionRuns)
        nothingWritten()
        assertTrue(renumbering().changeNumber(base, "v2", "9", confirmed = true) is TrackerChange.Saved)
    }

    @Test fun aRefusedNumberIsInTheRulebooksWords() = runTest {
        answers["variationNumberChangeChoice"] = { _ -> value("""{"ok":false,"message":"VO-001 is already used."}""") }
        assertEquals(TrackerChange.NotSaved("VO-001 is already used."), renumbering().changeNumber(base, "v2", "1", confirmed = false))
        nothingWritten()
    }

    @Test fun oneTakenWhileSavingIsRefusedInsideTheTransaction() = runTest {
        var asks = 0
        answers["variationNumberChangeChoice"] = { _ -> if (++asks == 1) value("""{"ok":true,"number":"VO-009","needsConfirm":null}""") else value("""{"ok":false,"message":"VO-009 is already used."}""") }
        assertEquals(TrackerChange.NotSaved("VO-009 is already used."), renumbering().changeNumber(base, "v2", "9", confirmed = false))
        nothingWritten()
    }

    @Test fun aVariationKeptOnlyInItsCopiesStillCounts() = runTest {
        val old = json("""{"id":"v0","voNumber":"VO-000","status":"open","sequence":0}""")
        assertTrue(renumbering().changeNumber(base.copy(rows = base.rows + old), "v2", "9", confirmed = false) is TrackerChange.Saved)
        for (input in asked.getValue("variationNumberChangeChoice")) assertTrue(input[0].jsonObject["variations"]!!.jsonArray.contains(old))
        // It has no main record to change.
        assertEquals(TrackerChange.NotSaved(gone), renumbering().changeNumber(base.copy(rows = base.rows + old), "v0", "9", confirmed = false))
    }

    @Test fun anOldLockGoesBeforeTheNumber() = runTest {
        sink.docs["$org/variations/v2"] = JsonObject(rows.getValue("v2") + ("voNumberLocked" to JsonPrimitive(true)))
        assertTrue(renumbering().changeNumber(base, "v2", "9", confirmed = false) is TrackerChange.Saved)
        assertEquals("$org/variations/v2" to mapOf("voNumberLocked" to false, "updatedByUid" to "u1") + stamped, sink.committedUpdates.first())
        assertEquals("VO-009", sink.docs["$org/variations/v2"]!!.text("voNumber"))
    }

    @Test fun aNumberSavedWhoseReplyWasLostIsSaved() = runTest {
        sink.lostReplies += null
        assertEquals(TrackerChange.Saved("Saved: VO-002 → VO-009."), renumbering().changeNumber(base, "v2", "9", confirmed = false))
        assertEquals("written once", 1, sink.committedUpdates.count { it.first == "$org/variations/v2" })
        assertEquals(listOf(job), told)
    }

    @Test fun withoutTheRulesNoNumberIsWritten() = runTest {
        for (silent in listOf("VARIATION_NUMBER_CHANGE_NOT_FOUND_MESSAGE", "variationParentIdForms", "parseVariationDocument", "parseVariationTrackerDocument", "variationNumberChangeChoice", "variationNumberChangeWriteFields", "variationNumberChangeTrackerWriteFields", "variationRenumberSavedMessage", "variationRenumberCopyWrites", "variationLogSave")) {
            assertEquals(silent, TrackerChange.RulesUnavailable, renumbering(engine(setOf(silent))).changeNumber(base, "v2", "9", confirmed = false))
        }
        nothingWritten()
    }

    // MARK: - The page's actions: the gate and Reopen

    private val online = MutableStateFlow(true)
    private var reopened: VariationSave = VariationSave.Saved("v1")
    private val statuses = mutableListOf<Pair<String, String>>()
    private val statusJobs = mutableListOf<String?>()
    private val variations = object : VariationSaving {
        override val online = this@VariationRenumberingTest.online
        override fun newId() = error("not asked")
        override suspend fun gate() = ActionGate.Enabled
        override suspend fun savedTrades(session: Session): List<String>? = null
        override suspend fun saveTrade(session: Session, trade: String) = error("not asked")
        override suspend fun open(session: Session, variationId: String, jobId: String?) = error("not asked")
        override suspend fun add(session: Session, id: String, job: VariationJob, form: VariationFormInput, existing: List<JsonObject>, prefix: String, padding: Int) = error("not asked")
        override suspend fun edit(session: Session, opened: JsonObject, form: VariationFormInput) = error("not asked")
        override suspend fun setStatus(session: Session, variationId: String, status: String, jobId: String?): VariationSave {
            statuses += variationId to status
            statusJobs += jobId
            return reopened
        }
    }

    private fun actions(e: CannedEngine = engine()) = VariationTrackerActions(
        e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), OfflineGate(e), online, session, renumbering(e), variations, "j1",
    )

    private val pinnedRow = VariationTrackerRow("v1", "VO-001", pinned = true, status = "submitted", heading = "", pinnedText = "")

    @Test fun reopenIsTheStatusChangeBackToOpen() = runTest {
        assertEquals(TrackerChange.Saved("VO-001 is open again. Drag it to its new place."), actions().reopen(pinnedRow))
        assertEquals(listOf("v1" to "open"), statuses)
        assertEquals("the page's job, for one that is only in the settings copies", listOf<String?>("j1"), statusJobs)
        val answers = mapOf(
            VariationSave.Unchanged to TrackerChange.Unchanged, VariationSave.NoName to TrackerChange.NoName, VariationSave.RulesUnavailable to TrackerChange.RulesUnavailable,
            VariationSave.Offline(offline) to TrackerChange.NotSaved(offline), VariationSave.Failed("No.") to TrackerChange.NotSaved("No."), VariationSave.Refused("Gone.") to TrackerChange.NotSaved("Gone."),
        )
        for ((save, change) in answers) {
            reopened = save
            assertEquals(change, actions().reopen(pinnedRow))
        }
    }

    @Test fun offlineNothingOnTheTrackerIsSaved() = runTest {
        online.value = false
        for (change in listOf(actions().saveOrder(base, listOf("v3", "v2")), actions().changeNumber(base, "v2", "9", confirmed = false), actions().reopen(pinnedRow))) {
            assertEquals(TrackerChange.NotSaved(offline), change)
        }
        assertEquals(0, sink.transactionRuns)
        assertTrue(statuses.isEmpty())
    }
}
