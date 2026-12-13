package us.projectplanner.android.data

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import us.projectplanner.android.data.EmulatorSignIn.step
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.personalSiteAuditWriteFields
import us.projectplanner.android.rulebook.siteAuditPhotoObjectPath
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID

/**
 * Create Personal Site Audit (parity A53, wave 7 slice 1) against **web's real security rules** on the Firebase
 * emulators: web's `firestore.rules` (`personalSiteAudits/{auditId}`: the owner only, listed keys, `jobName` 1–200,
 * a day key, 1–100 items, write metadata) and `storage.rules` (`organizations/{orgId}/personalSiteAudits/{ownerId}/…`:
 * the owner only, photos only, 10 MB, delete within the undo window), read in place (owner answer Q7). The audit is
 * saved end to end by the app's own [PersonalSiteAuditEditor] ([StorageUploader] + [FirestoreWriter]); a refused case
 * changes one field of the document `personalSiteAuditWriteFields` built, so it is the rule that refuses it.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth,storage --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.PersonalSiteAuditEmulatorTest`.
 *
 * The "after the undo window" delete waits 15½ minutes, so it runs only when asked: add
 * `-Pandroid.testInstrumentationRunnerArguments.personalAuditUndoWindow=wait` to the command above.
 *
 * The people's `users` documents and the organisation are written straight into the Firestore emulator with its
 * owner bypass (`Authorization: Bearer owner`), as a seed; every write under test goes through the rules.
 */
@RunWith(AndroidJUnit4::class)
class PersonalSiteAuditEmulatorTest {
    private companion object {
        const val HOST = "10.0.2.2"
        const val PROJECT = "demo-pp-rules"
        const val APP = "personalSiteAuditRules"
        const val DENIED = "permission-denied"
        const val ZONE = "Europe/London"
        val org = "org-paudit-" + UUID.randomUUID().toString().take(8)
        var seeded = false

        fun reachable(port: Int): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress(HOST, port), 500) } }.isSuccess
    }

    private val engine get() = TestEngine.engine

    private class Person(val uid: String, val document: JsonObject)

    private class Rig(val auth: FirebaseAuth, val db: FirebaseFirestore, val storage: FirebaseStorage)

    private fun firebase(): Rig {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", reachable(8080) && reachable(9099) && reachable(9199))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val existing = FirebaseApp.getApps(context).firstOrNull { it.name == APP }
        val app = existing ?: FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("demo-api-key")
                .setStorageBucket("$PROJECT.appspot.com").build(),
            APP,
        )
        val auth = FirebaseAuth.getInstance(app)
        val db = FirebaseFirestore.getInstance(app)
        val storage = FirebaseStorage.getInstance(app)
        if (existing == null) {
            auth.useEmulator(HOST, 9099)
            db.useEmulator(HOST, 8080)
            storage.useEmulator(HOST, 9199)
            db.firestoreSettings = FirebaseFirestoreSettings.Builder().setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
        }
        return Rig(auth, db, storage)
    }

    private fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to json(v) })
    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map(::json))
        else -> error("bad $v")
    }

    // MARK: - Seeding (emulator owner bypass)

    private fun restValue(v: JsonElement): JsonObject = when (v) {
        JsonNull -> obj("nullValue" to JsonNull)
        is JsonPrimitive -> when {
            v.isString -> obj("stringValue" to v.content)
            v.booleanOrNull != null -> obj("booleanValue" to v.booleanOrNull)
            v.longOrNull != null -> obj("integerValue" to v.longOrNull.toString())
            else -> obj("doubleValue" to v.doubleOrNull)
        }
        is JsonArray -> obj("arrayValue" to obj("values" to JsonArray(v.map(::restValue))))
        is JsonObject -> obj("mapValue" to obj("fields" to JsonObject(v.mapValues { restValue(it.value) })))
    }

    private fun seed(collection: String, id: String, data: JsonObject) {
        val url = URL("http://$HOST:8080/v1/projects/$PROJECT/databases/(default)/documents/$collection?documentId=$id")
        EmulatorSignIn.rest("seeding $collection/$id", url) { connection ->
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer owner")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(obj("fields" to JsonObject(data.mapValues { restValue(it.value) })).toString().toByteArray()) }
            assertTrue("seed $collection/$id: ${connection.responseCode}", connection.responseCode in 200..299)
        }
    }

    private fun person(): Person {
        val uid = "op-" + UUID.randomUUID().toString().take(8)
        val document = obj(
            "organizationId" to org, "email" to "$uid@example.test", "firstName" to "Op", "surname" to uid,
            "isActive" to true, "role" to "operative", "permissionLevel" to "operative",
        )
        seed("users", uid, document)
        return Person(uid, document)
    }

    private suspend fun signIn(auth: FirebaseAuth, who: Person) {
        val input = obj("uid" to who.uid, "user" to who.document, "organizations" to obj(org to obj("name" to "Audit rules")), "memberships" to obj())
        val answer = engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
        EmulatorSignIn.signIn(auth, who.uid) { it.signInWithCustomToken(unsignedToken(who.uid, answer["claims"] as JsonObject)) }
    }

    private fun unsignedToken(uid: String, claims: JsonObject): String {
        fun part(json: String) = Base64.encodeToString(json.toByteArray(), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val now = System.currentTimeMillis() / 1000
        val payload = obj(
            "aud" to "https://identitytoolkit.googleapis.com/google.identity.identitytoolkit.v1.IdentityToolkit",
            "iat" to now, "exp" to now + 3600, "uid" to uid, "claims" to claims,
        )
        return part("""{"alg":"none","typ":"JWT"}""") + "." + part(payload.toString()) + "."
    }

    private fun writer(db: FirebaseFirestore) = FirestoreWriter(engine, FirestoreWriteSink(db), PendingWrites())

    private class EmulatorStore(private val storage: FirebaseStorage) : ObjectStore {
        override suspend fun put(path: String, file: java.io.File, contentType: String) {
            step("uploading $path") { storage.reference.child(path).putFile(android.net.Uri.fromFile(file), StorageMetadata.Builder().setContentType(contentType).build()).await() }
        }
        override suspend fun delete(path: String) {
            step("deleting $path") { storage.reference.child(path).delete().await() }
        }
    }

    private fun session(who: Person) = Session(who.uid, "${who.uid}@example.test", org, "Audit rules", ZONE, "operative", who.document, who.document)

    /** The editors' `afterwards` scopes this test made, cancelled when it ends (see [cancelScopes]). */
    private val scopes = java.util.concurrent.ConcurrentLinkedQueue<CoroutineScope>()

    /** Each editor's late clean-ups stop with the test, so none runs on into the next one. */
    @After fun cancelScopes() {
        scopes.forEach { it.cancel() }
    }

    private fun editor(rig: Rig) = PersonalSiteAuditEditor(
        engine, writer(rig.db), StorageUploader(engine, EmulatorStore(rig.storage)), OfflineGate(engine), MutableStateFlow(true),
        afterwards = afterwardsScope().also { scopes += it },
    )

    private val jpeg = byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, 1)

    private fun file(bytes: ByteArray): java.io.File {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        return java.io.File.createTempFile("audit", ".jpg", dir).apply { writeBytes(bytes) }
    }

    private fun setup(): Pair<Rig, Person> {
        val rig = firebase()
        if (!seeded) {
            seed("organizations", org, obj("name" to "Audit rules"))
            seeded = true
        }
        return rig to person()
    }

    private fun code(result: WriteResult): String? = (result as? WriteResult.Failed)?.code

    private fun Throwable?.denied(): Boolean =
        (this as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED

    /** A valid document built by the rulebook for [who], with one photo path in their folder (not uploaded). */
    private suspend fun fields(who: Person, auditId: String): JsonObject {
        val path = engine.siteAuditPhotoObjectPath("personal", org, who.uid, auditId, System.currentTimeMillis(), 0, "jpg")!!.value!!
        val draft = obj(
            "jobNumber" to "J-1", "jobName" to "Shop", "type" to "", "customTitle" to "", "date" to "2026-12-11", "authorName" to "Op",
            "items" to listOf(obj("id" to "p1", "title" to "Door", "location" to "", "comments" to "", "imagePath" to path, "takenAtMs" to System.currentTimeMillis())),
        )
        return engine.personalSiteAuditWriteFields(who.uid, draft, org)!!.value!!
    }

    private suspend fun create(rig: Rig, who: Person, id: String, fields: JsonObject): WriteResult =
        step("${who.uid} creating audit $id") {
            writer(rig.db).create("organizations/$org/personalSiteAudits/$id", fields, who.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("createdAt"), wait = null)
        }

    // MARK: - Firestore

    @Test fun theOwnersAuditIsSavedEndToEndAndOnlyTheyCanReadIt() = runBlocking<Unit> {
        val (rig, me) = setup()
        val other = person()
        signIn(rig.auth, me)
        val draft = PersonalAuditDraft(
            jobNumber = "J-1", jobName = "Shop", date = "2026-12-11", authorName = "Op",
            photos = listOf(PersonalAuditPhoto("p1", UploadSource(file(jpeg), "camera.jpg", null, photo = true), "Door", "Front", "", System.currentTimeMillis())),
        )
        val outcome = step("the owner saving the audit") { editor(rig).save(session(me), draft) }
        assertTrue("saved: $outcome", outcome is PersonalAuditOutcome.Saved)
        val id = (outcome as PersonalAuditOutcome.Saved).id
        val stored = step("the owner reading the audit") { rig.db.document("organizations/$org/personalSiteAudits/$id").get().await() }
        assertEquals("General", stored.getString("type"))
        assertTrue(stored.getTimestamp("createdAt") != null)
        // Its photo is in the owner's folder and readable by them.
        @Suppress("UNCHECKED_CAST")
        val photo = ((stored.get("items") as List<Map<String, Any?>>).single()["imagePath"] as String)
        assertTrue(photo.startsWith("organizations/$org/personalSiteAudits/${me.uid}/$id/${me.uid}_"))
        assertEquals(jpeg.size, step("the owner reading the photo") { rig.storage.reference.child(photo).getBytes(1024).await() }.size)
        // Another member: the document and the photo are refused.
        signIn(rig.auth, other)
        assertTrue(step("another member reading the audit") { runCatching { rig.db.document("organizations/$org/personalSiteAudits/$id").get().await() }.exceptionOrNull() }.denied())
        assertTrue(step("another member reading the photo") { refused { rig.storage.reference.child(photo).getBytes(1024).await() } })
    }

    @Test fun anAuditForSomeoneElseIsRefused() = runBlocking<Unit> {
        val (rig, me) = setup()
        val other = person()
        signIn(rig.auth, me)
        val id = UUID.randomUUID().toString()
        val forOther = JsonObject(fields(me, id) + ("ownerUserId" to JsonPrimitive(other.uid)))
        assertEquals(DENIED, code(create(rig, me, id, forOther)))
    }

    @Test fun anAuditWithNoJobNameIsRefused() = runBlocking<Unit> {
        val (rig, me) = setup()
        signIn(rig.auth, me)
        val id = UUID.randomUUID().toString()
        assertEquals(DENIED, code(create(rig, me, id, JsonObject(fields(me, id) - "jobName"))))
        assertEquals(DENIED, code(create(rig, me, id, JsonObject(fields(me, id) + ("jobName" to JsonPrimitive(""))))))
    }

    @Test fun anAuditWith101ItemsIsRefusedAnd100Accepted() = runBlocking<Unit> {
        val (rig, me) = setup()
        signIn(rig.auth, me)
        val id = UUID.randomUUID().toString()
        val valid = fields(me, id)
        val item = (valid["items"] as JsonArray).single()
        assertEquals(DENIED, code(create(rig, me, id, JsonObject(valid + ("items" to JsonArray(List(101) { item }))))))
        assertEquals(WriteResult.Saved, create(rig, me, id, JsonObject(valid + ("items" to JsonArray(List(100) { item })))))
    }

    @Test fun anUnlistedKeyIsRefused() = runBlocking<Unit> {
        val (rig, me) = setup()
        signIn(rig.auth, me)
        val id = UUID.randomUUID().toString()
        assertEquals(DENIED, code(create(rig, me, id, JsonObject(fields(me, id) + ("projectId" to JsonPrimitive("p1"))))))
    }

    // MARK: - Storage

    private suspend fun refused(block: suspend () -> Unit): Boolean = try {
        block()
        false
    } catch (e: StorageException) {
        e.errorCode == StorageException.ERROR_NOT_AUTHORIZED
    }

    private suspend fun putRaw(rig: Rig, path: String, bytes: ByteArray, type: String): Boolean = step("uploading $path straight to Storage") {
        // A time-out is not a refusal: it is rethrown, so the step fails rather than this answering false.
        runCatching { rig.storage.reference.child(path).putBytes(bytes, StorageMetadata.Builder().setContentType(type).build()).await() }
            .onFailure { if (it is CancellationException) throw it }.isSuccess
    }

    @Test fun storageTakesOnlyTheOwnersPhotos() = runBlocking<Unit> {
        val (rig, me) = setup()
        val other = person()
        signIn(rig.auth, me)
        val audit = UUID.randomUUID().toString()
        val own = "organizations/$org/personalSiteAudits/${me.uid}/$audit/${me.uid}_${System.currentTimeMillis()}"
        assertTrue(putRaw(rig, "$own.jpg", jpeg, "image/jpeg"))
        // A PDF in the audit folder (`isPhoto`), an 11 MB photo and someone else's folder are refused.
        assertTrue(!putRaw(rig, "$own-a.pdf", "%PDF-1.4".toByteArray(), "application/pdf"))
        assertTrue(!putRaw(rig, "$own-b.jpg", ByteArray(11 * 1024 * 1024).also { jpeg.copyInto(it) }, "image/jpeg"))
        assertTrue(!putRaw(rig, "organizations/$org/personalSiteAudits/${other.uid}/$audit/${me.uid}_1.jpg", jpeg, "image/jpeg"))
        // The owner may delete it inside the undo window; another member may not.
        val second = "$own-c.jpg"
        assertTrue(putRaw(rig, second, jpeg, "image/jpeg"))
        signIn(rig.auth, other)
        assertTrue(step("another member's delete") { refused { rig.storage.reference.child(second).delete().await() } })
        signIn(rig.auth, me)
        step("the owner's delete") { rig.storage.reference.child("$own.jpg").delete().await() }
    }

    @Test fun theOwnerMayNotDeleteAfterTheUndoWindow() = runBlocking<Unit> {
        val wait = InstrumentationRegistry.getArguments().getString("personalAuditUndoWindow") == "wait"
        assumeTrue("Waits 15½ minutes: run with -Pandroid.testInstrumentationRunnerArguments.personalAuditUndoWindow=wait", wait)
        val (rig, me) = setup()
        signIn(rig.auth, me)
        val path = "organizations/$org/personalSiteAudits/${me.uid}/${UUID.randomUUID()}/${me.uid}_${System.currentTimeMillis()}.jpg"
        assertTrue(putRaw(rig, path, jpeg, "image/jpeg"))
        Thread.sleep(15L * 60_000 + 30_000)
        signIn(rig.auth, me)
        assertTrue("the owner's delete after the undo window must be refused", step("the owner's late delete") { refused { rig.storage.reference.child(path).delete().await() } })
    }
}
