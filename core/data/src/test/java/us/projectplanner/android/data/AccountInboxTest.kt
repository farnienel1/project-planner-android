package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * What the inbox and the bell read, and when they look again: the newest 150 notifications (known issue #719), and a
 * reminder written ahead of time that shows when it falls due, with nothing else changing (known issue #720). The canned
 * rules answer as web's `notificationInbox.ts` does for these rows; the real rulebook is asked on the emulator
 * (`AccountDataTest`), and Firestore for the newest rows in `OwnAccountRulesEmulatorTest`. The clock is the test's own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountInboxTest {
    private val start = 1_796_720_400_000L // Tuesday 8 December 2026, 09:00 in London
    private val minute = 60_000L

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun JsonElement.at(): Long = jsonObject.getValue("createdAt").jsonPrimitive.long
    private fun JsonElement.shown(now: Long) = jsonObject.getValue("type").jsonPrimitive.content != "deadline_reminder" || at() <= now

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "parseUserDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "parseOperativeDocument" to { a -> JsonObject(mapOf("id" to a[0])) },
        "parseOrganizationDocument" to { a -> a[1] },
        "securitySwitchOn" to { JsonPrimitive(false) },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(false) },
        "taskViewerRole" to { json("{}") },
        "effectivePermissions" to { json("{}") },
        "personIdSet" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id"))) },
        "bookingIdsForAccount" to { JsonArray(emptyList()) },
        "ownReadIdsForAccount" to { JsonArray(emptyList()) },
        "formerLoginReadIds" to { JsonArray(emptyList()) },
        "notificationInboxQueryPlan" to { a ->
            json("""{"queries":[{"collection":"notifications","kind":"own","field":"userId","op":"==","values":[${a[0]}],"orderBy":"createdAt","direction":"desc","limit":150}]}""")
        },
        "parseNotificationDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        // A reminder is hidden until its own moment; anything else shows at once.
        "inboxNotificationVisibleToUser" to { a -> JsonPrimitive(a[0].shown(a[2].jsonPrimitive.long)) },
        "compareInboxNotificationsByCreatedAt" to { a -> JsonArray(a[0].jsonArray.sortedByDescending { it.at() }) },
        "unreadNotificationBadgeCount" to { a ->
            JsonPrimitive(a[0].jsonArray.count { it.shown(a[2].jsonPrimitive.long) && it.jsonObject["isRead"] == JsonPrimitive(false) })
        },
        "notificationDestination" to { JsonNull },
    )

    private fun note(id: String, atMs: Long, type: String = "booking_created", read: Boolean = false) =
        StoredDocument(id, json("""{"userId":"ollie","type":"$type","title":"$id","createdAtMs":$atMs,"isRead":$read}"""))

    /** The `notifications` collection, answered as Firestore answers the query asked: its order and limit count. */
    private class Store(val notes: MutableStateFlow<List<StoredDocument>>, override val retryAsks: Flow<Unit>? = null) : PlannedListener {
        val asked = mutableListOf<List<PlannedQuery>>()
        private fun StoredDocument.at() = data.getValue("createdAtMs").jsonPrimitive.long
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val query = queries.single()
            if (query.collection != "notifications") return flowOf(PlannedRows(emptyList(), false, 0))
            asked += queries
            val newest = (query as PlannedQuery.Where).newest
            return notes.map { all ->
                PlannedRows(if (newest == null) all else all.sortedByDescending { it.at() }.take(newest.limit), false, 0)
            }
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> =
            flowOf(PlannedRows(listOf(StoredDocument("ollie", JsonObject(emptyMap()))), false, 0))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> =
            flowOf(PlannedRows(listOf(StoredDocument("org1", JsonObject(emptyMap()))), false, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> = flowOf(PlannedRows(emptyList(), false, 0))
    }

    private val me = JsonObject(mapOf("id" to JsonPrimitive("ollie")))
    private val session = Session("ollie", "ollie@example.test", "org1", "Acme", "Europe/London", "operative", me, me)

    private fun TestScope.account(store: Store, rules: Map<String, (JsonArray) -> JsonElement> = this@AccountInboxTest.rules): AccountData {
        val engine = CannedEngine(rules)
        val now = { start + testScheduler.currentTime }
        val config = MutableStateFlow<JsonObject?>(null)
        val org = OrganizationData(engine, store, session, config, flowOf(emptyList()), backgroundScope, nowMs = now)
        return AccountData(engine, org, store, session, config, backgroundScope, nowMs = now)
    }

    private fun ids(load: AccountLoad<List<InboxRow>>?) = (load as? AccountLoad.Ready)?.value?.map { it.id }

    // MARK: The newest 150 (#719)

    @Test fun anOldUnreadNoticeBehindTheNewest150DoesNotKeepTheBellOn() = runTest {
        val newer = (1..150).map { note("n$it", start - it * minute, read = true) }
        val store = Store(MutableStateFlow(newer + note("march", start - 270L * 24 * 60 * minute)))
        val data = account(store)
        assertEquals(0, data.unreadCount.first { it != null })
        val shown = ids(data.inbox.first { it is AccountLoad.Ready })!!
        assertEquals(150, shown.size)
        assertFalse("march" in shown)
        assertEquals("n1", shown.first())
    }

    @Test fun theInboxAndTheBellAskForMyNewest150() = runTest {
        val store = Store(MutableStateFlow(emptyList()))
        val data = account(store)
        data.unreadCount.first { it != null }
        data.inbox.first { it is AccountLoad.Ready }
        val mine = listOf(PlannedQuery.Where("notifications", "userId", "==", listOf("ollie"), PlannedQuery.Newest("createdAt", 150)))
        assertEquals(listOf(mine, mine), store.asked)
    }

    /** No answer about what to read: the page says so and nothing is read, then it is asked again by itself. */
    @Test fun withoutThePlanNothingIsReadAndItIsAskedAgain() = runTest(UnconfinedTestDispatcher()) {
        val working = rules.toMutableMap().also { it -= "notificationInboxQueryPlan" }
        val store = Store(MutableStateFlow(listOf(note("n1", start - minute))))
        val data = account(store, working)
        var inbox: AccountLoad<List<InboxRow>>? = null
        backgroundScope.launch { data.inbox.collect { inbox = it } }
        advanceTimeBy(500)
        assertEquals(AccountLoad.RulesUnavailable, inbox)
        assertEquals(emptyList<List<PlannedQuery>>(), store.asked)
        working += rules
        advanceTimeBy(minute)
        assertEquals(listOf("n1"), ids(inbox))
    }

    // MARK: Pull to refresh

    /** The rulebook did not answer for the inbox: a pull asks it again, over the same rows. */
    @Test fun aPullAsksTheInboxRulesAgain() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        val working = rules.toMutableMap().also { it -= "inboxNotificationVisibleToUser" }
        val data = account(Store(MutableStateFlow(listOf(note("n1", start - minute))), retries.asked), working)
        var inbox: AccountLoad<List<InboxRow>>? = null
        backgroundScope.launch { data.inbox.collect { inbox = it } }
        advanceTimeBy(minute)
        assertFalse(inbox is AccountLoad.Ready)
        working += rules
        retries.askAndWait()
        advanceTimeBy(minute)
        assertEquals(listOf("n1"), ids(inbox))
    }

    // MARK: A reminder that falls due while the app is open (#720)

    @Test fun aReminderShowsByItselfWhenItFallsDue() = runTest(UnconfinedTestDispatcher()) {
        val store = Store(MutableStateFlow(listOf(
            note("old", start - minute, read = true),
            note("due-10", start + 10 * minute, type = "deadline_reminder"),
            note("due-30", start + 30 * minute, type = "deadline_reminder"),
        )))
        val data = account(store)
        var inbox: AccountLoad<List<InboxRow>>? = null
        val bell = mutableListOf<Int>()
        backgroundScope.launch { data.inbox.collect { inbox = it } }
        backgroundScope.launch { data.unreadCount.collect { count -> count?.let(bell::add) } }

        advanceTimeBy(9 * minute)
        assertEquals(listOf("old"), ids(inbox))
        assertEquals(listOf(0), bell)

        // Nothing changes in the store: only the clock passes 09:10.
        advanceTimeBy(minute + 100)
        assertEquals(listOf("due-10", "old"), ids(inbox))
        assertEquals(listOf(0, 1), bell)

        advanceTimeBy(20 * minute)
        assertEquals(listOf("due-30", "due-10", "old"), ids(inbox))
        assertEquals(listOf(0, 1, 2), bell)
        assertEquals("each listened once", 2, store.asked.size)
    }

    @Test fun aReminderRemovedBeforeItIsDueNeverShows() = runTest(UnconfinedTestDispatcher()) {
        val reminder = note("due-10", start + 10 * minute, type = "deadline_reminder")
        val store = Store(MutableStateFlow(listOf(reminder)))
        val data = account(store)
        val seen = mutableListOf<List<String>?>()
        backgroundScope.launch { data.inbox.collect { load -> if (load is AccountLoad.Ready) seen += ids(load) } }
        advanceTimeBy(5 * minute)
        store.notes.value = emptyList()
        advanceTimeBy(60 * minute)
        assertEquals(listOf<List<String>?>(emptyList()), seen)
    }

    /** With nothing ahead in time the clock is not looked at again: the last answer stands until the list changes. */
    @Test fun withNothingDueItAsksOnce() = runTest(UnconfinedTestDispatcher()) {
        var looks = 0
        val asked = mutableListOf<Long>()
        backgroundScope.launch {
            askedAgainWhenDue({ looks++; start + testScheduler.currentTime }, listOf(start - 1, start)) { now -> now }.collect(asked::add)
        }
        advanceTimeBy(60 * minute)
        assertEquals(listOf(start), asked)
        assertEquals(1, looks)
    }

    /** A phone that slept keeps no time in `delay`: the clock is looked at each minute, so it is at most a minute late. */
    @Test fun aClockThatJumpsForwardIsNoticedWithinAMinute() = runTest(UnconfinedTestDispatcher()) {
        var slept = 0L
        val asked = mutableListOf<Long>()
        backgroundScope.launch {
            askedAgainWhenDue({ start + testScheduler.currentTime + slept }, listOf(start + 8 * 60 * minute)) { now -> now }.collect(asked::add)
        }
        advanceTimeBy(30_000)
        slept = 9 * 60 * minute
        advanceTimeBy(minute)
        assertEquals(2, asked.size)
        assertTrue(asked.last() >= start + 8 * 60 * minute)
    }
}
