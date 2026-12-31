package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.offline.SessionListsReplayReads
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.CreateGuard
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.formerPersonOffer
import us.projectplanner.android.rulebook.ghostUpgradeWrites
import us.projectplanner.android.rulebook.parseFormerPeople
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.payeClaimReviewWrites
import us.projectplanner.android.rulebook.sensitiveProfileDocPath
import us.projectplanner.android.rulebook.text
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID

/**
 * Add user, Give app access, Edit user, one's own overtime changed at once, claims and Warning settings against **web's
 * real security rules** on the Firebase emulator (owner answer Q7: web's `firestore.rules` read in place, never copied),
 * with the switches the owner turns on (`enforcedReads`, `privatePay`, `operativeOwnLeave`, and `ghostAccounts`): the
 * app's own reads ([OrganizationData], [AddUserData], [EditUserData], [OvertimeWork], [PayData]) and writers, the real
 * rulebook, each as the person who really does it, and as one the rules must refuse.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.PeopleOvertimeRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class PeopleOvertimeRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        /** The Super Admin, who made the company. */
        private lateinit var sam: WriterRulesRig.Person
        private lateinit var admin: WriterRulesRig.Person
        /** A manager with the Operatives permission. */
        private lateinit var mia: WriterRulesRig.Person
        /** A manager without it, who runs job p1 and has no line manager. */
        private lateinit var max: WriterRulesRig.Person
        /** A manager without it, on no job. */
        private lateinit var pip: WriterRulesRig.Person
        /** An operative whose line manager is Max. */
        private lateinit var lee: WriterRulesRig.Person
        /** At home in another company, a member of this one. */
        private lateinit var vic: WriterRulesRig.Person

        private const val HOME = "home"

        /** Last week: always past, so always open to a change. */
        private val monday: LocalDate = LocalDate.now(ZoneId.of(WriterRulesRig.ZONE)).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1)

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("people")
                r.securitySwitchesOn("ghostAccounts")
                val other = "$HOME-${r.run}"
                r.organisation(other, "Another company")
                vic = r.person("vic", "operative", organizationId = other)
                sam = r.person("sam", "admin", extra = rigObj("isSuperAdmin" to true))
                admin = r.person("ada", "admin")
                mia = r.person("mia", "manager", extra = rigObj("operatives" to true))
                max = r.person("max", "manager")
                pip = r.person("pip", "manager")
                lee = r.person("lee", "operative", extra = rigObj("assignedManagerUserIds" to listOf(max.uid), "assignedManagerUserId" to max.uid))
                r.seed("organizations", r.org, rigObj(
                    "name" to r.orgName, "country" to "GB", "countryCode" to "GB", "currencyCode" to "GBP", "creatorUserId" to sam.uid,
                    "members" to mapOf(
                        sam.uid to "admin", admin.uid to "admin", mia.uid to "manager", max.uid to "manager", pip.uid to "manager", lee.uid to "operative", vic.uid to "operative",
                    ),
                    "payrollTimePolicy" to mapOf("standardDayStart" to "07:30", "standardDayEnd" to "16:00", "unpaidBreakMinutes" to 30, "breakWindowStart" to "12:00", "breakWindowEnd" to "12:30"),
                    // Where the first versions kept them (#592).
                    "settings" to mapOf("warningDetection" to mapOf("detectClashes" to true, "clashLookaheadMode" to "set_days", "clashLookaheadDays" to 14)),
                ))
                for (who in listOf(sam, admin, mia, max, pip, lee)) r.seed("organizations/${r.org}/payProfiles", who.uid, rigObj("employmentType" to "paye"))
                r.seed("organizations/${r.org}/projects", "p1", rigObj(
                    "jobNumber" to "J1", "siteName" to "High Street", "status" to "Active", "managerUserIds" to listOf(max.uid), "assignedManagerUserIds" to listOf(max.uid),
                ))
                r.seed("organizations/${r.org}/deletedPeople", "gone-${r.run}", rigObj("firstName" to "Jane", "surname" to "Gone", "name" to "Jane Gone"))
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine

    private object NoQueue : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    /** What the app holds open for one signed-in person: its reads and writers, all through the rules. */
    private inner class App(val who: WriterRulesRig.Person, val session: Session, val scope: CoroutineScope) {
        val listener = FirestorePlannedListener(who.db)
        val reader = FirestoreDocumentReader(who.db)
        val writer = rig().writer(who.db)
        val config: Flow<PlatformConfigSnapshot> = listener.listenDocument("platformConfig/app")
            .map { PlatformConfigSnapshot(it.documents.firstOrNull()?.data, it.fromCache, failed = it.failedSources > 0) }
        val org = OrganizationData(engine, listener, session, config.map { it.config }, flowOf(listOf(monday.toString())), scope)
        val people = PeopleData(engine, org, listener, session, config, scope)
        val pay = PayData(engine, org, listener, session, scope, platformConfig = config)
        val rosters = NoticeRosterSource { (org.wholeRoster.first() as? Live.Rows)?.items }
        val notices = BookingLeaveNotices(engine, writer, reader, rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
        val told = mutableListOf<NoticeReport>()

        suspend fun roster(): List<JsonObject> = found("the roster", org.wholeRoster) { it as? Live.Rows }.items
    }

    /** [flow]'s first answer [take] accepts, or the last thing it said. */
    private suspend fun <T, R : Any> found(what: String, flow: Flow<T>, take: (T) -> R?): R {
        var last: Any? = "nothing"
        var out: R? = null
        withTimeoutOrNull(30_000) { flow.first { last = it; out = take(it); out != null } }
        return checkNotNull(out) { "$what did not come: ${last.toString().take(1500)}" }
    }

    private suspend fun <T> signedIn(who: WriterRulesRig.Person, block: suspend App.() -> T): T {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        return try {
            App(who, rig().session(who), scope).block()
        } finally {
            scope.cancel()
        }
    }

    private suspend fun stored(path: String): JsonObject? = rig().stored(sam.db, path)

    /** Whether the company has [id]: asked of its people list, as a document that is not there may not be read by id. */
    private suspend fun onRoster(id: String): Boolean = signedIn(sam) { roster().any { it.text("id") == id } }
    private fun id(key: String) = "$key-${UUID.randomUUID().toString().take(8)}"

    // MARK: - Add user and Give app access

    private suspend fun App.addContext(): AddUserContext {
        val data = AddUserData(engine, listener, session, org, config.map { it.config })
        return found("Add user", data.context()) { (it as? AddUserContextState.Ready)?.context?.takeIf { c -> c.claimedEmails != null && c.privatePay && c.ghostAccountsEnabled } }
    }

    /** Set-up emails asked for: organisation, email, invitation. */
    private val emails = mutableListOf<Triple<String, String, String>>()

    /** The app's writer with ids the test can look up: [ids] in the order the writer asks for them. */
    private fun App.adder(vararg ids: String, saver: NewRecordSaver = records()): UserAdder {
        val next = ids.iterator()
        return UserAdder(
            engine, writer, listener, MutableStateFlow(true), { invite -> emails += Triple(invite.organizationId, invite.email, invite.invitationId); null },
            FirestoreUserDeleteReads(engine, who.db), saver, newId = { next.next() }, notices = { rows, actor -> notices.companyActivity(rows, actor).also { told += it } },
        )
    }

    private val leave = NewLeave(enabled = true, daysPerYear = 28.0, startMonth = 1, endMonth = 12, carriesOver = false)

    private fun newInvite(email: String, level: String, lineManagers: List<String>, none: Boolean = false, employment: String = "self_employed") = NewInvite(
        firstName = "New", surname = email.substringBefore('@'), email = email, mobileNumber = "07700900123", level = level, employmentType = employment,
        toggles = if (level == "operative") mapOf("operativeMode" to true, "materials" to true) else emptyMap(), lineManagerIds = lineManagers, hasNoLineManager = none,
        rate = 180.0, leave = leave, vatNumber = "", utrNumber = "", tradeTypePreset = "electrician",
    )

    /** An admin and the Super Admin invite each user type; the operative's rate, tax numbers and notice go with it. */
    @Test fun adminsInviteEveryUserType() = runBlocking<Unit> {
        rig()
        // The last one is an admin with no line manager, who then approves their own leave and timesheets.
        for (who in listOf(admin, sam)) for ((level, alone) in listOf("operative" to false, "manager" to false, "admin" to false, "admin" to true)) signedIn(who) {
            val user = id("inv")
            val invitation = id("invitation")
            val email = "$user@example.test"
            val self = if (alone) mapOf("annualLeaveSelfBook" to true, "timesheetSelfSign" to true) else null
            val invite = newInvite(email, level, if (alone) emptyList() else listOf(max.uid), none = alone).let { it.copy(vatNumber = "GB123", utrNumber = "1234567890", toggles = self ?: it.toggles) }
            assertEquals("$level by ${who.key}, alone $alone", AddUserResult.Created(null, null, null), adder(user, invitation).invite(session, addContext(), invite, nameConfirmed = true))
            val person = stored("users/$user")!!
            assertEquals(email, person.text("email"))
            for (field in listOf("dayRate", "payBasis", "employmentType", "vatNumber", "utrNumber")) assertNull("$field is not on the shared document", person[field])
            assertEquals("180", stored(engine.payProfilePath(session.organizationId, user)!!)!!["dayRate"].toString().removeSuffix(".0"))
            assertEquals("GB123", rig().stored(who.db, engine.sensitiveProfileDocPath(user)!!)!!.text("vatNumber"))
            assertEquals(who.uid, rig().stored(who.db, "invitations/$invitation")!!.text("invitedBy"))
            assertEquals(user, stored("organizations/${session.organizationId}/userEmails/$email")!!.text("userId"))
            assertEquals(Triple(session.organizationId, email, invitation), emails.last())
            if (level == "operative") assertTrue("$told", told.single().let { it.written > 0 && it.notWritten == 0 }) else assertTrue(told.isEmpty())
        }
    }

    /**
     * The old ids of a deleted person go onto the new person's own document (§11, 1.59.0), less one a colleague goes by since
     * (1.187.0), and pressed again nothing more is added. The company's people are read by its admin through the rules.
     */
    @Test fun anAdminLinksADeletedPersonsOldRecordsToWhoIsInvited() = runBlocking<Unit> {
        rig()
        signedIn(admin) {
            val user = id("back")
            val old = id("old")
            val taken = id("taken")
            val email = "$user@example.test"
            val colleague = id("cal")
            rig().seed("users", colleague, rigObj(
                "firstName" to "Cal", "surname" to "League", "email" to "$colleague@example.test", "role" to "operative", "operativeMode" to true,
                "organizationId" to session.organizationId, "isActive" to true, "formerUserIds" to listOf(taken),
            ))
            val jane = engine.parseFormerPeople(listOf(StoredDocument(old, rigObj("displayName" to "Jane Gone", "email" to email, "personIds" to listOf(old, taken)))))!!
            val offer = engine.formerPersonOffer(jane)!!
            val adder = adder(user, id("invitation"))
            val invite = newInvite(email, "operative", listOf(max.uid))
            assertEquals(AddUserResult.Created(null, null, null), adder.invite(session, addContext(), invite, nameConfirmed = true, former = FormerLink.Link(offer)))
            assertNull(adder.linkOldRecords(session, UnlinkedRecords(user, offer, "")))
            val person = stored("users/$user")!!
            assertEquals(JsonArray(listOf(JsonPrimitive(old))), person["formerUserIds"])
            assertEquals(admin.uid, person.text("updatedBy"))
        }
    }

    /** A manager with Operatives adds an operative, with the rate; the same manager may not add a manager. */
    @Test fun aManagerWithOperativesInvitesAnOperativeOnly() = runBlocking<Unit> {
        rig()
        signedIn(mia) {
            val user = id("mop")
            val context = addContext()
            val invite = newInvite("$user@example.test", "operative", listOf(mia.uid))
            assertEquals(AddUserResult.Created(null, null, null), adder(user, id("invitation")).invite(session, context, invite, nameConfirmed = true))
            assertEquals("operative", stored("users/$user")!!.text("role"))
            assertNotNull(stored(engine.payProfilePath(session.organizationId, user)!!))
            assertTrue("$told", told.single().let { it.written > 0 && it.notWritten == 0 })
            val other = id("mman")
            assertTrue(adder(other, id("invitation")).invite(session, context, newInvite("$other@example.test", "manager", listOf(mia.uid)), true) is AddUserResult.Refused)
            assertFalse(onRoster(other))
        }
    }

    /**
     * What a first try leaves when the person themselves was not saved, as another app's can: the open [invitation], and the
     * company's claim on [email] naming [user], an account that is not there. The rules refuse a look at it.
     */
    private suspend fun App.halfSaved(user: String, email: String, level: String, lineManager: String, invitation: String) {
        assertEquals(AddUserResult.Created(null, null, null), adder(user, invitation).invite(session, addContext(), newInvite(email, level, listOf(lineManager)), nameConfirmed = true))
        rig().remove("users", user)
        rig().remove("organizations/${session.organizationId}/payProfiles", user)
        found("the list without them", org.wholeRoster) { live -> (live as? Live.Rows)?.takeIf { rows -> rows.items.none { it.text("id") == user } } }
        assertTrue((reader.serverOnly("users/$user") as DocumentRead.Failed).refused)
        assertEquals(user, stored("organizations/${session.organizationId}/userEmails/$email")!!.text("userId"))
        assertEquals(email, rig().stored(who.db, "invitations/$invitation")!!.text("email"))
        told.clear()
    }

    /** Tried again after a half-saved first try, by each person who may add them: the person is added whole, under the id the claim names. */
    @Test fun aSecondTryAddsWhoAHalfSavedFirstOneLeftOut() = runBlocking<Unit> {
        rig()
        val tries = listOf(admin, sam).flatMap { who -> listOf("operative", "manager", "admin").map { who to it } } + (mia to "operative")
        for ((who, level) in tries) signedIn(who) {
            val user = id("again")
            val email = "$user@example.test"
            val lineManager = if (who === mia) mia.uid else max.uid
            halfSaved(user, email, level, lineManager, id("invitation"))
            val invitation = id("invitation")
            val result = adder(invitation).invite(session, addContext(), newInvite(email, level, listOf(lineManager)), nameConfirmed = true)
            assertEquals("$level by ${who.key}", AddUserResult.Created(null, null, null), result)
            assertEquals(email, stored("users/$user")!!.text("email"))
            assertEquals(level, stored("users/$user")!!.text("role"))
            assertEquals("180", stored(engine.payProfilePath(session.organizationId, user)!!)!!["dayRate"].toString().removeSuffix(".0"))
            assertEquals(user, stored("organizations/${session.organizationId}/userEmails/$email")!!.text("userId"))
            assertEquals(who.uid, rig().stored(who.db, "invitations/$invitation")!!.text("invitedBy"))
            assertEquals(Triple(session.organizationId, email, invitation), emails.last())
        }
    }

    /** The same leftovers do not stop an admin giving a ghost that email. */
    @Test fun aGhostGetsTheEmailAHalfSavedFirstTryLeft() = runBlocking<Unit> {
        rig()
        for (who in listOf(admin, sam)) signedIn(who) {
            val ghost = newGhost("gusagain")
            val gone = id("again")
            val email = "$gone@example.test"
            halfSaved(gone, email, "operative", max.uid, id("invitation"))
            val invitation = id("invitation")
            val given = adder(invitation).giveAppAccess(session, ghostDocument(ghost), email)
            assertEquals(who.key, AppAccessResult.Given(email, null, UnsentInvite(session.organizationId, email, invitation, session.uid)), given)
            assertEquals(email, stored("users/$ghost")!!.text("email"))
            assertEquals(ghost, stored("organizations/${session.organizationId}/userEmails/$email")!!.text("userId"))
        }
    }

    /** A manager without Operatives is refused by the app, and by the rules when the app is told otherwise. */
    @Test fun aPlainManagerAddsNobody() = runBlocking<Unit> {
        rig()
        signedIn(pip) {
            val user = id("no")
            val context = addContext()
            val invite = newInvite("$user@example.test", "operative", listOf(pip.uid))
            assertEquals(AddUserResult.Refused(UserAdder.NOT_ALLOWED_MESSAGE), adder().invite(session, context, invite, nameConfirmed = true))
            val out = adder(user, id("invitation")).invite(session, context.copy(canManageOperatives = true), invite, nameConfirmed = true)
            assertTrue("$out", out is AddUserResult.Failed)
            assertFalse(onRoster(user))
            assertNull(stored("organizations/${session.organizationId}/userEmails/$user@example.test"))
        }
    }

    private suspend fun App.newGhost(key: String): String {
        val ghost = id(key)
        val draft = NewGhost(ghost, "Gus", ghost, "day", 150.0, listOf(max.uid), leave)
        assertEquals(AddUserResult.Created(null, null, null), adder(ghost).createGhost(session, addContext(), draft, nameConfirmed = true))
        assertTrue("$told", told.last().let { it.written > 0 && it.notWritten == 0 })
        assertNotNull(stored(engine.payProfilePath(session.organizationId, ghost)!!))
        return ghost
    }

    private suspend fun ghostDocument(id: String) = JsonObject(stored("users/$id")!! + ("id" to JsonPrimitive(id)))

    @Test fun adminsGiveAGhostAppAccess() = runBlocking<Unit> {
        rig()
        for (who in listOf(admin, sam)) signedIn(who) {
            val ghost = newGhost("gus")
            val invitation = id("invitation")
            val email = "$ghost@example.test"
            val given = adder(invitation).giveAppAccess(session, ghostDocument(ghost), " ${email.uppercase()} ")
            assertEquals(AppAccessResult.Given(email, null, UnsentInvite(session.organizationId, email, invitation, session.uid)), given)
            assertEquals(email, stored("users/$ghost")!!.text("email"))
            assertEquals(who.uid, stored("users/$ghost")!!.text("updatedBy"))
            assertEquals(ghost, stored("organizations/${session.organizationId}/userEmails/$email")!!.text("userId"))
            assertEquals(email, rig().stored(who.db, "invitations/$invitation")!!.text("email"))
            // Send again only asks for the same email: nothing is written.
            assertNull(adder().resendSetupEmail(given.let { (it as AppAccessResult.Given).invite }))
            assertEquals(2, emails.count { it.third == invitation })
        }
    }

    /** A manager with Operatives makes a ghost but may not invite them: the app says so, and the rules refuse the writes. */
    @Test fun aManagerMakesAGhostButGivesNoAppAccess() = runBlocking<Unit> {
        rig()
        signedIn(mia) {
            val ghost = newGhost("mgus")
            val email = "$ghost@example.test"
            val document = ghostDocument(ghost)
            assertTrue(adder(id("invitation")).giveAppAccess(session, document, email) is AppAccessResult.Refused)
            val asAdmin = JsonObject(admin.document + ("id" to JsonPrimitive(admin.uid)))
            val plan = engine.ghostUpgradeWrites(asAdmin, session.organizationId, ghost, document, email, id("invitation"), who.uid, who.uid)!!
            val forced = writer.batch(
                listOf(
                    BatchWrite.UpdateDocument(plan.userPath, RulebookWrite(plan.userSet, plan.userRemove), withMetadata = false, serverTimeFields = listOf("updatedAt")),
                    BatchWrite.SetDocument(plan.invitationPath, plan.invitation, withMetadata = false, serverTimeFields = listOf("createdAt")),
                    BatchWrite.SetDocument(plan.claimPath, plan.claim, withMetadata = false),
                ),
                who.uid, SyncWriteTrigger.USER_ACTION,
            )
            assertEquals("permission-denied", (forced as WriteResult.Failed).code)
            assertEquals("", stored("users/$ghost")!!.text("email").orEmpty())
        }
    }

    /**
     * A ghost on a slow signal: the answer is lost and Firestore sends it again. The person who is there by then stays as a
     * colleague left them (known issue 1642), once, with the pay profile and the word to the admins.
     */
    @Test fun aManagersGhostWhoseAnswerWasLostIsAddedOnce() = runBlocking<Unit> {
        rig()
        for (adding in listOf(mia, admin)) signedIn(adding) {
            val ghost = id("lostgus")
            // Not awaited: this runs on the thread Firestore answers on.
            val sink = SentTwice(FirestoreWriteSink(who.db)) { admin.db.document("users/$ghost").update("firstName", "Guy") }
            val lost = FirestoreWriter(engine, sink, PendingWrites(), createGuard = CreateGuard.App)
            val draft = NewGhost(ghost, "Gus", ghost, "day", 150.0, listOf(max.uid), leave)
            val result = adder(saver = NewRecordSaver(engine, lost, scope)).createGhost(session, addContext(), draft, nameConfirmed = true)
            assertTrue("$result", result is AddUserResult.Created)
            admin.db.waitForPendingWrites().await()
            assertEquals("Guy", rig().stored(admin.db, "users/$ghost")!!.text("firstName"))
            assertTrue("$told", told.single().let { it.written > 0 && it.notWritten == 0 })
            assertNotNull(stored(engine.payProfilePath(session.organizationId, ghost)!!))
            assertEquals(1, roster().count { it.text("surname") == ghost })
        }
    }

    // MARK: - Edit user

    private fun App.sent() = SentInvitations(engine, FirestoreUserDeleteReads(engine, who.db))

    /** Edit user as the app opens it, once it is all read and [ready]. */
    private suspend fun App.edit(id: String, ready: (EditUserState.Ready) -> Boolean = { true }): EditUserState.Ready =
        found("Edit user", EditUserData(engine, listener, session, people, org, invitations = sent()).state(id)) {
            (it as? EditUserState.Ready)?.takeIf { page -> !page.offline && page.linkedRow != null && ready(page) }
        }

    private fun App.editor() = UserEditor(
        engine, writer, listener, MutableStateFlow(true), rowCopier = LinkedRowCopier(engine, writer, FirestoreLinkedRowReads(engine, reader)), reads = FirestoreUserDeleteReads(engine, who.db),
    )

    /** An operative with a row on the Operatives list, as both apps file them. */
    private fun operative(key: String, vararg extra: Pair<String, Any?>): Pair<String, String> {
        val r = rig()
        val id = id(key)
        val row = "row-$id"
        r.seed("users", id, JsonObject(rigObj(
            "firstName" to "Olly", "surname" to id, "email" to "$id@example.test", "role" to "operative", "operativeMode" to true, "permissions" to mapOf("operativeMode" to true),
            "organizationId" to r.org, "isActive" to true, "passwordSet" to true, "assignedManagerUserIds" to listOf(max.uid), "assignedManagerUserId" to max.uid,
        ) + rigObj(*extra)))
        r.seed("organizations/${r.org}/payProfiles", id, rigObj("employmentType" to "paye"))
        r.seed("organizations/${r.org}/userEmails", "$id@example.test", rigObj("userId" to id))
        r.seed("organizations/${r.org}/operatives", row, rigObj("name" to "Olly $id", "email" to "$id@example.test", "isActive" to true))
        return id to row
    }

    private suspend fun row(id: String) = stored("organizations/${rig().org}/operatives/$id")!!

    /** The trade, the mobile and the leave figures, by each person who may, with the copy onto the person's own Operatives row. */
    @Test fun tradeAndLeaveAreSavedWithTheirRosterRow() = runBlocking<Unit> {
        rig()
        for (who in listOf(mia, admin, sam)) signedIn(who) {
            val (id, row) = operative("trade")
            val change = UserEdit(edit(id), trade = TradePick("electrician", ""), leave = LeaveEntitlementChange(daysText = "25", carriesOver = true), mobile = " 07700 900123 ")
            assertEquals(who.key, UserEditSave.Saved(), editor().save(session, change))
            assertEquals("electrician", stored("users/$id")!!.text("tradeTypePreset"))
            assertEquals("25", stored("users/$id")!!["annualLeaveDaysPerYear"].toString())
            assertEquals("electrician", row(row).text("tradeTypePreset") ?: row(row).text("tradeType"))
            assertEquals("the mobile goes on their row too (§11)", "07700 900123", row(row).text("phone"))
        }
    }

    /** Off and on again, by each person who may. The membership goes with it for an admin. */
    @Test fun aPersonIsTurnedOffAndOnAgain() = runBlocking<Unit> {
        rig()
        for (who in listOf(mia, admin, sam)) for (on in listOf(false, true)) signedIn(who) {
            val (id, row) = operative("active", "isActive" to !on)
            rig().seed("organizations/${rig().org}/operatives", row, rigObj("name" to "Olly $id", "email" to "$id@example.test", "isActive" to !on))
            rig().seed("users/$id/orgMemberships", rig().org, rigObj("role" to "operative", "isActive" to !on))
            assertEquals("${who.key} $on", UserEditSave.Saved(), editor().save(session, UserEdit(edit(id), active = on)))
            assertEquals(JsonPrimitive(on), stored("users/$id")!!["isActive"])
            assertEquals(JsonPrimitive(on), row(row)["isActive"])
        }
    }

    /**
     * Known issue #734: an admin edits somebody at home in another company. Their membership here is read and written, with
     * this company's name, line manager and Operatives entry; their own account is as it was, and stays active there.
     */
    @Test fun somebodyAtHomeInAnotherCompanyIsEditedForThisOneOnly() = runBlocking<Unit> {
        val r = rig()
        val row = "row-${vic.uid}"
        val membership = "users/${vic.uid}/orgMemberships/${r.org}"
        val recordsHere = "organizations/${r.org}/memberDetails"
        val pick = LineManagerPick(listOf(max.uid), none = false)
        for (who in listOf(admin, sam)) signedIn(who) {
            r.seed("users/${vic.uid}/orgMemberships", r.org, rigObj("role" to "operative", "accountActive" to true))
            r.seed("organizations/${r.org}/operatives", row, rigObj("name" to "Vic Tester", "email" to vic.email, "isActive" to true))
            r.remove(recordsHere, vic.uid)
            val account = stored("users/${vic.uid}")

            val page = edit(vic.uid) { it.active }
            assertEquals(who.key, listOf(true, true, true, false, false), listOf(page.canEdit, page.canChangePhoto, page.canChangeMobile, page.canDelete, page.deleteAllowed))
            assertFalse("their email is to read: only an admin of their own company may change it", page.canChangeEmail)
            assertEquals("Change this in ${page.person.text("firstName")}'s own company.", page.emailElsewhereMessage)
            assertEquals(SensitiveFields.OtherCompanys, page.sensitive)
            assertEquals(who.key, UserEditSave.Saved(), editor().save(session, UserEdit(page, lineManagers = pick, name = NameEdit("Vicky", who.key), active = false)))
            assertEquals(JsonPrimitive(false), stored(membership)!!["accountActive"])
            assertEquals("Vicky", stored("organizations/${r.org}/memberNames/${vic.uid}")!!.text("firstName"))
            assertEquals(max.uid, stored("organizations/${r.org}/memberLineManagers/${vic.uid}")!!.text("assignedManagerUserId"))
            assertEquals(JsonPrimitive(false), row(row)["isActive"])
            assertEquals("which entry went off is noted (1.191.0)", JsonArray(listOf(JsonPrimitive("operatives/$row"))), stored(membership)!!["entriesTurnedOff"])

            // The page now says so, and a name saved later leaves them off on this company's Operatives list.
            val off = edit(vic.uid) { !it.active && it.selectedLineManagerIds == listOf(max.uid) }
            assertEquals(who.key, UserEditSave.Saved(), editor().save(session, UserEdit(off, name = NameEdit("Victor", who.key))))
            assertEquals(JsonPrimitive(false), row(row)["isActive"])
            // 1.195.0: the trade and the mobile are this company's own record of them, and on its entry; their account keeps its own.
            assertEquals(who.key, UserEditSave.Saved(), editor().save(session, UserEdit(off, trade = TradePick("electrician", ""))))
            assertEquals(who.key, UserEditSave.Saved(), editor().save(session, UserEdit(off, mobile = "07700 900199")))
            val details = stored("$recordsHere/${vic.uid}")!!
            assertEquals(listOf("electrician", "07700 900199", who.uid), listOf("tradeTypePreset", "mobileNumber", "updatedBy").map { details.text(it) })
            assertEquals("07700 900199" to JsonPrimitive(false), row(row).let { it.text("phone") to it["isActive"] })
            // On again: the entry that was noted, and the note goes.
            assertEquals(who.key, UserEditSave.Saved(), editor().save(session, UserEdit(edit(vic.uid) { !it.active }, active = true)))
            assertEquals(JsonPrimitive(true) to JsonPrimitive(true), stored(membership)!!["accountActive"] to row(row)["isActive"])
            assertFalse("entriesTurnedOff" in stored(membership)!!)
            assertEquals("nothing of their account changed", account, stored("users/${vic.uid}"))
        }
        // A manager with Operatives sees the page only, the rules keep the membership from her, and this company's entry says it.
        r.seed("organizations/${r.org}/operatives", row, rigObj("name" to "Vic Tester", "email" to vic.email, "isActive" to false))
        signedIn(mia) {
            val page = edit(vic.uid) { !it.active }
            assertEquals(false to true, page.canEdit to page.activeKnown)
            val asked = found("the membership", listener.listenDocument(membership)) { it.takeIf { rows -> rows.failedSources > 0 || !rows.fromCache } }
            assertEquals(1, asked.failedSources)
        }
    }

    /** Change user type of the same person, there and back: this company's member list and membership, never their own account. */
    @Test fun theUserTypeOfSomebodyAtHomeInAnotherCompanyChangesHereOnly() = runBlocking<Unit> {
        val r = rig()
        r.seed("users/${vic.uid}/orgMemberships", r.org, rigObj("role" to "operative", "accountActive" to true))
        for (who in listOf(admin, sam)) signedIn(who) {
            val account = stored("users/${vic.uid}")
            for ((old, kind) in listOf("operative" to "manager", "manager" to "operative")) {
                val out = editor().changeType(session, edit(vic.uid) { it.level == old }, kind, emptyMap())
                assertTrue("${who.key}, $kind: $out", out is UserEditSave.Saved && out.note != null)
                val membership = stored("users/${vic.uid}/orgMemberships/${r.org}")!!
                assertEquals("only their user type changed there", kind to JsonPrimitive(true), membership.text("role") to membership["accountActive"])
                assertEquals(kind, (stored("organizations/${r.org}")!!["members"] as JsonObject).text(vic.uid))
            }
            assertEquals("nothing of their account changed", account, stored("users/${vic.uid}"))
        }
    }

    /** Line managers of somebody who has joined: an admin's to change; the app and the rules refuse a manager with Operatives. */
    @Test fun lineManagersAreSavedByAdminsOnly() = runBlocking<Unit> {
        rig()
        val change = LineManagerPick(listOf(pip.uid), none = false)
        for (who in listOf(admin, sam)) signedIn(who) {
            val (id, _) = operative("line")
            assertEquals(who.key, UserEditSave.Saved(), editor().save(session, UserEdit(edit(id), lineManagers = change)))
            assertEquals(pip.uid, stored("users/$id")!!.text("assignedManagerUserId"))
        }
        signedIn(mia) {
            val (id, _) = operative("joined")
            val page = edit(id)
            assertEquals(UserEditSave.Refused(page.lineManagerLockedMessage), editor().save(session, UserEdit(page, lineManagers = change)))
            val out = editor().save(session, UserEdit(page.copy(canChangeLineManager = true), lineManagers = change))
            assertTrue("$out", out is UserEditSave.Failed)
            assertEquals(max.uid, stored("users/$id")!!.text("assignedManagerUserId"))
        }
    }

    /**
     * Known issue #150 (8), RULEBOOK §11: a manager with Operatives changes the line manager of an operative they invited,
     * from Android and from the iPhone (which files the invitation under their email), until that person joins.
     */
    @Test fun aManagerChangesTheLineManagerOfSomebodyTheyInvitedUntilTheyJoin() = runBlocking<Unit> {
        val r = rig()
        val change = LineManagerPick(listOf(pip.uid), none = false)
        fun invited(id: String, by: String, used: Boolean = false) = r.seed("invitations", "sent-$id", rigObj(
            "email" to "$id@example.test", "organizationId" to r.org, "invitedBy" to by, "role" to "operative", "permissions" to mapOf("operativeMode" to true), "isUsed" to used,
        ))
        signedIn(mia) {
            val fresh = id("invited")
            val invite = newInvite("$fresh@example.test", "operative", listOf(mia.uid))
            assertEquals(AddUserResult.Created(null, null, null), adder(fresh, id("invitation")).invite(session, addContext(), invite, nameConfirmed = true))
            val (iphone, _) = operative("iphone", "passwordSet" to false)
            invited(iphone, by = mia.email)
            for (person in listOf(fresh, iphone)) {
                val page = edit(person) { it.canChangeLineManager }
                assertEquals(person, UserEditSave.Saved(), editor().save(session, UserEdit(page, lineManagers = change)))
                assertEquals(pip.uid, stored("users/$person")!!.text("assignedManagerUserId"))
            }

            // They joined: the same page is read only again, and the rules refuse a change sent from the one still open.
            val open = edit(iphone) { it.canChangeLineManager }
            r.seed("users", iphone, JsonObject(stored("users/$iphone")!! - "updatedAt" + ("passwordSet" to JsonPrimitive(true))))
            invited(iphone, by = mia.email, used = true)
            val back = LineManagerPick(listOf(max.uid), none = false)
            val late = editor().save(session, UserEdit(open, lineManagers = back))
            assertTrue("$late", late is UserEditSave.Failed)
            val joined = edit(iphone) { !it.canChangeLineManager }
            assertEquals(UserEditSave.Refused(joined.lineManagerLockedMessage), editor().save(session, UserEdit(joined, lineManagers = back)))
            assertEquals(pip.uid, stored("users/$iphone")!!.text("assignedManagerUserId"))

            // Whoever else invited somebody: none of hers, so theirs stays locked.
            val (other, _) = operative("theirs", "passwordSet" to false)
            invited(other, by = admin.uid)
            assertNull(sent().sentTo(session, "$other@example.test"))
            assertFalse(edit(other).canChangeLineManager)
        }
        // A manager without Operatives may not read invitations at all: no invitation, not an error.
        signedIn(pip) { assertNull(sent().sentTo(session, "nobody-${r.run}@example.test")) }
    }

    /** Change user type, both ways, with the company's own member list and the membership; a manager's jobs lose them. */
    @Test fun adminsChangeTheUserType() = runBlocking<Unit> {
        val r = rig()
        for (who in listOf(admin, sam)) signedIn(who) {
            val (id, _) = operative("type")
            r.seed("users/$id/orgMemberships", r.org, rigObj("role" to "operative"))
            assertEquals(who.key, UserEditSave.Saved(), editor().changeType(session, edit(id), "manager", emptyMap()))
            assertEquals("manager", stored("users/$id")!!.text("role"))
            assertEquals("manager", (stored("organizations/${r.org}")!!["members"] as JsonObject).text(id))
            r.seed("organizations/${r.org}/projects", "job-$id", rigObj(
                "jobNumber" to "J2", "siteName" to "Low Street", "status" to "Active", "managerUserIds" to listOf(id, max.uid), "assignedManagerUserIds" to listOf(id, max.uid),
            ))
        }
        for (who in listOf(admin, sam)) signedIn(who) {
            val id = id("mgr")
            r.seed("users", id, rigObj(
                "firstName" to "Mo", "surname" to id, "email" to "$id@example.test", "role" to "manager", "manager" to true, "permissions" to mapOf("manager" to true),
                "organizationId" to r.org, "isActive" to true, "passwordSet" to true, "assignedManagerUserIds" to listOf(max.uid), "assignedManagerUserId" to max.uid,
            ))
            r.seed("organizations/${r.org}/projects", "job-$id", rigObj(
                "jobNumber" to "J3", "siteName" to "Low Street", "status" to "Active", "managerUserIds" to listOf(id, max.uid), "assignedManagerUserIds" to listOf(id, max.uid),
            ))
            assertEquals(who.key, UserEditSave.Saved(), editor().changeType(session, edit(id), "operative", emptyMap()))
            assertEquals("operative", stored("users/$id")!!.text("role"))
            assertEquals(listOf(JsonPrimitive(max.uid)), (stored("organizations/${r.org}/projects/job-$id")!!["assignedManagerUserIds"] as JsonArray).toList())
        }
    }

    /** A manager without Operatives: the page is view only, and the rules refuse a change sent anyway. */
    @Test fun aPlainManagerChangesNobody() = runBlocking<Unit> {
        rig()
        val (id, _) = operative("plain")
        signedIn(pip) {
            val page = edit(id)
            assertEquals(false, page.canEdit)
            val sections = EditUserSections(lineManagers = false, allowance = true, sensitive = false, permissions = true, changeUserType = false, activeAction = true, adminMembershipWrite = false, trade = true)
            val open = page.copy(sections = sections, entitlement = LeaveEntitlement.of(page.person))
            for (change in listOf(
                UserEdit(open, trade = TradePick("plumber", "")),
                UserEdit(open, leave = LeaveEntitlementChange(daysText = "40")),
                UserEdit(open, active = false),
            )) {
                val out = editor().save(session, change)
                assertTrue("$out", out is UserEditSave.Failed)
            }
            val after = stored("users/$id")!!
            assertEquals(JsonPrimitive(true), after["isActive"])
            assertTrue("tradeTypePreset" !in after && "annualLeaveDaysPerYear" !in after)
        }
    }

    // MARK: - One's own overtime, changed at once

    private val sunday get() = monday.plusDays(6)

    private fun at(day: LocalDate) = JsonObject(mapOf("__seconds" to JsonPrimitive(day.atTime(LocalTime.NOON).atZone(ZoneId.of(WriterRulesRig.ZONE)).toEpochSecond())))

    /** A labour booking of [person] on job p1, 07:30–19:00: overtime after 16:00 on a weekday, all of it on a Sunday. */
    private fun labour(person: WriterRulesRig.Person, day: LocalDate, bookedBy: String = admin.uid): String {
        val id = id("labour")
        rig().seed("organizations/${rig().org}/bookings", id, rigObj(
            "operativeId" to person.uid, "operativeName" to person.key, "projectId" to "p1", "jobCollection" to "projects", "jobNumber" to "J1", "siteName" to "High Street",
            "date" to at(day), "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "19:00", "status" to "Confirmed", "bookedByUserId" to bookedBy,
        ))
        return id
    }

    /** An own schedule booking: at the office, or on job p1. */
    private fun schedule(person: WriterRulesRig.Person, day: LocalDate, office: Boolean): String {
        val id = id("site")
        rig().seed("organizations/${rig().org}/managerSiteBookings", id, JsonObject(rigObj(
            "id" to id, "organizationId" to rig().org, "userId" to person.uid, "date" to at(day), "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "19:00",
            "bookedByUserId" to person.uid,
        ) + if (office) rigObj("locationType" to "office") else rigObj("locationType" to "project", "locationId" to "p1", "jobCollection" to "projects", "jobNumber" to "J1", "siteName" to "High Street")))
        return id
    }

    private suspend fun App.overtime(booking: String): Pair<OvertimePage, OvertimeLineItem> =
        found("overtime with $booking", OvertimeWork(engine, pay, org, listener, session).page(who.uid, monday.toString(), sunday.toString())) { load ->
            (load as? PayLoad.Ready)?.takeUnless { it.offline }?.value?.let { page -> page.lines.firstOrNull { it.bookingId == booking }?.let { page to it } }
        }

    private val removed = mutableListOf<CancelledBooking>()
    private fun App.records() = NewRecordSaver(engine, writer, CoroutineScope(Dispatchers.IO))

    private fun App.overtimeActions() = OvertimeActions(
        engine, session, writer, records(), OfflineGate(engine), MutableStateFlow(true),
        cancelled = object : BookingCancelledNotices { override fun bookingCancelled(removed: CancelledBooking) { this@PeopleOvertimeRulesEmulatorTest.removed += removed } },
    )

    private val tick = rigObj("action" to "approve")
    private val strike = rigObj("action" to "strike")
    private val change = rigObj("action" to "edit", "start" to "07:30", "end" to "18:00", "multiplier" to 2)

    /** The "Hours changed" rows about [booking], read by the person they went to. */
    private suspend fun hoursChanged(reader: WriterRulesRig.Person, booking: String): List<JsonObject> = signedIn(reader) {
        found("the inbox", listener.listen(session.organizationId, listOf(PlannedQuery.Where("notifications", "userId", "==", listOf(who.uid))))) { it.takeIf { rows -> !rows.fromCache } }
            .documents.map { it.data }.filter { it.text("relatedId") == booking }
    }

    @Test fun adminsAndTheJobsManagerChangeTheirOwnOvertimeAtOnce() = runBlocking<Unit> {
        val r = rig()
        for (who in listOf(admin, sam, max)) signedIn(who) {
            val base = "organizations/${r.org}"
            // Tick: only the review.
            val ticked = labour(who, monday)
            overtime(ticked).let { (page, item) ->
                assertEquals("${who.key}: at once", OvertimeWork.DIRECT, item.mode)
                assertEquals("${who.key} ticks", OvertimeWriteResult.Saved(), overtimeActions().direct(page, item, tick))
            }
            assertEquals("approved", stored("$base/overtimeReviews/${who.uid}_$ticked")!!.text("decision"))
            // Cross on a weekday: cut back to the standard day.
            val trimmed = labour(who, monday.plusDays(1))
            overtime(trimmed).let { (page, item) -> assertEquals("${who.key} crosses", OvertimeWriteResult.Saved(), overtimeActions().direct(page, item, strike)) }
            assertEquals("16:00", stored("$base/bookings/$trimmed")!!.text("workEndTime"))
            // The cog: other hours and another rate.
            val changed = labour(who, monday.plusDays(2))
            overtime(changed).let { (page, item) -> assertEquals("${who.key} changes", OvertimeWriteResult.Saved(), overtimeActions().direct(page, item, change)) }
            assertEquals("18:00", stored("$base/bookings/$changed")!!.text("workEndTime"))
            // Cross on a Sunday, booked by someone else: the booking goes, and whoever booked it is told.
            val booker = if (who === admin) sam else admin
            val gone = labour(who, sunday, bookedBy = booker.uid)
            overtime(gone).let { (page, item) -> assertEquals("${who.key} crosses a Sunday", OvertimeWriteResult.Saved(), overtimeActions().direct(page, item, strike)) }
            assertNull(stored("$base/bookings/$gone"))
            assertEquals(who.uid, stored("$base/deletedBookings/$gone")!!.text("deletedBy"))
            assertEquals("deleted", stored("$base/overtimeReviews/${who.uid}_$gone")!!.text("decision"))
            // The rulebook tells nobody about a day that has passed, so the same booking is sent as if it were next week's.
            val delete = removed.single { it.bookingId == gone }
            assertEquals(NoticeReport(), cancelledNotifier().send(delete))
            val nextWeek = rigObj("seconds" to sunday.plusWeeks(2).atTime(LocalTime.NOON).atZone(ZoneId.of(WriterRulesRig.ZONE)).toEpochSecond())
            val told = cancelledNotifier().send(delete.copy(stored = JsonObject(delete.stored + ("date" to nextWeek))))
            assertTrue("$told", told.written == 1 && told.notWritten == 0)
            // Max runs the job himself, so nobody is left to tell; an admin's change is told to Max.
            assertEquals(if (who === max) 0 else 1, hoursChanged(max, trimmed).size)
        }
    }

    private fun App.cancelledNotifier(): BookingCancelledNotifier {
        val context = ReplaySessionContext()
        context.opened(SessionListsReplayReads(session, org.viewer, org.jobs, org.managers, profile = { flowOf(AccountLoad.Loading) }, users = org.wholeRoster, operatives = org.operatives))
        return BookingCancelledNotifier(engine, context, rosters, reader, notices, scope)
    }

    /** Their own schedule: at the office (the manager's own to write) and on the job they run. */
    @Test fun theirOwnScheduleIsChangedAtOnceToo() = runBlocking<Unit> {
        val r = rig()
        for (who in listOf(admin, sam, max, pip)) for (office in listOf(true, false)) {
            // Pip runs no job, so a day of his on one is not his to change.
            if (who === pip && !office) continue
            signedIn(who) {
                val booking = schedule(who, monday.plusDays(3), office)
                val (page, item) = overtime(booking)
                assertEquals("${who.key} office $office", OvertimeWork.DIRECT, item.mode)
                assertEquals("${who.key} office $office", OvertimeWriteResult.Saved(), overtimeActions().direct(page, item, strike))
                assertEquals("16:00", stored("organizations/${r.org}/managerSiteBookings/$booking")!!.text("workEndTime"))
                val whole = schedule(who, sunday, office)
                // Nothing of a Sunday would be left, and only the Schedule removes a day from an own schedule: not allowed, nothing sent.
                overtime(whole).let { (p, i) -> assertEquals("${who.key} office $office, Sunday", OvertimeWriteResult.NotAllowed, overtimeActions().direct(p, i, strike)) }
                assertEquals("19:00", stored("organizations/${r.org}/managerSiteBookings/$whole")!!.text("workEndTime"))
            }
        }
    }

    /** A manager on somebody else's job, and an operative, send theirs for approval; the rules refuse a change made at once. */
    @Test fun everybodyElseIsRefused() = runBlocking<Unit> {
        val r = rig()
        for (who in listOf(pip, lee)) signedIn(who) {
            val booking = labour(who, monday)
            val (page, item) = overtime(booking)
            assertEquals(who.key, OvertimeWork.REQUEST, item.mode)
            assertEquals(OvertimeWriteResult.NotAllowed, overtimeActions().direct(page, item, tick))
            for (decision in listOf(tick, strike, change)) {
                val out = overtimeActions().direct(page, item.copy(mode = OvertimeWork.DIRECT), decision)
                assertEquals("${who.key} $decision", "permission-denied", (out as OvertimeWriteResult.Failed).code)
            }
            assertEquals("19:00", stored("organizations/${r.org}/bookings/$booking")!!.text("workEndTime"))
            assertNull(stored("organizations/${r.org}/overtimeReviews/${who.uid}_$booking"))
        }
    }

    // MARK: - Claims

    private object NoStore : ObjectStore {
        override suspend fun put(path: String, file: File, contentType: String) = Unit
        override suspend fun delete(path: String) = Unit
    }

    private fun App.claimEditor() =
        PayeClaimEditor(engine, writer, records(), reader, StorageUploader(engine, NoStore), OfflineGate(engine), MutableStateFlow(true), signedInUid = { who.uid })

    private suspend fun App.claims(person: WriterRulesRig.Person, kind: String, rows: Int): PayeClaims =
        found("$kind claims of ${person.key}", pay.claims(person.uid, kind, monday.toString(), sunday.toString())) { load ->
            (load as? PayLoad.Ready)?.takeUnless { it.offline }?.value?.takeIf { it.visible && it.items.size == rows }
        }

    /** The person's own evidence entry, as an upload leaves it. */
    private fun evidence(who: WriterRulesRig.Person, name: String) =
        rigObj("path" to "organizations/${rig().org}/payeClaims/${who.uid}/${who.uid}_$name.jpg", "name" to "Photo 1", "kind" to "photo", "contentType" to "image/jpeg")

    /** A claim is added and edited by its owner, approved by their line manager and an admin, and by nobody else. */
    @Test fun claimsAreSavedAndReviewed() = runBlocking<Unit> {
        val r = rig()
        for (kind in listOf(PayeClaimKinds.PRICE_WORK, "expense")) {
            val draft = JsonObject(rigObj("title" to "Tiling", "details" to "", "jobNumber" to "J1", "amount" to "120.5") + if (kind == "expense") rigObj("date" to monday.toString()) else rigObj(
                "startDate" to monday.toString(), "endDate" to monday.plusDays(1).toString(), "approvedByUserId" to max.uid,
            ))
            signedIn(lee) {
                val page = claims(lee, kind, rows = 0)
                assertTrue(page.writable)
                assertEquals(kind, ClaimOutcome.Saved, claimEditor().save(session, kind, null, draft, listOf(evidence(who, "1")), emptyList(), page.subject, page.approverRoster, "GBP"))
            }
            signedIn(lee) {
                val page = claims(lee, kind, rows = 1)
                val edited = JsonObject(draft + ("title" to JsonPrimitive("Tiling again")))
                val out = claimEditor().save(session, kind, page.items.single(), edited, listOf(evidence(who, "1"), evidence(who, "2")), emptyList(), page.subject, page.approverRoster, "GBP")
                assertEquals("$kind edited", ClaimOutcome.Saved, out)
            }
            for (who in listOf(max, admin)) signedIn(who) {
                val page = claims(lee, kind, rows = 1)
                assertTrue("${who.key} reviews", page.reviewer)
                val item = page.items.single()
                val plan = engine.payeClaimReviewWrites(page.items, mapOf(item.text("id")!! to "approved"), emptyList(), lee.uid, page.personIds, who.uid)!!
                val out = claimEditor().approve(session, plan)
                assertTrue("${who.key} $kind $out", out is ClaimOutcome.SavedWithMessage)
            }
            signedIn(pip) {
                val item = stored("organizations/${r.org}/${if (kind == "expense") "expenseItems" else "priceWorkItems"}/${claimId(kind)}")!!
                val row = JsonObject(item + ("id" to JsonPrimitive(claimId(kind))) + ("kind" to JsonPrimitive(kind)))
                val plan = engine.payeClaimReviewWrites(listOf(row), mapOf(claimId(kind) to "approved"), emptyList(), lee.uid, listOf(lee.uid), who.uid)!!
                val out = claimEditor().approve(session, plan)
                assertTrue("$kind $out", out is ClaimOutcome.Failed)
            }
        }
    }

    private suspend fun claimId(kind: String): String = signedIn(lee) { claims(lee, kind, rows = 1).items.single().text("id")!! }

    // MARK: - Warning settings, and people who are not on the users list

    @Test fun onlyAdminsSaveTheWarningSettings() = runBlocking<Unit> {
        val r = rig()
        val draft = WarningsDraft(days = 10, includeWeekends = true, excluded = listOf(lee.uid))
        for (who in listOf(admin, sam)) signedIn(who) {
            val editor = OrganisationSettingsEditor(engine, writer, OfflineGate(engine), MutableStateFlow(true))
            assertEquals(who.key, SettingsSave.Saved, editor.saveWarnings(session, draft, null))
            val after = stored("organizations/${r.org}")!!
            assertEquals("10", (after["warningDetection"] as JsonObject)["clashLookaheadDays"].toString())
            // The older place is left as it was: it is read only while the new one is missing.
            assertEquals("14", ((after["settings"] as JsonObject)["warningDetection"] as JsonObject)["clashLookaheadDays"].toString())
        }
        for (who in listOf(mia, lee)) signedIn(who) {
            val editor = OrganisationSettingsEditor(engine, writer, OfflineGate(engine), MutableStateFlow(true))
            assertEquals(who.key, SettingsSave.NotAllowed, editor.saveWarnings(session, draft, null))
            val sent = writer.update("organizations/${r.org}", RulebookWrite(rigObj("warningDetection.detectClashes" to false)), who.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true)
            assertEquals(who.key, "permission-denied", (sent as WriteResult.Failed).code)
        }
    }

    /** Somebody at home in another company is on this company's roster for its staff; a deleted person keeps their name. */
    @Test fun visitingAndFormerPeopleAreRead() = runBlocking<Unit> {
        val r = rig()
        for (who in listOf(admin, sam, mia, pip)) signedIn(who) {
            assertTrue("${who.key} sees Vic", roster().any { it.text("id") == vic.uid })
            assertEquals(who.key, listOf("gone-${r.run}"), found("former people", org.formerPeople) { it?.takeIf { rows -> rows.isNotEmpty() } }.map { it.text("id") })
        }
        signedIn(lee) {
            assertTrue(roster().isNotEmpty())
            // Deleted people's names are for staff: the app never asks as an operative, and the rules refuse it.
            assertEquals(emptyList<JsonObject>(), found("former people", org.formerPeople) { it })
            val asked = found("deleted people", listener.listen(r.org, listOf(PlannedQuery.All("deletedPeople")))) { it.takeIf { rows -> rows.failedSources > 0 || !rows.fromCache } }
            assertEquals(1, asked.failedSources)
        }
    }
}
