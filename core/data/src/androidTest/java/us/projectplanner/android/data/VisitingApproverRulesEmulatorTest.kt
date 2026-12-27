package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseHolidays
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.serverErrorReason
import us.projectplanner.android.rulebook.timesheetDocumentId
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import java.time.Instant

/**
 * Known issue #1353: somebody who is an operative in their own company and a manager, or an administrator, in this one decides
 * here, against **web's real security rules** on the Firebase emulator, with the session the app opens here
 * (`organizationSessionUser`): on leave with the app's own [LeaveDecider], its buttons too, and on one expense of a timesheet with
 * [TimesheetEntryReviewer] (its buttons, and signing a timesheet off, are not in here). A manager who doesn't look after the
 * person is offered nothing on the leave, and the server refuses them the timesheet.
 *
 * Skipped (not failed) when the emulators are not running; how to run it is on [ManagerTimesheetRulesEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class VisitingApproverRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null

        /** An operative at home; here Olly's line manager. */
        private lateinit var manager: WriterRulesRig.Person

        /** An operative at home; here an administrator, and nobody's line manager. */
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var olly: WriterRulesRig.Person

        /** An operative at home; here a manager, but not Olly's. */
        private lateinit var stranger: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("visitappr")
                val other = "org-visitappr-other-${r.run}"
                r.organisation()
                r.organisation(other, "Another company")
                r.securitySwitchesOn()
                fun here(role: String) = rigObj("organizationId" to r.org, "role" to role, "status" to "active")
                manager = r.person("gwen", "operative", organizationId = other, membershipHere = here("manager"))
                stranger = r.person("sten", "operative", organizationId = other, membershipHere = here("manager"))
                admin = r.person("abe", "operative", organizationId = other, membershipHere = here("admin"))
                olly = r.person("olly", "operative", extra = rigObj("assignedManagerUserId" to manager.uid, "assignedManagerUserIds" to listOf(manager.uid)))
                r.seed("organizations", r.org, rigObj("name" to r.orgName, "country" to "GB", "members" to rigObj(manager.uid to "manager", stranger.uid to "manager", admin.uid to "admin", olly.uid to "operative")))
                rig = r
            }
        }
    }

    private val engine get() = TestEngine.engine

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    /** [who]'s session in this company, as the app opens it: the rulebook's `organizationSessionUser` over their own account. */
    private suspend fun here(who: WriterRulesRig.Person, role: String): Session {
        val membership = rigObj("organizationId" to rig().org, "role" to role, "status" to "active")
        val opened = rig().session(who).copy(organizationId = rig().org, otherCompany = OrganizationSessionInputs(membership, role, null, null))
        val document = engine.sessionUserDocument(opened, who.document)!!
        val user = engine.parseUserDocument(who.uid, document, null, WriterRulesRig.ZONE)!!
        val level = engine.permissionLevelOf(user)!!
        assertEquals("their level here", role, level)
        return opened.copy(userDocument = document, user = user, permissionLevel = level)
    }

    @Test fun theyDecideOnLeaveHere() = runBlocking<Unit> {
        val r = rig()
        for ((who, role) in listOf(manager to "manager", admin to "admin", stranger to "manager")) {
            val id = "LEAVE-${who.key}-${r.run}"
            val day = mapOf("__seconds" to Instant.parse("2027-01-11T00:00:00Z").epochSecond)
            r.seed("organizations/${r.org}/holidayBookings", id, rigObj(
                "id" to id, "organizationId" to r.org, "userId" to olly.uid, "startDate" to day, "endDate" to day, "timeSlot" to "FULL DAY", "status" to "pending", "createdAt" to day,
            ))
            val session = here(who, role)
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                val config = PlatformConfigRepository(who.db)
                val org = OrganizationData(
                    engine, FirestorePlannedListener(who.db), session, config.config("platformConfig/app"), flowOf(listOf("2026-12-24")), scope,
                )
                val decider = LeaveDecider(engine, r.writer(who.db), MutableStateFlow(true), signedInUid = { who.uid }, scope = scope, basisWaitMs = 45_000)
                val seen = engine.parseHolidays(listOf(StoredDocument(id, r.stored(olly.db, "organizations/${r.org}/holidayBookings/$id")!!)), WriterRulesRig.ZONE)!!.single()
                // The page's own people: the visiting ones and Olly's line manager are read after the first list.
                val basis = withTimeoutOrNull(60_000) {
                    org.users.first { it is Live.Rows && it.serverAnswered && !it.moreToCome }
                    decider.basis(session, org)
                }
                assertNotNull("$role: who decides", basis)
                val offered = decider.offers(basis!!, seen)
                assertNotNull("$role: the rulebook's answer", offered)
                if (who == stranger) {
                    assertNull("not their line manager", offered!!.value)
                    continue
                }
                assertEquals("$role: the buttons", LeaveDecisionKind.REQUEST, offered!!.value)
                assertEquals(role, LeaveDecisionResult.Saved, decider.decide(session, basis, id, LeaveDecision.Approve, seen))
            } finally {
                scope.cancel()
            }
            val stored = olly.db.document("organizations/${r.org}/holidayBookings/$id").get().await()
            assertEquals(listOf("approved", who.uid), listOf(stored.getString("status"), stored.getString("approvedByUserId")))
        }
    }

    /** Olly's signed sheet with an expense on it, kept without its bookings, as an app before 1.47.0 left one: decided with no page of his labour. */
    @Test fun theyDecideOnATimesheetHere() = runBlocking<Unit> {
        val r = rig()
        val refused = engine.serverErrorReason("permission-denied")!!.value!!
        for ((who, role, start) in listOf(Triple(manager, "manager", "2026-05-01"), Triple(admin, "admin", "2026-06-01"), Triple(stranger, "manager", "2026-07-01"))) {
            val end = start.dropLast(2) + "15"
            val at = mapOf("__seconds" to Instant.parse("${start}T12:00:00Z").epochSecond)
            val id = engine.timesheetDocumentId(olly.uid, start, WriterRulesRig.ZONE)!!
            val path = "organizations/${r.org}/settings/$id"
            r.seed("organizations/${r.org}/settings", id, rigObj(
                "userId" to olly.uid, "weekStartKey" to start, "weekEndKey" to end, "priceWorkEntries" to emptyList<Any>(),
                "expenseEntries" to listOf(mapOf("id" to "EXP-1", "title" to "Parking", "details" to "Site visit", "jobNumber" to "", "date" to at, "amount" to 12.5, "receiptName" to "", "managerDecision" to "pending")),
                "operativeSignedAt" to at, "operativeSignedByName" to "Olly Tester", "operativeSignatureImageBase64" to "c2Ft",
            ))
            // Somebody who may not decide may not read it either: the person's own copy.
            val shown = engine.timesheetLoadedSheet(r.stored(if (who == stranger) olly.db else who.db, path)!!, id, WriterRulesRig.ZONE, listOf(olly.uid), System.currentTimeMillis())!!
            val request = EntryReviewRequest(id, olly.uid, listOf(olly.uid), start, end, SheetReviewer(reviewer = true, subjectSelfSigned = false), shown)
            val reviewer = TimesheetEntryReviewer(engine, r.writer(who.db), OfflineGate(engine), MutableStateFlow(true))
            val outcome = reviewer.decide(here(who, role), request, TimesheetEntryKinds.EXPENSE, "EXP-1", TimesheetEntryDecisions.DECLINED)
            val expense = (olly.db.document(path).get().await().get("expenseEntries") as List<*>).single() as Map<*, *>
            if (who == stranger) assertTrue("not their line manager: $outcome", (outcome as? EntryReviewOutcome.Failed)?.message.orEmpty().contains(refused))
            else assertEquals(role, EntryReviewOutcome.Saved, outcome)
            assertEquals(role, if (who == stranger) "pending" else "declined", expense["managerDecision"])
        }
    }
}
