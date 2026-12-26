package us.projectplanner.android.data

import com.google.firebase.Timestamp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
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
import us.projectplanner.android.rulebook.text

/**
 * The task writes (parity A42) against canned rulebook answers. `tasks-writes-canned.json` was produced by running the
 * packed `canonical-business.js` 1.125.0 with node: each entry of `calls` is a function, the exact arguments Android
 * must pass and the rulebook's answer (constants have no arguments); the last two (three checklist lines, a new PDF) were
 * read off web's `taskCompleteStep` and `taskAttachmentFields`. The fake engine answers only a call whose
 * arguments match exactly, so these tests also prove the inputs Android builds for `taskFormErrors`, `taskFields`,
 * `taskWriteFields`, `taskStatusChangeFields` and `taskCompleteStep`. The save of a stored task ([EditRules], 1.174.0):
 * the test gives the rulebook's answer and checks what was asked, with the task as the screen opened it. Nothing here
 * decides who may act or what is stored: the tests check the editor writes what the answers say, where they say, and
 * nothing when they refuse. The real engine is tested on the emulator (`TaskWriteRulesTest`, and two people on one task
 * against the security rules in `TaskMaterialNoticeRulesEmulatorTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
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

    /**
     * The rulebook on one save of a stored task: `taskFields` gives its input back (no details as "", as the rule),
     * `taskEditFields` answers [fields], [message] and [refusal] (null fields: no answer), `taskWriteFields` answers [writes] in turn
     * (none left: no answer), and the reader gives a stored task's status, checklist and ticks. The rest is [canned].
     */
    private class EditRules(val canned: Canned, val fields: JsonObject?, val message: String?, writes: List<JsonObject>, val refusal: String? = null) : RulebookEngine by canned {
        val edits = mutableListOf<JsonObject>()
        val writesAsked = mutableListOf<Pair<JsonElement, JsonElement>>()
        private val writesLeft = ArrayDeque(writes)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when (function) {
            "taskFields" -> RuleAnswer.Value(JsonObject(args[0].jsonObject + ("details" to JsonPrimitive(args[0].jsonObject.text("details").orEmpty()))))
            "parseTaskDocument" -> RuleAnswer.Value(read(args[0], args[1].jsonObject))
            "taskEditFields" -> {
                edits += args.single().jsonObject
                fields?.let { RuleAnswer.Value(JsonObject(mapOf("fields" to it, "message" to JsonPrimitive(message)) + listOfNotNull(refusal?.let { words -> "refusal" to JsonPrimitive(words) }))) } ?: RuleAnswer.NoAnswer("no answer")
            }
            "taskWriteFields" -> {
                writesAsked += args[0] to args[1]
                writesLeft.removeFirstOrNull()?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("no answer")
            }
            else -> canned.call(function, args, memo)
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, memo = false) }

        /** As the rulebook's reader: a status stored in any letter case, a line with its stored id and no description as null. */
        private fun read(id: JsonElement, stored: JsonObject) = JsonObject(mapOf(
            "id" to id,
            "status" to JsonPrimitive(stored.text("status").orEmpty().let { if (it.equals("completed", ignoreCase = true)) "Completed" else it }),
            "items" to JsonArray(stored.getValue("items").jsonArray.map { it.jsonObject }.map { line ->
                JsonObject(mapOf("id" to line.getValue("id"), "idStored" to JsonPrimitive(true), "title" to line.getValue("title"), "description" to JsonNull))
            }),
            "completedItemIds" to stored.getValue("completedItemIds"),
        ))

        /** The one `taskEditFields` asked: the stored task, the opened one, and the fields of `next` that differ from it. */
        val edit: Triple<JsonObject, JsonObject, Map<String, JsonElement>> get() {
            val (stored, opened, next) = listOf("stored", "opened", "next").map { edits.single().getValue(it).jsonObject }
            return Triple(stored, opened, next.filter { (key, value) -> opened[key] != value })
        }
    }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    /** The rulebook answers [fields] for the edit, and that all of them ([set], less [remove]) are to be written. */
    private fun rules(fields: String?, set: String? = fields, remove: List<String> = emptyList(), message: String? = null, refusal: String? = null) = EditRules(
        engine(), fields?.let { json(it) }, message, listOfNotNull(set?.let { write(it, remove) }), refusal,
    )
    private fun write(set: String, remove: List<String> = emptyList()) = JsonObject(mapOf("set" to json(set), "remove" to JsonArray(remove.map(::JsonPrimitive))))

    /** [doc] as the rulebook's reader gave it to the screen (`parseTaskDocument`). */
    private fun opened(doc: JsonObject = stored): JsonObject = canned["calls"]!!.jsonArray.map { it.jsonObject }
        .first { it["function"]!!.jsonPrimitive.content == "parseTaskDocument" && it["args"]!!.jsonArray[1] == doc }["answer"]!!.jsonObject

    /** The server with [doc] as the task is stored now (null: it is gone). */
    private fun server(doc: JsonObject? = stored) = FakeSink().apply { doc?.let { docs[path] = it } }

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

    private fun plain(value: JsonElement): Any? = when (value) {
        JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.longOrNull ?: value.content.toDouble()
        is JsonObject -> value.mapValues { plain(it.value) }
        is JsonArray -> value.map { plain(it) }
    }

    private fun TestScope.editor(
        engine: RulebookEngine,
        sink: FakeSink = FakeSink(),
        online: Boolean = true,
        signedIn: () -> String? = { "u1" },
    ) = TaskEditor(
        engine,
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        MutableStateFlow(online),
        backgroundScope,
        signedIn,
        notices = object : TaskNotices {
            override fun created(session: Session, task: JsonObject) = tell("created", task)
            override fun completed(session: Session, task: JsonObject) = tell("completed", task)
            private fun tell(what: String, task: JsonObject) {
                assertTrue("told only once the write was handed over", sink.written.isNotEmpty() || sink.committedUpdates.isNotEmpty())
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
        val e = editor(engine(), sink, online = false)
        val expected = TaskSave.OnlineOnly(constantText("OFFLINE_ONLINE_ONLY_MESSAGE"))
        assertEquals(expected, e.blocked())
        assertEquals(expected, e.create(session(), newTask))
        assertEquals(expected, e.update(session(), opened(), storedDraft))
        assertEquals(expected, e.delete(session(), "T1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.committed.isEmpty())
        assertEquals("not even read", 0, sink.transactionRuns)
    }

    // MARK: - Two people on one task (RULEBOOK §34, 1.174.0; web `taskStore.saveTask`)

    /**
     * A colleague changed the details and the priority while this form was open. The rulebook is asked with the task as the
     * form opened it, not as it is stored now, so what they changed is no change of this person's and is not put back.
     */
    @Test fun anEditIsJudgedAgainstTheTaskAsTheScreenOpenedIt() = runTest {
        val now = JsonObject(stored + mapOf("details" to JsonPrimitive("Use the grey paint"), "priority" to JsonPrimitive("Urgent")))
        val rules = rules("""{"title":"Fix gate now","status":"In Progress","completedBy":null,"completedAt":null}""", set = """{"title":"Fix gate now","status":"In Progress"}""")
        val sink = server(now)
        val result = editor(rules, sink).update(session(), opened(), storedDraft)
        assertEquals(rules.canned.missed.toString(), TaskSave.Saved, result)
        val (asked, open, changed) = rules.edit
        assertEquals("the task as it is stored now", now, asked)
        assertEquals("High" to "Fix gate", open.text("priority") to open.text("title"))
        assertEquals(instantOf(1_797_033_600L), open["dueDate"])
        assertEquals("only what this person changed differs", mapOf("title" to JsonPrimitive("Fix gate now"), "status" to JsonPrimitive("In Progress")), changed)
        assertEquals("the rulebook's fields go to taskWriteFields as they are", now to rules.fields, rules.writesAsked.single())
        assertTrue("a partial update, never a set", sink.sets.isEmpty() && sink.committed.single().isEmpty())
        assertEquals(path to mapOf("title" to "Fix gate now", "status" to "In Progress") + metadata, sink.committedUpdates.single())
        assertFalse("the due day did not change, so it is not asked again", "organizationDayStartMs" in rules.canned.asked)
        assertTrue("only a completed task is told", told.isEmpty())
    }

    @Test fun startAsksForTheStatusOnly() = runTest {
        val rules = rules("""{"status":"In Progress"}""")
        val sink = server()
        assertEquals(TaskSave.Saved, editor(rules, sink).act(session(), opened(), "start", isAssignee = false))
        assertEquals(mapOf<String, JsonElement>("status" to JsonPrimitive("In Progress")), rules.edit.third)
        assertEquals(mapOf("status" to "In Progress") + metadata, sink.committedUpdates.single().second)
    }

    /** The page showed Start; a colleague completed the task meanwhile. The rulebook leaves that alone, so nothing is written. */
    @Test fun aStaleStartOnATaskCompletedMeanwhileWritesNothing() = runTest {
        val rules = rules("{}")
        val sink = server(completedDoc)
        assertEquals(TaskSave.NothingToSave, editor(rules, sink).act(session(), opened(), "start", isAssignee = false))
        assertEquals("To Do", rules.edit.second.text("status"))
        assertTrue(sink.committedUpdates.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun reopenClearsTheCompletionTheScreenShowed() = runTest {
        val rules = rules("""{"status":"In Progress","completedBy":null,"completedAt":null}""", set = """{"status":"In Progress"}""", remove = listOf("completedBy", "completedAt"))
        val sink = server(completedDoc)
        val result = editor(rules, sink).act(session(), opened(completedDoc), "reopen", isAssignee = false)
        assertEquals(rules.canned.missed.toString(), TaskSave.Saved, result)
        val (_, open, changed) = rules.edit
        assertEquals("Completed" to instantOf(1_797_050_000L), open.text("status") to open["completedAt"])
        assertEquals(mapOf("status" to JsonPrimitive("In Progress"), "completedBy" to JsonNull, "completedAt" to JsonNull), changed)
        assertEquals(mapOf("status" to "In Progress", "completedBy" to "DELETE", "completedAt" to "DELETE") + metadata, sink.committedUpdates.single().second)
    }

    @Test fun completeIsRefusedUntilTheChecklistIsTicked() = runTest {
        val sink = server()
        val hint = refs["notReady"]!!.jsonObject["hint"]!!.jsonPrimitive.content
        val result = editor(engine(), sink).complete(session(), opened(), listOf("i1"), "", isAssignee = false)
        assertEquals(TaskSave.NotReady(hint), result)
        assertEquals(0, sink.transactionRuns)
        assertTrue(told.isEmpty())
    }

    private val completion = """"status":"Completed","completedBy":"Site Lead","completedAt":{"seconds":1797100000,"nanoseconds":123000000}"""

    /** Both lines and both ticks: the rulebook writes them together (`TASK_ITEMS_WRITE_GROUP`). */
    private val bothTicked = """"items":[{"id":"i1","title":"Isolate supply","description":""},{"id":"i2","title":"Fit new gate","description":""}],"completedItemIds":["i1","i2"]"""
    private val bothTickedWritten = plain(json("{$bothTicked}")) as Map<String, Any?>

    @Test fun completeWritesTheTicksNotesAndCompletionAndTellsOfTheTaskAsStored() = runTest {
        val rules = rules("""{"completionNotes":"Done",$bothTicked,$completion}""")
        // A colleague renamed it while the step was open.
        val sink = server(JsonObject(stored + ("title" to JsonPrimitive("Fix rear gate"))))
        val result = editor(rules, sink).complete(session(), opened(), listOf("i1", "i2"), " Done ", isAssignee = false)
        assertEquals(rules.canned.missed.toString(), TaskSave.Saved, result)
        val changed = rules.edit.third
        assertEquals(setOf("status", "completedBy", "completedAt", "completionNotes", "completedItemIds"), changed.keys)
        assertEquals(JsonArray(listOf("i1", "i2").map(::JsonPrimitive)), changed["completedItemIds"])
        val fields = sink.committedUpdates.single().second
        assertEquals("a Timestamp, as iOS and web store it", now, fields["completedAt"])
        assertEquals(mapOf("status" to "Completed", "completedBy" to "Site Lead", "completedAt" to now, "completionNotes" to "Done") + bothTickedWritten + metadata, fields)
        val (what, task) = told.single()
        assertEquals("completed", what)
        assertEquals(
            listOf("T1", "Fix rear gate", "Site Lead", "u1", "Site Lead"),
            listOf("id", "title", "createdBy", "createdByUserId", "completedBy").map { task[it]!!.jsonPrimitive.content },
        )
    }

    /**
     * Somebody else completed it since the page opened, on an older app that stores the status in small letters: the save
     * writes "Completed" over it, which completes nothing, so its creator is not told twice.
     */
    @Test fun aTaskAlreadyCompletedTellsNobodyAgain() = runTest {
        val theirs = JsonObject(completedDoc - "completionNotes" + mapOf("status" to JsonPrimitive("completed"), "completedBy" to JsonPrimitive("Olu Ade")))
        val rules = rules(
            """{"completionNotes":"Done",$bothTicked,"status":"Completed","completedBy":"Olu Ade","completedAt":{"seconds":1797050000,"nanoseconds":0}}""",
            set = """{"completionNotes":"Done","status":"Completed"}""",
        )
        val sink = server(theirs)
        assertEquals(TaskSave.Saved, editor(rules, sink).complete(session(), opened(), listOf("i1", "i2"), " Done ", isAssignee = false))
        assertEquals("their completion is the stored one", theirs, rules.edit.first)
        assertEquals(mapOf("completionNotes" to "Done", "status" to "Completed") + metadata, sink.committedUpdates.single().second)
        assertTrue(told.isEmpty())
        assertEquals("only the step's own checklist is asked about", 1, rules.canned.asked.count { it == "taskCompleteStep" })
    }

    /** A colleague added a line while the step was open: with that line unticked the task is not completed, and the step hears of it. */
    /** Point 38: `taskEditFields` refuses the completion; nothing is written and its words are said. */
    private val changed = "The checklist changed while you had this task open."

    @Test fun aLineAddedMeanwhileStopsTheCompletion() = runTest {
        val three = """"items":[{"id":"i1","title":"Isolate supply","description":""},{"id":"i2","title":"Fit new gate","description":""},{"id":"i3","title":"Lock the gate","description":""}]"""
        val rules = rules("""{"completionNotes":"Done",$three,"completedItemIds":["i1","i2"],$completion}""", refusal = changed)
        val sink = server(JsonObject(stored + json("{$three}")))
        val result = editor(rules, sink).complete(session(), opened(), listOf("i1", "i2"), " Done ", isAssignee = false)
        assertTrue("got $result, ${rules.canned.missed}", result is TaskSave.NotReady)
        val refused = result as TaskSave.NotReady
        assertEquals("the rulebook's words, not what the open screen said", changed, refused.hint)
        assertEquals("the lines as they are stored now", listOf("i1", "i2", "i3"), refused.task!!.getValue("items").jsonArray.map { it.jsonObject.text("id") })
        assertEquals(JsonArray(listOf("i1", "i2").map(::JsonPrimitive)), refused.task!!["completedItemIds"])
        assertEquals("the lines and ticks as they are stored, and nothing else", setOf("items", "completedItemIds"), refused.stored!!.keys)
        assertEquals(refused.task!!["items"], refused.stored!!["items"])
        assertEquals("before this person's ticks", stored["completedItemIds"], refused.stored!!["completedItemIds"])
        assertFalse(refused.maybeSaved)
        assertTrue(sink.committedUpdates.isEmpty())
        assertTrue(told.isEmpty())
    }

    private val replaced = "Changes saved. Your PDF replaced one somebody else put on this task while you had it open."

    @Test fun theRulebooksMessageComesBackWithTheSave() = runTest {
        val rules = rules(myPdf, message = replaced)
        val sink = server(withTheirPdf)
        val result = editor(rules, sink).update(session(), opened(), draftWithMyPdf)
        assertEquals(rules.canned.missed.toString(), TaskSave.SavedWith(replaced), result)
        val (asked, open, changed) = rules.edit
        assertEquals("theirs is stored, and was not there when the form opened", listOf("max.pdf", null), listOf(asked, open).map { it.text("attachedFileName") })
        assertEquals(json(myPdf).toMap(), changed)
        assertEquals("mine.pdf", sink.committedUpdates.single().second["attachedFileName"])
    }

    private val myPdf = """{"attachedFileURL":"https://files.test/mine.pdf","attachedFileName":"mine.pdf"}"""
    /** A colleague put a PDF on the task while the form was open. */
    private val withTheirPdf get() = JsonObject(stored + json("""{"attachedFileURL":"https://files.test/max.pdf","attachedFileName":"max.pdf"}"""))
    /** The form as it opened, with only this person's PDF added. */
    private val draftWithMyPdf get() = storedDraft.copy(title = "Fix gate", status = "To Do", attachments = TaskAttachments(newDocument = TaskDocument("https://files.test/mine.pdf", "mine.pdf")))

    /** The server stored the save and its answer was lost, so Firestore runs it again: nothing twice, and its notice stands. */
    @Test fun aSaveWhoseAnswerWasLostKeepsWhatTheFirstTryDid() = runTest {
        val fields = """{$bothTicked,$completion}"""
        val rules = EditRules(engine(), json(fields), null, listOf(write(fields), write("{}")))
        val sink = server().apply { lostReplies.addLast(null) }
        val result = editor(rules, sink).complete(session(), opened(), listOf("i1", "i2"), " Done ", isAssignee = false)
        assertEquals(rules.canned.missed.toString(), TaskSave.Saved, result)
        assertEquals(2, sink.transactionRuns)
        assertEquals("written once", 1, sink.committedUpdates.size)
        assertEquals("the second run asks whether the first one's fields are what is stored", rules.fields, rules.writesAsked[1].second)
        assertEquals("Completed", rules.writesAsked[1].first.jsonObject.text("status"))
        assertEquals("the edit is not asked again", 1, rules.edits.size)
        assertEquals("told once", listOf("completed"), told.map { it.first })
    }

    /** The same for the rulebook's message: on the second run the stored PDF is this person's own, but the first one replaced theirs. */
    @Test fun aSaveWhoseAnswerWasLostStillSaysWhatTheFirstTryReplaced() = runTest {
        val rules = EditRules(engine(), json(myPdf), replaced, listOf(write(myPdf), write("{}")))
        val sink = server(withTheirPdf).apply { lostReplies.addLast(null) }
        assertEquals(TaskSave.SavedWith(replaced), editor(rules, sink).update(session(), opened(), draftWithMyPdf))
        assertEquals(2 to 1, sink.transactionRuns to rules.edits.size)
        assertEquals("written once", 1, sink.committedUpdates.size)
    }

    /** The first run was stored, its answer lost, and the rulebook gives none on the second: the task may name the files this save sent. */
    @Test fun noRulebookAnswerAfterALostReplyMayBeSaved() = runTest {
        val rules = rules("""{"status":"In Progress"}""")
        val sink = server().apply { lostReplies.addLast(null) }
        val result = editor(rules, sink).act(session(), opened(), "start", isAssignee = false)
        assertEquals(TaskSave.RulesUnavailableMaybeSaved, result)
        assertTrue(result.maybeSaved)
        assertEquals("stored by the first run", 1, sink.committedUpdates.size)
        assertFalse("nothing was sent: not saved", TaskSave.RulesUnavailable.maybeSaved)
    }

    /** The page was left, and closed, while a slow server had the save (iOS: the save is a `Task` of its own): it is stored, and told. */
    @Test fun aSaveCarriesOnWhenItsPageIsGone() = runTest {
        val rules = rules("""{"completionNotes":"Done",$bothTicked,$completion}""")
        val sink = server().apply { holdTransactions = true }
        val editor = editor(rules, sink)
        val page = launch { editor.complete(session(), opened(), listOf("i1", "i2"), " Done ", isAssignee = false) }
        runCurrent()
        page.cancel()
        runCurrent()
        assertTrue(sink.committedUpdates.isEmpty() && told.isEmpty())
        sink.heldTransaction!!()
        runCurrent()
        assertEquals("Completed", sink.committedUpdates.single().second["status"])
        assertEquals(listOf("completed"), told.map { it.first })
    }

    /** The save outlives its page, and the person: nothing goes out under somebody else's sign-in, or none. */
    @Test fun aSaveNeverGoesOutForSomebodyElse() = runTest {
        for (now in listOf("u2", null)) {
            val sink = server()
            assertEquals(TaskSave.NotAllowed, editor(rules("""{"status":"In Progress"}"""), sink, signedIn = { now }).act(session(), opened(), "start", isAssignee = false))
            assertEquals(TaskSave.NotAllowed, editor(engine(), sink, signedIn = { now }).create(session(), newTask))
            assertTrue("$now", sink.committedUpdates.isEmpty() && sink.written.isEmpty())
            assertTrue(told.isEmpty())
        }
    }

    /** Stored by the first run, its answer lost, and signed out before the second: the task may name the files, so they stay. */
    @Test fun aSaveSentBeforeTheSignOutMayBeStored() = runTest {
        var person: String? = "u1"
        val sink = server()
        sink.lostReplies.addLast(null)
        sink.beforeTransaction = { run -> if (run == 2) person = null }
        val result = editor(rules("""{"status":"In Progress"}"""), sink, signedIn = { person }).act(session(), opened(), "start", isAssignee = false)
        assertEquals(TaskSave.Failed(taskCopy("errors", "noAccess"), maybeSaved = true), result)
        assertEquals("sent once, by the first run", 1, sink.committedUpdates.size)
    }

    /** Run again because another device changed the task in between: the rulebook is asked again with what is stored now. */
    @Test fun aSaveRunAgainAfterAnotherChangeAsksAgain() = runTest {
        val set = write("""{"title":"Fix gate now"}""")
        val rules = EditRules(engine(), json("""{"title":"Fix gate now"}"""), null, listOf(set, set, set))
        val sink = server()
        sink.lostReplies.addLast(null)
        sink.beforeTransaction = { run -> if (run == 2) sink.docs[path] = JsonObject(stored + ("details" to JsonPrimitive("Changed meanwhile"))) }
        assertEquals(TaskSave.Saved, editor(rules, sink).update(session(), opened(), storedDraft))
        assertEquals(listOf(null, "Changed meanwhile"), rules.edits.map { it.getValue("stored").jsonObject.text("details")?.ifEmpty { null } })
        assertEquals("the opened task stays the screen's", rules.edits[0]["opened"], rules.edits[1]["opened"])
    }

    @Test fun withNoRulebookAnswerNothingIsWritten() = runTest {
        for (rules in listOf(rules(null), rules("""{"title":"Fix gate now"}""", set = null))) {
            val sink = server()
            assertEquals(TaskSave.RulesUnavailable, editor(rules, sink).update(session(), opened(), storedDraft))
            assertEquals("asked", 1, rules.edits.size)
            assertTrue(sink.committedUpdates.isEmpty())
        }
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
        val sink = server(null)
        val rules = rules("{}")
        assertEquals(TaskSave.Failed(constantText("EDIT_OF_MISSING_DOCUMENT_MESSAGE")), editor(rules, sink).update(session(), opened(), storedDraft))
        assertTrue("never made again", rules.edits.isEmpty() && sink.committedUpdates.isEmpty())
    }

    @Test fun aSaveTheServerDoesNotTakeSaysWhy() = runTest {
        for ((code, words) in listOf("permission-denied" to "noAccess", "unavailable" to "saveFailed")) {
            val sink = server().apply { transactionErrors.add(Refusal(code)) }
            assertEquals(TaskSave.Failed(taskCopy("errors", words), maybeSaved = code == "unavailable"), editor(rules("""{"status":"In Progress"}"""), sink).act(session(), opened(), "start", isAssignee = false))
            assertTrue(sink.committedUpdates.isEmpty())
        }
    }

    /** The commit went off and its answer never came: it may be stored, so the page must leave the files it sent where they are. */
    @Test fun aSaveNobodyCanSayWasStoredSaysSo() = runTest {
        val sink = server().apply { lostReplies.addLast(Refusal("unavailable")) }
        val result = editor(rules("""{"status":"In Progress"}"""), sink).act(session(), opened(), "start", isAssignee = false)
        assertEquals(TaskSave.Failed(taskCopy("errors", "saveFailed"), maybeSaved = true), result)
        val refused = server().apply { transactionErrors.add(Refusal("aborted")) }
        assertEquals(TaskSave.Failed(taskCopy("errors", "saveFailed")), editor(rules("""{"status":"In Progress"}"""), refused).act(session(), opened(), "start", isAssignee = false))
    }

    private val completedDoc: JsonObject get() = refs["completedDoc"]!!.jsonObject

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

    private fun links(vararg names: String) = JsonArray(names.map { JsonPrimitive("https://files.test/$it") })

    @Test fun anEditSendsThePhotosLeftWithTheNewOnes() = runTest {
        val doc = refs["storedWithPhotos"]!!.jsonObject
        val rules = rules("""{"attachedImageURLs":["https://files.test/b.jpg","https://files.test/mia.jpg","https://files.test/c.jpg"]}""")
        // Mia's went on while the form was open.
        val sink = server(JsonObject(doc + ("attachedImageURLs" to links("a.jpg", "b.jpg", "mia.jpg"))))
        val files = TaskAttachments(imageUrls = listOf("https://files.test/b.jpg"), newImages = listOf("https://files.test/c.jpg"))
        val result = editor(rules, sink).update(session(), opened(doc), storedDraft.copy(title = "Fix gate", status = "To Do", attachments = files))
        assertEquals(rules.canned.missed.toString(), TaskSave.Saved, result)
        val (asked, open, changed) = rules.edit
        assertEquals(links("a.jpg", "b.jpg", "mia.jpg"), asked["attachedImageURLs"])
        assertEquals("both photos the form opened with", links("a.jpg", "b.jpg"), open["attachedImageURLs"])
        assertEquals(links("b.jpg", "c.jpg"), changed["attachedImageURLs"])
        assertEquals("the rulebook keeps a colleague's", listOf("b", "mia", "c").map { "https://files.test/$it.jpg" }, sink.committedUpdates.single().second["attachedImageURLs"])
    }

    @Test fun proofOfWorkIsSavedWithTheProgressAndKeepsTheStatus() = runTest {
        val rules = rules("""{"completionNotes":"Half way","completionImages":["https://files.test/proof.jpg"],"completionFiles":["https://files.test/cert.pdf"],$bothTicked}""")
        val sink = server()
        val proof = TaskProof(listOf("https://files.test/proof.jpg"), listOf("https://files.test/cert.pdf"))
        val result = editor(rules, sink).saveProgress(session(), opened(), listOf("i1", "i2"), " Half way ", isAssignee = false, proof = proof)
        assertEquals(rules.canned.missed.toString(), TaskSave.Saved, result)
        val changed = rules.edit.third
        assertEquals("never the status", setOf("completionNotes", "completionImages", "completionFiles", "completedItemIds"), changed.keys)
        assertEquals(links("proof.jpg") to links("cert.pdf"), changed["completionImages"] to changed["completionFiles"])
        assertTrue("only a completed task is told", told.isEmpty())
    }

    @Test fun theFormIsCheckedBeforeItsFilesGoUp() = runTest {
        assertEquals(null, editor(engine()).formRefusal(session(), newTask, creating = true))
        assertTrue(editor(engine()).formRefusal(session(), TaskDraft(locationId = "J1"), creating = true) is TaskSave.Invalid)
        assertEquals(TaskSave.OnlineOnly(constantText("OFFLINE_ONLINE_ONLY_MESSAGE")), editor(engine(), online = false).formRefusal(session(), newTask, creating = true))
    }

    @Test fun anEditOfACompletedTaskKeepsItsCompletion() = runTest {
        val rules = rules("""{"title":"Fix gate (done)"}""")
        val sink = server(completedDoc)
        val draft = storedDraft.copy(title = "Fix gate (done)", status = "Completed")
        val result = editor(rules, sink).update(session(), opened(completedDoc), draft)
        assertEquals(rules.canned.missed.toString(), TaskSave.Saved, result)
        assertEquals(setOf("title"), rules.edit.third.keys)
        assertEquals(mapOf("title" to "Fix gate (done)") + metadata, sink.committedUpdates.single().second)
        assertTrue("its completion was told when it was completed", told.isEmpty())
    }

    /** The boxes on Edit: the ticks sent are the form's, of the lines still there (`taskChecklistAfterEdit`). */
    @Test fun anEditThatTicksALineSavesItsTick() = runTest {
        val rules = rules("""{"completedItemIds":["i1","i2"]}""")
        val sink = server()
        val draft = storedDraft.copy(title = "Fix gate", status = "To Do", ticks = listOf("i1", "i2"))
        val result = editor(rules, sink).update(session(), opened(), draft)
        assertEquals(rules.canned.missed.toString(), TaskSave.Saved, result)
        assertEquals(mapOf<String, JsonElement>("completedItemIds" to JsonArray(listOf("i1", "i2").map(::JsonPrimitive))), rules.edit.third)
    }

    @Test fun anEditThatMovesTheDueDayWritesTheNewDayStart() = runTest {
        val dueMs = refs["newDueMs"]!!.jsonPrimitive.longOrNull!!
        val rules = rules("""{"dueDate":{"seconds":${dueMs / 1000},"nanoseconds":0}}""")
        val sink = server()
        val draft = storedDraft.copy(title = "Fix gate", status = "To Do", dueDayKey = "2026-12-20")
        val result = editor(rules, sink).update(session(), opened(), draft)
        assertEquals(rules.canned.missed.toString(), TaskSave.Saved, result)
        assertEquals(mapOf<String, JsonElement>("dueDate" to instantOf(dueMs / 1000)), rules.edit.third)
        assertEquals("20 Dec 2026 00:00 in London (GMT)", mapOf("dueDate" to Timestamp(1_797_724_800L, 0)) + metadata, sink.committedUpdates.single().second)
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

    /** A stored Timestamp at whole [seconds], as rulebook JSON. */
    private fun instantOf(seconds: Long): JsonElement = JsonObject(mapOf("seconds" to JsonPrimitive(seconds), "nanoseconds" to JsonPrimitive(0)))
}
