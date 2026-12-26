package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Known issue #1171: the app left for a minute (a phone call, the screen off). The session's lists stop five seconds after the
 * last page lets go and are read again when it is back; a page keeps what it showed until then, so nothing that stands over it
 * goes ([answerStands]). What is downloaded stays the rulebook's answer of that moment: `bookingLoadStart` for the days needed
 * now, `bookingQueryPlan` for who is looking now. The answers are canned in the packed rulebook's shapes; its own rules are
 * checked on the emulator (`ReadPlanEngineTest`). The canned zone is UTC, so a day starts at its UTC midnight.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListsReadAgainTest {
    private val now = Instant.parse("2026-12-09T09:00:41Z").toEpochMilli()

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))
    private fun dayStart(key: String) = LocalDate.parse(key).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun server(vararg docs: StoredDocument) = PlannedRows(docs.toList(), fromCache = false, failedSources = 0)
    private fun booking(id: String) = StoredDocument(id, json("""{"operativeId":"sam","projectId":"job-1"}"""))

    /** Each read that was started, and what each collection answers: null, nothing yet. */
    private class Listener : PlannedListener {
        private val none = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        val operatives = MutableStateFlow<PlannedRows?>(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        val bookings = MutableStateFlow<PlannedRows?>(null)
        val approvals = MutableStateFlow<PlannedRows?>(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        private val jobs = flowOf(PlannedRows(listOf(StoredDocument("job-1", JsonObject(emptyMap()))), fromCache = false, failedSources = 0))

        /** The booking downloads: what was asked and from which moment. */
        val downloads = mutableListOf<Pair<List<PlannedQuery>, Long?>>()
        var reading = 0

        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            when (queries.singleOrNull()?.collection) {
                "bookings" -> bookings.filterNotNull().onStart {
                    downloads += queries to dateFromMs
                    reading += 1
                }.onCompletion { reading -= 1 }
                "operatives" -> operatives.filterNotNull()
                "projects" -> jobs
                "warningResolutions" -> approvals.filterNotNull()
                else -> none
            }

        override fun listenUsers(organizationId: String) = none
        override fun listenOrganization(organizationId: String) = none
        override fun listenDocument(path: String) = none
    }

    private inner class Rig(private val scope: TestScope) {
        /** Every id the person goes by. */
        var ids = listOf("sam")
        val missing = mutableSetOf<String>()

        /** What `bookingLoadStart` was asked, each time. */
        val asked = mutableListOf<JsonObject>()
        val needed = MutableStateFlow<List<String>>(emptyList())
        val listener = Listener().also { it.bookings.value = server(booking("b1")) }

        private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
            cannedWorkDocuments,
            "securitySwitchOn" to { JsonPrimitive(true) },
            "operativeOwnLeaveEnabled" to { JsonPrimitive(true) },
            "MEMBER_NAMES_COLLECTION" to { JsonPrimitive("memberNames") },
            "MEMBER_LINE_MANAGERS_COLLECTION" to { JsonPrimitive("memberLineManagers") },
            "dayKeyInOrganizationZone" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.take(10)) },
            "addCalendarDayKeys" to { a -> JsonPrimitive(LocalDate.parse((a[0] as JsonPrimitive).content).plusDays((a[1] as JsonPrimitive).content.toLong()).toString()) },
            "organizationDayStartMs" to { a -> JsonPrimitive(dayStart((a[0] as JsonPrimitive).content)) },
            "taskViewerRole" to { json("""{"isAdmin":true}""") },
            "effectivePermissions" to { json("{}") },
            "personIdSet" to { strings(ids) },
            "bookingIdsForAccount" to { strings(ids) },
            "ownReadIdsForAccount" to { strings(ids) },
            "formerLoginReadIds" to { JsonArray(emptyList()) },
            // The packed rule's shape: from the earliest day needed, earlier than what is downloaded only.
            "bookingLoadStart" to { a ->
                val ask = a[0].jsonObject
                asked += ask
                val loaded = (ask["loadedFromDayKey"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val earliest = ask.getValue("neededDayKeys").jsonArray.minOf { (it as JsonPrimitive).content }
                val reload = loaded != null && earliest < loaded
                JsonObject(mapOf("startDayKey" to JsonPrimitive(if (loaded == null || reload) earliest else loaded), "reload" to JsonPrimitive(reload)))
            },
            "bookingQueryPlan" to {
                json("""{"queries":[{"kind":"own","collection":"bookings","field":"operativeId","op":"in","values":${strings(ids)}}]}""")
            },
            "jobQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"projects"},{"kind":"all","collection":"smallWorks"}]}""") },
            "parseBookingDocument" to { a -> JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject(a[1].jsonObject + ("id" to a[0])))) },
            "parseJobDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0]) + ("collection" to a[2].jsonObject.getValue("kind"))) },
            "parseOperativeDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
            "warningResolutionRecords" to { JsonArray(emptyList()) },
            "resolvedWarningKeys" to { strings(listOf("seen")) },
            "approvedWarningKeys" to { JsonArray(emptyList()) },
        )
        private val canned = CannedEngine(rules)
        private val engine: RulebookEngine = object : RulebookEngine by canned {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean) =
                if (function in missing) RuleAnswer.NoAnswer("turned off: $function") else canned.call(function, args, memo)
        }
        private val session = Session("sam", "sam@test.example", "org-1", "TEST", "UTC", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        private val org = OrganizationData(engine, listener, session, flowOf(null), needed, scope.backgroundScope, nowMs = { now })
        private val sources = ScheduleSources(engine, org, listener, session, scope.backgroundScope, nowMs = { now })

        /** The page opens: everything it is told from here on. */
        fun open() = Open().also {
            it.reads = scope.backgroundScope.launch {
                launch { org.viewer.collect { v -> it.viewers += v } }
                launch { org.downloadStart.collect { s -> it.starts += s } }
                launch { org.bookings.collect { b -> it.bookings += b } }
                launch { org.jobs.collect { j -> it.jobs += j } }
                launch { sources.decisions.collect { d -> it.approvals += d } }
            }
            scope.runCurrent()
        }

        /** The app is left for a minute: every read has stopped. */
        fun leave(page: Open) {
            page.reads?.cancel()
            scope.advanceTimeBy(60_000)
            scope.runCurrent()
            assertEquals("the bookings are no longer read", 0, listener.reading)
        }
    }

    private class Open {
        var reads: Job? = null
        val viewers = mutableListOf<ViewerState>()
        val starts = mutableListOf<DownloadStart>()
        val bookings = mutableListOf<Live?>()
        val jobs = mutableListOf<Live?>()
        val approvals = mutableListOf<DecisionsState>()
    }

    private fun ids(live: Live?) = (live as Live.Rows).items.map { it.text("id") }

    @Test fun thePageKeepsWhatItShowedUntilItIsReadAgain() = runTest {
        val rig = Rig(this)
        val first = rig.open()
        assertEquals("nothing is read yet the first time", ViewerState.Loading, first.viewers.first())
        assertEquals(DownloadStart.Loading, first.starts.first())
        assertEquals(DecisionsState.NotLoaded, first.approvals.first())
        assertEquals(listOf("b1"), ids(first.bookings.last()))
        assertEquals(listOf("job-1"), ids(first.jobs.last()))
        rig.leave(first)

        // Back, and nobody has answered yet: neither who is looking, nor the bookings, nor the approvals.
        rig.listener.operatives.value = null
        rig.listener.bookings.value = null
        rig.listener.approvals.value = null
        val back = rig.open()
        assertEquals("who is looking", listOf(first.viewers.last()), back.viewers.distinct())
        assertEquals("where the download starts", listOf(first.starts.last()), back.starts.distinct())
        assertEquals("the bookings", listOf(first.bookings.last()), back.bookings.distinct())
        assertEquals("the jobs", listOf(first.jobs.last()), back.jobs.distinct())
        assertEquals("the approvals", listOf(first.approvals.last()), back.approvals.distinct())

        // They answer: what is new shows, and nothing went blank on the way.
        rig.listener.operatives.value = server()
        rig.listener.approvals.value = server()
        rig.listener.bookings.value = server(booking("b1"), booking("b2"))
        runCurrent()
        assertEquals(listOf("b1", "b2"), ids(back.bookings.last()))
        assertFalse("the bookings never went", back.bookings.any { it == null })
        assertFalse("the jobs never went", back.jobs.any { it == null })
        assertFalse(back.viewers.any { it == ViewerState.Loading })
        assertFalse(back.approvals.any { it == DecisionsState.NotLoaded })
    }

    /** `bookingLoadStart` is asked again with nothing downloaded yet, and the download it answers is started: once, and the same. */
    @Test fun theDownloadIsAskedForAgainAndIsTheSame() = runTest {
        val rig = Rig(this)
        val first = rig.open()
        val download = rig.listener.downloads.single()
        assertEquals(dayStart("2026-12-09"), download.second)
        val question = rig.asked.single()
        assertEquals("nothing downloaded yet", JsonNull, question["loadedFromDayKey"])
        rig.leave(first)

        rig.asked.clear()
        rig.listener.downloads.clear()
        rig.open()
        assertEquals("the same question", listOf(question), rig.asked)
        assertEquals("one download, the same", listOf(download), rig.listener.downloads)
    }

    /** The days a page needs changed while the app was away: the bookings are read from where the rulebook says now. */
    @Test fun otherDaysNeededOnTheWayBackAreDownloaded() = runTest {
        for ((before, after) in listOf("2026-12-09" to "2026-12-07", "2026-12-07" to "2026-12-09")) {
            val rig = Rig(this)
            rig.needed.value = listOf(before)
            val first = rig.open()
            assertEquals(dayStart(before), rig.listener.downloads.last().second)
            rig.leave(first)

            rig.needed.value = listOf(after)
            val back = rig.open()
            val start = DownloadStart.From(dayStart(after))
            assertEquals("$before, then $after", start, back.starts.last())
            assertEquals("read from there", start.fromMs, rig.listener.downloads.last().second)
            assertEquals("and only that is still read", 1, rig.listener.reading)
            assertEquals("the list says from where", start, (back.bookings.last() as Live.Rows).window)
            assertFalse("the list never went", back.bookings.any { it == null })
            rig.leave(back)
        }
    }

    /** Somebody who goes by another id as well now: worked out again, and their bookings are read for both. */
    @Test fun whoIsLookingIsWorkedOutAgain() = runTest {
        val rig = Rig(this)
        val first = rig.open()
        rig.leave(first)

        rig.ids = listOf("sam", "sam-before")
        val back = rig.open()
        assertEquals(rig.ids, (back.viewers.last() as ViewerState.Ready).viewer.ownBookingIds)
        assertEquals(rig.ids, (rig.listener.downloads.last().first.single() as PlannedQuery.Where).values)
        assertEquals("only theirs of now is still read", 1, rig.listener.reading)
    }

    /** "Couldn't load the rules" is never held back, and after it a page that comes back is loading, as the first time. */
    @Test fun couldNotLoadTheRulesIsSaidOnTheWayBack() = runTest {
        val rig = Rig(this)
        val first = rig.open()
        rig.leave(first)

        rig.missing += "taskViewerRole"
        rig.missing += "bookingLoadStart"
        val back = rig.open()
        assertEquals(ViewerState.RulesUnavailable, back.viewers.last())
        assertEquals(DownloadStart.RulesUnavailable, back.starts.last())
        assertEquals(Live.RulesUnavailable, back.bookings.last())
        assertEquals(Live.RulesUnavailable, back.jobs.last())
        rig.leave(back)

        rig.missing.clear()
        val third = rig.open()
        assertEquals("no answer to leave standing", listOf(ViewerState.RulesUnavailable, ViewerState.Loading), third.viewers.take(2))
        assertEquals(listOf(DownloadStart.RulesUnavailable, DownloadStart.Loading), third.starts.take(2))
        assertTrue(third.viewers.last() is ViewerState.Ready)
        assertEquals(listOf("b1"), ids(third.bookings.last()))
    }
}
