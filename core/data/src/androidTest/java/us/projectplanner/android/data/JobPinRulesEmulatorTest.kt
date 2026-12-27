package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseJobs
import us.projectplanner.android.rulebook.serverErrorReason
import us.projectplanner.android.rulebook.text
import java.util.UUID

/**
 * A job's pin set from the site map ([JobEditor.setPin], parity A44) against **web's real security rules** on the Firebase
 * emulator (`jobUpdateAllowed` in web's `firestore.rules`, read in place), with the app's own writer and the real
 * rulebook, with the company's security switches on: an admin and the job's manager may, an operative and another
 * company may not.
 *
 * Skipped (not failed) when the emulators are not running; to run it, see [DeadlineRulesEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class JobPinRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person
        private lateinit var outsider: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("jobpin")
                r.organisation()
                // The company's security switches on, for this organisation only.
                val on = listOf(r.org)
                r.seed("platformConfig", "app", rigObj("enforcedReadsOrganizationIds" to on, "privatePayOrganizationIds" to on, "operativeOwnLeaveOrganizationIds" to on))
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                operative = r.person("ollie", "operative")
                r.organisation("elsewhere-jobpin", "Elsewhere Ltd")
                outsider = r.person("olga", "admin", "elsewhere-jobpin")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine
    private val noNotices = JobCreatedNotices { NoticeReport(written = 0) }

    private fun path(collection: String, id: String) = "organizations/${rig().org}/$collection/$id"

    /** A stored job with an address and [manager] on it; its id. */
    private fun job(collection: String): String = "job-${UUID.randomUUID().toString().take(8)}".also { id ->
        rig().seed("organizations/${rig().org}/$collection", id, rigObj(
            "jobNumber" to "C1", "siteName" to "Dock Road", "siteAddress" to "Dock Road", "organizationId" to rig().org,
            "managerId" to manager.uid, "managerIds" to listOf(manager.uid), "managerUserIds" to listOf(manager.uid), "isLive" to true,
        ))
    }

    private suspend fun stored(collection: String, id: String): JsonObject = rig().stored(admin.db, path(collection, id))!!

    private suspend fun setPin(who: WriterRulesRig.Person, collection: String, id: String, latitude: Double = 51.4975, longitude: Double = -0.1612): JobSaveOutcome {
        val row = engine.parseJobs(listOf(StoredDocument(id, stored(collection, id))), collection, WriterRulesRig.ZONE)!!.single()
        val editor = JobEditor(engine, rig().writer(who.db), OfflineGate(engine), MutableStateFlow(true), noNotices, CoroutineScope(Dispatchers.Default + SupervisorJob()))
        return editor.setPin(rig().session(who).copy(organizationId = rig().org), row, collection, latitude, longitude)
    }

    @Test fun anAdminAndTheJobsManagerSetAPinAndNothingElseChanges() = runBlocking {
        rig()
        for (who in listOf(admin, manager)) for (collection in listOf("projects", "smallWorks")) {
            val id = job(collection)
            val before = stored(collection, id)
            assertEquals("${who.key} $collection", JobSaveOutcome.Saved, setPin(who, collection, id))
            val after = stored(collection, id)
            assertEquals(listOf("51.4975", "-0.1612", "true"), listOf("latitude", "longitude", "usesMapPinForLocation").map { after[it].toString() })
            assertEquals(who.uid to "android", after.text("updatedBy") to after.text("updatedFrom"))
            assertNotEquals("the server's time", JsonNull, after["updatedAt"] ?: JsonNull)
            assertEquals("the address and managers stay", before, JsonObject(after.filterKeys { it in before }))
            assertEquals(
                setOf("latitude", "longitude", "usesMapPinForLocation", "updatedAt", "updatedBy", "updatedFrom"),
                after.keys - before.keys,
            )
        }
    }

    /** The rulebook's own test of a pin: 0, 0 is not one, so nothing is sent. */
    @Test fun aPlaceThatIsNotAPinWritesNothing() = runBlocking {
        rig()
        val id = job("projects")
        val before = stored("projects", id)
        assertEquals(JobSaveOutcome.NothingChanged, setPin(admin, "projects", id, 0.0, 0.0))
        assertEquals(before, stored("projects", id))
    }

    @Test fun anOperativeAndAnotherCompanyAreRefusedByTheServer() = runBlocking {
        rig()
        // The rulebook's reason for the server's refusal: a write that failed for another reason is not one.
        val refused = engine.serverErrorReason("permission-denied")!!.value!!
        for (who in listOf(operative, outsider)) {
            val id = job("projects")
            val before = stored("projects", id)
            val outcome = setPin(who, "projects", id)
            assertTrue("${who.key}: $outcome", (outcome as? JobSaveOutcome.Failed)?.message.orEmpty().contains(refused))
            assertEquals(before, stored("projects", id))
        }
    }
}
