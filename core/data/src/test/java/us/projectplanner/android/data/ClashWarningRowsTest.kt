package us.projectplanner.android.data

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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.text

/**
 * Warnings' double bookings ([ClashWarningRows]) over stored rows. `clash-cards-canned.json` holds what the packed
 * script answered in node for each call, with the call's exact arguments: anything else asked fails the test. The real
 * engine is checked on the emulator (`WarningCardRulesTest`, `ScheduleDataTest`).
 */
class ClashWarningRowsTest {
    private val canned = Json.parseToJsonElement(javaClass.getResource("/clash-cards-canned.json")!!.readText()).jsonObject
    private val stored = canned.getValue("stored").jsonObject
    private fun rows(name: String) = stored.getValue(name).jsonArray.map { it.jsonObject }

    private val recorded: Map<Pair<String, JsonArray>, JsonElement> = canned.getValue("calls").jsonArray.map { it.jsonObject }
        .associate { (it.getValue("function").jsonPrimitive.content to it.getValue("args").jsonArray) to it.getValue("answer") }
    private val answers: Map<String, (JsonArray) -> JsonElement> = recorded.keys.map { it.first }.distinct().associateWith { name ->
        { args -> recorded[name to asRecorded(name, args)] ?: error("$name was not recorded for $args") }
    }

    /**
     * The fold was recorded before every person was sent with `listed` too (26 Dec), its last mark but one, which decides
     * nothing between these people: each must say it, and the recorded call is found without it.
     */
    private fun asRecorded(name: String, args: JsonArray): JsonArray = if (name != "rosterPeople") args else JsonArray(
        args.map { users -> JsonArray(users.jsonArray.map { it.jsonObject }.onEach { assertTrue("$it", "listed" in it) }.map { JsonObject(it - "listed") }) },
    )

    /** The answers with [change] made to each card of [function]. */
    private fun changed(function: String, change: (JsonObject) -> JsonObject): Map<String, (JsonArray) -> JsonElement> =
        answers + (function to { args -> JsonArray(answers.getValue(function)(args).jsonArray.map { change(it.jsonObject) }) })

    private suspend fun families(
        decisions: String = "none",
        scope: String = "all",
        scanDays: Set<String> = setOf("2026-12-08", "2026-12-09", "2026-12-10"),
        answers: Map<String, (JsonArray) -> JsonElement> = this.answers,
        engine: CannedEngine = CannedEngine(answers),
        jobIdOf: suspend (JsonObject, String) -> Maybe<String>? = { booking, collection -> Maybe(booking.text("projectId").takeIf { collection == "bookings" }) },
    ) = ClashWarningRows(engine, "Europe/London").rows(
        scanDays, JsonNull, rows("users"), rows("operatives"), rows("jobs"), rows("labour"), rows("managerBookings"),
        canned.getValue("scopes").jsonObject.getValue(scope).jsonObject, canned.getValue("decisions").jsonObject.getValue(decisions).jsonObject, jobIdOf,
    )

    /** An operative's two clashes in the scanned days: the third (29 Dec) and the erased person's are not there. */
    @Test fun anOperativesClashesAreTheRulebooksCards() = runTest {
        val family = families().operative!!
        assertEquals(listOf("b1|b2", "b3|b4"), family.active.map { it.key })
        assertEquals(emptyList<ClashCard>(), family.approved)
        val three = family.active.last()
        assertEquals("operative", three.kind)
        assertEquals("2026-12-09", three.dayKey)
        assertEquals("Ollie Op", three.personName)
        assertEquals("high", three.severity)
        assertEquals("Operative booking clash", three.title)
        assertEquals(listOf(CardWords("Ollie Op", true), CardWords(" is booked in three places on Wed 9 Dec.", false)), three.sentence)
        assertEquals("Wed 9 Dec", three.dayText)
        assertEquals(ClashOverlap("4h overlap", "10:00–14:00", "up to 3 at once"), three.overlap)
        assertEquals("Approve if it's intentional and it'll be noted on the weekly report.", three.note)
        assertEquals(listOf(
            ClashBooking("b3", "C1", "One", "07:30–12:00", "2h clashing"),
            ClashBooking("b4", "C2", "Two", "10:00–16:00", "4h clashing"),
            ClashBooking("b5", "C1", "One", "11:00–14:00", "3h clashing"),
        ), three.bookings)
        // What Approve writes: each overlapping pair, and no key of the cluster's own.
        assertEquals(listOf(ClashPair("b3", "b4", "b3|b4"), ClashPair("b3", "b5", "b3|b5"), ClashPair("b4", "b5", "b4|b5")), three.pairs)
        assertNull(three.ownKey)
        // What Dismiss asks and writes: the same pairs.
        assertEquals(listOf("b3|b4", "b3|b5", "b4|b5"), three.dismiss!!.keys)
        assertEquals("Operative booking clash", three.dismiss!!.title)
        assertEquals("Ollie Op on Wed 9 Dec 2026: Operative booking clash. C1 (One) · C2 (Two) · C1 (One). 4h overlap.", three.dismiss!!.detail)
        assertEquals("All day", family.active.first().bookings.first().time)
    }

    /** A manager's clash is approved and dismissed under its own key; the office booking has no job number. */
    @Test fun aManagersClashHasItsOwnKey() = runTest {
        val card = families().manager!!.active.single()
        val own = "mgr-clash-mia-2026-12-10-0"
        assertEquals(own to own, card.key to card.ownKey)
        assertEquals("manager", card.kind)
        assertEquals("medium", card.severity)
        assertEquals("Manager booking clash", card.title)
        assertEquals(listOf(ClashBooking("m1", null, "Office", "07:30–12:00", "4.5h clashing", BookingCollection.MANAGER_SCHEDULE), ClashBooking("b10", "C1", "One", "All day", "4.5h clashing", BookingCollection.LABOUR)), card.bookings)
        // The rule's own entries, one per booking, for the drawing of the day.
        assertEquals(listOf("m1", "b10"), card.entries.map { it.text("bookingId") })
        assertEquals(listOf(ClashPair("m1", "b10", null)), card.pairs)
        assertEquals(listOf(own), card.dismiss!!.keys)
    }

    @Test fun anApprovedClashMovesToApprovedAndADismissedOneIsGone() = runTest {
        val approved = families(decisions = "approved")
        assertEquals(listOf("b3|b4"), approved.operative!!.active.map { it.key })
        assertEquals(listOf("b1|b2"), approved.operative!!.approved.map { it.key })
        assertEquals(0 to 1, approved.manager!!.active.size to approved.manager!!.approved.size)
        val dismissed = families(decisions = "dismissed")
        assertEquals(listOf("b3|b4"), dismissed.operative!!.active.map { it.key })
        assertEquals(emptyList<ClashCard>(), dismissed.operative!!.approved)
        assertEquals(0 to 0, dismissed.manager!!.active.size to dismissed.manager!!.approved.size)
    }

    /**
     * An admin with two logins on one email, the plain one written last, and one booking under each: the fold is told
     * which login is the admin's (`admin`), so it is an admin's clash (Medium), as on web and iOS. Without that mark there is
     * no admin card at all (review of #396). The clash is worked out on the organisation's own 08:00–17:00 day.
     */
    @Test fun anAdminWithTwoLoginsKeepsTheirClash() = runTest {
        val two = canned.getValue("twoLogins").jsonObject
        fun list(name: String) = two.getValue(name).jsonArray.map { it.jsonObject }
        val families = ClashWarningRows(CannedEngine(answers), "Europe/London").rows(
            setOf("2026-12-08"), two.getValue("day"), list("users"), rows("operatives"), rows("jobs"), list("labour"), emptyList(),
            canned.getValue("scopes").jsonObject.getValue("all").jsonObject, canned.getValue("decisions").jsonObject.getValue("none").jsonObject,
        ) { booking, _ -> Maybe(booking.text("projectId")) }
        assertEquals(emptyList<ClashCard>(), families.operative!!.active)
        val card = families.manager!!.active.single()
        assertEquals("Admin booking clash" to "medium", card.title to card.severity)
        assertEquals(listOf("b20", "b21"), card.bookings.map { it.id })
        assertEquals(ClashOverlap("9h overlap", "08:00–17:00", null), card.overlap)
        assertEquals(listOf("mgr-clash-ada-2026-12-08-0"), card.dismiss!!.keys)
    }

    /**
     * Two days of one run of night bookings can share a first pair, so a `resolutionKey`: the page tells the cards apart by
     * the rulebook's `pairKey` (a list with one key twice stops the app). The shared key stays, as the rules read it.
     */
    @Test fun twoDaysWithTheSameKeyAreTwoCards() = runTest {
        val sameKey = changed("operativeClashCards") { row ->
            JsonObject(row + ("group" to JsonObject(row.getValue("group").jsonObject + ("resolutionKey" to JsonPrimitive("b1|b2")))))
        }
        // The groups differ from the recorded ones only by that key, so the decisions answer as for the recorded groups.
        val answers = sameKey + mapOf("isClashGroupApproved" to { _: JsonArray -> JsonPrimitive(false) })
        val active = families(answers = answers).operative!!.active
        assertEquals(listOf("b1|b2", "b1|b2"), active.map { it.key })
        assertEquals(listOf("b1|b2", "b3|b4|b5"), active.map { it.cardId })
        assertEquals(listOf(listOf("b1|b2"), listOf("b3|b4", "b3|b5", "b4|b5")), active.map { it.dismiss!!.keys })
        // The buttons find a card by its own id; the priority count is given the rulebook's key.
        assertEquals("2026-12-09", active.clash("b3|b4|b5")?.dayKey)
        assertEquals("2026-12-08", active.clash("b1|b2")?.dayKey)
        assertNull(active.clash("b3|b4"))
        assertEquals(listOf("b1|b2", "b1|b2"), WarningsData.severityRows(active).map { it.text("resolutionKey") })
    }

    /** A manager's clash is found by its id on the page, which is not the key it writes. */
    @Test fun aManagersClashIsFoundByItsOwnId() = runTest {
        val active = families().manager!!.active
        val card = active.single()
        assertEquals("m-m1|o-b10", card.cardId)
        assertEquals(card, active.clash(card.cardId))
        assertNull(active.clash(card.key))
    }

    /** A manager who looks after Mia only (`isWarningRowInScope`). */
    @Test fun onlyTheClashesInTheViewersScopeAreListed() = runTest {
        val scoped = families(scope = "miaOnly")
        assertEquals(emptyList<ClashCard>(), scoped.operative!!.active)
        assertEquals("Mia Manager", scoped.manager!!.active.single().personName)
    }

    @Test fun aDayNotScannedHasNoClash() = runTest {
        val tuesday = families(scanDays = setOf("2026-12-08"))
        assertEquals(listOf("b1|b2"), tuesday.operative!!.active.map { it.key })
        assertEquals(emptyList<ClashCard>(), tuesday.manager!!.active)
    }

    /** A family whose rules gave no answer is null, never an empty list; the other family stays. */
    @Test fun aFamilyWithNoAnswerIsLeftOutAndTheOtherStays() = runTest {
        val noOperatives = families(answers = answers - "operativeClashCards")
        assertNull(noOperatives.operative)
        assertNotNull(noOperatives.manager)
        val noManagers = families(answers = answers - "managerClashCards")
        assertNotNull(noManagers.operative)
        assertNull(noManagers.manager)
        assertNull(families(answers = answers - "isClashGroupApproved").operative)
        assertNull(families(answers = answers - "isClashApproved").manager)
        assertNull(families(answers = answers - "isWarningActive").manager)
        for (missing in listOf("rosterPeople", "isWarningRowInScope")) {
            val none = families(answers = answers - missing)
            assertNull(missing, none.operative)
            assertNull(missing, none.manager)
        }
        assertNull(families(jobIdOf = { _, _ -> null }).operative)
    }

    /**
     * Known issue #1761. Failed before: the scope and the approvals, two long lists, were sent once for each clash. A family asks each question
     * once for all its clashes, and one clash without an answer is no family, as when each was asked about by itself.
     */
    @Test fun aFamilysClashesAreAskedAboutTogether() = runTest {
        val engine = CannedEngine(answers)
        families(engine = engine)
        assertEquals(listOf(2, 2), engine.trips.filter { "isClashGroupApproved" in it }.map { it.size })
        assertEquals("the two operatives' and the manager's", listOf(2, 1), engine.trips.filter { "isWarningRowInScope" in it }.map { it.size })
        assertEquals(listOf(listOf("isClashApproved")), engine.trips.filter { "isClashApproved" in it })
        assertEquals(listOf(listOf("isWarningActive")), engine.trips.filter { "isWarningActive" in it })
        for (rule in listOf("isClashGroupApproved", "isWarningRowInScope")) {
            var asked = 0
            val second = families(engine = CannedEngine(answers) { function, _ -> function == rule && ++asked == 2 })
            assertNull(rule, second.operative)
            assertEquals("the other family stays", 1, second.manager!!.active.size)
        }
    }

    /** The qualification, unverified and material rows: those resolved are asked about in one trip, and one without an answer is no list. */
    @Test fun theOtherRowsAreAskedAboutTogether() = runTest {
        val rows = List(4) { NoticeRow("k$it", NoticeRow.QUALIFICATION, "2026-12-0${it + 1}", "t$it", "m$it") }
        val rule = mapOf("isWarningActive" to { a: JsonArray -> JsonPrimitive(a[0].jsonObject["resolutionKey"] !in a[1].jsonObject.getValue("resolvedKeys").jsonArray) })
        val decisions = Json.parseToJsonElement("""{"resolvedKeys":["k1"]}""").jsonObject
        val engine = CannedEngine(rule)
        assertEquals(listOf("k0", "k2", "k3"), engine.notResolved(rows, decisions)!!.map { it.key })
        assertEquals(listOf(4), engine.trips.map { it.size })
        assertNull(CannedEngine(rule) { _, args -> args[0].jsonObject["resolutionKey"] == JsonPrimitive("k2") }.notResolved(rows, decisions))
        assertEquals("nothing to ask", emptyList<NoticeRow>(), CannedEngine(emptyMap()).notResolved(emptyList(), decisions))
    }

    /** A card without its words, or without what its Dismiss writes, is no answer: never one with made-up words. */
    @Test fun aCardMissingAWordOrItsDismissIsNoAnswer() = runTest {
        val noTitle = changed("operativeClashCards") { row -> JsonObject(row + ("card" to JsonObject(row.getValue("card").jsonObject - "title"))) }
        assertNull(families(answers = noTitle).operative)
        val noKeys = changed("managerClashCards") { row -> JsonObject(row + ("dismiss" to JsonObject(row.getValue("dismiss").jsonObject + ("keys" to JsonArray(emptyList()))))) }
        assertNull(families(answers = noKeys).manager)
        val noDismiss = changed("operativeClashCards") { row -> JsonObject(row + ("dismiss" to JsonPrimitive("x"))) }
        assertNull(families(answers = noDismiss).operative)
        val noPairKey = changed("operativeClashCards") { row -> JsonObject(row + ("group" to JsonObject(row.getValue("group").jsonObject - "pairKey"))) }
        assertNull(families(answers = noPairKey).operative)
    }
}
