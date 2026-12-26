package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.VariationCostInput
import us.projectplanner.android.rulebook.VariationTrackerText
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.nextVariationNumber
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.variationCostLineFields
import us.projectplanner.android.rulebook.variationLabourLineFields
import us.projectplanner.android.rulebook.variationMaterialLineFields
import us.projectplanner.android.rulebook.variationParentIdForms
import java.util.UUID

/**
 * Adding, editing and changing the status of a variation (parity A52) against **web's real security rules** on the
 * Firebase emulator (web's `firestore.rules` read in place, never copied): `variations/{id}`, its copy
 * `settings/variationItem_{id}` and the job's log `settings/variations_{jobId}`. Every save goes through the app's own
 * [VariationEditor] and [us.projectplanner.android.data.write.FirestoreWriter] with the real rulebook, with every kind of
 * line, as an admin and as a manager who does not manage the job. The page's own reads are run as a manager with limited jobs.
 *
 * The reads count as much as the writes: `variations/{id}` is read by its own `parentId`, so the rules refuse a read of one
 * that is not there yet, inside a transaction too, and the whole save with it.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.VariationRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class VariationRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var limited: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("variations")
                r.organisation()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                // Sees only the jobs they manage.
                limited = r.person("lee", "manager", extra = rigObj("permissions" to rigObj("projects" to false, "smallWorks" to false)))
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

    /** One person on one new job, as the app holds them. */
    private inner class Site(val who: WriterRulesRig.Person, val session: Session) {
        val job = VariationJob("job-" + UUID.randomUUID().toString().take(8), "projects", "J-1 · Station Road")
        val told = mutableListOf<JsonObject>()
        val editor = VariationEditor(
            engine, rig().writer(who.db), FirestoreDocumentReader(who.db), FirestoreUserDeleteReads(engine, who.db), OfflineGate(engine), MutableStateFlow(true),
            { _, _, row -> told += row },
        )

        suspend fun add(id: String, form: VariationFormInput, existing: List<JsonObject> = emptyList()) =
            editor.add(session, id, job, form, existing, "VO-", 3)

        /** The variation as `variationSaveRow` reads it: what Edit opens on. */
        suspend fun opened(id: String) = (editor.open(session, id) as VariationOpened.Ready).row

        suspend fun variation(id: String) = stored("variations/$id")
        suspend fun copy(id: String) = stored("settings/variationItem_$id")
        suspend fun log() = stored("settings/variations_${job.id}")?.rows("items").orEmpty()

        /** Read as the admin, who may read them all. */
        private suspend fun stored(path: String) = rig().stored(admin.db, "organizations/${rig().org}/$path")
    }

    private fun JsonObject.rows(name: String) = (this[name] as? JsonArray).orEmpty().map { it as JsonObject }

    private suspend fun site(who: WriterRulesRig.Person) = Site(who, rig().session(who))

    private fun newId() = UUID.randomUUID().toString().uppercase()

    /** Every field of the form, its lines made by the rulebook's builders as the screen makes them. */
    private suspend fun form(voNumber: String = "VO-001") = VariationFormInput(
        voNumber = voNumber, heading = "Extra lighting", description = "Asked for by the client.",
        labour = listOf(engine.variationLabourLineFields("L1", "Electrician", 2, 4.0)!!),
        materials = listOf(engine.variationMaterialLineFields("M1", "Cable", "2.5", "m")!!),
        customLines = listOf(engine.variationCostLineFields(VariationCostInput(id = "C1", name = "Skip", description = "Eight yard", quantity = "1", cost = "250"), false)!!),
        subcontractorLines = listOf(engine.variationCostLineFields(VariationCostInput(id = "S1", name = "Acme", subcontractorId = "f1", quoteNumber = "Q-9", quantity = "2", cost = "99.50"), true)!!),
    )

    private fun eachWriter(work: suspend (Site) -> Unit) = runBlocking {
        rig()
        for (who in listOf(admin, manager)) work(site(who))
    }

    @Test fun addIsAcceptedWithItsCopyAndTheJobsLog() = eachWriter { site ->
        val by = site.who.key
        val first = newId()
        assertEquals(by, VariationSave.Saved(first), site.add(first, form()))
        val variation = site.variation(first)!!
        assertEquals(by, listOf("VO-001", "Extra lighting", "open", site.job.id), listOf("voNumber", "heading", "status", "parentId").map { variation.text(it) })
        assertEquals(by, listOf(1, 1, 1, 1), listOf("labour", "materials", "customLines", "subcontractorLines").map { variation.rows(it).size })
        assertEquals("the name the person goes by", variationActorName(engine, site.session), variation.text("createdByName"))
        assertTrue(by, variation.text("createdByName")!!.isNotBlank())
        assertEquals(by, listOf(site.who.uid, "android"), listOf("updatedBy", "updatedFrom").map { variation.text(it) })
        val copy = site.copy(first)!!
        assertEquals(by, "variationItem", copy.text("recordType"))
        assertEquals("$by: the copy holds the whole variation", variation - "updatedAt", copy.filterKeys { it in variation } - "updatedAt")
        assertEquals(by, listOf(first), site.log().map { it.text("id") })

        // The job's log is there now: the second one is an update of it.
        val second = newId()
        assertEquals(by, VariationSave.Saved(second), site.add(second, form("VO-002"), listOf(site.opened(first))))
        assertEquals(by, setOf(first, second), site.log().map { it.text("id") }.toSet())
        assertEquals(by, listOf(first, second), site.told.map { it.text("id") })
    }

    /** iOS `addCustomVariationTrade`: the organisation's own list, by whoever may add a variation. */
    @Test fun aTypedTradeIsAcceptedOnTheOrganisationsList() = eachWriter { site ->
        val by = site.who.key
        val trade = "Trade " + UUID.randomUUID().toString().take(6)
        assertEquals(by, VariationSave.Saved("variationTrades"), site.editor.saveTrade(site.session, trade))
        assertTrue(by, trade in site.editor.savedTrades(site.session)!!)
        assertEquals("$by: there already", VariationSave.Unchanged, site.editor.saveTrade(site.session, trade.uppercase()))
        assertEquals("$by: a standard one", VariationSave.Unchanged, site.editor.saveTrade(site.session, "electrician"))
        assertEquals("$by: listed once", 1, site.editor.savedTrades(site.session)!!.count { it.equals(trade, ignoreCase = true) })
    }

    /** Both opened Add before either saved: the second one's page does not show the first. */
    @Test fun twoPeopleAddingAtOnceNeverGetTheSameNumber() = eachWriter { site ->
        val by = site.who.key
        val first = newId()
        val second = newId()
        assertEquals(by, VariationSave.Saved(first), site.add(first, form()))
        val refused = site.add(second, form(), existing = emptyList())
        assertTrue("$by: $refused", refused is VariationSave.Refused && "VO-001" in refused.message)
        assertNull(by, site.copy(second))
        assertEquals(by, listOf(first), site.log().map { it.text("id") })
        // With another number it goes after the first.
        assertEquals(by, VariationSave.Saved(second), site.add(second, form("VO-002"), existing = emptyList()))
        assertEquals(by, listOf(1, 2), listOf(first, second).map { site.variation(it)!!.siteNumber("sequence")?.toInt() })
    }

    @Test fun addAgainWithTheSameIdIsTheSameVariation() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        assertEquals(by, VariationSave.Saved(id), site.add(id, form()))
        val saved = site.variation(id)
        // The reply was lost: the same Save again writes nothing.
        assertEquals(by, VariationSave.Saved(id), site.add(id, form()))
        assertEquals(by, saved, site.variation(id))
        // And with a heading typed since, only that goes in.
        assertEquals(by, VariationSave.Saved(id), site.add(id, form().copy(heading = "Extra lighting, hall")))
        val now = site.variation(id)!!
        assertEquals(by, "Extra lighting, hall", now.text("heading"))
        assertEquals(by, listOf("VO-001", saved!!.text("createdByUid")), listOf("voNumber", "createdByUid").map { now.text(it) })
        assertEquals(by, "Extra lighting, hall", site.copy(id)!!.text("heading"))
        assertEquals(by, listOf(id to "Extra lighting, hall"), site.log().map { it.text("id") to it.text("heading") })
    }

    /** Known issue #1582: Firestore's own refusal of a document over 1 MiB, and the save without it. */
    @Test fun aFullLogStopsNoVariation() = runBlocking {
        rig()
        val site = site(admin)
        val settings = "organizations/${rig().org}/settings"
        // As full as it can be made to a hundred characters: no room for one more entry.
        fun log(length: Int) = rigObj(
            "parentId" to site.job.id, "parentType" to "project", "organizationId" to rig().org, "updatedAt" to rigObj("__seconds" to 1_796_000_000L),
            "items" to listOf(rigObj("id" to "OLD", "voNumber" to "VO-000", "sequence" to 1, "heading" to "x".repeat(length))),
        )
        assertTrue("a log that fits", (1_048_500 downTo 1_047_000 step 100).any { runCatching { rig().seed(settings, "variations_${site.job.id}", log(it)) }.isSuccess })
        val id = newId()
        val saved = site.add(id, form()) as VariationSave.Saved
        assertEquals(engine.textConstant(VariationTrackerText.COPIES_FAILED_TEXT), saved.copyNote)
        assertEquals("VO-001", site.variation(id)!!.text("voNumber"))
        assertEquals("VO-001", site.copy(id)!!.text("voNumber"))
        assertEquals("the log as it was", listOf("OLD"), site.log().map { it.text("id") })
        // Its number is in no log, and still not given again.
        val refused = site.add(newId(), form())
        assertTrue("$refused", refused is VariationSave.Refused && "VO-001" in refused.message)
        assertEquals(saved, site.editor.setStatus(site.session, id, "submitted"))
        assertEquals("submitted", site.variation(id)!!.text("status"))
    }

    @Test fun anEditIsAcceptedOnAllThree() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        assertEquals(by, VariationSave.Saved(id), site.add(id, form()))
        val changed = form().copy(heading = "Extra double socket", description = "By the door.", materials = emptyList())
        assertEquals(by, VariationSave.Saved(id), site.editor.edit(site.session, site.opened(id), changed))
        for (document in listOf(site.variation(id)!!, site.copy(id)!!, site.log().single())) {
            assertEquals(by, listOf("Extra double socket", "By the door."), listOf("heading", "description").map { document.text(it) })
            assertTrue(by, document.rows("materials").isEmpty())
            assertEquals("$by: the rest as it was", listOf(1, 1, 1), listOf("labour", "customLines", "subcontractorLines").map { document.rows(it).size })
        }
    }

    @Test fun everyStatusIsAcceptedOnAllThree() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        assertEquals(by, VariationSave.Saved(id), site.add(id, form()))
        for ((index, status) in listOf("submitted", "closed", "open").withIndex()) {
            assertEquals("$by $status", VariationSave.Saved(id), site.editor.setStatus(site.session, id, status))
            for (document in listOf(site.variation(id)!!, site.copy(id)!!, site.log().single())) {
                assertEquals("$by $status", status, document.text("status"))
                assertEquals("$by $status", status != "open", document.flag("voNumberLocked"))
                assertEquals("$by $status", index + 2, document.rows("statusHistory").size)
            }
        }
    }

    /** One saved before `variations/{id}` existed (known issue #511): the rules refuse the read, and take the document whole. */
    @Test fun aVariationOnlyInItsCopiesIsEditedAndGetsItsOwnDocument() = eachWriter { site ->
        val by = site.who.key
        val id = newId()
        val org = "organizations/${rig().org}"
        assertEquals(by, VariationSave.Saved(id), site.add(id, form()))
        val before = site.variation(id)!!
        rig().remove("$org/variations", id)
        val opened = (site.editor.open(site.session, id, site.job.id) as VariationOpened.Ready).row
        assertEquals(by, VariationSave.Saved(id), site.editor.edit(site.session, opened, form().copy(heading = "Extra double socket")))
        val now = site.variation(id)!!
        assertEquals(by, "Extra double socket", now.text("heading"))
        assertEquals("$by: all of it", emptySet<String>(), before.keys - now.keys)
        for (document in listOf(now, site.copy(id)!!, site.log().single())) {
            assertEquals(by, listOf("Extra double socket", before.text("voNumber"), before.text("createdByUid")), listOf("heading", "voNumber", "createdByUid").map { document.text(it) })
        }

        // Only in the job's log now: a status gives it its document and its own copy back.
        rig().remove("$org/variations", id)
        rig().remove("$org/settings", "variationItem_$id")
        assertEquals(by, VariationSave.Saved(id), site.editor.setStatus(site.session, id, "submitted", site.job.id))
        for (document in listOf(site.variation(id)!!, site.copy(id)!!, site.log().single())) {
            assertEquals(by, listOf("submitted", "Extra double socket", site.job.id), listOf("status", "heading", "parentId").map { document.text(it) })
        }

        // In none of them: nothing is made.
        rig().remove("$org/variations", id)
        rig().remove("$org/settings", "variationItem_$id")
        rig().remove("$org/settings", "variations_${site.job.id}")
        assertTrue(by, site.editor.setStatus(site.session, id, "closed", site.job.id) is VariationSave.Failed)
        assertNull(by, site.copy(id))
        assertTrue(by, site.log().isEmpty())
    }

    // MARK: - The Tracker

    /** The page's changes for [site], as `VariationTrackerViewModel` makes them; [managesJob] is what the page worked out. */
    private inner class Tracker(val site: Site, val managesJob: Boolean) {
        val renumbered = mutableListOf<VariationJob>()
        private val notices = object : VariationNotices {
            override fun added(session: Session, job: VariationJob, row: JsonObject) = Unit
            override fun renumbered(session: Session, job: VariationJob) { renumbered += job }
        }
        val saves = VariationRenumbering(engine, rig().writer(site.who.db), FirestoreUserDeleteReads(engine, site.who.db), notices, site.session)

        suspend fun base(vararg ids: String) = VariationTrackerBase(site.job, ids.map { site.opened(it) }, engine.taskViewerRole(site.session.user)!!, managesJob)
        suspend fun stored() = rig().stored(admin.db, "organizations/${rig().org}/variationTrackers/${site.job.id}")
    }

    /** A job in Firestore run by [who], and two open variations on it. */
    private suspend fun trackedJob(who: WriterRulesRig.Person, managesJob: Boolean = true): Triple<Tracker, String, String> {
        val site = site(who)
        val managers = if (managesJob) listOf(who.uid) else listOf("someone-else")
        rig().seed("organizations/${rig().org}/projects", site.job.id, rigObj("jobNumber" to "J-1", "siteName" to "Station Road", "managerIds" to managers))
        val first = newId()
        val second = newId()
        assertEquals(VariationSave.Saved(first), site.add(first, form()))
        assertEquals(VariationSave.Saved(second), site.add(second, form("VO-002"), listOf(site.opened(first))))
        return Triple(Tracker(site, managesJob), first, second)
    }

    @Test fun aNewOrderIsAcceptedForAnAdminAndTheJobsManager() = runBlocking {
        rig()
        for (who in listOf(admin, manager)) {
            val (tracker, first, second) = trackedJob(who)
            val saved = tracker.saves.saveOrder(tracker.base(first, second), listOf(second, first))
            assertTrue("${who.key}: $saved", saved is TrackerChange.Saved)
            for ((id, number) in listOf(second to "VO-001", first to "VO-002")) {
                for (document in listOf(tracker.site.variation(id)!!, tracker.site.copy(id)!!, tracker.site.log().first { it.text("id") == id })) {
                    assertEquals(who.key, number, document.text("voNumber"))
                    assertEquals(who.key, 1, document.rows("numberHistory").size)
                }
            }
            assertEquals(who.key, listOf(who.uid, "android"), listOf("updatedBy", "updatedFrom").map { tracker.site.variation(first)!!.text(it) })
            assertEquals(who.key, listOf(tracker.site.job), tracker.renumbered)
        }
    }

    /** Every variation, its copy, the log and the tracker in one transaction, each checked by the rules against the job. */
    @Test fun aManagerMovesTwelveVariationsAtOnce() = runBlocking {
        rig()
        val (tracker, first, second) = trackedJob(manager)
        val ids = mutableListOf(first, second)
        for (n in 3..12) {
            val id = newId()
            assertEquals(VariationSave.Saved(id), tracker.site.add(id, form("VO-%03d".format(java.util.Locale.ROOT, n)), ids.map { tracker.site.opened(it) }))
            ids += id
        }
        val saved = tracker.saves.saveOrder(tracker.base(*ids.toTypedArray()), ids.reversed())
        assertTrue("$saved", saved is TrackerChange.Saved)
        val numbers = (1..12).map { "VO-%03d".format(java.util.Locale.ROOT, it) }
        assertEquals(numbers, ids.reversed().map { tracker.site.variation(it)!!.text("voNumber") })
        assertEquals(numbers, ids.reversed().map { tracker.site.copy(it)!!.text("voNumber") })
        val log = tracker.site.log().associate { it.text("id") to it.text("voNumber") }
        assertEquals(numbers, ids.reversed().map { log[it] })
    }

    /**
     * The page as a manager who sees only the jobs they manage opens it, with private pay off and on (on, the rules
     * refuse a manager the list of settings copies): every variation, never "Last updated", and Add works.
     */
    @Test fun aManagerWithLimitedJobsReadsTheListAndAddsToIt() = runBlocking {
        rig()
        try {
            for (privatePay in listOf(false, true)) {
                rig().seed("platformConfig", "app", rigObj("privatePayOrganizationIds" to if (privatePay) listOf(rig().org) else emptyList<String>()))
                val (tracker, first, second) = trackedJob(limited)
                val site = tracker.site
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val listener = FirestorePlannedListener(limited.db)
                    val org = OrganizationData(engine, listener, site.session, MutableStateFlow(null), flowOf(listOf("2026-12-08")), scope)
                    val states = VariationsData(engine, org, listener, site.session, site.job.id, "projects", scope).page
                    var last: SiteState<VariationsPage>? = null
                    val page = withTimeoutOrNull(30_000) {
                        states.onEach { last = it }.first { it is SiteState.Ready && !it.offline && it.value.variations.size == 2 } as SiteState.Ready
                    }?.value
                    assertTrue("private pay $privatePay: $last", page != null)
                    assertEquals(listOf(first, second), page!!.variations.map { it.id })
                    val next = engine.nextVariationNumber(page.exportRows, page.numberPrefix, page.numberPadding)!!
                    assertEquals("VO-003", next)
                    val third = newId()
                    assertEquals("private pay $privatePay", VariationSave.Saved(third), site.add(third, form(next), page.exportRows))
                } finally {
                    scope.cancel()
                }
            }
        } finally {
            rig().seed("platformConfig", "app", rigObj())
        }
    }

    @Test fun aNewNumberIsAcceptedWithAndWithoutATrackerDocument() = runBlocking {
        rig()
        for (who in listOf(admin, manager)) {
            val (tracker, first, second) = trackedJob(who)
            assertNull(who.key, tracker.stored())
            assertTrue(who.key, tracker.saves.changeNumber(tracker.base(first, second), second, "7", confirmed = false) is TrackerChange.Saved)
            assertEquals(who.key, "VO-007", tracker.site.variation(second)!!.text("voNumber"))
            assertEquals("${who.key}: the job has a tracker document now", tracker.site.job.parentType, tracker.stored()!!.text("parentType"))
            assertTrue(who.key, tracker.saves.changeNumber(tracker.base(first, second), first, "8", confirmed = false) is TrackerChange.Saved)
            for (document in listOf(tracker.site.variation(first)!!, tracker.site.copy(first)!!, tracker.site.log().first { it.text("id") == first })) {
                assertEquals(who.key, "VO-008", document.text("voNumber"))
            }
        }
    }

    /** Stored by an older iPhone build under the job's other id form: web's rules let the app read it, and its number counts. */
    @Test fun oneStoredUnderTheJobsOldIdFormIsFoundAndItsNumberCounts() = runBlocking {
        rig()
        for (who in listOf(admin, manager)) {
            val (tracker, first, second) = trackedJob(who)
            val old = engine.variationParentIdForms(tracker.site.job.id)!!.last()
            assertTrue(who.key, old != tracker.site.job.id)
            rig().seed(
                "organizations/${rig().org}/variations", newId(),
                rigObj("parentId" to old, "parentType" to tracker.site.job.parentType, "voNumber" to "VO-009", "sequence" to 9, "status" to "open", "heading" to "Old", "isDeleted" to false),
            )
            val refused = tracker.saves.changeNumber(tracker.base(first, second), second, "9", confirmed = false)
            assertTrue("${who.key}: $refused", refused is TrackerChange.NotSaved && "VO-009" in refused.message)
            assertEquals(who.key, "VO-002", tracker.site.variation(second)!!.text("voNumber"))
        }
    }

    @Test fun anOldLockOnAnOpenVariationIsClearedFirst() = runBlocking {
        rig()
        for (who in listOf(admin, manager)) {
            val (tracker, first, second) = trackedJob(who)
            admin.db.document("organizations/${rig().org}/variations/$first").update("voNumberLocked", true).await()
            assertTrue(who.key, tracker.saves.changeNumber(tracker.base(first, second), first, "8", confirmed = false) is TrackerChange.Saved)
            assertEquals(who.key, "VO-008", tracker.site.variation(first)!!.text("voNumber"))
            assertEquals(who.key, false, tracker.site.variation(first)!!.flag("voNumberLocked"))
        }
    }

    /** The page would not offer it; were it wrong, web's rules still refuse a manager who does not run the job. */
    @Test fun aManagerOfAnotherJobIsRefusedByWebsRules() = runBlocking {
        rig()
        val (tracker, first, second) = trackedJob(manager, managesJob = false)
        val claims = tracker.base(first, second).copy(managesJob = true)
        for (refused in listOf(tracker.saves.saveOrder(claims, listOf(second, first)), tracker.saves.changeNumber(claims, first, "8", confirmed = false))) {
            assertTrue("$refused", refused is TrackerChange.NotSaved)
        }
        assertEquals(listOf("VO-001", "VO-002"), listOf(first, second).map { tracker.site.variation(it)!!.text("voNumber") })
        assertNull(tracker.stored())
        assertTrue(tracker.renumbered.isEmpty())
    }

    @Test fun anOperativeIsRefusedAndNothingIsWritten() = runBlocking {
        rig()
        val site = site(operative)
        val id = newId()
        val result = site.add(id, form())
        assertTrue("$result", result is VariationSave.Failed)
        // One transaction, all or none. (The rules refuse even the admin a read of a variation that is not there.)
        assertNull(site.copy(id))
        assertTrue(site.log().isEmpty())
        assertTrue(site.told.isEmpty())
    }
}
