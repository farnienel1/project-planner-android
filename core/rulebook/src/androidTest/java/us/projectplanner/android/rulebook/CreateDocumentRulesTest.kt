package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The create-document wrappers (CreateDocumentRules.kt) answer from the real packed rulebook (1.123.0). Inputs and
 * answers are the `ruleCalls` entries of CrossPlatformContract.json (web's node run of lib/canonical, reproduced by the
 * packed script in web's own test), plus the refusals web's createWrites.ts gives for a missing `createdAtMs` and an
 * unusable leave request. iOS twin: not yet; iOS hand-off v1.123.0.
 */
@RunWith(AndroidJUnit4::class)
class CreateDocumentRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun aLabourBookingIsBuiltWhole() = runTest {
        val answer = engine.bookingCreateDocument(objOf(
            """{"id":"A1B2C3D4-0000-4000-8000-000000000001","operativeId":"U-1","projectId":"job-1","dateMs":1797206400000,"timeSlot":"custom","status":"Confirmed","bookedBy":"Sam Lee","workStartTime":"7:00","workEndTime":"16:00","bookingGroupId":"G-1","jobCollection":"projects","createdAtMs":1765700000000}""",
        ))
        val doc = (answer as CreateDocumentAnswer.Ok).document
        assertEquals(CreateDocumentBuilder.BOOKING, doc.builder)
        assertEquals("A1B2C3D4-0000-4000-8000-000000000001", doc.documentId)
        assertEquals(
            objOf("""{"id":"A1B2C3D4-0000-4000-8000-000000000001","operativeId":"U-1","projectId":"job-1","date":1797206400000,"timeSlot":"CUSTOM_HOURS","bookedBy":"Sam Lee","notes":"","status":"Confirmed","isBreakRemoved":false,"createdAt":1765700000000,"workStartTime":"07:00","workEndTime":"16:00","bookingGroupId":"G-1","jobCollection":"projects"}"""),
            doc.set,
        )
        assertEquals(listOf("date", "createdAt"), doc.timestampFields)
        assertEquals(listOf("updatedAt"), doc.serverTimeFields)
        assertTrue(doc.withWriteMetadata)
    }

    @Test fun aLabourBookingWithoutItsCreateInstantOrPersonIsRefused() = runTest {
        assertEquals(
            CreateDocumentAnswer.Refused(listOf("missing_operative_id")),
            engine.bookingCreateDocument(objOf("""{"id":"X","operativeId":"","projectId":"p","dateMs":1,"timeSlot":"FULL DAY","status":"Confirmed","bookedBy":"a","createdAtMs":1}""")),
        )
        assertEquals(
            CreateDocumentAnswer.Refused(listOf("missing_created_at")),
            engine.bookingCreateDocument(objOf("""{"id":"X","operativeId":"o","projectId":"p","dateMs":1,"timeSlot":"FULL DAY","status":"Confirmed","bookedBy":"a"}""")),
        )
    }

    @Test fun aSubcontractorBookingIsBuiltWhole() = runTest {
        val answer = engine.subcontractorBookingCreateDocument(objOf(
            """{"id":"S-1","subcontractorId":"firm-1","projectId":"job-1","dateMs":1765670400000,"timeSlot":"FULL DAY","bookedBy":"Sam Lee","createdAtMs":1765700000000}""",
        ))
        assertEquals(
            CreateDocument(
                builder = CreateDocumentBuilder.SUBCONTRACTOR_BOOKING,
                documentId = "S-1",
                set = objOf("""{"id":"S-1","subcontractorId":"firm-1","projectId":"job-1","date":1765670400000,"timeSlot":"FULL DAY","isBreakRemoved":false,"bookedBy":"Sam Lee","status":"Confirmed","bookedContactIds":[],"bookedOperativeNames":[],"createdAt":1765700000000}"""),
                timestampFields = listOf("date", "createdAt"),
                serverTimeFields = listOf("updatedAt"),
                withWriteMetadata = true,
            ),
            (answer as CreateDocumentAnswer.Ok).document,
        )
    }

    /** A firm's Custom day (P220): `customHoursBookingFields`' fields make the document, and the grid and Edit booking read them back. */
    @Test fun aFirmsCustomDayKeepsItsStartAndFinish() = runTest {
        val hours = engine.customHoursBookingFields("08:00", "14:15", isBreakRemoved = false, chosenMultiplier = null, organizationMultiplier = null) as CustomHoursFields.Ok
        val input = objOf("""{"id":"S-2","subcontractorId":"firm-1","projectId":"job-1","dateMs":1797638400000,"timeSlot":"CUSTOM","isBreakRemoved":false,"bookedBy":"Sam Lee","createdAtMs":1765700000000}""")
        val document = (engine.subcontractorBookingCreateDocument(JsonObject(input + hours.fields)) as CreateDocumentAnswer.Ok).document
        assertEquals(
            objOf("""{"id":"S-2","subcontractorId":"firm-1","projectId":"job-1","date":1797638400000,"timeSlot":"CUSTOM_HOURS","isBreakRemoved":false,"bookedBy":"Sam Lee","status":"Confirmed","bookedContactIds":[],"bookedOperativeNames":[],"createdAt":1765700000000,"workStartTime":"08:00","workEndTime":"14:15"}"""),
            document.set,
        )
        val cell = engine.subcontractorScheduleCell(objOf(
            """{"bookings":[{"timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"14:15"}],"day":null,"dayKey":"2026-12-19"}""",
        ))?.value
        assertEquals("08:00–14:15", cell?.text("headline"))
        val edit = engine.editSlotChoices("CUSTOM_HOURS", "08:00", "14:15", "2026-12-19", "Europe/London", JsonNull)!!
        assertEquals("08:00" to "14:15", edit.openedStart to edit.openedEnd)
        // Times out of order make no booking.
        assertEquals(
            CustomHoursFields.Refused("Choose an end time after the start time."),
            engine.customHoursBookingFields("14:15", "08:00", isBreakRemoved = false, chosenMultiplier = null, organizationMultiplier = null),
        )
    }

    @Test fun aLeaveRequestIsBuiltWithOrganisationMidnights() = runTest {
        val pending = engine.holidayRequestCreateDocument(objOf(
            """{"id":"H-1","organizationId":"org-1","userId":"U-1","startDayKey":"2026-12-21","endDayKey":"2026-12-23","timeSlot":"FULL DAY","timeZone":"Europe/London"}""",
        )) as CreateDocumentAnswer.Ok
        assertEquals(
            objOf("""{"id":"H-1","organizationId":"org-1","userId":"U-1","operativeId":null,"startDate":1797811200000,"endDate":1797984000000,"status":"pending","timeSlot":"FULL DAY","approvedByUserId":null,"cancellationRequestedAt":null,"cancellationRequestedByUserId":null,"decisionNote":null,"approvedAt":null}"""),
            pending.document.set,
        )
        assertEquals(listOf("startDate", "endDate"), pending.document.timestampFields)
        assertEquals(CreateDocumentBuilder.HOLIDAY_REQUEST, pending.document.builder)
        assertEquals(listOf("createdAt", "updatedAt"), pending.document.serverTimeFields)

        // Approved on a BST day: midnight in London is 23:00 UTC the day before; `approvedAt` takes the server time.
        val approved = engine.holidayRequestCreateDocument(objOf(
            """{"id":"H-2","organizationId":"org-1","userId":"U-1","startDayKey":"2026-07-06","timeSlot":"AM","status":"approved","approvedByUserId":"U-1","timeZone":"Europe/London"}""",
        )) as CreateDocumentAnswer.Ok
        assertEquals(jsonOf("1783292400000"), approved.document.set["startDate"])
        assertFalse("approvedAt" in approved.document.set)
        assertEquals(listOf("createdAt", "updatedAt", "approvedAt"), approved.document.serverTimeFields)
    }

    @Test fun anUnusableLeaveRequestIsRefused() = runTest {
        assertEquals(
            CreateDocumentAnswer.Refused(listOf("invalid")),
            engine.holidayRequestCreateDocument(objOf("""{"id":"H","organizationId":"o","userId":"","startDayKey":"nope","timeZone":"Europe/London"}""")),
        )
    }

    @Test fun aNewDocumentIdIsAnUpperCaseUuid() = runTest {
        assertEquals(true, engine.isNewDocumentIdForm("3F2504E0-4F89-41D3-9A0C-0305E82C3301"))
        assertEquals(false, engine.isNewDocumentIdForm("3f2504e0-4f89-41d3-9a0c-0305e82c3301"))
        val form = engine.newDocumentIdForm()!!
        assertEquals("uuid", form.kind)
        assertEquals("upper", form.case)
        assertEquals("^[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}$", form.pattern)
        assertEquals(true, engine.isNewDocumentIdForm(form.example))
        // An id the app makes has that form (java.util.UUID, upper case, as iOS `UUID().uuidString`).
        assertEquals(true, engine.isNewDocumentIdForm(java.util.UUID.randomUUID().toString().uppercase()))
    }
}
