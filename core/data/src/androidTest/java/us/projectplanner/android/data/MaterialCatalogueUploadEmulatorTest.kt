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
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.parseMaterialCatalogueCsv
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/**
 * Saving a catalogue CSV (parity A50: Update and "Replace entire catalogue") against **web's real security rules** on
 * the Firebase emulator (owner answer Q7: web's `firestore.rules` read in place, never copied). The upload goes through
 * the app's own [MaterialCatalogueUpload], [FirestoreCatalogueReads], [FirestoreWriter.batchInChunks] and
 * [FirestoreWriteSink] with the real rulebook; only the server is the emulator. Web `firestore.rules`
 * `materialCatalogue`: create, update and delete for `orgAdminEither` (claim `E`).
 *
 * Each test has its own organisation, so an upload (which deletes what is missing from the sheet) never touches another
 * test's items. Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android
 * folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.MaterialCatalogueUploadEmulatorTest`.
 * `demo-` projects never touch a real Firebase project.
 */
@RunWith(AndroidJUnit4::class)
class MaterialCatalogueUploadEmulatorTest {
    private companion object {
        const val HOST = "10.0.2.2"
        const val PROJECT = "demo-pp-rules"
        const val APP = "materialCatalogueUploadRules"
        const val DENIED = "permission-denied"

        fun reachable(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 500) }
        }.isSuccess
    }

    private val org = "org-catalogue-upload-" + UUID.randomUUID().toString().take(8)

    private fun person(level: String): JsonObject = when (level) {
        "admin" -> JsonObject(
            mapOf(
                "organizationId" to JsonPrimitive(org),
                "role" to JsonPrimitive("admin"),
                "permissionLevel" to JsonPrimitive("admin"),
                "permissions" to JsonObject(mapOf("adminAccess" to JsonPrimitive(true))),
            ),
        )
        else -> JsonObject(mapOf("organizationId" to JsonPrimitive(org), "role" to JsonPrimitive("manager"), "manager" to JsonPrimitive(true)))
    }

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

    /** Signs in a new person whose `users` document is [user], with the rulebook's own claims (`authClaimsForPerson`). */
    private suspend fun signIn(auth: FirebaseAuth, user: JsonObject): Session {
        val uid = "catalogue-" + UUID.randomUUID().toString().take(8)
        val input = JsonObject(
            mapOf(
                "uid" to JsonPrimitive(uid),
                "user" to user,
                "organizations" to JsonObject(mapOf(org to JsonObject(mapOf("name" to JsonPrimitive("Catalogue upload rules"))))),
                "memberships" to JsonObject(emptyMap()),
            ),
        )
        val answer = TestEngine.engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
        auth.signOut()
        auth.signInWithCustomToken(unsignedToken(uid, answer["claims"] as JsonObject)).await()
        return Session(
            uid = uid,
            email = null,
            organizationId = org,
            organizationName = "Catalogue upload rules",
            timeZone = "Europe/London",
            permissionLevel = (user["permissionLevel"] as? JsonPrimitive)?.content ?: "manager",
            user = JsonObject(emptyMap()),
            userDocument = user,
        )
    }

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

    private fun upload(db: FirebaseFirestore): MaterialCatalogueUpload {
        val w = writer(db)
        val editor = MaterialCatalogueEditor(TestEngine.engine, w, FirestoreDocumentReader(db), MutableStateFlow(true))
        return MaterialCatalogueUpload(TestEngine.engine, w, editor, FirestoreCatalogueReads(db))
    }

    /** The file's rows and duplicate count, as the page gets them (`parseMaterialCatalogueCsv`). */
    private suspend fun parse(text: String): Pair<List<JsonObject>, Int> {
        val parsed = TestEngine.engine.parseMaterialCatalogueCsv(text)!!
        assertTrue(parsed.errors.toString(), parsed.errors.isEmpty())
        return parsed.rows to parsed.duplicateRows.size
    }

    private suspend fun catalogue(db: FirebaseFirestore) =
        db.collection("organizations/$org/materialCatalogue").get(Source.SERVER).await().documents.associateBy { it.id }

    @Test fun anAdminUpdatesThenReplacesASmallCatalogue() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val s = signIn(auth, person("admin"))
        val u = upload(db)

        // An empty catalogue: every row is added.
        val (first, firstDuplicates) = parse("Name,Category,Order unit\nCable,Electrical,Each\nGlue,Other,Each\nGlue,Other,Each\n")
        assertEquals(
            CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 2, updated = 0, removed = 0, duplicatesSkipped = 1)),
            u.save(s, first, firstDuplicates, CatalogueUploadMode.Update) {},
        )
        val seeded = catalogue(db)
        assertEquals(setOf("Cable", "Glue"), seeded.values.map { it.getString("name") }.toSet())
        val cable = seeded.values.single { it.getString("name") == "Cable" }
        assertEquals("android", cable.getString("updatedFrom"))
        assertEquals(s.uid, cable.getString("createdByUserId"))
        assertNotNull(cable.getTimestamp("createdAt"))
        val createdAt = cable.getTimestamp("createdAt")

        // Update with the Catalogue ID: Cable changed in place, Glue (missing) deleted, Tape added.
        val (second, secondDuplicates) = parse(
            "Catalogue ID,Name,Category,Order unit,Contents amount,Contents measure\n${cable.id},Cable,Electrical,Drum,50,m\n,Tape,Electrical,Each,,\n",
        )
        assertEquals(
            CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 1, updated = 1, removed = 1, duplicatesSkipped = secondDuplicates)),
            u.save(s, second, secondDuplicates, CatalogueUploadMode.Update) {},
        )
        val updated = catalogue(db)
        assertEquals(setOf("Cable", "Tape"), updated.values.map { it.getString("name") }.toSet())
        val cableNow = updated.getValue(cable.id)
        assertEquals("Drum", cableNow.getString("defaultUnit"))
        assertEquals(50L, cableNow.getLong("contentAmount"))
        assertEquals("never rewritten", createdAt, cableNow.getTimestamp("createdAt"))

        // Replace: the catalogue becomes the sheet; the named item keeps its id.
        val progress = mutableListOf<CatalogueUploadProgress>()
        val (third, thirdDuplicates) = parse("Catalogue ID,Name,Category,Order unit,Contents amount,Contents measure\n${cable.id},Cable 2.5mm,Electrical,Drum,50,m\n")
        assertEquals(
            CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 0, updated = 1, removed = 1, duplicatesSkipped = thirdDuplicates)),
            u.save(s, third, thirdDuplicates, CatalogueUploadMode.Replace) { progress += it },
        )
        val replaced = catalogue(db)
        assertEquals(setOf(cable.id), replaced.keys)
        assertEquals("Cable 2.5mm", replaced.getValue(cable.id).getString("name"))
        assertEquals(CatalogueUploadProgress(CatalogueUploadPhase.Saving, 2, 2), progress.last())

        // The same file again: nothing left to change.
        assertEquals(
            CatalogueUploadOutcome.Done(CatalogueUploadCounts(0, 0, 0, thirdDuplicates)),
            u.save(s, third, thirdDuplicates, CatalogueUploadMode.Replace) {},
        )
    }

    /**
     * Today's behaviour, documented (known issue #69 (1), owner question Q27, proposal P83): a sheet WITHOUT Catalogue
     * IDs is not matched to the stored items by name and product code, so a Replace makes every row a new item and
     * removes the stored ones (new ids; material lines pointing at the old ids lose their catalogue item). iOS and web
     * keep the stored ids. This test pins the current behaviour so a change to it is seen; it is not the wanted one.
     */
    @Test fun anIdLessReplaceMakesNewItemsAndRemovesTheStoredOnes() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val s = signIn(auth, person("admin"))
        val u = upload(db)
        val (rows, duplicates) = parse("Name,Category,Order unit\nCable,Electrical,Each\nGlue,Other,Each\n")
        assertEquals(
            CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 2, updated = 0, removed = 0, duplicatesSkipped = duplicates)),
            u.save(s, rows, duplicates, CatalogueUploadMode.Update) {},
        )
        val before = catalogue(db).keys

        assertEquals(
            CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 2, updated = 0, removed = 2, duplicatesSkipped = duplicates)),
            u.save(s, rows, duplicates, CatalogueUploadMode.Replace) {},
        )
        val after = catalogue(db)
        assertEquals(setOf("Cable", "Glue"), after.values.map { it.getString("name") }.toSet())
        assertTrue("every stored id was replaced by a new one", after.keys.none { it in before })
    }

    @Test fun withoutTheServerNothingIsWritten() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val s = signIn(auth, person("admin"))
        val (rows, duplicates) = parse("Name,Category,Order unit\nCable,Electrical,Each\n")
        assertTrue(upload(db).save(s, rows, duplicates, CatalogueUploadMode.Update) {} is CatalogueUploadOutcome.Done)
        db.disableNetwork().await()
        try {
            val (other, otherDuplicates) = parse("Name,Category,Order unit\nGlue,Other,Each\n")
            val result = upload(db).save(s, other, otherDuplicates, CatalogueUploadMode.Replace) {}
            assertTrue("$result", result is CatalogueUploadOutcome.ServerReadFailed)
        } finally {
            db.enableNetwork().await()
        }
        assertEquals(listOf("Cable"), catalogue(db).values.map { it.getString("name") })
    }

    @Test fun aManagersUploadIsRefusedByTheAppAndByTheRules() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val admin = signIn(auth, person("admin"))
        val (rows, duplicates) = parse("Name,Category,Order unit\nCable,Electrical,Each\n")
        assertTrue(upload(db).save(admin, rows, duplicates, CatalogueUploadMode.Update) {} is CatalogueUploadOutcome.Done)
        val id = catalogue(db).keys.single()

        val manager = signIn(auth, person("manager"))
        // The app asks the rulebook first (`canManageMaterialCatalogue`) and reads and writes nothing.
        val (other, otherDuplicates) = parse("Name,Category,Order unit\nGlue,Other,Each\n")
        assertTrue(upload(db).save(manager, other, otherDuplicates, CatalogueUploadMode.Replace) {} is CatalogueUploadOutcome.NotAllowed)
        // Past the app, the server refuses the same batch (a new item and the delete of the stored one).
        val base = "organizations/$org/materialCatalogue/"
        val batch = writer(db).batch(
            listOf(
                BatchWrite.SetDocument(base + UUID.randomUUID(), JsonObject(mapOf("name" to JsonPrimitive("Glue"))), withMetadata = true),
                BatchWrite.DeleteDocument(base + id),
            ),
            manager.uid,
            SyncWriteTrigger.USER_ACTION,
            wait = null,
        )
        assertEquals("batch: $batch", DENIED, (batch as? WriteResult.Failed)?.code)

        signIn(auth, person("admin"))
        assertEquals(listOf("Cable"), catalogue(db).values.map { it.getString("name") })
    }
}
