package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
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

    private class Listener(private val stored: Map<String, List<StoredDocument>>) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
    }

    private suspend fun account(uid: String, docs: Map<String, List<StoredDocument>> = stored()): Pair<AccountData, Session> {
        val raw = docs.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
        val listener = Listener(docs)
        val scope = CoroutineScope(Dispatchers.Default)
        val config = MutableStateFlow<JsonObject?>(null)
        val org = OrganizationData(engine, listener, session, config, flowOf(emptyList()), scope, nowMs = now)
        return AccountData(engine, org, listener, session, config, scope, nowMs = now) to session
    }

    private fun <T> ready(load: AccountLoad<T>): T {
        assertTrue("got $load", load is AccountLoad.Ready)
        return (load as AccountLoad.Ready).value
    }

    @Test fun theHubShowsTheOrganisationAndCompanyWideOnlyForAnAdmin() = runTest(timeout = 120.seconds) {
        val admin = ready(account("ada").first.hub.first { it !is AccountLoad.Loading })
        assertEquals("Acme Build", admin.organizationName)
        assertEquals(true, admin.companyWide)
        val operative = ready(account("ollie").first.hub.first { it !is AccountLoad.Loading })
        assertEquals(false, operative.companyWide)
        assertEquals(null, operative.payeBanner)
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
        val settings = ready(OrganisationSettingsData(engine, data.organizationDocument, session, now).state.first { it !is AccountLoad.Loading })
        assertEquals("Acme Build", settings.name)
        assertEquals("United Kingdom", settings.company.countryTitle)
        assertEquals("GBP", settings.currency.code)
        assertTrue("paid hours are the rulebook's", settings.hours.paidHours > 0)
    }
}
