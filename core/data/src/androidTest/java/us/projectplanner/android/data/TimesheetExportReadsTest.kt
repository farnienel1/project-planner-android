package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetDecisionsApply
import us.projectplanner.android.rulebook.timesheetSelfSignedAll
import java.time.Instant

/**
 * What an export prices each person from ([TimesheetExportReads]), from stored documents through the real rulebook: only
 * what the server gave counts, and pay that may be stored elsewhere is never read as "no pay". Ada is the admin, Olga the
 * organisation's creator without the stored Super Admin flag, Ollie an operative.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetExportReadsTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun s(v: String) = JsonPrimitive(v)
    private fun at(iso: String) = JsonObject(mapOf("seconds" to JsonPrimitive(Instant.parse(iso).epochSecond), "nanoseconds" to JsonPrimitive(0)))
    private fun doc(id: String, vararg pairs: Pair<String, JsonElement>) = StoredDocument(id, JsonObject(pairs.toMap()))
    private fun user(id: String, role: String, vararg more: Pair<String, JsonElement>) = doc(
        id, "organizationId" to s("orgA"), "email" to s("$id@example.test"), "role" to s(role), "firstName" to s(id.replaceFirstChar(Char::uppercase)),
        "surname" to s("Tester"), "passwordSet" to JsonPrimitive(true), "employmentType" to s("self_employed"), "payBasis" to s("day"), "dayRate" to JsonPrimitive(255), *more,
    )

    private val stored: Map<String, List<StoredDocument>> = mapOf(
        "organization" to listOf(doc("orgA", "name" to s("Acme Build"), "countryCode" to s("GB"), "currencyCode" to s("GBP"), "creatorUserId" to s("olga"))),
        "users" to listOf(user("ada", "admin"), user("olga", "admin", "timesheetSelfSign" to JsonPrimitive(true)), user("ollie", "operative")),
        "bookings" to listOf(doc(
            "b1", "operativeId" to s("ollie"), "projectId" to s("p1"), "date" to at("2026-12-02T00:00:00Z"), "timeSlot" to s("FULL DAY"), "status" to s("Confirmed"),
        )),
    )

    /** Answers from [stored]; the collections in [cached] only ever come from the phone's copy. */
    private class Listener(
        private val stored: Map<String, List<StoredDocument>>, private val cached: Set<String> = emptySet(),
        /** Documents the security rules do not let Ada read one by one. */
        private val refused: Set<String> = emptySet(),
    ) : PlannedListener {
        /** Each collection asked for, with the field it was asked by ("bookings by operativeId"): the organisation's shared lists ask too. */
        val asked = mutableSetOf<String>()
        private fun rows(name: String, docs: List<StoredDocument>) = PlannedRows(docs, name in cached, 0)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            synchronized(asked) { asked += queries.map { if (it is PlannedQuery.Where) "${it.collection} by ${it.field}" else it.collection } }
            return flowOf(PlannedRows(queries.flatMap { q ->
                val docs = stored[q.collection].orEmpty()
                when (q) {
                    is PlannedQuery.Where -> docs.filter { (it.data[q.field] as? JsonPrimitive)?.content in q.values }
                    is PlannedQuery.Documents -> docs.filter { it.id in q.ids }
                    else -> docs
                }
            }.distinctBy { it.id }, queries.any { it.collection in cached }, 0))
        }
        override fun listenUsers(organizationId: String) = flowOf(rows("users", stored["users"].orEmpty()))
        override fun listenOrganization(organizationId: String) = flowOf(rows("organization", stored["organization"].orEmpty()))
        override fun listenDocument(path: String): Flow<PlannedRows> {
            val (name, id) = path.split('/').takeLast(2)
            return flowOf(PlannedRows(stored[name].orEmpty().filter { it.id == id && id !in refused }, false, if (id in refused) 1 else 0))
        }
        /** As Firestore's own listener: a former login's document the rules refuse is "none here", not a failed read. */
        override fun listenOldLoginDocument(path: String): Flow<PlannedRows> = listenDocument(path).map { it.copy(failedSources = 0) }
    }

    /** Ada's reads. Real time, not a test clock: the reads' own limits would otherwise run out while the engine works. */
    private suspend fun read(people: List<String>, listener: Listener = Listener(stored), config: JsonObject? = null, labour: Boolean = true, waitMs: Long = 20_000): ExportInputs {
        val raw = stored.getValue("users").first { it.id == "ada" }.data
        val session = Session("ada", "ada@example.test", "orgA", "Acme Build", zone, "admin", engine.parseUserDocument("ada", raw, null, zone)!!, raw)
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val platform = flowOf(PlatformConfigSnapshot(config, fromCache = false, failed = false))
            val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope)
            val pay = PayData(engine, org, listener, session, scope, platformConfig = platform)
            return TimesheetExportReads(engine, org, listener, session, pay, platform, waitMs).read(people, labour)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun ready(people: List<String>, listener: Listener = Listener(stored), config: JsonObject? = null, labour: Boolean = true): ExportInputs.Ready {
        val read = read(people, listener, config, labour)
        assertTrue("$read", read is ExportInputs.Ready)
        return read as ExportInputs.Ready
    }

    private val privatePay = JsonObject(mapOf("privatePay" to JsonPrimitive(true)))

    /** A person's own bookings, as an export prices them; the list of jobs reads the organisation's bookings anyway. */
    private val ownBookings = setOf("bookings by operativeId", "managerSiteBookings by userId")

    @Test fun aPersonIsPricedFromWhatTheServerGave() = runBlocking<Unit> {
        val listener = Listener(stored)
        val read = ready(listOf("ollie", "someone-who-left"), listener)
        assertEquals("GBP", read.currency)
        val ollie = read.people.values.single()
        assertEquals(listOf("Ollie Tester", ExportPayStatus.READY), listOf(ollie.name, ollie.pay))
        assertEquals(listOf("b1"), ollie.inputs.bookings.map { it.text("id") })
        assertTrue(ollie.inputs.bookingsFromServer && ollie.inputs.rateHistoryLoaded && ollie.inputs.payProfileLoaded)
        assertTrue("${listener.asked}", listener.asked.containsAll(ownBookings))
    }

    @Test fun aDrawnCopyNeedsNoBookings() = runBlocking<Unit> {
        val listener = Listener(stored)
        val ollie = ready(listOf("ollie"), listener, labour = false).people.getValue("ollie")
        assertEquals(ExportPayStatus.READY, ollie.pay)
        assertEquals(emptySet<String>(), listener.asked intersect ownBookings)
    }

    /** Their private pay is still asked for: web and the iPhone hold a signed copy's PDF back too when it cannot be read. */
    @Test fun aDrawnCopyStillWaitsForTheirPrivatePay() = runBlocking<Unit> {
        val listener = Listener(stored, cached = setOf("payProfiles"))
        val read = read(listOf("ollie"), listener, privatePay, waitMs = 3_000, labour = false) as ExportInputs.Ready
        assertNotEquals(ExportPayStatus.READY, read.people.getValue("ollie").pay)
        assertEquals(emptySet<String>(), listener.asked intersect ownBookings)
    }

    @Test fun bookingsOnlyThePhoneHasAreNotLoaded() = runBlocking<Unit> {
        val read = read(listOf("ollie"), Listener(stored, cached = setOf("bookings")), waitMs = 3_000) as ExportInputs.Ready
        val inputs = read.people.getValue("ollie").inputs
        assertFalse(inputs.bookingsLoaded || inputs.bookingsFromServer)
        assertTrue(inputs.bookingsFailed)
    }

    @Test fun peopleOnlyThePhoneHasStopTheExport() = runBlocking<Unit> {
        assertEquals(ExportInputs.NotLoaded, read(listOf("ollie"), Listener(stored, cached = setOf("users")), waitMs = 3_000))
    }

    @Test fun theCreatorCountsAsTheSuperAdmin() = runBlocking<Unit> {
        val people = ready(listOf("olga", "ollie")).people
        assertEquals(JsonPrimitive(true), people.getValue("olga").inputs.person["organizationSuperAdmin"])
        assertEquals(listOf(true, false), engine.timesheetSelfSignedAll(listOf(people.getValue("olga").inputs.person, people.getValue("ollie").inputs.person)))
    }

    @Test fun privatePayIsTheirOwnProfiles() = runBlocking<Unit> {
        val docs = stored + ("payProfiles" to listOf(doc("ollie", "userId" to s("ollie"), "dayRate" to JsonPrimitive(300))))
        val ollie = ready(listOf("ollie"), Listener(docs), privatePay).people.getValue("ollie")
        assertEquals(ExportPayStatus.READY, ollie.pay)
        assertEquals("ollie", ollie.inputs.payProfile!!.text("subjectId"))
    }

    private val movedOver = stored.getValue("users").map { if (it.id == "ollie") user("ollie", "operative", "formerUserIds" to JsonArray(listOf(s("ollie-old")))) else it }

    /** Their pay is stored under the login they had before: it is theirs. */
    @Test fun privatePayUnderAFormerLoginIsTheirs() = runBlocking<Unit> {
        val docs = stored + mapOf("users" to movedOver, "payProfiles" to listOf(doc("ollie-old", "userId" to s("ollie-old"), "dayRate" to JsonPrimitive(300))))
        val ollie = ready(listOf("ollie"), Listener(docs), privatePay).people.getValue("ollie")
        assertEquals(ExportPayStatus.READY, ollie.pay)
        assertEquals("ollie-old", ollie.inputs.payProfile!!.text("subjectId"))
    }

    /** A former login the rules refuse has no profile, as on web and the iPhone: nobody is held back for it. */
    @Test fun aFormerLoginTheRulesRefuseHoldsNobodyBack() = runBlocking<Unit> {
        val ollie = ready(listOf("ollie"), Listener(stored + ("users" to movedOver), refused = setOf("ollie-old")), privatePay).people.getValue("ollie")
        assertEquals(ExportPayStatus.READY, ollie.pay)
        assertNull(ollie.inputs.payProfile)
    }

    /**
     * RULEBOOK §7 and §8, 1.190.0, on the real rulebook: a change of employment type on the pay profile whose day no calendar has
     * leaves the pay unread; an old type with no day beside it is no change ([payTypeUnread]).
     */
    @Test fun aChangeOfPayTypeWithNoReadableDayIsPayNotRead() = runBlocking<Unit> {
        val odd = JsonPrimitive(1_796_601_600_000_000_000)
        suspend fun pay(vararg day: Pair<String, JsonElement>): String {
            val profile = doc("ollie", "userId" to s("ollie"), "employmentType" to s("self_employed"), "employmentTypeTransitionFrom" to s("paye"), *day)
            return ready(listOf("ollie"), Listener(stored + ("payProfiles" to listOf(profile))), privatePay).people.getValue("ollie").pay
        }
        assertEquals(
            listOf(ExportPayStatus.READY, ExportPayStatus.READY, ExportPayStatus.READY, ExportPayStatus.FAILED),
            listOf(pay(), pay("employmentTypeEffectiveAt" to JsonNull), pay("employmentTypeEffectiveAt" to at("2026-12-03T00:00:00Z")), pay("employmentTypeEffectiveAt" to odd)),
        )
        val row = engine.parseUserDocument("ollie", user("ollie", "operative", "employmentTypeTransitionFrom" to s("paye"), "employmentTypeEffectiveAt" to odd).data, null, zone)!!
        val profiles = listOf("dayRate" to JsonPrimitive(300), "employmentTypeEffectiveAt" to at("2026-12-03T00:00:00Z"), "employmentTypeEffectiveAt" to JsonNull)
            .map { engine.parsePayProfileDocument("ollie", JsonObject(mapOf(it)))!! }
        assertEquals("their own document's day stands until the profile has its own", listOf(true, false, false), engine.payTypeUnread(profiles.map { row to it }, zone))
    }

    /** Pay type is private pay: the days that count, and so the expenses, follow the profile, not the users row. */
    @Test fun theDaysThatCountFollowThePrivatePayType() = runBlocking<Unit> {
        val profile = doc("ollie", "userId" to s("ollie"), "employmentType" to s("paye"), "employmentTypeTransitionFrom" to s("self_employed"), "employmentTypeEffectiveAt" to at("2026-12-03T00:00:00Z"))
        val ollie = ready(listOf("ollie"), Listener(stored + ("payProfiles" to listOf(profile))), privatePay).people.getValue("ollie")
        val labour = OwnTimesheetLabour(engine, zone)
        assertEquals(listOf("2026-12-01", "2026-12-02"), labour.days(ollie.inputs, "2026-12-01", "2026-12-04"))
        assertEquals(4, labour.days(ollie.inputs.copy(payProfile = null), "2026-12-01", "2026-12-04")!!.size)
        fun expense(id: String, amount: Int, date: String) = JsonObject(mapOf("id" to s(id), "title" to s("Fuel"), "amount" to JsonPrimitive(amount), "date" to s(date)))
        val sheet = JsonObject(mapOf("expenseEntries" to JsonArray(listOf(expense("e1", 25, "2026-12-02T12:00:00Z"), expense("e2", 40, "2026-12-04T12:00:00Z")))))
        val built = labour.build(ollie.inputs, sheet, "2026-12-01", "2026-12-15", "GBP", managerSigned = false, operativeSigned = false, selfSigned = false, decisions = engine.timesheetDecisionsApply(sheet)!!, documentId = "timesheet_ollie_1796083200")
        assertEquals("the one on a PAYE day is left out", "£25.00", (built as SheetLabour.Ready).totals.expenses)
    }

    /** No profile under any login, and the server says so: exported as web exports them. */
    @Test fun nobodysProfileIsAnAnswerToo() = runBlocking<Unit> {
        val ollie = ready(listOf("ollie"), Listener(stored + ("users" to movedOver)), privatePay).people.getValue("ollie")
        assertEquals(ExportPayStatus.READY, ollie.pay)
        assertNull(ollie.inputs.payProfile)
    }
}
