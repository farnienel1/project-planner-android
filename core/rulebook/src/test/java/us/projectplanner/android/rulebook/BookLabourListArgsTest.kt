package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Book labour's list and clock page wrappers (BookLabourListRules.kt, 1.146.0 P214–P216) send what the web functions
 * take and read only a whole answer: any field missing or of the wrong type is no answer, never a guess. The real
 * answers are checked against the engine in `BookLabourListRulesTest`.
 */
class BookLabourListArgsTest {
    private data class Asked(val function: String, val args: JsonArray)

    private class Recording(private val answer: JsonElement?) : RulebookEngine {
        val asked = mutableListOf<Asked>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += Asked(function, args)
            return if (answer != null) RuleAnswer.Value(answer) else RuleAnswer.NoAnswer("test: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private fun json(text: String) = Json.parseToJsonElement(text)

    private val row = """{"userId":"U-1","personKey":"U-1","operativeRowId":null,"bookingOperativeId":"U-1","bookedAs":"operative",
        "displayName":"Ann Lee","roleChips":["Operative"],"tradeDisplay":"Plumber","focused":false,
        "leaveCover":{"leaveLabel":"AM","workingLabel":"PM","missingHours":3.75,"hours":{"start":"11:45","end":"16:00"},
        "message":"Ann Lee has AM annual leave","line":"AM annual leave · book the PM 11:45–16:00"}}"""

    @Test fun candidatesSendsTheInputAndReadsEachRow() = runTest {
        val input = json("""{"dayKey":"2026-12-22","timeZone":"Europe/London"}""").jsonObject
        val engine = Recording(json("[$row]"))
        val rows = engine.bookLabourCandidates(input)!!
        assertEquals(listOf(Asked("bookLabourCandidates", JsonArray(listOf(input)))), engine.asked)
        val ann = rows.single()
        assertEquals("U-1", ann.userId)
        assertNull(ann.operativeRowId)
        assertEquals("Plumber", ann.tradeDisplay)
        assertEquals(BookLabourRowCover("AM", "PM", 3.75, "11:45", "16:00", "Ann Lee has AM annual leave", "AM annual leave · book the PM 11:45–16:00"), ann.leaveCover)
    }

    @Test fun aCoverWithNoHoursHasNoTimes() = runTest {
        val noHours = row.replace(""""hours":{"start":"11:45","end":"16:00"}""", """"hours":null""")
        val cover = Recording(json("[$noHours]")).bookLabourCandidates(JsonObject(emptyMap()))!!.single().leaveCover!!
        assertNull(cover.start)
        assertNull(cover.end)
    }

    @Test fun aRowMissingAFieldIsNoAnswer() = runTest {
        val input = JsonObject(emptyMap())
        assertNull(Recording(null).bookLabourCandidates(input))
        assertNull(Recording(JsonNull).bookLabourCandidates(input))
        assertNull(Recording(json("[${row.replace(""""bookedAs":"operative",""", "")}]")).bookLabourCandidates(input))
        assertNull(Recording(json("[${row.replace(""""focused":false""", """"focused":"no"""")}]")).bookLabourCandidates(input))
        assertNull(Recording(json("[${row.replace(""""tradeDisplay":"Plumber"""", """"tradeDisplay":3""")}]")).bookLabourCandidates(input))
    }

    @Test fun scopeAndChipsSendTheirOneArgument() = runTest {
        val scope = json("""{"kind":"jobs","unbookedLabour":false}""").jsonObject
        val yes = Recording(JsonPrimitive(true))
        assertEquals(true, yes.warningScopeListsUnbookedLabour(scope))
        assertEquals(true, yes.warningScopeListsUnbookedLabour(null))
        assertEquals(
            listOf(Asked("warningScopeListsUnbookedLabour", JsonArray(listOf(scope))), Asked("warningScopeListsUnbookedLabour", JsonArray(listOf(JsonNull)))),
            yes.asked,
        )
        assertNull(Recording(JsonPrimitive("true")).warningScopeListsUnbookedLabour(scope))

        val user = json("""{"id":"a"}""").jsonObject
        val chips = Recording(json("""["Manager","Admin"]"""))
        assertEquals(listOf("Manager", "Admin"), chips.personRoleChips(user))
        assertEquals(listOf(Asked("personRoleChips", JsonArray(listOf(user)))), chips.asked)
        assertNull(Recording(json("""["Manager",1]""")).personRoleChips(user))
    }

    @Test fun userForRowSendsTheAccountsIdsAndAliases() = runTest {
        val account = json("""{"id":"U-1"}""").jsonObject
        val aliases = json("""{"dup":"U-1"}""").jsonObject
        val engine = Recording(account)
        assertEquals(account, engine.bookLabourUserForRow(listOf(account), listOf("dup"), aliases)!!.value)
        assertEquals(
            listOf(Asked("bookLabourUserForRow", JsonArray(listOf(JsonArray(listOf(account)), JsonArray(listOf(JsonPrimitive("dup"))), aliases)))),
            engine.asked,
        )
        // None named: answered with no account; no answer: null.
        assertNull(Recording(JsonNull).bookLabourUserForRow(listOf(account), listOf("x"), null)!!.value)
        assertNull(Recording(null).bookLabourUserForRow(listOf(account), listOf("x"), null))
        assertNull(Recording(JsonPrimitive("U-1")).bookLabourUserForRow(listOf(account), listOf("x"), null))
    }

    private val draft = """{"choice":{"timeSlot":"CUSTOM_HOURS","workStartTime":"11:00","workEndTime":"16:00","isBreakRemoved":false,"otMultiplierOverride":null},
        "start":"11:00","end":"16:00","isBreakRemoved":false,"quickSlots":[{"key":"full_day","label":"Full day","start":"07:30","end":"16:00"}],
        "showBreakToggle":true,"hours":{"existingHours":3.5,"newHours":4.5,"totalHours":8,"lines":[{"key":"existing","label":"Existing booked","value":"3.5h"},
        {"key":"new","label":"New booking","value":"4.5h"},{"key":"total","label":"Total booked","value":"8h"}],"shortfall":null}}"""

    @Test fun draftSendsTheInputAndReadsTheWholeAnswer() = runTest {
        val input = json("""{"dayKey":"2026-12-22","personIds":["U-1"]}""").jsonObject
        val engine = Recording(json(draft))
        val answer = engine.bookLabourOperativeDraft(input)!!
        assertEquals(listOf(Asked("bookLabourOperativeDraft", JsonArray(listOf(input)))), engine.asked)
        assertEquals("11:00" to "16:00", answer.start to answer.end)
        assertEquals(listOf(BookLabourQuickSlot("full_day", "Full day", "07:30", "16:00")), answer.quickSlots)
        assertEquals(true, answer.showBreakToggle)
        assertEquals(listOf("3.5h", "4.5h", "8h"), answer.hours.lines.map { it.value })
        assertNull(answer.hours.shortfall)
        assertEquals(JsonPrimitive("11:00"), answer.choice["workStartTime"])
    }

    @Test fun aDraftMissingAPartIsNoAnswer() = runTest {
        val input = JsonObject(emptyMap())
        assertNull(Recording(null).bookLabourOperativeDraft(input))
        assertNull(Recording(json(draft.replace(""""showBreakToggle":true,""", ""))).bookLabourOperativeDraft(input))
        assertNull(Recording(json(draft.replace(""""label":"Full day",""", ""))).bookLabourOperativeDraft(input))
        assertNull(Recording(json(draft.replace(""""existingHours":3.5,""", ""))).bookLabourOperativeDraft(input))
    }
}
