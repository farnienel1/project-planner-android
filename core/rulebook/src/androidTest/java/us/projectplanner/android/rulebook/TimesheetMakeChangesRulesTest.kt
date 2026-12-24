package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Correcting a timesheet after sign-off (TimesheetMakeChangesRules.kt) and ⚙ on a labour line, answered by the real packed
 * rulebook (RULEBOOK §8 1.72.0, 1.76.0, 1.77.0, 1.90.0, 1.167.0, 1.173.0).
 */
@RunWith(AndroidJUnit4::class)
class TimesheetMakeChangesRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun JsonObject.with(vararg more: Pair<String, kotlinx.serialization.json.JsonElement>) = JsonObject(this + mapOf(*more))

    private val signed = json(
        """{"userId":"u1","weekStartKey":"2026-11-16","weekEndKey":"2026-11-30","priceWorkEntries":[],"expenseEntries":[],
            "operativeSignedAt":{"seconds":1796115600,"nanoseconds":0},"operativeSignedByName":"Sam"}""",
    )
    private fun override(fingerprint: String) = json("""{"lines":[{"id":"op-b1-normal","amount":255$fingerprint}],"priceWork":[],"expenses":[]}""")
    private val signedOff = signed.with(
        "managerSignedAt" to json("""{"seconds":1796202000,"nanoseconds":0}"""), "managerSignedByName" to JsonPrimitive("Pat"),
        "weeklyReportOverride" to override(""","bookingFingerprint":"f1""""),
    )
    private val old = signedOff.with("weeklyReportOverride" to override(""))
    private val exported = signedOff.with("exportedAt" to json("""{"seconds":1796288400,"nanoseconds":0}"""))
    private val revision = json("""{"userId":"u1","revision":1,"revisionOf":"timesheet_u1_1794787200","revisionDraft":true,"revisionCreatedBy":"m1","priceWorkEntries":[],"expenseEntries":[]}""")

    @Test fun aSignedOffSheetIsOpenedAgainAndAnExportedOneNeedsARevision() = runTest {
        suspend fun action(sheet: JsonObject, reopened: Boolean = false, selfSigned: Boolean = false, revisionAllowed: Boolean = false) =
            engine.timesheetMakeChangesAction(sheet, selfSigned, reopened, revisionAllowed)!!.value
        assertEquals(TimesheetMakeChanges.REOPEN_REVIEW, action(signedOff))
        assertNull("already in review again", action(signedOff, reopened = true))
        assertNull("nobody counter-signs it", action(signedOff, selfSigned = true))
        assertNull("not signed off yet", action(signed))
        assertNull(action(exported))
        assertEquals(TimesheetMakeChanges.CREATE_REVISION, action(exported, revisionAllowed = true))
        assertNull("its signed copy names no bookings", action(old))
        val help = engine.timesheetMakeChangesHelp(null, old, selfSigned = false, reopened = false, revisionAllowed = false)!!.value
        assertEquals(engine.textConstant("TIMESHEET_MAKE_CHANGES_OLD_SHEET_HELP"), help)
        assertNull(engine.timesheetMakeChangesHelp(null, signed, selfSigned = false, reopened = false, revisionAllowed = false)!!.value)
    }

    @Test fun theOneCorrectionEntryNamesWhatItDoes() = runTest {
        val open = engine.timesheetCorrectionOption(signedOff, selfSigned = false, reopened = false, revisionAllowed = false, nextRevisionLabel = null, personName = "Sam")!!
        assertEquals(listOf(TimesheetCorrection.MAKE_CHANGES, "Correct this timesheet", true), listOf(open.action, open.label, open.hasButton))
        assertTrue(!open.help.isNullOrBlank())
        val next = engine.timesheetCorrectionOption(exported, selfSigned = false, reopened = false, revisionAllowed = true, nextRevisionLabel = "REV 1", personName = "Sam")!!
        assertEquals(TimesheetCorrection.CREATE_REVISION, next.action)
        assertEquals("This creates REV 1 as a draft: change its bookings, then send it to Sam to sign. Nothing is sent until you do.", next.help)
        val none = engine.timesheetCorrectionOption(signed, selfSigned = false, reopened = false, revisionAllowed = false, nextRevisionLabel = null, personName = "Sam")!!
        assertEquals(TimesheetCorrection(null, "Correct this timesheet", null, hasButton = false), none)
        for (words in listOf("TIMESHEET_MAKE_CHANGES_ACTIVE_NOTE", "TIMESHEET_MAKE_CHANGES_CANCEL_LABEL", "TIMESHEET_REVISION_REVIEWER_EDIT_NOTE", "TIMESHEET_REVIEW_EDIT_BOOKING_NOTE")) {
            assertNotNull(words, engine.textConstant(words))
        }
    }

    @Test fun aRevisionsBookingsAreOpenUntilItsPersonSigns() = runTest {
        assertEquals(true, engine.timesheetRevisionReviewerMayEditBookings(revision))
        assertEquals(false, engine.timesheetRevisionReviewerMayEditBookings(signed.with("revision" to JsonPrimitive(1), "revisionOf" to JsonPrimitive("x"))))
        assertEquals(false, engine.timesheetRevisionReviewerMayEditBookings(signedOff))
        val draft = engine.timesheetRevisionDraft(revision, exported, "Sam", "REV 1", liveDiffers = true)!!.value!!
        assertEquals(RevisionDraft(0, canSend = true, "Save changes and send timesheet to Sam", "Sends REV 1 to Sam to review and sign. You sign it off after.", "Cancel revision"), draft)
        assertNull("sent: no longer a draft", engine.timesheetRevisionDraft(revision.with("revisionDraft" to JsonPrimitive(false)), exported, "Sam", "REV 1", liveDiffers = true)!!.value)
        assertNull(engine.timesheetRevisionDraft(signedOff, null, "Sam", "", liveDiffers = false)!!.value)
    }

    /** RULEBOOK §8 1.167.0: it pays nothing until the reviewer looks at it again. */
    @Test fun aDeclinedEntryItsOwnerChangedWaits() = runTest {
        fun entry(decision: String?, revised: Int?) = JsonObject(mapOf(
            "id" to JsonPrimitive("e"), "amount" to JsonPrimitive(12.5), "managerDecision" to (decision?.let(::JsonPrimitive) ?: JsonNull), "managerRevisedAmount" to (revised?.let(::JsonPrimitive) ?: JsonNull),
        ))
        val rows = listOf(entry("pending", 0), entry("pending", null), entry("pending", 5), entry("declined", 0), entry("approved", 0), entry(null, 0))
        assertEquals(listOf(true, false, false, false, false, false), engine.timesheetEntriesDeclinedWaiting(rows))
        assertEquals("Declined, changed since, waiting for review", engine.textConstant("TIMESHEET_ENTRY_DECLINED_WAITING_LABEL"))
    }

    // MARK: - ⚙ on a labour line

    private val b1 = ReviewedBooking("bookings", "B1")
    private val booking = json(
        """{"operativeId":"u1","projectId":"p1","date":{"seconds":1795392000,"nanoseconds":5000000},"timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"19:00","otMultiplierOverride":2,"status":"Confirmed"}""",
    )

    private suspend fun edit(start: String = "07:00", end: String = "19:00", breakRemoved: Boolean = false, rate: ReviewedOvertimeRate? = null, of: ReviewedBooking = b1) =
        engine.timesheetReviewBookingEditWrites(of, booking, start, end, breakRemoved, rate, "07:00" to "19:00", zone)

    @Test fun theHoursAreWrittenOnlyWhereTheyChanged() = runTest {
        assertEquals(ReviewBookingEdit.Write(JsonObject(emptyMap()), emptyList()), edit())
        assertEquals(
            ReviewBookingEdit.Write(json("""{"timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"18:00","isBreakRemoved":true}"""), emptyList()),
            edit(end = "18:00", breakRemoved = true),
        )
        assertEquals("a night shift", ReviewBookingEdit.Write(json("""{"timeSlot":"CUSTOM_HOURS","workStartTime":"20:00","workEndTime":"06:00"}"""), emptyList()), edit("20:00", "06:00"))
        assertEquals(ReviewBookingEdit.Refused("Enter a start and a finish time that are different."), edit(end = "07:00"))
        assertTrue("never a subcontractor booking", edit(end = "18:00", of = b1.copy(collection = "subcontractorBookings")) is ReviewBookingEdit.Refused)
    }

    @Test fun theOrganisationsOwnRateIsStoredAsNoRate() = runTest {
        assertEquals(ReviewBookingEdit.Write(json("""{"otMultiplierOverride":3}"""), emptyList()), edit(rate = ReviewedOvertimeRate(3.0, 2.0, 1.5)))
        assertEquals(ReviewBookingEdit.Write(JsonObject(emptyMap()), listOf("otMultiplierOverride")), edit(rate = ReviewedOvertimeRate(1.5, 2.0, 1.5)))
        assertEquals("not touched", ReviewBookingEdit.Write(JsonObject(emptyMap()), emptyList()), edit(rate = ReviewedOvertimeRate(2.0, 2.0, 1.5)))
    }

    @Test fun theWorkingHoursOfThatDayAreTheOnesInEffectThen() = runTest {
        val organization = json("""{"countryCode":"GB","payrollTimePolicy":{"standardDayStart":"07:00","standardDayEnd":"16:00","unpaidBreakMinutes":30,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"weekendMultiplier":2}}""")
        val state = engine.parsePayrollTimePolicyState(organization, zone)!!
        assertEquals(listOf("07:00", "16:00"), engine.payrollTimePolicyForDay(state, "2026-11-23")!!.run { listOf(text("standardDayStart"), text("standardDayEnd")) })
    }

    // MARK: - Cancel changes

    /** [signedOff] once [changes] to B1 is recorded on it: the booking's new hours, or (null) its removal. */
    private suspend fun recorded(changes: JsonObject?): Pair<String, JsonObject> {
        val record = engine.reviewerBookingEditRecord(signedOff, b1, booking, changes, emptyList(), "m1", zone)!!.value!!
        val value = record.value.with("editedAt" to json("""{"seconds":1796300000,"nanoseconds":0}"""))
        return record.key to signedOff.with(REVIEWER_BOOKING_EDITS to JsonObject(mapOf(record.key to value)))
    }

    @Test fun aChangedBookingGetsItsHoursBackUnlessItChangedAgain() = runTest {
        val shorter = json("""{"workEndTime":"18:00"}""")
        val (key, sheet) = recorded(shorter)
        assertEquals(true, engine.timesheetReviewerCancelChangesOffered(sheet))
        assertEquals(listOf(Triple(key, "bookings", false)), engine.timesheetReviewerSessionRecords(sheet)!!.map { Triple(it.key, it.collection, it.deleted) })
        val live = JsonObject(booking + shorter)
        val restore = engine.timesheetReviewerUndoPlan(sheet, listOf(ReviewerUndoBooking(b1, live, tombstoned = false)), zone)!!
        assertEquals("19:00", (restore.actions.single() as ReviewerUndoAction.Restore).set.text("workEndTime"))
        assertEquals(0, restore.refusedCount)
        val again = engine.timesheetReviewerUndoPlan(sheet, listOf(ReviewerUndoBooking(b1, live.with("workEndTime" to JsonPrimitive("20:00")), tombstoned = false)), zone)!!
        assertTrue((again.actions.single() as ReviewerUndoAction.Refuse).message.isNotBlank())
        assertEquals(1, again.refusedCount)
    }

    @Test fun aRemovedBookingIsMadeAgainAndTheSheetStillReadsAsSignedOff() = runTest {
        val (key, sheet) = recorded(null)
        assertEquals(true, engine.timesheetReviewerSessionRecords(sheet)!!.single().deleted)
        val plan = engine.timesheetReviewerUndoPlan(sheet, listOf(ReviewerUndoBooking(b1, null, tombstoned = true)), zone)!!
        val again = plan.actions.single() as ReviewerUndoAction.Recreate
        assertEquals(b1, again.booking)
        assertEquals("its day exactly as it was", booking["date"], again.data["date"])
        val created = again.data.with("id" to JsonPrimitive("B2"))
        val old = sheet.getValue(REVIEWER_BOOKING_EDITS).jsonObject.getValue(key).jsonObject
        val (before, after) = engine.timesheetReviewerRestoredRecords(sheet, key, old, "bookings", "B2", created, "m1", zone)!!.value!!
        assertEquals(listOf(key, "B2"), listOf(before.key, before.value.text("restoredAs")))
        assertEquals("B1", after.value.text("restoredFrom"))
        val restored = sheet.with(REVIEWER_BOOKING_EDITS to JsonObject(mapOf(before.key to before.value, after.key to after.value)))
        assertEquals("nothing is left to cancel", false, engine.timesheetReviewerCancelChangesOffered(restored))
    }

    /** RULEBOOK §8 1.173.0 (P785): the decision the entry itself keeps goes back with its review, by its place in the stored list. */
    @Test fun anEntrysOwnDecisionGoesBackToo() = runTest {
        fun decision(word: String, amount: String) = """{"decision":"$word","revisedAmount":$amount,"reviewedAmount":12.5,"reviewedByUserId":"m1","reviewedAtMs":1796202000000}"""
        fun entry(id: String, word: String) = """{"id":"$id","title":"Parking","amount":12.5,"managerDecision":"$word","managerRevisedAmount":null}"""
        // E1 was declined in Make changes: [record] is what the save kept of before.
        suspend fun plan(record: String, others: String = """"E0":${decision("approved", "null")},"""): ReviewerUndoPlan {
            val sheet = JsonObject(signedOff + json(
                """{"expenseEntries":[${entry("E0", "approved")},${entry("E1", "declined")}],"extraEntryReviews":{$others"E1":${decision("declined", "null")}},
                    "$REVIEWER_BOOKING_EDITS":{"review__extra__e1":{"kind":"extraReview","entryId":"E1","editedBy":"m1","forSignedAtMs":1796115600000,"forManagerSignedAtMs":1796202000000,$record}}}""",
            ))
            return engine.timesheetReviewerUndoPlan(sheet, emptyList(), zone)!!
        }
        fun back(word: String, amount: String) = listOf(ReviewerUndoEntry("expenseEntries", 1, json("""{"managerDecision":"$word","managerRevisedAmount":$amount}""")))

        val now = plan(""""before":${decision("approved", "null")},"beforeEntry":{"managerDecision":"approved","managerRevisedAmount":null}""")
        assertEquals(back("approved", "null"), now.entries)
        assertEquals(listOf(setOf("extraEntryReviews.E1"), emptySet<String>()), listOf(now.reviewSet.keys, now.reviewRemove.toSet()))
        assertEquals(listOf("review__extra__e1"), now.removeRecordKeys)
        assertEquals("kept before 1.173.0: as the review it replaced", back("edited", "9"), plan(""""before":${decision("edited", "9")}""").entries)
        assertEquals("neither is known: it stays", emptyList<ReviewerUndoEntry>(), plan(""""before":null""").entries)
        val none = plan(""""before":null,"beforeReviews":false,"beforeEntry":{"managerDecision":"edited","managerRevisedAmount":20}""", others = "")
        assertEquals("the sheet had no reviews: it has none again", listOf("extraEntryReviews"), none.reviewRemove)
        assertEquals(back("edited", "20"), none.entries)
    }

    @Test fun nothingChangedOffersNothingToCancel() = runTest {
        assertEquals(false, engine.timesheetReviewerCancelChangesOffered(signedOff))
        assertEquals(emptyList<ReviewerSessionRecord>(), engine.timesheetReviewerSessionRecords(signedOff))
        assertEquals(listOf("Cancel the change you made?", "Cancel the 2 changes you made?"), listOf(1, 2).map { engine.timesheetReviewerCancelChangesConfirmMessage(it)!!.substringBefore('?') + "?" })
        for (words in listOf("TIMESHEET_REVIEWER_CANCEL_CHANGES_LABEL", "TIMESHEET_REVIEWER_CANCEL_CHANGES_DONE_MESSAGE", "TIMESHEET_REVIEWER_UNDO_NOT_ALLOWED_MESSAGE", "TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE")) {
            assertNotNull(words, engine.textConstant(words))
        }
    }
}
