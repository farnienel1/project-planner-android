package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The adjustment form's wrappers (AnnualLeaveAdjustmentRules.kt) against the real packed rulebook; expected values are
 * node's answers from the same canonical-business.js.
 */
@RunWith(AndroidJUnit4::class)
class AnnualLeaveAdjustmentRulesTest {
    private val engine get() = TestEngine.engine

    private val roster = objsOf(
        """[
          {"id":"admin1","firstName":"Ann","surname":"Admin","email":"a@x.test","isActive":true,
           "role":{"isAdmin":true,"isSuperAdmin":false,"isManager":false,"isOperativeMode":false}},
          {"id":"lm1","firstName":"Lee","surname":"Manager","email":"l@x.test","isActive":true,
           "role":{"isAdmin":false,"isSuperAdmin":false,"isManager":true,"isOperativeMode":false}},
          {"id":"op1","firstName":"Sam","surname":"Lee","email":"s@x.test","isActive":true,"lineManagerUserIds":["lm1"],"assignedManagerUserId":"lm1",
           "role":{"isAdmin":false,"isSuperAdmin":false,"isManager":false,"isOperativeMode":false}},
          {"id":"op2","firstName":"Pat","surname":"Other","email":"p@x.test","isActive":true,
           "role":{"isAdmin":false,"isSuperAdmin":false,"isManager":false,"isOperativeMode":false}}
        ]""",
    )
    private val admin = roster[0]
    private val manager = roster[1]
    private val person = roster[2]
    private val other = roster[3]

    @Test fun anAdminOrTheLineManagerMayAdjustButNeverThemselves() = runTest {
        assertEquals(true, engine.canAdjustAnnualLeave(admin, person, roster))
        assertEquals(true, engine.canAdjustAnnualLeave(manager, person, roster))
        assertEquals(false, engine.canAdjustAnnualLeave(other, person, roster))
        assertEquals(false, engine.canAdjustAnnualLeave(admin, admin, roster))
    }

    @Test fun theAmountAndReasonAreCheckedByTheRulebook() = runTest {
        assertEquals(Answered<String>(null), engine.annualLeaveAdjustmentValidationError(2.0, "Long service"))
        assertEquals(
            Answered("Enter the days to add or take off, in half days (for example 2 or -0.5)."),
            engine.annualLeaveAdjustmentValidationError(0.25, "x"),
        )
        assertEquals(Answered("Add a reason for this change."), engine.annualLeaveAdjustmentValidationError(-1.0, "  "))
        assertEquals(Answered("Keep the reason to 200 characters."), engine.annualLeaveAdjustmentValidationError(1.0, "x".repeat(201)))
    }

    @Test fun theCreateFieldsAreTheRulebooksOrNone() = runTest {
        assertEquals(
            Answered(objOf("""{"userId":"op1","days":-1.5,"reason":"Sold back","yearKey":"2026-01-01","createdBy":"lm1"}""")),
            engine.annualLeaveAdjustmentCreateFields("op1", -1.5, " Sold back ", "2026-01-01", "lm1", listOf("2026-01-01")),
        )
        // Another leave year than the one offered, and adjusting yourself, are refused.
        assertEquals(Answered<Any>(null), engine.annualLeaveAdjustmentCreateFields("op1", 1.0, "x", "2025-01-01", "lm1", listOf("2026-01-01")))
        assertEquals(Answered<Any>(null), engine.annualLeaveAdjustmentCreateFields("op1", 1.0, "x", "2026-01-01", "op1", listOf("2026-01-01")))
    }

    @Test fun everyAdminButTheActorIsTold() = runTest {
        assertEquals(listOf("admin1"), engine.annualLeaveAdjustedRecipients(manager, roster))
        assertEquals(emptyList<String>(), engine.annualLeaveAdjustedRecipients(admin, roster))
    }

    @Test fun theNoticeKeepsTheReasonOutOfThePush() = runTest {
        assertEquals(
            AnnualLeaveAdjustedText(
                "Annual leave adjusted",
                "Lee Manager adjusted Sam Lee's annual leave by +2 days this leave year.",
                "Reason: Long service",
            ),
            engine.annualLeaveAdjustedNoticeText("Sam Lee", "Lee Manager", 2.0, " Long service "),
        )
        val noReason = answered(engine.annualLeaveAdjustedNoticeText("Sam Lee", "Lee Manager", -0.5, ""))
        assertEquals("Lee Manager adjusted Sam Lee's annual leave by \u22120.5 day this leave year.", noReason.message)
        assertNull(noReason.detail)
    }

    @Test fun theConstantsAreTheRulebooks() = runTest {
        assertEquals(
            "Adds or takes off days for this leave year only. It does not carry over, and it counts only while the person is PAYE.",
            engine.annualLeaveAdjustmentNote(),
        )
        assertEquals("annual_leave_adjusted", engine.annualLeaveAdjustedNoticeType())
        assertEquals("annualLeaveAdjustments", engine.annualLeaveAdjustmentsCollection())
        // Not listed in OFFLINE_ACTIONS: the rulebook answers online only (web proposal P280 asks to name it).
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("annual_leave.adjust"))
    }
}
