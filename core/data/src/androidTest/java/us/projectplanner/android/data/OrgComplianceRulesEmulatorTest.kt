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
import com.google.firebase.firestore.SetOptions
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import us.projectplanner.android.data.EmulatorSignIn.step
import kotlinx.coroutines.tasks.await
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
import us.projectplanner.android.rulebook.OrgComplianceDetails
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID

/**
 * Insurance & accreditations writes (parity A47, wave 6 slice 3) against **web's real security rules** on the Firebase
 * emulators: `firestore.rules` `orgCompliance/{docId}` (admins with organisation access; keys only `documents`,
 * `updatedAt`, `updatedBy`, `updatedFrom`) and `storage.rules` `organizations/{orgId}/compliance/{fileName}`. Every save
 * goes through the app's own [ComplianceEditor] (rulebook builders, one transaction, [StorageUploader]).
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth,storage --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.OrgComplianceRulesEmulatorTest`.
 *
 * The people and the organisation are seeded with the Firestore emulator's owner bypass; every write under test goes
 * through the rules.
 */
@RunWith(AndroidJUnit4::class)
class OrgComplianceRulesEmulatorTest {
    private companion object {
        const val HOST = "10.0.2.2"
        const val PROJECT = "demo-pp-rules"
        const val APP = "orgComplianceRules"
        const val ZONE = "Europe/London"

        fun reachable(port: Int): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress(HOST, port), 500) } }.isSuccess
    }

    private val engine get() = TestEngine.engine

    private class Person(val uid: String, val document: JsonObject)

    private class Rig(val auth: FirebaseAuth, val db: FirebaseFirestore, val storage: FirebaseStorage)

    /** One Firebase app (its own signed-in person); [name] gives a second writer its own app. */
    private fun firebase(name: String = APP): Rig {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", reachable(8080) && reachable(9099) && reachable(9199))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val existing = FirebaseApp.getApps(context).firstOrNull { it.name == name }
        val app = existing ?: FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("demo-api-key")
                .setStorageBucket("$PROJECT.appspot.com").build(),
            name,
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

    /** Creates `collection/id` with [data] (Firestore emulator REST `createDocument`, owner bypass). */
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

    private fun person(org: String, role: String): Person {
        val uid = "$role-" + UUID.randomUUID().toString().take(8)
        val base = mutableMapOf<String, Any?>(
            "organizationId" to org, "email" to "$uid@example.test", "firstName" to role.replaceFirstChar(Char::uppercase), "surname" to uid,
            "isActive" to true, "employmentType" to "paye",
        )
        when (role) {
            "admin" -> base += mapOf("role" to "admin", "permissionLevel" to "admin", "permissions" to obj("adminAccess" to true))
            else -> base += mapOf("role" to "manager", "manager" to true, "permissionLevel" to "manager")
        }
        val document = JsonObject(base.mapValues { json(it.value) })
        seed("users", uid, document)
        return Person(uid, document)
    }

    private suspend fun signIn(auth: FirebaseAuth, org: String, who: Person) {
        val input = obj("uid" to who.uid, "user" to who.document, "organizations" to obj(org to obj("name" to "Compliance rules")), "memberships" to obj())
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

    private class EmulatorStore(private val storage: FirebaseStorage) : ObjectStore {
        override suspend fun put(path: String, file: java.io.File, contentType: String) {
            step("uploading $path") { storage.reference.child(path).putFile(android.net.Uri.fromFile(file), StorageMetadata.Builder().setContentType(contentType).build()).await() }
        }
        override suspend fun delete(path: String) {
            step("deleting $path") { storage.reference.child(path).delete().await() }
        }
    }

    private val pdf = "%PDF-1.4\n%test\n".toByteArray()

    private fun source(name: String = "certificate.pdf"): UploadSource {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = java.io.File.createTempFile("compliance", ".pdf", dir).apply { writeBytes(pdf) }
        return UploadSource(file, name, "application/pdf", false)
    }

    private suspend fun session(org: String, who: Person, level: String): Session = Session(
        who.uid, null, org, "Compliance rules", ZONE, level, JsonObject(engine.parseUserDocument(who.uid, who.document, null, ZONE)!!), who.document,
    )

    private fun editor(rig: Rig, nowMs: () -> Long = System::currentTimeMillis) = ComplianceEditor(
        engine,
        FirestoreWriter(engine, FirestoreWriteSink(rig.db), PendingWrites()),
        FirestoreDocumentReader(rig.db),
        StorageUploader(engine, EmulatorStore(rig.storage)),
        OfflineGate(engine),
        MutableStateFlow(true),
        nowMs = nowMs,
    )

    private fun details(title: String) = OrgComplianceDetails("public_liability", title, "Aviva", "P-1", "10000000", "2030-03-31")

    /** A fresh organisation per test, so each starts with no stored document. */
    private fun newOrg(): String = ("org-comp-" + UUID.randomUUID().toString().take(8)).also { seed("organizations", it, obj("name" to "Compliance rules")) }

    @Suppress("UNCHECKED_CAST")
    private suspend fun stored(rig: Rig, org: String, section: String = "insurance"): List<Map<String, Any?>> {
        val snap = step("reading $org's compliance documents") { rig.db.document("organizations/$org/orgCompliance/documents").get(com.google.firebase.firestore.Source.SERVER).await() }
        val documents = snap.get("documents") as? Map<String, Any?> ?: return emptyList()
        return documents[section] as? List<Map<String, Any?>> ?: emptyList()
    }

    @Test fun anAdminAddsEditsReplacesAndRemoves() = runBlocking<Unit> {
        val rig = firebase()
        val org = newOrg()
        val admin = person(org, "admin")
        signIn(rig.auth, org, admin)
        val me = session(org, admin, "admin")
        val editor = editor(rig)

        assertEquals(ComplianceOutcome.Saved, step("the admin adding a document") { editor.add(me, "insurance", details("PL 2030"), source()) })
        val added = stored(rig, org).single()
        val id = added["id"] as String
        val firstPath = added["path"] as String
        assertTrue("stored under the organisation's compliance folder: $firstPath", firstPath.startsWith("organizations/$org/compliance/${admin.uid}_"))

        assertEquals(ComplianceOutcome.Saved, step("the admin editing the document") { editor.update(me, "insurance", id, details("PL 2030 renewed"), opened = details("PL 2030")) })
        assertEquals("PL 2030 renewed", stored(rig, org).single()["title"])

        assertEquals(ComplianceOutcome.Saved, step("the admin replacing the file") { editor.replace(me, "insurance", id, details("PL 2030 renewed"), opened = details("PL 2030 renewed"), source = source("new.pdf")) })
        val replaced = stored(rig, org).single()
        assertEquals(id, replaced["id"])
        assertTrue("the file changed", replaced["path"] != firstPath)

        assertEquals(ComplianceOutcome.Saved, step("the admin removing the document") { editor.remove(me, "insurance", id) })
        assertEquals(emptyList<Any>(), stored(rig, org))
    }

    @Test fun aManagerIsRefused() = runBlocking<Unit> {
        val rig = firebase()
        val org = newOrg()
        val admin = person(org, "admin")
        val manager = person(org, "manager")
        signIn(rig.auth, org, admin)
        assertEquals(ComplianceOutcome.Saved, step("the admin adding a document") { editor(rig).add(session(org, admin, "admin"), "insurance", details("PL"), source()) })

        signIn(rig.auth, org, manager)
        val outcome = step("the manager's add") { editor(rig).add(session(org, manager, "manager"), "insurance", details("Manager's PL"), source()) }
        assertTrue("a manager's upload must not be saved: $outcome", outcome !is ComplianceOutcome.Saved)
        // Straight to Firestore (the rules alone): refused.
        val denied = step("the manager's write straight to Firestore") {
            runCatching {
                rig.db.document("organizations/$org/orgCompliance/documents").set(mapOf("documents" to mapOf("insurance" to emptyList<Any>())), SetOptions.merge()).await()
            }.exceptionOrNull()
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, (denied as? FirebaseFirestoreException)?.code)

        signIn(rig.auth, org, admin)
        assertEquals(listOf("PL"), stored(rig, org).map { it["title"] })
    }

    @Test fun twoAdminsSavingAtOnceAreBothKept() = runBlocking<Unit> {
        // Two admins, each signed in on their own Firebase app, so there really are two writers. Each has its own clock,
        // so their Storage names differ even in the same millisecond (storage.rules refuses an object that exists).
        val rig = firebase()
        val other = firebase("${APP}Second")
        val org = newOrg()
        val first = person(org, "admin")
        val second = person(org, "admin")
        signIn(rig.auth, org, first)
        signIn(other.auth, org, second)
        val base = System.currentTimeMillis()
        val a = async { step("the first admin's add") { editor(rig) { base }.add(session(org, first, "admin"), "insurance", details("First"), source("a.pdf")) } }
        val b = async { step("the second admin's add") { editor(other) { base + 1 }.add(session(org, second, "admin"), "insurance", details("Second"), source("b.pdf")) } }
        assertEquals(ComplianceOutcome.Saved, a.await())
        assertEquals(ComplianceOutcome.Saved, b.await())
        assertEquals(setOf("First", "Second"), stored(rig, org).map { it["title"] }.toSet())
    }

    @Test fun aWriteWithAnExtraKeyIsRefused() = runBlocking<Unit> {
        val rig = firebase()
        val org = newOrg()
        val admin = person(org, "admin")
        signIn(rig.auth, org, admin)
        val denied = step("the write with an extra key") {
            runCatching {
                rig.db.document("organizations/$org/orgCompliance/documents")
                    .set(mapOf("documents" to mapOf("insurance" to emptyList<Any>()), "mapCenter" to "51.5,-0.1"), SetOptions.merge()).await()
            }.exceptionOrNull()
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, (denied as? FirebaseFirestoreException)?.code)
    }
}
