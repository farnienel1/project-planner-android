package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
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
import us.projectplanner.android.data.offline.OutboxFile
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
        /** Two weeks from the day the test runs, and a week later: a line is only written for a moment still to come. */
        private val LONDON = ZoneId.of("Europe/London")
        private val DUE = LocalDate.now(LONDON).plusDays(14).toString()
        private val MOVED = LocalDate.now(LONDON).plusDays(21).toString()

        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person

        /** An admin of another company. */
        private lateinit var outsider: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("deadlines")
                r.organisation()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                operative = r.person("ollie", "operative")
                r.organisation("elsewhere-deadlines", "Elsewhere Ltd")
                outsider = r.person("olga", "admin", "elsewhere-deadlines")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine

    private object NoQueue : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    /** One person on one new job. */
    private inner class Site(val who: WriterRulesRig.Person, val session: Session, val job: DeadlineJob) {
        val told = mutableListOf<List<String>>()
        val editor = DeadlineEditor(engine, rig().writer(who.db), MutableStateFlow(true), CoroutineScope(Dispatchers.Default + SupervisorJob()), notices = { _, _, _, before -> told += before })

        /** [work] with the app's own notifier; its notices have been sent (or refused) by the time this returns. */
        suspend fun withNotices(work: suspend (DeadlineEditor) -> DeadlineSave): DeadlineSave {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val rosters = NoticeRosterSource { rig().roster() }
            val writer = rig().writer(who.db)
            val rows = BookingLeaveNotices(engine, writer, FirestoreDocumentReader(who.db), rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
            // The editor listens for the connection as long as its scope lives, so it has one of its own: only the notices are waited for.
            val editing = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val result = work(DeadlineEditor(engine, writer, MutableStateFlow(true), editing, DeadlineNotifier(engine, rosters, rows, scope)))
            scope.coroutineContext.job.children.toList().joinAll()
            editing.cancel()
            return result
        }

        /** This person opens the job's Deadlines: its reminder lines have been written (or refused) by the time this returns. */
        suspend fun openPage() = withLines { it.write(session, DeadlineReminderJob(job.name, read().map { d -> d.item }, rig().roster(), emptyList())) }

        /** [work] on an app of this person's just started; its reminder lines have been seen to by the time this returns. */
        private suspend fun <T> withLines(work: suspend (DeadlineReminderRows) -> T): T {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val logged = mutableListOf<String>()
            val people = DeadlineReminderPeople({ rig().roster() }, { emptyList() }, FirestoreUserDeleteReads(engine, who.db))
            val rows = DeadlineReminderRows(engine, rig().writer(who.db), MutableStateFlow(true), scope, people, { who.uid }) { logged += it }
            val result = work(rows)
            scope.coroutineContext.job.children.toList().joinAll()
            assertEquals("${who.key}: nothing is left over", emptyList<String>(), logged)
            return result
        }

        /** A save as the app makes it, with the reminder lines that follow it. */
        suspend fun withReminders(work: suspend (DeadlineEditor) -> DeadlineSave): DeadlineSave = withLines { lines ->
            val editing = CoroutineScope(Dispatchers.Default + SupervisorJob())
            work(DeadlineEditor(engine, rig().writer(who.db), MutableStateFlow(true), editing, notices = { _, _, _, _ -> }, reminders = lines)).also { editing.cancel() }
        }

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
        Site(who, rig().session(who), UUID.randomUUID().toString().take(8).let { DeadlineJob("job-$it", smallWorks, "Station Road · $it") })

    private fun eachWriter(work: suspend (Site) -> Unit) = runBlocking {
        rig()
        for (who in listOf(admin, manager)) work(site(who))
    }

    private fun newId() = UUID.randomUUID().toString().uppercase()
    private fun draft(title: String = "First fix") = DeadlineDraft(
        title = title, floors = listOf("Ground Floor"), trade = "General", dueDayKey = DUE, reminder = true,
        people = listOf(DeadlinePerson(operative.uid, "Ollie Operative")),
    )

    @Test fun aDeadlineIsAddedMovedProgressedFinishedAndReopened() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        assertEquals(by, DeadlineSave.Saved(id), site.editor.create(site.session, site.job, id, draft()))
        val made = site.read().single()
        assertEquals(by, "First fix" to DUE, made.item.text("title") to made.item.text("dueDayKey"))
        assertEquals(by, listOf(operative.uid), site.peopleOnTheJob())

        assertEquals(by, DeadlineSave.Saved(id), site.editor.reschedule(site.session, site.job, made, MOVED, "Weather", ""))
        assertEquals(by, MOVED, site.read().single().item.text("dueDayKey"))
        assertEquals(by, DeadlineSave.Saved(id), site.editor.progress(site.session, site.job, site.read().single(), 75))
        // Pressed on the copy from before the progress was saved: made on the one just saved, so both are kept.
        assertEquals(by, DeadlineSave.Saved(id), site.editor.complete(site.session, site.job, made))
        assertEquals(by, "complete", site.read().single().item.text("status"))
        assertEquals(by, DeadlineSave.Saved(id), site.editor.reopen(site.session, site.job, site.read().single()))
        val last = site.read().single().item
        assertEquals(by, "inProgress", last.text("status"))
        assertTrue(by, "every change is in the history", (last["history"] as JsonArray).size >= 5)
    }

    /** A file's link and a site audit are saved on a new deadline and on one already there; the file is replaced, never cleared. */
    @Test fun aFileAndASiteAuditAreAttached() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        val first = draft().copy(file = DeadlineFile("plan.pdf", "https://files.test/plan.pdf"), siteAudit = DeadlineAudit("SA-1", "Riser cupboard"))
        assertEquals(by, DeadlineSave.Saved(id), site.editor.create(site.session, site.job, id, first))
        val made = site.read().single()
        assertEquals(by, listOf("plan.pdf", "https://files.test/plan.pdf", "SA-1", "Riser cupboard"), listOf("fileName", "fileURL", "siteAuditId", "siteAuditTitle").map { made.item.text(it) })
        assertEquals(by, DeadlineSave.Saved(id), site.editor.edit(site.session, site.job, made, draft().copy(file = DeadlineFile("photo.jpg", "https://files.test/photo.jpg"))))
        val last = site.read().single().item
        assertEquals(by, listOf("photo.jpg", "https://files.test/photo.jpg", null), listOf("fileName", "fileURL", "siteAuditId").map { last.text(it)?.ifBlank { null } })
        assertEquals(by, 2, (last["history"] as JsonArray).count { (it as JsonObject).text("type") == "fileAttached" })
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

    /**
     * An older row with no due date is read, changed and written back without one. Edit asks for a day; Reschedule sets the
     * first one, and its history line and "original" date stay empty rather than naming a day it never had.
     */
    @Test fun aDeadlineWithNoDueDateKeepsNone() = runBlocking {
        rig()
        val site = site(manager)
        val document = engine.deadlinesDocumentId(site.job.id, false)!!
        rig().seed("organizations/${rig().org}/settings", document, rigObj("items" to listOf(mapOf("id" to "OLD-1", "title" to "Undated"))))
        val undated = site.read().single()
        assertEquals(JsonNull, undated.item["dueMs"])
        assertEquals(DeadlineSave.Saved("OLD-1"), site.editor.progress(site.session, site.job, undated, 25))
        val still = site.read().single()
        assertEquals(JsonNull, still.item["dueMs"])
        // Since rulebook 1.187.0 the form saves it without one; a new deadline still needs one.
        val undatedForm = draft("Still undated").copy(dueDayKey = null, people = emptyList())
        assertEquals(DeadlineSave.Saved("OLD-1"), site.editor.edit(site.session, site.job, still, undatedForm))
        val edited = site.read().single()
        assertEquals("Still undated", edited.item.text("title"))
        assertEquals(JsonNull, edited.item["dueMs"])
        assertEquals(DeadlineSave.Refused("Choose a due date."), site.editor.create(site.session, site.job, newId(), undatedForm))
        assertEquals(DeadlineSave.Saved("OLD-1"), site.editor.reschedule(site.session, site.job, edited, MOVED, "Weather", ""))
        val moved = site.read().single()
        assertEquals(MOVED, moved.item.text("dueDayKey"))
        val stored = moved.raw as JsonObject
        assertEquals(JsonNull, stored["originalDue"])
        val line = (stored["history"] as JsonArray).map { it as JsonObject }.first { it.text("type") == "rescheduled" }
        assertEquals(JsonNull, line["from"])
    }

    /**
     * The app's own notifier, as the website's (`deadlineAssignedNotices`): whoever the form put on the deadline is told once,
     * in a row the rules accept (`actorUserId` is the sender) and they can read; whoever put them on it is not, nor somebody
     * already on it.
     */
    @Test fun whoeverIsPutOnADeadlineIsTold() = runBlocking<Unit> {
        rig()
        val site = site(manager)
        val id = newId()
        assertEquals(DeadlineSave.Saved(id), site.withNotices { it.create(site.session, site.job, id, draft()) })
        val told = noticesOn(site.job).single()
        assertEquals(
            listOf("deadline_assigned", operative.uid, manager.uid, rig().org),
            listOf("type", "userId", "actorUserId", "organizationId").map { told.second.text(it) },
        )
        assertTrue("the words name the deadline: ${told.second}", "First fix" in told.second.text("message").orEmpty())
        val inbox = rig().stored(operative.db, "organizations/${rig().org}/notifications/${told.first}")
        assertEquals("it is in their own inbox", told.second.text("message"), inbox?.text("message"))

        // An edit that adds the manager themselves: they are not told, and Ollie is not told again.
        val both = draft("First fix, level 1").let { it.copy(people = it.people + DeadlinePerson(manager.uid, "Mia Manager")) }
        assertEquals(DeadlineSave.Saved(id), site.withNotices { it.edit(site.session, site.job, site.read().single(), both) })
        assertEquals(listOf(operative.uid), noticesOn(site.job).map { it.second.text("userId") })
        assertEquals(setOf(operative.uid, manager.uid), site.peopleOnTheJob().toSet())
    }

    /**
     * "Deadline reminder" and "Deadline due today" (§13, `deadlineReminderRowPlan`): one line each for whoever is on the
     * deadline, whoever opens the page first, in the rules' own terms (no `actorUserId`), dated at their moment. Opened again by
     * anybody, a line that has been read stays read.
     */
    @Test fun theReminderLinesAreWrittenOnceAndStayRead() = runBlocking<Unit> {
        rig()
        val site = site(manager)
        val id = newId()
        assertEquals(DeadlineSave.Saved(id), site.editor.create(site.session, site.job, id, draft()))
        site.openPage()
        val lines = listOf("deadline_reminder", "deadline_due").map { type -> noticesOn(site.job, type).single() }
        for ((_, line) in lines) {
            assertEquals(operative.uid, line.text("userId"))
            assertEquals("nobody caused it", null, line["actorUserId"])
            assertEquals("it opens the deadline", id, line.text("relatedId"))
        }
        assertEquals("the due morning, 08:00 in London", LocalDate.parse(DUE).atTime(8, 0).atZone(LONDON).toEpochSecond(), admin.db.document("organizations/${rig().org}/notifications/${lines.last().first}").get().await().getTimestamp("createdAt")?.seconds)

        val due = "organizations/${rig().org}/notifications/${lines.last().first}"
        operative.db.document(due).update(mapOf("isRead" to true, "readAt" to FieldValue.serverTimestamp())).await()
        for (who in listOf(manager, operative, admin)) Site(who, rig().session(who), site.job).openPage()
        assertEquals("still read", true, operative.db.document(due).get(Source.SERVER).await().getBoolean("isRead"))
        assertEquals("and no second line", lines.map { it.first }, listOf("deadline_reminder", "deadline_due").map { type -> noticesOn(site.job, type).single().first })
    }

    /**
     * No line for a deadline that is finished, or for somebody taken off it, before anybody opened the page. Lines already
     * written stay as they are when it finishes later, and it gets no more (§13, as on the iPhone).
     */
    @Test fun aFinishedDeadlineOrSomebodyTakenOffItGetsNoLine() = runBlocking<Unit> {
        rig()
        val site = site(manager)
        val types = listOf("deadline_reminder", "deadline_due")
        suspend fun lines() = types.flatMap { noticesOn(site.job, it) }
        val (finished, handedOver) = newId() to newId()
        assertEquals(DeadlineSave.Saved(finished), site.editor.create(site.session, site.job, finished, draft()))
        assertEquals(DeadlineSave.Saved(finished), site.editor.complete(site.session, site.job, site.read().single()))
        assertEquals(DeadlineSave.Saved(handedOver), site.editor.create(site.session, site.job, handedOver, draft("Second fix")))
        val theirs = draft("Second fix").copy(people = listOf(DeadlinePerson(manager.uid, "Mia Manager")))
        assertEquals(DeadlineSave.Saved(handedOver), site.editor.edit(site.session, site.job, site.read().last(), theirs))
        site.openPage()
        val written = lines()
        assertEquals(types.map { Triple(it, handedOver, manager.uid) }, written.map { (_, line) -> Triple(line.text("type"), line.text("relatedId"), line.text("userId")) })

        assertEquals(DeadlineSave.Saved(handedOver), site.editor.complete(site.session, site.job, site.read().last()))
        site.openPage()
        assertEquals(written, lines())
    }

    /**
     * 1.188.0, point 67: moved to another day, a deadline's lines are for the new one. An admin's phone takes the old ones
     * back; a line manager, whom the security rules let read or delete none of somebody else's, puts the new ones beside them.
     */
    @Test fun theLinesFollowAMovedDeadline() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        suspend fun due() = noticesOn(site.job, "deadline_due").map { (_, line) -> line.getValue("createdAt").toString() to line.text("userId") }
        assertEquals(by, DeadlineSave.Saved(id), site.withReminders { it.create(site.session, site.job, id, draft()) })
        val before = due().single()
        assertEquals(by, operative.uid, before.second)
        assertEquals(by, DeadlineSave.Saved(id), site.withReminders { it.reschedule(site.session, site.job, site.read().single(), MOVED, "Weather", "") })
        val after = due()
        assertEquals("$by: the old line", site.who == manager, before in after)
        assertEquals("$by: one for the new day", listOf(operative.uid), (after - before).map { it.second })
        // Opened again, by either: no line more, and none back.
        site.openPage()
        assertEquals(by, after.toSet(), due().toSet())
    }

    /** The deadline notices of [type] naming [job], by id, read as the admin, who may read them all. */
    private suspend fun noticesOn(job: DeadlineJob, type: String = "deadline_assigned"): List<Pair<String, JsonObject>> =
        admin.db.collection("organizations/${rig().org}/notifications").whereEqualTo("type", type).get().await().documents
            .map { it.id to FirestoreJson.document(it.data) }.filter { job.name in it.second.text("message").orEmpty() }

    /**
     * The app gives an operative no change to make and writes nothing for them: this is the app's check alone.
     * [theServerRefusesAnOperativeToo] is the server's.
     */
    @Test fun anOperativeChangesNothing() = runBlocking<Unit> {
        rig()
        val mine = site(manager)
        val id = newId()
        assertEquals(DeadlineSave.Saved(id), mine.editor.create(mine.session, mine.job, id, draft()))
        val stored = mine.read().single()
        val theirs = Site(operative, rig().session(operative), mine.job)
        val answers = listOf(
            theirs.withNotices { it.create(theirs.session, mine.job, newId(), draft()) },
            theirs.withNotices { it.edit(theirs.session, mine.job, stored, draft("Mine now")) },
            theirs.withNotices { it.reschedule(theirs.session, mine.job, stored, MOVED, "Weather", "") },
            theirs.withNotices { it.progress(theirs.session, mine.job, stored, 75) },
            theirs.withNotices { it.complete(theirs.session, mine.job, stored) },
            theirs.withNotices { it.reopen(theirs.session, mine.job, stored) },
        )
        assertEquals(List(6) { DeadlineSave.NotAllowed }, answers)
        assertEquals("the deadline stands as it was", stored, mine.read().single())
    }

    /** An app that takes an operative for a manager is refused by the security rules (1.183.0, RULEBOOK §16, known issue #605). */
    @Test fun theServerRefusesAnOperativeToo() = runBlocking<Unit> {
        rig()
        val mine = site(manager)
        val id = newId()
        val taken = Site(operative, rig().session(manager).copy(uid = operative.uid), mine.job)
        assertEquals(DeadlineSave.Failed("permission-denied"), taken.editor.create(taken.session, mine.job, newId(), draft()))
        assertEquals(emptyList<DeadlineCopy>(), mine.read())
        assertEquals(DeadlineSave.Saved(id), mine.editor.create(mine.session, mine.job, id, draft()))
        val stored = mine.read().single()
        assertEquals(DeadlineSave.Failed("permission-denied"), taken.editor.progress(taken.session, mine.job, stored, 75))
        assertEquals("the deadline stands as it was", stored, mine.read().single())
    }

    /** Somebody from another company is refused by the server, whatever their app says, and nothing is stored. */
    @Test fun somebodyOutsideTheCompanyIsRefused() = runBlocking<Unit> {
        rig()
        val mine = site(manager)
        val theirs = Site(outsider, rig().session(outsider).copy(organizationId = rig().org), mine.job)
        assertEquals(DeadlineSave.Failed("permission-denied"), theirs.editor.create(theirs.session, mine.job, newId(), draft()))
        assertEquals(emptyList<DeadlineCopy>(), mine.read())
    }
}
