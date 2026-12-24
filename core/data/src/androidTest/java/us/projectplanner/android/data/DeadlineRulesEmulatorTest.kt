package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.deadlinesDocumentId
import us.projectplanner.android.rulebook.parseDeadlineItems
import us.projectplanner.android.rulebook.text

/**
 * Every deadline change ([DeadlineEditor], parity A43) against **web's real security rules** on the Firebase emulator
 * (web's `firestore.rules` read in place, never copied), with the app's own writer and the real rulebook: a job's
 * `settings/deadlines_…` and `settings/deadlineAssignments`, as an admin and as a manager.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.DeadlineRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class DeadlineRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("deadlines")
                r.organisation()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                operative = r.person("ollie", "operative")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine

    /** One person on one new job. */
    private inner class Site(val who: WriterRulesRig.Person, val session: Session, val job: DeadlineJob) {
        val told = mutableListOf<List<String>>()
        val editor = DeadlineEditor(engine, rig().writer(who.db), MutableStateFlow(true), notices = { _, _, _, before -> told += before })

        /** The job's deadlines as another phone would read them now. */
        suspend fun read(): List<DeadlineCopy> {
            val document = engine.deadlinesDocumentId(job.id, job.smallWorks)!!
            val items = rig().stored(admin.db, "organizations/${rig().org}/settings/$document")?.get("items") as? JsonArray
            return engine.parseDeadlineItems(items ?: JsonArray(emptyList()), job.id, WriterRulesRig.ZONE)!!
        }

        suspend fun peopleOnTheJob(): List<String> {
            val all = rig().stored(admin.db, "organizations/${rig().org}/settings/deadlineAssignments")?.get("projects") as? JsonObject
            return (all?.get(job.id.uppercase()) as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
        }
    }

    private suspend fun site(who: WriterRulesRig.Person, smallWorks: Boolean = false) =
        Site(who, rig().session(who), DeadlineJob("job-" + UUID.randomUUID().toString().take(8), smallWorks, "Station Road · J-1"))

    private fun eachWriter(work: suspend (Site) -> Unit) = runBlocking {
        rig()
        for (who in listOf(admin, manager)) work(site(who))
    }

    private fun newId() = UUID.randomUUID().toString().uppercase()
    private fun draft(title: String = "First fix") = DeadlineDraft(
        title = title, floors = listOf("Ground Floor"), trade = "General", dueDayKey = "2027-01-08", reminder = true,
        people = listOf(DeadlinePerson(operative.uid, "Ollie Operative")),
    )

    @Test fun aDeadlineIsAddedMovedProgressedFinishedAndReopened() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        assertEquals(by, DeadlineSave.Saved(id), site.editor.create(site.session, site.job, id, draft()))
        val made = site.read().single()
        assertEquals(by, "First fix" to "2027-01-08", made.item.text("title") to made.item.text("dueDayKey"))
        assertEquals(by, listOf(operative.uid), site.peopleOnTheJob())

        assertEquals(by, DeadlineSave.Saved(id), site.editor.reschedule(site.session, site.job, made, "2027-01-15", "Weather", ""))
        assertEquals(by, "2027-01-15", site.read().single().item.text("dueDayKey"))
        assertEquals(by, DeadlineSave.Saved(id), site.editor.progress(site.session, site.job, site.read().single(), 75))
        // Pressed on the copy from before the progress was saved: made on the one just saved, so both are kept.
        assertEquals(by, DeadlineSave.Saved(id), site.editor.complete(site.session, site.job, made))
        assertEquals(by, "complete", site.read().single().item.text("status"))
        assertEquals(by, DeadlineSave.Saved(id), site.editor.reopen(site.session, site.job, site.read().single()))
        val last = site.read().single().item
        assertEquals(by, "inProgress", last.text("status"))
        assertTrue(by, "every change is in the history", (last["history"] as JsonArray).size >= 5)
    }

    private fun assertTrue(by: String, what: String, yes: Boolean) = assertTrue("$by: $what", yes)

    /** A small work's deadlines are its own document; a second deadline keeps the first; leaving nobody on it clears the job. */
    @Test fun anEditOnASmallWork() = runBlocking {
        rig()
        val site = site(manager, smallWorks = true)
        val (first, second) = newId() to newId()
        assertEquals(DeadlineSave.Saved(first), site.editor.create(site.session, site.job, first, draft()))
        assertEquals(DeadlineSave.Saved(second), site.editor.create(site.session, site.job, second, draft("Second fix").copy(people = emptyList())))
        assertEquals(listOf(first, second), site.read().map { it.item.text("id") })
        assertEquals(DeadlineSave.Saved(first), site.editor.edit(site.session, site.job, site.read().first(), draft("Second thoughts").copy(people = emptyList())))
        assertEquals("Second thoughts", site.read().first().item.text("title"))
        assertEquals(emptyList<String>(), site.peopleOnTheJob())
        assertEquals("the form tells what it was opened with", listOf(emptyList(), emptyList(), listOf(operative.uid)), site.told)
    }

    /** Two phones with the same copy: the second is refused in the rulebook's words, and the first one's change stands. */
    @Test fun whatSomebodyElseSavedMeanwhileStands() = runBlocking {
        rig()
        val mine = site(manager)
        val id = newId()
        assertEquals(DeadlineSave.Saved(id), mine.editor.create(mine.session, mine.job, id, draft()))
        val seen = mine.read().single()
        val theirs = Site(admin, rig().session(admin), mine.job)
        assertEquals(DeadlineSave.Saved(id), theirs.editor.progress(theirs.session, mine.job, seen, 50))
        val fresh = Site(manager, mine.session, mine.job)
        val refused = fresh.editor.complete(mine.session, mine.job, seen)
        assertTrue("got $refused", refused is DeadlineSave.Refused && "First fix" in refused.message)
        assertEquals("inProgress", mine.read().single().item.text("status"))
    }

    /** An older row with no due date is read, changed and written back without one. */
    @Test fun aDeadlineWithNoDueDateKeepsNone() = runBlocking {
        rig()
        val site = site(manager)
        val document = engine.deadlinesDocumentId(site.job.id, false)!!
        rig().seed("organizations/${rig().org}/settings", document, rigObj("items" to listOf(mapOf("id" to "OLD-1", "title" to "Undated"))))
        val undated = site.read().single()
        assertEquals(JsonNull, undated.item["dueMs"])
        assertEquals(DeadlineSave.Saved("OLD-1"), site.editor.progress(site.session, site.job, undated, 25))
        assertEquals(JsonNull, site.read().single().item["dueMs"])
    }

    /** The app offers an operative no change; the security rules refuse one too, whatever the app says. */
    @Test fun anOperativeIsRefused() = runBlocking {
        rig()
        val theirs = site(operative)
        assertEquals(DeadlineSave.NotAllowed, theirs.editor.create(theirs.session, theirs.job, newId(), draft()))
        val forced = theirs.editor.create(theirs.session.copy(permissionLevel = "manager"), theirs.job, newId(), draft())
        assertEquals(DeadlineSave.Failed("permission-denied"), forced)
    }
}
