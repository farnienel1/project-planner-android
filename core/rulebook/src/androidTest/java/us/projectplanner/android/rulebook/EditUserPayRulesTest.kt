package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Edit user's pay, employment type and name rules (EditUserPayRules.kt, parity A56) against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class EditUserPayRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    // MARK: Employment type

    @Test fun aChangeToComeIsNamedByItsDay() = runTest {
        assertEquals("4 Jan 2027", engine.employmentEffectiveLabel(EmploymentTerms("paye", "self_employed", ms("2027-01-04T00:00:00Z")), "2026-12-24", zone))
        assertEquals("Effective immediately", engine.employmentEffectiveLabel(EmploymentTerms("paye"), "2026-12-24", zone))
    }

    @Test fun aNewTypeKeepsWhatItWasBeforeAndTheInstantItStarts() = runTest {
        // Far enough ahead to be still to come whenever this runs.
        val start = engine.organizationDayStartMs("2099-01-04", zone)!!
        assertEquals(EmploymentTerms("paye", "self_employed", ms("2099-01-04T00:00:00Z")), engine.applyEmploymentTypeChange(EmploymentTerms("self_employed"), "paye", start, zone))
        val now = engine.applyEmploymentTypeChange(EmploymentTerms("self_employed"), "paye", null, zone)!!
        val today = engine.dayKeyInOrganizationZone(Instant.now().toString(), zone)!!
        assertEquals("immediate: the start of the organisation's day", today, engine.dayKeyInOrganizationZone(Instant.ofEpochMilli(now.effectiveAtMs!!).toString(), zone))
        assertEquals(engine.organizationDayStartMs(today, zone), now.effectiveAtMs)
    }

    /** 1.201.0 (§4.4, §8): taken back before it counts, whatever day is picked, there is no change to store. */
    @Test fun aPlannedChangeTakenBackIsNoChange() = runTest {
        // Far enough ahead to be still to come whenever this runs.
        val planned = EmploymentTerms("self_employed", "paye", ms("2099-01-05T00:00:00Z"))
        for (day in listOf(null, "2099-01-05", "2099-02-01")) {
            assertEquals("$day", EmploymentTerms("paye"), engine.applyEmploymentTypeChange(planned, "paye", day?.let { engine.organizationDayStartMs(it, zone)!! }, zone))
        }
        val counted = EmploymentTerms("self_employed", "paye", ms("2026-01-05T00:00:00Z"))
        assertEquals("one that has counted keeps the days before today", "self_employed", engine.applyEmploymentTypeChange(counted, "paye", null, zone)!!.transitionFrom)
    }

    // MARK: Day rate and its history

    private suspend fun change(next: Double?, history: List<kotlinx.serialization.json.JsonObject>?) = engine.payRateChangeWrites(
        "u1", null, PayAmount(200.0, "day"), PayAmount(next, "day"), history, "2026-12-25", ms("2026-05-11T09:00:00Z"), zone,
    )

    @Test fun theFirstChangeAlsoRecordsTheRateItReplaces() = runTest {
        val rows = (change(220.0, emptyList()) as PayRateChange.Rows).rows
        assertEquals(listOf("2026-05-11" to 200.0, "2026-12-25" to 220.0), rows.map { it.text("effectiveDayKey") to it.number("dayRate") })
        assertEquals(listOf(ms("2026-05-10T23:00:00Z"), ms("2026-12-25T00:00:00Z")), rows.map { it.number("effectiveAtMs")!!.toLong() })
        for (row in rows) {
            assertEquals("u1", row.text("userId"))
            assertEquals(JsonPrimitive(""), row["operativeId"])
            assertEquals("day", row.text("payBasis"))
        }
    }

    @Test fun aClearedRateIsARowWithNone() = runTest {
        val stored = objOf("""{"id":"r0","userId":"u1","operativeId":"","dayRate":200,"payBasis":"day","effectiveAtMs":1778454000000,"effectiveDayKey":"2026-05-11"}""")
        val row = (change(null, listOf(stored)) as PayRateChange.Rows).rows.single()
        assertEquals(JsonNull, row["dayRate"])
        assertEquals(JsonNull, row["payBasis"])
    }

    @Test fun aHistoryThatDidNotLoadIsRefused() = runTest {
        assertEquals(PayRateChange.Refused("Pay history could not be loaded. Check your connection and save again."), change(220.0, null))
    }

    @Test fun aRateIsStoredUnderItsOwnBasisOnly() = runTest {
        assertEquals(objOf("""{"payBasis":"day","dayRate":220,"hourlyRate":null}"""), engine.exclusiveRates("day", 220.0))
        assertEquals(objOf("""{"payBasis":"hourly","dayRate":null,"hourlyRate":30.5}"""), engine.exclusiveRates("hourly", 30.5))
    }

    /** The person's pay copy `operativeProfiles/{uid}`: new, changed to the other basis, cleared, and unchanged. */
    @Test fun thePayCopyTakesOnlyWhatChanged() = runTest {
        val stored = objOf("""{"userId":"u1","payBasis":"day","dayRate":200,"assignedManagerUserId":"m1"}""")
        suspend fun write(before: kotlinx.serialization.json.JsonObject?, next: String) = engine.operativeProfileWriteFields(before, objOf(next))
        val day = """{"userId":"u1","payBasis":"day","dayRate":220,"hourlyRate":null}"""
        assertEquals(objOf("""{"set":{"userId":"u1","payBasis":"day","dayRate":220},"remove":[]}"""), write(null, day))
        assertEquals(objOf("""{"set":{"payBasis":"day","dayRate":220},"remove":[]}"""), write(stored, day))
        assertEquals(
            objOf("""{"set":{"payBasis":"hourly","hourlyRate":30},"remove":["dayRate"]}"""),
            write(stored, """{"userId":"u1","payBasis":"hourly","dayRate":null,"hourlyRate":30}"""),
        )
        assertEquals(
            objOf("""{"set":{},"remove":["payBasis","dayRate"]}"""),
            write(stored, """{"userId":"u1","payBasis":null,"dayRate":null,"hourlyRate":null}"""),
        )
        assertEquals(objOf("""{"set":{},"remove":[]}"""), write(stored, """{"userId":"u1","payBasis":"day","dayRate":200,"hourlyRate":null}"""))
    }

    @Test fun thePersonsRowsAreFiledUnderTheirIdsAndTheirRosterRows() = runTest {
        val ids = engine.personRateHistoryIds(
            objOf("""{"id":"u1","email":"a@x.test","formerUserIds":["f1"]}"""),
            listOf(objOf("""{"id":"o1","email":"A@x.test"}"""), objOf("""{"id":"o2","email":"b@x.test"}""")),
            listOf(objOf("""{"id":"u1","email":"a@x.test"}""")),
        )
        assertEquals(RateHistoryIds(listOf("u1", "f1"), listOf("o1")), ids)
    }

    /** What [UserEditor] sends: the removed amount's mark travels to the pay profile, and none of it stays when pay is private. */
    @Test fun aRemovedAmountsMarkReachesThePayProfileOnly() = runTest {
        val write = objOf("""{"firstName":"Ann","payBasis":"day","dayRate":220,"hourlyRate":"@remove"}""")
        assertEquals(objOf("""{"userId":"u1","payBasis":"day","dayRate":220,"hourlyRate":"@remove"}"""), engine.payProfileWriteFieldsFromProfileWrite("u1", write)!!.value)
        assertEquals(objOf("""{"firstName":"Ann"}"""), engine.sharedDocumentPayWrite(write, privatePay = true))
        assertEquals(write, engine.sharedDocumentPayWrite(write, privatePay = false))
        assertNull(engine.payProfileWriteFieldsFromProfileWrite("u1", objOf("""{"firstName":"Ann"}"""))!!.value)
    }

    // MARK: The company's own name for a person

    @Test fun theAccountsNameChangesOnlyInTheirHomeCompany() = runTest {
        assertEquals(MemberNameEditPlan(writeEntry = true, writeAccount = true), engine.memberNameEditPlan("org1", JsonPrimitive("org1")))
        assertEquals(MemberNameEditPlan(writeEntry = true, writeAccount = false), engine.memberNameEditPlan("org1", JsonPrimitive("org2")))
        assertEquals("organizations/org1/memberNames/u1", engine.memberNamePath("org1", "u1"))
    }

    @Test fun aNameNeedsAFirstNameAndIsStoredTrimmed() = runTest {
        assertEquals(Answered("Enter a first name."), engine.memberNameValidationError("", "Bee"))
        assertEquals(Answered<String>(null), engine.memberNameValidationError("Ann", "Bee"))
        assertEquals(objOf("""{"firstName":"Ann","surname":"Bee","updatedBy":"a1","updatedFrom":"android"}"""), engine.memberNameWriteFields(" Ann ", "Bee", "a1"))
        assertNull(engine.memberNameWriteFields("", "Bee", "a1"))
    }
}
