package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Book labour's list and clock page wrappers (BookLabourListRules.kt, RULEBOOK 1.146.0 §5, P214–P216) against the real
 * packed rulebook, with the contract's own samples (`ruleCalls` "bookLabourCandidates", "warningScopeListsUnbookedLabour",
 * "personRoleChips", "bookLabourOperativeDraft"). The contract has no `bookLabourUserForRow` sample; its cases follow web
 * `lib/canonical/bookLabour.ts`.
 */
@RunWith(AndroidJUnit4::class)
class BookLabourListRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }

    private fun name(sample: JsonObject) = sample.getValue("name").jsonPrimitive.content

    private fun firstArg(sample: JsonObject): JsonElement = sample.getValue("args").jsonArray.first()

    @Test fun everyCandidatesSampleReadsAsTheContract() = runTest {
        val all = samples("bookLabourCandidates")
        assertTrue("the contract has samples", all.size >= 3)
        all.forEach { sample ->
            val expected = sample.getValue("expected").jsonArray.map { readBookLabourRow(it)!! }
            assertEquals(name(sample), expected, engine.bookLabourCandidates(sample.getValue("input").jsonObject))
        }
    }

    @Test fun theHalfDayRowCarriesItsGapLineAndTheBookingId() = runTest {
        val sample = samples("bookLabourCandidates").first { name(it).startsWith("nothing booked") }
        val rows = engine.bookLabourCandidates(sample.getValue("input").jsonObject)!!
        // A pending invite (passwordSet false) is never listed; a half-day row named by a former id is the live account.
        assertEquals(listOf("U-1", "u-2"), rows.map { it.userId })
        val ann = rows.first()
        assertEquals("AM annual leave · book the PM 11:45–16:00", ann.leaveCover?.line)
        assertEquals("11:45", ann.leaveCover?.start)
        assertEquals("16:00", ann.leaveCover?.end)
        assertEquals(listOf("Operative"), ann.roleChips)
        assertEquals("Plumber", ann.tradeDisplay)
        // No Operatives row: booked under the account itself.
        assertNull(ann.operativeRowId)
        assertEquals("U-1", ann.bookingOperativeId)
        val bo = rows[1]
        assertEquals("OP-2", bo.operativeRowId)
        assertEquals("OP-2", bo.bookingOperativeId)
        assertEquals("operative", bo.bookedAs)
        assertNull(bo.leaveCover)
    }

    @Test fun everyScopeSampleAnswersAsTheContract() = runTest {
        val all = samples("warningScopeListsUnbookedLabour")
        assertTrue("the contract has samples", all.size >= 3)
        all.forEach { sample ->
            val scope = firstArg(sample) as? JsonObject
            assertEquals(name(sample), sample.getValue("expected").jsonPrimitive.content.toBooleanStrict(), engine.warningScopeListsUnbookedLabour(scope))
        }
        assertEquals(true, engine.warningScopeListsUnbookedLabour(JsonObject(mapOf("kind" to JsonPrimitive("all")))))
    }

    @Test fun everyRoleChipsSampleAnswersAsTheContract() = runTest {
        val all = samples("personRoleChips")
        assertTrue("the contract has samples", all.size >= 4)
        all.forEach { sample ->
            val expected = sample.getValue("expected").jsonArray.map { it.jsonPrimitive.content }
            assertEquals(name(sample), expected, engine.personRoleChips(firstArg(sample) as? JsonObject))
        }
        // Operative mode wins over the manager flag: "Operative" alone.
        val both = JsonObject(mapOf("id" to JsonPrimitive("x"), "permissions" to JsonObject(mapOf("operativeMode" to JsonPrimitive(true), "manager" to JsonPrimitive(true)))))
        assertEquals(listOf("Operative"), engine.personRoleChips(both))
    }

    private fun user(id: String, email: String, signedUp: Boolean, vararg former: String) = JsonObject(mapOf(
        "id" to JsonPrimitive(id),
        "firstName" to JsonPrimitive("Ann"),
        "surname" to JsonPrimitive("Lee"),
        "email" to JsonPrimitive(email),
        "isActive" to JsonPrimitive(true),
        "passwordSet" to JsonPrimitive(signedUp),
        "role" to JsonPrimitive("operative"),
        "formerUserIds" to JsonArray(former.map(::JsonPrimitive)),
    ))

    @Test fun theRowsAccountIsFoundByIdFormerIdOrKeptAliasAndAnInviteGivesWayToTheLiveAccount() = runTest {
        val live = user("U-1", "ann@site.test", true, "old-ann")
        val invite = user("p-1", "ann@site.test", false)
        val kim = user("K-1", "kim@site.test", true)
        val accounts = listOf(live, invite, kim)
        suspend fun found(ids: List<String>, aliases: JsonObject? = null) = engine.bookLabourUserForRow(accounts, ids, aliases)!!.value?.get("id")?.jsonPrimitive?.content
        assertEquals("U-1", found(listOf("u-1")))
        assertEquals("U-1", found(listOf("OLD-ANN")))
        assertEquals("K-1", found(listOf("dup-kim"), JsonObject(mapOf("DUP-KIM" to JsonPrimitive("K-1")))))
        assertEquals("U-1", found(listOf("p-1")))
        assertEquals("K-1", found(listOf("nobody", "K-1")))
        // Nobody named: answered, no account.
        assertNull(found(listOf("", "nobody")))
    }

    @Test fun everyDraftSampleReadsAsTheContract() = runTest {
        val all = samples("bookLabourOperativeDraft")
        assertTrue("the contract has samples", all.size >= 7)
        all.forEach { sample ->
            val expected = sample.getValue("expected").jsonObject
            val draft = engine.bookLabourOperativeDraft(sample.getValue("input").jsonObject)
            val n = name(sample)
            assertEquals(n, expected.getValue("choice"), draft?.choice)
            assertEquals(n, expected.getValue("start").jsonPrimitive.content, draft?.start)
            assertEquals(n, expected.getValue("end").jsonPrimitive.content, draft?.end)
            assertEquals(n, expected.getValue("isBreakRemoved").jsonPrimitive.content.toBooleanStrict(), draft?.isBreakRemoved)
            assertEquals(n, expected.getValue("showBreakToggle").jsonPrimitive.content.toBooleanStrict(), draft?.showBreakToggle)
            assertEquals(n, expected.getValue("quickSlots").jsonArray.map { it.jsonObject.getValue("label").jsonPrimitive.content }, draft?.quickSlots?.map { it.label })
            val hours = expected.getValue("hours").jsonObject
            assertEquals(n, hours.getValue("lines").jsonArray.map { it.jsonObject.getValue("value").jsonPrimitive.content }, draft?.hours?.lines?.map { it.value })
            assertEquals(n, (hours["shortfall"] as? JsonObject)?.get("value"), draft?.hours?.shortfall?.get("value"))
        }
    }

    @Test fun theDraftOpensAfterTheBookingUnderAFormerIdAndKeepsWhatThePersonSet() = runTest {
        val sample = samples("bookLabourOperativeDraft").first { name(it).startsWith("booked to 11:00") }
        val draft = engine.bookLabourOperativeDraft(sample.getValue("input").jsonObject)!!
        assertEquals("11:00" to "16:00", draft.start to draft.end)
        assertEquals(listOf("Existing booked", "New booking", "Total booked"), draft.hours.lines.map { it.label })
        assertEquals(listOf("3.5h", "4.5h", "8h"), draft.hours.lines.map { it.value })
        assertEquals(listOf(BookLabourQuickSlot("full_day", "Full day", "07:30", "16:00")), draft.quickSlots)

        val set = JsonObject(sample.getValue("input").jsonObject + ("draft" to JsonObject(mapOf(
            "start" to JsonPrimitive("12:00"), "end" to JsonPrimitive("14:00"), "isBreakRemoved" to JsonPrimitive(true),
        ))))
        val kept = engine.bookLabourOperativeDraft(set)!!
        assertEquals("12:00" to "14:00", kept.start to kept.end)
        assertEquals(true, kept.isBreakRemoved)
        assertEquals(JsonPrimitive("12:00"), kept.choice["workStartTime"])
        assertEquals(JsonNull, kept.choice["otMultiplierOverride"])
    }
}
