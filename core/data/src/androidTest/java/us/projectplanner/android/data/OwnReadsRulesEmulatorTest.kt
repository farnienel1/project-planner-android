package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.bookingQueryPlan
import us.projectplanner.android.rulebook.text
import java.time.Instant

/**
 * An operative's own bookings and leave as the app lists them ([OrganizationData] on [FirestorePlannedListener], the
 * real rulebook), against **web's real security rules** on the Firebase emulator, with `enforcedReads`, `privatePay` and
 * `operativeOwnLeave` all on for the organisation. The rules accept only the ids stored on the person's own users
 * document and the Operatives rows on their email (`callerOwnsBookingId`), and one other id refuses the whole query.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.OwnReadsRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class OwnReadsRulesEmulatorTest {
    /** How a person's other login is kept, if they have one. */
    private enum class Login { NONE, FORMER, LINKED, UNLINKED }

    companion object {
        private const val NOON = "2026-12-24T12:00:00Z"
        private var rig: WriterRulesRig? = null
        private lateinit var config: JsonObject

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("ownreads")
                r.organisation()
                // For this organisation only: the other classes' organisations keep the switches off.
                val on = JsonArray(listOf(JsonPrimitive(r.org)))
                config = rigObj("enforcedReadsOrganizationIds" to on, "privatePayOrganizationIds" to on, "operativeOwnLeaveOrganizationIds" to on)
                r.seed("platformConfig", "app", config)
                booking(r, "colleague", "colleague-${r.run}")
                leave(r, "colleague", "colleague-${r.run}")
                rig = r
            }
        }

        private fun at(iso: String) = rigObj("__seconds" to Instant.parse(iso).epochSecond)

        private fun booking(r: WriterRulesRig, key: String, operativeId: String) = r.seed(
            "organizations/${r.org}/bookings", "b-$key-${r.run}",
            rigObj("operativeId" to operativeId, "projectId" to "job-1", "date" to at(NOON), "status" to "Confirmed", "timeSlot" to "FULL DAY"),
        )

        private fun leave(r: WriterRulesRig, key: String, userId: String?, operativeId: String? = null) = r.seed(
            "organizations/${r.org}/holidayBookings", "l-$key-${r.run}",
            rigObj(*listOfNotNull(
                userId?.let { "userId" to it }, operativeId?.let { "operativeId" to it },
                "startDate" to at(NOON), "endDate" to at(NOON), "status" to "Approved", "timeSlot" to "FULL DAY",
            ).toTypedArray()),
        )
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    /**
     * A new operative with a booking and a leave record under each id they go by, read as the app reads them: exactly
     * the ones the rules let them have, with nothing refused.
     */
    private fun check(key: String, login: Login, operativesRow: Boolean) = runBlocking {
        val r = rig()
        val other = "$key-other-${r.run}"
        val row = "$key-row-${r.run}"
        val stored = when (login) {
            Login.FORMER -> rigObj("formerUserIds" to listOf(other))
            Login.LINKED -> rigObj("sameEmailUserIds" to listOf(other))
            else -> rigObj()
        }
        val who = r.person(key, "operative", extra = stored)
        if (login == Login.LINKED || login == Login.UNLINKED) r.seed("users", other, JsonObject(who.document - "sameEmailUserIds"))
        if (operativesRow) r.seed("organizations/${r.org}/operatives", row, rigObj("name" to key, "email" to who.email))

        booking(r, "$key-own", who.uid)
        leave(r, "$key-own", who.uid)
        leave(r, "$key-email", who.email) // older iPhone versions stored the email
        if (login != Login.NONE) {
            booking(r, "$key-other", other)
            leave(r, "$key-other", other)
        }
        if (operativesRow) {
            booking(r, "$key-row", row)
            leave(r, "$key-row", null, operativeId = row)
        }
        val seen = listOfNotNull("own", "other".takeIf { login == Login.FORMER || login == Login.LINKED }, "row".takeIf { operativesRow })

        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val org = OrganizationData(
                TestEngine.engine, FirestorePlannedListener(who.db), r.session(who), flowOf(config), flowOf(listOf("2026-12-24")), scope,
                nowMs = { Instant.parse(NOON).toEpochMilli() },
            )
            withTimeout(60_000) {
                // The people lists first: an unlinked users document is only known, and was only asked for, once they are in.
                val known = listOfNotNull(who.uid, other.takeIf { login != Login.NONE }, row.takeIf { operativesRow })
                org.viewer.first { it is ViewerState.Ready && it.viewer.allOwnBookingIds.containsAll(known) }

                val bookings = org.bookings.first { it is Live.Rows && it.serverAnswered } as Live.Rows
                assertEquals("bookings refused", 0, bookings.failedSources)
                assertEquals(seen.map { "b-$key-$it-${r.run}" }.toSet(), bookings.items.mapNotNull { it.text("id") }.toSet())

                val leave = org.leave.first { it is Live.Rows && it.serverAnswered } as Live.Rows
                assertEquals("leave refused", 0, leave.failedSources)
                assertEquals((seen + "email").map { "l-$key-$it-${r.run}" }.toSet(), leave.items.mapNotNull { it.text("id") }.toSet())
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun noSecondLogin() = check("una", Login.NONE, operativesRow = false)
    @Test fun noSecondLoginWithAnOperativesRow() = check("uma", Login.NONE, operativesRow = true)
    @Test fun anOldLoginInFormerUserIds() = check("fred", Login.FORMER, operativesRow = false)
    @Test fun anOldLoginInFormerUserIdsWithAnOperativesRow() = check("fay", Login.FORMER, operativesRow = true)
    @Test fun aLinkedSecondUsersDocument() = check("lin", Login.LINKED, operativesRow = false)

    /** Fails while [ReadViewer.ownBookingIds] holds every id they go by: the whole of both queries was refused. */
    @Test fun anUnlinkedUsersDocumentOnTheSameEmail() = check("tom", Login.UNLINKED, operativesRow = false)

    /** Fails while [ReadViewer.ownBookingIds] holds every id they go by, as above. */
    @Test fun anUnlinkedUsersDocumentOnTheSameEmailWithAnOperativesRow() = check("tia", Login.UNLINKED, operativesRow = true)

    /**
     * Known issue #730 (P727): in a company that is not the person's home company the rules refuse a login they had before,
     * and every id beside it. The claims still say operative here; only the users document's home company differs.
     */
    @Test fun inASecondCompanyAnOldLoginIsRefused() = runBlocking {
        val r = rig()
        val old = "gus-old-${r.run}"
        val who = r.person("gus", "operative", extra = rigObj("formerUserIds" to listOf(old)))
        val org = who.db.collection("organizations").document(r.org)
        suspend fun code(collection: String, field: String, ids: List<String>) =
            (runCatching { org.collection(collection).whereIn(field, ids).get().await() }.exceptionOrNull() as? FirebaseFirestoreException)?.code
        for ((home, expected) in listOf(r.org to null, "home-${r.org}" to FirebaseFirestoreException.Code.PERMISSION_DENIED)) {
            r.seed("users", who.uid, JsonObject(who.document + ("organizationId" to JsonPrimitive(home))))
            for ((collection, field) in listOf("bookings" to "operativeId", "holidayBookings" to "userId")) {
                assertEquals("$collection, their own id, home $home", null, code(collection, field, listOf(who.uid)))
                assertEquals("$collection, an old login too, home $home", expected, code(collection, field, listOf(who.uid, old)))
            }
        }
    }

    /**
     * The same person through the app (known issue #730, P727): it asks for what is theirs in the second company, so their
     * bookings and leave there load. What is filed under the old login is asked for on its own (1.194.0, point 93) and refused
     * here: this company invited neither login. Refused is none, and the data check counts the same reads, so it still
     * compares the rest.
     */
    @Test fun inASecondCompanyTheirBookingsAndLeaveCanBeRead() = inASecondCompany("gil", invitedBoth = false)

    /** The company invited both logins to the same email address (the rules of 1.194.1, RULEBOOK §16): the old booking is there too. */
    @Test fun inACompanyThatInvitedBothLoginsTheOldBookingIsReadToo() = inASecondCompany("ivy", invitedBoth = true)

    private fun inASecondCompany(name: String, invitedBoth: Boolean) = runBlocking {
        val r = rig()
        val old = "$name-old-${r.run}"
        val row = "$name-row-${r.run}"
        val who = r.person(name, "operative", extra = rigObj("formerUserIds" to listOf(old)))
        val stored = JsonObject(who.document + ("organizationId" to JsonPrimitive("home-${r.org}")))
        r.seed("users", who.uid, stored)
        r.seed("organizations/${r.org}/operatives", row, rigObj("name" to name, "email" to who.email))
        if (invitedBoth) for (id in listOf(who.uid, old)) {
            r.seed("invitations", "inv-$id", rigObj("email" to who.email, "organizationId" to r.org, "isUsed" to true, "role" to "operative"))
            r.seed("users/$id/orgMemberships", r.org, rigObj("organizationId" to r.org, "role" to "operative", "status" to "active", "invitationId" to "inv-$id"))
        }
        for ((key, id) in listOf("own" to who.uid, "old" to old, "row" to row)) {
            booking(r, "$name-$key", id)
            leave(r, "$name-$key", id)
        }
        // The session as the app opens it there: the rulebook's `organizationSessionUser` over the stored document.
        val here = r.session(who).copy(otherCompany = OrganizationSessionInputs(rigObj("role" to "operative", "operativeMode" to true), "operative", null, null))
        val session = here.copy(userDocument = TestEngine.engine.sessionUserDocument(here, stored)!!)
        assertEquals("home-${r.org}", session.userDocument.text("homeOrganizationId"))

        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val org = OrganizationData(
                TestEngine.engine, FirestorePlannedListener(who.db), session, flowOf(config), flowOf(listOf("2026-12-24")), scope,
                nowMs = { Instant.parse(NOON).toEpochMilli() },
            )
            withTimeout(60_000) {
                val viewer = (org.viewer.first { it is ViewerState.Ready && it.viewer.allOwnBookingIds.containsAll(listOf(who.uid, old, row)) } as ViewerState.Ready).viewer
                val bookings = org.bookings.first { it is Live.Rows && it.serverAnswered } as Live.Rows
                assertEquals("bookings refused", 0, bookings.failedSources)
                val expected = listOfNotNull("own", "row", if (invitedBoth) "old" else null)
                assertEquals(expected.map { "b-$name-$it-${r.run}" }.toSet(), bookings.items.mapNotNull { it.text("id") }.toSet())
                assertEquals(listOf(old), viewer.formerLoginIds)
                val plan = TestEngine.engine.bookingQueryPlan(viewer.viewer, viewer.ownBookingIds, viewer.enforcedReads, viewer.ownManagerBookingIds, viewer.formerLoginIds)!!
                    .filterIsInstance<PlannedQuery.Where>().filter { it.collection == "bookings" }
                assertEquals("the old login is a read of its own", listOf(listOf(old)), plan.filter { it.skipRefused }.map { it.values })
                val counts = FirestoreDataParityServer(who.db).counts(ParityQuery.Plan(r.org, plan, null))
                assertEquals("the data check: a refused old login is none, never a count that could not be read ($counts)", expected.size.toLong(), counts.sumOf { it ?: -100L })
                val leave = org.leave.first { it is Live.Rows && it.serverAnswered } as Live.Rows
                assertEquals("leave refused", 0, leave.failedSources)
                assertEquals(setOf("l-$name-own-${r.run}", "l-$name-row-${r.run}"), leave.items.mapNotNull { it.text("id") }.toSet())
            }
        } finally {
            scope.cancel()
        }
    }

    /**
     * The person's pay profile and one under a login they had before, which the rules refuse whether or not one is stored:
     * that is "none", answered once. Refused under the id asked for as current, it is not known.
     */
    @Test fun anOldLoginsPayProfileIsNoneAndACurrentOneRefusedIsNotKnown() = runBlocking {
        val r = rig()
        val who = r.person("pam", "operative", extra = rigObj("formerUserIds" to listOf("pam-old-${r.run}")))
        val path = { id: String -> "organizations/${r.org}/payProfiles/$id" }
        r.seed("organizations/${r.org}/payProfiles", "pam-old-${r.run}", rigObj("employmentType" to "paye"))
        val listener = FirestorePlannedListener(who.db)
        suspend fun answer(vararg ids: String) = withTimeout(30_000) {
            listener.listenPayProfiles(ids.map(path)).map(::payProfileAnswer).first { it != PayProfileAnswer.Waiting }
        }
        assertEquals("their own: none stored", PayProfileAnswer.Answered(null), answer(who.uid, "pam-old-${r.run}"))
        assertEquals("refused as the current one", PayProfileAnswer.Unread, answer("colleague-${r.run}", who.uid))
    }

    /** The switches really are on here: a colleague's booking and leave are refused, and so is a query naming both. */
    @Test fun aColleaguesRecordsAreRefused() = runBlocking {
        val r = rig()
        val who = r.person("cass", "operative")
        val org = who.db.collection("organizations").document(r.org)
        val colleague = "colleague-${r.run}"
        for ((collection, field) in listOf("bookings" to "operativeId", "holidayBookings" to "userId")) {
            for (ids in listOf(listOf(colleague), listOf(who.uid, colleague))) {
                val error = runCatching { org.collection(collection).whereIn(field, ids).get().await() }.exceptionOrNull()
                assertTrue("$collection $ids: $error", (error as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED)
            }
        }
    }
}
