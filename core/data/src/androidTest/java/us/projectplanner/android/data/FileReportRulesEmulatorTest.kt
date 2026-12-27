package us.projectplanner.android.data

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.FileReportInput
import us.projectplanner.android.rulebook.FileReportWrite
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.fileReportWriteFields
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Date
import java.util.UUID

/**
 * "Report this file" against **web's real security rules** on the Firebase emulator (owner answer Q7: web's
 * `firestore.rules` read in place, never copied). The report goes through the app's own [FileReporter],
 * [FirestoreWriter] and [FirestoreWriteSink] with the real rulebook; only the server is the emulator.
 *
 * Skipped (not failed) when the emulators are not running, so the CI emulator job and an ordinary
 * `connectedDebugAndroidTest` pass without them. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.FileReportRulesEmulatorTest`. The
 * phone emulator reaches the Mac as 10.0.2.2. `demo-` projects never touch a real Firebase project.
 *
 * Runs with `runBlocking`, not `runTest`: the writer's 15-second wait must be real time, not the test's virtual clock.
 *
 * The signed-in person's claims are the rulebook's own `authClaimsForPerson` (§16), signed in with the Auth emulator's
 * unsigned custom token, so `canAccessOrganization` sees what production would.
 */
@RunWith(AndroidJUnit4::class)
class FileReportRulesEmulatorTest {
    companion object {
        private const val HOST = "10.0.2.2"
        private const val PROJECT = "demo-pp-rules"
        private const val ORG = "org-file-reports"

        /** How far back the phone's `createdAt` is taken, so it can never be the server's time of the write. */
        private const val PHONE_TIME_BEHIND_MS = 60_000L

        private val uid = "reporter-" + UUID.randomUUID().toString().take(8)
        private var db: FirebaseFirestore? = null

        private fun reachable(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 500) }
        }.isSuccess

        @BeforeClass @JvmStatic
        fun signIn() {
            if (!reachable(8080) || !reachable(9099)) return
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val app = FirebaseApp.getApps(context).firstOrNull { it.name == "fileReportRules" } ?: FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("demo-api-key").build(),
                "fileReportRules",
            )
            val auth = FirebaseAuth.getInstance(app).apply { useEmulator(HOST, 9099) }
            val firestore = FirebaseFirestore.getInstance(app).apply {
                useEmulator(HOST, 8080)
                firestoreSettings = FirebaseFirestoreSettings.Builder().setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
            }
            runBlocking {
                EmulatorSignIn.answered { auth.signInWithCustomToken(unsignedToken(claimsFor(uid))) }
            }
            db = firestore
        }

        /** The rulebook's claims for a manager whose home organisation is [ORG]. */
        private suspend fun claimsFor(uid: String): JsonObject {
            val input = JsonObject(
                mapOf(
                    "uid" to JsonPrimitive(uid),
                    "user" to JsonObject(mapOf("organizationId" to JsonPrimitive(ORG), "role" to JsonPrimitive("manager"), "manager" to JsonPrimitive(true))),
                    "organizations" to JsonObject(mapOf(ORG to JsonObject(mapOf("name" to JsonPrimitive("File report rules"))))),
                    "memberships" to JsonObject(emptyMap()),
                ),
            )
            val answer = TestEngine.engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
            return answer["claims"] as JsonObject
        }

        /** The Auth emulator accepts an unsigned custom token (`alg: none`); a real project never does. */
        private fun unsignedToken(claims: JsonObject): String {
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
    }

    private fun firestore(): FirebaseFirestore {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", db != null)
        return db!!
    }

    private fun reporter(db: FirebaseFirestore): FileReporter {
        val engine = TestEngine.engine
        val writer = FirestoreWriter(engine, FirestoreWriteSink(db), PendingWrites())
        return FileReporter(engine, NewRecordSaver(engine, writer, CoroutineScope(Dispatchers.IO)), OfflineGate(engine), MutableStateFlow(true))
    }

    private val target = FileReportTarget("task_attachment", "task1", "organizations/$ORG/tasks/task1/files/quote.pdf", "quote.pdf")

    @Test fun theAppsReportIsAccepted() = runBlocking<Unit> {
        val outcome = reporter(firestore()).send(ORG, uid, target, "wrong_file", "Not this job")
        assertEquals(FileReportOutcome.Sent, outcome)
    }

    @Test fun anImageWithNoNameIsAccepted() = runBlocking<Unit> {
        val image = FileReportTarget("site_audit", "audit1", "gs://$PROJECT.appspot.com/organizations/$ORG/siteAudits/audit1/p.jpg")
        assertEquals(FileReportOutcome.Sent, reporter(firestore()).send(ORG, uid, image, "personal_data", ""))
    }

    /** Refused, and so is the look at whether it is there: nobody can tell (RULEBOOK §1, 1.186.0). */
    @Test fun aReportForAnotherOrganisationIsRefused() = runBlocking<Unit> {
        val other = FileReportTarget("task_attachment", "task1", "organizations/org-not-mine/tasks/task1/files/quote.pdf")
        assertEquals(FileReportOutcome.Unknown, reporter(firestore()).send("org-not-mine", uid, other, "other", ""))
    }

    /** Why the writer is told `withMetadata = false` here: the rules list the only keys, so metadata is refused. */
    @Test fun theSameReportWithWriteMetadataIsRefused() = runBlocking<Unit> {
        val db = firestore()
        val fields = builderFields()
        val writer = FirestoreWriter(TestEngine.engine, FirestoreWriteSink(db), PendingWrites())
        val result = writer.create(
            "organizations/$ORG/fileReports/${UUID.randomUUID()}", fields, uid, SyncWriteTrigger.USER_ACTION,
            withMetadata = true, serverTimeFields = listOf("createdAt"),
        )
        assertEquals("permission-denied", (result as WriteResult.Failed).code)
    }

    /**
     * Why `createdAt` is the server's time: the rules require `createdAt == request.time`, so the phone's own clock, sent
     * as a real Firestore timestamp, is refused. Written straight to Firestore (the app's writer sends only server time).
     *
     * The phone's time is taken a minute back. `Timestamp.now()` is only to the millisecond (`Timestamp(Date())`), and
     * the phone's clock follows the computer the emulator runs on, so a time taken just before the write could equal the
     * server's `request.time`: the rules then accepted it and the test failed by chance (#181, job 150913304673). A
     * minute back is still the phone's own clock, and can never be the server's time of the write.
     */
    @Test fun thePhonesTimeForCreatedAtIsRefused() = runBlocking<Unit> {
        val db = firestore()
        val phoneTime = Timestamp(Date(System.currentTimeMillis() - PHONE_TIME_BEHIND_MS))
        val fields: Map<String, Any?> = builderFields().mapValues { (_, value) -> (value as JsonPrimitive).contentOrNull } +
            ("createdAt" to phoneTime)
        val refusal = try {
            db.document("organizations/$ORG/fileReports/${UUID.randomUUID()}").set(fields).await()
            null
        } catch (e: FirebaseFirestoreException) {
            e.code
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, refusal)
    }

    private suspend fun builderFields(): JsonObject {
        val input = FileReportInput(ORG, "organizations/$ORG/tasks/task1/files/quote.pdf", "task_attachment", "task1", "quote.pdf", "wrong_file", "", uid)
        return (TestEngine.engine.fileReportWriteFields(input) as FileReportWrite.Fields).fields
    }
}
