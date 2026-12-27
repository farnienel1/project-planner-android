package us.projectplanner.android.ui.clients

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.JobTypeSave
import us.projectplanner.android.data.JobTypesEditing
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.Session

/** "Add New Job Type" and a row's Delete: what the page shows for each answer. The writes are `JobTypesEditorTest`'s. */
@OptIn(ExperimentalCoroutinesApi::class)
class JobTypesControllerTest {
    private class FakeEditing : JobTypesEditing {
        override val connection = MutableStateFlow(true)
        var blockedAnswer: JobTypeSave? = null
        val answers = ArrayDeque<JobTypeSave>()
        val calls = mutableListOf<String>()
        override suspend fun blocked(): JobTypeSave? = blockedAnswer
        /** A slow connection: when set, an add or a remove answers with it, once it is completed. */
        var hold: CompletableDeferred<JobTypeSave>? = null
        override suspend fun add(session: Session, name: String, shown: List<String>): JobTypeSave { calls += "add $name to $shown"; return hold?.await() ?: answers.removeFirst() }
        override suspend fun remove(session: Session, name: String, jobs: Live?): JobTypeSave { calls += "remove $name"; askedWith += jobs; return (hold?.await() ?: answers.removeFirst()).also { removed++ } }
        var removed = 0
        val askedWith = mutableListOf<Live?>()
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private var shown: List<String>? = listOf("CAT A")
    private fun TestScope.controller(editing: FakeEditing) = JobTypesController(editing, backgroundScope, session, shown = { shown }, jobs = { jobs })
    private var jobs: Live? = Live.Rows(emptyList(), fromCache = false, failedSources = 0)

    @Test fun aSavedNameClosesTheForm() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += JobTypeSave.Saved }
        val c = controller(editing)
        c.openAdd()
        assertFalse("greyed out without a name", c.ui.value.canAdd)
        c.type("Roofing")
        c.add()
        assertEquals(listOf("add Roofing to [CAT A]"), editing.calls)
        assertNull(c.ui.value.adding)
        assertNull(c.ui.value.addProblem)
    }

    /** iOS `AddJobTypeView.addJobType`: "This job type already exists" stays under the box until the name is changed. */
    @Test fun aNameThePageShowsSaysWhyUntilItIsChanged() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += JobTypeSave.Failed("This job type already exists") }
        val c = controller(editing)
        c.openAdd()
        shown = listOf("CAT A", "CAT B") // the list as it is when Create is pressed, not when the form opened
        c.type("CAT B")
        c.add()
        assertEquals(listOf("add CAT B to [CAT A, CAT B]"), editing.calls)
        assertEquals("CAT B" to JobTypeProblem.Message("This job type already exists"), c.ui.value.adding to c.ui.value.addProblem)
        assertTrue(c.ui.value.canAdd)
        c.type("CAT C")
        assertNull(c.ui.value.addProblem)
    }

    /** No list to check the name against: nothing is saved, and it can be tried again. */
    @Test fun withoutTheListNothingIsAdded() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += JobTypeSave.Saved }
        val c = controller(editing)
        c.openAdd()
        c.type("Roofing")
        shown = null
        c.add()
        assertTrue(editing.calls.isEmpty())
        assertEquals("Roofing" to JobTypeProblem.RulesUnavailable, c.ui.value.adding to c.ui.value.addProblem)
        shown = listOf("CAT A")
        c.add()
        assertNull(c.ui.value.adding)
    }

    /** "cat a" with "CAT A" stored: the rulebook does not refuse the name, and the save has nothing to write. */
    @Test fun aNameStoredInOtherLettersSaysSoUntilItIsChanged() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing().apply { answers += JobTypeSave.NothingToSave })
        c.openAdd()
        c.type("cat a")
        c.add()
        assertEquals("cat a", c.ui.value.adding)
        assertEquals(JobTypeProblem.AlreadyThere, c.ui.value.addProblem)
        c.type("cat c")
        assertNull(c.ui.value.addProblem)
    }

    @Test fun aRefusedNameStaysInTheForm() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing().apply { answers += JobTypeSave.Failed("You don't have permission"); answers += JobTypeSave.RulesUnavailable })
        c.openAdd()
        c.type("Roofing")
        c.add()
        assertEquals("Roofing" to JobTypeProblem.Message("You don't have permission"), c.ui.value.adding to c.ui.value.addProblem)
        c.add()
        assertEquals(JobTypeProblem.RulesUnavailable, c.ui.value.addProblem)
    }

    /** A title says what was not done; the form and the app's own message have none, so there it comes first. */
    @Test fun whatWasNotDoneIsSaidWhereNoTitleSaysIt() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing().apply { answers += JobTypeSave.Failed("The server refused it.", "Could not add job type. The server refused it.") })
        c.openAdd()
        c.type("Roofing")
        c.add()
        assertEquals(JobTypeProblem.Message("The server refused it.", "Could not add job type. The server refused it."), c.ui.value.addProblem)
        assertEquals(LateReason.Words("Could not add job type. The server refused it.", null), c.failed.first())
    }

    /** iOS's Done is never greyed out: a slow save does not hold the person in the form, and a late refusal still says so. */
    @Test fun doneDuringASaveClosesTheFormAndALateFailureStillSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<JobTypeSave>()
        val c = controller(FakeEditing().apply { hold = slow })
        c.openAdd()
        c.type("Roofing")
        c.add()
        assertTrue(c.ui.value.busy)
        c.closeAdd()
        assertNull(c.ui.value.adding)
        c.openAdd()
        assertNull("no second form while the first name is being added", c.ui.value.adding)
        slow.complete(JobTypeSave.Failed("You don't have permission"))
        assertEquals(JobTypeNotAdded("Roofing", JobTypeProblem.Message("You don't have permission")), c.ui.value.lateAddProblem)
        assertEquals(LateReason.Words("You don't have permission", "Roofing"), c.failed.first())
        assertNull(c.ui.value.adding)
        assertNull(c.ui.value.addProblem)
        assertTrue(c.ui.value.canChange)
        c.dismissLateAddProblem()
        assertNull(c.ui.value.lateAddProblem)
    }

    @Test fun offlineNothingCanBeAddedOrRemoved() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { blockedAnswer = JobTypeSave.OnlineOnly("Connect to the internet to change this") }
        val c = controller(editing)
        assertEquals("Connect to the internet to change this", c.ui.value.blocked)
        c.openAdd()
        assertNull(c.ui.value.adding)
        c.remove("CAT A")
        assertTrue(editing.calls.isEmpty())
        editing.blockedAnswer = null
        editing.connection.value = false
        assertNull("asked again when the connection changes", c.ui.value.blocked)
        assertTrue(c.ui.value.canChange)
    }

    /** As the website: a row's Delete asks, and only the question's own Delete takes the name off. */
    @Test fun aNameIsDeletedOnlyOnceTheQuestionIsAnswered() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += JobTypeSave.Saved }
        val c = controller(editing)
        c.askRemove("CAT A")
        assertEquals("CAT A", c.ui.value.removing)
        c.cancelRemove()
        assertNull(c.ui.value.removing)
        assertTrue(editing.calls.isEmpty())
        c.askRemove("CAT A")
        c.remove("CAT A")
        assertNull(c.ui.value.removing)
        assertEquals(listOf("remove CAT A"), editing.calls)
    }

    /** Point 132: a standard job type, or one a job has, stays, and the page says why; asked with the jobs as they are when Delete is pressed. */
    @Test fun aNameThatStaysSaysWhy() = runTest(UnconfinedTestDispatcher()) {
        val title = "\"CAT A\" was not deleted"
        val why = "This is a standard job type. It always stays in the list."
        val editing = FakeEditing().apply { answers += JobTypeSave.Stays(title, why) }
        val c = controller(editing)
        c.askRemove("CAT A")
        jobs = null
        c.remove("CAT A")
        assertEquals(listOf<Live?>(null), editing.askedWith)
        assertEquals(JobTypeProblem.Stays(title, why), c.ui.value.removeProblem)
        assertEquals("said over the app once the page has closed", LateReason.Words("$title. $why"), c.failed.first())
        c.dismissRemoveProblem()
        assertNull(c.ui.value.removeProblem)
    }

    /** Known issue #1871: another company or a changed access takes the page, not the delete, and a refusal is still there to be said. */
    @Test fun aDeleteFinishesWhenThePageGoesMeanwhile() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<JobTypeSave>()
        val editing = FakeEditing().apply { hold = slow }
        val page = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = JobTypesController(editing, page, session, shown = { shown }, jobs = { jobs })
        c.askRemove("Roofing")
        c.remove("Roofing")
        page.cancel()
        assertEquals(listOf("remove Roofing") to 0, editing.calls to editing.removed)
        slow.complete(JobTypeSave.Failed("You don't have permission"))
        assertEquals(1, editing.removed)
        assertEquals(LateReason.Words("You don't have permission"), c.failed.first())
    }

    @Test fun aRemovedNameSaysNothingAndARefusalSaysWhy() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply {
            answers += JobTypeSave.Saved
            answers += JobTypeSave.NothingToSave // somebody else took it off meanwhile
            answers += JobTypeSave.Failed("You don't have permission")
        }
        val c = controller(editing)
        c.remove("Roofing")
        assertNull(c.ui.value.removeProblem)
        c.remove("Roofing")
        assertNull(c.ui.value.removeProblem)
        c.remove("Heritage")
        assertEquals(JobTypeProblem.Message("You don't have permission"), c.ui.value.removeProblem)
        c.dismissRemoveProblem()
        assertNull(c.ui.value.removeProblem)
        assertTrue(c.ui.value.canChange)
        assertEquals(listOf("remove Roofing", "remove Roofing", "remove Heritage"), editing.calls)
    }
}
