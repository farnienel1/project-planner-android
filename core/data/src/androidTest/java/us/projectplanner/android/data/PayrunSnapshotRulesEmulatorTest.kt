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
import com.google.firebase.firestore.Query
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/**
 * The Payrun Snapshot's reads (wave 5 slice 1, A36, read only) against **web's real security rules** on the Firebase
 * emulator (owner answer Q7: web's `firestore.rules` read in place, never copied). The collections are the rulebook's
 * own names (`OVERTIME_REQUESTS_COLLECTION` …, `PAY_PROFILES_COLLECTION`), queried as [PayrunSnapshotData] queries
 * them: whole collections, the sheets by each `userId`, and every pay profile while privatePay is on (iOS
 * `FirebaseBackend.loadPayrunSnapshot*`, `UserStore.schedulePrivatePayOverlay`). The Weekly report's own reads
 * ([WeeklyReportGenerator]) are here too. Nothing is written.
 *
 * Skipped (not failed) when the emulators are not running, so an ordinary `connectedDebugAndroidTest` passes without
 * them. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.PayrunSnapshotRulesEmulatorTest`.
 * The phone emulator reaches the Mac as 10.0.2.2. `demo-` projects never touch a real Firebase project. Each person's
 * claims are the rulebook's own `authClaimsForPerson` (§16), signed in with the Auth emulator's unsigned custom token.
 */
@RunWith(AndroidJUnit4::class)
class PayrunSnapshotRulesEmulatorTest {
    companion object {
        private const val HOST = "10.0.2.2"
        private const val PROJECT = "demo-pp-rules"
        private const val ORG = "org-payrun-snapshot"
        private val adminUid = "admin-" + UUID.randomUUID().toString().take(8)
        private val operativeUid = "operative-" + UUID.randomUUID().toString().take(8)
        private var adminDb: FirebaseFirestore? = null
        private var operativeDb: FirebaseFirestore? = null

        private fun reachable(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 500) }
        }.isSuccess

        @BeforeClass @JvmStatic
        fun signIn() {
            if (!reachable(8080) || !reachable(9099)) return
            adminDb = signedIn("payrunRulesAdmin", adminUid, "admin")
            operativeDb = signedIn("payrunRulesOperative", operativeUid, "operative")
        }

        /** A Firebase app of its own per person, signed in to the Auth emulator with [role] in [ORG]. */
        private fun signedIn(name: String, uid: String, role: String): FirebaseFirestore {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val app = FirebaseApp.getApps(context).firstOrNull { it.name == name } ?: FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("demo-api-key").build(),
                name,
            )
            val auth = FirebaseAuth.getInstance(app).apply { useEmulator(HOST, 9099) }
            val firestore = FirebaseFirestore.getInstance(app).apply {
                useEmulator(HOST, 8080)
                firestoreSettings = FirebaseFirestoreSettings.Builder().setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
            }
            runBlocking { EmulatorSignIn.answered { auth.signInWithCustomToken(unsignedToken(uid, claimsFor(uid, role))) } }
            return firestore
        }

        /** The rulebook's claims for a person whose home organisation is [ORG]. */
        private suspend fun claimsFor(uid: String, role: String): JsonObject {
            val user = buildMap {
                put("organizationId", JsonPrimitive(ORG))
                put("role", JsonPrimitive(role))
                if (role == "manager") put("manager", JsonPrimitive(true))
                if (role == "operative") put("operativeMode", JsonPrimitive(true))
            }
            val input = JsonObject(mapOf(
                "uid" to JsonPrimitive(uid),
                "user" to JsonObject(user),
                "organizations" to JsonObject(mapOf(ORG to JsonObject(mapOf("name" to JsonPrimitive("Payrun snapshot rules"))))),
                "memberships" to JsonObject(emptyMap()),
            ))
            val answer = TestEngine.engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
            return answer["claims"] as JsonObject
        }

        /** The Auth emulator accepts an unsigned custom token (`alg: none`); a real project never does. */
        private fun unsignedToken(uid: String, claims: JsonObject): String {
            fun part(json: String) = Base64.encodeToString(json.toByteArray(), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val now = System.currentTimeMillis() / 1000
            val payload = JsonObject(mapOf(
                "aud" to JsonPrimitive("https://identitytoolkit.googleapis.com/google.identity.identitytoolkit.v1.IdentityToolkit"),
                "iat" to JsonPrimitive(now),
                "exp" to JsonPrimitive(now + 3600),
                "uid" to JsonPrimitive(uid),
                "claims" to claims,
            ))
            return part("""{"alg":"none","typ":"JWT"}""") + "." + part(payload.toString()) + "."
        }
    }

    private fun admin(): FirebaseFirestore {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", adminDb != null)
        return adminDb!!
    }

    private fun operative(): FirebaseFirestore {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", operativeDb != null)
        return operativeDb!!
    }

    private fun collection(db: FirebaseFirestore, name: String) = db.collection("organizations").document(ORG).collection(name)

    /** "allowed", or the server's refusal code ("permission-denied"). */
    private fun read(query: Query): String = runBlocking {
        try {
            query.get().await()
            "allowed"
        } catch (e: FirebaseFirestoreException) {
            e.code.name.lowercase().replace('_', '-')
        }
    }

    private fun names(vararg constants: String): List<String> = runBlocking { constants.map { TestEngine.engine.textConstant(it)!! } }

    private val snapshotCollections get() = names(
        "OVERTIME_REQUESTS_COLLECTION", "OVERTIME_REVIEWS_COLLECTION", "OVERTIME_REPORTS_COLLECTION",
        "PAYE_CLAIM_REPORTS_COLLECTION", "PRICE_WORK_ITEMS_COLLECTION", "EXPENSE_ITEMS_COLLECTION",
    )

    @Test fun theAdminReadsEveryCollectionTheSnapshotReads() {
        val db = admin()
        for (name in snapshotCollections) assertEquals(name, "allowed", read(collection(db, name)))
        for (uid in listOf(adminUid, operativeUid)) assertEquals("allowed", read(collection(db, "settings").whereEqualTo("userId", uid)))
        assertEquals("allowed", read(collection(db, names("PAY_PROFILES_COLLECTION").single())))
    }

    /** What [WeeklyReportGenerator] reads besides the lists the app already holds. */
    @Test fun theAdminReadsEveryCollectionTheWeeklyReportReads() {
        val db = admin()
        for (name in names("PAY_RATE_HISTORY_COLLECTION", "DELETED_PEOPLE_COLLECTION") + listOf("warningResolutions", "acceptedBookingClashes")) {
            assertEquals(name, "allowed", read(collection(db, name)))
        }
    }

    /** The Snapshot is for admins (`canOpenWeeklyReport`); the server refuses an operative the same reads anyway. */
    @Test fun anOperativeCannotReadSomeoneElsesPayRecords() {
        val db = operative()
        for (name in snapshotCollections) {
            assertEquals(name, "permission-denied", read(collection(db, name)))
            assertEquals(name, "permission-denied", read(collection(db, name).whereEqualTo("userId", adminUid)))
        }
        assertEquals("permission-denied", read(collection(db, names("PAY_PROFILES_COLLECTION").single())))
    }

    @Test fun anOperativeStillReadsTheirOwnOvertime() {
        val db = operative()
        assertEquals("allowed", read(collection(db, names("OVERTIME_REQUESTS_COLLECTION").single()).whereEqualTo("userId", operativeUid)))
    }
}
