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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import us.projectplanner.android.rulebook.StoredDocument

/*
 * The variation Tracker page (A52, iOS `VariationTrackerView`) with a stand-in engine. Each canned answer is the packed
 * rulebook's own (1.125.0, node run of canonical-business.js, 16 Dec) for the inputs used here; the wrappers are run on
 * the real rulebook on the emulator (core/rulebook VariationTrackerRulesTest).
 */
class VariationTrackerTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val asked = mutableMapOf<String, MutableList<JsonArray>>()

    private val lockedMessage = "The order is locked. Unlock it in the tracker to move or renumber variations."
    private val unlocked = "Order unlocked. You can drag open variations again."
    private val note = "New variations and drags never reuse a number, and the others do not close a gap."

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        // The job's managers: a viewer id in `managerIds`.
        "isJobManager" to { a ->
            val ids = a[0].jsonObject["ids"]!!.jsonArray.map { it.jsonPrimitive.content }
            val stored = (a[1].jsonObject["managerIds"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
            JsonPrimitive(ids.any { it in stored })
        },
        // Admins always; a manager only with `managesJob`; never in operative mode.
        "canRenumberVariations" to { a ->
            val role = a[0].jsonObject
            val manages = a[1].jsonObject["managesJob"] == JsonPrimitive(true)
            JsonPrimitive(
                role["isOperativeMode"] != JsonPrimitive(true) &&
                    (role["isAdmin"] == JsonPrimitive(true) || (role["isManager"] == JsonPrimitive(true) && manages)),
            )
        },
        // The rulebook's plan of the rows below (v3 removed: left out; v4 closed at place 3).
        "variationRenumberPlan" to { a ->
            // A locked order is refused even when no new one is given; the page shows the rows all the same.
            val refused = if (a[0].jsonObject["orderLocked"] == JsonPrimitive(true)) "\"$lockedMessage\"" else "null"
            json(
                """{"rows":[{"id":"v1","from":"VO-001","to":"VO-001","changed":false,"pinned":true,"sequence":1,"sequenceChanged":false},""" +
                    """{"id":"v2","from":"VO-002","to":"VO-002","changed":false,"pinned":false,"sequence":2,"sequenceChanged":false},""" +
                    """{"id":"v4","from":"VO-004","to":"VO-004","changed":false,"pinned":true,"sequence":3,"sequenceChanged":true}],"changes":[],"refused":$refused}""",
            )
        },
        "variationPinnedMoveText" to { a ->
            val row = a[0].jsonObject
            val label = if (row["status"] == JsonPrimitive("closed")) "closed" else "submitted"
            val help = when (a[1].jsonObject["mayReopen"]) {
                JsonPrimitive(true) -> " To move it, reopen it: change its status back to Open."
                JsonPrimitive(false) -> " An admin or a manager can reopen it."
                else -> ""
            }
            JsonPrimitive("${row["voNumber"]!!.jsonPrimitive.content} is $label and locked. Submitted and closed variations keep their numbers. They cannot be moved.$help")
        },
        "variationHoursText" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content + " written") },
        "variationDateText" to { a -> if (a[0] is JsonNull) JsonPrimitive("") else JsonPrimitive("15 Nov 2026") },
        "VARIATION_ORDER_LOCKED_MESSAGE" to { _ -> JsonPrimitive(lockedMessage) },
        "VARIATION_UNLOCK_ORDER_BUTTON_LABEL" to { _ -> JsonPrimitive("Unlock order") },
        "VARIATION_ORDER_UNLOCKED_MESSAGE" to { _ -> JsonPrimitive(unlocked) },
        "VARIATION_TRACKER_NUMBER_NOTE" to { _ -> JsonPrimitive(note) },
        "VARIATION_REOPEN_BUTTON_LABEL" to { _ -> JsonPrimitive("Reopen") },
        "VARIATION_NUMBER_CHANGE_BUTTON_LABEL" to { _ -> JsonPrimitive("Change number") },
        "VARIATION_NUMBER_REUSE_CONFIRM_BUTTON_LABEL" to { _ -> JsonPrimitive("Use it again") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        // `variationTrackerWriteFields(stored, { kind: 'unlockOrder' })` as the rulebook answers these inputs.
        "variationTrackerWriteFields" to { a ->
            val stored = a[0] as? JsonObject
            when {
                stored == null -> JsonNull
                stored["orderLocked"] == JsonPrimitive(true) ->
                    json("""{"set":{"orderLocked":false},"remove":["orderLockedByUid","orderLockedByName","orderLockedAt"]}""")
                else -> JsonNull
            }
        },
    )

    private fun engine(silent: Set<String> = emptySet()): CannedEngine {
        val all = (cannedOfflineRules + rules).filterKeys { it !in silent }
        return CannedEngine(all.mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } })
    }

    private val variations = listOf(
        json("""{"id":"v1","voNumber":"VO-001","status":"submitted","sequence":1,"heading":"Extra socket"}"""),
        json("""{"id":"v2","voNumber":"VO-002","status":"open","sequence":2,"heading":""}"""),
        json("""{"id":"v3","voNumber":"VO-003","status":"open","sequence":3,"heading":"Gone","isDeleted":true}"""),
        json("""{"id":"v4","voNumber":"VO-004","status":"closed","sequence":4,"heading":"Skip"}"""),
    )
    private val live = variations.filter { it["isDeleted"] != JsonPrimitive(true) }
    private val totals = json("""{"count":3,"labourHours":7.5,"materialsCount":2,"evidenceCount":1}""")
    private val job = json("""{"id":"j1","collection":"projects","managerIds":["m1"]}""")
    private val viewer = json("""{"ids":["m1"],"email":"m@x.test"}""")
    private val manager = json("""{"isManager":true}""")
    private val lockedTracker = json("""{"enabled":true,"prefix":"VO-","padding":3,"orderLocked":true,"orderLockedByName":"Sam","orderLockedAtMs":1794736800000}""")
    private val openTracker = json("""{"enabled":true,"prefix":"VO-","padding":3,"orderLocked":false}""")

    private suspend fun build(
        e: CannedEngine = engine(),
        role: JsonObject = manager,
        who: JsonObject = viewer,
        tracker: JsonObject = lockedTracker,
        jobs: List<JsonObject> = listOf(job),
        twin: List<JsonObject> = emptyList(),
        kind: String = "projects",
    ) = VariationTrackerBuilder(e, "Europe/London").build(
        "j1", kind, who, role, Live.Rows(jobs, fromCache = false, failedSources = 0, twinSmallWorks = twin), emptyList(), variations, live, tracker, totals,
    )

    // MARK: the page

    @Test fun theRowsAreTheRulebooksPlanOfTheVariationsNotRemoved() = runTest {
        val t = build()!!
        assertEquals(listOf("v1", "v2", "v4"), t.rows.map { it.id })
        assertEquals(listOf("VO-001", "VO-002", "VO-004"), t.rows.map { it.number })
        assertEquals(listOf(true, false, true), t.rows.map { it.pinned })
        assertEquals(listOf("submitted", "open", "closed"), t.rows.map { it.status })
        // Every stored variation goes to the plan, the removed one included (its number stays reserved), with no new order.
        val input = asked.getValue("variationRenumberPlan").single()[0].jsonObject
        assertEquals(4, input["rows"]!!.jsonArray.size)
        assertEquals(JsonArray(emptyList()), input["order"])
        assertEquals(JsonPrimitive(true), input["orderLocked"])
        assertEquals(JsonPrimitive("VO-"), input["prefix"])
        assertEquals(JsonPrimitive(3), input["padding"])
    }

    @Test fun theHeaderIsTheRulebooksTotals() = runTest {
        val t = build()!!
        assertEquals(3, t.count)
        assertEquals("7.5 written", t.hours)
        assertEquals(2, t.materials)
        assertEquals(1, t.evidence)
    }

    @Test fun aManagerOfThisJobMayReorderAndSeesThePinnedWords() = runTest {
        val t = build()!!
        assertTrue(t.canReorder)
        assertTrue(t.jobLoaded)
        assertEquals("VO-001 is submitted and locked. Submitted and closed variations keep their numbers. They cannot be moved. To move it, reopen it: change its status back to Open.", t.rows[0].pinnedText)
        assertNull(t.rows[1].pinnedText)
        assertEquals("VO-004 is closed and locked. Submitted and closed variations keep their numbers. They cannot be moved. To move it, reopen it: change its status back to Open.", t.rows[2].pinnedText)
        // Everyone on this page may set a status, as on the iPhone (`canEditVariation`).
        assertEquals(json("""{"mayReopen":true}"""), asked.getValue("variationPinnedMoveText").first()[1])
        assertEquals(JsonPrimitive(true), asked.getValue("canRenumberVariations").single()[1].jsonObject["managesJob"])
    }

    @Test fun whoMayReorderGetsWhatAChangeIsWorkedOutFrom() = runTest {
        val t = build()!!
        val base = t.base!!
        assertEquals("every variation, the removed one too", variations, base.rows)
        assertEquals(VariationJob("j1", "projects", ""), base.job)
        assertEquals(manager to true, base.role to base.managesJob)
        assertEquals("VO-" to 3, t.prefix to t.padding)
        assertEquals(listOf("v2"), t.openIds)
        assertEquals(VariationTrackerLabels("Reopen", "Change number", "Use it again"), t.labels)
    }

    @Test fun aMoveIsShownWithTheNumbersItGives() = runTest {
        val e = engine()
        val t = build(e)!!
        val rows = actions(e).preview(t, listOf("v2"))!!
        assertEquals(t.rows, rows)
        assertEquals(JsonArray(listOf(JsonPrimitive("v2"))), asked.getValue("variationRenumberPlan").last()[0].jsonObject["order"])
        assertNull(actions(engine(silent = setOf("variationRenumberPlan"))).preview(t, listOf("v2")))
    }

    @Test fun aManagerOfAnotherJobSeesItReadOnly() = runTest {
        val t = build(who = json("""{"ids":["m2"]}"""))!!
        assertFalse(t.canReorder)
        assertNull(t.base)
        assertTrue(t.rows.all { it.pinnedText == null })
        assertNull(asked["variationPinnedMoveText"])
    }

    /** A small work whose id a project has too: its own managers reorder its variations, not the project's (iOS `VariationsListView` `project`). */
    @Test fun aSmallWorksTrackerAsksAboutTheSmallWorksManagers() = runTest {
        val project = json("""{"id":"j1","collection":"projects","managerIds":["m2"]}""")
        val small = json("""{"id":"j1","collection":"smallWorks","managerIds":["m1"]}""")
        val others = json("""{"ids":["m2"]}""")
        assertTrue(build(jobs = listOf(project), twin = listOf(small), kind = "smallWorks")!!.canReorder)
        assertFalse(build(jobs = listOf(project), twin = listOf(small))!!.canReorder)
        assertFalse(build(jobs = listOf(project), twin = listOf(small), kind = "smallWorks", who = others)!!.canReorder)
        assertTrue(build(jobs = listOf(project), twin = listOf(small), who = others)!!.canReorder)
    }

    @Test fun withoutTheJobTheTrackerIsReadOnlyAsOnTheIphone() = runTest {
        val t = build(role = json("""{"isAdmin":true}"""), jobs = emptyList())!!
        assertFalse(t.jobLoaded)
        assertFalse(t.canReorder)
        assertNull(asked["isJobManager"])
        assertNull(asked["canRenumberVariations"])
    }

    @Test fun theJobIsFoundByIdAsTheListFindsIt() = runTest {
        // `SiteJob.row`: the job's id, whatever its collection field says.
        val t = build(jobs = listOf(json("""{"id":"j1","managerIds":["m1"]}""")))!!
        assertTrue(t.jobLoaded)
        assertTrue(t.canReorder)
    }

    @Test fun theLockShowsWhoAndWhenWithTheRulebooksWords() = runTest {
        val t = build()!!
        assertTrue(t.orderLocked)
        assertEquals("Sam", t.lockedByName)
        assertEquals("15 Nov 2026", t.lockedOn)
        assertEquals(JsonPrimitive("Europe/London"), asked.getValue("variationDateText").single()[1])
        assertEquals(lockedMessage, t.lockedMessage)
        assertEquals("Unlock order", t.unlockLabel)
        assertEquals(note, t.numberNote)
    }

    @Test fun anUnlockedOrderAsksNoDate() = runTest {
        val t = build(tracker = openTracker)!!
        assertFalse(t.orderLocked)
        assertEquals("", t.lockedOn)
        assertNull(asked["variationDateText"])
    }

    @Test fun noRulebookAnswerIsNoPage() = runTest {
        for (name in listOf("isJobManager", "canRenumberVariations", "variationRenumberPlan", "variationPinnedMoveText", "variationDateText", "variationHoursText", "VARIATION_TRACKER_NUMBER_NOTE")) {
            assertNull(name, build(e = engine(silent = setOf(name))))
        }
    }

    // MARK: Unlock order

    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private val session = Session(
        uid = "u1", email = null, organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val path = "organizations/o1/variationTrackers/j1"

    private fun actions(e: CannedEngine = engine()) =
        FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000).let { writer ->
            // Orders, numbers and Reopen are VariationRenumberingTest's.
            VariationTrackerActions(
                e, writer, OfflineGate(e), online, session, VariationRenumbering(e, writer, NoReads, { _, _, _ -> }, session),
                VariationEditor(e, writer, NoDocuments, NoReads, OfflineGate(e), online, { _, _, _ -> }),
            )
        }

    private object NoReads : UserDeleteReads {
        override suspend fun document(path: String): ServerRead<JsonObject?> = error("not read")
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> = error("not read")
    }

    private object NoDocuments : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = error("not read")
        override suspend fun serverOnly(path: String): DocumentRead = error("not read")
    }

    @Test fun unlockWritesExactlyTheRulebooksFieldsWithMetadataInOneTransaction() = runTest {
        sink.docs[path] = json("""{"orderLocked":true,"orderLockedByUid":"u9","orderLockedByName":"Sam","orderLockedAt":5,"prefix":"VO-"}""")
        assertEquals(TrackerUnlockResult.Unlocked(unlocked), actions().unlockOrder("j1"))
        assertEquals(1, sink.transactionRuns)
        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(false, fields["orderLocked"])
        assertEquals("DELETE", fields["orderLockedByUid"])
        assertEquals("DELETE", fields["orderLockedByName"])
        assertEquals("DELETE", fields["orderLockedAt"])
        assertEquals("u1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        assertFalse(fields.containsKey("prefix"))
        // The builder read the stored copy inside the transaction.
        assertEquals(JsonPrimitive(true), asked.getValue("variationTrackerWriteFields").single()[0].jsonObject["orderLocked"])
        assertEquals("unlockOrder", asked.getValue("variationTrackerWriteFields").single()[1].jsonObject["kind"]!!.jsonPrimitive.content)
    }

    @Test fun nothingIsWrittenWhenTheOrderIsNotLockedOrTheTrackerIsMissing() = runTest {
        sink.docs[path] = json("""{"orderLocked":false}""")
        assertEquals(TrackerUnlockResult.Unlocked(unlocked), actions().unlockOrder("j1"))
        sink.docs.remove(path)
        assertEquals(TrackerUnlockResult.Unlocked(unlocked), actions().unlockOrder("j1"))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun offlineNothingIsWrittenAndTheRulebooksWordsAreShown() = runTest {
        online.value = false
        sink.docs[path] = json("""{"orderLocked":true}""")
        val a = actions()
        assertEquals(ActionGate.Disabled("Connect to the internet to change this"), a.gate())
        assertEquals(TrackerUnlockResult.OnlineOnly("Connect to the internet to change this"), a.unlockOrder("j1"))
        assertEquals(0, sink.transactionRuns)
        assertEquals("variations.renumber", asked.getValue("offlineAvailability").first()[0].jsonPrimitive.content)
    }

    @Test fun aRefusalIsShownAndNothingIsWritten() = runTest {
        sink.docs[path] = json("""{"orderLocked":true}""")
        sink.transactionErrors.addLast(Refusal("permission-denied"))
        val result = actions().unlockOrder("j1")
        assertEquals(TrackerUnlockResult.Failed("The order was not unlocked. The server refused it."), result)
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun noBuilderAnswerWritesNothing() = runTest {
        sink.docs[path] = json("""{"orderLocked":true}""")
        assertEquals(TrackerUnlockResult.RulesUnavailable, actions(engine(silent = setOf("variationTrackerWriteFields"))).unlockOrder("j1"))
        assertEquals(TrackerUnlockResult.RulesUnavailable, actions(engine(silent = setOf("VARIATION_ORDER_UNLOCKED_MESSAGE"))).unlockOrder("j1"))
        assertTrue(sink.committedUpdates.isEmpty())
    }
}
