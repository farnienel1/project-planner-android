package us.projectplanner.android.ui.deadlines

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.DeadlineReminderJob
import us.projectplanner.android.data.DeadlinesPage
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.DeadlineListChoices
import javax.inject.Provider

/** A job's Deadlines open: its reminder lines go to be written (A77), when it opens and after each change, through [DeadlinesViewModel]. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeadlinesReminderLinesTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private val session = Session("u-pat", null, "o1", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))
    /** No form is made here: this person only looks. */
    private val opened = DeadlinesPageCanned().state.copy(canManage = false)

    /** The deadlines the page has to write lines for; null until the server has answered. */
    private val toWrite = MutableStateFlow<List<JsonObject>?>(null)
    /** `deadlineList`'s answer; null: none. */
    private var listed: JsonObject? = null
    private val page = object : DeadlinesPage {
        override val state = MutableStateFlow<DeadlinesState>(opened)
        override fun reminderLines(jobName: (JsonObject) -> String): Flow<DeadlineReminderJob> =
            toWrite.filterNotNull().map { DeadlineReminderJob(jobName(opened.job), it, emptyList(), emptyList()) }
        override suspend fun list(state: DeadlinesState.Ready, choices: DeadlineListChoices): JsonObject? = listed
    }

    private fun <T> never() = Provider<T> { error("only the app's own open makes these") }
    private fun deadline(id: String) = JsonObject(mapOf("id" to JsonPrimitive(id)))

    @Test fun thePagesReminderLinesGoToBeWrittenAsItOpensAndAfterEachChange() = runTest(UnconfinedTestDispatcher()) {
        val written = mutableListOf<Pair<Session, DeadlineReminderJob>>()
        val model = DeadlinesViewModel(never(), never(), { who, job -> written += who to job }, never(), never())
        model.show(session, page) { error("nobody may change these") }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
        assertTrue("nothing before the server has answered", written.isEmpty())

        toWrite.value = listOf(deadline("D1"))
        assertEquals("by whoever is looking, under the job as the iPhone names it", listOf(session to "High Street · P-104"), written.map { it.first to it.second.jobName })
        toWrite.value = listOf(deadline("D1"), deadline("D2"))
        assertEquals(listOf(listOf(deadline("D1")), listOf(deadline("D1"), deadline("D2"))), written.map { it.second.deadlines })
    }

    /**
     * The deadlines are there and only `deadlineList` had no answer: Try again asks it again. Fails without the cure: only the
     * deadlines were asked for again, which had their answer, so the button did nothing.
     */
    @Test fun tryAgainAsksForTheListToo() = runTest(UnconfinedTestDispatcher()) {
        val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val model = DeadlinesViewModel(never(), never(), { _, _ -> }, never(), never())
        model.show(session, page, asked) { error("nobody may change these") }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
        assertEquals(DeadlinesUi.RulesUnavailable, model.ui.value)
        listed = DeadlinesPageCanned().list("all")
        asked.emit(Unit)
        assertEquals(DeadlinesPageCanned().state.rows.size, (model.ui.value as DeadlinesUi.Ready).all.size)
    }
}
