package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Annual leave wrappers (LeaveRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class LeaveRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val records = objsOf(
        """[{"id":"h1","status":"approved","startDayKey":"2026-12-07","endDayKey":"2026-12-09","timeSlot":"FULL DAY"},
           {"id":"h2","status":"pending","startDayKey":"2026-12-10","endDayKey":"2026-12-10","timeSlot":"PM"}]""",
    )
    private fun role(admin: Boolean) =
        """{"isAdmin":$admin,"isSuperAdmin":false,"isManager":${!admin},"isOperativeMode":false}"""

    @Test fun theLeaveYearFollowsTheStartMonth() = runTest {
        assertEquals(
            objOf("""{"startDayKey":"2025-04-01","endDayKey":"2026-03-31","yearKey":"2025-04-01"}"""),
            engine.leaveYearBounds(JsonPrimitive(4), JsonPrimitive(3), "2026-02-10"),
        )
        val input = """{"annualLeaveEnabled":true,"startMonth":4,"endMonth":3,"orgStartMonth":1,"orgEndMonth":12,
                        "onDayKey":"2026-12-12","timeZone":"Europe/London","employment":null}"""
        assertEquals(
            objOf("""{"startDayKey":"2025-04-01","endDayKey":"2027-03-31","years":[2025,2026,2027]}"""),
            engine.annualLeaveBankHolidayRange(objOf(input)),
        )
    }

    @Test fun aDayIsFullHalfOrFree() = runTest {
        assertEquals(objOf("""{"kind":"approvedFull","recordId":"h1","isLocked":true}"""), engine.leaveDayKind(records, "2026-12-08", zone, emptyList()))
        assertEquals(
            objsOf("""[{"kind":"pendingHalf","recordId":"h2","isLocked":false},{"kind":"none","recordId":null,"isLocked":false}]"""),
            engine.leaveDayKinds(listOf(records to "2026-12-10", records to "2026-12-11"), zone, emptyList()),
        )
    }

    @Test fun daysInARangeSkipNonWorkingDaysAndHalveHalfDays() = runTest {
        assertEquals(1.0, answered(engine.leaveDaysInRange(records[0], "2026-12-08", "2026-12-31", zone, listOf("2026-12-09"))), 0.0)
        assertEquals(0.5, answered(engine.leaveDaysInRange(records[1], "2026-12-01", "2026-12-31", zone, emptyList())), 0.0)
    }

    @Test fun theDecisionNoteIsTrimmedTextOrNone() = runTest {
        assertEquals(Answered("Enjoy it"), engine.parseHolidayDecisionNote(JsonPrimitive("  Enjoy it  ")))
        assertEquals(Answered<String>(null), engine.parseHolidayDecisionNote(JsonPrimitive("   ")))
        assertEquals(Answered<String>(null), engine.parseHolidayDecisionNote(JsonNull))
    }

    @Test fun adjustmentLabelsAreSignedWithTheRightUnit() = runTest {
        assertEquals("+2 days", engine.annualLeaveAdjustmentLabel(JsonPrimitive(2)))
        assertEquals("−0.5 day", engine.annualLeaveAdjustmentLabel(JsonPrimitive(-0.5)))
        assertEquals("0 days", engine.annualLeaveAdjustmentLabel(JsonPrimitive(0)))
    }

    private val adjustments = objsOf(
        """[{"id":"b","userId":"OLLIE","days":-0.5,"reason":"","yearKey":"2026-01-01","createdBy":"mia","createdAtMs":1765000000000},
           {"id":"a","userId":"ollie","days":2,"reason":"Long service","yearKey":"2026-01-01","createdBy":"ada","createdAtMs":1764000000000},
           {"id":"c","userId":"ollie","days":1,"reason":"Old","yearKey":"2025-01-01","createdBy":"ada","createdAtMs":null},
           {"id":"d","userId":"pat","days":1,"reason":"x","yearKey":"2026-01-01","createdBy":"ada","createdAtMs":1}]""",
    )

    @Test fun aPersonsAdjustmentsAreTheirsOldestFirst() = runTest {
        // Any id they go by, without case; no creation time last; someone else's left out.
        assertEquals(listOf("a", "b", "c"), engine.annualLeaveAdjustmentsForPerson(adjustments, listOf("ollie"))?.map { it.text("id") })
        assertEquals(emptyList<JsonObject>(), engine.annualLeaveAdjustmentsForPerson(adjustments, emptyList()))
    }

    @Test fun theYearsAdjustmentDaysAreSummedByYearKey() = runTest {
        assertEquals(2.5, answered(engine.annualLeaveAdjustmentDaysForYear(adjustments, "2026-01-01")), 0.0)
        assertEquals(0.0, answered(engine.annualLeaveAdjustmentDaysForYear(objsOf("""[{"days":1,"yearKey":"2025-01-01"}]"""), "2026-01-01")), 0.0)
        assertEquals(1.0, answered(engine.annualLeaveAdjustmentDaysForYear(objsOf("""[{"days":1,"yearKey":" 2026-01-01 "}]"""), "2026-01-01")), 0.0)
    }

    /**
     * P50: the adjustments card is one answer. Exactly the leave year shown (a padded key still matches; last year's and
     * someone else's are left out), oldest first with no creation time last ("Saving…"), "No reason given", the
     * organisation's day (30 June 23:30 UTC is 1 Jul in London), " · by {name}" ("Someone" off the roster), the
     * `negative` flag, and the note only without a paid allowance. Expected values are node's at rulebook 1.125.0.
     */
    @Test fun theAdjustmentsCardIsOneAnswer() = runTest {
        val rows = objsOf(
            """[{"id":"late","userId":"ollie","days":2,"yearKey":"2026-01-01","reason":"Long service","createdAtMs":1782900000000,"createdBy":"ada"},
               {"id":"early","userId":"ollie","days":-0.5,"yearKey":"2026-01-01","reason":"","createdAtMs":1770076800000,"createdBy":"gone"},
               {"id":"untimed","userId":"ollie","days":1,"yearKey":" 2026-01-01 ","reason":"Moved over","createdBy":"ada"},
               {"id":"other-year","userId":"ollie","days":3,"yearKey":"2025-01-01","reason":"Old","createdAtMs":1740000000000,"createdBy":"ada"},
               {"id":"zero","userId":"ollie","days":0,"yearKey":"2026-01-01","reason":"Zero","createdAtMs":1771000000000,"createdBy":"ada"},
               {"id":"someone-else","userId":"mia","days":1,"yearKey":"2026-01-01","reason":"x","createdAtMs":1771000000000,"createdBy":"ada"}]""",
        )
        val roster = objsOf("""[{"id":"ada","firstName":"Ada","surname":"Admin","email":"ada@example.test"}]""")
        assertEquals(
            LeaveAdjustmentsCard(
                "Adjustments this leave year",
                null,
                listOf(
                    LeaveAdjustmentRow("early", "−0.5 day", negative = true, reason = "No reason given", caption = "3 Feb 2026 · by Someone"),
                    LeaveAdjustmentRow("zero", "0 days", negative = false, reason = "Zero", caption = "13 Feb 2026 · by Ada Admin"),
                    LeaveAdjustmentRow("late", "+2 days", negative = false, reason = "Long service", caption = "1 Jul 2026 · by Ada Admin"),
                    LeaveAdjustmentRow("untimed", "+1 day", negative = false, reason = "Moved over", caption = "Saving… · by Ada Admin"),
                ),
            ),
            engine.annualLeaveAdjustmentsCard(rows, listOf("ollie"), "2026-01-01", "Europe/London", showAuthor = true, roster = roster, hasAllowance = true),
        )
        // No author on My leave; the organisation's zone decides the day; no paid allowance adds the note.
        assertEquals(
            LeaveAdjustmentsCard(
                "Adjustments this leave year",
                "Kept, but not counted while there is no paid allowance.",
                listOf(LeaveAdjustmentRow("a", "+1 day", negative = false, reason = "R", caption = "1 Jul 2026")),
            ),
            engine.annualLeaveAdjustmentsCard(
                objsOf("""[{"id":"a","userId":"ollie","days":1,"yearKey":"2026-01-01","reason":"R","createdAtMs":1782900000000,"createdBy":"ada"}]"""),
                listOf("ollie"), "2026-01-01", "Pacific/Auckland", showAuthor = false, roster = emptyList(), hasAllowance = false,
            ),
        )
        assertEquals(
            LeaveAdjustmentsCard("Adjustments this leave year", null, emptyList()),
            engine.annualLeaveAdjustmentsCard(emptyList(), listOf("ollie"), "2026-01-01", "Europe/London", showAuthor = false, roster = emptyList(), hasAllowance = true),
        )
    }

    @Test fun theAuthorIsNamedFromTheRoster() = runTest {
        val roster = objsOf(
            """[{"id":"ada","firstName":"Ada","surname":"Admin","email":"ada@example.test"},
               {"id":"mia","firstName":"","surname":"","email":"mia@example.test","formerUserIds":["old-mia"]}]""",
        )
        assertEquals("Ada Admin", engine.annualLeaveAdjustmentAuthorName(objOf("""{"createdBy":"ADA"}"""), roster))
        assertEquals("mia@example.test", engine.annualLeaveAdjustmentAuthorName(objOf("""{"createdBy":"old-mia"}"""), roster))
        assertEquals("Someone", engine.annualLeaveAdjustmentAuthorName(objOf("""{"createdBy":"gone"}"""), roster))
    }

    @Test fun aDayKeyIsFixedEnglishWords() = runTest {
        assertEquals("17 Nov 2026", engine.englishDayKeyText("2026-11-17", "dayShortMonthYear"))
        assertEquals("3 Sept 2026", engine.englishDayKeyText("2026-09-03", "dayShortMonthYear"))
        assertEquals("", engine.englishDayKeyText("not a day", "dayShortMonthYear"))
    }

    /**
     * The adjustments card's list wrappers give, in order, exactly what the single wrappers give one call at a time; an
     * empty list makes no trip; an empty `englishDayKeyText` (not a day) is the rule's answer, as the single wrapper.
     */
    @Test fun theCardsListWrappersMatchTheSingleOnes() = runTest {
        val probes = listOf("2026-01-01", "2025-01-01", " 2026-01-01 ").map { objsOf("""[{"days":1,"yearKey":"$it"}]""") }
        assertEquals(
            probes.map { answered(engine.annualLeaveAdjustmentDaysForYear(it, "2026-01-01")) },
            engine.annualLeaveAdjustmentDaysForYearEach(probes, "2026-01-01"),
        )
        assertEquals(listOf(1.0, 0.0, 1.0), engine.annualLeaveAdjustmentDaysForYearEach(probes, "2026-01-01"))
        val days = listOf(JsonPrimitive(2), JsonPrimitive(-0.5), JsonPrimitive(1))
        assertEquals(days.map { engine.annualLeaveAdjustmentLabel(it) }, engine.annualLeaveAdjustmentLabels(days))
        val roster = objsOf(
            """[{"id":"ada","firstName":"Ada","surname":"Admin","email":"ada@example.test"},
               {"id":"mia","firstName":"","surname":"","email":"mia@example.test","formerUserIds":["old-mia"]}]""",
        )
        val made = objsOf("""[{"createdBy":"ADA"},{"createdBy":"old-mia"},{"createdBy":"gone"}]""")
        assertEquals(listOf("Ada Admin", "mia@example.test", "Someone"), engine.annualLeaveAdjustmentAuthorNames(made, roster))
        assertEquals(made.map { engine.annualLeaveAdjustmentAuthorName(it, roster) }, engine.annualLeaveAdjustmentAuthorNames(made, roster))
        val keys = listOf("2026-11-17", "2026-09-03", "not a day")
        assertEquals(listOf("17 Nov 2026", "3 Sept 2026", ""), engine.englishDayKeyTexts(keys, "dayShortMonthYear"))
        assertEquals(emptyList<Double>(), engine.annualLeaveAdjustmentDaysForYearEach(emptyList(), "2026-01-01"))
        assertEquals(emptyList<String>(), engine.annualLeaveAdjustmentLabels(emptyList()))
        assertEquals(emptyList<String>(), engine.annualLeaveAdjustmentAuthorNames(emptyList(), roster))
        assertEquals(emptyList<String>(), engine.englishDayKeyTexts(emptyList(), "dayShortMonthYear"))
    }

    /** All or nothing: one call with no answer (here a silent `englishDayKeyText` for one key) is no list, never a gap. */
    @Test fun oneMissingAnswerIsNoList() = runTest {
        val silentOne = object : RulebookEngine by engine {
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = engine.batch(calls).mapIndexed { i, answer ->
                if ((calls[i].args[0] as? JsonPrimitive)?.content == "2026-09-03") RuleAnswer.NoAnswer("test: silent") else answer
            }
        }
        assertEquals(null, silentOne.englishDayKeyTexts(listOf("2026-11-17", "2026-09-03"), "dayShortMonthYear"))
        assertEquals(listOf("17 Nov 2026"), silentOne.englishDayKeyTexts(listOf("2026-11-17"), "dayShortMonthYear"))
    }

    @Test fun theTeamTabAndItsEmptyLineDependOnTheViewer() = runTest {
        assertEquals(
            "Nobody else is in the company yet. People you add appear here once they have signed in.",
            engine.annualLeaveTeamEmptyMessage(objOf("""{"role":${role(true)}}""")),
        )
        assertEquals("Nobody reports to you yet. People you line-manage appear here.", engine.annualLeaveTeamEmptyMessage(objOf("""{"role":${role(false)}}""")))
        assertEquals(false, engine.annualLeaveTeamTabVisible(objOf("""{"viewer":{"id":"m","role":${role(false)}},"people":[],"roster":[]}""")))
        assertEquals(true, engine.annualLeaveTeamTabVisible(objOf("""{"viewer":{"id":"m","role":${role(true)}},"people":[],"roster":[]}""")))
    }

    @Test fun employmentInputAndRosterPeopleAreTheRulebooks() = runTest {
        assertEquals(
            Answered<kotlinx.serialization.json.JsonObject>(null),
            engine.annualLeaveEmploymentInput(objOf("""{"person":{"employmentType":"paye"},"payProfile":null,"privatePay":true,"payProfileRead":false}""")),
        )
        assertEquals(
            Answered(objOf("""{"employmentType":"cis","employmentTypeTransitionFrom":"paye","employmentTypeEffectiveAt":"2026-06-01T00:00:00.000Z"}""")),
            engine.annualLeaveEmploymentInput(
                objOf(
                    """{"person":{"employmentType":"paye"},"privatePay":true,"payProfileRead":true,"payProfile":{"fields":
                        {"employmentType":"cis","employmentTypeTransitionFrom":"paye","employmentTypeEffectiveAt":"2026-06-01T00:00:00.000Z"}}}""",
                ),
            ),
        )
        // Private pay off: the person's own fields (was the Annual leave report's twin wrapper, known issue #110).
        assertEquals(
            Answered(objOf("""{"employmentType":"paye","employmentTypeTransitionFrom":null,"employmentTypeEffectiveAt":null}""")),
            engine.annualLeaveEmploymentInput(objOf("""{"person":{"employmentType":"paye"},"payProfile":null,"privatePay":false,"payProfileRead":false}""")),
        )
        // With the reader's answer (`parsePayProfileDocument`: `{ subjectId, fields }`), as every caller passes it.
        val profile = engine.parsePayProfileDocument("p1", objOf("""{"employmentType":"paye","notAPayField":"x"}"""))!!
        assertEquals(objOf("""{"subjectId":"p1","fields":{"employmentType":"paye"}}"""), profile)
        assertEquals(
            Answered(objOf("""{"employmentType":"paye","employmentTypeTransitionFrom":null,"employmentTypeEffectiveAt":null}""")),
            engine.annualLeaveEmploymentInput(JsonObject(mapOf(
                "person" to objOf("{}"), "payProfile" to profile, "privatePay" to JsonPrimitive(true), "payProfileRead" to JsonPrimitive(true),
            ))),
        )
        assertEquals(
            objsOf("""[{"id":"a","email":"a@example.test","name":"A","sameEmailUserIds":["a2"],"formerUserIds":[]}]"""),
            engine.rosterPeople(objsOf("""[{"id":"a","email":"a@example.test","name":"A"},{"id":"a2","email":"A@example.test","name":"A"}]"""))?.people,
        )
    }
}
