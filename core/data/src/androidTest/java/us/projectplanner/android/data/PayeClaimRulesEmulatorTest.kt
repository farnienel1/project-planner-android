package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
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
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.expenseUpdateWriteFields
import us.projectplanner.android.rulebook.expenseWriteFields
import us.projectplanner.android.rulebook.parsePayeClaims
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.payeClaimReportSnapshot
import us.projectplanner.android.rulebook.payeClaimReviewWrites
import us.projectplanner.android.rulebook.priceWorkWriteFields
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID

/**
 * PAYE price work and expenses (parity A69) against **web's real security rules** on the Firebase emulators: web's
 * `firestore.rules` (`priceWorkItems`, `expenseItems`, `payeClaimReviews`, `payeClaimReports`) and `storage.rules`
 * (`organizations/{orgId}/payeClaims/{userId}/{fileName}`), read in place (owner answer Q7). Documents are built by the
 * real rulebook (`priceWorkWriteFields`, `expenseWriteFields`, `payeClaimReviewWrites`, `payeClaimReportSnapshot`) and
 * written by the app's own [FirestoreWriter]; files go through the app's [StorageUploader] with [FirebaseObjectStore]'s
 * twin on the emulator app. A refused case changes one field of a valid document, so it is the rule that refuses it.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth,storage --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.PayeClaimRulesEmulatorTest`.
 *
 * The "after the undo window" delete waits 15½ minutes, so it runs only when asked: add
 * `-Pandroid.testInstrumentationRunnerArguments.payeClaimsUndoWindow=wait` to the command above.
 *
 * The people's `users` documents and the organisation are written straight into the Firestore emulator with its
 * owner bypass (`Authorization: Bearer owner`), as a seed; every write under test goes through the rules.
 */
@RunWith(AndroidJUnit4::class)
class PayeClaimRulesEmulatorTest {
    private companion object {
        const val HOST = "10.0.2.2"
        const val PROJECT = "demo-pp-rules"
        const val APP = "payeClaimRules"
        const val DENIED = "permission-denied"
        val org = "org-claims-" + UUID.randomUUID().toString().take(8)
        /** The organisation document is made once per run (a second create of the same id is refused). */
        var seeded = false
        /** The Auth emulator accounts made this run (each is made once). */
        val accounts = mutableSetOf<String>()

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

    private fun person(role: String, extra: Map<String, Any?> = emptyMap()): Person {
        val uid = "$role-" + UUID.randomUUID().toString().take(8)
        val base = mutableMapOf<String, Any?>(
            "organizationId" to org, "email" to "$uid@example.test", "firstName" to role.replaceFirstChar(Char::uppercase), "surname" to uid,
            "isActive" to true, "employmentType" to "paye",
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

    /**
     * Signs [who] in **with an email and a password**, as the app does, so the rules see `request.auth.token.email`
     * (`claimReviewSubjectIsCaller` reads it; a custom-token sign-in has no email and the rule cannot evaluate). Their
     * claims are the rulebook's `authClaimsForPerson`, set on the Auth emulator account with its admin access, as
     * [WriterRulesRig] does.
     */
    private suspend fun signIn(auth: FirebaseAuth, who: Person) {
        val input = obj(
            "uid" to who.uid, "user" to who.document,
            "organizations" to obj(org to obj("name" to "Claim rules")), "memberships" to obj(),
        )
        val answer = engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
        val email = (who.document["email"] as JsonPrimitive).content
        val password = "pw-${who.uid}-pw"
        if (accounts.add(who.uid)) authAdmin("accounts", obj("localId" to who.uid, "email" to email, "password" to password))
        authAdmin("accounts:update", obj("localId" to who.uid, "customAttributes" to (answer["claims"] as JsonObject).toString()))
        EmulatorSignIn.signIn(auth, who.uid) { it.signInWithEmailAndPassword(email, password) }
    }

    /** An Auth emulator admin call (`accounts`, `accounts:update`; `Authorization: Bearer owner`). */
    private fun authAdmin(path: String, body: JsonObject) {
        val url = URL("http://$HOST:9099/identitytoolkit.googleapis.com/v1/projects/$PROJECT/$path")
        val code = EmulatorSignIn.rest("the Auth emulator's $path", url) { connection ->
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer owner")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            connection.responseCode
        }
        assertTrue("auth $path: $code", code in 200..299)
    }

    private fun writer(db: FirebaseFirestore) = FirestoreWriter(engine, FirestoreWriteSink(db), PendingWrites())

    private suspend fun parsed(who: Person): JsonObject =
        JsonObject(engine.parseUserDocument(who.uid, who.document, null, "Europe/London")!! + ("organizationId" to JsonPrimitive(org)))

    private fun evidence(uid: String, name: String = "${uid}_${System.currentTimeMillis()}.jpg") =
        obj("path" to "organizations/$org/payeClaims/$uid/$name", "name" to "Photo 1", "kind" to "photo", "contentType" to "image/jpeg")

    /**
     * A valid price work document from the rulebook (`priceWorkWriteFields`, with evidence in my own folder); then
     * [approver] and, when given, [ev]'s path replace one field each, so a refusal is the rule's. (The rulebook itself refuses
     * a draft whose evidence is in someone else's folder, so that case cannot come from the builder.)
     */
    private suspend fun priceWork(me: Person, manager: Person, approver: String = manager.uid, ev: JsonObject? = null): JsonObject {
        val draft = obj(
            "title" to "Tiling", "details" to "", "jobNumber" to "J1", "startDate" to "2026-12-01", "endDate" to "2026-12-02",
            "approvedByUserId" to manager.uid, "amount" to "120.5", "evidence" to listOf(evidence(me.uid)),
        )
        val roster = listOf(parsed(me), parsed(manager))
        val fields = engine.priceWorkWriteFields(me.uid, draft, parsed(me), roster, "GBP", org)!!.value!!
        // The builder's own evidence entry, with only its path moved to [ev]'s folder.
        val swapped = if (ev == null) fields else {
            val built = (fields["evidence"] as JsonArray).single() as JsonObject
            fields + ("evidence" to JsonArray(listOf(JsonObject(built + ("path" to ev["path"]!!)))))
        }
        return JsonObject(swapped + ("approvedByUserId" to JsonPrimitive(approver)))
    }

    private suspend fun expense(me: Person, files: List<JsonObject>): JsonObject {
        val draft = obj("title" to "Train", "details" to "", "jobNumber" to "", "date" to "2026-12-01", "amount" to "12", "evidence" to listOf(evidence(me.uid)))
        val fields = engine.expenseWriteFields(me.uid, draft, "GBP", org)!!.value!!
        return JsonObject(fields + ("evidence" to JsonArray(files)))
    }

    private suspend fun create(db: FirebaseFirestore, who: Person, collection: String, fields: JsonObject, id: String = UUID.randomUUID().toString(), time: String = "createdAt"): Pair<String, WriteResult> {
        val path = "organizations/$org/$collection/$id"
        return path to step("${who.uid} creating $path") { writer(db).create(path, fields, who.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf(time), wait = null) }
    }

    private fun code(result: WriteResult): String? = (result as? WriteResult.Failed)?.code

    private fun setup(): Triple<Rig, Person, Person> {
        val rig = firebase()
        if (!seeded) {
            seed("organizations", org, obj("name" to "Claim rules"))
            seeded = true
        }
        val manager = person("manager")
        val me = person("operative", mapOf("assignedManagerUserIds" to listOf(manager.uid)))
        return Triple(rig, me, manager)
    }

    // MARK: - Firestore

    @Test fun aValidExpenseIsAcceptedAndOneWithNoEvidenceRefused() = runBlocking<Unit> {
        val (rig, me, _) = setup()
        signIn(rig.auth, me)
        assertEquals(WriteResult.Saved, create(rig.db, me, "expenseItems", expense(me, listOf(evidence(me.uid)))).second)
        assertEquals(DENIED, code(create(rig.db, me, "expenseItems", expense(me, emptyList())).second))
    }

    @Test fun priceWorkApprovedByYourselfIsRefused() = runBlocking<Unit> {
        val (rig, me, manager) = setup()
        signIn(rig.auth, me)
        assertEquals(WriteResult.Saved, create(rig.db, me, "priceWorkItems", priceWork(me, manager)).second)
        assertEquals(DENIED, code(create(rig.db, me, "priceWorkItems", priceWork(me, manager, approver = me.uid)).second))
    }

    @Test fun evidenceInSomeoneElsesFolderIsRefused() = runBlocking<Unit> {
        val (rig, me, manager) = setup()
        signIn(rig.auth, me)
        assertEquals(DENIED, code(create(rig.db, me, "priceWorkItems", priceWork(me, manager, ev = evidence(manager.uid))).second))
    }

    @Test fun reviewsAreTheLineManagersNotTheirOwn() = runBlocking<Unit> {
        val (rig, me, manager) = setup()
        signIn(rig.auth, me)
        val fields = priceWork(me, manager)
        val (path, saved) = create(rig.db, me, "priceWorkItems", fields)
        assertEquals(WriteResult.Saved, saved)
        val item = engine.parsePayeClaims("priceWork", listOf(StoredDocument(path.substringAfterLast('/'), fields)), "Europe/London", org)!!.single()

        suspend fun review(reviewer: Person): WriteResult {
            val plan = engine.payeClaimReviewWrites(listOf(item), mapOf(item["id"]!!.let { (it as JsonPrimitive).content } to "approved"), emptyList(), me.uid, listOf(me.uid), reviewer.uid)!!
            val write = (plan["writes"] as JsonArray).single() as JsonObject
            val op = BatchWrite.SetDocument(
                "organizations/$org/payeClaimReviews/${(write["docId"] as JsonPrimitive).content}", write["fields"] as JsonObject,
                withMetadata = true, serverTimeFields = listOf("reviewedAt"),
            )
            return step("${reviewer.uid} saving the review") { writer(rig.db).batch(listOf(op), reviewer.uid, SyncWriteTrigger.USER_ACTION, wait = null) }
        }
        // The person reviewing their own claim: refused.
        assertEquals(DENIED, code(review(me)))
        // Their line manager: accepted.
        signIn(rig.auth, manager)
        assertEquals(WriteResult.Saved, review(manager))
    }

    @Test fun aSavedReportCannotBeChanged() = runBlocking<Unit> {
        val (rig, me, _) = setup()
        signIn(rig.auth, me)
        val snapshot = engine.payeClaimReportSnapshot(
            obj(
                "kind" to "expense", "userId" to me.uid, "userName" to "Op", "companyName" to "Claim rules", "currency" to "GBP",
                "rangeStart" to "2026-11-25", "rangeEnd" to "2026-12-24", "items" to JsonArray(emptyList()), "generatedBy" to me.uid,
            ),
        )!!
        val (path, saved) = create(rig.db, me, "payeClaimReports", snapshot, time = "generatedAt")
        assertEquals(WriteResult.Saved, saved)
        val update = step("changing the saved report") { writer(rig.db).update(path, RulebookWrite(obj("userName" to "Someone else")), me.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null) }
        assertEquals(DENIED, code(update))
    }

    @Test fun onlyThePersonEditsOrDeletesTheirItem() = runBlocking<Unit> {
        val (rig, me, _) = setup()
        val other = person("operative")
        signIn(rig.auth, me)
        val fields = expense(me, listOf(evidence(me.uid)))
        val (path, saved) = create(rig.db, me, "expenseItems", fields)
        assertEquals(WriteResult.Saved, saved)
        val item = engine.parsePayeClaims("expense", listOf(StoredDocument(path.substringAfterLast('/'), fields)), "Europe/London", org)!!.single()
        val draft = obj("title" to "Train home", "details" to "", "jobNumber" to "", "date" to "2026-12-01", "amount" to "14", "evidence" to listOf(evidence(me.uid)))
        val change = RulebookWrite.fromAnswer(engine.expenseUpdateWriteFields(item, me.uid, draft, org)!!.value!!)!!
        // Someone else in the organisation: their edit and their delete are refused.
        signIn(rig.auth, other)
        assertEquals(DENIED, code(step("someone else's edit") { writer(rig.db).update(path, change, other.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null) }))
        assertEquals(DENIED, step("someone else's delete") { runCatching { rig.db.document(path).delete().await() }.exceptionOrNull() }.deniedCode())
        // The person: their partial update and their delete are accepted.
        signIn(rig.auth, me)
        assertEquals(WriteResult.Saved, step("the person's edit") { writer(rig.db).update(path, change, me.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null) })
        step("the person's delete") { rig.db.document(path).delete().await() }
    }

    private fun Throwable?.deniedCode(): String? =
        (this as? com.google.firebase.firestore.FirebaseFirestoreException)?.code?.takeIf { it == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED }?.let { DENIED }

    // MARK: - Storage

    /** True when Storage refused [block] as not allowed (`storage.rules`), not for any other failure. */
    private suspend fun refused(block: suspend () -> Unit): Boolean = try {
        block()
        false
    } catch (e: StorageException) {
        e.errorCode == StorageException.ERROR_NOT_AUTHORIZED
    }

    private class EmulatorStore(private val storage: FirebaseStorage) : ObjectStore {
        override suspend fun put(path: String, file: java.io.File, contentType: String) {
            step("uploading $path") { storage.reference.child(path).putFile(android.net.Uri.fromFile(file), StorageMetadata.Builder().setContentType(contentType).build()).await() }
        }
        override suspend fun delete(path: String) {
            step("deleting $path") { storage.reference.child(path).delete().await() }
        }
    }

    private fun file(bytes: ByteArray): java.io.File {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        return java.io.File.createTempFile("claim", ".bin", dir).apply { writeBytes(bytes) }
    }

    private val jpeg = byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, 1)

    private suspend fun putRaw(rig: Rig, path: String, bytes: ByteArray, type: String): Boolean = step("uploading $path straight to Storage") {
        // A time-out is not a refusal: it is rethrown, so the step fails rather than this answering false.
        runCatching { rig.storage.reference.child(path).putBytes(bytes, StorageMetadata.Builder().setContentType(type).build()).await() }
            .onFailure { if (it is CancellationException) throw it }.isSuccess
    }

    @Test fun storageTakesOnlyPhotosAndPdfsUpTo10MbInYourOwnFolder() = runBlocking<Unit> {
        val (rig, me, manager) = setup()
        signIn(rig.auth, me)
        val own = "organizations/$org/payeClaims/${me.uid}/${me.uid}_${System.currentTimeMillis()}"
        // Through the app's helper: accepted.
        val uploaded = step("uploading through the app's helper") { StorageUploader(engine, EmulatorStore(rig.storage)).upload(PAYE_CLAIM_EVIDENCE_KIND, UploadSource(file(jpeg), "camera.jpg", null, true)) { "$own.$it" } }
        assertTrue("uploaded: $uploaded", uploaded is UploadOutcome.Uploaded)
        // Straight to Storage (the rules alone): a text file, an 11 MB file and someone else's folder are refused.
        assertTrue(!putRaw(rig, "$own-a.txt", "hello".toByteArray(), "text/plain"))
        assertTrue(!putRaw(rig, "$own-b.jpg", ByteArray(11 * 1024 * 1024).also { jpeg.copyInto(it) }, "image/jpeg"))
        assertTrue(!putRaw(rig, "organizations/$org/payeClaims/${manager.uid}/${me.uid}_1.jpg", jpeg, "image/jpeg"))
    }

    @Test fun theUploaderMayDeleteWithinTheUndoWindowAndAnAdminAnyTime() = runBlocking<Unit> {
        val (rig, me, _) = setup()
        val admin = person("admin")
        signIn(rig.auth, me)
        val first = "organizations/$org/payeClaims/${me.uid}/${me.uid}_${System.currentTimeMillis()}.jpg"
        val second = "organizations/$org/payeClaims/${me.uid}/${me.uid}_${System.currentTimeMillis() + 1}.jpg"
        assertTrue(putRaw(rig, first, jpeg, "image/jpeg"))
        assertTrue(putRaw(rig, second, jpeg, "image/jpeg"))
        step("the uploader deleting within the undo window") { rig.storage.reference.child(first).delete().await() }
        signIn(rig.auth, admin)
        step("the admin deleting") { rig.storage.reference.child(second).delete().await() }
    }

    @Test fun anotherMemberMayNotDeleteEvenWithinTheUndoWindow() = runBlocking<Unit> {
        val (rig, me, _) = setup()
        val other = person("operative")
        signIn(rig.auth, me)
        val path = "organizations/$org/payeClaims/${me.uid}/${me.uid}_${System.currentTimeMillis()}.jpg"
        assertTrue(putRaw(rig, path, jpeg, "image/jpeg"))
        signIn(rig.auth, other)
        assertTrue("another member's delete must be refused", step("another member's delete") { refused { rig.storage.reference.child(path).delete().await() } })
    }

    @Test fun theLineManagerMayReadTheEvidence() = runBlocking<Unit> {
        val (rig, me, manager) = setup()
        signIn(rig.auth, me)
        val path = "organizations/$org/payeClaims/${me.uid}/${me.uid}_${System.currentTimeMillis()}.jpg"
        assertTrue(putRaw(rig, path, jpeg, "image/jpeg"))
        signIn(rig.auth, manager)
        val bytes = step("the line manager reading the evidence") { rig.storage.reference.child(path).getBytes(1024).await() }
        assertEquals(jpeg.size, bytes.size)
    }

    @Test fun theUploaderMayNotDeleteAfterTheUndoWindow() = runBlocking<Unit> {
        val wait = InstrumentationRegistry.getArguments().getString("payeClaimsUndoWindow") == "wait"
        assumeTrue("Waits 15½ minutes: run with -Pandroid.testInstrumentationRunnerArguments.payeClaimsUndoWindow=wait", wait)
        val (rig, me, _) = setup()
        signIn(rig.auth, me)
        val path = "organizations/$org/payeClaims/${me.uid}/${me.uid}_${System.currentTimeMillis()}.jpg"
        assertTrue(putRaw(rig, path, jpeg, "image/jpeg"))
        Thread.sleep(15L * 60_000 + 30_000)
        signIn(rig.auth, me)
        // Refused by storage.rules `uploaderWithinUndoWindow`: permission denied, not any other failure.
        assertTrue("the uploader's delete after the undo window must be refused", step("the uploader's late delete") { refused { rig.storage.reference.child(path).delete().await() } })
    }
}
