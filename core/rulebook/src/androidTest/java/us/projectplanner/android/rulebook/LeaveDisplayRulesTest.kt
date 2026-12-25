package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Annual leave as the apps show it (LeaveDisplayRules.kt, RULEBOOK §9 1.144.0, P20), from the real packed rulebook:
 * every `ruleCalls` entry of CrossPlatformContract.json goes through the typed wrapper and must give the contract's
 * answer. The functions with no entry of their own (`leaveRowStatus`, `leaveSpanText`, `leaveDaysText`,
 * `annualLeaveTeamSorted`, the two constants) are the answers node printed from the same packed script (1.145.0).
 */
@RunWith(AndroidJUnit4::class)
class LeaveDisplayRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    /** The contract's cases of [function], at least [atLeast] of them (never a vacuous pass). */
    private fun cases(function: String, atLeast: Int): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }
            .also { assertTrue("ruleCalls for $function: ${it.size}", it.size >= atLeast) }

    private fun JsonObject.input() = getValue("input").jsonObject
    private fun JsonObject.objects(key: String) = (this[key] as? JsonArray)?.map { it.jsonObject }.orEmpty()
    private fun JsonObject.keys(key: String) = (this[key] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true
    private fun name(case: JsonObject) = case.getValue("name").jsonPrimitive.content
    private fun <T : Any> want(read: (JsonElement?) -> T?, case: JsonObject): T = read(case["expected"]).also { assertNotNull(name(case), it) }!!

    @Test fun aPersonsRowsAreTheContracts() = runTest {
        for (c in cases("leaveRowsForPerson", 2)) {
            val i = c.input()
            assertEquals(name(c), want(::readLeavePersonRows, c), engine.leaveRowsForPerson(i.objects("records"), i.text("todayDayKey")!!, i.text("timeZone")!!, i.keys("nonWorkingDayKeys")))
        }
    }

    @Test fun myLeavesListsAreTheContracts() = runTest {
        for (c in cases("leavePhoneLists", 3)) {
            val i = c.input()
            assertEquals(
                name(c), want(::readLeavePhoneLists, c),
                engine.leavePhoneLists(i.objects("records"), i.text("todayDayKey")!!, i.text("timeZone")!!, i.keys("nonWorkingDayKeys"), i.flag("selfBooks")),
            )
        }
    }

    @Test fun aPersonsPageListsAreTheContracts() = runTest {
        for (c in cases("leavePersonPageLists", 1)) {
            val i = c.input()
            assertEquals(
                name(c), want(::readLeavePersonPageLists, c),
                engine.leavePersonPageLists(i.objects("records"), i.text("todayDayKey")!!, i.text("timeZone")!!, i.keys("nonWorkingDayKeys")),
            )
        }
    }

    @Test fun whoIsAwaySoonIsTheContracts() = runTest {
        for (c in cases("teamLeaveSoon", 2)) {
            val i = c.input()
            assertEquals(
                name(c), want(::readTeamLeaveSoon, c),
                engine.teamLeaveSoon(i.objects("records"), i.objects("people"), i.text("todayDayKey")!!, i.text("timeZone")!!, i.keys("nonWorkingDayKeys"), i.objects("roster")),
            )
        }
        assertEquals(14, engine.teamLeaveSoonDays())
    }

    @Test fun whoIsAlsoOffIsTheContracts() = runTest {
        val cases = cases("leaveAlsoOff", 2)
        for (c in cases) {
            val i = c.input()
            // Twice in one trip: the answers come back one per request, in order.
            val got = engine.leaveAlsoOff(List(2) { i.getValue("record").jsonObject }, i.objects("teamRecords"), i.objects("people"), i.objects("roster"), i.text("timeZone")!!, i.keys("nonWorkingDayKeys"))
            assertEquals(name(c), List(2) { want(::readLeaveAlsoOff, c) }, got)
        }
    }

    @Test fun eachDaysColourIsTheContracts() = runTest {
        val cases = cases("leaveCalendarDayColour", 11)
        val asked = cases.map { c ->
            val i = c.input()
            LeaveDayColourInput(
                kind = i.text("kind"),
                teamCount = (i["teamCount"] as? JsonPrimitive)?.intOrNull,
                teamPending = i.flag("teamPending"),
                bankHoliday = i.flag("bankHoliday"),
                weekend = i.flag("weekend"),
                selected = i.flag("selected"),
                inMonth = (i["inMonth"] as? JsonPrimitive)?.booleanOrNull != false,
            )
        }
        assertEquals(cases.map { it.getValue("expected").jsonPrimitive.content }, engine.leaveCalendarDayColours(asked))
    }

    @Test fun aRecordsColourIsTheContracts() = runTest {
        for (c in cases("leaveRecordColour", 1)) assertEquals(name(c), c.getValue("expected").jsonPrimitive.content, engine.leaveRecordColour(c.input()))
    }

    @Test fun theTeamListsSearchTradeAndOrderAreTheContracts() = runTest {
        for (c in cases("annualLeaveTeamFilter", 4)) {
            val i = c.input()
            val got = engine.annualLeaveTeamFilter(i.objects("people"), i.text("search"), i.text("trade"), i.text("sort")!!)
            assertEquals(name(c), c.getValue("expected").jsonArray.map { it.jsonObject }, got)
        }
        for (c in cases("annualLeaveTeamTrades", 1)) {
            val people = c.getValue("args").jsonArray[0].jsonArray.map { it.jsonObject }
            assertEquals(name(c), c.getValue("expected").jsonArray.map { it.jsonPrimitive.content }, engine.annualLeaveTeamTrades(people))
        }
    }

    // MARK: - No contract entry of their own: node's answers from the same packed script (1.145.0)

    @Test fun theTeamListInEachOrder() = runTest {
        val people = objsOf(
            """[{"id":"z","displayName":"Zoe Adams","subtitle":"zoe@site.test","tradeLabel":"Plumber","firstNameSort":"Zoe","surnameSort":"Adams"},
            {"id":"a","displayName":"ann Lee","subtitle":"ann@site.test","tradeLabel":"Electrician","firstNameSort":"ann","surnameSort":"Lee"},
            {"id":"b","displayName":"Bob Fox","subtitle":"bob@site.test","tradeLabel":"Plumber","firstNameSort":"Bob","surnameSort":"Fox"}]""",
        )
        suspend fun order(sort: String) = engine.annualLeaveTeamSorted(people, sort)?.map { it.text("id") }
        assertEquals(listOf("a", "b", "z"), order(AnnualLeaveTeamSort.FIRST_NAME))
        assertEquals(listOf("z", "b", "a"), order(AnnualLeaveTeamSort.SURNAME))
        assertEquals(listOf("a", "b", "z"), order(AnnualLeaveTeamSort.TRADE))
    }

    @Test fun theStatusWordsAndTheirColours() = runTest {
        suspend fun of(record: String) = engine.leaveRowStatus(objOf(record))
        assertEquals(LeaveRowStatusAnswer(LeaveRowStatus.APPROVED, "Approved", LeaveRowTone.GREEN), of("""{"status":"approved"}"""))
        assertEquals(LeaveRowStatusAnswer(LeaveRowStatus.CANCELLING, "Cancellation pending", LeaveRowTone.AMBER), of("""{"status":"approved","cancellationRequested":true}"""))
        assertEquals(LeaveRowStatusAnswer(LeaveRowStatus.PENDING, "Awaiting approval", LeaveRowTone.AMBER), of("""{"status":"pending"}"""))
        assertEquals(LeaveRowStatusAnswer(LeaveRowStatus.REJECTED, "Declined", LeaveRowTone.RED), of("""{"status":"rejected"}"""))
        assertEquals(
            mapOf(LeaveRowStatus.CANCELLING to "Cancellation pending", LeaveRowStatus.APPROVED to "Approved", LeaveRowStatus.PENDING to "Awaiting approval", LeaveRowStatus.REJECTED to "Declined"),
            engine.leaveRowStatusLabels(),
        )
    }

    @Test fun theDaysInWords() = runTest {
        assertEquals("Mon 7 Dec – Fri 11 Dec", engine.leaveSpanText(objOf("""{"startDayKey":"2026-12-07","endDayKey":"2026-12-11"}""")))
        assertEquals("Tue 8 Dec", engine.leaveSpanText(objOf("""{"startDayKey":"2026-12-08","endDayKey":"2026-12-08"}""")))
        assertEquals(listOf("0 days", "0.5 days", "1 day", "1.5 days", "3 days"), engine.leaveDaysTexts(listOf(0.0, 0.5, 1.0, 1.5, 3.0)))
        assertEquals("1 day", engine.leaveDaysText(1.0))
    }

    /** A declined record whose cancellation flag was never cleared is in both lists: My leave shows it once. */
    @Test fun aDeclinedRecordStillAskingToCancelIsInBothLists() = runTest {
        val record = objOf("""{"id":"x","startDayKey":"2026-12-21","endDayKey":"2026-12-21","status":"rejected","timeSlot":"PM","cancellationRequested":true}""")
        val rows = answered(engine.leaveRowsForPerson(listOf(record), "2026-12-08", zone, emptyList()))
        assertEquals(listOf("x"), rows.requests.map { it.id })
        assertEquals(listOf("x"), rows.declined.map { it.id })
        assertEquals(emptyList<LeavePersonRow>(), rows.upcoming)
    }

    /** A Team row's name, line, trade and the two names it sorts by (1.152.0, P20), several people in one go. */
    @Test fun aTeamPersonsRowIsTheContracts() = runTest {
        val cases = cases("annualLeaveTeamPersonRow", 4)
        assertEquals(
            cases.map { want(::readLeaveTeamRow, it) },
            engine.annualLeaveTeamPersonRows(cases.map { it.input()["user"] as? JsonObject to it.input()["operative"] as? JsonObject }),
        )
        assertEquals(emptyList<LeaveTeamRow>(), engine.annualLeaveTeamPersonRows(emptyList()))
    }

    /** The id sent with a row comes back, so the answer can be matched to the person. */
    @Test fun aFilteredTeamRowKeepsItsId() = runTest {
        val rows = answered(engine.annualLeaveTeamPersonRows(listOf(
            null to objOf("""{"firstName":"Jo","lastName":"Bell","tradeTypePreset":"Plumber"}"""),
            null to objOf("""{"firstName":"Al","lastName":"Ash","tradeTypePreset":"Electrician"}"""),
        ))).mapIndexed { i, row -> row.asInput("p$i") }
        assertEquals(listOf("p1", "p0"), engine.annualLeaveTeamFilter(rows, "", null, AnnualLeaveTeamSort.FIRST_NAME)?.map { it.text("id") })
        assertEquals(listOf("p0"), engine.annualLeaveTeamFilter(rows, "plum", null, AnnualLeaveTeamSort.FIRST_NAME)?.map { it.text("id") })
        assertEquals(listOf("p1"), engine.annualLeaveTeamFilter(rows, null, "Electrician", AnnualLeaveTeamSort.SURNAME)?.map { it.text("id") })
    }

    @Test fun theTeamsFiguresAreTheContracts() = runTest {
        for (c in cases("teamLeaveHero", 2)) {
            val i = c.input()
            fun count(key: String) = i.getValue(key).jsonPrimitive.intOrNull!!
            assertEquals(
                name(c), want(::readTeamLeaveHero, c),
                engine.teamLeaveHero(
                    count("awayTodayCount"), count("soonCount"), count("requestsWaiting"), count("peopleCount"),
                    i.getValue("takenDays").jsonArray.map { it.jsonPrimitive.doubleOrNull }, i.text("leaveYearLabel").orEmpty(),
                ),
            )
        }
    }

    @Test fun whatIsLeftAfterARequestIsTheContracts() = runTest {
        for (c in cases("leaveRemainingAfterText", 4)) {
            val i = c.input()
            fun number(key: String) = i.getValue(key).jsonPrimitive.doubleOrNull
            assertEquals(
                name(c), c.getValue("expected").jsonPrimitive.content,
                engine.leaveRemainingAfterText(i.flag("hasAllowance"), number("remaining"), number("allowance"), number("days")!!, i.flag("cancellationRequested")),
            )
        }
    }
}
