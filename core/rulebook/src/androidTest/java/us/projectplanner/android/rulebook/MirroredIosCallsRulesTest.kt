package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The rulebook calls Android makes that an iPhone test checks and no Android test named (known issue #472, A82), asked
 * of the real packed rulebook through Android's own wrappers. Each expected answer is the iPhone test's own, named at
 * the test; an answer no iPhone test gives is read from web's `lib/canonical` and says so.
 */
@RunWith(AndroidJUnit4::class)
class MirroredIosCallsRulesTest {
    private val engine get() = TestEngine.engine

    /** iOS `ScheduleLeaveMarksTests` and `DailyOverviewOtherRowTests`: the grid's legend, in this order. */
    @Test fun theJobScheduleLegend() = runTest {
        assertEquals(listOf("Standard", "Std + OT", "OT only", "Ann. leave", "Half day"), engine.constantStrings("JOB_SCHEDULE_LEGEND"))
    }

    /** iOS `Rulebook1330OvertimeTests` (the three labels) and `Rulebook1320OvertimeTests` (the refused return). */
    @Test fun theOvertimeWords() = runTest {
        assertEquals("Return overtime", engine.constantText("OVERTIME_RETURN_LABEL"))
        assertEquals("Send for approval", engine.constantText("OVERTIME_SEND_FOR_APPROVAL_LABEL"))
        assertEquals("Out of date", engine.constantText("OVERTIME_REPORT_OUT_OF_DATE_LABEL"))
        assertEquals("This request is no longer waiting for approval.", engine.constantText("OVERTIME_REQUEST_NOT_PENDING_MESSAGE"))
    }

    /** iOS `Rulebook1110PermissionLevelsTests`: a type change keeps the stored toggles; Operatives was never stored. */
    @Test fun aNewAccountTypeKeepsTheStoredToggles() = runTest {
        val manager = objOf("""{"id":"U1","email":"u1@example.com","role":"manager","manager":true}""")
        val admin = engine.accountTypePermissions("admin", manager)!!
        assertEquals(JsonPrimitive(true), admin["adminAccess"])
        assertEquals(JsonPrimitive(false), admin["operatives"])
        assertEquals(JsonPrimitive(false), admin["operativeMode"])
        // Web `permissionLevels.ts`: a stored toggle stays, and the level's own flags follow the new type.
        val stored = objOf("""{"role":"manager","permissions":{"manager":true,"operatives":true,"projects":true}}""")
        val operative = engine.accountTypePermissions("operative", stored)!!
        assertEquals(JsonPrimitive(true), operative["projects"])
        assertEquals(JsonPrimitive(true), operative["operativeMode"])
        assertEquals(JsonPrimitive(false), operative["adminAccess"])
    }

    /** iOS `SuperAdminEmploymentTypeTests`: an admin may change pay, their own included; an operative never their own. */
    @Test fun whoMayChangePay() = runTest {
        val admin = objOf("""{"userId":"super-1","isPlatformOwner":false,"isAdmin":true,"isManager":false,"hasOperativesAccess":false,"isOperativeMode":false}""")
        assertEquals(true, engine.canChangePersonPay(admin, objOf("""{"userId":"super-1","isOperative":false}""")))
        val operative = objOf("""{"userId":"op-1","isPlatformOwner":false,"isAdmin":false,"isManager":false,"hasOperativesAccess":false,"isOperativeMode":true}""")
        assertEquals(false, engine.canChangePersonPay(operative, objOf("""{"userId":"op-1","isOperative":true}""")))
        // Web `payAccess.ts`: a manager with Operatives, for an operative only and never for themselves.
        val manager = objOf("""{"userId":"mgr","isAdmin":false,"isManager":true,"hasOperativesAccess":true,"isOperativeMode":false}""")
        assertEquals(true, engine.canChangePersonPay(manager, objOf("""{"userId":"op-1","isOperative":true}""")))
        assertEquals(false, engine.canChangePersonPay(manager, objOf("""{"userId":"m2","isOperative":false}""")))
        assertEquals(false, engine.canChangePersonPay(manager, objOf("""{"userId":"MGR","isOperative":true}""")))
    }

    /** iOS `BookingIdentityTests` names the call; web `warningRows.ts` gives the answers, in the order asked. */
    @Test fun whichKindOfBookingEachPersonTakes() = runTest {
        val people = listOf(
            """{"id":"o","isActive":true,"isOperativeMode":true}""",
            """{"id":"m","isActive":true,"isOperativeMode":true,"isManager":true}""",
            """{"id":"s","isActive":true,"isSuperAdmin":true}""",
            """{"id":"gone","isActive":false,"isManager":true}""",
            """{"id":"none","isActive":true}""",
        ).map { objOf(it) }
        assertEquals(listOf("operative", "manager", "manager", null, null), engine.labourBookingKinds(people))
        assertEquals(emptyList<String?>(), engine.labourBookingKinds(emptyList()))
    }

    /** iOS `Rulebook1330AccessTests.testLineManagerChangedIgnoresOrderAndCase`. */
    @Test fun lineManagersInAnotherOrderOrCaseHaveNotChanged() = runTest {
        val before = objOf("""{"id":"OP","assignedManagerUserIds":["A","b"]}""")
        assertEquals(false, engine.lineManagerChanged(before, objOf("""{"id":"OP","assignedManagerUserIds":["B","a"]}""")))
        assertEquals(true, engine.lineManagerChanged(before, objOf("""{"id":"OP","assignedManagerUserIds":["A"]}""")))
        val none = objOf("""{"id":"OP","assignedManagerUserIds":[]}""")
        assertEquals(true, engine.lineManagerChanged(none, objOf("""{"id":"OP","assignedManagerUserIds":[],"hasNoLineManager":true}""")))
    }

    /** iOS `Rulebook1820Tests.testEveryNameEditWritesTheOrganisationEntry`. */
    @Test fun anOperativesManagerMayWriteAnOperativesName() = runTest {
        val opsManager = objOf("""{"role":"manager","manager":true,"operatives":true,"permissions":{"manager":true,"operatives":true}}""")
        val manager = objOf("""{"role":"manager","manager":true,"permissions":{"manager":true}}""")
        val operative = objOf("""{"role":"operative","operativeMode":true,"permissions":{"operativeMode":true}}""")
        assertEquals(true, engine.memberNameWriterManagesOperative(opsManager, operative))
        assertEquals(false, engine.memberNameWriterManagesOperative(manager, operative))
        assertEquals(false, engine.memberNameWriterManagesOperative(opsManager, manager))
    }

    /** iOS `RulebookParityTests.testScriptStampMatchesTheRulebookMirror`: the running script is the mirrored one. */
    @Test fun theRunningScriptsStampIsTheManifests() = runTest {
        val manifest = TestEngine.json("canonical/canonical-manifest.json").jsonObject
        val stamp = (engine.state.value as EngineState.Ready).stamp
        assertEquals(manifest["rulebookVersion"], JsonPrimitive(stamp.version))
        assertEquals(manifest["rulebookSha256"], JsonPrimitive(stamp.sha256))
    }

    /** iOS `Rulebook1130Tests` (`selfEmailChangeAction`): "bad" is invalid, an address is not; no text is not a shape. */
    @Test fun anEmailsShape() = runTest {
        assertTrue(engine.emailHasValidShape("b@x.com")!!)
        assertTrue(engine.emailHasValidShape(" B@x.com ")!!)
        assertFalse(engine.emailHasValidShape("bad")!!)
        assertFalse(engine.emailHasValidShape("")!!)
    }

    /** iOS `Rulebook1230Tests.testUserMissingLevelReadsTheStoredDocument`. */
    @Test fun aManagerRoleWithNoLevelFlagStoredIsADataFault() = runTest {
        assertEquals(true, engine.userMissingLevel(objOf("""{"id":"u1","email":"u@x.com","role":"manager"}""")))
        assertEquals(false, engine.userMissingLevel(objOf("""{"id":"u2","email":"v@x.com","role":"manager","permissions":{"manager":true}}""")))
        assertEquals(false, engine.userMissingLevel(objOf("""{"id":"u3","email":"w@x.com","role":"admin"}""")))
    }
}
