package us.projectplanner.android.data

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/**
 * Warnings' Approve for weekly report, Un-approve (wave 4 slice 2) and Dismiss ([WarningDismissals]) against
 * **web's real security rules** on the Firebase emulator (owner answer Q7: web's `firestore.rules` read in place, never
 * copied). The writes go through the app's own [ClashApprovals], [FirestoreWriter] (one batch) and [FirestoreWriteSink]
 * with the real rulebook; only the server is the emulator.
 *
 * Skipped (not failed) when the emulators are not running, so an ordinary `connectedDebugAndroidTest` passes without
 * them. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.ClashApprovalsRulesEmulatorTest`.
 * The phone emulator reaches the Mac as 10.0.2.2. `demo-` projects never touch a real Firebase project.
 *
 * Runs with `runBlocking`, not `runTest`: the writer's 15-second wait must be real time, not the test's virtual clock.
 * Each person's claims are the rulebook's own `authClaimsForPerson` (§16), signed in with the Auth emulator's unsigned
 * custom token, so `isOrgManagerOrAdmin` sees what production would.
 */
@RunWith(AndroidJUnit4::class)
class ClashApprovalsRulesEmulatorTest {
    companion object {
        private const val HOST = "10.0.2.2"
        private const val PROJECT = "demo-pp-rules"
        private const val ORG = "org-clash-approvals"
        private val managerUid = "manager-" + UUID.randomUUID().toString().take(8)
        private val operativeUid = "operative-" + UUID.randomUUID().toString().take(8)
        private var managerDb: FirebaseFirestore? = null
        private var operativeDb: FirebaseFirestore? = null

        private fun reachable(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 500) }
        }.isSuccess

        @BeforeClass @JvmStatic
        fun signIn() {
            if (!reachable(8080) || !reachable(9099)) return
            managerDb = signedIn("clashRulesManager", managerUid, "manager")
            operativeDb = signedIn("clashRulesOperative", operativeUid, "operative")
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
                "organizations" to JsonObject(mapOf(ORG to JsonObject(mapOf("name" to JsonPrimitive("Clash approval rules"))))),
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

    private fun manager(): FirebaseFirestore {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", managerDb != null)
        return managerDb!!
    }

    private fun operative(): FirebaseFirestore {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", operativeDb != null)
        return operativeDb!!
    }

    private fun writer(db: FirebaseFirestore) = FirestoreWriter(TestEngine.engine, FirestoreWriteSink(db), PendingWrites())
    private fun approvals(db: FirebaseFirestore) = ClashApprovals(TestEngine.engine, writer(db), MutableStateFlow(true))

    private fun session(uid: String, role: String) = Session(
        uid, null, ORG, "Clash approval rules", "Europe/London", role, JsonObject(emptyMap()),
        JsonObject(mapOf("role" to JsonPrimitive(role))),
    )

    /** A fresh operative cluster of three bookings (b1–b2 and b2–b3 overlap), with the rulebook's pair keys. */
    private suspend fun cluster(): ClashCard {
        val run = UUID.randomUUID().toString().take(8)
        val (b1, b2, b3) = listOf("a$run", "b$run", "c$run")
        suspend fun key(a: String, b: String) = TestEngine.engine.call(
            "clashResolutionKey",
            JsonArray(listOf(JsonObject(mapOf("bookingAId" to JsonPrimitive(a), "bookingBId" to JsonPrimitive(b))))),
        ).valueOrNull().let { (it as JsonPrimitive).content }
        return ClashCard(
            key(b1, b3), "operative", "2026-12-14", "Ollie Op", emptyList(),
            pairs = listOf(ClashPair(b1, b2, key(b1, b2)), ClashPair(b2, b3, key(b2, b3))),
        )
    }

    private suspend fun stored(db: FirebaseFirestore, collection: String): List<StoredDocument> =
        db.collection("organizations/$ORG/$collection").get().await().documents.map { StoredDocument(it.id, FirestoreJson.document(it.data)) }

    @Test fun approveIsOneAcceptedBatch() = runBlocking<Unit> {
        val db = manager()
        val card = cluster()
        assertEquals(ClashApprovalResult.Saved, approvals(db).approve(session(managerUid, "manager"), card))
        for (pair in card.pairs) {
            val resolution = db.document("organizations/$ORG/warningResolutions/${pair.resolutionKey}").get().await()
            assertEquals("approved", resolution.getString("status"))
            assertEquals(managerUid, resolution.getString("resolvedByUserId"))
            assertEquals("android", resolution.getString("updatedFrom"))
            assertTrue(resolution.get("resolvedAt") is Timestamp)
            val accepted = db.document("organizations/$ORG/acceptedBookingClashes/${pair.resolutionKey}").get().await()
            assertEquals(managerUid, accepted.getString("acceptedByUserId"))
            assertTrue(accepted.get("acceptedAt") is Timestamp)
        }
    }

    @Test fun unapproveDeletesEveryApprovalDocument() = runBlocking<Unit> {
        val db = manager()
        val card = cluster()
        val who = session(managerUid, "manager")
        assertEquals(ClashApprovalResult.Saved, approvals(db).approve(who, card))
        val accepted = stored(db, "acceptedBookingClashes").map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val decisions = DecisionsState.Ready(JsonObject(mapOf("acceptedClashes" to JsonArray(accepted))), stored(db, "warningResolutions"))
        assertEquals(ClashApprovalResult.Saved, approvals(db).unapprove(who, card, decisions))
        for (pair in card.pairs) {
            assertFalse(db.document("organizations/$ORG/warningResolutions/${pair.resolutionKey}").get().await().exists())
            assertFalse(db.document("organizations/$ORG/acceptedBookingClashes/${pair.resolutionKey}").get().await().exists())
        }
    }

    /** A manager / admin clash: approved under its own `mgr-clash-…` key, and un-approved with both its documents. */
    @Test fun aManagerClashIsApprovedAndUnapprovedUnderItsOwnKey() = runBlocking<Unit> {
        val db = manager()
        val who = session(managerUid, "manager")
        val run = UUID.randomUUID().toString().take(8)
        val ownKey = "mgr-clash-$managerUid-2026-12-14-$run"
        val card = ClashCard(ownKey, "manager", "2026-12-14", "Mia Manager", emptyList(), pairs = listOf(ClashPair("m$run", "o$run", null)), ownKey = ownKey)
        assertEquals(ClashApprovalResult.Saved, approvals(db).approve(who, card))
        val resolution = db.document("organizations/$ORG/warningResolutions/$ownKey").get().await()
        assertEquals("approved", resolution.getString("status"))
        val acceptedIds = stored(db, "acceptedBookingClashes").map { it.id }.filter { run in it }
        assertEquals(1, acceptedIds.size)
        val accepted = stored(db, "acceptedBookingClashes").map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val decisions = DecisionsState.Ready(JsonObject(mapOf("acceptedClashes" to JsonArray(accepted))), stored(db, "warningResolutions"))
        assertEquals(ClashApprovalResult.Saved, approvals(db).unapprove(who, card, decisions))
        assertFalse(db.document("organizations/$ORG/warningResolutions/$ownKey").get().await().exists())
        assertFalse(db.document("organizations/$ORG/acceptedBookingClashes/${acceptedIds.single()}").get().await().exists())
    }

    private fun dismissals(db: FirebaseFirestore) = WarningDismissals(
        TestEngine.engine, writer(db), MutableStateFlow(true),
        rosters = { null }, notices = { _, _ -> NoticeReport() }, scope = CoroutineScope(Dispatchers.Default),
    )

    private suspend fun unbookedAsk(vararg people: String): NoticeDismiss.Ask {
        val rows = people.map { id -> JsonObject(mapOf(
            "id" to JsonPrimitive("unbooked-2026-12-15-$id"), "operativeId" to JsonPrimitive(id), "operativeName" to JsonPrimitive("Ollie Op"), "personKey" to JsonPrimitive(id),
            "dayKey" to JsonPrimitive("2026-12-15"), "missingHours" to JsonPrimitive(8), "message" to JsonPrimitive("Ollie Op is missing 8h."), "severity" to JsonPrimitive("high"),
        )) }
        val card = WarningCards.of(TestEngine.engine, rows.map { NoticeRow(it.text("id")!!, NoticeRow.UNBOOKED, "2026-12-15", "", "", rule = it) }).byRow.values.first()
        return card.dismiss as NoticeDismiss.Ask
    }

    /** A day's unbooked people dismissed in one batch, each with the server's time ([WarningDismissNoticeRulesEmulatorTest]: its notice). */
    @Test fun aDismissedDayIsOneAcceptedBatch() = runBlocking<Unit> {
        val db = manager()
        val run = UUID.randomUUID().toString().take(8)
        val ask = unbookedAsk("ann-$run", "bob-$run")
        assertEquals(2, ask.keys.size)
        assertEquals(ClashApprovalResult.Saved, dismissals(db).dismiss(session(managerUid, "manager"), ask, emptyList()))
        for (key in ask.keys) {
            val stored = db.document("organizations/$ORG/warningResolutions/$key").get().await()
            assertEquals("dismissed", stored.getString("status"))
            assertEquals(key, stored.getString("resolutionKey"))
            assertEquals(managerUid, stored.getString("resolvedByUserId"))
            assertEquals("android", stored.getString("updatedFrom"))
            assertTrue(stored.get("resolvedAt") is Timestamp && stored.get("updatedAt") is Timestamp)
        }
    }

    /**
     * A double booking's Dismiss (P544): one document for each overlapping pair, in one accepted batch. A pair somebody
     * has approved meanwhile keeps its approval (`warningDismissWrites` leaves a resolved key out).
     */
    @Test fun aDismissedClashIsOneAcceptedBatchThatKeepsAnApproval() = runBlocking<Unit> {
        val db = manager()
        val who = session(managerUid, "manager")
        val card = cluster()
        val keys = card.pairs.map { it.resolutionKey!! }
        val request = JsonObject(mapOf(
            "kind" to JsonPrimitive("operativeClash"), "label" to JsonPrimitive("Operative booking clash"), "keys" to JsonArray(keys.map(::JsonPrimitive)),
            "title" to JsonPrimitive("Operative booking clash"), "detail" to JsonPrimitive("Ollie Op on Mon 14 Dec 2026: Operative booking clash."),
        ))
        val ask = WarningCards.ask(request)!!
        assertEquals(ClashApprovalResult.Saved, approvals(db).approve(who, card.copy(pairs = card.pairs.take(1))))
        assertEquals(ClashApprovalResult.Saved, dismissals(db).dismiss(who, ask, keys.take(1)))
        suspend fun status(key: String) = db.document("organizations/$ORG/warningResolutions/$key").get().await().getString("status")
        assertEquals("approved", status(keys.first()))
        assertEquals("dismissed", status(keys.last()))
    }

    /** An expired qualification: `dismissedWarnings`, and again over the same document (another person's phone). */
    @Test fun anExpiredQualificationIsDismissedAndMayBeDismissedAgain() = runBlocking<Unit> {
        val db = manager()
        val run = UUID.randomUUID().toString().take(8)
        val expired = NoticeDismiss.Qualification("op-$run", "cscs", "2026-12-05")
        repeat(2) { assertEquals(ClashApprovalResult.Saved, dismissals(db).dismissQualification(session(managerUid, "manager"), expired)) }
        val stored = db.collection("organizations/$ORG/dismissedWarnings").whereEqualTo("operativeId", "op-$run").get().await().documents.single()
        assertEquals("qualification_expired", stored.getString("kind"))
        assertEquals(stored.id, stored.getString("dismissKey"))
        assertEquals("2026-12-05", stored.getString("expiryDayKey"))
        assertEquals(managerUid, stored.getString("dismissedByUserId"))
        assertTrue(stored.get("dismissedAt") is Timestamp)
    }

    /** The server refuses an operative's dismissal too (the app refuses it first). */
    @Test fun anOperativesDismissalIsRefusedByTheRules() = runBlocking<Unit> {
        val db = operative()
        val ask = unbookedAsk("cat-" + UUID.randomUUID().toString().take(8))
        assertEquals(ClashApprovalResult.NotAllowed, dismissals(db).dismiss(session(operativeUid, "operative"), ask, emptyList()))
        // As if the app had let them: the same rulebook write, signed in as the operative.
        val refused = dismissals(db).dismiss(session(operativeUid, "manager"), ask, emptyList())
        assertEquals("permission-denied", (refused as ClashApprovalResult.Failed).code)
    }

    /** The server refuses an operative's approval (the app refuses it first: [ClashApprovals] says NotAllowed). */
    @Test fun anOperativesApprovalIsRefusedByTheRules() = runBlocking<Unit> {
        val db = operative()
        val card = cluster()
        assertEquals(ClashApprovalResult.NotAllowed, approvals(db).approve(session(operativeUid, "operative"), card))
        val pair = card.pairs.first()
        val path = "organizations/$ORG/warningResolutions/${pair.resolutionKey}"
        val fields = JsonObject(mapOf(
            "resolutionKey" to JsonPrimitive(pair.resolutionKey), "status" to JsonPrimitive("approved"), "resolvedByUserId" to JsonPrimitive(operativeUid),
        ))
        val result = writer(db).batch(listOf(BatchWrite.SetDocument(path, fields, withMetadata = true, serverTimeFields = listOf("resolvedAt"))), operativeUid, SyncWriteTrigger.USER_ACTION)
        assertEquals("permission-denied", (result as WriteResult.Failed).code)
    }

    /**
     * Why `resolvedAt` is written (the server's time, owner Q13): the rules require it. Without it the whole batch is
     * refused, the accepted pair in the same batch included (all or nothing).
     */
    @Test fun aResolutionWithoutResolvedAtRefusesTheWholeBatch() = runBlocking<Unit> {
        val db = manager()
        val pair = cluster().pairs.first()
        val key = pair.resolutionKey!!
        val accepted = BatchWrite.SetDocument(
            "organizations/$ORG/acceptedBookingClashes/$key",
            JsonObject(mapOf("bookingAId" to JsonPrimitive(pair.bookingAId), "bookingBId" to JsonPrimitive(pair.bookingBId), "acceptedByUserId" to JsonPrimitive(managerUid))),
            withMetadata = true, serverTimeFields = listOf("acceptedAt"),
        )
        val resolution = BatchWrite.SetDocument(
            "organizations/$ORG/warningResolutions/$key",
            JsonObject(mapOf("resolutionKey" to JsonPrimitive(key), "status" to JsonPrimitive("approved"), "resolvedByUserId" to JsonPrimitive(managerUid))),
            withMetadata = true,
        )
        val result = writer(db).batch(listOf(accepted, resolution), managerUid, SyncWriteTrigger.USER_ACTION)
        assertEquals("permission-denied", (result as WriteResult.Failed).code)
        assertFalse(db.document("organizations/$ORG/acceptedBookingClashes/$key").get().await().exists())
    }
}
