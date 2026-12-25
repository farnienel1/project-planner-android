package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.platformConfigAppPath
import us.projectplanner.android.rulebook.text

/**
 * Known issue #11: an operative with no booking, whom only a task or only a deadline puts on a job, reads that job **through
 * the app's own listeners** ([FirestorePlannedListener], [OrganizationData], [WorksListData]) against **web's real security
 * rules** on the Firebase emulator, with `enforcedReads` on: they may read the tasks, the deadline assignments and a job by
 * its id, and may not list the jobs.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.OperativeJobsRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class OperativeJobsRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null

        /** Tess has only a task, Dan only a deadline, Ned neither. */
        private lateinit var tess: WriterRulesRig.Person
        private lateinit var dan: WriterRulesRig.Person
        private lateinit var ned: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("opjobs")
                r.organisation()
                r.securitySwitchesOn()
                tess = r.person("tess", "operative")
                dan = r.person("dan", "operative")
                ned = r.person("ned", "operative")
                val org = "organizations/${r.org}"
                for (id in listOf("p-task", "p-deadline", "p-other")) r.seed("$org/projects", id, rigObj("jobNumber" to id, "siteName" to id, "isLive" to true))
                r.seed("$org/smallWorks", "s-deadline", rigObj("jobNumber" to "s-deadline", "siteName" to "s-deadline", "isLive" to true))
                r.seed("$org/tasks", "t1", rigObj("title" to "Paint the hall", "projectId" to "p-task", "status" to "To Do", "assignedOperativeIds" to listOf(tess.uid)))
                r.seed("$org/tasks", "t2", rigObj("title" to "Somebody else's", "projectId" to "p-other", "status" to "To Do", "assignedOperativeIds" to listOf("somebody")))
                // Keyed by the job's id in capitals, as the apps write it.
                r.seed("$org/settings", "deadlineAssignments", rigObj("projects" to mapOf("P-DEADLINE" to listOf(dan.uid), "S-DEADLINE" to listOf(dan.uid), "P-OTHER" to listOf("somebody"))))
                rig = r
            }
        }

        /** The switch is one document for every company of the emulator: leave it as the other classes expect it. */
        @AfterClass @JvmStatic
        fun switchOff() {
            rig?.seed("platformConfig", "app", JsonObject(emptyMap()))
        }
    }

    private val engine get() = TestEngine.engine

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    /** What [who]'s jobs, Projects and Small works hold once every read has the server's answer and none failed. */
    private fun shownTo(who: () -> WriterRulesRig.Person): Triple<List<String>, List<String>, List<String>> = runBlocking {
        val r = rig()
        val person = who()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val session = r.session(person)
            val listener = FirestorePlannedListener(person.db)
            val config = PlatformConfigRepository(person.db).config(engine.platformConfigAppPath()!!)
            val org = OrganizationData(engine, listener, session, config, flowOf(emptyList()), scope)
            var last: Any? = null
            val jobs = withTimeoutOrNull(60_000) { org.jobs.first { last = it; it is Live.Rows && !it.fromCache && it.failedSources == 0 } } as Live.Rows?
            assertTrue("${person.key}'s jobs: $last", jobs != null)
            suspend fun list(kind: String): List<String> {
                val data = WorksListData(engine, org, listener, session, kind, scope)
                val state = withTimeoutOrNull(60_000) { data.list.first { last = it; it is WorksListState.Ready && !it.fromCache && it.failedSources == 0 } }
                assertTrue("${person.key}'s $kind: $last", state != null)
                return (state as WorksListState.Ready).visible.map { it.text("id")!! }.sorted()
            }
            Triple(jobs!!.items.map { it.text("id")!! }.sorted(), list("projects"), list("smallWorks"))
        } finally {
            scope.cancel()
        }
    }

    @Test fun aJobOnlyATaskNamesIsOnTheirList() {
        assertEquals(Triple(listOf("p-task"), listOf("p-task"), emptyList<String>()), shownTo { tess })
    }

    @Test fun jobsOnlyADeadlineNamesAreOnTheirLists() {
        assertEquals(Triple(listOf("p-deadline", "s-deadline"), listOf("p-deadline"), listOf("s-deadline")), shownTo { dan })
    }

    @Test fun nobodyElsesJobsAreRead() {
        assertEquals(Triple(emptyList<String>(), emptyList<String>(), emptyList<String>()), shownTo { ned })
    }

    /** Why each job is read by its id: the rules refuse an operative the list, so the reads above did not come from one. */
    @Test fun theRulesRefuseAnOperativeTheListOfJobs() = runBlocking {
        val r = rig()
        val refused = runCatching { tess.db.collection("organizations/${r.org}/projects").get().await() }.exceptionOrNull()
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, (refused as? FirebaseFirestoreException)?.code)
    }
}
