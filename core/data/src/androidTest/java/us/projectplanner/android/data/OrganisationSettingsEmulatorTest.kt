package us.projectplanner.android.data

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.firestore.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import us.projectplanner.android.data.EmulatorSignIn.step
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreValues
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.payrollTimePolicyTimeline
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * The Organisation settings saves (wave 6 slice 1, A70–A76) against **web's real security rules** on the Firebase
 * emulator (owner answer Q7: web's `firestore.rules` read in place, never copied). Every save goes through the app's own
 * [OrganisationSettingsEditor], [FirestoreWriter] and [FirestoreWriteSink] with the real rulebook; only the server is the
 * emulator. Web `firestore.rules` `organizations/{orgId}` update: an admin (`members[uid] == 'admin'` or the `H` claim),
 * the creator unchanged, and `billingUnchanged()` (the only key the rules refuse outright).
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.OrganisationSettingsEmulatorTest`.
 * The phone emulator reaches the Mac as 10.0.2.2. `demo-` projects never touch a real Firebase project.
 *
 * Runs with `runBlocking`, not `runTest`: the writer's wait must be real time. Claims are the rulebook's own
 * `authClaimsForPerson` (§16), signed in with the Auth emulator's unsigned custom token.
 */
@RunWith(AndroidJUnit4::class)
class OrganisationSettingsEmulatorTest {
    private companion object {
        const val HOST = "10.0.2.2"
        const val PROJECT = "demo-pp-rules"
        const val APP = "organisationSettingsRules"
        const val DENIED = "permission-denied"
        const val ZONE = "Europe/London"

        fun reachable(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 500) }
        }.isSuccess
    }

    /** A new organisation per test, so one test's saves never make another's base stale. */
    /** A whole UUID in capitals, as the iPhone makes it: the admin makes this company through the rules, which take no other id (1.194.1). */
    private val org = UUID.randomUUID().toString().uppercase()

    private fun person(role: String) = JsonObject(
        buildMap {
            put("organizationId", JsonPrimitive(org))
            put("role", JsonPrimitive(role))
            put("permissionLevel", JsonPrimitive(role))
            if (role == "admin") put("permissions", JsonObject(mapOf("adminAccess" to JsonPrimitive(true))))
            if (role == "manager") put("manager", JsonPrimitive(true))
            if (role == "operative") put("permissions", JsonObject(mapOf("operativeMode" to JsonPrimitive(true))))
        },
    )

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

    private suspend fun signIn(auth: FirebaseAuth, user: JsonObject, uid: String = "orgset-" + UUID.randomUUID().toString().take(8)): Session {
        val input = JsonObject(
            mapOf(
                "uid" to JsonPrimitive(uid),
                "user" to user,
                "organizations" to JsonObject(mapOf(org to JsonObject(mapOf("name" to JsonPrimitive("Settings rules"))))),
                "memberships" to JsonObject(emptyMap()),
            ),
        )
        val answer = TestEngine.engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
        EmulatorSignIn.signIn(auth, uid) { it.signInWithCustomToken(unsignedToken(uid, answer["claims"] as JsonObject)) }
        return Session(
            uid = uid, email = null, organizationId = org, organizationName = "Settings rules", timeZone = ZONE,
            permissionLevel = (user["permissionLevel"] as JsonPrimitive).content, user = JsonObject(emptyMap()), userDocument = user,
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

    private fun editor(db: FirebaseFirestore) = OrganisationSettingsEditor(TestEngine.engine, writer(db), OfflineGate(TestEngine.engine), MutableStateFlow(true))

    private val path get() = "organizations/$org"

    /** The organisation as created (web `orgCreateShape`): only the creator in `members`, billing pending, an `invoicing` map. */
    private fun created(adminUid: String): JsonObject = Json.parseToJsonElement(
        """{"name":"Settings rules","creatorUserId":"$adminUid","members":{"$adminUid":"admin"},"billing":{"status":"pending"},
        "countryCode":"GB","bankHolidayRegionId":"GB-ENG-WLS","currencyCode":"GBP","defaultLatitude":53.8,"defaultLongitude":-1.55,
        "invoicing":{"paymentRunMode":"date_ranges","paymentDateMode":"specific_dates",
          "paymentRunDateRanges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}],"paymentDates":["20","5"],
          "noteToUsers":"","lineManagerReminderDaysBeforePayday":2,"keptByAndroid":"sibling"}}""",
    ).jsonObject

    /** Signs the admin in, creates the organisation and adds a manager and an operative to `members` (an admin update). */
    private suspend fun setUp(auth: FirebaseAuth, db: FirebaseFirestore): Triple<Session, String, String> {
        val admin = signIn(auth, person("admin"))
        val doc = created(admin.uid)
        step("the admin creating the organisation") { db.document(path).set(doc.mapValues { FirestoreValues.convert(it.value) }).await() }
        val manager = "orgset-m-" + UUID.randomUUID().toString().take(6)
        val operative = "orgset-o-" + UUID.randomUUID().toString().take(6)
        step("the admin adding a manager and an operative") { db.document(path).update(mapOf("members.$manager" to "manager", "members.$operative" to "operative")).await() }
        return Triple(admin, manager, operative)
    }

    private suspend fun stored(db: FirebaseFirestore) = step("reading the organisation") { db.document(path).get(Source.SERVER).await() }

    private suspend fun policy(org: JsonObject): JsonObject =
        TestEngine.engine.payrollTimePolicyTimeline(org, "2026-12-11", ZONE)!!["current"]!!.jsonObject

    /** P111 (e): the map goes to the address found, stays with a save that leaves it alone, and else to the country's capital. */
    @Test fun theCompanysMapFollowsItsAddress() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val (admin, _, _) = setUp(auth, db)
        val asked = mutableListOf<String>()
        var found: FoundPlace? = FoundPlace(53.4808, -2.2426)
        val e = OrganisationSettingsEditor(
            TestEngine.engine, writer(db), OfflineGate(TestEngine.engine), MutableStateFlow(true),
            addresses = { address, country -> asked += "$address ($country)"; found },
        )
        suspend fun savedNow() = TestEngine.engine.parseCompanyDetails(FirestoreJson.document(stored(db).data.orEmpty()))!!
        suspend fun centre() = stored(db).let { it.getDouble("defaultLatitude") to it.getDouble("defaultLongitude") }
        val company = CompanyDraft(name = "Settings rules", hasOfficeAddress = true, line1 = "2 Deansgate", city = "Manchester", postcode = "M3 1AZ", countryCode = "GB", regionId = "GB-ENG-WLS")
        assertEquals(SettingsSave.Saved, step("saving an address") { e.saveCompany(admin, savedNow(), company, null) })
        assertEquals(53.4808 to -2.2426, centre())
        assertEquals(SettingsSave.Saved, step("saving a new name") { e.saveCompany(admin, savedNow(), company.copy(name = "Settings rules Ltd"), null) })
        assertEquals("the address was not looked up again", listOf("2 Deansgate, Manchester, M3 1AZ (GB)"), asked)
        found = null
        assertEquals(SettingsSave.Saved, step("saving an address nobody finds") { e.saveCompany(admin, savedNow(), company.copy(line1 = "9 Nowhere"), null) })
        assertEquals("London", 51.5074 to -0.1278, centre())
    }

    @Test fun anAdminSavesEveryPage() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val (admin, _, _) = setUp(auth, db)
        val e = editor(db)
        val saved = Json.parseToJsonElement("""{"countryCode":"GB","bankHolidayRegionId":"GB-ENG-WLS"}""").jsonObject

        val company = CompanyDraft(name = "Settings rules Ltd", abbreviation = "srl", hasOfficeAddress = true, line1 = "1 High St", city = "Leeds", postcode = "ls1 1aa", countryCode = "GB", regionId = "GB-ENG-WLS")
        assertEquals(SettingsSave.Saved, step("saving the company page") { e.saveCompany(admin, saved, company, null) })
        assertEquals(SettingsSave.Saved, step("saving the currency") { e.saveCurrency(admin, "EUR") })
        assertEquals(SettingsSave.Saved, step("saving the schedule options") { e.saveScheduleOptions(admin, ScheduleOptionsDraft(customItems = listOf("Yard"), customItemEnabled = mapOf("Yard" to true)), null) })
        val clock = Json.parseToJsonElement("""{"materialOrderCutOff":true,"materialCutOffHour":14,"materialCutOffMinute":30,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}""").jsonObject
        assertEquals(SettingsSave.Saved, step("saving the cut-off") { e.saveCutOff(admin, clock, CutOffDraft(on = true, saturday = true, sunday = false), null) })
        assertEquals("the stored time goes back", 14L, stored(db).getLong("settings.materialCutOff.materialCutOffHour"))
        assertEquals(SettingsSave.Saved, step("saving a cut-off time") { e.saveCutOff(admin, clock, CutOffDraft(on = true, saturday = true, sunday = false, minutes = 9 * 60 + 30), null) })
        val leave = LeaveDefaultsDraft(days = "27.5", startMonth = 4, endMonth = 3, carriesOver = true, maxCarry = "5", regionId = "GB-SCT")
        assertEquals(SettingsSave.Saved, step("saving the leave defaults") { e.saveLeaveDefaults(admin, leave, null) })
        val runs = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("22", "5"), note = "Hello", reminderDays = 3, payePayday = "28")
        assertEquals(SettingsSave.Saved, step("saving the pay runs") { e.savePayRuns(admin, runs, null, reminderChanged = true, payeChanged = true) })
        val base = created(admin.uid)
        val now = policy(base)
        assertEquals(SettingsSave.Saved, step("saving the working hours") { e.applyHoursNow(admin, base, now, JsonObject(now + ("standardDayEnd" to JsonPrimitive("16:30")))) })

        val doc = stored(db)
        assertEquals("Settings rules Ltd", doc.getString("name"))
        assertEquals("ls1 1aa", doc.getString("officePostcode"))
        assertEquals("the map centre is left as stored", 53.8, doc.getDouble("defaultLatitude")!!, 0.0)
        assertEquals(-1.55, doc.getDouble("defaultLongitude")!!, 0.0)
        assertEquals("EUR", doc.getString("currencyCode"))
        assertEquals(listOf("Yard"), doc.get("settings.myScheduleOptions.customItems"))
        assertEquals(9L, doc.getLong("settings.materialCutOff.materialCutOffHour"))
        assertEquals(30L, doc.getLong("settings.materialCutOff.materialCutOffMinute"))
        assertEquals(27.5, doc.getDouble("annualLeaveDefaults.daysPerYear")!!, 0.0)
        assertEquals(4L, doc.getLong("annualLeaveDefaults.startMonth"))
        assertEquals(3L, doc.getLong("annualLeaveDefaults.endMonth"))
        assertEquals(5.0, doc.getDouble("annualLeaveDefaults.maxCarryOverDays")!!, 0.0)
        assertEquals("GB-SCT", doc.getString("bankHolidayRegionId"))
        assertEquals("GB-SCT", doc.getString("settings.bankHolidayRegionId"))
        assertEquals("a sibling settings key is kept", listOf("Yard"), doc.get("settings.myScheduleOptions.customItems"))
        assertEquals(true, doc.getBoolean("settings.materialCutOff.materialCutOffOnSaturday"))
        assertEquals("Hello", doc.getString("invoicing.noteToUsers"))
        assertEquals(3L, doc.getLong("invoicing.lineManagerReminderDaysBeforePayday"))
        assertEquals(28L, doc.getLong("invoicing.payePayday"))
        assertEquals("a sibling invoicing key is kept (field paths only)", "sibling", doc.getString("invoicing.keptByAndroid"))
        assertEquals("16:30", doc.getString("payrollTimePolicy.standardDayEnd"))
        assertEquals("android", doc.getString("updatedFrom"))
        assertEquals(admin.uid, doc.getString("updatedBy"))
        assertEquals("pending", doc.getString("billing.status"))
    }

    /** An organisation with no `invoicing` map yet: the save makes it, as web's and the iPhone's do. */
    @Test fun paymentRunsAreSavedWhenNoneAreStored() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val (admin, _, _) = setUp(auth, db)
        step("removing the payment runs") { db.document(path).update("invoicing", FieldValue.delete()).await() }
        val runs = PayRunsDraft(ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("22", "5"), note = "Hello", reminderDays = 3, payePayday = "28")
        assertEquals(SettingsSave.Saved, step("saving the pay runs") { editor(db).savePayRuns(admin, runs, null, reminderChanged = true, payeChanged = true) })
        val doc = stored(db)
        assertEquals("Hello", doc.getString("invoicing.noteToUsers"))
        assertEquals("date_ranges", doc.getString("invoicing.paymentRunMode"))
        assertEquals(3L, doc.getLong("invoicing.lineManagerReminderDaysBeforePayday"))
        assertEquals(28L, doc.getLong("invoicing.payePayday"))
    }

    @Test fun aScheduledChangeIsSavedThenCancelled() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val (admin, _, _) = setUp(auth, db)
        val base = created(admin.uid)
        val now = policy(base)
        val e = editor(db)
        // A week after today in the organisation's zone (never the phone's).
        val later = LocalDate.now(ZoneId.of(ZONE)).plusDays(7).toString()
        assertEquals(SettingsSave.Saved, step("scheduling a working hours change") { e.scheduleHours(admin, base, now, JsonObject(now + ("standardDayEnd" to JsonPrimitive("16:30"))), later) })
        val scheduled = stored(db)
        assertNotNull(scheduled.get("payrollTimePolicyScheduled"))
        assertEquals("android", scheduled.getString("updatedFrom"))
        // Today's hours are unchanged until then.
        assertNull(scheduled.get("payrollTimePolicy.standardDayEnd"))

        val live = FirestoreJson.of(scheduled.data) as JsonObject
        assertEquals(SettingsSave.Saved, step("cancelling the scheduled change") { e.cancelScheduledHours(admin, live) })
        assertNull(stored(db).get("payrollTimePolicyScheduled"))
    }

    @Test fun theRulesRefuseAManagerAndAnOperative() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val (_, managerUid, operativeUid) = setUp(auth, db)
        for ((uid, role) in listOf(managerUid to "manager", operativeUid to "operative")) {
            val s = signIn(auth, person(role), uid)
            // The app asks the rulebook first (`permissionLevelOf`) and writes nothing.
            assertEquals(role, SettingsSave.NotAllowed, step("the $role saving the currency") { editor(db).saveCurrency(s, "EUR") })
            // Past the app, the server refuses the same write.
            val fields = Json.parseToJsonElement("""{"currencyCode":"EUR","currency":"EUR","settings.currencyCode":"EUR"}""").jsonObject
            val update = step("the $role's update past the app") { writer(db).update(path, RulebookWrite(fields), s.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null) }
            assertEquals("$role: $update", DENIED, (update as? WriteResult.Failed)?.code)
        }
    }

    @Test fun theRulesRefuseABillingKeyEvenFromAnAdmin() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val (admin, _, _) = setUp(auth, db)
        val fields = Json.parseToJsonElement("""{"billing.status":"active"}""").jsonObject
        val update = step("the admin's billing update") { writer(db).update(path, RulebookWrite(fields), admin.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null) }
        assertEquals("billing: $update", DENIED, (update as? WriteResult.Failed)?.code)
        assertEquals("pending", stored(db).getString("billing.status"))
    }

    @Test fun aSecondWorkingHoursSaveOnTheSameBaseIsRefused() = runBlocking<Unit> {
        val (auth, db) = firebase()
        val (admin, _, _) = setUp(auth, db)
        val base = created(admin.uid)
        val now = policy(base)
        val e = editor(db)
        assertEquals(SettingsSave.Saved, step("the first working hours save") { e.applyHoursNow(admin, base, now, JsonObject(now + ("standardDayEnd" to JsonPrimitive("16:30")))) })
        // A second admin page opened before the first save: same base, so the rulebook calls it stale.
        val second = step("the second working hours save") { e.applyHoursNow(admin, base, now, JsonObject(now + ("standardDayEnd" to JsonPrimitive("17:00")))) }
        assertEquals(
            SettingsSave.Invalid("Someone else changed the working hours while you were editing. Your change was not saved — check the latest working hours and try again."),
            second,
        )
        assertEquals("16:30", stored(db).getString("payrollTimePolicy.standardDayEnd"))
        assertFalse(stored(db).getString("payrollTimePolicy.standardDayEnd") == "17:00")
    }
}
