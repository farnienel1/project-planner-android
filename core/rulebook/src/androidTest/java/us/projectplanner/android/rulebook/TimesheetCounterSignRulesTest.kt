package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A line manager reviewing and signing off a timesheet (TimesheetCounterSignRules.kt), answered by the real packed rulebook.
 * Where CrossPlatformContract.json's `ruleCalls` has the function, every entry goes through its wrapper and reads back as the
 * contract's answer. It has none for the rest: those have cases of their own, taken from RULEBOOK §8 and §13 and web's own
 * tests of the rule.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetCounterSignRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val signedAt = 1797415200000L // 16 Dec 2026, 10:00 UTC

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun list(text: String): JsonArray = Json.parseToJsonElement(text).jsonArray

    private fun contract(function: String, atLeast: Int): List<JsonObject> {
        val entries = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }
        assertTrue("$function entries: ${entries.size}", entries.size >= atLeast)
        return entries
    }

    private val JsonObject.title get() = getValue("name").jsonPrimitive.content

    @Test fun everyContractLineManagersSignatureReadsThroughTheWrapper() = runTest {
        val entries = contract("timesheetSignOffWriteFields", 2).filter { it.getValue("input").jsonObject["role"] == JsonPrimitive("manager") }
        assertTrue(entries.isNotEmpty())
        for (e in entries) {
            val i = e.getValue("input").jsonObject
            val got = engine.timesheetManagerSignOffFields(
                i.getValue("signedAtMs").jsonPrimitive.longOrNull!!, i.getValue("signedByName").jsonPrimitive.content, i.getValue("signedByUserId").jsonPrimitive.content,
                (i["signatureImageBase64"] as? JsonPrimitive)?.content.orEmpty(),
            )
            assertNotNull(e.title, got)
            assertEquals(e.title, CanonicalJson.write(e.getValue("expected").jsonObject["set"]), CanonicalJson.write(got))
        }
    }

    @Test fun everyContractLineManagerSignedReadsThroughTheWrapper() = runTest {
        for (e in contract("timesheetLineManagerSigned", 3)) {
            val sheet = e.getValue("args").jsonArray[0] as? JsonObject ?: continue
            assertEquals(e.title, e.getValue("expected").jsonPrimitive.booleanOrNull, engine.timesheetLineManagerSigned(sheet))
        }
    }

    @Test fun everyContractLineAmountReadsThroughTheWrapper() = runTest {
        for (e in contract("timesheetLineAmountShown", 5)) {
            val i = e.getValue("input").jsonObject
            val amount = i["amount"]?.jsonPrimitive?.doubleOrNull ?: continue
            val paid = i["paidAmount"]?.jsonPrimitive?.doubleOrNull ?: continue
            val got = engine.timesheetLineAmountsShown(
                listOf(TimesheetLineAmount(amount, paid, (i["decision"] as? JsonPrimitive)?.takeIf { it.isString }?.content)),
                decisionsApply = i["decisionsApply"]?.jsonPrimitive?.booleanOrNull == true,
            )
            val want = e.getValue("expected").jsonObject
            assertEquals(e.title, listOf(TimesheetAmountShown(want.getValue("amount").jsonPrimitive.doubleOrNull!!, (want["was"] as? JsonPrimitive)?.doubleOrNull)), got)
        }
        assertEquals(emptyList<TimesheetAmountShown>(), engine.timesheetLineAmountsShown(emptyList(), true))
    }

    /** RULEBOOK §8: ✓ ✕ ⚙ on a line with a booking; ✓ only without one; nothing on a PAYE day, leave or an exported sheet. */
    @Test fun aLabourLinesActionsFollowItsBookingAndTheSheet() = runTest {
        val sheet = json("""{"operativeSignedAt":"2026-12-16T10:00:00.000Z"}""")
        val lines = list(
            """[{"id":"a","bookingId":"b1","bookingCollection":"bookings"},{"id":"b"},{"id":"c","bookingId":"b1","isPayeDay":true},{"id":"d","bookingId":"b1","isLeave":true}]""",
        ).map { it.jsonObject }
        val none = TimesheetLabourLineActions(approve = false, removeBooking = false, editBooking = false)
        assertEquals(
            listOf(TimesheetLabourLineActions(approve = true, removeBooking = true, editBooking = true), TimesheetLabourLineActions(approve = true, removeBooking = false, editBooking = false), none, none),
            engine.timesheetLabourLineReviewActions(sheet, lines),
        )
        val exported = JsonObject(sheet + ("exportedAt" to JsonPrimitive("2026-12-18T10:00:00.000Z")))
        assertEquals(List(4) { none }, engine.timesheetLabourLineReviewActions(exported, lines))
        assertEquals(emptyList<TimesheetLabourLineActions>(), engine.timesheetLabourLineReviewActions(sheet, emptyList()))
    }

    @Test fun hoursReadAsTheAppsWriteThem() = runTest {
        assertEquals(listOf("8", "37.50", "5.25"), listOf(8.0, 37.5, 5.25).map { engine.formatTimesheetHours(it) })
    }

    @Test fun aLateExtraIsReviewableUntilTheSheetIsExportedAndNeverAnIgnoredOne() = runTest {
        for (state in listOf("pending", "approved", "declined")) {
            assertEquals(state, true, engine.timesheetLateExtraReviewable(state, exported = false))
            assertEquals(state, false, engine.timesheetLateExtraReviewable(state, exported = true))
        }
        assertEquals(false, engine.timesheetLateExtraReviewable("ignored", exported = false))
    }

    @Test fun aLateExtraSaysWhereItStands() = runTest {
        suspend fun label(state: String, reason: String? = null) = engine.reviewedLateExtraLabel(state, reason)!!.value
        assertEquals("Added after sign-off — waiting for your line manager", label("pending"))
        assertEquals("Added after sign-off — approved", label("approved"))
        assertEquals("Added after sign-off — declined", label("declined"))
        assertEquals("Changed, waiting for approval", label("pending", "stale-review"))
        assertEquals("Can't be reviewed — same reference as a signed item", label("ignored", "id-taken"))
        assertEquals("Can't be reviewed — delete it and add it again", label("ignored", "id-unusable"))
        assertNull(label("ignored", "something-else"))
    }

    /** A sheet the line manager signed off, £100 of parking in its signed copy (web `counterSignedSheet`). */
    private fun signedOff(extra: String) = json(
        """{"operativeSignedAt":"2026-12-16T10:00:00.000Z","managerSignedAt":"2026-12-17T10:00:00.000Z","approvedAt":"2026-12-17T10:00:00.000Z",
            "expenseEntries":[{"id":"E1","title":"Parking","details":"","jobNumber":"J-1","date":"2026-12-15T10:00:00.000Z","amount":100}],"priceWorkEntries":[],
            "weeklyReportOverride":{"approvedAt":"2026-12-17T10:00:00.000Z","lines":[],"priceWork":[],"expenses":[{"id":"E1","title":"Parking","amount":100}]}$extra}""",
    )
    private val lateExtra = """{"kind":"expense","id":"L1","title":"Late","details":"","jobNumber":"J-7","date":"2026-12-15T10:00:00.000Z","amount":25}"""

    @Test fun aLateExtraWaitsForADecisionAndCountsOnlyWhileItIsApproved() = runTest {
        val sheet = signedOff(""","lateExtras":[$lateExtra]""")
        assertEquals(1, engine.timesheetLateExtrasPending(sheet, "timesheet_u1_1796083200", exportedAtStored = false))
        assertEquals(0, engine.timesheetLateExtrasPending(signedOff(""), "timesheet_u1_1796083200", exportedAtStored = false))
        // Not approved: a row for it in the signed copy does not count. Exported: the copy as it was signed.
        val rows = list("""[{"id":"E1","amount":100},{"id":"L1","amount":25,"lateExtra":true}]""")
        suspend fun counted(exported: Boolean?, of: JsonObject = sheet) = engine.timesheetSnapshotMoneyRowsCurrent(of, rows, "timesheet_u1_1796083200", exported)!!.map { it.jsonObject.getValue("id").jsonPrimitive.content }
        assertEquals(listOf("E1"), counted(exported = false))
        assertEquals(listOf("E1", "L1"), counted(exported = true))
        // Not said, the person's own page: the rule reads the sheet's own `exportedAt`. A late extra deleted since leaves too.
        assertEquals(listOf("E1"), counted(exported = null))
        assertEquals(listOf("E1"), counted(exported = null, of = signedOff("")))
        assertEquals(listOf("E1", "L1"), counted(exported = null, of = signedOff(""","exportedAt":{"seconds":1797300000,"nanoseconds":0}""")))
    }

    /**
     * Known issue #885. The contract has no case of `timesheetSnapshotNeedsRebuild`; these are web's own (`canonical.test.ts` 1.43.0,
     * `timesheet154.test.ts`), with the live lines read by `timesheetSignedLiveLines` from `timesheetPayrollLines`' as the app does.
     */
    @Test fun aSignedCopyWithoutItsLabourIsBuiltAgainOnlyWhenTheBookingsWereThere() = runTest {
        val approved = 1794301200000 // 10 Nov 2026, 09:00 UTC
        val created = 1793692800000 // 3 Nov, 08:00
        val updated = 1793779200000 // 4 Nov, 08:00
        val later = 1794384000000 // 11 Nov, 08:00
        fun line(created: Long?, updated: Long?, paye: Boolean = false, place: Boolean = false) =
            """{"id":"op-b1-normal","amount":255,"isPayeDay":$paye,"scheduleOptionPlace":$place,"bookingCreatedAtMs":$created,"bookingUpdatedAtMs":$updated}"""
        suspend fun asked(sheet: String, vararg lines: String): Boolean? =
            engine.timesheetSnapshotNeedsRebuild(json(sheet), engine.timesheetSignedLiveLines(list(lines.joinToString(",", "[", "]")))!!)
        val empty = """{"weeklyReportOverride":{"lines":[],"approvedAt":{"seconds":${approved / 1000},"nanoseconds":0}},"exportedAt":null,"managerSignedAt":null}"""
        val there = line(created, updated)
        assertEquals("the booking was there when it was signed", true, asked(empty, there))
        assertEquals("when it was signed, from the sheet", true, asked("""{"weeklyReportOverride":{"lines":[]},"exportedAt":null,"managerSignedAt":$approved}""", there))
        assertEquals("a job's booking beside an office day", true, asked(empty, line(created, updated, place = true), there))
        for ((why, answer) in listOf(
            "booked since" to asked(empty, line(later, later)),
            "moved into the pay run since" to asked(empty, line(created, later)),
            "its times are not known" to asked(empty, line(created, null), line(null, updated)),
            "a PAYE day" to asked(empty, line(created, updated, paye = true)),
            "an office day alone" to asked(empty, line(created, updated, place = true)),
            "no labour" to asked(empty),
            "nobody signed" to asked("""{"weeklyReportOverride":{"lines":[]},"exportedAt":null,"managerSignedAt":null}""", there),
            "the copy has its labour" to asked("""{"weeklyReportOverride":{"lines":[{"id":"op-b1-normal"}],"approvedAt":$approved},"exportedAt":null,"managerSignedAt":$approved}""", there),
            "exported" to asked("""{"weeklyReportOverride":{"lines":[],"approvedAt":$approved},"exportedAt":$later,"managerSignedAt":$approved}""", there),
        )) assertEquals(why, false, answer)
    }

    /** RULEBOOK §13: the person, and nobody when they signed it themselves. */
    @Test fun theSignedNoticeGoesToThePerson() = runTest {
        val sam = json("""{"id":"u1","firstName":"Sam","surname":"Self","email":"sam@example.test","role":"operative","operativeMode":true,"isActive":true}""")
        val pat = json("""{"id":"m1","firstName":"Pat","surname":"Lee","email":"pat@example.test","role":"manager","manager":true,"isActive":true}""")
        assertEquals(listOf("u1"), engine.timesheetSignedRecipients(sam, pat, listOf(sam, pat)))
        assertEquals(emptyList<String>(), engine.timesheetSignedRecipients(sam, sam, listOf(sam, pat)))
    }

    @Test fun theSignedNoticeSaysWhatHappened() = runTest {
        val next = "Next: generate your timesheet."
        assertEquals(NoticeWords("Timesheet signed", "Pat Lee signed your timesheet. $next"), engine.timesheetSignedNoticeText("Pat Lee", changedByReviewer = false, payChanged = false))
        assertEquals(
            NoticeWords("Your timesheet was updated and signed off", "Pat Lee changed your timesheet and signed it off. Open it to check the changes. $next"),
            engine.timesheetSignedNoticeText("Pat Lee", changedByReviewer = true, payChanged = false),
        )
        assertEquals(
            NoticeWords("Your timesheet was updated and signed off", "Your pay changed and Pat Lee signed your timesheet off again. Open it to check the figures. $next"),
            engine.timesheetSignedNoticeText("Pat Lee", changedByReviewer = false, payChanged = true),
        )
    }

    /** One notice for each signature: its moment and the revision are in the key. 1 Dec 2026 in London is 1796083200. */
    @Test fun theSignedNoticesIdIsOneForEachSignature() = runTest {
        assertEquals("timesheet_signed_by_manager", engine.textConstant(TIMESHEET_SIGNED_NOTICE_TYPE))
        suspend fun key(day: String, revision: Int, type: String = "timesheet_signed_by_manager") = engine.timesheetSignedNoticeKey(type, "u1", day, zone, revision, signedAt)!!.value
        assertEquals("timesheetSigned|u1|1796083200|sig$signedAt", key("2026-12-01", 0))
        assertEquals("timesheetSigned|u1|1796083200|rev2|sig$signedAt", key("2026-12-01", 2))
        assertNull(key("2026-12", 0))
        assertNull(key("2026-12-01", 0, type = "something_else"))
    }

    @Test fun theReviewersChangeCountsUnderTheSignatureItWasMadeFor() = runTest {
        val edited = json(
            """{"operativeSignedAt":"2026-12-16T10:00:00.000Z","reviewerBookingEdits":{"bookings__b1":{"kind":"edit","bookingId":"b1","collection":"bookings",
                "editedBy":"m1","forSignedAtMs":$signedAt,"fingerprint":"2026-12-02|CUSTOM_HOURS|07:30|19:00|||confirmed","place":"job|p1"}}}""",
        )
        assertEquals(true, engine.timesheetSheetChangedByReviewer(edited))
        assertEquals("signed again since", false, engine.timesheetSheetChangedByReviewer(JsonObject(edited + ("operativeSignedAt" to JsonPrimitive("2026-12-18T10:00:00.000Z")))))
        assertEquals(false, engine.timesheetSheetChangedByReviewer(JsonObject(edited + ("reviewerBookingEdits" to JsonNull))))
    }

    /** The two steps a reviewer's save asks for besides the contract's own cases: only a signature takes the money afresh or rebuilds the copy. */
    @Test fun aSignatureRefreshesTheSignedCopyAndADecisionDoesNot() = runTest {
        val copy = json("""{"lines":[{"id":"op-b1-normal","amount":255}],"priceWork":[],"expenses":[]}""")
        // The person's signature needs their name or drawing (`isTimesheetOperativeSigned`), or the sheet is not signed at all.
        val sheet = JsonObject(signedOff(""","operativeSignedByName":"Sam Lee"""") + ("weeklyReportOverride" to copy))
        suspend fun step(action: String, reopened: Boolean) = engine.timesheetSnapshotStep(sheet, action, bookingsReopened = reopened, selfSigned = false)
        assertEquals(TimesheetSnapshotStep(collectLines = true, rebuildSnapshot = true, refreshSignedMoney = true), step(TimesheetSnapshotActions.COUNTER_SIGN, true))
        assertEquals(TimesheetSnapshotStep(collectLines = false, rebuildSnapshot = false, refreshSignedMoney = true), step(TimesheetSnapshotActions.COUNTER_SIGN, false))
        assertEquals(TimesheetSnapshotStep(collectLines = false, rebuildSnapshot = false, refreshSignedMoney = false), step(TimesheetSnapshotActions.SAVE, true))
    }
}
