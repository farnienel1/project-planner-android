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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.overtimePendingRequests
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseOvertimeRequests
import us.projectplanner.android.rulebook.payeOvertimeLines
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.valueOrNull
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/**
 * Overtime's writes (wave 5 slice 3, parity A68) against **web's real security rules** on the Firebase emulator (owner
 * answer Q7: web's `firestore.rules` read in place, never copied), `overtimeRequests` / `overtimeReviews` /
 * `deletedBookings` (`firestore.rules` ~1345–1490). The writes go through the app's own [OvertimeActions] and
 * [FirestoreWriter] with the real rulebook (Send, Withdraw and Return through [OvertimeActions]); only the server is the emulator. The starting documents (organisation,
 * users, bookings, a pending request) are put in with the emulator's admin access (`Authorization: Bearer owner`),
 * which only the emulator accepts.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.OvertimeRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class OvertimeRulesEmulatorTest {
    companion object {
        private const val HOST = "10.0.2.2"
        private const val PROJECT = "demo-pp-rules"
        private const val ZONE = "Europe/London"
        private val run = UUID.randomUUID().toString().take(8)
        private val ORG = "org-overtime-$run"
        /** The PAYE person, their line manager, and a manager who is not their line manager. */
        private val samUid = "sam-$run"
        private val leeUid = "lee-$run"
        private val annUid = "ann-$run"
        private var samDb: FirebaseFirestore? = null
        private var leeDb: FirebaseFirestore? = null
        private var annDb: FirebaseFirestore? = null

        private fun reachable(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 500) }
        }.isSuccess

        private fun users(): Map<String, JsonObject> = mapOf(
            samUid to user("Sam", "Smith", "operative", JsonArray(listOf(JsonPrimitive(leeUid)))),
            leeUid to user("Lee", "Jones", "manager", null),
            annUid to user("Ann", "Other", "manager", null),
        )

        private fun user(first: String, last: String, role: String, managers: JsonArray?) = JsonObject(buildMap {
            put("firstName", JsonPrimitive(first))
            put("lastName", JsonPrimitive(last))
            put("role", JsonPrimitive(role))
            put("organizationId", JsonPrimitive(ORG))
            put("isActive", JsonPrimitive(true))
            put("employmentType", JsonPrimitive("paye"))
            if (role == "manager") put("manager", JsonPrimitive(true))
            if (role == "operative") put("operativeMode", JsonPrimitive(true))
            managers?.let { put("assignedManagerUserIds", it) }
        })

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!reachable(8080) || !reachable(9099)) return
            seed("organizations", ORG, JsonObject(mapOf("name" to JsonPrimitive("Overtime rules"), "country" to JsonPrimitive("GB"))))
            users().forEach { (uid, data) -> seed("users", uid, data) }
            samDb = signedIn("overtimeSam", samUid)
            leeDb = signedIn("overtimeLee", leeUid)
            annDb = signedIn("overtimeAnn", annUid)
        }

        private fun signedIn(name: String, uid: String): FirebaseFirestore {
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
            runBlocking { EmulatorSignIn.answered { auth.signInWithCustomToken(unsignedToken(uid, claimsFor(uid))) } }
            return firestore
        }

        /** The rulebook's claims (`authClaimsForPerson`, §16) for a person of [ORG]. */
        private suspend fun claimsFor(uid: String): JsonObject {
            val input = JsonObject(mapOf(
                "uid" to JsonPrimitive(uid),
                "user" to users().getValue(uid),
                "organizations" to JsonObject(mapOf(ORG to JsonObject(mapOf("name" to JsonPrimitive("Overtime rules"))))),
                "memberships" to JsonObject(emptyMap()),
            ))
            val answer = TestEngine.engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
            return answer["claims"] as JsonObject
        }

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

        /**
         * Puts a starting document in with the emulator's admin access (rules not applied). A field whose value is
         * `{"__seconds": n}` is stored as a timestamp.
         */
        private fun seed(parent: String, id: String, data: JsonObject) {
            val url = URL("http://$HOST:8080/v1/projects/$PROJECT/databases/(default)/documents/$parent?documentId=${URLEncoder.encode(id, "UTF-8")}")
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer owner")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(JsonObject(mapOf("fields" to fields(data))).toString().toByteArray()) }
            val code = connection.responseCode
            connection.disconnect()
            check(code in 200..299) { "seeding $parent/$id answered $code" }
        }

        private fun fields(data: JsonObject) = JsonObject(data.mapValues { value(it.value) })

        private fun value(v: JsonElement): JsonObject = when {
            v is JsonNull -> JsonObject(mapOf("nullValue" to JsonNull))
            v is JsonObject && v.containsKey("__seconds") ->
                JsonObject(mapOf("timestampValue" to JsonPrimitive(java.time.Instant.ofEpochSecond((v["__seconds"] as JsonPrimitive).longOrNull ?: 0).toString())))
            v is JsonObject -> JsonObject(mapOf("mapValue" to JsonObject(mapOf("fields" to fields(v)))))
            v is JsonArray -> JsonObject(mapOf("arrayValue" to JsonObject(mapOf("values" to JsonArray(v.map(::value))))))
            v is JsonPrimitive && v.isString -> JsonObject(mapOf("stringValue" to v))
            v is JsonPrimitive && (v.content == "true" || v.content == "false") -> JsonObject(mapOf("booleanValue" to v))
            v is JsonPrimitive && v.longOrNull != null -> JsonObject(mapOf("integerValue" to JsonPrimitive(v.content)))
            else -> JsonObject(mapOf("doubleValue" to v))
        }
    }

    private fun db(of: FirebaseFirestore?): FirebaseFirestore {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", of != null)
        return of!!
    }

    private fun writer(db: FirebaseFirestore) = FirestoreWriter(TestEngine.engine, FirestoreWriteSink(db), PendingWrites())

    private fun session(uid: String, role: String) = Session(
        uid, null, ORG, "Overtime rules", ZONE, role, JsonObject(users().getValue(uid) + ("id" to JsonPrimitive(uid))),
        users().getValue(uid),
    )

    private fun actions(db: FirebaseFirestore, uid: String, role: String) =
        OvertimeActions(TestEngine.engine, session(uid, role), writer(db), NewRecordSaver(TestEngine.engine, writer(db), CoroutineScope(Dispatchers.IO)), OfflineGate(TestEngine.engine), MutableStateFlow(true))

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /**
     * A fresh pair of Sam's bookings and his pending request naming both: Mon 7 Dec 07:30–19:00 (kept) and Sun 6 Dec
     * 08:00–12:00 (all overtime, struck: a ✓ on it removes the booking). Returns (requestId, b1, b2). With [gone] both
     * bookings have been deleted since.
     */
    private fun pending(stale: Boolean = false, gone: Boolean = false): Triple<String, String, String> {
        val tag = UUID.randomUUID().toString().take(8)
        val (b1, b2, request) = Triple("b1-$tag", "b2-$tag", "r-$tag")
        fun booking(day: Long, start: String, end: String) = json(
            """{"operativeId":"$samUid","projectId":"j1","date":{"__seconds":$day},"timeSlot":"CUSTOM_HOURS","workStartTime":"$start","workEndTime":"$end","status":"Confirmed","bookedBy":"$leeUid"}""",
        )
        if (!gone) {
            seed("organizations/$ORG/bookings", b1, booking(1796601600, "07:30", "19:00"))
            seed("organizations/$ORG/bookings", b2, booking(1796515200, "08:00", "12:00"))
        }
        if (stale) {
            // As the JVM test's r0: only b1, sent before b1's finish moved from 18:00 to 19:00, so b1 reads
            // `changedSinceRequest` and both lines can be sent again.
            seed("organizations/$ORG/overtimeRequests", request, json(
                """{"userId":"$samUid","rangeStart":"2026-11-26","rangeEnd":"2026-12-25","status":"pending","lines":[""" +
                    """{"bookingId":"$b1","collection":"bookings","dayKey":"2026-12-07","jobId":"j1","fingerprint":"2026-12-07|CUSTOM HOURS|07:30|18:00|||confirmed","action":"keep","proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":false,"overtimeHoursBefore":3,"overtimeHoursAfter":3}]}""",
            ))
            return Triple(request, b1, b2)
        }
        seed("organizations/$ORG/overtimeRequests", request, json(
            """{"userId":"$samUid","rangeStart":"2026-11-26","rangeEnd":"2026-12-25","status":"pending","lines":[""" +
                """{"bookingId":"$b1","collection":"bookings","dayKey":"2026-12-07","jobId":"j1","fingerprint":"2026-12-07|CUSTOM HOURS|07:30|19:00|||confirmed","action":"keep","proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":false,"overtimeHoursBefore":4.5,"overtimeHoursAfter":4.5},""" +
                """{"bookingId":"$b2","collection":"bookings","dayKey":"2026-12-06","jobId":"j1","fingerprint":"2026-12-06|CUSTOM HOURS|08:00|12:00|||confirmed","action":"strike","proposedStart":null,"proposedEnd":null,"proposedMultiplier":null,"cancel":true,"overtimeHoursBefore":8,"overtimeHoursAfter":0}]}""",
        ))
        return Triple(request, b1, b2)
    }

    private suspend fun page(db: FirebaseFirestore, requestId: String, mine: Boolean): OvertimePage {
        val stored = db.document("organizations/$ORG/overtimeRequests/$requestId").get().await()
        val request = TestEngine.engine.parseOvertimeRequests(listOf(StoredDocument(requestId, FirestoreJson.document(stored.data))))!!.single()
        val roster = users().map { (uid, data) -> JsonObject(data + ("id" to JsonPrimitive(uid))) }
        return OvertimePage(
            personId = samUid, personName = "Sam Smith", visible = true, mine = mine,
            rangeStart = "2026-11-26", rangeEnd = "2026-12-25", rangeTitle = "",
            personIds = listOf(samUid), requests = listOf(request), canDecide = !mine,
            person = roster.first { it["id"] == JsonPrimitive(samUid) }, roster = roster, timeZone = ZONE,
        )
    }

    private val approve = JsonObject(mapOf("action" to JsonPrimitive("approve")))

    // MARK: - Send

    @Test fun aRequestForSomeoneElseIsRefused() = runBlocking<Unit> {
        val db = db(samDb)
        val fields = json("""{"userId":"$leeUid","rangeStart":"2026-11-26","rangeEnd":"2026-12-25","status":"pending","lines":[{"bookingId":"x"}]}""")
        val path = "organizations/$ORG/overtimeRequests/${UUID.randomUUID()}"
        val result = writer(db).create(path, fields, samUid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("createdAt"))
        // The rules refuse it: Failed with permission-denied (Refused is only the rulebook's "deleted on another device").
        assertEquals("$result", "permission-denied", (result as? WriteResult.Failed)?.code)
        // The same request for himself is accepted (the rule refuses only the other person's id).
        val own = JsonObject(fields + ("userId" to JsonPrimitive(samUid)))
        assertEquals(WriteResult.Saved, writer(db).create("organizations/$ORG/overtimeRequests/${UUID.randomUUID()}", own, samUid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("createdAt")))
    }

    /**
     * Send for approval through the app's own [OvertimeActions.send]: Sam's two lines (both ✓) go as a new request, and
     * the pending one they supersede (stale: it named b1 at its old finish) is withdrawn in the same batch. The JVM test
     * `sendWithdrawsTheRequestItReplacesInTheSameBatch` checks the rulebook says Send is ready for the same request. The lines are `payeOvertimeLines` of his bookings
     * as the emulator returns them.
     */
    @Test fun thePersonSendsAndTheSupersededRequestIsWithdrawnInTheSameBatch() = runBlocking<Unit> {
        val db = db(samDb)
        val (old, b1, b2) = pending(stale = true)
        val engine = TestEngine.engine
        val docs = listOf(b1, b2).map { id ->
            StoredDocument(id, FirestoreJson.document(db.document("organizations/$ORG/bookings/$id").get().await().data))
        }
        val labour = engine.parseBookings(docs, ZONE)!!
        val bookings = overtimeBookingInputs(engine, labour, emptyList(), emptyList(), ZONE)!!
        val stored = page(db, old, mine = true)
        val lines = engine.payeOvertimeLines(JsonObject(mapOf(
            "personIds" to JsonArray(listOf(JsonPrimitive(samUid))),
            "bookings" to JsonArray(bookings),
            "organization" to JsonObject(emptyMap()),
            "timeZone" to JsonPrimitive(ZONE),
            "range" to JsonObject(mapOf("start" to JsonPrimitive("2026-11-26"), "end" to JsonPrimitive("2026-12-25"))),
            "reviews" to JsonArray(emptyList()),
            "requests" to JsonArray(stored.requests),
            "names" to JsonObject(emptyMap()),
            "jobs" to JsonArray(emptyList()),
        )))!!
        val byId = bookings.associateBy { it.text("id")?.lowercase() }
        val page = stored.copy(
            lines = lines.map { OvertimeLineItem(it, byId[it.text("bookingId")?.lowercase()], OvertimeWork.REQUEST) },
            bookings = bookings,
        )
        val tick = JsonObject(mapOf("mark" to JsonPrimitive("tick"), "edit" to JsonNull))
        val result = actions(db, samUid, "operative").send(page, JsonObject(mapOf(b1 to tick, b2 to tick)), null)
        assertTrue("$result", result is OvertimeWriteResult.Saved)
        val created = db.document("organizations/$ORG/overtimeRequests/${(result as OvertimeWriteResult.Saved).documentId}").get().await()
        assertEquals("pending", created.getString("status"))
        assertEquals(samUid, created.getString("userId"))
        assertTrue(created.get("createdAt") is Timestamp)
        assertEquals(2, (created.get("lines") as List<*>).size)
        val superseded = db.document("organizations/$ORG/overtimeRequests/$old").get().await()
        assertEquals("withdrawn", superseded.getString("status"))
        assertTrue(superseded.get("withdrawnAt") is Timestamp)
    }

    // MARK: - Withdraw

    @Test fun thePersonWithdrawsTheirRequest() = runBlocking<Unit> {
        val db = db(samDb)
        val (request, _, _) = pending()
        assertEquals(OvertimeWriteResult.Saved(), actions(db, samUid, "operative").withdraw(page(db, request, mine = true), request))
        val stored = db.document("organizations/$ORG/overtimeRequests/$request").get().await()
        assertEquals("withdrawn", stored.getString("status"))
        assertTrue(stored.get("withdrawnAt") is Timestamp)
        assertEquals("android", stored.getString("updatedFrom"))
    }

    @Test fun aManagerCannotWithdrawSomeoneElsesRequest() = runBlocking<Unit> {
        val db = db(leeDb)
        val (request, _, _) = pending()
        val result = writer(db).update(
            "organizations/$ORG/overtimeRequests/$request", RulebookWrite(json("""{"status":"withdrawn"}""")), leeUid,
            SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("withdrawnAt"),
        )
        // The rules refuse it: Failed with permission-denied (Refused is only the rulebook's "deleted on another device").
        assertEquals("$result", "permission-denied", (result as? WriteResult.Failed)?.code)
        assertEquals("pending", db.document("organizations/$ORG/overtimeRequests/$request").get().await().getString("status"))
    }

    // MARK: - Return

    @Test fun theLineManagerReturnsAndTheRemovedBookingLeavesItsTombstoneInTheSameCommit() = runBlocking<Unit> {
        val db = db(leeDb)
        val (request, b1, b2) = pending()
        val decisions = JsonObject(mapOf(b1 to approve, b2 to approve))
        val result = actions(db, leeUid, "manager").returnRequest(page(db, request, mine = false), request, decisions)
        assertTrue("$result", result is OvertimeWriteResult.Saved)
        val stored = db.document("organizations/$ORG/overtimeRequests/$request").get().await()
        assertEquals("approved", stored.getString("status"))
        assertEquals(leeUid, stored.getString("decidedBy"))
        assertTrue(stored.get("decidedAt") is Timestamp)
        assertFalse(db.document("organizations/$ORG/bookings/$b2").get().await().exists())
        val tombstone = db.document("organizations/$ORG/deletedBookings/$b2").get().await()
        assertEquals(request, tombstone.getString("overtimeRequestId"))
        assertEquals(leeUid, tombstone.getString("deletedBy"))
        assertTrue(tombstone.get("deletedAt") is Timestamp)
        val review = db.document("organizations/$ORG/overtimeReviews/${samUid}_$b1").get().await()
        assertEquals(leeUid, review.getString("reviewedBy"))
        assertTrue(review.get("reviewedAt") is Timestamp)
    }

    /** P97: nothing is left to decide, and the Return still answers the request, against web's own rules. */
    @Test fun theLineManagerReturnsARequestWhoseBookingsWereAllDeleted() = runBlocking<Unit> {
        val db = db(leeDb)
        val (request, b1, b2) = pending(gone = true)
        val page = page(db, request, mine = false)
        assertEquals(listOf(request), TestEngine.engine.overtimePendingRequests(page.requests, page.rangeStart to page.rangeEnd)!!.map { it.text("id") })
        val result = actions(db, leeUid, "manager").returnRequest(page, request, JsonObject(emptyMap()))
        assertTrue("$result", result is OvertimeWriteResult.Saved)
        val stored = db.document("organizations/$ORG/overtimeRequests/$request").get().await()
        assertEquals("approved", stored.getString("status"))
        assertEquals(leeUid, stored.getString("decidedBy"))
        assertEquals(setOf(b1, b2), (stored.get("droppedBookingIds") as List<*>).toSet())
        assertFalse(db.document("organizations/$ORG/deletedBookings/$b1").get().await().exists())
    }

    @Test fun aManagerWhoIsNotTheLineManagerCannotReturn() = runBlocking<Unit> {
        val db = db(annDb)
        val (request, b1, b2) = pending()
        val decisions = JsonObject(mapOf(b1 to approve, b2 to approve))
        val result = actions(db, annUid, "manager").returnRequest(page(db(leeDb), request, mine = false), request, decisions)
        assertTrue("$result", result is OvertimeWriteResult.Failed || result is OvertimeWriteResult.Refused)
        val lee = db(leeDb)
        assertEquals("pending", lee.document("organizations/$ORG/overtimeRequests/$request").get().await().getString("status"))
        assertTrue(lee.document("organizations/$ORG/bookings/$b2").get().await().exists())
        assertFalse(lee.document("organizations/$ORG/deletedBookings/$b2").get().await().exists())
    }

    // MARK: - Reviews

    @Test fun aReviewUnderTheWrongIdIsRefused() = runBlocking<Unit> {
        val db = db(leeDb)
        val (_, b1, _) = pending()
        val fields = json("""{"userId":"$samUid","bookingId":"$b1","collection":"bookings","decision":"approved","fingerprint":"f","reviewedBy":"$leeUid"}""")
        val wrong = writer(db).create("organizations/$ORG/overtimeReviews/wrong-$b1", fields, leeUid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("reviewedAt"))
        // The rules refuse it: Failed with permission-denied (Refused is only the rulebook's "deleted on another device").
        assertEquals("$wrong", "permission-denied", (wrong as? WriteResult.Failed)?.code)
        val right = writer(db).create("organizations/$ORG/overtimeReviews/${samUid}_$b1", fields, leeUid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("reviewedAt"))
        assertEquals(WriteResult.Saved, right)
    }
}
