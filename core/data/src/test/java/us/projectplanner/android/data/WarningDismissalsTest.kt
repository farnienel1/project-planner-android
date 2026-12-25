package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Warnings' Dismiss ([WarningDismissals]) with a stand-in engine and a fake sink. Every canned answer is what node gave
 * from the packed script for the same input (`warningDismissWrites`, `qualificationDismissWriteFields`,
 * `warningRemovedNotice`, `offlineAvailability`, `companyActivityRecipients`, `notificationDocumentId`). The real
 * rulebook answers each wrapper on the emulator (`WarningCardRulesTest`), and web's rules judge the writes there
 * (`ClashApprovalsRulesEmulatorTest`).
 */
class WarningDismissalsTest {
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    private val ada = "unbooked-2026-12-15-u-ada"
    private val bob = "unbooked-2026-12-15-u-bob"
    private val ask = NoticeDismiss.Ask(
        json("""{"kind":"unbooked","label":"Unbooked labour","keys":["$ada","$bob"],"title":"Unbooked labour","detail":"Unbooked labour on Tue 15 Dec 2026: Ada Booked, Bob Free. 2 people are not booked."}""").jsonObject,
        listOf(ada, bob), "Unbooked labour", "Unbooked labour on Tue 15 Dec 2026: Ada Booked, Bob Free. 2 people are not booked.",
    )
    private val expired = NoticeDismiss.Qualification("op1", "cscs", "2026-12-05")

    private var noticeAsked: JsonArray? = null
    private var dedupeKey: JsonElement = JsonPrimitive("warningRemoved|$ada,$bob")

    private fun resolution(key: String) =
        """{"collection":"warningResolutions","documentId":"$key","set":{"resolutionKey":"$key","status":"dismissed","resolvedByUserId":"u1","updatedBy":"u1","updatedFrom":"android"},"serverTimeFields":["resolvedAt","updatedAt"],"merge":false}"""

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "taskViewerRole" to { a ->
            val role = a[0].jsonObject["role"]!!.jsonPrimitive.content
            json("""{"isSuperAdmin":false,"isAdmin":${role == "admin"},"isManager":${role == "manager"},"isOperativeMode":${role == "operative"}}""")
        },
        "canViewStaffWarnings" to { a -> JsonPrimitive(a[0].jsonObject["isOperativeMode"]!!.jsonPrimitive.content == "false") },
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "warningDismissWrites" to { a ->
            val i = a[0].jsonObject
            assertEquals(JsonPrimitive("u1"), i["dismissedByUserId"])
            assertEquals(JsonPrimitive("android"), i["platform"])
            val keys = i.getValue("keys").jsonArray.map { it.jsonPrimitive.content }
            val stored = i.getValue("resolvedKeys").jsonArray.map { it.jsonPrimitive.content }
            if (keys.isEmpty()) JsonNull else json(keys.filter { it !in stored }.joinToString(",", "[", "]") { resolution(it) })
        },
        "qualificationDismissWriteFields" to { a ->
            val i = a[0].jsonObject
            if (i["qualificationId"] == JsonPrimitive("")) JsonNull else json("""{"collection":"dismissedWarnings","documentId":"qual|op1|cscs|2026-12-05","set":{"kind":"qualification_expired","dismissKey":"qual|op1|cscs|2026-12-05","operativeId":"op1","qualificationId":"cscs","expiryDayKey":"2026-12-05","dismissedByUserId":"u1","updatedBy":"u1","updatedFrom":"android"},"serverTimeFields":["dismissedAt","updatedAt"],"merge":true}""")
        },
        "companyActivityRecipients" to { a ->
            assertEquals(JsonPrimitive("u1"), a[0].jsonObject["id"])
            json("""["admin1","admin2"]""")
        },
        "annualLeaveAdjustmentAuthorName" to { _ -> JsonPrimitive("Mia Manager") },
        "warningRemovedNotice" to { a ->
            noticeAsked = a
            JsonObject(json("""{"type":"warning_removed","title":"Warning dismissed by Mia Manager","message":"Mia Manager dismissed an unbooked labour warning. Dismissed warnings do not reappear.","relatedId":"$ada"}""").jsonObject + ("dedupeKey" to dedupeKey))
        },
        "notificationDocumentId" to { a -> JsonPrimitive("ID(${a[0].jsonPrimitive.content})") },
    )

    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private val sent = mutableListOf<JsonObject>()
    private var roster: List<JsonObject>? = listOf(json("""{"id":"u1"}""").jsonObject, json("""{"id":"admin1"}""").jsonObject)

    private fun TestScope.dismissals(answers: Map<String, (JsonArray) -> JsonElement> = this@WarningDismissalsTest.answers) = WarningDismissals(
        CannedEngine(answers), FirestoreWriter(CannedEngine(answers), sink, PendingWrites()), online,
        rosters = { organizationId -> assertEquals("orgA", organizationId); roster },
        notices = { rows, actor -> assertEquals("u1", actor); sent += rows; NoticeReport(written = rows.size) },
        scope = backgroundScope,
        newId = { "NEW-ID" },
    )

    private fun session(role: String = "manager") = Session(
        "u1", null, "orgA", "Acme", "Europe/London", role, JsonObject(emptyMap()), JsonObject(mapOf("role" to JsonPrimitive(role))),
    )

    private val org = "organizations/orgA"
    private fun dismissed(key: String) = SinkOp.SetDoc(
        "$org/warningResolutions/$key",
        mapOf("resolutionKey" to key, "status" to "dismissed", "resolvedByUserId" to "u1", "updatedBy" to "u1", "updatedFrom" to "android", "resolvedAt" to "SERVER_TIME", "updatedAt" to "SERVER_TIME"),
        false,
    )

    @Test fun aDaysCardDismissesEveryPersonInOneBatchThenTellsTheAdmins() = runTest {
        assertEquals(ClashApprovalResult.Saved, dismissals().dismiss(session(), ask, emptyList()))
        assertEquals(listOf(dismissed(ada), dismissed(bob)), sink.batches.single())
        runCurrent()
        assertEquals(listOf("admin1", "admin2"), sent.map { it.getValue("userId").jsonPrimitive.content })
        assertEquals(json("""{"id":"ID(warningRemoved|$ada,$bob|admin1)","organizationId":"orgA","type":"warning_removed","title":"Warning dismissed by Mia Manager","message":"Mia Manager dismissed an unbooked labour warning. Dismissed warnings do not reappear.","relatedId":"$ada","userId":"admin1"}"""), sent.first())
        // The rule words the notice from its own request, untouched.
        assertTrue("asked $noticeAsked", noticeAsked.toString().contains(ask.request.toString()))
        assertTrue(noticeAsked.toString().contains("Mia Manager"))
    }

    /** An approval (or an earlier dismissal) is never written over: the stored keys go to the rule. */
    @Test fun aKeyAlreadyStoredIsNotWrittenAgain() = runTest {
        assertEquals(ClashApprovalResult.Saved, dismissals().dismiss(session(), ask, listOf(ada)))
        assertEquals(listOf(dismissed(bob)), sink.batches.single())
    }

    @Test fun everyKeyAlreadyStoredWritesNothingAndTellsNobody() = runTest {
        assertEquals(ClashApprovalResult.Saved, dismissals().dismiss(session(), ask, listOf(ada, bob)))
        runCurrent()
        assertTrue(sink.batches.isEmpty() && sent.isEmpty())
    }

    @Test fun anExpiredQualificationIsMergedAndTellsNobody() = runTest {
        assertEquals(ClashApprovalResult.Saved, dismissals().dismissQualification(session("admin"), expired))
        assertEquals(listOf(SinkOp.SetDoc(
            "$org/dismissedWarnings/qual|op1|cscs|2026-12-05",
            mapOf("kind" to "qualification_expired", "dismissKey" to "qual|op1|cscs|2026-12-05", "operativeId" to "op1", "qualificationId" to "cscs", "expiryDayKey" to "2026-12-05",
                "dismissedByUserId" to "u1", "updatedBy" to "u1", "updatedFrom" to "android", "dismissedAt" to "SERVER_TIME", "updatedAt" to "SERVER_TIME"),
            true,
        )), sink.batches.single())
        runCurrent()
        assertTrue(sent.isEmpty())
    }

    @Test fun anOperativeOfflineOrARuleWithNoAnswerWritesNothing() = runTest {
        assertEquals(ClashApprovalResult.NotAllowed, dismissals().dismiss(session("operative"), ask, emptyList()))
        assertEquals(ClashApprovalResult.NotAllowed, dismissals().dismissQualification(session("operative"), expired))
        for (rule in listOf("canViewStaffWarnings", "offlineAvailability", "warningDismissWrites")) {
            assertEquals(rule, ClashApprovalResult.RulesUnavailable, dismissals(answers - rule).dismiss(session(), ask, emptyList()))
        }
        assertEquals(ClashApprovalResult.RulesUnavailable, dismissals(answers - "qualificationDismissWriteFields").dismissQualification(session(), expired))
        online.value = false
        assertEquals(ClashApprovalResult.OnlineOnly, dismissals().dismiss(session(), ask, emptyList()))
        assertEquals(ClashApprovalResult.OnlineOnly, dismissals().dismissQualification(session(), expired))
        runCurrent()
        assertTrue(sink.batches.isEmpty() && sent.isEmpty())
    }

    /** The rule's own null: this cannot be dismissed. */
    @Test fun whatTheRuleSaysCannotBeDismissedFails() = runTest {
        assertTrue(dismissals().dismiss(session(), ask.copy(keys = emptyList()), emptyList()) is ClashApprovalResult.Failed)
        assertEquals(
            ClashApprovalResult.Failed("This qualification warning cannot be dismissed.", null),
            dismissals().dismissQualification(session(), expired.copy(qualificationId = "")),
        )
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun aRefusedDismissalTellsNobody() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val result = dismissals().dismiss(session(), ask, emptyList())
        assertEquals("permission-denied", (result as ClashApprovalResult.Failed).code)
        runCurrent()
        assertTrue(sent.isEmpty())
    }

    /** Held by Firestore: nobody is told until the server has it (iOS `WarningDismissNoticeGate`). */
    @Test fun aHeldDismissalTellsTheAdminsOnlyWhenItLands() = runTest {
        sink.answerAtOnce = null
        assertEquals(ClashApprovalResult.PendingSync, dismissals().dismiss(session(), ask, emptyList()))
        runCurrent()
        assertTrue(sent.isEmpty())
        sink.finish!!(null)
        runCurrent()
        assertEquals(2, sent.size)
    }

    @Test fun aHeldDismissalRefusedLaterTellsNobody() = runTest {
        sink.answerAtOnce = null
        assertEquals(ClashApprovalResult.PendingSync, dismissals().dismiss(session(), ask, emptyList()))
        sink.finish!!(Refusal("permission-denied"))
        runCurrent()
        assertTrue(sent.isEmpty())
    }

    /** The page closing as the server answers never loses the notice: the dismissal runs in the app's own scope. */
    @Test fun closingThePageStopsNeitherTheDismissalNorItsNotice() = runTest {
        sink.answerAtOnce = null
        val page = backgroundScope.async { dismissals().dismiss(session(), ask, emptyList()) }
        runCurrent()
        page.cancel()
        sink.finish!!(null)
        runCurrent()
        assertEquals(1, sink.batches.size)
        assertEquals(2, sent.size)
    }

    /** §13: a null `dedupeKey` is a new id of the app's own, never one made from the word "null". */
    @Test fun aNoticeWithNoDedupeKeyHasANewId() = runTest {
        dedupeKey = JsonNull
        dismissals().dismiss(session(), ask, emptyList())
        runCurrent()
        assertEquals(listOf("NEW-ID", "NEW-ID"), sent.map { it.getValue("id").jsonPrimitive.content })
    }

    @Test fun withoutTheRosterOrARuleTheDismissalIsStillSaved() = runTest {
        roster = null
        assertEquals(ClashApprovalResult.Saved, dismissals().dismiss(session(), ask, emptyList()))
        roster = emptyList()
        assertEquals(ClashApprovalResult.Saved, dismissals(answers - "warningRemovedNotice").dismiss(session(), ask, emptyList()))
        runCurrent()
        assertTrue(sent.isEmpty())
    }
}
