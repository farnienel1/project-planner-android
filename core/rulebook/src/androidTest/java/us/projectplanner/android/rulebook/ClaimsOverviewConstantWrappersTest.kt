package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The last wrappers no test called outside OvertimeRules.kt: the expense builders, who may edit a claim and a personal
 * audit's frozen copy (PayeClaimRules.kt), the roster's same-email ids and whole days between two day keys
 * (DailyOverviewRules.kt), and `RulebookEngine.constant`. Against the real packed rulebook; every expected value is what
 * node answered for the same input against `canonical-business.js`. Claims are read through `parsePayeClaims` first, and
 * audits are shaped as `parsePersonalSiteAudits` gives them, as `PayData`, `PayeClaimEditor` and `AuditCopyPdf` pass them.
 */
@RunWith(AndroidJUnit4::class)
class ClaimsOverviewConstantWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private val photo = """{"path":"organizations/org1/payeClaims/sam/sam_1796760000000.jpg","name":"Receipt","kind":"photo","contentType":"image/jpeg"}"""
    private val draft = objOf("""{"title":"Parking","details":"Car park","jobNumber":"J-100","date":"2026-12-08","amount":"12.50","evidence":[$photo]}""")
    private fun JsonObject.with(key: String, value: String) = JsonObject(this + (key to jsonOf(value)))

    private fun fields(currency: String) =
        """{"userId":"sam","title":"Parking","details":"Car park","jobNumber":"J-100","date":"2026-12-08","amount":12.5,"currency":"$currency",
            "evidence":[$photo],"createdBy":"sam","personUserId":"sam"}"""

    // MARK: - Expenses

    @Test fun anExpenseIsBuiltByTheRulebookOrRefused() = runTest {
        assertEquals(objOf(fields("EUR")), answered(engine.expenseWriteFields("sam", draft, "eur", "org1")).value)
        // An unknown currency is stored as GBP.
        assertEquals(objOf(fields("GBP")), answered(engine.expenseWriteFields("sam", draft, "XYZ", "org1")).value)
        assertEquals(null, answered(engine.expenseWriteFields("sam", draft.with("evidence", "[]"), "GBP", "org1")).value)
        assertEquals(null, answered(engine.expenseWriteFields(" ", draft, "GBP", "org1")).value)
        // Evidence from another organisation's folder.
        assertEquals(
            null,
            answered(engine.expenseWriteFields("sam", draft.with("evidence", photo.replace("org1", "org2").let { "[$it]" }), "GBP", "org1")).value,
        )
    }

    private suspend fun savedExpense(): JsonObject =
        answered(engine.parsePayeClaims("expense", listOf(StoredDocument("e1", objOf(fields("GBP")))), zone, "org1")).single()

    @Test fun anExpenseEditWritesOnlyWhatChanged() = runTest {
        val item = savedExpense()
        assertEquals(
            objOf("""{"set":{"details":"","amount":15},"remove":[]}"""),
            answered(engine.expenseUpdateWriteFields(item, "sam", draft.with("amount", "\"15\"").with("details", "\"\""), "org1")).value,
        )
        assertEquals(objOf("""{"set":{},"remove":[]}"""), answered(engine.expenseUpdateWriteFields(item, "sam", draft, "org1")).value)
        // Someone else's item, or a draft the rulebook refuses: none.
        assertEquals(null, answered(engine.expenseUpdateWriteFields(item, "kim", draft, "org1")).value)
        assertEquals(null, answered(engine.expenseUpdateWriteFields(item, "sam", draft.with("title", "\"\""), "org1")).value)
    }

    @Test fun onlyThePersonEditsTheirOwnClaims() = runTest {
        val item = savedExpense()
        assertEquals(listOf(true, false), engine.canEditPayeClaims("sam", listOf(item, item.with("userId", "\"kim\""))))
        assertEquals(listOf(true), engine.canEditPayeClaims(" sam ", listOf(item)))
        assertEquals(listOf(false), engine.canEditPayeClaims("", listOf(objOf("""{"userId":""}"""))))
        assertEquals(emptyList<Boolean>(), engine.canEditPayeClaims("sam", emptyList()))
    }

    // MARK: - A personal audit's frozen copy

    private val audit = objOf(
        """{"id":"pa1","ownerUserId":"sam","jobNumber":"J-1","jobName":"High St","type":"General","customTitle":"","date":"2026-12-08",
            "authorName":"Sam Lee","items":[{"id":"item-1","title":"Crack","location":"Stairs","comments":"Wide","assignee":"Kim","annotations":"",
              "imagePath":"organizations/org1/personalSiteAudits/sam/pa1/sam_1.jpg","takenAtMs":1796771400000},
            {"id":"item-2","title":"Gap","location":"","comments":"","assignee":"","annotations":"","imagePath":"","takenAtMs":null}],
            "createdAtMs":1796760000000}""",
    )
    private val emptyAudit = objOf(
        """{"id":"pa2","ownerUserId":"","jobNumber":"","jobName":"","type":"General","customTitle":"","date":"","authorName":"","items":[],"createdAtMs":null}""",
    )

    @Test fun theAuditPdfRowsAreTheRulebooks() = runTest {
        val rows = objOf(
            """{"title":"Personal site audit · General","lines":["Job number: J-1","Job name: High St","Author: Sam Lee","Date: Tue 8 Dec","Items: 2"],
                "items":[{"heading":"1. Crack","lines":["Taken 2026-12-08","Location: Stairs","Assignee: Kim","Wide"],
                  "imagePath":"organizations/org1/personalSiteAudits/sam/pa1/sam_1.jpg"},{"heading":"2. Gap","lines":[],"imagePath":""}]}""",
        )
        assertEquals(rows, engine.personalSiteAuditPdfRows(audit, zone))
        assertEquals(
            objOf("""{"title":"Personal site audit · General","lines":["Job number: —","Job name: —","Author: —","Date: —","Items: 0"],"items":[]}"""),
            engine.personalSiteAuditPdfRows(emptyAudit, zone),
        )
        assertEquals(
            objOf("""{"title":"Snag list","lines":["Job number: —","Job name: —","Author: —","Date: —","Items: 0"],"items":[]}"""),
            engine.personalSiteAuditPdfRows(emptyAudit.with("customTitle", "\"Snag list\"").with("type", "\"Snagging\""), zone),
        )
    }

    @Test fun theAuditCopyIsAttachedAsPdfEvidence() = runTest {
        assertEquals(
            objOf(
                """{"path":"organizations/org1/payeClaims/sam/pa1.pdf","name":"Site audit (General) · J-1 High St · Tue 8 Dec","kind":"personalSiteAudit",
                    "contentType":"application/pdf","auditId":"pa1"}""",
            ),
            answered(engine.personalSiteAuditEvidence(audit, "organizations/org1/payeClaims/sam/pa1.pdf")).value,
        )
        assertEquals(
            objOf("""{"path":"p.pdf","name":"Site audit (General)","kind":"personalSiteAudit","contentType":"application/pdf","auditId":"pa2"}"""),
            answered(engine.personalSiteAuditEvidence(emptyAudit, "p.pdf")).value,
        )
        assertEquals(
            objOf("""{"path":"p.pdf","name":"Snag list · Shop","kind":"personalSiteAudit","contentType":"application/pdf","auditId":null}"""),
            answered(
                engine.personalSiteAuditEvidence(emptyAudit.with("id", "\"\"").with("customTitle", "\"Snag list\"").with("jobName", "\"Shop\""), "p.pdf"),
            ).value,
        )
    }

    // MARK: - Daily Overview

    @Test fun calendarDaysBetweenTwoDayKeys() = runTest {
        assertEquals(11, engine.calendarDaysBetween("2026-12-01", "2026-12-12"))
        assertEquals(-11, engine.calendarDaysBetween("2026-12-12", "2026-12-01"))
        // Calendar days, not 24-hour spans: the clocks going forward is still two days.
        assertEquals(2, engine.calendarDaysBetween("2026-03-28", "2026-03-30"))
        assertEquals(1, engine.calendarDaysBetween("2026-12-31", "2027-01-01"))
        assertEquals(0, engine.calendarDaysBetween("2026-12-12", "2026-12-12"))
        // Not a day key: the rulebook's NaN is no number.
        assertEquals(null, engine.calendarDaysBetween("nope", "2026-12-12"))
    }

    private val users = objsOf(
        """[{"id":"u1","email":"sam@x.test"},{"id":"u2","email":"SAM@x.test","role":"admin"},{"id":"u3","email":"kim@x.test"},
           {"id":"u4","email":null},{"id":"U1","email":"other@x.test"}]""",
    )

    @Test fun theRostersSameEmailIdsPointAtTheKeptId() = runTest {
        assertEquals(objOf("""{"u2":"u1"}"""), engine.rosterPeople(users)?.userIdAliases)
        assertEquals(objOf("{}"), engine.rosterPeople(emptyList())?.userIdAliases)
    }

    /**
     * Known issue #121 (fixed): `rosterPeople` has one Kotlin wrapper (LeaveRules.kt) giving both halves of the answer,
     * as iOS `CanonicalBusinessEngine.rosterPeople`. The same values the two removed wrappers (`rosterPeopleRows`,
     * `rosterUserIdAliases`) read (node, 1.122.2).
     */
    @Test fun bothRosterPeopleWrappersReadTheSameAnswer() = runTest {
        assertEquals(
            objsOf(
                """[{"id":"u1","email":"sam@x.test","sameEmailUserIds":["u2"],"formerUserIds":[]},
                   {"id":"u3","email":"kim@x.test","sameEmailUserIds":[],"formerUserIds":[]},
                   {"id":"u4","email":null,"sameEmailUserIds":[],"formerUserIds":[]}]""",
            ),
            engine.rosterPeople(users)?.people,
        )
        assertEquals(objOf("""{"u2":"u1"}"""), engine.rosterPeople(users)?.userIdAliases)
    }

    /**
     * Known issue #122 (fixed): `organizationWeekDayKeys` has one Kotlin wrapper, `organizationWeek` (ScheduleRules.kt,
     * all of the answer); `organizationWeekDayKeysOf` (`dayKeys`, only when seven) and `organizationWeekStartDayKeyOf`
     * (`startDayKey`, not when empty) read its fields, as the removed `organizationWeekDays` and
     * `organizationWeekStartDayKey` did. iOS reads the same answer in two places (`weekDayKeys(containing:)`,
     * `organizationWeekStartDayKey(containing:)`). Same values as before (node, 1.122.2), including the clocks-change
     * week and a text that is not a day key.
     */
    @Test fun theThreeWeekWrappersReadTheSameAnswer() = runTest {
        val week = objOf(
            """{"startDayKey":"2026-03-23","endDayKey":"2026-03-29",
                "dayKeys":["2026-03-23","2026-03-24","2026-03-25","2026-03-26","2026-03-27","2026-03-28","2026-03-29"]}""",
        )
        assertEquals(week, engine.organizationWeek("2026-03-29", zone))
        assertEquals(
            listOf("2026-03-23", "2026-03-24", "2026-03-25", "2026-03-26", "2026-03-27", "2026-03-28", "2026-03-29"),
            engine.organizationWeek("2026-03-29", zone)?.let(::organizationWeekDayKeysOf),
        )
        assertEquals("2026-03-23", engine.organizationWeek("2026-03-29", zone)?.let(::organizationWeekStartDayKeyOf))
        // Not a day key: an empty week, so no days and no Monday.
        assertEquals(objOf("""{"startDayKey":"","endDayKey":"","dayKeys":[]}"""), engine.organizationWeek("12/12/2026", zone))
        assertEquals(null, engine.organizationWeek("12/12/2026", zone)?.let(::organizationWeekDayKeysOf))
        assertEquals(null, engine.organizationWeek("12/12/2026", zone)?.let(::organizationWeekStartDayKeyOf))
    }

    // MARK: - Constants

    @Test fun constantsAreReadAsExportedAndNothingElseIsAConstant() = runTest {
        assertEquals(
            RuleAnswer.Value(
                JsonPrimitive(
                    "The organisation's Project Planner subscription has lapsed. Please contact your system administrator and ask them to renew.",
                ),
            ),
            engine.constant("SUBSCRIPTION_LAPSED_MESSAGE"),
        )
        assertEquals(RuleAnswer.Value(arrOf("[1,1.25,1.5,1.75,2,2.25,2.5,2.75,3]")), engine.constant("OVERTIME_MULTIPLIER_STEPS"))
        assertEquals(RuleAnswer.Value(objOf("""{"admin":"Admin","manager":"Manager"}""")), engine.constant("JOB_MANAGER_LEVEL_LABELS"))
        // A function is not a constant, and a name the rulebook does not export has no answer: never a guessed value.
        val function = engine.constant("overtimeEditableUntil")
        assertTrue("$function", function is RuleAnswer.NoAnswer)
        val missing = engine.constant("NO_SUCH_CONSTANT")
        assertTrue("$missing", missing is RuleAnswer.NoAnswer)
    }
}
