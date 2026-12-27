package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.EmploymentTerms
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PayAmount
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.memberNamePath
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.payEditorStartingValues
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.permissionsWriteMap
import us.projectplanner.android.rulebook.sensitiveProfileDocPath
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.userProfileWriteFields

/**
 * Edit user's writes against **web's real security rules** on the Firebase emulator ([WriterRulesRig]), through
 * [UserEditor] and [us.projectplanner.android.data.write.FirestoreWriter] with the real rulebook:
 *
 * - a manager with the Operatives permission turning Materials and Site audit on for an older operative, whose document
 *   holds few or no toggles (known issue #717). `firestore.rules` lets that manager change a fixed list of keys and
 *   refuses the save for one key more, so only the toggles that changed may be sent (`permissionsWriteMap`,
 *   `userProfileWriteFields`; iOS `FirebaseBackend.patchChangedUserPermissions`);
 * - the same manager saving an operative's pay, employment type and name in one batch (`managerMayChangePayOf`,
 *   `canWriteRateRow`, `memberNames`), and one without the permission refused;
 * - an admin saving someone else's VAT and UTR: the private document, then the old copies off THAT person's
 *   `users/{uid}` (known issue #718; iOS `FirebaseBackend.saveSensitiveProfile`).
 *
 * Skipped (not failed) when the emulators are not running; see [OwnAccountRulesEmulatorTest] for how to run it.
 */
@RunWith(AndroidJUnit4::class)
class UserEditorRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        /** A manager with the Operatives permission. */
        private lateinit var manager: WriterRulesRig.Person
        /** A manager without it. */
        private lateinit var plain: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("edit")
                r.organisation()
                r.securitySwitchesOn()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager", extra = rigObj("operatives" to true))
                plain = r.person("pip", "manager")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine

    /** No email claims, and no stored row is ever read: these people have no Operatives row to copy onto. */
    private object NoClaims : LinkedRowReads {
        override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims = LinkedRowClaims.Read(emptyMap())
        override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead = StoredRowRead.Gone
    }

    private fun editor(who: WriterRulesRig.Person): UserEditor {
        val writer = rig().writer(who.db)
        return UserEditor(engine, writer, FirestorePlannedListener(who.db), MutableStateFlow(true), rowCopier = LinkedRowCopier(engine, writer, NoClaims), reads = FirestoreUserDeleteReads(engine, who.db))
    }

    /** An operative added years ago: no toggle was ever stored, unless [extra] says so. Their document with its `id`. */
    private fun olderOperative(key: String, vararg extra: Pair<String, Any?>): JsonObject {
        val r = rig()
        val id = "$key-${r.run}"
        val document = JsonObject(rigObj(
            "firstName" to "Olly", "lastName" to "Older", "email" to "$id@example.test", "role" to "operative", "operativeMode" to true,
            "organizationId" to r.org, "isActive" to true, "passwordSet" to true,
            "assignedManagerUserId" to manager.uid, "assignedManagerUserIds" to listOf(manager.uid),
        ) + rigObj(*extra))
        r.seed("users", id, document)
        return JsonObject(document + ("id" to JsonPrimitive(id)))
    }

    /** Edit user opened on [stored], as far as a save of toggles or VAT / UTR reads it. */
    private suspend fun opened(stored: JsonObject): EditUserState.Ready {
        val person = engine.parseUserDocument(stored.text("id")!!, JsonObject(stored - "id"), null, WriterRulesRig.ZONE)!!
        val roster = rig().roster() + person
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "—", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = stored, person = person, roster = roster, storedRoster = listOf(stored), members = null,
            level = "operative", isSelf = false, viewerIsAdmin = false, ghost = false, superAdmin = false, canEdit = true,
            sections = EditUserSections(false, true, false, true, false, true, false),
            canChangeLineManager = false, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
            selectedLineManagerIds = listOf(manager.uid), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null,
            allowance = AllowanceToggle("", "", "", on = true), sensitive = SensitiveFields.HeldByAdmin(""), active = true,
            lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "",
            onlineOnlyMessage = "", pendingSyncLabel = "", offline = false,
            linkedRow = LinkedRowInputs(person, roster, rows = emptyList(), privatePay = true),
            entitlement = LeaveEntitlement.of(person),
        )
    }

    private suspend fun stored(id: String): JsonObject = rig().stored(admin.db, "users/$id")!!
    private fun JsonObject.inMap(key: String) = (this["permissions"] as? JsonObject)?.get(key)
    private val on = JsonPrimitive(true)
    private val off = JsonPrimitive(false)

    // MARK: - Materials and Site audit for an older operative (#717)

    @Test fun aManagerWithOperativesTurnsMaterialsOnThenSiteAuditOffForAnOlderOperative() = runBlocking<Unit> {
        val r = rig()
        val older = olderOperative("older")
        val id = older.text("id")!!
        val session = r.session(manager)
        // As the page shows them: Materials is off until it is stored, Site audit is on (`effectivePermissions`, §8).
        val materials = UserEdit(opened(older), toggles = mapOf("materials" to true, "siteAudit" to true))
        assertEquals(UserEditSave.Saved(), editor(manager).save(session, materials))
        val first = stored(id)
        assertEquals(on, first["materials"])
        assertEquals(on, first.inMap("materials"))
        assertEquals(manager.uid, first.text("updatedBy"))
        assertEquals("android", first.text("updatedFrom"))
        for (key in listOf("siteAudit", "projects", "smallWorks", "manager", "dailyOverview")) {
            assertNull("$key was never changed, so it is not stored", first[key])
            assertNull("permissions.$key", first.inMap(key))
        }

        val reopened = opened(JsonObject(first + ("id" to JsonPrimitive(id))))
        assertEquals(UserEditSave.Saved(), editor(manager).save(session, UserEdit(reopened, toggles = mapOf("materials" to false, "siteAudit" to false))))
        val second = stored(id)
        assertEquals(off, second["materials"])
        assertEquals(off, second.inMap("materials"))
        assertEquals(off, second["siteAudit"])
        assertEquals(off, second.inMap("siteAudit"))
    }

    /** Why only the changed ones: every toggle the document lacks, as the app sent before the fix, is refused. */
    @Test fun everyToggleAtOnceIsRefusedForThatManager() = runBlocking<Unit> {
        val r = rig()
        val older = olderOperative("every", "permissions" to mapOf("operativeMode" to true))
        val map = engine.permissionsWriteMap(JsonObject(older + ("materials" to on)), "operative")!!
        val all = RulebookWrite.fromAnswer(engine.userProfileWriteFields(older, JsonObject(map + ("permissions" to map))))!!
        assertTrue("it does send toggles outside the list", "projects" in all.set)
        val result = r.writer(manager.db).update("users/${older.text("id")}", all, manager.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true)
        assertEquals("permission-denied", (result as WriteResult.Failed).code)
    }

    @Test fun aManagerWithoutOperativesIsRefused() = runBlocking<Unit> {
        val r = rig()
        val older = olderOperative("plain")
        val out = editor(plain).save(r.session(plain), UserEdit(opened(older), toggles = mapOf("materials" to true, "siteAudit" to false)))
        assertTrue("$out", out is UserEditSave.Failed)
        assertNull(stored(older.text("id")!!)["materials"])
    }

    // MARK: - The leave entitlement (parity A64)

    /** A manager with Operatives saves days, leave year and carry over; only what changed is stored. */
    @Test fun aManagerWithOperativesSavesTheLeaveEntitlement() = runBlocking<Unit> {
        val r = rig()
        val older = olderOperative("leave")
        val id = older.text("id")!!
        assertEquals(UserEditSave.Saved(), editor(manager).save(r.session(manager), UserEdit(opened(older), leave = LeaveEntitlementChange(daysText = "22,5"))))
        val first = stored(id)
        assertEquals("22.5", first["annualLeaveDaysPerYear"].toString())
        for (key in listOf("annualLeaveYearStartMonth", "annualLeaveYearEndMonth", "annualLeaveCarriesOver", "employmentStartDate")) assertNull(key, first[key])

        val reopened = opened(JsonObject(first + ("id" to JsonPrimitive(id))))
        assertEquals(UserEditSave.Saved(), editor(manager).save(r.session(manager), UserEdit(reopened, leave = LeaveEntitlementChange(startMonth = 4, endMonth = 3, carriesOver = true))))
        val second = stored(id)
        assertEquals("4", second["annualLeaveYearStartMonth"].toString())
        assertEquals("3", second["annualLeaveYearEndMonth"].toString())
        assertEquals(on, second["annualLeaveCarriesOver"])
        assertEquals("22.5", second["annualLeaveDaysPerYear"].toString())
        assertEquals(manager.uid, second.text("updatedBy"))
    }

    /** An admin sets the start date and clears it again. */
    @Test fun anAdminSetsAndClearsTheStartDate() = runBlocking<Unit> {
        val r = rig()
        val older = olderOperative("start")
        val id = older.text("id")!!
        assertEquals(UserEditSave.Saved(), editor(admin).save(r.session(admin), UserEdit(opened(older), leave = LeaveEntitlementChange(startDay = Answered("2026-05-11")))))
        val first = stored(id)
        assertEquals("2026-05-11", first.text("employmentStartDate"))
        val reopened = opened(JsonObject(first + ("id" to JsonPrimitive(id))))
        assertEquals("2026-05-11", reopened.entitlement!!.startDayKey)
        assertEquals(UserEditSave.Saved(), editor(admin).save(r.session(admin), UserEdit(reopened, leave = LeaveEntitlementChange(startDay = Answered(null)))))
        assertNull(stored(id)["employmentStartDate"])
    }

    @Test fun aManagerWithoutOperativesMayNotChangeTheLeaveEntitlement() = runBlocking<Unit> {
        val older = olderOperative("leaveplain")
        val out = editor(plain).save(rig().session(plain), UserEdit(opened(older), leave = LeaveEntitlementChange(daysText = "30")))
        assertTrue("$out", out is UserEditSave.Failed)
        assertNull(stored(older.text("id")!!)["annualLeaveDaysPerYear"])
    }

    // MARK: - Pay, employment type and name (parity A56)

    /** Edit user opened on [stored] with its pay as the page starts from it while `privatePay` is on. */
    private suspend fun openedWithPay(stored: JsonObject): EditUserState.Ready {
        val start = engine.payEditorStartingValues(stored, null, true, rig().org)!!
        val pay = EditPay(
            terms = EmploymentTerms("self_employed"), employmentDate = "", amount = PayAmount(null, "day"), rateShown = null, canChange = true, privatePay = true,
            record = start["record"] as JsonObject, currencySymbol = "£", saveNote = "", history = emptyList(),
        )
        return opened(stored).copy(pay = pay)
    }

    private val payChange = EditPayChange(employmentType = "paye", employmentStartDay = "2099-01-05", rate = Answered(220.0))

    /** `managerMayChangePayOf` and `canWriteRateRow`: a manager who looks after operatives saves all of it in one batch. */
    @Test fun aManagerWithOperativesSavesPayTypeAndName() = runBlocking<Unit> {
        val r = rig()
        val older = olderOperative("pay")
        val id = older.text("id")!!
        val edit = UserEdit(openedWithPay(older), pay = payChange, name = NameEdit("Oliver", "Older"), checksRate = true)
        assertEquals(UserEditSave.Saved(), editor(manager).save(r.session(manager), edit))
        val person = stored(id)
        assertEquals("Oliver", person.text("firstName"))
        for (key in listOf("payBasis", "dayRate")) assertNull("$key stays off the shared document (§8)", person[key])
        val profile = r.stored(admin.db, engine.payProfilePath(r.org, id)!!)!!
        assertEquals("220", profile["dayRate"].toString().removeSuffix(".0"))
        assertEquals("day", profile.text("payBasis"))
        assertEquals("paye", profile.text("employmentType"))
        assertEquals("self_employed", profile.text("employmentTypeTransitionFrom"))
        assertEquals("Oliver", r.stored(admin.db, engine.memberNamePath(r.org, id)!!)!!.text("firstName"))
        val copy = r.stored(admin.db, "organizations/${r.org}/operativeProfiles/$id")!!
        assertEquals(id, copy.text("userId"))
        assertEquals("day", copy.text("payBasis"))
        assertEquals("220", copy["dayRate"].toString().removeSuffix(".0"))
        assertEquals(manager.uid, copy.text("updatedBy"))
        assertEquals("android", copy.text("updatedFrom"))
    }

    /** RULEBOOK "Atomic saves": the pay copy web and the iPhone keep follows, changed where it stands (never written over). */
    @Test fun anAdminsAndAManagersNewRateFollowOntoTheStoredPayCopy() = runBlocking<Unit> {
        val r = rig()
        for (who in listOf(admin, manager)) {
            val older = olderOperative("copy${who.uid.take(3)}")
            val id = older.text("id")!!
            val path = "organizations/${r.org}/operativeProfiles/$id"
            r.seed("organizations/${r.org}/operativeProfiles", id, rigObj("userId" to id, "payBasis" to "hourly", "hourlyRate" to 25, "assignedManagerUserId" to manager.uid))
            assertEquals(UserEditSave.Saved(), editor(who).save(r.session(who), UserEdit(openedWithPay(older), pay = EditPayChange(rate = Answered(220.0)), checksRate = true)))
            val copy = r.stored(admin.db, path)!!
            assertEquals("day", copy.text("payBasis"))
            assertEquals("220", copy["dayRate"].toString().removeSuffix(".0"))
            assertNull("the hourly amount came off", copy["hourlyRate"])
            assertEquals("its other fields stay", manager.uid, copy.text("assignedManagerUserId"))
            assertEquals(who.uid, copy.text("updatedBy"))
        }
    }

    /**
     * 1.181.0 (P811): somebody on 180 a day in another company, with no pay record here. The page starts with no rate, and the
     * first one given here is one row of this company's history, not a second with the other company's rate before it.
     */
    @Test fun theFirstRateOfAnotherCompanysPersonIsOneRowOfHistory() = runBlocking<Unit> {
        val r = rig()
        val visitor = olderOperative(
            "visit", "organizationId" to "other-${r.run}", "payBasis" to "day", "dayRate" to 180, "employmentType" to "self_employed", "createdAt" to "2026-01-05T09:00:00.000Z",
        )
        val id = visitor.text("id")!!
        val session = r.session(admin)
        val page = opened(visitor)
        assertTrue("a rate before it would be dated from here", (page.person["createdAtMs"] ?: JsonNull) != JsonNull)
        val pay = editPay(
            engine, session, visitor, "operative", mayEdit = true, PaySource(null, privatePay = true), RateHistory(emptyList(), emptyList()),
            rigObj("country" to "GB"), "2026-12-25T10:00:00Z",
        )!!
        assertEquals(listOf(null, null, "self_employed", true, "Not set"), listOf(pay.amount.amount, pay.rateShown, pay.terms.type, pay.canChange, pay.typeNotSet))
        assertEquals("nothing touched: not refused", Answered<String>(null), payRateRequired(engine, pay, null))
        assertTrue("touched: a rate is asked for", payRateRequired(engine, pay.copy(rateVisitor = pay.rateVisitor!!.copy(openedEmploymentType = "paye")), null)!!.value != null)

        // 1.189.0: nobody has chosen their type here, so the first rate goes together with one.
        val untyped = UserEdit(page.copy(pay = pay), pay = EditPayChange(rate = Answered(180.0)), checksRate = true)
        assertEquals(UserEditSave.Refused("Choose PAYE or self-employed. The rate is saved together with it.", rateField = true), editor(admin).save(session, untyped))
        val edit = untyped.copy(pay = EditPayChange(employmentType = "self_employed", rate = Answered(180.0)))
        assertEquals(UserEditSave.Saved(), editor(admin).save(session, edit))
        val rows = admin.db.collection("organizations/${r.org}/operativeDayRateHistory").whereEqualTo("userId", id).get().await().documents
        assertEquals("the same amount as there, and still this company's own", listOf(180.0), rows.map { it.getDouble("dayRate") })
        val profile = r.stored(admin.db, engine.payProfilePath(r.org, id)!!)!!
        assertEquals("180" to "self_employed", profile["dayRate"].toString().removeSuffix(".0") to profile.text("employmentType"))
    }

    /** RULEBOOK §11: a mobile alone, by an admin and by a manager who looks after operatives; cleared, the field goes. */
    @Test fun anAdminAndAManagerWithOperativesChangeAndClearAMobile() = runBlocking<Unit> {
        val r = rig()
        for (who in listOf(admin, manager)) {
            val older = olderOperative("mob${who.uid.take(3)}", "mobileNumber" to "07700 900100")
            val id = older.text("id")!!
            assertEquals(UserEditSave.Saved(), editor(who).save(r.session(who), UserEdit(opened(older), mobile = " 07700 900123 ")))
            val changed = stored(id)
            assertEquals("07700 900123", changed.text("mobileNumber"))
            assertEquals(older.text("email"), changed.text("email"))
            assertEquals(UserEditSave.Saved(), editor(who).save(r.session(who), UserEdit(opened(JsonObject(changed + ("id" to JsonPrimitive(id)))), mobile = "")))
            assertNull(stored(id)["mobileNumber"])
        }
    }

    /**
     * 1.182.0 (P776): somebody else's email, as the website changes it: their record, the company's claim on the new address
     * and their own Operatives row; the name on a Managers row already on that address. The claim on the old one stays.
     */
    @Test fun anAdminChangesTheEmailOfSomebodyElseAndAManagerMayNot() = runBlocking<Unit> {
        val r = rig()
        val older = olderOperative("mail")
        val id = older.text("id")!!
        val before = older.text("email")!!
        val after = "new-$before"
        val company = "organizations/${r.org}"
        r.seed("$company/userEmails", before, rigObj("userId" to id))
        r.seed("$company/operatives", "row-$id", rigObj("email" to before, "firstName" to "Olly"))
        r.seed("$company/managers", "man-$id", rigObj("email" to after, "firstName" to "Somebody"))
        val rows = listOf(rigObj("id" to "row-$id", "email" to before))
        val page = opened(older).let { it.copy(viewerIsAdmin = true, canChangeEmail = true, linkedRow = it.linkedRow!!.copy(rows = rows)) }
        fun editorWithRows(who: WriterRulesRig.Person): UserEditor {
            val writer = r.writer(who.db)
            val copier = LinkedRowCopier(engine, writer, FirestoreLinkedRowReads(engine, FirestoreDocumentReader(who.db)))
            return UserEditor(engine, writer, FirestorePlannedListener(who.db), MutableStateFlow(true), rowCopier = copier, reads = FirestoreUserDeleteReads(engine, who.db))
        }

        // The page never offers it to a manager; sent all the same, the server refuses all of it.
        val refused = editorWithRows(manager).save(r.session(manager), UserEdit(page.copy(viewerIsAdmin = false), email = after))
        assertTrue("$refused", refused is UserEditSave.Failed)
        assertEquals(before, stored(id).text("email"))
        assertNull(r.stored(admin.db, "$company/userEmails/$after"))

        assertEquals(UserEditSave.Saved(), editorWithRows(admin).save(r.session(admin), UserEdit(page, email = " New-$before ")))
        val person = stored(id)
        assertEquals(listOf(after, admin.uid, "android"), listOf(person.text("email"), person.text("updatedBy"), person.text("updatedFrom")))
        assertEquals(id, r.stored(admin.db, "$company/userEmails/$after")!!.text("userId"))
        assertEquals("kept, as on the website", id, r.stored(admin.db, "$company/userEmails/$before")!!.text("userId"))
        assertEquals(after, r.stored(admin.db, "$company/operatives/row-$id")!!.text("email"))
        val managerRow = r.stored(admin.db, "$company/managers/man-$id")!!
        assertEquals(listOf("Olly", after), listOf(managerRow.text("firstName"), managerRow.text("email")))
    }

    /**
     * Known issue #1431: Firebase has changed somebody's own sign-in address, and their record and the company's claim are still
     * on the old one. The rules take all three writes in one batch from an operative and from an administrator, and only a phone that asked sends them.
     */
    @Test fun aPersonsOwnNewSignInEmailReachesTheirRecordWhereItWasAskedFor() = runBlocking<Unit> {
        val r = rig()
        for (role in listOf("operative", "admin")) {
            val before = "before-$role-${r.run}@example.test"
            val olly = r.person("ownmail$role", role, extra = rigObj("email" to before))
            r.confirmEmail(olly)
            val claims = "organizations/${r.org}/userEmails"
            r.seed(claims, before, rigObj("userId" to olly.uid))
            val asked = mutableMapOf<String, String>()
            val pending = object : PendingSignInEmail {
                override fun get(uid: String): String? = asked[uid]
                override fun set(uid: String, email: String) { asked[uid] = email }
                override fun clear(uid: String) { asked -= uid }
            }
            val change = OwnEmailChange(engine, r.writer(olly.db), FirestoreUserDeleteReads(engine, olly.db), AuthRepository(FirebaseAuth.getInstance(olly.db.app), engine), pending)
            val signedIn = SignedInUser(olly.uid, olly.email, emailVerified = true)

            change.follow(signedIn)
            assertEquals("not asked for here", before, stored(olly.uid).text("email"))

            asked[olly.uid] = olly.email
            change.follow(signedIn)
            val record = stored(olly.uid)
            assertEquals(listOf(olly.email, olly.uid, "android"), listOf(record.text("email"), record.text("updatedBy"), record.text("updatedFrom")))
            assertEquals(olly.uid, r.stored(admin.db, "$claims/${olly.email}")!!.text("userId"))
            assertNull("the claim on the old one is gone", r.stored(admin.db, "$claims/$before"))
            assertTrue("done", asked.isEmpty())
        }
    }

    /** As the website: a password that starts or ends with a space is sent as typed; the email may still have spaces round it. */
    @Test fun aPasswordWithASpaceAtTheEndSignsIn() = runBlocking<Unit> {
        val who = rig().person("spaces", "operative")
        val auth = FirebaseAuth.getInstance(who.db.app)
        val password = " ${UUID.randomUUID()} "
        auth.currentUser!!.updatePassword(password).await()
        auth.signOut()
        assertEquals(AuthResult.Done, AuthRepository(auth, engine).signIn(" ${who.email} ", password))
        assertEquals(who.uid, auth.currentUser?.uid)
    }

    @Test fun aManagerWithoutOperativesMayNotChangeAMobile() = runBlocking<Unit> {
        val older = olderOperative("mobplain", "mobileNumber" to "07700 900100")
        val out = editor(plain).save(rig().session(plain), UserEdit(opened(older), mobile = "07700 900123"))
        assertTrue("$out", out is UserEditSave.Failed)
        assertEquals("07700 900100", stored(older.text("id")!!).text("mobileNumber"))
    }

    @Test fun aManagerWithoutOperativesMayNotChangePay() = runBlocking<Unit> {
        val older = olderOperative("payplain")
        val out = editor(plain).save(rig().session(plain), UserEdit(openedWithPay(older), pay = payChange, checksRate = true))
        assertTrue("$out", out is UserEditSave.Failed)
        assertNull(rig().stored(admin.db, engine.payProfilePath(rig().org, older.text("id")!!)!!))
        assertNull(rig().stored(admin.db, "organizations/${rig().org}/operativeProfiles/${older.text("id")}"))
    }

    // MARK: - Someone else's VAT and UTR (#718)

    @Test fun anAdminsSaveTakesTheOldCopiesOffThatPersonsDocument() = runBlocking<Unit> {
        val r = rig()
        val older = olderOperative("vat", "utrNumber" to "111", "vatNumber" to "GB1")
        val id = older.text("id")!!
        assertEquals(UserEditSave.Saved(), editor(admin).save(r.session(admin), UserEdit(opened(older), sensitive = "GB999" to "999")))
        val private = r.stored(admin.db, engine.sensitiveProfileDocPath(id)!!)!!
        assertEquals("GB999", private.text("vatNumber"))
        assertEquals("999", private.text("utrNumber"))
        val after = stored(id)
        assertFalse("utrNumber" in after)
        assertFalse("vatNumber" in after)
        assertEquals(admin.uid, after.text("updatedBy"))
    }

    /** The rules let nobody but an admin or the person write the private document: refused, so nothing is taken off. */
    @Test fun aManagersRefusedSaveLeavesTheOldCopies() = runBlocking<Unit> {
        val r = rig()
        val older = olderOperative("keep", "utrNumber" to "111", "vatNumber" to "GB1")
        val out = editor(manager).save(r.session(manager), UserEdit(opened(older), sensitive = "GB999" to "999"))
        assertTrue("$out", out is UserEditSave.Failed)
        val after = stored(older.text("id")!!)
        assertEquals("GB1", after.text("vatNumber"))
        assertEquals("111", after.text("utrNumber"))
        assertTrue(after["updatedBy"].let { it == null || it == JsonNull })
    }
}
