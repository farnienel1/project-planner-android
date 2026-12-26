package us.projectplanner.android.ui.schedule

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.MyScheduleState
import us.projectplanner.android.data.MyScheduleWeeks
import us.projectplanner.android.data.PersonTimesheetReads
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.data.WeekBookings
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import java.io.File
import us.projectplanner.android.data.LateRefusals

/**
 * My Schedule's own page with its own view model: "Add this week to Calendar" opens one share sheet however often it is
 * pressed, and works again once the page is back in front (review of #398). Stand-in rulebook answers and weeks.
 */
@RunWith(AndroidJUnit4::class)
class WeekCalendarSharePageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object Engine : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            val value: JsonElement = when (function) {
                "taskViewerRole" -> JsonObject(mapOf("isOperativeMode" to JsonPrimitive(true)))
                "dayKeyInOrganizationZone" -> JsonPrimitive("2026-12-24")
                "scheduleCalendarEvents" -> JsonObject(mapOf("events" to JsonArray(listOf(JsonObject(emptyMap()))), "leftOutMessage" to JsonPrimitive("")))
                "scheduleCalendarName" -> JsonPrimitive("My Schedule")
                "scheduleCalendarIcs" -> JsonPrimitive("BEGIN:VCALENDAR")
                "scheduleCalendarFileName" -> JsonPrimitive("week.ics")
                "SCHEDULE_CALENDAR_COPY" -> JsonObject(mapOf("button" to JsonPrimitive("Add this week to Calendar"), "noBookings" to JsonPrimitive("No bookings this week to add.")))
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    private object Weeks : MyScheduleWeeks {
        override fun week(dayKey: String, online: Flow<Boolean>): Flow<MyScheduleState> = flowOf(
            MyScheduleState.Ready("2026-12-24", "2026-12-21", "2026-12-27", emptyList(), emptyMap(), emptyMap(), fromCache = false, failedSources = 0, bookings = WeekBookings.Arrived),
        )
        override suspend fun personName(state: MyScheduleState.Ready, booking: JsonObject, labour: Boolean): Maybe<String>? = null
        override fun retryDownload() = Unit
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

    private object NoReads : PersonTimesheetReads {
        override suspend fun documents(organizationId: String, userIds: List<String>, prefix: String): List<StoredDocument> = emptyList()
    }

    private object Online : Connectivity {
        override val isOnline: StateFlow<Boolean> = MutableStateFlow(true)
    }

    private val session = Session(
        uid = "u1", email = "me@example.test", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "operative", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private var shares = 0

    /** Shows the page; [opens]: whether a share sheet opens. */
    private fun show(opens: Boolean) {
        val outbox = OutboxStore(Engine, NoFile, Dispatchers.Unconfined)
        val editor = BookingEditor(Engine, FirestoreWriter(Engine, NoSink, PendingWrites()), outbox, Online.isOnline)
        val model = MyScheduleViewModel(Engine, editor, SignedTimesheetSheets(Engine, NoReads), outbox, { name, _ -> File(name) }, Online, LateRefusals())
        rule.setContent {
            MySchedulePage(
                model, open = { visit -> model.open(session, visit, null, need = {}) { Weeks } }, session, onClose = {}, onOpenWarnings = {},
                share = { _, _ -> shares++; opens },
            )
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("schedule.addToCalendar").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("schedule.addToCalendar").assertIsDisplayed()
    }

    private fun press() {
        rule.onNodeWithTag("schedule.addToCalendar").performClick()
        rule.waitForIdle()
    }

    @Test fun oneShareSheetUntilThePageIsBackInFront() {
        show(opens = true)
        press()
        press()
        assertEquals("the second press opens nothing", 1, shares)
        // The share sheet covers the page, then closes.
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        press()
        assertEquals("back on the page the button works again", 2, shares)
    }

    @Test fun aShareSheetThatCouldNotOpenLeavesTheButtonWorking() {
        show(opens = false)
        press()
        press()
        assertEquals(2, shares)
    }
}
