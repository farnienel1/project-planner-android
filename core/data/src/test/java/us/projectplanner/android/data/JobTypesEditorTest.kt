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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Adding and removing a job type ([JobTypesEditor], parity A45) against canned rulebook answers: the list as stored at the
 * moment of the save goes to `jobTypesChangeWriteFields`, and its answer alone is written. The real engine is
 * `ClientsJobTypesRulesTest`, web's security rules `ClientsJobTypesRulesEmulatorTest` (emulator).
 */
class JobTypesEditorTest {
    private val asked = mutableListOf<JsonArray>()
    private val askedToDelete = mutableListOf<JsonArray>()

    /** The server has answered, and the company has no jobs. */
    private val noJobs = Live.Rows(emptyList(), fromCache = false, failedSources = 0)
    private val path = "organizations/org1/settings/jobTypes"

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun obj(text: String): JsonObject = json(text).jsonObject

    /** The rulebook's answers, by its arguments, for the two changes these tests make. */
    private val changes: Map<JsonElement, JsonElement> = mapOf(
        json("""[["CAT A"],{"add":["Roofing"],"remove":[]}]""") to obj("""{"set":{"jobTypes":["CAT A","Roofing"]}}"""),
        json("""[["CAT A","Heritage"],{"add":["Roofing"],"remove":[]}]""") to obj("""{"set":{"jobTypes":["CAT A","Heritage","Roofing"]}}"""),
        json("""[[],{"add":["Roofing"],"remove":[]}]""") to obj("""{"set":{"jobTypes":["Roofing"]}}"""),
        json("""[["CAT A"],{"add":[],"remove":["CAT A"]}]""") to obj("""{"set":{"jobTypes":[]}}"""),
    )

    /** The contract's `jobTypeNameRefusal` answers (1.175.0) for the names these tests type. */
    private val refusals: Map<JsonElement, JsonElement> = mapOf(
        json("""["Roofing",["CAT A"]]""") to JsonNull,
        json("""["cat a",["CAT A"]]""") to JsonNull,
        json("""["CAT A",["CAT A","CAT B"]]""") to JsonPrimitive(EXISTS),
        json("""["  CAT B ",["CAT A","CAT B"]]""") to JsonPrimitive(EXISTS),
        json("""["   ",["CAT A"]]""") to JsonPrimitive(EMPTY),
    )

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive(OFFLINE) },
        "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION" to { _ -> JsonPrimitive(NO_PERMISSION) },
        "JOB_TYPES_DOCUMENT_ID" to { _ -> JsonPrimitive("jobTypes") },
        "parseJobTypesDocument" to { a -> JsonObject(mapOf("jobTypes" to ((a[0] as? JsonObject)?.get("jobTypes") ?: JsonArray(emptyList())))) },
        "jobTypesChangeWriteFields" to { a -> asked += a; changes[a] ?: JsonNull },
        "jobTypeNameRefusal" to { a -> refusals.getValue(a) },
        "jobTypesRecoveredFromJobs" to { a -> JsonArray((a[0] as JsonArray).mapNotNull { it.jsonObject.getValue("data").jsonObject["worksType"] }) },
        "jobTypeDeleteRefusal" to { a ->
            askedToDelete += a
            if (a[0] in (a[1] as JsonArray)) obj("""{"reason":"onAJob","title":"Not deleted","message":"On a job"}""") else JsonNull
        },
    )

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun editor(sink: FakeSink, rules: Map<String, (JsonArray) -> JsonElement> = this.rules, online: Boolean = true): JobTypesEditor {
        val engine = CannedEngine(rules)
        return JobTypesEditor(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), OfflineGate(engine), MutableStateFlow(online))
    }

    private fun stored(vararg names: String) = FakeSink().apply { docs[path] = JsonObject(mapOf("jobTypes" to JsonArray(names.map(::JsonPrimitive)))) }

    @Test fun aNameIsAddedToTheStoredListAlone() = runTest {
        val sink = stored("CAT A")
        assertEquals(JobTypeSave.Saved, editor(sink).add(session, "Roofing", listOf("CAT A")))
        val (at, fields) = sink.committedUpdates.single()
        assertEquals(path, at)
        assertEquals(setOf("jobTypes", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals(listOf("CAT A", "Roofing"), fields["jobTypes"])
    }

    @Test fun aNameIsRemoved() = runTest {
        val sink = stored("CAT A")
        assertEquals(JobTypeSave.Saved, editor(sink).remove(session, "CAT A", noJobs))
        assertEquals(emptyList<Any>(), sink.committedUpdates.single().second["jobTypes"])
    }

    /** A company whose list was never saved: the document is made, with the company it belongs to. */
    @Test fun theFirstNameMakesTheDocument() = runTest {
        val sink = FakeSink()
        assertEquals(JobTypeSave.Saved, editor(sink).add(session, "Roofing", listOf("CAT A")))
        val (at, fields) = sink.committed.single().single()
        assertEquals(path, at)
        assertEquals("org1", fields!!["organizationId"])
        assertEquals(listOf("Roofing"), fields["jobTypes"])
        assertEquals("u1", fields["updatedBy"])
    }

    /** Point 132: one that would only come back is not deleted, and the rulebook says why. Asked with the names still on the jobs. */
    @Test fun aNameThatWouldComeBackIsNotDeleted() = runTest {
        val sink = stored("CAT A", "Heritage")
        val jobs = Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = listOf(StoredDocument("p1", obj("""{"worksType":"Heritage"}"""))))
        assertEquals(JobTypeSave.Stays("Not deleted", "On a job"), editor(sink).remove(session, "Heritage", jobs))
        assertEquals(json("""["Heritage",["Heritage"]]"""), askedToDelete.single())
        assertEquals("nothing is read or written", 0, sink.transactionRuns)
    }

    /** Without the jobs nobody can say whether one still has it: nothing is deleted. */
    @Test fun withoutTheJobsNothingIsDeleted() = runTest {
        val sink = stored("CAT A")
        val job = listOf(StoredDocument("p1", obj("{}")))
        val unread = listOf(
            "no answer yet" to null,
            "some of the lists failed" to Live.Rows(listOf(obj("{}")), fromCache = false, failedSources = 1, stored = job),
            "none kept, the server silent" to Live.Rows(emptyList(), fromCache = true, failedSources = 0),
            "the ones kept from before, the server silent" to Live.Rows(listOf(obj("{}")), fromCache = true, failedSources = 0, stored = job),
        )
        for ((why, jobs) in unread) assertEquals(why, JobTypeSave.OnlineOnly(OFFLINE), editor(sink).remove(session, "CAT A", jobs))
        assertEquals(JobTypeSave.RulesUnavailable, editor(sink).remove(session, "CAT A", Live.RulesUnavailable))
        for (rule in listOf("jobTypesRecoveredFromJobs", "jobTypeDeleteRefusal")) {
            assertEquals(rule, JobTypeSave.RulesUnavailable, editor(sink, rules - rule).remove(session, "CAT A", noJobs))
        }
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun aNameSomebodyElseSavedMeanwhileStays() = runTest {
        val sink = stored("CAT A")
        sink.beforeTransaction = { sink.docs[path] = obj("""{"jobTypes":["CAT A","Heritage"]}""") }
        assertEquals(JobTypeSave.Saved, editor(sink).add(session, "Roofing", listOf("CAT A")))
        assertEquals(listOf("CAT A", "Heritage", "Roofing"), sink.committedUpdates.single().second["jobTypes"])
    }

    /** Known issue #633: a default, or a name only on a job, is not stored, so typing it used to save it. */
    @Test fun aNameThePageShowsIsRefusedInTheRulebooksWordsAndNotSaved() = runTest {
        val sink = stored("CAT A")
        val shown = listOf("CAT A", "CAT B")
        assertEquals("stored", JobTypeSave.Failed(EXISTS), editor(sink).add(session, "CAT A", shown))
        assertEquals("shown only as a default", JobTypeSave.Failed(EXISTS), editor(sink).add(session, "  CAT B ", shown))
        assertEquals(JobTypeSave.Failed(EMPTY), editor(sink).add(session, "   ", listOf("CAT A")))
        assertEquals("nothing is read or written", 0, sink.transactionRuns)
        assertTrue(asked.isEmpty())
    }

    /** "cat a" is not refused by its name (the contract's sample); with "CAT A" stored there is then nothing to write. */
    @Test fun nothingToChangeWritesNothing() = runTest {
        val sink = stored("CAT A")
        assertEquals(JobTypeSave.NothingToSave, editor(sink).add(session, "cat a", listOf("CAT A")))
        assertEquals(JobTypeSave.NothingToSave, editor(sink).remove(session, "Roofing", noJobs))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    /** The commit was saved and its answer lost: Firestore runs it again, finds the name there, and that is still a save. */
    @Test fun aSaveRunTwiceIsStillSaved() = runTest {
        val sink = stored("CAT A")
        sink.lostReplies += null
        sink.beforeTransaction = { run -> if (run == 2) sink.docs[path] = obj("""{"jobTypes":["CAT A","Roofing"]}""") }
        assertEquals(JobTypeSave.Saved, editor(sink).add(session, "Roofing", listOf("CAT A")))
        assertEquals(2, sink.transactionRuns)
        assertEquals(json("""["CAT A","Roofing"]"""), asked.last()[0].jsonArray)
    }

    @Test fun offlineNothingIsWritten() = runTest {
        val sink = stored("CAT A")
        val editor = editor(sink, online = false)
        assertEquals(JobTypeSave.OnlineOnly(OFFLINE), editor.blocked())
        assertEquals(JobTypeSave.OnlineOnly(OFFLINE), editor.add(session, "Roofing", listOf("CAT A")))
        assertEquals(JobTypeSave.OnlineOnly(OFFLINE), editor.remove(session, "CAT A", noJobs))
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun theServersRefusalIsInTheRulebooksWords() = runTest {
        val sink = stored("CAT A").apply { transactionErrors += Refusal("permission-denied") }
        assertEquals(JobTypeSave.Failed(NO_PERMISSION), editor(sink).add(session, "Roofing", listOf("CAT A")))
    }

    /** Under a title the reason alone; in the form, which has none, what was not done comes first. */
    @Test fun aSaveThatDidNotGoSaysWhatWasNotDoneAndWhy() = runTest {
        val sink = stored("CAT A").apply { transactionErrors += Refusal("unavailable") }
        val reason = "Check your connection and try again."
        assertEquals(JobTypeSave.Failed(reason, "Could not add job type. $reason"), editor(sink).add(session, "Roofing", listOf("CAT A")))
        sink.transactionErrors += Refusal("aborted")
        assertEquals(JobTypeSave.Failed("Please try again.", "Could not delete job type. Try again."), editor(sink).remove(session, "CAT A", noJobs))
    }

    @Test fun withoutAnAnswerNothingIsWritten() = runTest {
        for (silent in listOf("jobTypeNameRefusal", "offlineAvailability", "JOB_TYPES_DOCUMENT_ID", "parseJobTypesDocument", "jobTypesChangeWriteFields", "syncWriteAllowed", "writeMetadataFields")) {
            val sink = stored("CAT A")
            assertEquals(silent, JobTypeSave.RulesUnavailable, editor(sink, rules - silent).add(session, "Roofing", listOf("CAT A")))
            assertTrue(silent, sink.committedUpdates.isEmpty())
        }
    }

    private companion object {
        const val OFFLINE = "Connect to the internet to change this"
        const val NO_PERMISSION = "You don't have permission"
        const val EXISTS = "This job type already exists"
        const val EMPTY = "Job type name cannot be empty"
    }
}
