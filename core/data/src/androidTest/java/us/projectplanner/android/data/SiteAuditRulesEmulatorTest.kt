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
 * `siteAudits/{id}` document a manager and an operative create, and that nobody of another company can. Photos go to a fake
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

    /** Submits one audit with one photo as [who] in [session]'s organisation, and gives what it came to. */
    private suspend fun send(who: WriterRulesRig.Person, session: Session, id: String): SiteAuditSendState {
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "site-audit-${UUID.randomUUID()}")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = SiteAuditDraftStore({ folder })
            val sender = SiteAuditSender(
                engine, rig().writer(who.db), FirestoreDocumentReader(who.db), StorageUploader(engine, Photos), { "https://files.test/$it" },
                OfflineGate(engine), MutableStateFlow(true), store, scope, { who.uid },
            )
            val picked = File.createTempFile("photo", ".jpg").apply { writeBytes(byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, 1)) }
            val photo = store.addPhoto(SiteAuditDraftOwner(session), id, "I1", picked)!!
            val draft = SiteAuditDraft(
                id, "Snags", "2026-12-24", "Mia Tester", SiteAuditDraftJob("job-1", "projects", "J-1", "Station Road"), "Plant room",
                listOf(SiteAuditDraftItem("I1", photo, "camera.jpg", takenAtMs = takenAt, place = 0, title = "Loose hinge", location = "Door 3")), nextPlace = 1,
            )
            assertEquals(SiteAuditSubmit.Kept, sender.submit(session, draft))
            return withTimeout(30_000) { sender.states.map { it[id] }.first { it is SiteAuditSendState.Saved || it is SiteAuditSendState.NotSent } }!!
        } finally {
            scope.cancel()
            folder.deleteRecursively()
        }
    }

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
        assertEquals("24 Dec 2026", seen.items.single().takenText)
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
}
