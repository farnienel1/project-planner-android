package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SettingsHeaderText
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.employmentLabels
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.text
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * The Settings hub, My notifications, the notifications inbox and the organisation settings pages from stored
 * documents, through the rulebook, as the app runs them. Read only. Today is Tuesday 8 December 2026 in London.
 */
@RunWith(AndroidJUnit4::class)
class AccountDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
    private fun at(iso: String) = Timestamp(Instant.parse(iso).epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))
    private fun note(id: String, user: String, type: String, created: String) =
        doc(id, "userId" to user, "organizationId" to "orgA", "type" to type, "title" to "Title $id", "message" to "Message $id", "createdAt" to at(created), "isRead" to false)

    private fun stored() = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB")),
        "users" to listOf(
            doc("ada", "organizationId" to "orgA", "email" to "ada@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true),
            doc("ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true,
                "notificationPreferences" to mapOf("bookedOntoJob" to false)),
        ),
        "operatives" to emptyList(),
        "notifications" to listOf(
            note("n-old", "ollie", "holiday_request_approved", "2026-12-07T09:00:00Z"),
            note("n-new", "ollie", "booked_onto_job", "2026-12-08T09:00:00Z"),
            // A reminder dated tomorrow is not shown yet (`inboxNotificationVisibleToUser`).
            note("n-future", "ollie", "deadline_reminder", "2026-12-09T09:00:00Z"),
            // Someone else's row is never shown, even if a query returned it.
            note("n-other", "ada", "booked_onto_job", "2026-12-08T08:00:00Z"),
        ),
    )

    private class Listener(
        private val stored: Map<String, List<StoredDocument>>,
        private val organisationFromCache: Boolean = false,
        private val organisationFailed: Int = 0,
    ) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) =
            flowOf(PlannedRows(stored["organization"].orEmpty(), organisationFromCache, organisationFailed))
        override fun listenDocument(path: String) = flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
    }

    private suspend fun account(
        uid: String,
        docs: Map<String, List<StoredDocument>> = stored(),
        platformConfig: JsonObject? = null,
    ): Pair<AccountData, Session> {
        val raw = docs.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
        val listener = Listener(docs)
        val scope = CoroutineScope(Dispatchers.Default)
        val config = MutableStateFlow(platformConfig)
        val org = OrganizationData(engine, listener, session, config, flowOf(emptyList()), scope, nowMs = now)
        return AccountData(engine, org, listener, session, config, scope, nowMs = now) to session
    }

    /**
     * Collected on a real-time dispatcher: the page also waits for the organisation's next midnight, and with the test's
     * fixed clock under virtual time that wait would end at once and restart the page for ever.
     */
    private suspend fun settingsOf(data: AccountData, session: Session) = withContext(Dispatchers.Default) {
        OrganisationSettingsData(engine, data.organizationDocument, session, now).state.first { it !is AccountLoad.Loading }
    }

    private fun <T> ready(load: AccountLoad<T>): T {
        assertTrue("got $load", load is AccountLoad.Ready)
        return (load as AccountLoad.Ready).value
    }

    @Test fun theHubShowsTheOrganisationAndCompanyWideOnlyForAnAdmin() = runTest(timeout = 120.seconds) {
        val admin = ready(account("ada").first.hub.first { it !is AccountLoad.Loading })
        assertEquals("Acme Build", admin.organizationName)
        assertEquals(true, admin.companyWide)
        // P43: the header is `settingsHeaderText`'s answer for the session's person and level.
        assertEquals(SettingsHeaderText("Ada Admin", "Acme Build", "Admin", "AA"), admin.header)
        val operative = ready(account("ollie").first.hub.first { it !is AccountLoad.Loading })
        assertEquals(false, operative.companyWide)
        assertEquals(SettingsHeaderText("Ollie Op", "Acme Build", "Operative", "OO"), operative.header)
        assertEquals(null, operative.payeBanner)
    }

    /**
     * Known issue #22 (wave 3 slice 1): My notifications follow the live `users/{uid}` document, not the copy taken at
     * sign-in, so a switch saved here or on another device shows its new value.
     */
    @Test fun myNotificationsFollowTheLiveUserDocument() = runTest(timeout = 120.seconds) {
        val liveDoc = doc("ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie",
            "surname" to "Op", "passwordSet" to true, "notificationPreferences" to mapOf("bookedOntoJob" to true))
        val docs = stored() + ("users/ollie" to listOf(liveDoc))
        val (data, _) = account("ollie", docs)
        // The sign-in copy (off) may show first; the live document's value (on) follows. Times out if it never does.
        val live = data.notificationToggles.first { load ->
            (load as? AccountLoad.Ready)?.value?.firstOrNull { it.key == "bookedOntoJob" }?.on == true
        }
        assertTrue(live is AccountLoad.Ready)
        val user = data.storedUser.first { (it["notificationPreferences"] as? JsonObject)?.get("bookedOntoJob") == JsonPrimitive(true) }
        assertEquals("Ollie", user.text("firstName"))
    }

    @Test fun myNotificationsAreTheRulebooksKeysWithStoredValues() = runTest(timeout = 120.seconds) {
        val toggles = ready(account("ollie").first.notificationToggles.first { it !is AccountLoad.Loading })
        assertTrue("some toggles", toggles.isNotEmpty())
        assertTrue("labels come from the rulebook", toggles.all { it.label.isNotBlank() })
        assertEquals(false, toggles.first { it.key == "bookedOntoJob" }.on)
        assertEquals(true, toggles.first { it.key == "annualLeaveDecision" }.on)
    }

    @Test fun theInboxIsMineNewestFirstWithoutFutureReminders() = runTest(timeout = 120.seconds) {
        val rows = ready(account("ollie").first.inbox.first { it !is AccountLoad.Loading })
        assertEquals(listOf("n-new", "n-old"), rows.map { it.id })
        assertEquals("Title n-new", rows.first().title)
        assertTrue("every row has its type", rows.all { it.type.isNotBlank() })
    }

    @Test fun organisationSettingsComeFromTheParsers() = runTest(timeout = 120.seconds) {
        val (data, session) = account("ada")
        val settings = ready(settingsOf(data, session))
        assertEquals("Acme Build", settings.name)
        assertEquals("United Kingdom", settings.company.countryTitle)
        assertEquals("GBP", settings.currency.code)
        assertEquals("the default day, in the rulebook's words", "8", settings.hours.paidHours)
    }

    /** The owner's own day (`CanonicalParityFixture`, "derived weekday paid day 7.25h"): never rounded to "7.2". */
    @Test fun aPaidDayOfAQuarterHourKeepsIt() = runTest(timeout = 120.seconds) {
        val policy = mapOf(
            "standardDayStart" to "06:30", "standardDayEnd" to "14:30", "unpaidBreakMinutes" to 45, "standardPaidHours" to 7.25,
            "breakWindowStart" to "10:00", "breakWindowEnd" to "10:45", "weekdayOutsideStandardMultiplier" to 1.5,
            "breakPaid" to false, "paidHoursDerived" to true,
        )
        val (data, session) = account("ada", withOrganisation("payrollTimePolicy" to policy))
        assertEquals("7.25", ready(settingsOf(data, session)).hours.paidHours)
    }

    /** A company with no payment runs stored yet: the page opens to be filled in, from the rulebook's defaults. */
    @Test fun paymentRunsOpenEditableWithNoneStored() = runTest(timeout = 120.seconds) {
        val (data, session) = account("ada")
        assertFalse("nothing stored", "invoicing" in stored().getValue("organization").single().data)
        val runs = ready(settingsOf(data, session)).edit?.payRuns
        assertNotNull("the page can be edited", runs)
        assertEquals("date_ranges", runs!!.runMode)
        assertEquals(listOf("1" to "15", "16" to "31"), runs.ranges)
        assertEquals("", runs.payePayday)
        assertEquals("the line manager reminder's default", 2, runs.reminderDays)
    }

    /** P788: a payday saved for a later payrun is said with its first day, by the organisation's today (8 Dec). */
    @Test fun aPaydayChangeThatHasNotStartedIsShown() = runTest(timeout = 120.seconds) {
        suspend fun runsWith(vararg history: Pair<Int, String>): PayRunsView {
            val stored = mapOf("payePayday" to history.last().first, "payePaydayHistory" to history.map { (day, from) -> mapOf("day" to day, "effectiveFrom" to from) })
            val (data, session) = account("ada", withOrganisation("invoicing" to stored))
            return ready(settingsOf(data, session)).payRuns
        }
        val waiting = runsWith(16 to "2026-10-26", 25 to "2026-12-17")
        assertEquals(PaydayPending("25th", "17 Dec"), waiting.payePending)
        assertEquals("PAYE payrun: 17 Nov – 16 Dec · paid 16 Dec", waiting.paye)
        assertEquals("in force since today", null, runsWith(16 to "2026-10-26", 25 to "2026-12-08").payePending)
    }

    private fun withOrganisation(vararg pairs: Pair<String, Any?>) =
        stored() + ("organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB", *pairs)))

    /** The mode is `parseWarningDetection`'s own answer (`parseClashLookaheadMode`), not the stored alias. */
    @Test fun warningsModeIsTheRulebooksLookaheadMode() = runTest(timeout = 120.seconds) {
        suspend fun modeFor(stored: String): String {
            val (data, session) = account("ada", withOrganisation("warningDetection" to mapOf("clashLookaheadMode" to stored)))
            return ready(settingsOf(data, session)).warnings.mode
        }
        assertEquals("endOfInvoicingPeriod", modeFor("invoicing"))
        assertEquals("endOfWorkingWeek", modeFor("week"))
        assertEquals("numberOfDays", modeFor("days"))
    }

    /** #20: an organisation whose warning settings are only in the older place shows them, and may change them. */
    @Test fun warningSettingsInTheOlderPlaceAreShown() = runTest(timeout = 120.seconds) {
        val (data, session) = account("ada", withOrganisation("settings" to mapOf("warningDetection" to mapOf("clashLookaheadMode" to "week"))))
        val settings = ready(settingsOf(data, session))
        assertEquals("endOfWorkingWeek", settings.warnings.mode)
        assertTrue("the page can save", settings.edit?.warnings != null)
    }

    /** No organisation document, read from the cache or a failed source: "Couldn't load the rules", never a spinner. */
    @Test fun organisationSettingsWithoutTheDocumentSayRulesUnavailable() = runTest(timeout = 120.seconds) {
        for ((fromCache, failed) in listOf(true to 0, false to 1, false to 0)) {
            val docs = stored() + ("organization" to emptyList())
            val raw = docs.getValue("users").first { it.id == "ada" }.data
            val person = (engine.call("parseUserDocument", JsonArray(listOf(
                JsonPrimitive("ada"), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
            ))) as RuleAnswer.Value).json as JsonObject
            val session = Session("ada", person.text("email"), "orgA", "Acme Build", zone, "admin", person, raw)
            val listener = Listener(docs, organisationFromCache = fromCache, organisationFailed = failed)
            val scope = CoroutineScope(Dispatchers.Default)
            val config = MutableStateFlow<JsonObject?>(null)
            val org = OrganizationData(engine, listener, session, config, flowOf(emptyList()), scope, nowMs = now)
            val data = AccountData(engine, org, listener, session, config, scope, nowMs = now)
            val load = settingsOf(data, session)
            assertEquals("fromCache=$fromCache failed=$failed", AccountLoad.RulesUnavailable, load)
        }
    }

    /**
     * The employment change is stored only in the pay profile (private pay on): it is laid over the raw users document
     * and read by `parseUserDocument`, so `employmentTypeOnDay` sees the change dated 20 December and today (8 December)
     * is still self-employed. The rate also comes from the profile.
     */
    @Test fun myProfileReadsTheEmploymentChangeFromThePayProfile() = runTest(timeout = 120.seconds) {
        val path = engine.payProfilePath("orgA", "ollie")!!
        val docs = stored() + (path to listOf(doc("ollie",
            "payBasis" to "day", "dayRate" to 200,
            "employmentType" to "paye",
            "employmentTypeTransitionFrom" to "self_employed",
            "employmentTypeEffectiveAt" to at("2026-12-20T00:00:00Z"),
        )))
        val privatePay = JsonObject(mapOf("privatePay" to JsonPrimitive(true)))
        val profile = ready(account("ollie", docs, privatePay).first.profile.first { it !is AccountLoad.Loading })
        val labels = engine.employmentLabels()!!
        assertEquals(labels.text("selfEmployed"), profile.employment)
        assertEquals("day", profile.rateBasis)
        assertTrue("a rate from the pay profile", profile.rate != null)
    }

    /**
     * 1.189.0: Ollie's own company is another one, which pays him 999 a day as PAYE. Here, private pay on or off, My Profile has
     * what this company pays him, and "Not set" and "Rate not set" while it has said nothing.
     */
    @Test fun myProfileOfSomebodyOfAnotherCompanyHasThisCompanysPayOrNone() = runTest(timeout = 120.seconds) {
        val away = doc("ollie", "organizationId" to "orgA", "homeOrganizationId" to "orgB", "email" to "ollie@example.test", "role" to "operative",
            "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true, "payBasis" to "day", "dayRate" to 999, "employmentType" to "paye")
        val docs = stored() + ("users" to stored().getValue("users").filter { it.id != "ollie" } + away)
        val here = docs + (engine.payProfilePath("orgA", "ollie")!! to listOf(doc("ollie", "payBasis" to "day", "dayRate" to 150, "employmentType" to "self_employed")))
        suspend fun page(documents: Map<String, List<StoredDocument>>, privatePay: Boolean) =
            ready(account("ollie", documents, JsonObject(mapOf("privatePay" to JsonPrimitive(privatePay)))).first.profile
                .first { (it as? AccountLoad.Ready)?.value?.employment != null || it is AccountLoad.RulesUnavailable })
        for (privatePay in listOf(false, true)) {
            val unset = page(docs, privatePay)
            assertEquals("$privatePay", listOf(null, "Rate not set", "Not set", null), listOf(unset.rate, unset.rateNotSet, unset.employment, unset.payNotRead))
            val paid = page(here, privatePay)
            assertEquals("$privatePay", listOf("day", null, engine.employmentLabels()!!.text("selfEmployed")), listOf(paid.rateBasis, paid.rateNotSet, paid.employment))
            assertTrue("this company's rate, not the other's: ${paid.rate}", "150" in paid.rate!!)
        }
    }

    /** Known issue #792: the working hours history (A72) that had no answer is asked for again on a Try again. */
    @Test fun tryAgainAsksForTheHoursHistoryAgain() = runTest(timeout = 120.seconds) {
        val (data, session) = account("ada")
        val silent = MutableStateFlow(true)
        val real = engine
        val quiet = object : RulebookEngine by real {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
                if (silent.value && function == HISTORY) RuleAnswer.NoAnswer("silent") else real.call(function, args, memo)
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
                if (silent.value && calls.any { it.function == HISTORY }) calls.map { RuleAnswer.NoAnswer("silent") } else real.batch(calls)
        }
        val retries = ReadRetries()
        withContext(Dispatchers.Default) {
            val scope = CoroutineScope(Dispatchers.Default)
            try {
                val shown = OrganisationSettingsData(quiet, data.organizationDocument, session, now, asked = retries.asked).state.stateIn(scope, SharingStarted.Eagerly, AccountLoad.Loading)
                val before = ready(shown.first { it is AccountLoad.Ready })
                assertEquals(null, before.hours.history)
                silent.value = false
                // The page may still be on its way to listening for the tap. Each tap starts the whole read again, so it gets the time to finish.
                val answered: (AccountLoad<OrganisationSettings>) -> Boolean = { (it as? AccountLoad.Ready)?.value?.hours?.history != null }
                while (!answered(shown.value)) { retries.askAndWait(); withTimeoutOrNull(10_000) { shown.first(answered) } }
                assertEquals("the rest of the page is as it was", before.name, ready(shown.value).name)
            } finally {
                scope.cancel()
            }
        }
    }
}

/** The rule behind the working hours history. */
private const val HISTORY = "payrollPolicyHistoryRows"
