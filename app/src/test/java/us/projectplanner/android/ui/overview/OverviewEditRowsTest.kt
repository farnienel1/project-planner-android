package us.projectplanner.android.ui.overview

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text

/**
 * Which Daily Overview rows open Edit booking ([OverviewEditRows]), with stand-in rulebook answers: `canWriteBooking` is
 * "a manager of the job given".
 */
class OverviewEditRowsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private class Engine(private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            (if (function in silent) null else answer(function, args))?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(function)

        private fun answer(function: String, a: JsonArray): JsonElement? = when (function) {
            "canScheduleOperatives" -> JsonPrimitive(true)
            "normalizeDocumentId" -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase())
            "parseBookingDocument" -> JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject(a[1].jsonObject + ("id" to a[0]))))
            "canWriteBooking" -> JsonPrimitive((a[2] as? JsonObject)?.getValue("managerIds")?.jsonArray.orEmpty().any { it == a[0].jsonObject["uid"] })
            else -> null
        }
    }

    private object NoSink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun errorCode(error: Throwable): String? = null
    }

    private object NoFile : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private val session = Session("m1", null, "o1", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private fun rows(engine: Engine = Engine()) =
        OverviewEditRows(engine, BookingEditor(engine, FirestoreWriter(engine, NoSink, PendingWrites()), OutboxStore(engine, NoFile, Dispatchers.Unconfined), MutableStateFlow(true)))

    /** One card of J1 with three bookings: on the small work, on the project, and an old one that does not say. */
    private fun state(project: String, small: String, twinId: String = "J1") = DailyOverviewState.Ready(
        "2026-12-08",
        json(
            """{"jobCards":[{"jobId":"J1","jobNumber":"C1","siteName":"One","people":[
              {"id":"op-small","kind":"operative","bookingId":"small"},{"id":"op-project","kind":"operative","bookingId":"project"},
              {"id":"op-old","kind":"operative","bookingId":"old"}]}]}""",
        ),
        JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0,
        labourDocuments = mapOf(
            "small" to json("""{"projectId":"J1","jobCollection":"smallWorks"}"""),
            "project" to json("""{"projectId":"J1","jobCollection":"projects"}"""),
            "old" to json("""{"projectId":"J1"}"""),
        ),
        jobs = listOf(json("""{"id":"J1","collection":"projects","managerIds":["$project"]}""")),
        twinSmallWorks = listOf(json("""{"id":"$twinId","collection":"smallWorks","managerIds":["$small"]}""")),
        viewer = json("""{"uid":"m1"}"""),
    )

    /** One id as a project and as a small work: a row opens for the managers of the one its booking names; one that names none for the project's. */
    @Test fun aRowOpensForTheManagersOfTheJobItsBookingIsOn() = runTest {
        for (twinId in listOf("J1", "j1")) {
            assertEquals(twinId, setOf("op-small"), rows().editable(session, state(project = "other", small = "m1", twinId = twinId)))
            assertEquals(twinId, setOf("op-project", "op-old"), rows().editable(session, state(project = "m1", small = "other", twinId = twinId)))
        }
        // The editor is opened with the same job.
        val day = state(project = "other", small = "m1")
        val collections = rows().of(day).associate { it.row.text("id") to rows().jobOf(it, day)?.value?.text("collection") }
        assertEquals(mapOf("op-small" to "smallWorks", "op-project" to "projects", "op-old" to "projects"), collections)
    }

    @Test fun withoutAnAnswerARowDoesNotOpen() = runTest {
        val silent = rows(Engine(setOf("normalizeDocumentId")))
        val day = state(project = "m1", small = "m1", twinId = "j1")
        assertNull(silent.jobOf(silent.of(day).first(), day))
        assertEquals("only the two that need no comparison", setOf("op-project", "op-old"), silent.editable(session, day))
        assertEquals(emptySet<String>(), rows(Engine(setOf("canWriteBooking"))).editable(session, day))
    }
}
