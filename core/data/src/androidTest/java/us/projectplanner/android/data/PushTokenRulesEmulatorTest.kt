package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.push.PushRegistration
import us.projectplanner.android.data.push.PushRegistrationStatus
import us.projectplanner.android.data.push.PushTokenMemory
import us.projectplanner.android.data.push.PushTokenRegistrar
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites

/**
 * This phone's push token (parity A15, RULEBOOK §13 / P41) against **web's real security rules** on the Firebase
 * emulator, through the app's own [PushTokenRegistrar] and [FirestoreWriter]'s device-owned entry points with the real
 * rulebook:
 *
 * - the save: one transaction merge-setting `pushTokens`, `pushTokenUpdatedAt` and the write metadata (`updatedAt`,
 *   `updatedBy`, `updatedFrom`) on the person's own `users/{uid}`, accepted for an operative, a manager and an admin;
 * - the sign-out removal: an `arrayRemove` of `pushTokens` with the write metadata, accepted for each of them;
 * - the same writes, sent straight to someone else's document by a non-admin (an operative on a colleague's, a manager
 *   on the admin's), are refused. (The writer itself never sends them: it writes only the signed-in uid's document,
 *   `FirestoreWriterDeviceOwnedTest`; here the rules are checked on their own.)
 *
 * Skipped (not failed) when the emulators are not running; see [OwnAccountRulesEmulatorTest] for how to run them.
 */
@RunWith(AndroidJUnit4::class)
class PushTokenRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var me: WriterRulesRig.Person
        private lateinit var colleague: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("push")
                r.organisation()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                me = r.person("ollie", "operative")
                colleague = r.person("pat", "operative")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private class Memory : PushTokenMemory {
        val tokens = mutableMapOf<String, String>()
        override fun lastWrittenToken(uid: String): String? = tokens[uid]
        override fun recordWritten(token: String, uid: String) { tokens[uid] = token }
    }

    /** The app's registrar for [who], signed in on their own Firebase app. */
    private fun registrar(who: WriterRulesRig.Person, token: String): PushTokenRegistrar {
        val signedIn = { FirebaseAuth.getInstance(who.db.app).currentUser?.uid }
        val writer = FirestoreWriter(TestEngine.engine, FirestoreWriteSink(who.db), PendingWrites(), authUid = signedIn)
        return PushTokenRegistrar(
            engine = TestEngine.engine,
            writer = writer,
            memory = Memory(),
            status = PushRegistrationStatus(),
            currentUid = signedIn,
            deviceToken = { token },
        )
    }

    @Test fun eachRoleSavesAndRemovesTheTokenOnTheirOwnDocument() = runBlocking<Unit> {
        rig()
        for (who in listOf(me, manager, admin)) {
            val token = "token-${who.key}-${rig().run}"
            val registrar = registrar(who, token)
            assertEquals(who.key, PushRegistration.Saved, registrar.register(token))
            val saved = who.db.document("users/${who.uid}").get().await()
            @Suppress("UNCHECKED_CAST")
            assertTrue(who.key, token in (saved.get("pushTokens") as List<String>))
            assertTrue(who.key, saved.get("pushTokenUpdatedAt") is Timestamp)
            assertTrue(who.key, saved.get("updatedAt") is Timestamp)
            assertEquals(who.key, who.uid, saved.getString("updatedBy"))
            assertEquals(who.key, "android", saved.getString("updatedFrom"))

            // The same token again writes nothing (the list is already right).
            assertEquals(who.key, PushRegistration.Unchanged, registrar.register(token))

            registrar.removeBeforeSignOut(who.uid)
            val removed = who.db.document("users/${who.uid}").get().await()
            @Suppress("UNCHECKED_CAST")
            assertFalse(who.key, token in ((removed.get("pushTokens") as? List<String>) ?: emptyList()))
            assertEquals(who.key, who.uid, removed.getString("updatedBy"))
        }
    }

    @Test fun aNonAdminCannotWriteSomeoneElsesTokens() = runBlocking<Unit> {
        rig()
        for ((who, target) in listOf(colleague to me, manager to admin)) {
            val ref = who.db.document("users/${target.uid}")
            val metadata = mapOf("updatedAt" to FieldValue.serverTimestamp(), "updatedBy" to who.uid, "updatedFrom" to "android")
            expectDenied("${who.key} set-merge") {
                ref.set(mapOf("pushTokens" to listOf("intruder"), "pushTokenUpdatedAt" to Timestamp.now()) + metadata, SetOptions.merge()).await()
            }
            expectDenied("${who.key} arrayRemove") {
                ref.update(mapOf<String, Any>("pushTokens" to FieldValue.arrayRemove("x")) + metadata).await()
            }
        }
    }

    private suspend fun expectDenied(what: String, write: suspend () -> Unit) {
        try {
            write()
            fail("$what was accepted")
        } catch (e: FirebaseFirestoreException) {
            assertEquals(what, FirebaseFirestoreException.Code.PERMISSION_DENIED, e.code)
        }
    }
}
