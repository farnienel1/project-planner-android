package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.parseSiteAudits
import us.projectplanner.android.rulebook.StoredDocument

/**
 * A new site audit on a job ([SiteAuditSender], parity A53) against **web's real security rules** on the Firebase emulator
 * (web's `firestore.rules` read in place, never copied), with the app's own writer and the real rulebook: the
 * `siteAudits/{id}` document a manager and an operative create and change, and that nobody of another company can. Photos go to a fake
 * store: the Storage emulator is not part of this rig (`storage.rules` `siteAudits/{allPaths}`: photos of the organisation's
 * own members, up to 10 MB).
 *
 * Skipped (not failed) when the emulators are not running: see [DeadlineRulesEmulatorTest] for the two commands.
 */
@RunWith(AndroidJUnit4::class)
class SiteAuditRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person
        private lateinit var outsider: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("site-audits")
                r.organisation()
                // The security switches on for this company, as in production.
                r.seed("platformConfig", "app", rigObj(*listOf("enforcedReads", "privatePay", "operativeOwnLeave").map { "${it}OrganizationIds" to listOf(r.org) }.toTypedArray()))
                manager = r.person("mia", "manager")
                operative = r.person("ollie", "operative")
                r.organisation("elsewhere-site-audits", "Elsewhere Ltd")
                outsider = r.person("olga", "manager", "elsewhere-site-audits")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine
    private val takenAt = 1_798_106_400_000L // 24 Dec 2026, 10:00 in London

    private object Photos : ObjectStore {
        override suspend fun put(path: String, file: File, contentType: String) = Unit
        override suspend fun delete(path: String) = Unit
    }

    /** [work] with the sender of [who]. */
    private suspend fun <T> sending(who: WriterRulesRig.Person, work: suspend (SiteAuditSender) -> T): T {
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "site-audit-${UUID.randomUUID()}")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            return work(
                SiteAuditSender(
                    engine, rig().writer(who.db), FirestoreDocumentReader(who.db), StorageUploader(engine, Photos), { "https://files.test/$it" },
                    OfflineGate(engine), MutableStateFlow(true), SiteAuditDraftStore({ folder }), scope, { who.uid },
                ),
            )
        } finally {
            scope.cancel()
            folder.deleteRecursively()
        }
    }

    /** A photo picked for [folder], in the sender's store. */
    private suspend fun SiteAuditSender.photo(session: Session, folder: String): String {
        val picked = File.createTempFile("photo", ".jpg").apply { writeBytes(byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, 1)) }
        return store.addPhoto(SiteAuditDraftOwner(session), folder, UUID.randomUUID().toString(), picked)!!
    }

    /** Submits one audit with one photo as [who] in [session]'s organisation, and gives what it came to. */
    private suspend fun send(who: WriterRulesRig.Person, session: Session, id: String, visible: Boolean = true): SiteAuditSendState = sending(who) { sender ->
        val draft = SiteAuditDraft(
            id, "Snags", "2026-12-24", "Mia Tester", SiteAuditDraftJob("job-1", "projects", "J-1", "Station Road"), "Plant room",
            listOf(SiteAuditDraftItem("I1", sender.photo(session, id), "camera.jpg", takenAtMs = takenAt, place = 0, title = "Loose hinge", location = "Door 3")), nextPlace = 1,
            visibleToOperatives = visible,
        )
        assertEquals(SiteAuditSubmit.Kept, sender.submit(session, draft))
        withTimeout(30_000) { sender.states.map { it[id] }.first { it is SiteAuditSendState.Saved || it is SiteAuditSendState.NotSent } }!!
    }

    /** Opens the saved audit [id] as [who] and saves [change] of it. */
    private suspend fun change(who: WriterRulesRig.Person, session: Session, id: String, change: suspend (SiteAuditSender, SiteAuditDraft) -> SiteAuditDraft): SiteAuditSubmit = sending(who) { sender ->
        val opened = (sender.openSaved(session, id, "projects") as SiteAuditOpened.Ready).draft
        withTimeout(30_000) { sender.change(session, opened, change(sender, opened.copy(id = "form-$id"))) }
    }

    private fun items(stored: JsonObject) = (stored["items"] as JsonArray).map { it as JsonObject }

    @Test fun aManagersAuditIsSavedAsBothAppsReadIt() = runBlocking {
        val r = rig()
        val id = SiteAuditSender.newId()
        assertEquals(SiteAuditSendState.Saved, send(manager, r.session(manager), id))
        val stored = r.stored(operative.db, SiteAuditSender.path(r.org, id))!!
        assertEquals("job-1" to "J-1", stored.text("projectId") to stored.text("projectJobNumber"))
        assertEquals(manager.uid to "android", stored.text("createdByUserId") to stored.text("updatedFrom"))
        val read = engine.parseSiteAudits(listOf(StoredDocument(id, stored)), WriterRulesRig.ZONE)!!.single()
        assertEquals("2026-12-24", read.text("dayKey"))
        assertEquals("Snags", read.text("type"))
        val item = (read["items"] as JsonArray).single() as JsonObject
        assertEquals("Loose hinge", item.text("title"))
        assertTrue(item.text("imageURL")!!.contains("/siteAudits/"))
        val seen = siteAuditViews(engine, listOf(read), WriterRulesRig.ZONE)!!.single()
        assertEquals("24 Dec 2026, 10:00", seen.items.single().takenText)
        assertTrue(seen.reference, seen.reference.startsWith("SA-J-1-"))
        // Sent again (the first answer lost): the saved one stands.
        assertEquals(SiteAuditSendState.Saved, send(manager, r.session(manager), id))
        assertEquals(stored, r.stored(operative.db, SiteAuditSender.path(r.org, id)))
    }

    /** The rules let any member of the organisation add one; who is offered it is `canOpenSiteAudit` (the Site audit toggle). */
    @Test fun anOperativeWithTheToggleMayAddOne() = runBlocking {
        val r = rig()
        val session = r.session(operative)
        val allowed = JsonObject(operative.document + ("permissions" to rigObj("operativeMode" to true, "siteAudit" to true)))
        val id = SiteAuditSender.newId()
        assertEquals(SiteAuditSendState.Saved, send(operative, session.copy(userDocument = allowed), id))
        assertEquals(operative.uid, r.stored(manager.db, SiteAuditSender.path(r.org, id))!!.text("createdByUserId"))
    }

    @Test fun nobodyOfAnotherCompanyCanAddOneHere() = runBlocking {
        val r = rig()
        val id = SiteAuditSender.newId()
        val result = send(outsider, r.session(outsider).copy(organizationId = r.org), id)
        assertTrue("got $result", result is SiteAuditSendState.NotSent && !result.rulesUnavailable)
        assertEquals(null, r.stored(manager.db, SiteAuditSender.path(r.org, id)))
    }

    /** P701: only an admin's or manager's "off" is stored; the rules refuse an operative's hidden audit, so they never send one. */
    @Test fun aHiddenAudit() = runBlocking {
        val r = rig()
        for ((who, stored) in listOf(manager to false, operative to true)) {
            val id = SiteAuditSender.newId()
            val session = r.session(who).let { if (who === operative) it.copy(userDocument = JsonObject(it.userDocument + ("permissions" to rigObj("operativeMode" to true, "siteAudit" to true)))) else it }
            assertEquals(SiteAuditSendState.Saved, send(who, session, id, visible = false))
            assertEquals(JsonPrimitive(stored), r.stored(manager.db, SiteAuditSender.path(r.org, id))!!["visibleToOperatives"])
        }
    }

    /** P702: details, an item's words, a new photo and a deleted one, over the stored audit; every other field stays as it was. */
    @Test fun aSavedAuditIsChanged() = runBlocking {
        val r = rig()
        val id = SiteAuditSender.newId()
        val session = r.session(manager)
        assertEquals(SiteAuditSendState.Saved, send(manager, session, id))
        val path = SiteAuditSender.path(r.org, id)
        val before = r.stored(manager.db, path)!!

        assertEquals(SiteAuditSubmit.Saved, change(manager, session, id) { _, draft -> draft })
        assertEquals("nothing changed writes nothing", before, r.stored(manager.db, path))

        val added = SiteAuditDraftItem("I2", "", "camera.jpg", takenAtMs = takenAt, place = 1, title = "Wet floor")
        val saved = change(manager, session, id) { sender, draft ->
            assertEquals(listOf("Plant room", "2026-12-24", "Mia Tester"), listOf(draft.customTitle, draft.date, draft.authorName))
            draft.copy(
                type = "General", date = "2026-12-23", visibleToOperatives = false,
                items = listOf(draft.items.single().copy(comments = "Tightened"), added.copy(photo = sender.photo(session, draft.id))), nextPlace = 2,
            )
        }
        assertEquals(SiteAuditSubmit.Saved, saved)
        val after = r.stored(manager.db, path)!!
        val changed = setOf("type", "date", "visibleToOperatives", "items", "updatedAt")
        assertEquals(JsonObject(before - changed), JsonObject(after - changed))
        assertEquals("General", after.text("type"))
        assertEquals(JsonPrimitive(false), after["visibleToOperatives"])
        assertEquals("2026-12-23", engine.parseSiteAudits(listOf(StoredDocument(id, after)), WriterRulesRig.ZONE)!!.single().text("dayKey"))
        assertEquals(JsonObject(items(before).single() + ("comments" to JsonPrimitive("Tightened"))), items(after)[0])
        assertEquals("Wet floor", items(after)[1].text("title"))
        assertTrue(items(after)[1].text("imageURL")!!.contains(id))

        assertEquals(SiteAuditSubmit.Saved, change(manager, session, id) { _, draft -> draft.copy(items = draft.items.drop(1)) })
        assertEquals(listOf("I2"), items(r.stored(manager.db, path)!!).map { it.text("id") })
    }

    /** Its author may change it, a colleague who is an operative may not even open it; the rules agree. */
    @Test fun anOperativeChangesOnlyTheirOwn() = runBlocking {
        val r = rig()
        val session = r.session(operative).let { it.copy(userDocument = JsonObject(it.userDocument + ("permissions" to rigObj("operativeMode" to true, "siteAudit" to true)))) }
        val own = SiteAuditSender.newId()
        assertEquals(SiteAuditSendState.Saved, send(operative, session, own))
        assertEquals(SiteAuditSubmit.Saved, change(operative, session, own) { _, draft -> draft.copy(customTitle = "Roof", visibleToOperatives = false) })
        val stored = r.stored(manager.db, SiteAuditSender.path(r.org, own))!!
        assertEquals("Roof" to JsonPrimitive(true), stored.text("customTitle") to stored["visibleToOperatives"])
        assertEquals(operative.uid, stored.text("createdByUserId"))

        val theirs = SiteAuditSender.newId()
        assertEquals(SiteAuditSendState.Saved, send(manager, r.session(manager), theirs))
        assertEquals(SiteAuditOpened.NotAllowed, sending(operative) { it.openSaved(session, theirs, "projects") })
    }
}
