package us.projectplanner.android.data

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.firestore.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import us.projectplanner.android.data.EmulatorSignIn.step
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/**
 * The material catalogue editor (parity A50) against **web's real security rules** on the Firebase emulator (owner
 * answer Q7: web's `firestore.rules` read in place, never copied). New item, Edit and Remove go through the app's own
 * [MaterialCatalogueEditor], [FirestoreWriter] and [FirestoreWriteSink] with the real rulebook; only the server is the
 * emulator. Web `firestore.rules` `materialCatalogue`: create, update and delete for `orgAdminEither` (claim `E`).
 *
 * Skipped (not failed) when the emulators are not running, so the CI emulator job and an ordinary
 * `connectedDebugAndroidTest` pass without them. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.MaterialCatalogueEmulatorTest`. The
 * phone emulator reaches the Mac as 10.0.2.2. `demo-` projects never touch a real Firebase project.
 *
 * Runs with `runBlocking`, not `runTest`: the writer's wait must be real time, not the test's virtual clock.
 *
 * Each person's claims are the rulebook's own `authClaimsForPerson` (§16) for the same `users` document the editor asks
 * `canManageMaterialCatalogue` about, signed in with the Auth emulator's unsigned custom token, so the rules see what
 * production would.
 */
@RunWith(AndroidJUnit4::class)
class MaterialCatalogueEmulatorTest {
    private companion object {
        const val HOST = "10.0.2.2"
        const val PROJECT = "demo-pp-rules"
        const val APP = "materialCatalogueRules"
        /** Firestore's code for a security rules refusal. */
        const val DENIED = "permission-denied"
        val org = "org-catalogue-" + UUID.randomUUID().toString().take(8)

        fun reachable(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 500) }
        }.isSuccess
    }

    private val adminDocument = JsonObject(
        mapOf(
            "organizationId" to JsonPrimitive(org),
            "role" to JsonPrimitive("admin"),
            "permissionLevel" to JsonPrimitive("admin"),
            "permissions" to JsonObject(mapOf("adminAccess" to JsonPrimitive(true))),
        ),
    )
    private val managerDocument = JsonObject(
        mapOf("organizationId" to JsonPrimitive(org), "role" to JsonPrimitive("manager"), "manager" to JsonPrimitive(true)),
    )

    private val cable = CatalogueItemInput(name = "Cable", orderUnit = "Drum", contentAmount = "50", contentMeasure = "m")

    /** The emulator app, or the test is skipped when the emulators are not running. */
    private fun firebase(): Pair<FirebaseAuth, FirebaseFirestore> {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", reachable(8080) && reachable(9099))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val existing = FirebaseApp.getApps(context).firstOrNull { it.name == APP }
        val app = existing ?: FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("demo-api-key").build(),
            APP,
        )
        val auth = FirebaseAuth.getInstance(app)
        val db = FirebaseFirestore.getInstance(app)
        if (existing == null) {
            auth.useEmulator(HOST, 9099)
            db.useEmulator(HOST, 8080)
            db.firestoreSettings = FirebaseFirestoreSettings.Builder().setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
        }
        return auth to db
    }

    /** Signs in a new person whose `users` document is [user]; returns the [Session] the editor gets. */
    private suspend fun signIn(auth: FirebaseAuth, user: JsonObject): Session {
        val uid = "catalogue-" + UUID.randomUUID().toString().take(8)
        val input = JsonObject(
            mapOf(
                "uid" to JsonPrimitive(uid),
                "user" to user,
                "organizations" to JsonObject(mapOf(org to JsonObject(mapOf("name" to JsonPrimitive("Catalogue rules"))))),
                "memberships" to JsonObject(emptyMap()),
            ),
        )
        val answer = TestEngine.engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
        EmulatorSignIn.signIn(auth, uid) { it.signInWithCustomToken(unsignedToken(uid, answer["claims"] as JsonObject)) }
        return Session(
            uid = uid,
            email = null,
            organizationId = org,
            organizationName = "Catalogue rules",
            timeZone = "Europe/London",
            permissionLevel = (user["permissionLevel"] as? JsonPrimitive)?.content ?: "manager",
            user = JsonObject(emptyMap()),
            userDocument = user,
        )
    }

    /** The Auth emulator accepts an unsigned custom token (`alg: none`); a real project never does. */
    private fun unsignedToken(uid: String, claims: JsonObject): String {
        fun part(json: String) = Base64.encodeToString(json.toByteArray(), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val now = System.currentTimeMillis() / 1000
        val payload = JsonObject(
            mapOf(
                "aud" to JsonPrimitive("https://identitytoolkit.googleapis.com/google.identity.identitytoolkit.v1.IdentityToolkit"),
                "iat" to JsonPrimitive(now),
                "exp" to JsonPrimitive(now + 3600),
                "uid" to JsonPrimitive(uid),
                "claims" to claims,
            ),
        )
        return part("""{"alg":"none","typ":"JWT"}""") + "." + part(payload.toString()) + "."
    }

    private fun writer(db: FirebaseFirestore) = FirestoreWriter(TestEngine.engine, FirestoreWriteSink(db), PendingWrites())

    private fun editor(db: FirebaseFirestore, id: String) =
        MaterialCatalogueEditor(TestEngine.engine, writer(db), FirestoreDocumentReader(db), MutableStateFlow(true), newId = { id })

    private suspend fun stored(db: FirebaseFirestore, id: String) =
        step("reading catalogue item $id") { db.document("organizations/$org/materialCatalogue/$id").get(Source.SERVER).await() }

    @Test fun anAdminCreatesEditsAndRemovesAnItem() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val s = signIn(auth, adminDocument)
        val id = UUID.randomUUID().toString()
        val e = editor(db, id)

        assertEquals(CatalogueSave.Saved, step("the admin creating the item") { e.create(s, cable, catalogue = emptyList()) })
        val created = stored(db, id)
        assertEquals("Cable", created.getString("name"))
        assertEquals(50L, created.getLong("contentAmount"))
        assertEquals("Drum", created.getString("defaultUnit"))
        assertEquals("android", created.getString("updatedFrom"))
        assertEquals(s.uid, created.getString("updatedBy"))
        assertEquals(s.uid, created.getString("createdByUserId"))
        assertNotNull(created.getTimestamp("createdAt"))
        assertNotNull(created.getTimestamp("updatedAt"))

        assertEquals(CatalogueSave.Saved, step("the admin renaming the item") { e.update(s, id, cable.copy(name = "Cable 2.5mm"), opened = cable) })
        assertEquals("Cable 2.5mm", stored(db, id).getString("name"))
        val renamed = cable.copy(name = "Cable 2.5mm")
        assertEquals(CatalogueSave.NothingToSave, step("the admin saving no change") { e.update(s, id, renamed, opened = renamed) })

        assertEquals(CatalogueSave.Saved, step("the admin removing the item") { e.delete(s, id) })
        assertFalse(stored(db, id).exists())

        // An edit after the remove is refused with the rulebook's words and never re-creates the item.
        assertEquals(
            CatalogueSave.Failed("This was deleted on another device."),
            step("the admin editing the removed item") { e.update(s, id, cable.copy(name = "Again"), opened = cable) },
        )
        assertFalse(stored(db, id).exists())
    }

    @Test fun theRulesRefuseAManager() = runBlocking<Unit> {
        val (auth, db) = firebase()
        // Made by an admin first, so there is something to change.
        val admin = signIn(auth, adminDocument)
        val id = UUID.randomUUID().toString()
        assertEquals(CatalogueSave.Saved, step("the admin creating the item") { editor(db, id).create(admin, cable, catalogue = emptyList()) })

        val manager = signIn(auth, managerDocument)
        // The app asks the rulebook first (`canManageMaterialCatalogue`) and writes nothing.
        assertEquals(CatalogueSave.NotAllowed, step("the manager's edit") { editor(db, id).update(manager, id, cable.copy(name = "X"), cable) })
        assertEquals(CatalogueSave.NotAllowed, step("the manager's remove") { editor(db, id).delete(manager, id) })
        // Past the app, the server refuses the same writes.
        val w = writer(db)
        val fields = JsonObject(mapOf("name" to JsonPrimitive("X")))
        val base = "organizations/$org/materialCatalogue/"
        val create = step("the manager's create past the app") { w.create(base + UUID.randomUUID(), fields, manager.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null) }
        assertEquals("create: $create", DENIED, (create as? WriteResult.Failed)?.code)
        val update = step("the manager's update past the app") { w.update(base + id, RulebookWrite(fields), manager.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null) }
        assertEquals("update: $update", DENIED, (update as? WriteResult.Failed)?.code)
        val delete = step("the manager's delete past the app") { w.transaction(manager.uid, SyncWriteTrigger.USER_ACTION) { delete(base + id) } }
        assertEquals("delete: $delete", DENIED, (delete as? TransactionResult.Failed)?.code)
        val kept = stored(db, id)
        assertTrue("the item is still there", kept.exists())
        assertEquals("Cable", kept.getString("name"))
    }
}
