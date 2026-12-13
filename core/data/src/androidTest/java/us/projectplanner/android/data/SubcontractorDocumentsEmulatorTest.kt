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
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CancellationException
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.parseSubcontractorDocuments
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID

/**
 * A sub contractor's Insurance and RAMS documents (parity A46, wave 6 slice 4a) against **web's real security rules** on
 * the Firebase emulators: `firestore.rules` `subcontractors/{id}` (`subDocsWrite`, lines 1982–2009) and `storage.rules`
 * `organizations/{orgId}/subcontractors/{id}/documents/{file}` (`staffLike`, line 270), read in place (owner answer Q7).
 * The happy path goes through the app's own [SubcontractorDocumentEditor] (rulebook builders, one transaction, server
 * `updatedAt`); each refused case changes one thing of a valid write, so it is the rule that refuses it.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac): in the `project-planner-web`
 * folder `firebase emulators:start --only firestore,auth,storage --project demo-pp-rules`; then, in this repo,
 * `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.SubcontractorDocumentsEmulatorTest`.
 *
 * People, the organisation and the firms are seeded straight into the Firestore emulator with its owner bypass
 * (`Authorization: Bearer owner`); every write under test goes through the rules.
 */
@RunWith(AndroidJUnit4::class)
class SubcontractorDocumentsEmulatorTest {
    private companion object {
        const val HOST = "10.0.2.2"
        const val PROJECT = "demo-pp-rules"
        const val APP = "subcontractorDocumentRules"
        const val DENIED = "permission-denied"
        val org = "org-subdocs-" + UUID.randomUUID().toString().take(8)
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

    private fun person(role: String, extra: Map<String, Any?> = emptyMap()): Person {
        val uid = "$role-" + UUID.randomUUID().toString().take(8)
        val base = mutableMapOf<String, Any?>(
            "organizationId" to org, "email" to "$uid@example.test", "firstName" to role.replaceFirstChar(Char::uppercase), "surname" to uid, "isActive" to true,
        )
        when (role) {
            "admin" -> base += mapOf("role" to "admin", "permissionLevel" to "admin", "permissions" to obj("adminAccess" to true))
            "manager" -> base += mapOf("role" to "manager", "manager" to true, "permissionLevel" to "manager")
            else -> base += mapOf("role" to "operative", "permissionLevel" to "operative")
        }
        base += extra
        val document = JsonObject(base.mapValues { json(it.value) })
        seed("users", uid, document)
        return Person(uid, document)
    }

    private suspend fun signIn(auth: FirebaseAuth, who: Person) {
        val input = obj("uid" to who.uid, "user" to who.document, "organizations" to obj(org to obj("name" to "Sub docs")), "memberships" to obj())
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

    private fun code(result: WriteResult): String? = (result as? WriteResult.Failed)?.code

    private fun setup(): Rig {
        val rig = firebase()
        if (!seeded) {
            seed("organizations", org, obj("name" to "Sub docs"))
            seeded = true
        }
        return rig
    }

    /** A firm seeded with [rams] RAMS entries, each a file of [uploader]. */
    private fun firm(rams: Int = 0, uploader: String = "seed"): String {
        val id = "firm-" + UUID.randomUUID().toString().take(8)
        val list = (1..rams).map { entry(id, uploader, it.toLong()) }
        seed("organizations/$org/subcontractors", id, obj("name" to "Acme", "subcontractorType" to "Electrical", "documents" to obj("insurance" to listOf<Any>(), "rams" to list)))
        return id
    }

    private fun entry(firm: String, uploader: String, ms: Long): JsonObject = obj(
        "id" to "e$ms", "path" to "organizations/$org/subcontractors/$firm/documents/${uploader}_$ms.pdf", "name" to "Doc $ms.pdf",
        "contentType" to "application/pdf", "sizeBytes" to 10, "uploadedAtMs" to ms, "uploadedBy" to uploader, "expiresOn" to null,
    )

    /** One list written as the editor writes it: the field path, write metadata, server `updatedAt`. */
    private suspend fun writeList(rig: Rig, who: Person, firm: String, kind: String, list: List<JsonObject>, other: Pair<String, List<JsonObject>>? = null): WriteResult {
        val set = buildMap<String, JsonElement> {
            put("documents.$kind", JsonArray(list))
            other?.let { (k, l) -> put("documents.$k", JsonArray(l)) }
        }
        return step("${who.uid} writing $firm's $kind list") {
            writer(rig.db).update("organizations/$org/subcontractors/$firm", RulebookWrite(JsonObject(set)), who.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null)
        }
    }

    private fun session(who: Person) = Session(who.uid, null, org, "Sub docs", "Europe/London", "admin", obj("id" to who.uid), who.document)

    private class EmulatorStore(private val storage: FirebaseStorage) : ObjectStore {
        override suspend fun put(path: String, file: java.io.File, contentType: String) {
            step("uploading $path") { storage.reference.child(path).putFile(android.net.Uri.fromFile(file), StorageMetadata.Builder().setContentType(contentType).build()).await() }
        }
        override suspend fun delete(path: String) {
            step("deleting $path") { storage.reference.child(path).delete().await() }
        }
    }

    private val pdfBytes = "%PDF-1.4\n%âã\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".toByteArray()

    private fun file(bytes: ByteArray): java.io.File {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        return java.io.File.createTempFile("subdoc", ".pdf", dir).apply { writeBytes(bytes) }
    }

    private suspend fun putRaw(rig: Rig, path: String): Boolean = step("uploading $path straight to Storage") {
        // A time-out is not a refusal: it is rethrown, so the step fails rather than this answering false.
        runCatching { rig.storage.reference.child(path).putBytes(pdfBytes, StorageMetadata.Builder().setContentType("application/pdf").build()).await() }
            .onFailure { if (it is CancellationException) throw it }.isSuccess
    }

    // MARK: - Through the app's editor

    @Test fun anAdminUploadsReDatesAndRemovesThroughTheEditor() = runBlocking<Unit> {
        val rig = setup()
        val admin = person("admin")
        val id = firm()
        signIn(rig.auth, admin)
        val editor = SubcontractorDocumentEditor(
            engine, writer(rig.db), FirestoreDocumentReader(rig.db), StorageUploader(engine, EmulatorStore(rig.storage)),
            OfflineGate(engine), MutableStateFlow(true),
        )
        val me = session(admin)
        assertEquals(DocumentOutcome.Saved, step("the admin uploading a document") { editor.upload(me, id, "insurance", UploadSource(file(pdfBytes), "Cover.pdf", "application/pdf", false), "Cover.pdf", "2027-01-01") })
        val path = "organizations/$org/subcontractors/$id"
        suspend fun read() = step("reading firm $id") { rig.db.document(path).get().await() }
        var stored = FirestoreJson.document(read().data)
        val doc = engine.parseSubcontractorDocuments(id, stored, org)!!["insurance"]!!.single()
        assertEquals("Cover.pdf", doc.name)
        assertEquals("2027-01-01", doc.expiresOn)
        assertEquals(DocumentOutcome.Saved, step("the admin clearing the expiry") { editor.setExpiry(me, id, "insurance", doc.id, null) })
        stored = FirestoreJson.document(read().data)
        assertEquals(null, engine.parseSubcontractorDocuments(id, stored, org)!!["insurance"]!!.single().expiresOn)
        // An admin may delete the file: removed from the list and from Storage.
        assertEquals(DocumentOutcome.Saved, step("the admin removing the document") { editor.remove(me, id, "insurance", doc) })
        stored = FirestoreJson.document(read().data)
        assertTrue(engine.parseSubcontractorDocuments(id, stored, org)!!["insurance"]!!.isEmpty())
    }

    // MARK: - Firestore (subDocsWrite)

    @Test fun anEntryUploadedBySomeoneElseIsRefused() = runBlocking<Unit> {
        val rig = setup()
        val admin = person("admin")
        val id = firm()
        signIn(rig.auth, admin)
        assertEquals(DENIED, code(writeList(rig, admin, id, "insurance", listOf(entry(id, "someone-else", 1)))))
        assertEquals(WriteResult.Saved, writeList(rig, admin, id, "insurance", listOf(entry(id, admin.uid, 1))))
    }

    @Test fun twoDocumentsChangedInOneWriteAreRefused() = runBlocking<Unit> {
        val rig = setup()
        val admin = person("admin")
        val id = firm()
        signIn(rig.auth, admin)
        assertEquals(DENIED, code(writeList(rig, admin, id, "insurance", listOf(entry(id, admin.uid, 1), entry(id, admin.uid, 2)))))
        assertEquals(DENIED, code(writeList(rig, admin, id, "insurance", listOf(entry(id, admin.uid, 1)), "rams" to listOf(entry(id, admin.uid, 2)))))
    }

    @Test fun theTwentyFirstDocumentIsRefused() = runBlocking<Unit> {
        val rig = setup()
        val admin = person("admin")
        val id = firm(rams = 20, uploader = admin.uid)
        signIn(rig.auth, admin)
        val twenty = (1..20).map { entry(id, admin.uid, it.toLong()) }
        assertEquals(DENIED, code(writeList(rig, admin, id, "rams", twenty + entry(id, admin.uid, 21))))
    }

    @Test fun aManagerNeedsTheSubContractorsPermission() = runBlocking<Unit> {
        val rig = setup()
        val without = person("manager")
        val with = person("manager", mapOf("subContractors" to true))
        val id = firm()
        signIn(rig.auth, without)
        assertEquals(DENIED, code(writeList(rig, without, id, "insurance", listOf(entry(id, without.uid, 1)))))
        signIn(rig.auth, with)
        assertEquals(WriteResult.Saved, writeList(rig, with, id, "insurance", listOf(entry(id, with.uid, 1))))
    }

    @Test fun aManagerMayNotDeleteAFirm() = runBlocking<Unit> {
        val rig = setup()
        val manager = person("manager", mapOf("subContractors" to true))
        val id = firm()
        signIn(rig.auth, manager)
        val error = step("the manager deleting the firm") { runCatching { rig.db.document("organizations/$org/subcontractors/$id").delete().await() }.exceptionOrNull() }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, (error as? FirebaseFirestoreException)?.code)
    }

    // MARK: - Storage (staffLike)

    @Test fun storageTakesStaffUploadsOnly() = runBlocking<Unit> {
        val rig = setup()
        val operative = person("operative")
        // Operative mode stored as the rulebook writes it (`accountTypeChangeWrites`: top level and `permissions.{key}`).
        // storage.rules `isOperativeHere` reads only the top-level flag, so a document with `permissions.operativeMode`
        // alone uploads here while Firestore (`plainOperative`) and the rulebook read it as operative: a web proposal
        // (docs/HANDOVER.md, firebase-rules-tests), not an Android write.
        val modeManager = person("manager", mapOf("subContractors" to true, "operativeMode" to true, "permissions" to obj("operativeMode" to true)))
        val manager = person("manager", mapOf("subContractors" to true))
        val id = firm()
        val folder = "organizations/$org/subcontractors/$id/documents"
        signIn(rig.auth, operative)
        assertTrue("an operative's upload must be refused", !putRaw(rig, "$folder/${operative.uid}_${System.currentTimeMillis()}.pdf"))
        signIn(rig.auth, modeManager)
        assertTrue("a manager in operative mode must be refused", !putRaw(rig, "$folder/${modeManager.uid}_${System.currentTimeMillis()}.pdf"))
        signIn(rig.auth, manager)
        assertTrue("a manager's upload is accepted", putRaw(rig, "$folder/${manager.uid}_${System.currentTimeMillis()}.pdf"))
    }
}
