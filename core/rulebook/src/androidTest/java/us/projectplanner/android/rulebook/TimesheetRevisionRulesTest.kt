package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A reviewer's revision of an exported timesheet (TimesheetRevisionRules.kt), answered by the real packed rulebook (RULEBOOK §8 1.55.0, 1.90.0, 1.98.0). */
@RunWith(AndroidJUnit4::class)
class TimesheetRevisionRulesTest {
    private val engine get() = TestEngine.engine
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val id = "timesheet_u1_1794787200"
    private val monday = """{"seconds":1794787200,"nanoseconds":123456789}"""
    private val exported = json(
        """{"userId":"u1","weekStart":$monday,"weekEnd":$monday,"weekStartKey":"2026-11-16","weekEndKey":"2026-11-30","managerNote":"note",
            "priceWorkEntries":[],"expenseEntries":[{"id":"EXP-1","title":"Parking","date":$monday,"amount":12.5,"managerDecision":"approved"}],
            "payrollLineReviews":{"op-b1-normal":{"decision":"approved","revisedAmount":null},"op-b2-normal":{"decision":"approved","revisedAmount":null}},
            "operativeSignedAt":$monday,"operativeSignedByName":"Sam","managerSignedAt":$monday,"managerSignedByName":"Pat","exportedAt":$monday,
            "weeklyReportOverride":{"lines":[{"id":"op-b1-normal","amount":255,"paidHours":8,"bookingFingerprint":"f1"},{"id":"op-b2-normal","amount":255,"paidHours":8,"bookingFingerprint":"f2"}],
            "priceWork":[],"expenses":[]}}""",
    )
    private val reviewer = json("""{"writerUserId":"m1","subjectUserId":"u1","writerIsAdmin":false,"writerFormerIds":[],"writerAliasIds":["m1"],"subjectLineManagerIds":["m1"],"roster":[{"id":"m1"},{"id":"u1"}]}""")
    private val live = Json.parseToJsonElement("""[{"id":"op-b1-normal","bookingFingerprint":"f1","amount":255,"paidHours":8,"title":"x"},{"id":"op-b2-normal","bookingFingerprint":"changed","amount":200,"paidHours":6}]""") as JsonArray

    private suspend fun chain(vararg versions: Pair<String, JsonObject>) = engine.timesheetVersionsForPeriod(versions.toList())!!.single()

    @Test fun theNextRevisionIsOffTheLatestExportedVersionOnly() = runTest {
        assertEquals(RevisionCheck(true, 1), engine.canCreateTimesheetRevision(reviewer, chain(id to exported)))
        val nobody = JsonObject(reviewer + mapOf("subjectLineManagerIds" to JsonArray(emptyList()), "writerIsAdmin" to JsonPrimitive(false)))
        assertEquals("not their line manager", RevisionCheck(false, null), engine.canCreateTimesheetRevision(nobody, chain(id to exported)))
        val open = json("""{"userId":"u1","revision":1,"revisionDraft":true}""")
        assertEquals("one is open", RevisionCheck(false, null), engine.canCreateTimesheetRevision(reviewer, chain(id to exported, "${id}_rev1" to open)))
        assertEquals(RevisionCheck(true, 2), engine.canCreateTimesheetRevision(reviewer, chain(id to exported, "${id}_rev1" to JsonObject(open - "revisionDraft" + ("exportedAt" to json(monday))))))
        assertEquals("REV 1", engine.timesheetRevisionLabel(1))
        assertEquals(id, engine.timesheetRevisionDocId(id, 0))
        assertTrue("no hundredth", engine.timesheetRevisionDocId(id, 100).isNullOrEmpty())
    }

    @Test fun aRevisionCopiesTheSheetAsStoredAndDropsTheDecisionsOnChangedBookings() = runTest {
        val made = engine.timesheetRevisionCreateFields(id, exported, "m1", live)!!.value!!
        assertEquals("${id}_rev1", made.documentId)
        assertEquals(listOf("revisionCreatedAt", "updatedAt"), made.serverTimeFields)
        for (copied in listOf("userId", "weekStart", "weekEnd", "weekStartKey", "weekEndKey", "priceWorkEntries", "expenseEntries")) assertEquals(copied, exported[copied], made.fields[copied])
        assertEquals("only the booking that has not changed", setOf("op-b1-normal"), (made.fields["payrollLineReviews"] as JsonObject).keys)
        assertEquals(
            json("""{"revisionOf":"$id","revision":1,"previousVersionId":"$id","revisionCreatedBy":"m1","revisionDraft":true}"""),
            JsonObject(made.fields.filterKeys { it.startsWith("revision") || it == "previousVersionId" }),
        )
        assertTrue("no signature, no export, no note", listOf("operativeSignedAt", "managerSignedAt", "exportedAt", "weeklyReportOverride", "managerNote").none { it in made.fields })
        assertNull("nothing is revised before it is exported", engine.timesheetRevisionCreateFields(id, JsonObject(exported - "exportedAt"), "m1", live)!!.value)
    }

    @Test fun aDraftIsSentOnceAndCancelledOnlyWhenEverythingWentBack() = runTest {
        val draft = JsonObject(engine.timesheetRevisionCreateFields(id, exported, "m1", live)!!.value!!.fields)
        assertEquals(true, engine.timesheetRevisionIsDraft(draft))
        assertEquals(JsonObject(emptyMap()) to listOf("revisionDraft"), engine.timesheetRevisionDraftSendWriteFields(draft)!!.value)
        val sent = JsonObject(draft - "revisionDraft")
        assertEquals(false, engine.timesheetRevisionIsDraft(sent))
        assertNull(engine.timesheetRevisionDraftSendWriteFields(sent)!!.value)
        assertEquals("Cancel REV 1? The revision is deleted and nothing is sent.", engine.timesheetRevisionCancelConfirmMessage("REV 1", 0, 0))
        assertTrue(engine.timesheetRevisionCancelConfirmMessage("REV 1", 2, 1)!!.contains("The booking changes you made are undone first."))
        assertEquals(RevisionCancel(true, "Revision cancelled."), engine.timesheetRevisionCancelOutcome(0))
        assertFalse(engine.timesheetRevisionCancelOutcome(1)!!.deleteDraft)
        assertEquals("Sent. They have been told the revision is ready to sign.", engine.textConstant("TIMESHEET_REVISION_DRAFT_SENT_MESSAGE"))
    }

    @Test fun onlyThePersonIsToldAndOncePerRevision() = runTest {
        val (sam, pat) = json("""{"id":"u1"}""") to json("""{"id":"m1"}""")
        assertEquals(listOf("u1"), engine.timesheetRevisionToSignRecipients(sam, pat, listOf(sam, pat)))
        assertEquals("never whoever sent it", emptyList<String>(), engine.timesheetRevisionToSignRecipients(pat, pat, listOf(sam, pat)))
        assertEquals("timesheetRevision|${id}_rev1", engine.timesheetRevisionNoticeKey("${id}_rev1")!!.value)
        assertNull("the original is no revision", engine.timesheetRevisionNoticeKey(id)!!.value)
        assertEquals(
            listOf("timesheet_revision_to_sign", "Timesheet revision", "Your timesheet has a revision to sign"),
            listOf(TIMESHEET_REVISION_NOTICE_TYPE, TIMESHEET_REVISION_NOTICE_TITLE, TIMESHEET_REVISION_NOTICE_MESSAGE).map { engine.textConstant(it) },
        )
    }
}
