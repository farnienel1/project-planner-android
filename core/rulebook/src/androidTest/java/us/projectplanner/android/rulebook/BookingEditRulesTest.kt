package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The booking edit and delete wrappers (BookingEditRules.kt, wave 3 slice 3 part A) answer from the real packed
 * rulebook: RULEBOOK §1, §2, §4.3, §8, §13, §16, §25. Every expected value was checked with node against
 * canonical-business.js.
 */
@RunWith(AndroidJUnit4::class)
class BookingEditRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { json(it) })
        else -> error("unsupported $v")
    }

    private fun ts(seconds: Long) = obj("seconds" to seconds, "nanoseconds" to 0)

    private fun role(admin: Boolean = false, manager: Boolean = false, operative: Boolean = false) =
        obj("isSuperAdmin" to false, "isAdmin" to admin, "isManager" to manager, "isOperativeMode" to operative)

    private val operative = obj("role" to role(operative = true), "uid" to "op1", "ids" to listOf("op1"))
    private val manager = obj("role" to role(manager = true), "uid" to "m1", "ids" to listOf("m1"), "email" to "m1@x.test")
    private val admin = obj("role" to role(admin = true), "uid" to "a1", "ids" to listOf("a1"))
    private val labour = obj("collection" to "bookings", "projectId" to "job1")
    private val jobManaged = obj("managerIds" to listOf("m1"))
    private val jobOther = obj("managerIds" to listOf("m2"))

    // MARK: - Who may edit or delete

    @Test fun operativesNeverEditOrDelete() = runTest {
        assertEquals(false, engine.canWriteBooking(operative, labour, jobManaged, emptyList()))
        assertEquals(false, engine.canDeleteBooking(operative, labour, jobManaged, emptyList()))
        assertEquals(BookingRemoveAction.NONE, engine.bookingRemoveAction(operative, labour, jobManaged, emptyList()))
    }

    @Test fun aManagerEditsTheJobsTheyManageOnly() = runTest {
        assertEquals(true, engine.canWriteBooking(manager, labour, jobManaged, emptyList()))
        assertEquals(true, engine.canDeleteBooking(manager, labour, jobManaged, emptyList()))
        assertEquals(BookingRemoveAction.DELETE, engine.bookingRemoveAction(manager, labour, jobManaged, emptyList()))
        assertEquals(false, engine.canWriteBooking(manager, labour, jobOther, emptyList()))
        assertEquals(false, engine.canDeleteBooking(manager, labour, jobOther, emptyList()))
        assertEquals(BookingRemoveAction.NONE, engine.bookingRemoveAction(manager, labour, jobOther, emptyList()))
        // A missing job: admins only.
        assertEquals(false, engine.canWriteBooking(manager, labour, null, emptyList()))
        assertEquals(true, engine.canWriteBooking(admin, labour, null, emptyList()))
        // Named on the job through a managers-list row with their email.
        val byEmail = obj("role" to role(manager = true), "ids" to listOf("zz"), "email" to "m1@x.test")
        val rows = listOf(obj("id" to "row1", "email" to "M1@x.test"))
        assertEquals(true, engine.canWriteBooking(byEmail, labour, obj("managerIds" to listOf("row1")), rows))
    }

    @Test fun aManagersOwnNonJobBookingOnly() = runTest {
        val own = obj("collection" to "managerSiteBookings", "userId" to "m1", "locationType" to "office", "locationId" to null)
        val other = obj("collection" to "managerSiteBookings", "userId" to "m2", "locationType" to "office", "locationId" to null)
        assertEquals(true, engine.canWriteBooking(manager, own, null, emptyList()))
        assertEquals(false, engine.canWriteBooking(manager, other, null, emptyList()))
    }

    // MARK: - Edit writes

    /** A stored labour booking: Timestamps as `{ seconds, nanoseconds }`, 24 Nov 2026. */
    private val storedLabour = obj(
        "id" to "b1", "operativeId" to "op1", "projectId" to "job1", "jobCollection" to "projects",
        "date" to ts(1795478400), "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00",
        "isBreakRemoved" to false, "status" to "Confirmed", "bookedBy" to "a1",
        "createdAt" to ts(1795400000), "updatedAt" to ts(1795400000), "organizationId" to "o1",
    )

    private fun times(start: String?, end: String?, noBreak: Boolean = false, slot: String = "CUSTOM_HOURS") =
        obj("timeSlot" to slot, "workStartTime" to start, "workEndTime" to end, "isBreakRemoved" to noBreak)

    private fun keys(answer: JsonObject?) = (answer!!["set"] as JsonObject).keys

    @Test fun aTimesOnlyEditWritesTheSlotGroupAndNoDate() = runTest {
        val answer = engine.bookingUpdateWriteFields(storedLabour, JsonObject(times("07:00", "17:00") + ("jobCollection" to JsonPrimitive("projects"))))
        assertEquals(times("07:00", "17:00"), answer!!["set"])
        assertEquals(JsonArray(emptyList()), answer["remove"])
        // Nothing CreateGuard.editWaitsOnP51 holds back: no date, createdAt or updatedAt, and the times are text.
        assertEquals(setOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"), keys(answer))
    }

    @Test fun aBreakOnlyEditStillWritesTheWholeSlotGroup() = runTest {
        val answer = engine.bookingUpdateWriteFields(storedLabour, times("07:30", "16:00", noBreak = true))
        assertEquals(times("07:30", "16:00", noBreak = true), answer!!["set"])
    }

    @Test fun nothingChangedWritesNothing() = runTest {
        val empty = obj("set" to obj(), "remove" to emptyList<String>())
        assertEquals(empty, engine.bookingUpdateWriteFields(storedLabour, times("07:30", "16:00")))
        // An edit never re-creates a deleted booking.
        assertEquals(empty, engine.bookingUpdateWriteFields(null, times("08:00", "16:00")))
        assertEquals(empty, engine.managerSiteBookingUpdateWriteFields(null, times("08:00", "16:00")))
        assertEquals(empty, engine.subcontractorBookingWriteFields(null, times("08:00", "16:00")))
    }

    @Test fun whoBookedItAndWhenAreNeverRewritten() = runTest {
        val answer = engine.bookingUpdateWriteFields(
            storedLabour,
            obj("workStartTime" to "08:00", "bookedBy" to "x", "createdAt" to ts(1), "id" to "zz"),
        )
        assertEquals(obj("workStartTime" to "08:00"), answer!!["set"])
        // The same stored date passed back writes nothing for it.
        val sameDate = engine.bookingUpdateWriteFields(storedLabour, obj("date" to ts(1795478400), "workStartTime" to "08:00"))
        assertEquals(setOf("workStartTime"), keys(sameDate))
    }

    /**
     * The builder only drops `id`, `createdAt`, `organizationId` and `bookedBy`: a `date` or `updatedAt` in `next`
     * that differs from the stored value is written. So `next` must hold only what the screen changed. The same day
     * sent as milliseconds differs from the stored Timestamp and is written (then `CreateGuard.editWaitsOnP51` holds it).
     */
    @Test fun aDateOrUpdatedAtInNextIsWritten() = runTest {
        val msDate = engine.bookingUpdateWriteFields(storedLabour, obj("date" to 1_795_478_400_000L, "workStartTime" to "08:00"))
        assertEquals(setOf("date", "workStartTime"), keys(msDate))
        assertEquals("1795478400000", (msDate!!["set"] as JsonObject)["date"]!!.jsonPrimitive.content)
        val updatedAt = engine.bookingUpdateWriteFields(storedLabour, obj("updatedAt" to 1_795_600_000_000L))
        assertEquals(setOf("updatedAt"), keys(updatedAt))
    }

    @Test fun aNamedSlotRemovesTheTimes() = runTest {
        val answer = engine.bookingUpdateWriteFields(storedLabour, times(null, null, slot = "FULL DAY"))
        assertEquals(obj("timeSlot" to "FULL DAY", "isBreakRemoved" to false), answer!!["set"])
        assertEquals(JsonArray(listOf(JsonPrimitive("workStartTime"), JsonPrimitive("workEndTime"))), answer["remove"])
    }

    @Test fun managerScheduleTimesOnlyEdit() = runTest {
        val stored = obj(
            "id" to "s1", "userId" to "m1", "locationType" to "project", "locationId" to "job1", "customLocationName" to null,
            "jobCollection" to "projects", "date" to ts(1795478400), "timeSlot" to "CUSTOM_HOURS",
            "workStartTime" to "07:30", "workEndTime" to "16:00", "isBreakRemoved" to false,
            "createdAt" to ts(1795400000), "organizationId" to "o1",
        )
        assertEquals(times("08:00", "16:00"), engine.managerSiteBookingUpdateWriteFields(stored, times("08:00", "16:00"))!!["set"])
        assertEquals(times("07:30", "16:00", noBreak = true), engine.managerSiteBookingUpdateWriteFields(stored, times("07:30", "16:00", noBreak = true))!!["set"])
    }

    @Test fun subcontractorEdits() = runTest {
        val stored = obj(
            "id" to "c1", "subcontractorId" to "sc1", "projectId" to "job1", "jobCollection" to "projects",
            "date" to ts(1795478400), "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00",
            "isBreakRemoved" to false, "bookedBy" to "a1", "status" to "Confirmed",
            "bookedContactIds" to listOf("k1"), "bookedOperativeNames" to listOf("Kay"),
            "createdAt" to ts(1795400000), "updatedAt" to ts(1795400000),
        )
        assertEquals(times("08:00", "15:00"), engine.subcontractorBookingWriteFields(stored, times("08:00", "15:00"))!!["set"])
        val people = obj("bookedContactIds" to listOf("k1", "k2"), "bookedOperativeNames" to listOf("Kay", "Lee"))
        assertEquals(people, engine.subcontractorBookingWriteFields(stored, people)!!["set"])
    }

    // MARK: - Hours shown

    /** `effectivePayrollTimePolicy({}, '2026-11-24', 'Europe/London')`: the default working hours. */
    private val policy = Json.parseToJsonElement(
        """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,""" +
            """"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,""" +
            """"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30",""" +
            """"definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},""" +
            """"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30",""" +
            """"definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}""",
    ) as JsonObject

    private val tuesday = "2026-11-24"
    private val longDay = times("07:00", "18:00")

    @Test fun theHoursBreakdownAndTiles() = runTest {
        val days = engine.bookingHoursBreakdownDays(policy, listOf(tuesday, "2026-11-25"), longDay, zone)!!.value!!
        assertEquals("07:00–18:00 · 11.75 paid hours", days["summary"]!!.jsonPrimitive.content)
        val group = (days["groups"] as JsonArray).single() as JsonObject
        assertEquals(JsonArray(listOf(JsonPrimitive(tuesday), JsonPrimitive("2026-11-25"))), group["dayKeys"])
        assertEquals("Tuesday/Wednesday, full day", group["headerDetail"]!!.jsonPrimitive.content)

        val tiles = engine.bookingHoursTiles(policy, tuesday, longDay, zone)!!
        assertEquals(listOf("standard", "overtime"), tiles.map { it["kind"]!!.jsonPrimitive.content })
        assertEquals(listOf("Standard (−0.5 break)", "OT"), tiles.map { it["label"]!!.jsonPrimitive.content })
        assertEquals(listOf("8.5", "2.5"), tiles.map { it["value"]!!.jsonPrimitive.content })
    }

    @Test fun theShortfallAndItsAbsence() = runTest {
        val short = engine.bookingShortfall(policy, tuesday, listOf(times("07:30", "12:00")), zone)!!.value!!
        assertEquals("Short of a full Tuesday (07:30–16:00)", short["label"]!!.jsonPrimitive.content)
        assertEquals("3.5h", short["value"]!!.jsonPrimitive.content)
        assertNull(engine.bookingShortfall(policy, tuesday, listOf(longDay), zone)!!.value)
    }

    @Test fun hoursTexts() = runTest {
        assertEquals("17.5 hours", engine.bookingHoursCountText(17.5))
        assertEquals("1 hour", engine.bookingHoursCountText(1.0))
        assertEquals("Save · 17.5 hours", engine.saveHoursLabel(17.5))
    }

    @Test fun theBreakOnTheDay() = runTest {
        val text = engine.bookingBreakText(policy, tuesday, zone)!!.value!!
        assertEquals("30 min unpaid break 12:00–12:30", text["label"]!!.jsonPrimitive.content)
        assertEquals("Take off unpaid break (30 min, 12:00–12:30)", text["toggleLabel"]!!.jsonPrimitive.content)
        assertEquals("30 mins deducted 12:00–12:30", engine.bookingBreakDeductionText(policy, tuesday, longDay, zone)!!.value)
        assertNull(engine.bookingBreakDeductionText(policy, tuesday, times("07:00", "18:00", noBreak = true), zone)!!.value)
        assertEquals(true, engine.unpaidBreakAppliesOnDay(policy, tuesday, zone))
        // Saturday 28 Nov: the default Saturday break is paid.
        assertEquals(false, engine.unpaidBreakAppliesOnDay(policy, "2026-11-28", zone))
        assertEquals(
            obj("start" to 720, "end" to 750, "minutes" to 30, "paid" to false),
            engine.payrollBreakOnDay(policy, tuesday, zone)!!.value,
        )
    }

    // MARK: - Overtime rate

    private val organization = obj()

    /** An `OvertimeBookingInput`, every key present as iOS `OvertimeBookingInput.json` sends it. */
    private val overtimeBooking = obj(
        "id" to "b1", "collection" to "bookings", "personId" to "op1", "dayKey" to tuesday,
        "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:00", "workEndTime" to "18:00", "isBreakRemoved" to false,
        "otMultiplierOverride" to null, "status" to "Confirmed", "jobId" to "job1", "jobNumber" to "J-1", "jobName" to "Job",
    )

    @Test fun theEditRateControl() = runTest {
        val control = engine.overtimeRateControl(overtimeBooking, organization, zone)!!
        assertEquals(JsonPrimitive(true), control["show"])
        assertEquals("Organisation (×1.5)", control["organizationLabel"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, control["customMultiplier"])
        assertEquals(9, (control["steps"] as JsonArray).size)
        val fullDay = JsonObject(overtimeBooking + mapOf(
            "timeSlot" to JsonPrimitive("FULL DAY"), "workStartTime" to JsonNull, "workEndTime" to JsonNull,
        ))
        assertEquals(JsonPrimitive(false), engine.overtimeRateControl(fullDay, organization, zone)!!["show"])
    }

    @Test fun theRateWrites() = runTest {
        assertEquals(obj("set" to obj("otMultiplierOverride" to 2), "remove" to emptyList<String>()), engine.overtimeMultiplierWriteFields(null, 2.0))
        assertEquals(obj("set" to obj(), "remove" to listOf("otMultiplierOverride")), engine.overtimeMultiplierWriteFields(2.0, null))
        assertEquals(obj("set" to obj(), "remove" to emptyList<String>()), engine.overtimeMultiplierWriteFields(2.0, 2.0))
        assertEquals(obj("otMultiplierOverride" to 2), engine.overtimeMultiplierCreateFields(2.0, 1.5))
        assertEquals(obj(), engine.overtimeMultiplierCreateFields(1.5, 1.5))
        // Set back to the organisation's rate: removed; not on screen: kept; carried onto a new document.
        assertEquals(obj("otMultiplierOverride" to null), engine.overtimeMultiplierMoveFields(2.0, null, rateShown = true, organizationMultiplier = 1.5, newDocument = false))
        assertEquals(obj(), engine.overtimeMultiplierMoveFields(2.0, null, rateShown = false, organizationMultiplier = 1.5, newDocument = false))
        assertEquals(obj("otMultiplierOverride" to 2), engine.overtimeMultiplierMoveFields(null, 2.0, rateShown = true, organizationMultiplier = 1.5, newDocument = true))
    }

    @Test fun theCreateControlAndChecks() = runTest {
        val control = engine.overtimeRateCreateControl(organization, tuesday, zone)!!
        assertEquals(1.5, control["prefill"]!!.jsonPrimitive.content.toDouble(), 0.0)
        val marked = (control["options"] as JsonArray).map { it as JsonObject }.single { it["organization"] == JsonPrimitive(true) }
        assertEquals("×1.5 (organisation rate)", marked["label"]!!.jsonPrimitive.content)
        assertNull(engine.overtimeMultiplierValidationError(2.0)!!.value)
        assertNull(engine.overtimeMultiplierValidationError(null)!!.value)
        assertEquals("Choose an overtime rate from 1 to 3 in steps of 0.25.", engine.overtimeMultiplierValidationError(3.3)!!.value)
        assertEquals("Enter a start and a finish time that are different.", engine.revisedPayrollLineTimesError("07:00", "07:00")!!.value)
        // A finish before the start is an overnight booking.
        assertNull(engine.revisedPayrollLineTimesError("22:00", "06:00")!!.value)
    }

    // MARK: - Delete warning

    @Test fun deletingADayOnASignedTimesheetWarns() = runTest {
        val warning = "This day is on a signed timesheet. If it has not been exported, it goes back to the person to review " +
            "and sign again. An exported timesheet does not change."
        val signed = obj(
            "startDayKey" to "2026-11-23", "endDayKey" to "2026-11-29",
            "operativeSignedAt" to ts(1795500000), "operativeSignedByName" to "Ann",
        )
        assertEquals(warning, engine.bookingDeleteSignedTimesheetWarning(tuesday, listOf(signed))!!.value)
        assertEquals(warning, engine.bookingDeleteSignedTimesheetWarning(tuesday, listOf(obj(
            "startDayKey" to "2026-11-23", "endDayKey" to "2026-11-29", "exportedAt" to 1795500000000L,
        )))!!.value)
        // A day outside the sheet, a draft sheet, or a signature with no name or image: no warning.
        assertNull(engine.bookingDeleteSignedTimesheetWarning("2026-11-30", listOf(signed))!!.value)
        assertNull(engine.bookingDeleteSignedTimesheetWarning(tuesday, listOf(obj("startDayKey" to "2026-11-23", "endDayKey" to "2026-11-29", "status" to "Draft")))!!.value)
        assertNull(engine.bookingDeleteSignedTimesheetWarning(tuesday, listOf(obj(
            "startDayKey" to "2026-11-23", "endDayKey" to "2026-11-29", "operativeSignedAt" to ts(1795500000),
        )))!!.value)
        assertNull(engine.bookingDeleteSignedTimesheetWarning(tuesday, emptyList())!!.value)
    }

    @Test fun aStoredTimesheetsPayRunIsTheRulebooks() = runTest {
        // Known issue #57: how the person's sheets are read for the warning (iOS signedTimesheetCandidates).
        assertEquals("timesheet_", engine.timesheetDocumentPrefix())
        val run = engine.parsePayrunSnapshotSheet(
            "timesheet_u1_1795392000",
            obj("userId" to "u1", "weekStartKey" to "2026-11-23", "weekEndKey" to "2026-11-29", "operativeSignedAt" to ts(1795500000), "operativeSignedByName" to "Ann"),
            "Europe/London",
        )!!.value!!
        assertEquals("u1", run.text("userId"))
        assertEquals("2026-11-23", run.text("startDayKey"))
        assertEquals("2026-11-29", run.text("endDayKey"))
        // Stored as moments only: the days in the organisation's zone (16 and 22 Nov 00:00 in London).
        val moments = engine.parsePayrunSnapshotSheet(
            "timesheet_inv1_1794787200", obj("userId" to "inv1", "weekStart" to ts(1794787200), "weekEnd" to ts(1795305600)), "Europe/London",
        )!!.value!!
        assertEquals("2026-11-16", moments.text("startDayKey"))
        assertEquals("2026-11-22", moments.text("endDayKey"))
        // Not a timesheet id, or no userId: not a sheet.
        assertNull(engine.parsePayrunSnapshotSheet("settings_x", obj("userId" to "u1", "weekStartKey" to "2026-11-23"), "Europe/London")!!.value)
        assertNull(engine.parsePayrunSnapshotSheet("timesheet_u1_1795392000", obj("weekStartKey" to "2026-11-23"), "Europe/London")!!.value)
    }

    // MARK: - Who is told

    private val roster = listOf(
        obj("id" to "op1", "email" to "op1@x.test", "employmentType" to "PAYE", "assignedManagerUserIds" to listOf("lm1"), "isActive" to true, "permissionLevel" to "operative"),
        obj("id" to "lm1", "email" to "lm1@x.test", "employmentType" to "PAYE", "isActive" to true, "permissionLevel" to "manager"),
        obj("id" to "m1", "email" to "m1@x.test", "employmentType" to "PAYE", "assignedManagerUserIds" to listOf("lm1"), "isActive" to true, "permissionLevel" to "manager"),
        obj("id" to "jm1", "email" to "jm1@x.test", "isActive" to true, "permissionLevel" to "manager"),
    )

    @Test fun hoursChangedByTheOwnerTellsTheJobAndLineManagersNeverTheOwner() = runTest {
        assertEquals(listOf("jm1", "lm1"), engine.bookingHoursChangedRecipients(JsonPrimitive("m1"), listOf("jm1", "m1"), roster))
        assertEquals(listOf("jm1"), engine.bookingHoursChangedRecipients(JsonPrimitive("m1"), listOf("jm1", "m1"), emptyList()))
    }

    @Test fun aChangedOvertimeLineReopens() = runTest {
        val after = JsonObject(overtimeBooking + ("workEndTime" to JsonPrimitive("17:00")))
        // Without the person's reviews and requests any change to a booking with overtime reopens it.
        assertEquals(OvertimeLineReopened(reopened = true, returned = false), engine.overtimeLineReopened(overtimeBooking, after, organization, zone, null, null))
        assertEquals(OvertimeLineReopened(reopened = false, returned = false), engine.overtimeLineReopened(overtimeBooking, overtimeBooking, organization, zone, null, null))
        assertEquals(OvertimeLineReopened(reopened = false, returned = false), engine.overtimeLineReopened(overtimeBooking, after, organization, zone, emptyList(), emptyList()))
        val review = obj("bookingId" to "b1", "fingerprint" to "2026-11-24|CUSTOM HOURS|07:00|18:00|||confirmed", "requestId" to "r1", "decision" to "returned")
        assertEquals(OvertimeLineReopened(reopened = true, returned = true), engine.overtimeLineReopened(overtimeBooking, after, organization, zone, listOf(review), emptyList()))
    }

    @Test fun whoHearsAReopenedLine() = runTest {
        suspend fun told(actor: String, returned: Boolean, people: List<JsonObject> = roster) =
            engine.overtimeReopenedRecipients("op1", JsonPrimitive(actor), people, emptyList(), returned)
        assertEquals(listOf("op1"), told("m1", returned = false))
        assertEquals(listOf("op1", "lm1"), told("m1", returned = true))
        assertEquals(listOf("lm1"), told("op1", returned = true))
        // PAYE only.
        val selfEmployed = roster.map { if (it["id"] == JsonPrimitive("op1")) JsonObject(it + ("employmentType" to JsonPrimitive("Self-employed"))) else it }
        assertEquals(emptyList<String>(), told("m1", returned = true, people = selfEmployed))
    }

    @Test fun theReopenNotice() = runTest {
        assertEquals(
            OvertimeNoticeText("Overtime line reopened", "Your booking on Tue 24 Nov (J-1) changed. Check that overtime line and send it again."),
            engine.overtimeReopenedMessage(tuesday, "J-1", forLineManager = false, personName = null),
        )
        val forManager = engine.overtimeReopenedMessage(tuesday, null, forLineManager = true, personName = "Ann")!!
        assertEquals(
            "Ann's booking on Tue 24 Nov changed after you returned their overtime. They need to check it and send it again.",
            forManager.message,
        )
        assertFalse(forManager.message.contains("("))
    }

    // MARK: - Edit booking's day, slots and opening times (part C1)

    @Test fun theDayAndItsSlots() = runTest {
        assertEquals(false, engine.isWeekendDayKey("2026-12-09", zone))
        assertEquals(true, engine.isWeekendDayKey("2026-12-12", zone))
        assertEquals(true, engine.isWeekendDayKey("2026-12-13", zone))
        // The range form used for shading (known issue #116): one trip, the same answers per day, in any zone.
        val days = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13", "2027-01-01", "2027-01-02")
        for (z in listOf(zone, "Pacific/Auckland", "America/Los_Angeles")) {
            assertEquals(setOf("2026-12-12", "2026-12-13", "2027-01-02"), answered(engine.isWeekendDayKeys(days, z)))
        }
        assertEquals(emptySet<String>(), engine.isWeekendDayKeys(emptyList(), zone))
        assertEquals(emptySet<String>(), engine.isWeekendDayKeys(listOf("not a day"), zone))
        assertEquals(listOf("FULL DAY", "CUSTOM"), engine.allowedTimeSlotsOnDay("2026-12-09", zone))
        assertEquals(listOf("CUSTOM"), engine.allowedTimeSlotsOnDay("2026-12-12", zone))
        val words = listOf("FULL DAY", "FULL_DAY", "AM", "PM", "CUSTOM_HOURS", "Evening", "Overtime", "", null, "zzz")
        assertEquals(
            listOf("FULL_DAY", "FULL_DAY", "AM", "PM", "CUSTOM", "EVENING", "OVERTIME", "UNKNOWN", "UNKNOWN", "UNKNOWN"),
            words.map { engine.namedSlotKind(it) },
        )
        assertEquals("Wed 9 Dec", engine.timesheetChangeDayLabel("2026-12-09"))
        assertEquals("Sun 13 Dec", engine.timesheetChangeDayLabel("2026-12-13"))
        assertEquals("", engine.timesheetChangeDayLabel("bad"))
    }

    @Test fun theTimesASlotAndCustomHoursOpenOn() = runTest {
        val windows = engine.halfDayWindows(policy)!!
        assertEquals(obj("start" to 450, "end" to 960), windows["day"])
        assertEquals(obj("start" to 450, "end" to 720), windows["am"])
        assertEquals(obj("start" to 750, "end" to 960), windows["pm"])
        assertEquals(obj("start" to "07:30", "end" to "16:00", "kind" to "weekday"), engine.customHoursPrefillForDays(policy, listOf("2026-12-09"), zone)!!.value)
        assertEquals(obj("start" to "07:30", "end" to "13:00", "kind" to "weekend"), engine.customHoursPrefillForDays(policy, listOf("2026-12-12"), zone)!!.value)
        assertEquals(obj("start" to "07:30", "end" to "16:00", "kind" to "none"), engine.customHoursPrefillForDays(policy, listOf("2026-12-09", "2026-12-12"), zone)!!.value)
        assertNull(engine.customHoursPrefillForDays(policy, emptyList(), zone)!!.value)
    }

    @Test fun weekendNotesAndTheBreakWarning() = runTest {
        assertEquals(emptyList<String>(), engine.weekendBookingNotes(policy, listOf("2026-12-09"), zone))
        assertEquals(
            listOf("Saturday is paid on the hours you enter: 07:30–13:00 counts as 8h, hours outside it at 2×. Change it in Working hours."),
            engine.weekendBookingNotes(policy, listOf("2026-12-12"), zone),
        )
        assertEquals(
            listOf("Sunday is paid on the hours you enter, every hour at 2×. Change it in Working hours."),
            engine.weekendBookingNotes(policy, listOf("2026-12-13"), zone),
        )
        fun custom(start: String?, end: String?, removed: Boolean, slot: String = "CUSTOM_HOURS") =
            obj("timeSlot" to slot, "workStartTime" to start, "workEndTime" to end, "isBreakRemoved" to removed)
        assertEquals(
            "You are booking custom hours that cover the unpaid lunch break. Turn off Unpaid break to make sure they are paid for this time.",
            engine.customHoursBreakWarning(policy, "2026-12-09", custom("07:00", "18:00", removed = false), zone)!!.value,
        )
        assertNull(engine.customHoursBreakWarning(policy, "2026-12-09", custom("07:00", "18:00", removed = true), zone)!!.value)
        assertNull(engine.customHoursBreakWarning(policy, "2026-12-09", custom("13:00", "18:00", removed = false), zone)!!.value)
        assertNull(engine.customHoursBreakWarning(policy, "2026-12-09", custom(null, null, removed = false, slot = "FULL DAY"), zone)!!.value)
    }
}
