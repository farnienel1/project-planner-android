package us.projectplanner.android.data

import com.google.firebase.Timestamp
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
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The task writes (parity A42) against canned rulebook answers. `tasks-writes-canned.json` was produced by running the
 * packed `canonical-business.js` 1.125.0 with node: each entry of `calls` is a function, the exact arguments Android
 * must pass and the rulebook's answer (constants have no arguments). The fake engine answers only a call whose
 * arguments match exactly, so these tests also prove the inputs Android builds for `taskFormErrors`, `taskFields`,
 * `taskWriteFields`, `taskStatusChangeFields` and `taskCompleteStep`. Nothing here decides who may act or what is
 * stored: the tests check the editor writes what the answers say, where they say, and nothing when they refuse. The
 * real engine is tested on the emulator (`TaskWriteRulesTest`).
 */
class TaskEditorTest {
    private val canned: JsonObject = Json.parseToJsonElement(javaClass.getResource("/tasks-writes-canned.json")!!.readText()).jsonObject
    private val refs: JsonObject = canned["refs"]!!.jsonObject
    private val stored: JsonObject = refs["stored"]!!.jsonObject

    private class Canned(private val calls: List<JsonObject>) : RulebookEngine {
        val asked = mutableListOf<String>()
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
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

    /** Who hears what: the notice and the task it was given. */
    private val told = mutableListOf<Pair<String, JsonObject>>()

    private fun engine() = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject })

    /** A constant's canned answer (its text). */
    private fun constantText(name: String): String =
        canned["calls"]!!.jsonArray.map { it.jsonObject }.first { it["function"]!!.jsonPrimitive.content == name }["answer"]!!.jsonPrimitive.content

    private fun taskCopy(group: String, key: String): String =
        canned["calls"]!!.jsonArray.map { it.jsonObject }.first { it["function"]!!.jsonPrimitive.content == "TASK_COPY" }["answer"]!!
            .jsonObject[group]!!.jsonObject[key]!!.jsonPrimitive.content

    private val adminDocument = Json.parseToJsonElement("""{"permissions":{"adminAccess":true},"firstName":"Site","surname":"Lead"}""").jsonObject
    private val managerDocument = Json.parseToJsonElement("""{"permissions":{"managerAccess":true},"permissionLevel":"manager"}""").jsonObject

    private fun session(userDocument: JsonObject = adminDocument, timeZone: String = "Europe/London") = Session(
        uid = "u1",
        email = null,
        organizationId = "org1",
        organizationName = "Test organisation",
        timeZone = timeZone,
        permissionLevel = "admin",
        user = JsonObject(emptyMap()),
        userDocument = userDocument,
    )

    private val path = "organizations/org1/tasks/T1"
    private val nowMs = 1_797_100_000_123L
    private val now = Timestamp(1_797_100_000L, 123_000_000)

    /** The stored task as Firestore hands it over: its instants as Timestamps. */
    private fun storedData(doc: JsonObject = stored): Map<String, Any?> = (plain(doc) as Map<String, Any?>).mapValues { (_, v) ->
        if (v is Map<*, *> && v.keys == setOf("seconds", "nanoseconds")) Timestamp((v["seconds"] as Long), (v["nanoseconds"] as Long).toInt()) else v
    }

    private fun plain(value: JsonElement): Any? = when (value) {
        JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.longOrNull ?: value.content.toDouble()
        is JsonObject -> value.mapValues { plain(it.value) }
        is JsonArray -> value.map { plain(it) }
    }

    private fun editor(
        engine: Canned,
        sink: FakeSink = FakeSink(),
        reader: FakeReader = FakeReader(DocumentRead.Found(storedData(), fromCache = false)),
        online: Boolean = true,
    ) = TaskEditor(
        engine,
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        reader,
        MutableStateFlow(online),
        notices = object : TaskNotices {
            override fun created(session: Session, task: JsonObject) = tell("created", task)
            override fun completed(session: Session, task: JsonObject) = tell("completed", task)
            private fun tell(what: String, task: JsonObject) {
                assertTrue("told only once the write was handed over", sink.written.isNotEmpty())
                told += what to task
            }
        },
        newId = { "T1" },
        nowMs = { nowMs },
    )

    private val newTask = TaskDraft(
        title = " Fix gate ",
        locationId = "J1",
        operativeIds = listOf("op1"),
        dueDayKey = "2026-12-12",
        priority = "High",
        items = listOf(TaskDraftItem("I1", "Isolate supply"), TaskDraftItem("I2", "  ")),
    )

    private val storedDraft = TaskDraft(
        title = "Fix gate now",
        locationId = "J1",
        operativeIds = listOf("op1"),
        dueDayKey = "2026-12-12",
        priority = "High",
        items = listOf(TaskDraftItem("i1", "Isolate supply"), TaskDraftItem("i2", "Fit new gate")),
        status = "In Progress",
    )

    private val metadata = mapOf("updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")

    @Test fun aNewTaskIsTheRulebooksFieldsWithTimestampsAndTheWriteMetadata() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).create(session(), newTask)
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        val (writtenPath, fields, merge) = sink.sets.single()
        assertEquals(path, writtenPath)
        assertFalse("a new task is written whole", merge)
        val set = plain(refs["created"]!!.jsonObject["set"]!!) as Map<String, Any?>
        val dueMs = refs["dueMs"]!!.jsonPrimitive.longOrNull!!
        val expected = set + mapOf(
            "dueDate" to Timestamp(dueMs / 1000, 0),
            "createdAt" to now,
        ) + metadata
        assertEquals(expected, fields)
        assertEquals("the organisation's day start (organizationDayStartMs)", Timestamp(1_797_033_600L, 0), fields["dueDate"])
        assertEquals("Site Lead", fields["createdBy"])
        assertEquals("u1", fields["createdByUserId"])
        val (what, task) = told.single()
        assertEquals("created", what)
        assertEquals(
            listOf("T1", "Fix gate", "Site Lead", "u1"),
            listOf("id", "title", "createdBy", "createdByUserId").map { task[it]!!.jsonPrimitive.content },
        )
        assertEquals(JsonArray(listOf(JsonPrimitive("op1"))), task["assignedOperativeIds"])
    }

    /** The server took longer than the wait: its people are told when it has the task, and nobody when it refuses it. */
    @Test fun aTaskConfirmedLateIsToldThen() = runTest {
        for (refusal in listOf(null, Refusal("permission-denied"))) {
            val sink = FakeSink().apply { answerAtOnce = null }
            assertEquals(TaskSave.PendingSync, editor(engine(), sink).create(session(), newTask))
            assertTrue("not before the server has it", told.isEmpty())
            sink.finish!!(refusal)
            assertEquals(if (refusal == null) listOf("created") else emptyList(), told.map { it.first })
            told.clear()
        }
        val refused = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val answer = editor(engine(), refused).create(session(), newTask)
        assertTrue("got $answer", answer != TaskSave.Saved && answer != TaskSave.PendingSync)
        assertTrue(told.isEmpty())
    }

    @Test fun aFormTheRulebookRefusesIsNotSaved() = runTest {
        val sink = FakeSink()
        val result = editor(engine(), sink).create(session(), TaskDraft(locationId = "J1"))
        val errors = (refs["invalid"]!!.jsonObject).mapValues { it.value.jsonPrimitive.content }
        assertEquals(TaskSave.Invalid(errors), result)
        assertTrue(errors.isNotEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineNothingIsWrittenAndTheRulebookSaysWhy() = runTest {
        val sink = FakeSink()
        val reader = FakeReader(DocumentRead.Found(storedData(), fromCache = false))
        val e = editor(engine(), sink, reader, online = false)
        val expected = TaskSave.OnlineOnly(constantText("OFFLINE_ONLINE_ONLY_MESSAGE"))
        assertEquals(expected, e.blocked())
        assertEquals(expected, e.create(session(), newTask))
        assertEquals(expected, e.delete(session(), "T1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.committed.isEmpty())
        assertTrue(reader.asked.isEmpty())
    }

    @Test fun anEditWritesOnlyWhatChangedFromTheServerCopy() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val reader = FakeReader(DocumentRead.Found(storedData(), fromCache = false))
        val result = editor(engine, sink, reader).update(session(), "T1", storedDraft)
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        assertEquals(listOf(path), reader.asked)
        assertTrue("a partial update, never a set", sink.sets.isEmpty())
        val (writtenPath, fields) = sink.written.single()
        assertEquals(path, writtenPath)
        assertEquals(expectedUpdate("edited"), fields)
        assertFalse("the due day did not change, so it is not asked again", "organizationDayStartMs" in engine.asked)
    }

    @Test fun startWritesTheRulebooksStatusChange() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).act(session(), "T1", "start", isAssignee = false)
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        assertEquals(expectedUpdate("started"), sink.written.single().second)
    }

    @Test fun completeIsRefusedUntilTheChecklistIsTicked() = runTest {
        val sink = FakeSink()
        val hint = refs["notReady"]!!.jsonObject["hint"]!!.jsonPrimitive.content
        val result = editor(engine(), sink).complete(session(), "T1", listOf("i1"), "", isAssignee = false)
        assertEquals(TaskSave.NotReady(hint), result)
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun completeWritesTheTicksNotesAndCompletion() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).complete(session(), "T1", listOf("i1", "i2"), " Done ", isAssignee = false)
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        val fields = sink.written.single().second
        assertEquals(expectedUpdate("completed"), fields)
        assertEquals(now, fields["completedAt"])
        assertEquals("Site Lead", fields["completedBy"])
        val (what, task) = told.single()
        assertEquals("completed", what)
        assertEquals(
            listOf("T1", "Fix gate", "Site Lead", "u1", "Site Lead"),
            listOf("id", "title", "createdBy", "createdByUserId", "completedBy").map { task[it]!!.jsonPrimitive.content },
        )
    }

    /** Somebody else completed it since the page opened: the ticks and notes are saved, and its creator is not told twice. */
    @Test fun aTaskAlreadyCompletedTellsNobodyAgain() = runTest {
        val canned = engine()
        val engine = object : RulebookEngine by canned {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when (function) {
                "taskFields" -> RuleAnswer.Value(args[0])
                "taskWriteFields" -> RuleAnswer.Value(Json.parseToJsonElement("""{"set":{"completionNotes":"Again"},"remove":[]}"""))
                "taskProofFields" -> RuleAnswer.Value(Json.parseToJsonElement("""{"completedItemIds":["i1","i2"],"completionNotes":"Again"}"""))
                else -> canned.call(function, args, memo)
            }
        }
        val sink = FakeSink()
        val editor = TaskEditor(
            engine, FirestoreWriter(canned, sink, PendingWrites(), waitMillis = 1_000), readerOf(completedDoc), MutableStateFlow(true),
            notices = object : TaskNotices {
                override fun created(session: Session, task: JsonObject) = error("not a new task")
                override fun completed(session: Session, task: JsonObject) = error("told already")
            },
            newId = { "T1" }, nowMs = { nowMs },
        )
        assertEquals(canned.missed.toString(), TaskSave.Saved, editor.complete(session(), "T1", listOf("i1", "i2"), "Again", isAssignee = false))
        assertEquals("Again", sink.written.single().second["completionNotes"])
    }

    @Test fun anAdminDeletesTheTaskInATransaction() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).delete(session(), "T1")
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        assertEquals(listOf(path to null), sink.committed.single())
    }

    @Test fun aManagerMayNotDelete() = runTest {
        val sink = FakeSink()
        assertEquals(false, refs["managerAccess"]!!.jsonObject["canDelete"]!!.jsonPrimitive.booleanOrNull)
        assertEquals(TaskSave.NotAllowed, editor(engine(), sink).delete(session(managerDocument), "T1"))
        assertTrue(sink.committed.isEmpty())
    }

    @Test fun aRefusedDeleteSaysOnlyAnAdminMay() = runTest {
        val sink = FakeSink()
        sink.transactionErrors.add(Refusal("permission-denied"))
        val result = editor(engine(), sink).delete(session(), "T1")
        assertEquals(TaskSave.Failed(taskCopy("errors", "deleteRefused")), result)
    }

    @Test fun anEditOfATaskDeletedElsewhereIsRefused() = runTest {
        val sink = FakeSink()
        val result = editor(engine(), sink, FakeReader(DocumentRead.Missing)).update(session(), "T1", storedDraft)
        assertEquals(TaskSave.Failed(constantText("EDIT_OF_MISSING_DOCUMENT_MESSAGE")), result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEditIsNeverBuiltOnThePhonesCopy() = runTest {
        val sink = FakeSink()
        val cached = FakeReader(DocumentRead.Found(storedData(), fromCache = true))
        val result = editor(engine(), sink, cached).update(session(), "T1", storedDraft)
        assertEquals(TaskSave.Failed(taskCopy("errors", "saveFailed")), result)
        assertTrue(sink.written.isEmpty())
    }

    private val completedDoc: JsonObject get() = refs["completedDoc"]!!.jsonObject

    private fun readerOf(doc: JsonObject) = FakeReader(DocumentRead.Found(storedData(doc), fromCache = false))

    @Test fun reopenClearsTheCompletion() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink, readerOf(completedDoc)).act(session(), "T1", "reopen", isAssignee = false)
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        val fields = sink.written.single().second
        assertEquals(expectedUpdate("reopened"), fields)
        assertEquals("DELETE", fields["completedAt"])
        assertEquals("DELETE", fields["completedBy"])
    }

    @Test fun aStaleStartOnATaskCompletedMeanwhileWritesNothing() = runTest {
        val engine = engine()
        val sink = FakeSink()
        // The page showed Start; the server copy is Completed, where `taskActions` offers only Reopen.
        assertFalse(refs["offeredWhenCompleted"]!!.jsonObject["available"]!!.jsonArray.any { it.jsonPrimitive.content == "start" })
        val result = editor(engine, sink, readerOf(completedDoc)).act(session(), "T1", "start", isAssignee = false)
        assertEquals(engine.missed.toString(), TaskSave.NothingToSave, result)
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.sets.isEmpty())
    }

    /** The files are up already: the task is written once with their links, on the id they were uploaded under. */
    @Test fun aNewTasksFilesAreSavedWithIt() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val files = TaskAttachments(
            siteAudit = DeadlineAudit("SA-1", "Riser cupboard"), newImages = listOf("https://files.test/one.jpg"), newDocument = TaskDocument("https://files.test/spec.pdf", "spec.pdf"),
        )
        assertEquals(engine.missed.toString(), TaskSave.Saved, editor(engine, sink).create(session(), newTask.copy(id = "T9", attachments = files)))
        val (writtenPath, fields) = sink.sets.single()
        assertEquals("organizations/org1/tasks/T9", writtenPath)
        val dueMs = refs["dueMs"]!!.jsonPrimitive.longOrNull!!
        assertEquals((plain(refs["createdWithFiles"]!!.jsonObject["set"]!!) as Map<String, Any?>) + mapOf("dueDate" to Timestamp(dueMs / 1000, 0), "createdAt" to now) + metadata, fields)
        assertEquals("SA-1" to "spec.pdf", fields["attachedSiteAuditId"] to fields["attachedFileName"])
    }

    @Test fun anEditKeepsThePhotosLeftAndAddsTheNewOnes() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val reader = FakeReader(DocumentRead.Found(storedData(refs["storedWithPhotos"]!!.jsonObject), fromCache = false))
        val files = TaskAttachments(imageUrls = listOf("https://files.test/b.jpg"), newImages = listOf("https://files.test/c.jpg"))
        assertEquals(engine.missed.toString(), TaskSave.Saved, editor(engine, sink, reader).update(session(), "T1", storedDraft.copy(attachments = files)))
        assertEquals(expectedUpdate("editedPhotos"), sink.written.single().second)
    }

    @Test fun proofOfWorkIsSavedWithTheProgress() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val proof = TaskProof(listOf("https://files.test/proof.jpg"), listOf("https://files.test/cert.pdf"))
        assertEquals(engine.missed.toString(), TaskSave.Saved, editor(engine, sink).saveProgress(session(), "T1", listOf("i1", "i2"), " Half way ", isAssignee = false, proof = proof))
        assertEquals(expectedUpdate("proofSaved"), sink.written.single().second)
    }

    @Test fun theFormIsCheckedBeforeItsFilesGoUp() = runTest {
        assertEquals(null, editor(engine()).formRefusal(session(), newTask, creating = true))
        assertTrue(editor(engine()).formRefusal(session(), TaskDraft(locationId = "J1"), creating = true) is TaskSave.Invalid)
        assertEquals(TaskSave.OnlineOnly(constantText("OFFLINE_ONLINE_ONLY_MESSAGE")), editor(engine(), online = false).formRefusal(session(), newTask, creating = true))
    }

    @Test fun saveProgressKeepsTheStatus() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).saveProgress(session(), "T1", listOf("i1", "i2"), " Half way ", isAssignee = false)
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        assertTrue("only a completed task is told", told.isEmpty())
        val fields = sink.written.single().second
        assertEquals(expectedUpdate("progress"), fields)
        assertFalse("the status is never written by Save progress", "status" in fields)
        assertFalse("completedAt" in fields || "completedBy" in fields)
    }

    @Test fun anEditOfACompletedTaskKeepsItsCompletion() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val draft = storedDraft.copy(title = "Fix gate (done)", status = "Completed")
        val result = editor(engine, sink, readerOf(completedDoc)).update(session(), "T1", draft)
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        val fields = sink.written.single().second
        assertEquals(expectedUpdate("editedCompleted"), fields)
        assertFalse("completedAt" in fields || "completedBy" in fields || "status" in fields)
    }

    @Test fun anEditThatMovesTheDueDayWritesTheNewDayStart() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val draft = storedDraft.copy(title = "Fix gate", status = "To Do", dueDayKey = "2026-12-20")
        val result = editor(engine, sink).update(session(), "T1", draft)
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        val fields = sink.written.single().second
        val dueMs = refs["newDueMs"]!!.jsonPrimitive.longOrNull!!
        assertEquals(expectedUpdate("rescheduled") + ("dueDate" to Timestamp(dueMs / 1000, 0)), fields)
        assertEquals("20 Dec 2026 00:00 in London (GMT)", Timestamp(1_797_724_800L, 0), fields["dueDate"])
    }

    @Test fun aDueDayInNewYorkInSummerIsTheOrganisationsMidnight() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = editor(engine, sink).create(session(timeZone = "America/New_York"), newTask.copy(dueDayKey = "2027-07-15"))
        assertEquals(engine.missed.toString(), TaskSave.Saved, result)
        val fields = sink.sets.single().second
        val dueMs = refs["nyDueMs"]!!.jsonPrimitive.longOrNull!!
        assertEquals("15 Jul 2027 00:00 in New York is 04:00 UTC (summer time)", 1_815_624_000_000L, dueMs)
        assertEquals(Timestamp(1_815_624_000L, 0), fields["dueDate"])
        val set = plain(refs["nyCreated"]!!.jsonObject["set"]!!) as Map<String, Any?>
        assertEquals(set + mapOf("dueDate" to Timestamp(1_815_624_000L, 0), "createdAt" to now) + metadata, fields)
    }

    @Test fun withNoNameFromTheRulebookNothingIsInvented() = runTest {
        val engine = engine()
        val sink = FakeSink()
        assertEquals("", refs["namelessName"]!!.jsonPrimitive.content)
        val result = editor(engine, sink).create(session(refs["nameless"]!!.jsonObject), newTask)
        assertEquals(engine.missed.toString(), TaskSave.RulesUnavailable, result)
        assertTrue(sink.sets.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    /** The rulebook's `{ set, remove }` for [ref] as the writer sends it: tokens as Timestamps, removals as deletes. */
    private fun expectedUpdate(ref: String): Map<String, Any?> {
        val answer = refs[ref]!!.jsonObject
        val set = (plain(answer["set"]!!) as Map<String, Any?>).filterValues { it != TaskEditor.DUE_TOKEN }
            .mapValues { (_, v) -> if (v == TaskEditor.NOW_TOKEN) now else v }
        val removed = answer["remove"]!!.jsonArray.associate { it.jsonPrimitive.content to "DELETE" }
        return set + removed + metadata
    }
}
