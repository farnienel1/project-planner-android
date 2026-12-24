package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Timesheet and pay wrappers (PayRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class PayRulesTest {
    private val engine get() = TestEngine.engine
    private val roster = objsOf(
        """[{"id":"boss","email":"boss@example.test","name":"Lee Boss"},{"id":"b2","email":"b2@example.test","name":"Kim Two"},
           {"id":"sam","email":"sam@example.test","name":"Sam"},{"id":"sam-old","email":"sam@example.test","name":"Sam"}]""",
    )

    @Test fun peopleIdsAndLineManagerLabelsAreTheRulebooks() = runTest {
        assertEquals(
            listOf(listOf("sam", "sam-old"), listOf("boss")),
            engine.personIdSets(objsOf("""[{"id":"sam","email":"sam@example.test"},{"id":"boss","email":"boss@example.test"}]"""), roster),
        )
        val people = objsOf("""[{"id":"sam","assignedManagerUserIds":["boss","b2"]},{"id":"x","hasNoLineManager":true},{"id":"y"}]""")
        assertEquals(listOf("Lee Boss +1 more", "No line manager", "Not set"), engine.lineManagerLabels(people, roster))
    }

    @Test fun whoSignsAndSeesTimesheets() = runTest {
        assertEquals(
            listOf(true, true, false),
            engine.timesheetSelfSignedAll(
                objsOf("""[{"role":"admin","timesheetSelfSign":true},{"role":"admin","isSuperAdmin":true},{"role":"manager","timesheetSelfSign":true}]"""),
            ),
        )
        assertEquals(true, engine.seesEveryUserTimesheet(objOf("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false}""")))
        assertEquals(false, engine.seesEveryUserTimesheet(objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")))
        assertEquals(true, engine.isPayeAccount(objOf("""{"employmentType":" PAYE "}""")))
        assertEquals(false, engine.isPayeAccount(objOf("""{"employmentType":"cis"}""")))
        assertEquals(listOf(true, false), engine.arePayeAccounts(listOf(objOf("""{"employmentType":" PAYE "}"""), objOf("""{"employmentType":"cis"}"""))))
    }

    @Test fun dayTextsAreTheRulebooks() = runTest {
        assertEquals("Sat 12 Dec", engine.formatPaymentRunDay("2026-12-12"))
        assertEquals("25 Nov", engine.formatPayePayrunDay("2026-11-25"))
        assertEquals("soon", engine.formatPayePayrunDay("soon"))
        assertEquals(listOf("2026-07-01", "2026-12-31"), engine.dayKeysInOrganizationZone(listOf("2026-06-30T23:30:00.000Z", "2026-12-31T23:30:00.000Z"), "Europe/London"))
    }

    @Test fun timesheetDocumentIdsAndRevisionsAreTheRulebooks() = runTest {
        assertEquals("timesheet_u1_1780268400", engine.timesheetDocumentId("u1", "2026-06-01", "Europe/London"))
        assertNull(engine.timesheetDocumentId("", "2026-06-01", "Europe/London"))
        val days = listOf("2026-06-01", "2026-05-25", "2026-01-05")
        assertEquals("many at once, as one by one", days.map { engine.timesheetDocumentId("u1", it, "Europe/London") }, engine.timesheetDocumentIds("u1", days, "Europe/London"))
        assertNull("one without an id is no answer", engine.timesheetDocumentIds("u1", days + "", "Europe/London"))
        assertEquals("u1", engine.timesheetDocumentSubjectId("timesheet_u1_1780268400_rev2"))
        assertEquals(
            objOf("""{"documentId":"timesheet_u1_1780268400_rev2","baseDocumentId":"timesheet_u1_1780268400","revision":2}"""),
            engine.parseTimesheetRevisionDocId("timesheet_u1_1780268400_rev2"),
        )
        assertNull(engine.parseTimesheetRevisionDocId("other"))
        assertEquals("REV 2", engine.timesheetRevisionLabel(2))
        assertEquals("", engine.timesheetRevisionLabel(0))
    }

    @Test fun signaturesDecideTheListBucket() = runTest {
        val signed = objOf("""{"operativeSignedAtMs":1780000000000,"operativeSignedByName":"Sam","managerSignedAtMs":null,"exportedAtMs":null}""")
        assertEquals("awaiting", engine.timesheetListBucket(signed, true))
        assertEquals("signed", engine.timesheetListBucket(signed, false))
        assertEquals("unsigned", engine.timesheetListBucket(objOf("{}"), true))
        assertEquals(true, engine.isTimesheetOperativeSigned(signed))
        assertEquals(false, engine.isTimesheetOperativeSigned(objOf("""{"operativeSignedAtMs":1780000000000}""")))
        assertEquals(true, engine.isTimesheetManagerSigned(objOf("""{"managerSignedAtMs":1780000000000}""")))
        assertEquals(false, engine.isTimesheetManagerSigned(objOf("""{"managerSignedAtMs":0}""")))
        assertEquals(true, engine.isTimesheetExported(objOf("""{"exportedAtMs":1780000000000}""")))
        assertEquals(false, engine.isTimesheetExported(objOf("{}")))
    }

    @Test fun totalsLeaveOutCancelledLinesAndRoundToPence() = runTest {
        val lines = objsOf(
            """[{"state":"approved","figures":{"overtimeHours":2}},{"state":"cancelled","figures":{"overtimeHours":1.5}},
               {"figures":{"overtimeHours":0.75}}]""",
        )
        assertEquals(2.75, answered(engine.overtimeLinesTotal(lines)), 0.0)
        assertEquals(19.76, answered(engine.payeClaimsTotal(objsOf("""[{"amount":12.5},{"amount":"7.255"},{"amount":"x"}]"""))), 0.0)
    }
}
