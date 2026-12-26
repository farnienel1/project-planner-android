package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.DeadlineFormKept
import us.projectplanner.android.rulebook.DeadlinePersonRow
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.text

/**
 * Every deadline change ([DeadlineEditor]) over stored lists. `deadlines-canned.json` holds what the packed script answered
 * in node for each call, with the call's exact arguments: anything else asked fails the test. The real engine is checked
 * on the emulator (`DeadlineWriteRulesTest`, `DeadlineRulesEmulatorTest`).
 */
class DeadlineEditorTest {
    private val canned = Json.parseToJsonElement(javaClass.getResource("/deadlines-canned.json")!!.readText()).jsonObject
    private val recorded: Map<Pair<String, JsonArray>, JsonElement> = canned.getValue("calls").jsonArray.map { it.jsonObject }
        .associate { (it.getValue("function").jsonPrimitive.content to it.getValue("args").jsonArray) to it.getValue("answer") }
    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + recorded.keys.map { it.first }.distinct().associateWith { name ->
        { args: JsonArray -> recorded[name to args] ?: error("$name was not recorded for $args") }
    } + ("canManageDeadlines" to { args: JsonArray ->
        // The signed-in person's own document, with their id. The answer is the contract's for that level.
        assertEquals(JsonPrimitive("u-mia"), args.single().jsonObject["id"])
        JsonPrimitive(args.single().jsonObject["role"] != JsonPrimitive("operative"))
    }) + ("deadlineFormKept" to { args: JsonArray ->
        // A stand-in (the real one: `KeepingWorkRulesTest`): who and which audit is on the stored deadline and not on this form.
        val input = args.single().jsonObject
        val item = input.getValue("item").jsonObject
        fun texts(name: String) = (item[name] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
        fun has(list: String, id: String) = input.getValue(list).jsonArray.any { it.jsonObject.getValue("id").jsonPrimitive.content.equals(id, ignoreCase = true) }
        val audit = (item["siteAuditId"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeUnless { has("audits", it) }
        JsonObject(mapOf(
            "people" to JsonArray(texts("assigneeUserIds").zip(texts("assignees")).filterNot { (id, _) -> has("people", id) }.map { (id, name) ->
                JsonObject(mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive(name), "subtitle" to JsonPrimitive("Already on this deadline"), "isLive" to JsonPrimitive(false)))
            }),
            "audit" to (audit?.let { JsonObject(mapOf("id" to JsonPrimitive(it), "title" to (item["siteAuditTitle"] ?: JsonPrimitive("")))) } ?: JsonNull),
        ))
    })
    private fun said(name: String) = canned.getValue("said").jsonObject.getValue(name).jsonPrimitive.content
    private fun list(name: String) = canned.getValue("stored").jsonObject.getValue(name).jsonArray

    private val path = "organizations/org1/settings/deadlines_projects_JOB-1"
    private val peoplePath = "organizations/org1/settings/deadlineAssignments"
    private val job = DeadlineJob("job-1", smallWorks = false, name = "Station Rd · C123")

    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private var made = 0
    private val told = mutableListOf<Pair<String?, List<String>>>()
    /** The due day of each deadline its reminder lines were to follow, and the one it had. */
    private val reminded = mutableListOf<Pair<String?, String?>>()
    private fun engine(changes: Map<String, (JsonArray) -> JsonElement> = emptyMap(), without: Set<String> = emptySet()) = CannedEngine(answers + changes - without)
    private fun TestScope.editor(engine: CannedEngine = engine(), over: WriteSink = sink, signedIn: String? = "u-mia") = DeadlineEditor(
        engine, FirestoreWriter(engine, over, PendingWrites()), online, scope = backgroundScope, signedIn = { signedIn },
        notices = { _, _, deadline, before ->
            assertTrue("told only after the server has the save", sink.committedMerges.isNotEmpty())
            told += deadline.text("id") to before
        },
        newId = { "N-${++made}" }, nowMs = { canned.getValue("nowMs").jsonPrimitive.long },
        reminders = { _, on, deadline, before ->
            assertTrue("after the server has the save", sink.committedMerges.isNotEmpty() && on == job)
            reminded += deadline.text("dueDayKey") to before?.text("dueDayKey")
        },
    )
    private fun session(level: String = "manager") = Session(
        uid = "u-mia", email = null, organizationId = "org1", organizationName = "Test", timeZone = "Europe/London", permissionLevel = level,
        user = JsonObject(emptyMap()), userDocument = JsonObject(canned.getValue("me").jsonObject + ("role" to JsonPrimitive(level))),
    )

    /** The job's list as stored now; the people on its deadlines too, unless this is their first. */
    private fun store(name: String, people: List<String>? = listOf("u-olly")) {
        sink.docs[path] = JsonObject(mapOf("items" to list(name), "projectId" to JsonPrimitive("JOB-1"), "older" to JsonPrimitive("kept")))
        if (people != null) sink.docs[peoplePath] = JsonObject(mapOf("projects" to JsonObject(mapOf("JOB-1" to JsonArray(people.map(::JsonPrimitive)), "JOB-2" to JsonArray(listOf(JsonPrimitive("u-x")))))))
    }

    /** The deadline as this phone opened it: the row stored then, read by the rulebook. */
    private fun opened(listName: String = "two", at: Int = 0): DeadlineCopy {
        val raw = list(listName)[at]
        return DeadlineCopy(recorded.entries.first { (call, _) -> call.first == "parseDeadlineItem" && call.second[0] == raw }.value.jsonObject, raw)
    }

    @Suppress("UNCHECKED_CAST")
    private fun writtenItems(): List<Map<String, Any?>> = sink.committedMerges.last().second.getValue("items") as List<Map<String, Any?>>
    private fun nothingWritten() = sink.committedMerges.isEmpty() && sink.committedUpdates.isEmpty() && sink.committed.all { it.isEmpty() } && sink.written.isEmpty()
    private fun ms(iso: String) = "TIMESTAMP(${java.time.Instant.parse(iso).toEpochMilli()})"

    private val draft = DeadlineDraft(
        title = "Second fix", detail = "Sockets", floors = listOf("1st Floor", "Plant deck"), trade = "Electrician", dueDayKey = "2027-01-22", startDayKey = "2027-01-11",
        critical = true, reminder = true, people = listOf(DeadlinePerson("u-olly", "Olly Operative")),
    )
    private val edit = DeadlineDraft(
        title = "First fix", floors = listOf("Ground Floor"), trade = "General", dueDayKey = "2027-01-08", startDayKey = "2026-12-01", critical = true, reminder = true,
        people = listOf(DeadlinePerson("u-olly", "Olly Operative"), DeadlinePerson("u-max", "Max Manager")), siteAudit = DeadlineAudit("A-1", "Snagging"),
    )

    // MARK: - Each write

    /** A new deadline goes after the stored ones, which are written back as they were, and everybody on it is told. */
    @Test fun aNewDeadlineIsAddedToTheList() = runTest {
        store("two")
        assertEquals(DeadlineSave.Saved("NEW-1"), editor().create(session(), job, "NEW-1", draft))
        val (written, fields) = sink.committedMerges.single()
        assertEquals(path, written)
        assertEquals(setOf("items", "projectId", "updatedAt", "updatedBy", "updatedFrom"), fields.keys)
        assertEquals(listOf("JOB-1", "SERVER_TIME", "u-mia", "android"), listOf("projectId", "updatedAt", "updatedBy", "updatedFrom").map { fields[it] })
        val items = writtenItems()
        assertEquals(listOf("D-1", "D-2", "NEW-1"), items.map { it["id"] })
        // Kept rows go back as stored, their instants as Timestamps and what they lack still missing.
        assertEquals(ms("2027-01-08T00:00:00Z"), items[0]["due"])
        assertEquals(false, "due" in items[1])
        assertEquals(ms("2027-01-22T00:00:00Z"), items[2]["due"])
        assertEquals(ms("2027-01-11T00:00:00Z"), items[2]["start"])
        assertEquals(listOf("1st Floor", "Plant deck"), items[2]["locations"])
        assertNull(items[2]["completedAt"])
        val history = items[2]["history"] as List<*>
        assertEquals(setOf("created", "assigned"), history.map { (it as Map<*, *>)["type"] }.toSet())
        assertTrue(history.all { (it as Map<*, *>)["at"] == ms("2026-12-24T09:00:00Z") })
        // Olly was on the job's deadlines already: that document is left alone.
        assertTrue(sink.committedUpdates.isEmpty() && sink.committed.all { it.isEmpty() })
        assertEquals(listOf("NEW-1" to emptyList<String>()), told)
        assertEquals("a new one had no day before", listOf<Pair<String?, String?>>("2027-01-22" to null), reminded)
    }

    /** The first deadline of a job, in a company with none: both documents are made. */
    @Test fun aCompanysFirstDeadlineMakesTheDocuments() = runTest {
        assertEquals(DeadlineSave.Saved("NEW-1"), editor().create(session(), job, "NEW-1", draft))
        assertEquals(listOf("NEW-1"), writtenItems().map { it["id"] })
        val (people, fields) = sink.committed.single().single()
        assertEquals(peoplePath, people)
        assertEquals(mapOf("JOB-1" to listOf("u-olly")), fields!!["projects"])
        assertEquals("u-mia" to "android", fields["updatedBy"] to fields["updatedFrom"])
    }

    @Test fun anEditSavesTheFormAndTellsWhoWasAdded() = runTest {
        store("two")
        assertEquals(DeadlineSave.Saved("D-1"), editor().edit(session(), job, opened(), edit))
        val first = writtenItems()[0]
        assertEquals(listOf("u-olly", "u-max"), first["assigneeUserIds"])
        assertEquals(true, first["isCritical"])
        assertEquals("the linked audit stays", "A-1" to "Snagging", first["siteAuditId"] to first["siteAuditTitle"])
        assertEquals(3, (first["history"] as List<*>).size)
        // This job's people only, as one field of the shared document.
        val (people, fields) = sink.committedUpdates.single()
        assertEquals(peoplePath, people)
        assertEquals(setOf("projects.JOB-1", "updatedAt", "updatedBy", "updatedFrom"), fields.keys)
        assertEquals(listOf("u-max", "u-olly"), (fields["projects.JOB-1"] as List<*>).map { it.toString() }.sorted())
        assertEquals(listOf("D-1" to listOf("u-olly")), told)
    }

    /** The file is up already: its name and link are saved with a history line, and the same file is not attached twice. */
    @Test fun anAttachedFileIsSavedWithItsHistoryLine() = runTest {
        store("two")
        val file = DeadlineFile("Riser plan.pdf", "https://files.test/plan.pdf?token=t")
        assertEquals(DeadlineSave.Saved("D-1"), editor().edit(session(), job, opened(), edit.copy(file = file)))
        val first = writtenItems()[0]
        assertEquals("Riser plan.pdf" to "https://files.test/plan.pdf?token=t", first["fileName"] to first["fileURL"])
        val lines = (first["history"] as List<*>).map { it as Map<*, *> }
        assertEquals(listOf("fileAttached", "assigned", "progress", "created"), lines.map { it["type"] })
        assertEquals(listOf("N-4", "Riser plan.pdf", "Mia Manager"), listOf("id", "name", "author").map { lines[0][it] })
        // Without the rulebook's answer for the file nothing at all is saved.
        made = 0
        store("two")
        val before = sink.committedMerges.size
        assertEquals(DeadlineSave.RulesUnavailable, editor(engine(without = setOf("deadlineFileAttached"))).edit(session(), job, opened(), edit.copy(file = file)))
        assertEquals(before, sink.committedMerges.size)
    }

    @Test fun aSiteAuditIsPutOnANewDeadline() = runTest {
        store("two")
        assertEquals(DeadlineSave.Saved("NEW-1"), editor().create(session(), job, "NEW-1", draft.copy(siteAudit = DeadlineAudit("A-7", "Riser cupboard"))))
        assertEquals("A-7" to "Riser cupboard", writtenItems()[2].let { it["siteAuditId"] to it["siteAuditTitle"] })
    }

    @Test fun aNewDayIsSavedWithItsReason() = runTest {
        store("two")
        assertEquals(DeadlineSave.Saved("D-1"), editor().reschedule(session(), job, opened(), "2027-01-15", "Weather", "Road closed"))
        val first = writtenItems()[0]
        assertEquals(ms("2027-01-15T00:00:00Z"), first["due"])
        assertEquals(ms("2027-01-08T00:00:00Z"), first["originalDue"])
        val line = (first["history"] as List<*>)[0] as Map<*, *>
        assertEquals(listOf("rescheduled", "Weather — Road closed", ms("2027-01-08T00:00:00Z"), ms("2027-01-15T00:00:00Z"), "Mia Manager"), listOf("type", "reason", "from", "to", "author").map { line[it] })
        assertTrue("only the form tells anybody", told.isEmpty())
        // 1.188.0, point 67: its reminder lines follow it to the new day.
        assertEquals(listOf<Pair<String?, String?>>("2027-01-15" to "2027-01-08"), reminded)
    }

    @Test fun progressCompleteAndReopenAreSaved() = runTest {
        store("two")
        assertEquals(DeadlineSave.Saved("D-1"), editor().progress(session(), job, opened(), 75))
        assertEquals("0.75", writtenItems()[0]["progress"].toString())
        made = 0
        store("two")
        assertEquals(DeadlineSave.Saved("D-1"), editor().complete(session(), job, opened()))
        assertEquals("complete" to ms("2026-12-24T09:00:00Z"), writtenItems()[0].let { it["status"] to it["completedAt"] })
        made = 0
        store("completed")
        assertEquals(DeadlineSave.Saved("D-1"), editor().reopen(session(), job, opened("completed")))
        assertEquals(listOf("inProgress", null, "0.5"), writtenItems()[0].let { listOf(it["status"], it["completedAt"], it["progress"].toString()) })
        assertTrue(told.isEmpty())
        assertEquals("a finished one has no reminder any more, and a reopened one has it again", 3, reminded.size)
    }

    /** A deadline with no due date keeps having none: no day is ever filled in for it. */
    @Test fun aMissingDueDateStaysMissing() = runTest {
        store("two")
        assertEquals(JsonNull, opened(at = 1).item["dueMs"])
        assertEquals(DeadlineSave.Saved("D-2"), editor().progress(session(), job, opened(at = 1), 25))
        val undated = writtenItems()[1]
        assertEquals("D-2", undated["id"])
        assertTrue("due" in undated && undated["due"] == null)
        made = 0
        // Nor does the form choose one: the rest is saved and it stays without a day (1.187.0; only a new one needs a day).
        store("two")
        val unchosen = DeadlineDraft(title = "Undated, level 2", floors = listOf("Ground Floor"), trade = "General", reminder = true)
        assertEquals(DeadlineSave.Saved("D-2"), editor().edit(session(), job, opened(at = 1), unchosen))
        val renamed = writtenItems()[1]
        assertEquals(listOf("D-2", "Undated, level 2", null), listOf("id", "title", "due").map { renamed[it] })
        made = 0
        // Reschedule sets the first one: what it had before stays empty, on the deadline and in its history.
        store("two")
        assertEquals(DeadlineSave.Saved("D-2"), editor().reschedule(session(), job, opened(at = 1), "2027-01-15", "Weather", ""))
        val dated = writtenItems()[1]
        assertEquals(ms("2027-01-15T00:00:00Z") to null, dated["due"] to dated["originalDue"])
        val line = (dated["history"] as List<*>)[0] as Map<*, *>
        assertEquals(listOf("rescheduled", null, ms("2027-01-15T00:00:00Z")), listOf("type", "from", "to").map { line[it] })
        assertTrue("from" in line)
    }

    // MARK: - Two people at once

    /** Somebody else changed that deadline after this phone read it: theirs stays, and the page says so. */
    @Test fun aDeadlineSomebodyElseChangedIsNotWrittenOver() = runTest {
        store("theirs")
        // With theirs as stored now, for the form to keep what was typed over.
        val refused = DeadlineSave.Refused(said("progress/theirs"), newer = opened("theirs"))
        assertEquals("Not saved — changed or deleted on another device: First fix. Check it and try again.", refused.message)
        val changes: List<suspend (DeadlineEditor) -> DeadlineSave> = listOf(
            { it.progress(session(), job, opened(), 75) },
            { it.complete(session(), job, opened()) },
            { it.reschedule(session(), job, opened(), "2027-01-15", "Weather", "Road closed") },
            { it.edit(session(), job, opened(), edit) },
        )
        for (change in changes) {
            made = 0
            assertEquals(refused, change(editor()))
        }
        assertTrue(nothingWritten())
        assertTrue(told.isEmpty())
    }

    /** One deleted meanwhile never comes back. */
    @Test fun aDeletedDeadlineNeverComesBack() = runTest {
        store("deleted")
        assertEquals(DeadlineSave.Refused(said("reschedule/deleted"), deleted = true), editor().reschedule(session(), job, opened(), "2027-01-15", "Weather", "Road closed"))
        made = 0
        assertEquals(DeadlineSave.Refused(said("edit/deleted"), deleted = true), editor().edit(session(), job, opened(), edit))
        assertTrue(nothingWritten())
    }

    /** Somebody else's new deadline, saved after this phone read the list, is kept beside this change. */
    @Test fun somebodyElsesNewDeadlineIsKept() = runTest {
        store("two")
        sink.beforeTransaction = { store("added") }
        assertEquals(DeadlineSave.Saved("D-1"), editor().progress(session(), job, opened(), 75))
        assertEquals(listOf("D-1", "D-2", "D-3"), writtenItems().map { it["id"] })
        assertEquals(ms("2027-02-01T00:00:00Z"), writtenItems()[2]["due"])
    }

    /** Two quick presses: the second waits for the first, then is made on what the first saved. Both are kept. */
    @Test fun aSecondQuickPressIsMadeOnTheFirst() = runTest {
        store("two")
        sink.holdTransactions = true
        val engine = engine()
        val editor = editor(engine)
        val first = async { editor.progress(session(), job, opened(), 75) }
        runCurrent()
        val second = async { editor.complete(session(), job, opened()) }
        runCurrent()
        assertEquals("the second waits its turn", 0, engine.calls.count { it == "deadlineCompleted" })
        sink.holdTransactions = false
        sink.heldTransaction!!()
        // What Firestore holds after the first, before the second asks for it.
        sink.beforeTransaction = { store("afterProgress") }
        assertEquals(DeadlineSave.Saved("D-1"), first.await())
        assertEquals(DeadlineSave.Saved("D-1"), second.await())
        assertEquals("complete", writtenItems()[0]["status"])
        assertEquals("both are in the history", listOf("completed", "progress", "progress", "created"), (writtenItems()[0]["history"] as List<*>).map { (it as Map<*, *>)["type"] })
    }

    /**
     * Reschedule, then Edit opened before the page has caught up: the form still shows the old day, and only what was typed
     * in it goes over the new one. Before, saving the detail put the old day back without a word.
     */
    @Test fun aFormOpenedBeforeOurOwnLastChangeKeepsThatChange() = runTest {
        val typed = edit.copy(detail = "Risers", critical = false, people = edit.people.take(1))
        assertEquals("the day it was opened with", "2027-01-08", typed.dueDayKey)
        store("two")
        val editor = editor()
        assertEquals(DeadlineSave.Saved("D-1"), editor.reschedule(session(), job, opened(), "2027-01-15", "Weather", "Road closed"))
        store("afterReschedule")
        assertEquals(DeadlineSave.Saved("D-1"), editor.edit(session(), job, opened(), typed))
        val first = writtenItems()[0]
        assertEquals("Risers" to ms("2027-01-15T00:00:00Z"), first["detail"] to first["due"])
        assertEquals("moved once, and no second line", listOf("rescheduled", "progress", "created"), (first["history"] as List<*>).map { (it as Map<*, *>)["type"] })

        // Without the rulebook's answer the form is not saved over it.
        store("two"); made = 0
        val without = editor(engine(without = setOf("deadlineFormOverNewer")))
        assertEquals(DeadlineSave.Saved("D-1"), without.reschedule(session(), job, opened(), "2027-01-15", "Weather", "Road closed"))
        store("afterReschedule")
        val before = listWrites()
        assertEquals(DeadlineSave.RulesUnavailable, without.edit(session(), job, opened(), typed))
        assertEquals(before, listWrites())
    }

    /** The form's own values, as `deadlineFormValues` gives them, and back: who and which audit came from the stored copy go by the name stored there. */
    @Test fun aFormTakesTheValuesLaidOverTheNewerCopy() {
        val values = edit.copy(floors = listOf(" 1st Floor", "Lift 2 ", ""), startDayKey = null, dueDayKey = null, siteAudit = null).values()
        assertEquals(JsonArray(listOf(JsonPrimitive("1st Floor"), JsonPrimitive("Lift 2"))), values["locations"])
        assertEquals(listOf(JsonNull, JsonPrimitive(""), JsonPrimitive("")), listOf("start", "due", "auditId").map { values[it] })
        val stored = DeadlineFormKept(listOf(DeadlinePersonRow("u-new", "New Person", "Already on this deadline", isLive = false)), "A-2", "Handover")
        val laid = edit.with(JsonObject(values + mapOf("people" to JsonArray(listOf(JsonPrimitive("u-max"), JsonPrimitive("u-new"))), "auditId" to JsonPrimitive("A-2"))), stored)
        assertEquals(listOf(DeadlinePerson("u-max", "Max Manager"), DeadlinePerson("u-new", "New Person")), laid.people)
        assertEquals(DeadlineAudit("A-2", "Handover"), laid.siteAudit)
        assertEquals(listOf(null, null, listOf("1st Floor", "Lift 2"), true), listOf(laid.startDayKey, laid.dueDayKey, laid.floors, laid.critical))
        assertEquals("their audit was taken off", null, edit.with(values, stored).siteAudit)
    }

    // MARK: - Refusals

    /** The form's and the reschedule's own refusals, in the rulebook's words, before anything is read or written. */
    @Test fun theRulebooksRefusalsAreShown() = runTest {
        store("two")
        assertEquals(DeadlineSave.Refused("Give the deadline a title to continue."), editor().create(session(), job, "NEW-1", draft.copy(title = " ")))
        made = 0
        assertEquals(DeadlineSave.Refused("Pick a different date to continue"), editor().reschedule(session(), job, opened(), "2027-01-08", "Weather", ""))
        made = 0
        assertEquals(DeadlineSave.Refused("Choose a reason for the new date."), editor().reschedule(session(), job, opened(), "2027-01-15", null, ""))
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun offlineNothingIsSaved() = runTest {
        store("two")
        online.value = false
        val message = DeadlineSave.OnlineOnly("Connect to the internet to change this")
        val editor = editor()
        assertEquals(message, editor.blocked(session()))
        assertEquals(message, editor.create(session(), job, "NEW-1", draft))
        assertEquals(message, editor.complete(session(), job, opened()))
        assertEquals(0, sink.transactionRuns)
        online.value = true
        assertNull(editor.blocked(session()))
    }

    @Test fun anOperativeChangesNothing() = runTest {
        store("two")
        assertEquals(DeadlineSave.NotAllowed, editor().blocked(session("operative")))
        assertEquals(DeadlineSave.NotAllowed, editor().complete(session("operative"), job, opened()))
        assertEquals(0, sink.transactionRuns)
        assertNull(editor().blocked(session("admin")))
    }

    /** Whichever answer is missing, nothing is written and the page says the rules did not load. */
    @Test fun withoutTheRulebooksAnswerNothingIsSaved() = runTest {
        store("two")
        for (missing in listOf("canManageDeadlines", "offlineAvailability", "deadlinesDocumentId", "personSignatureName", "deadlineCompleted", "deadlineListSavePlan", "syncWriteAllowed", "writeMetadataFields")) {
            made = 0
            assertEquals(missing, DeadlineSave.RulesUnavailable, editor(engine(without = setOf(missing))).complete(session(), job, opened()))
        }
        // An answer that is not one: a changed list whose instants can't be found.
        made = 0
        val broken = engine(mapOf("deadlineListSavePlan" to { args ->
            val plan = answers.getValue("deadlineListSavePlan")(args).jsonObject
            JsonObject(plan + ("rows" to JsonArray(plan.getValue("rows").jsonArray.map { row -> JsonObject(row.jsonObject + ("timestampFields" to JsonArray(listOf(JsonPrimitive("history.9.at"))))) })))
        }))
        assertEquals(DeadlineSave.RulesUnavailable, editor(broken).complete(session(), job, opened()))
        assertTrue(nothingWritten())
    }

    @Test fun aServersRefusalIsNotASave() = runTest {
        store("two")
        sink.transactionErrors += Refusal("permission-denied")
        assertEquals(DeadlineSave.Failed("permission-denied"), editor().edit(session(), job, opened(), edit))
        assertTrue(nothingWritten())
        assertTrue("nobody is told of a save that never was", told.isEmpty())
    }

    // MARK: - An answer that never comes

    /** [sink] behind a poor connection. Each transaction takes the next of [then]; what it saves is then stored as [after]. */
    private inner class Lossy(private val after: String, vararg then: String) : WriteSink by sink {
        private val then = ArrayDeque(then.toList())
        private val gone = Refusal("unavailable")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) {
            val saves = { next: () -> Unit -> sink.runTransaction(body) { error -> check(error == null) { "$error" }; store(after); next() } }
            when (val now = then.removeFirstOrNull()) {
                "saved, runs again" -> saves { sink.runTransaction(body, onComplete) }
                "saved, runs again, no answer" -> saves { sink.runTransaction(body) { onComplete(gone) } }
                "saved, no answer" -> saves { onComplete(gone) }
                "not saved, no answer" -> { sink.transactionErrors += gone; sink.runTransaction(body, onComplete) }
                "never sent" -> onComplete(gone)
                null -> sink.runTransaction(body, onComplete)
                else -> error(now)
            }
        }
    }

    private fun listWrites() = sink.committedMerges.count { it.first == path }

    /** Firestore runs the transaction again after a commit whose answer was lost: that is our own change, saved, and its people are told. */
    @Test fun aChangeFoundStoredByASecondRunIsSaved() = runTest {
        for (then in listOf("saved, runs again", "saved, runs again, no answer")) {
            store("two"); made = 0; told.clear(); sink.committedMerges.clear()
            assertEquals(then, DeadlineSave.Saved("NEW-1"), editor(over = Lossy("afterCreate", then)).create(session(), job, "NEW-1", draft))
            assertEquals(then, listOf("NEW-1" to emptyList<String>()), told)
            assertEquals("$then: written once", 1, listWrites())

            store("two"); made = 0; told.clear(); sink.committedMerges.clear()
            assertEquals(then, DeadlineSave.Saved("D-1"), editor(over = Lossy("afterEdit", then)).edit(session(), job, opened(), edit))
            // Who is new is worked out from the deadline as it was opened, not from what the second run read.
            assertEquals(then, listOf("D-1" to listOf("u-olly")), told)
            assertEquals("$then: written once", 1, listWrites())
        }
    }

    /** No answer at all: said to be unconfirmed, never "not saved"; the same press again finds it stored, and the people are told once. */
    @Test fun theSamePressAgainAfterNoAnswerIsTheSameChange() = runTest {
        store("two")
        val editor = editor(over = Lossy("afterCreate", "saved, no answer", "never sent"))
        assertEquals(DeadlineSave.Unconfirmed(), editor.create(session(), job, "NEW-1", draft))
        assertEquals("still not known", DeadlineSave.Unconfirmed(), editor.create(session(), job, "NEW-1", draft))
        assertTrue("nobody is told until it is known to be saved", told.isEmpty())
        assertEquals(DeadlineSave.Saved("NEW-1"), editor.create(session(), job, "NEW-1", draft))
        assertEquals(listOf("NEW-1" to emptyList<String>()), told)
        assertEquals("one deadline, written once", 1, listWrites())

        // It had not arrived: the same press sends the very same change, so it is saved once whichever of the two arrives.
        store("two"); made = 0; told.clear(); sink.committedMerges.clear()
        val again = editor(over = Lossy("afterEdit", "not saved, no answer", "saved, runs again"))
        assertEquals(DeadlineSave.Unconfirmed(), again.edit(session(), job, opened(), edit))
        assertEquals(0, listWrites())
        assertEquals(DeadlineSave.Saved("D-1"), again.edit(session(), job, opened(), edit))
        assertEquals(listOf("D-1" to listOf("u-olly")), told)
        assertEquals(1 to 3, listWrites() to made)
    }

    /** The form is changed before it is saved again: made on the deadline the first press had saved, never a second one or a clash. */
    @Test fun anotherChangeAfterNoAnswerIsMadeOnWhatWasSaved() = runTest {
        store("two")
        val editor = editor(over = Lossy("afterCreate", "saved, no answer"))
        assertEquals(DeadlineSave.Unconfirmed(), editor.create(session(), job, "NEW-1", draft))
        assertEquals(DeadlineSave.Saved("NEW-1"), editor.create(session(), job, "NEW-1", draft.copy(title = "Second fix, level 1")))
        assertEquals(listOf("D-1", "D-2", "NEW-1"), writtenItems().map { it["id"] })
        assertEquals("Second fix, level 1", writtenItems()[2]["title"])
        assertEquals("the first press's notice, then the second's, which is for nobody new", listOf("NEW-1" to emptyList(), "NEW-1" to listOf("u-olly")), told)

        // The first never arrived: the next change is made on the deadline as it was.
        store("two"); made = 0; told.clear(); sink.committedMerges.clear()
        val other = editor(over = Lossy("two", "not saved, no answer"))
        assertEquals(DeadlineSave.Unconfirmed(), other.edit(session(), job, opened(), edit))
        assertEquals(DeadlineSave.Saved("D-1"), other.complete(session(), job, opened()))
        assertEquals("complete" to "First fix", writtenItems()[0].let { it["status"] to it["title"] })
        assertTrue(told.isEmpty())
    }

    /** Ours was saved, its answer lost, and somebody else changed the deadline before the second run: ours is in its history, so it is saved and its people are told. */
    @Test fun ourSavedChangeIsKnownUnderSomebodyElsesChange() = runTest {
        for (then in listOf("saved, runs again", "saved, runs again, no answer")) {
            store("two"); made = 0; told.clear(); sink.committedMerges.clear()
            val editor = editor(over = Lossy("afterEditTheirs", then))
            assertEquals(then, DeadlineSave.Saved("D-1"), editor.edit(session(), job, opened(), edit))
            assertEquals(then, listOf("D-1" to listOf("u-olly")), told)
            assertEquals("$then: theirs is left as it is", 1, listWrites())
        }
        assertTrue("their save sees to the reminders", reminded.isEmpty())
        // The same found by the next press.
        store("two"); made = 0; told.clear(); sink.committedMerges.clear()
        val editor = editor(over = Lossy("afterEditTheirs", "saved, no answer"))
        assertEquals(DeadlineSave.Unconfirmed(), editor.edit(session(), job, opened(), edit))
        assertEquals(DeadlineSave.Saved("D-1"), editor.edit(session(), job, opened(), edit))
        assertEquals(listOf("D-1" to listOf("u-olly")), told)
    }

    /** With nothing to tell it by (a new title leaves no history line) it is unconfirmed, never "not saved", with the newer copy to go on from. */
    @Test fun aClashAfterALostAnswerIsNotCalledNotSaved() = runTest {
        val title = edit.copy(title = "First fix, level 3", people = edit.people.take(1))
        val unsure = DeadlineSave.Unconfirmed(newer = opened("afterTitleTheirs"))
        store("two")
        assertEquals(unsure, editor(over = Lossy("afterTitleTheirs", "saved, runs again")).edit(session(), job, opened(), title))
        store("two"); made = 0
        val editor = editor(over = Lossy("afterTitleTheirs", "saved, no answer"))
        assertEquals(DeadlineSave.Unconfirmed(), editor.edit(session(), job, opened(), title))
        assertEquals(unsure, editor.edit(session(), job, opened(), title))
        assertTrue(told.isEmpty())
        assertEquals("theirs is left as it is", 2, listWrites())
    }

    /** The deadline is gone when it is looked at again after a lost answer: still unconfirmed, and known to be deleted, so the form can say so. */
    @Test fun aDeadlineDeletedAfterALostAnswerIsKnownToBeGone() = runTest {
        val gone = DeadlineSave.Unconfirmed(deleted = true)
        store("two")
        assertEquals(gone, editor(over = Lossy("deleted", "saved, runs again")).edit(session(), job, opened(), edit))
        store("two"); made = 0
        val editor = editor(over = Lossy("deleted", "saved, no answer"))
        assertEquals(DeadlineSave.Unconfirmed(), editor.edit(session(), job, opened(), edit))
        assertEquals(gone, editor.edit(session(), job, opened(), edit))
        assertTrue(told.isEmpty())
        assertEquals("it never comes back", 2, listWrites())
    }

    /** Nobody presses again: closing the form, or the connection coming back, finds the change saved and tells its people, once. */
    @Test fun aLostSaveIsLookedUpWhenNobodyPressesAgain() = runTest {
        val lookUps = listOf<suspend (DeadlineEditor) -> Unit>({ it.settleUnconfirmed() }, { online.value = false; runCurrent(); online.value = true })
        for (lookUp in lookUps) {
            store("two"); made = 0; told.clear(); sink.committedMerges.clear()
            val editor = editor(over = Lossy("afterCreate", "saved, no answer", "never sent"))
            assertEquals(DeadlineSave.Unconfirmed(), editor.create(session(), job, "NEW-1", draft))
            editor.settleUnconfirmed()
            runCurrent()
            assertTrue("still no connection: nobody is told, and it is kept", told.isEmpty())
            lookUp(editor)
            runCurrent()
            assertEquals(listOf("NEW-1" to emptyList<String>()), told)
            // A form still open saves the same again: that deadline, with nothing left to change.
            assertEquals(DeadlineSave.NothingToSave, editor.create(session(), job, "NEW-1", draft))
            editor.settleUnconfirmed()
            runCurrent()
            assertEquals("told once, written once", 1 to 1, told.size to listWrites())
        }
    }

    @Test fun aLostSaveThatNeverArrivedTellsNobody() = runTest {
        store("two")
        val editor = editor(over = Lossy("two", "not saved, no answer"))
        assertEquals(DeadlineSave.Unconfirmed(), editor.edit(session(), job, opened(), edit))
        editor.settleUnconfirmed()
        runCurrent()
        assertTrue(told.isEmpty())
        // Nor is anything looked up for an account that is no longer the one signed in.
        store("two"); made = 0
        val other = editor(over = Lossy("afterEdit", "saved, no answer"), signedIn = "u-else")
        assertEquals(DeadlineSave.Unconfirmed(), other.edit(session(), job, opened(), edit))
        val runs = sink.transactionRuns
        other.settleUnconfirmed()
        runCurrent()
        assertEquals(runs, sink.transactionRuns)
        assertTrue(told.isEmpty())
    }

    /** The page is left while it saves, and the answer is lost: it is looked up at once. */
    @Test fun leavingThePageLosesNoNotice() = runTest {
        store("two")
        val editor = editor(over = Lossy("afterCreate", "saved, no answer"))
        sink.holdTransactions = true
        val page = backgroundScope.launch { editor.create(session(), job, "NEW-1", draft) }
        runCurrent()
        page.cancel()
        runCurrent()
        sink.holdTransactions = false
        sink.heldTransaction!!()
        runCurrent()
        assertEquals(listOf("NEW-1" to emptyList<String>()), told)
        assertEquals(1, listWrites())
    }

    /** "Not saved" only when that is certain: turned down, or never sent. */
    @Test fun aChangeNeverSentIsNotSaved() = runTest {
        store("two")
        assertEquals(DeadlineSave.Failed("unavailable"), editor(over = Lossy("two", "never sent")).edit(session(), job, opened(), edit))
        assertTrue(nothingWritten() && told.isEmpty())
    }

    // MARK: - The notice

    @Test fun thePeopleAddedAreToldInTheRulebooksWords() = runTest {
        val written = mutableListOf<JsonObject>()
        val notifier = DeadlineNotifier(
            engine(), rosters = { canned.getValue("roster").jsonArray.map { it.jsonObject } },
            rows = { org, actor, inputs, trigger ->
                assertEquals(listOf("org1", "u-mia", SyncWriteTrigger.USER_ACTION), listOf(org, actor, trigger))
                written += inputs
                NoticeReport(written = inputs.size)
            },
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        val deadline = recorded.entries.first { (call, _) -> call.first == "deadlineAssignedNotices" }.key.second[0].jsonObject.getValue("deadline").jsonObject
        assertEquals(NoticeReport(written = 1), notifier.sendAssigned(session(), job, deadline, listOf("u-olly")))
        val row = written.single()
        assertEquals(
            listOf("deadline_assigned", "Deadline assigned", "Mia Manager assigned you a deadline on Station Rd · C123: First fix", "u-max", "u-mia", "D-1", "org1"),
            listOf("type", "title", "message", "userId", "actorUserId", "relatedId", "organizationId").map { row.text(it) },
        )
        // No roster, or no answer: nobody is told, and nothing is guessed.
        written.clear()
        val noRoster = DeadlineNotifier(engine(), { null }, { _, _, inputs, _ -> NoticeReport(written = inputs.size) }, CoroutineScope(backgroundScope.coroutineContext))
        assertEquals(NoticeReport(notWritten = 1), noRoster.sendAssigned(session(), job, deadline, emptyList()))
        val noAnswer = DeadlineNotifier(engine(without = setOf("deadlineAssignedNotices")), { emptyList() }, { _, _, inputs, _ -> NoticeReport(written = inputs.size) }, CoroutineScope(backgroundScope.coroutineContext))
        assertEquals(NoticeReport(rulesUnavailable = true), noAnswer.sendAssigned(session(), job, deadline, emptyList()))
        assertTrue(written.isEmpty())
    }

    // MARK: - What Save would say, before it is pressed

    /** A notice that could not be sent is logged, with no names, and changes nothing else. */
    @Test fun aNoticeThatIsNotSentIsLogged() = runTest {
        val deadline = recorded.entries.first { (call, _) -> call.first == "deadlineAssignedNotices" }.key.second[0].jsonObject.getValue("deadline").jsonObject
        val people = canned.getValue("roster").jsonArray.map { it.jsonObject }
        suspend fun logged(engine: CannedEngine = engine(), roster: List<JsonObject>? = people, rows: NoticeRowWriter): List<String> {
            val lines = mutableListOf<String>()
            DeadlineNotifier(engine, { roster }, rows, backgroundScope, log = { lines += it }).assigned(session(), job, deadline, listOf("u-olly"))
            runCurrent()
            return lines
        }
        assertEquals(emptyList<String>(), logged { _, _, inputs, _ -> NoticeReport(written = inputs.size) })
        assertEquals(listOf("deadline_assigned: 1 not written"), logged { _, _, inputs, _ -> NoticeReport(notWritten = inputs.size) })
        assertEquals(listOf("deadline_assigned: 1 not written"), logged(roster = null) { _, _, _, _ -> error("nobody to write to") })
        assertEquals(listOf("deadline_assigned: no rulebook answer; not sent"), logged(engine(without = setOf("deadlineAssignedNotices"))) { _, _, _, _ -> error("nothing to write") })
        assertEquals(listOf("deadline_assigned: not sent (IllegalStateException)"), logged { _, _, _, _ -> error("gone") })
    }

    @Test fun theFormIsHeldInTheRulebooksWordsAndNothingIsWritten() = runTest {
        store("two")
        val editor = editor()
        assertNull(editor.formRefusal(session(), job, null, "NEW-1", draft))
        assertEquals(DeadlineSave.Refused(said("held title")), editor.formRefusal(session(), job, null, "NEW-1", draft.copy(title = " ")))
        // A day not chosen is asked for, never filled in.
        assertEquals(DeadlineSave.Refused(said("held due")), editor.formRefusal(session(), job, null, "NEW-1", draft.copy(dueDayKey = null)))
        assertNull(editor.formRefusal(session(), job, opened(), "D-1", edit))
        assertEquals(DeadlineSave.RulesUnavailable, editor(engine(without = setOf("deadlineFormSave"))).formRefusal(session(), job, null, "NEW-1", draft))
        assertTrue(nothingWritten())
    }

    @Test fun theRescheduleIsHeldInTheRulebooksWordsAndNothingIsWritten() = runTest {
        store("two")
        val editor = editor()
        assertNull(editor.rescheduleRefusal(session(), opened(), "2027-01-15", "Weather", "Road closed"))
        assertEquals(DeadlineSave.Refused(said("held day")), editor.rescheduleRefusal(session(), opened(), "2027-01-08", "Weather", ""))
        assertEquals(DeadlineSave.Refused(said("held note")), editor.rescheduleRefusal(session(), opened(), "2027-01-15", "Other", ""))
        assertEquals(DeadlineSave.RulesUnavailable, editor(engine(without = setOf("deadlineRescheduled"))).rescheduleRefusal(session(), opened(), "2027-01-15", "Weather", ""))
        assertTrue(nothingWritten())
    }
}
