package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant

/**
 * Which ids an operative's bookings and leave are asked for by ([OrganizationData], [ReadViewer.ownBookingIds]): only those
 * the security rules accept (`callerOwnsBookingId`: their own id, the ids their own users document stores, and the
 * Operatives rows on their email). One other id refuses the whole query, and My Schedule is empty.
 *
 * `personIdSet` and `bookingIdsForAccount` answer as the packed rules do for these people; [OrganizationDataTest] asks
 * the real ones, and [OwnReadsRulesEmulatorTest] puts the queries to web's real rules.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnReadIdsTest {
    private val nowMs = Instant.parse("2026-12-24T10:00:00Z").toEpochMilli()

    private fun list(e: JsonElement?) = (e as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
    private fun strings(ids: Collection<String>) = JsonArray(ids.map(::JsonPrimitive))
    private fun sameEmail(a: JsonObject, b: JsonObject) = a.text("email")?.trim()?.lowercase() == b.text("email")?.trim()?.lowercase()
    private fun storedIds(person: JsonObject) = listOf(person.text("id")!!) + list(person["formerUserIds"]) + list(person["sameEmailUserIds"])

    private val engine = CannedEngine(mapOf(
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject - "sameEmailUserIds" + ("id" to a[0])) },
        "parseOperativeDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "taskViewerRole" to { _ -> figuresObj("isOperativeMode" to true) },
        "effectivePermissions" to { _ -> figuresObj() },
        "personIdSet" to { a ->
            val person = a[0].jsonObject
            strings((storedIds(person) + a[1].jsonArray.map { it.jsonObject }.filter { sameEmail(person, it) }.flatMap(::storedIds)).distinct())
        },
        "bookingIdsForAccount" to { a ->
            val account = a[0].jsonObject
            val rows = a[1].jsonArray.map { it.jsonObject }.filter { sameEmail(account, it) }.map { it.text("id")!! }
            strings((listOf(account.text("id")!!) + list(account["formerIds"]) + list(account["aliasIds"]) + rows).distinct())
        },
        "securitySwitchOn" to { _ -> JsonPrimitive(true) },
        "operativeOwnLeaveEnabled" to { _ -> JsonPrimitive(true) },
        "dayKeyInOrganizationZone" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.take(10)) },
        "addCalendarDayKeys" to { a -> JsonPrimitive(java.time.LocalDate.parse((a[0] as JsonPrimitive).content).plusDays((a[1] as JsonPrimitive).content.toLong()).toString()) },
        "organizationDayStartMs" to { a -> JsonPrimitive(Instant.parse((a[0] as JsonPrimitive).content + "T00:00:00Z").toEpochMilli()) },
        "bookingLoadStart" to { _ -> figuresObj("startDayKey" to "2026-12-21", "reload" to false) },
        // Each plan asks for just the ids it was given.
        "bookingQueryPlan" to { a -> plan("bookings", "kind" to "own", "field" to "operativeId", "op" to "in", "values" to a.last().jsonObject["ownBookingIds"]) },
        "leaveQueryPlan" to { a ->
            val ids = a.last().jsonObject["ownIds"]
            JsonObject(plan("holidayBookings", "kind" to "own", "anyOf" to listOf("userId", "operativeId").map { figuresObj("field" to it, "op" to "in", "values" to ids) }) + ("readsEveryLeave" to JsonPrimitive(false)))
        },
        "parseHolidayDocuments" to { _ -> JsonArray(emptyList()) },
    ))

    private fun plan(collection: String, vararg query: Pair<String, Any?>) =
        figuresObj("queries" to listOf(figuresObj("collection" to collection, *query)))

    private class Listener(private val users: List<StoredDocument>, private val operatives: List<StoredDocument>) : PlannedListener {
        val asked = mutableListOf<PlannedQuery>()
        private fun rows(documents: List<StoredDocument>) = flowOf(PlannedRows(documents, fromCache = false, failedSources = 0))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            asked += queries
            return rows(if (queries.first().collection == "operatives") operatives else emptyList())
        }
        override fun listenUsers(organizationId: String) = rows(users)
        override fun listenOrganization(organizationId: String) = rows(emptyList())
        override fun listenDocument(path: String) = rows(emptyList())
    }

    private data class Asked(val bookings: List<String>, val leave: List<String>, val matched: List<String>)

    /** What [own] (the document of the signed-in `u1`) reads by, with [others] in the roster and [rows] in Operatives. */
    private suspend fun TestScope.asked(own: JsonObject, others: List<StoredDocument> = emptyList(), rows: List<StoredDocument> = emptyList()): Asked {
        val session = Session("u1", "ann@test.example", "org-1", "TEST", "UTC", "operative", JsonObject(own - "sameEmailUserIds" + ("id" to JsonPrimitive("u1"))), own)
        val listener = Listener(listOf(StoredDocument("u1", own)) + others, rows)
        val org = OrganizationData(engine, listener, session, flowOf(null), flowOf(listOf("2026-12-24")), backgroundScope, nowMs = { nowMs })
        val viewer = (org.viewer.first { it !is ViewerState.Loading } as ViewerState.Ready).viewer
        org.bookings.filterNotNull().first()
        org.leave.filterNotNull().first()
        val bookings = listener.asked.single { it.collection == "bookings" } as PlannedQuery.Where
        val leave = listener.asked.single { it.collection == "holidayBookings" } as PlannedQuery.AnyOf
        return Asked(bookings.values.sorted(), leave.parts.flatMap { it.second }.distinct().sorted(), viewer.allOwnBookingIds.sorted())
    }

    private fun own(vararg more: Pair<String, Any?>) = figuresObj("email" to "ann@test.example", "role" to "operative", *more)
    private val twin = StoredDocument("u1-other", figuresObj("email" to "Ann@Test.example", "role" to "operative"))
    private val row = StoredDocument("row-1", figuresObj("name" to "Ann", "email" to "ann@test.example"))

    private fun check(expected: List<String>, asked: Asked, matched: List<String> = expected) {
        assertEquals("bookings", expected, asked.bookings)
        assertEquals("leave", expected, asked.leave)
        assertEquals("rows already read are matched by", matched, asked.matched)
    }

    @Test fun onlyTheirOwnIdWithNoSecondLogin() = runTest { check(listOf("u1"), asked(own())) }

    @Test fun anOldLoginOnTheirOwnDocumentIsAskedFor() = runTest {
        check(listOf("u1", "u1-old"), asked(own("formerUserIds" to listOf("u1-old"))))
    }

    @Test fun aLinkedSecondLoginIsAskedForWhetherOrNotItsDocumentIsStillThere() = runTest {
        val linked = own("sameEmailUserIds" to listOf("u1-other"))
        check(listOf("u1", "u1-other"), asked(linked, listOf(twin)))
        check(listOf("u1", "u1-other"), asked(linked))
    }

    /** The fault: this id made the rules refuse every booking and leave record of the person. */
    @Test fun aSecondUsersDocumentThatIsNotLinkedIsNeverAskedFor() = runTest {
        check(listOf("u1"), asked(own(), listOf(twin)), matched = listOf("u1", "u1-other"))
    }

    /** The other document's own old logins are not theirs to read either. */
    @Test fun norAreTheOldLoginsOfThatDocument() = runTest {
        val withOld = StoredDocument(twin.id, JsonObject(twin.data + ("formerUserIds" to strings(listOf("u1-older")))))
        check(listOf("u1"), asked(own(), listOf(withOld)), matched = listOf("u1", "u1-older", "u1-other"))
    }

    @Test fun theOperativesRowOnTheirEmailIsAskedForInEveryCase() = runTest {
        check(listOf("row-1", "u1"), asked(own(), rows = listOf(row)))
        check(listOf("row-1", "u1", "u1-old"), asked(own("formerUserIds" to listOf("u1-old")), rows = listOf(row)))
        check(listOf("row-1", "u1"), asked(own(), listOf(twin), listOf(row)), matched = listOf("row-1", "u1", "u1-other"))
    }

    /** A stored list that is not a list is left out, never a failure of every read. */
    @Test fun aBrokenStoredListLeavesTheRestReadable() = runTest {
        check(listOf("u1"), asked(own("sameEmailUserIds" to JsonNull)))
        check(listOf("u1"), asked(own("sameEmailUserIds" to "u1-other")))
    }
}
