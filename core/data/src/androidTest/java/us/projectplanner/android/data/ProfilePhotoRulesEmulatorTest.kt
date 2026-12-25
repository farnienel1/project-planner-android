package us.projectplanner.android.data

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Somebody else's profile photo (Edit user, parity A56) against **web's real security rules** on the Firebase emulators
 * (as [HealthSafetyUploadRulesEmulatorTest]; [OwnAccountRulesEmulatorTest] says how to run them): `storage.rules`
 * `organizations/{org}/userProfiles/{uid}/profile.jpg` and `firestore.rules` `users/{uid}`, through the app's own
 * [ProfilePhotoSaver] with the real rulebook. Who the page offers it to ([mayReplaceProfilePhoto]) is who the rules let.
 * Skipped (not failed) when the emulators are not running.
 */
@RunWith(AndroidJUnit4::class)
class ProfilePhotoRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        /** A manager with the Operatives permission, and the operative they look after. */
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var olly: WriterRulesRig.Person

        private val storageUp: Boolean
            get() = runCatching { Socket().use { it.connect(InetSocketAddress(WriterRulesRig.HOST, 9199), 500) } }.isSuccess

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp || !storageUp) return
            runBlocking {
                val r = WriterRulesRig("photo")
                r.organisation()
                r.securitySwitchesOn()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager", extra = rigObj("operatives" to true))
                olly = r.person("olly", "operative", extra = rigObj("assignedManagerUserId" to manager.uid, "assignedManagerUserIds" to listOf(manager.uid)))
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine

    private fun saver(who: WriterRulesRig.Person): ProfilePhotoSaver {
        val storage = FirebaseStorage.getInstance(who.db.app, "gs://${WriterRulesRig.PROJECT}.appspot.com")
        // A second call for the same person: the emulator is already set.
        runCatching { storage.useEmulator(WriterRulesRig.HOST, 9199) }
        val store = object : ObjectStore {
            override suspend fun put(path: String, file: File, contentType: String) {
                storage.reference.child(path).putFile(Uri.fromFile(file), StorageMetadata.Builder().setContentType(contentType).build()).await()
            }
            override suspend fun delete(path: String) {
                storage.reference.child(path).delete().await()
            }
        }
        return ProfilePhotoSaver(
            engine, rig().writer(who.db), StorageUploader(engine, store),
            FileLinks { storage.reference.child(it).downloadUrl.await().toString() }, OfflineGate(engine), MutableStateFlow(true),
        )
    }

    private fun jpeg(): File {
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val picture = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        return File.createTempFile("photo", ".jpg", folder).apply { outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 80, it) } }
    }

    private val ollysPhoto get() = PhotoOwner(olly.uid, homeOrganizationOf(olly.document), "Olly")

    private suspend fun offered(who: WriterRulesRig.Person): Boolean? =
        mayReplaceProfilePhoto(engine, rig().session(who), olly.uid, engine.taskViewerRole(who.document)!!, System.currentTimeMillis())

    private suspend fun stored() = rig().stored(admin.db, "users/${olly.uid}")!!

    @Test fun anAdminChangesAnOperativesPhoto() = runBlocking<Unit> {
        rig()
        assertEquals(true, offered(admin))
        assertEquals(ProfilePhotoOutcome.Saved, saver(admin).save(rig().session(admin), jpeg(), ollysPhoto))
        val first = stored()
        assertTrue("the photo opens at its link", first.text("profilePhotoURL")!!.startsWith("http"))
        assertEquals(listOf(admin.uid, "android"), listOf(first.text("updatedBy"), first.text("updatedFrom")))
        assertEquals("the rest of their record is as it was", "Olly", first.text("firstName"))
        // A second one takes its place.
        assertEquals(ProfilePhotoOutcome.Saved, saver(admin).save(rig().session(admin), jpeg(), ollysPhoto))
    }

    /** The iPhone shows this manager the camera and the server then refuses the photo; Android does not offer it (P779). */
    @Test fun aManagerWithOperativesIsNotOfferedItAndIsRefused() = runBlocking<Unit> {
        rig()
        val before = stored().text("profilePhotoURL")
        assertEquals(false, offered(manager))
        val outcome = saver(manager).save(rig().session(manager), jpeg(), ollysPhoto)
        assertTrue("$outcome", outcome is ProfilePhotoOutcome.Failed)
        assertEquals(before, stored().text("profilePhotoURL"))
        // The document's own rule says the same: `profilePhotoURL` is not on the list of what they may change.
        val write = runCatching { manager.db.document("users/${olly.uid}").update("profilePhotoURL", "https://example.test/x.jpg").await() }
        assertTrue(write.isFailure)
    }
}
