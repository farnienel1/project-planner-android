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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Known issues #121 and #122: the one `rosterPeople` wrapper and the one `organizationWeekDayKeys` wrapper send the
 * same JSON (name, arguments, memo) the removed wrappers sent, and each caller's check on its half of the answer is
 * unchanged: `people` must be a list of objects, `userIdAliases` an object, a week's `dayKeys` seven texts and its
 * `startDayKey` non-empty text.
 */
class RosterAndWeekWrapperArgsTest {
    private data class Asked(val function: String, val args: JsonArray, val memo: Boolean)

    /** Answers every call with [answer] (null: no answer) and records what was sent, memo included. */
    private class Recording(private val answer: JsonElement?) : RulebookEngine {
        val asked = mutableListOf<Asked>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += Asked(function, args, memo)
            return if (answer != null) RuleAnswer.Value(answer) else RuleAnswer.NoAnswer("test: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun objs(text: String) = Json.parseToJsonElement(text).jsonArray.map { it.jsonObject }

    private val users = objs("""[{"id":"u1","email":"sam@x.test"},{"id":"u2","email":"SAM@x.test"}]""")

    // MARK: - #121 rosterPeople

    @Test fun rosterPeopleSendsTheUsersOnceNotMemoised() = runTest {
        val answer = obj(
            """{"people":[{"id":"u1","email":"sam@x.test","sameEmailUserIds":["u2"],"formerUserIds":[]}],"userIdAliases":{"u2":"u1"}}""",
        )
        val engine = Recording(answer)
        val roster = engine.rosterPeople(users)
        assertEquals(Asked("rosterPeople", JsonArray(listOf(JsonArray(users))), memo = false), engine.asked.single())
        assertEquals(objs("""[{"id":"u1","email":"sam@x.test","sameEmailUserIds":["u2"],"formerUserIds":[]}]"""), roster?.people)
        assertEquals(obj("""{"u2":"u1"}"""), roster?.userIdAliases)
    }

    /** Every page says who is an admin and who is on a people list, so each keeps the same of two accounts on one email. */
    @Test fun eachReadPersonIsSentWithTheRostersMarksAndComesBackWithoutThem() = runTest {
        val read = objs(
            """[{"id":"a","accountKind":"admin","operativeMode":false,"permissions":{"manager":true}},
                {"id":"m","accountKind":"manager","operativeMode":false,"permissions":{"manager":true}},
                {"id":"o","accountKind":"operative","operativeMode":true,"permissions":{"manager":false}},
                {"id":"n","accountKind":"manager","operativeMode":false,"permissions":{"manager":false}}]""",
        )
        val engine = object : RulebookEngine {
            var sent = emptyList<JsonObject>()
            override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
            override suspend fun start() = Unit
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
                sent = args.single().jsonArray.map { it.jsonObject }
                return RuleAnswer.Value(JsonObject(mapOf("people" to args.single(), "userIdAliases" to obj("{}"))))
            }
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
        }
        assertEquals(read, engine.rosterPeople(read)?.people)
        assertEquals(listOf("true true", "false true", "false true", "false false"), engine.sent.map { "${it["admin"]} ${it["listed"]}" })

        // A row that says it itself keeps its own word, in the answer too.
        val said = listOf(JsonObject(read[1] + ("admin" to JsonPrimitive(true))))
        assertEquals(said, engine.rosterPeople(said)?.people)
        assertEquals(JsonPrimitive(true), engine.sent.single()["admin"])
    }

    @Test fun noRosterAnswerIsNull() = runTest {
        assertNull(Recording(null).rosterPeople(users))
        assertNull(Recording(JsonNull).rosterPeople(users))
        assertNull(Recording(JsonArray(emptyList())).rosterPeople(users))
    }

    /** Each half is checked on its own, as each removed wrapper checked only its own half. */
    @Test fun aHalfThatCannotBeReadIsNullAndTheOtherHalfIsKept() = runTest {
        val noAliases = Recording(obj("""{"people":[{"id":"u1"}]}""")).rosterPeople(users)
        assertEquals(objs("""[{"id":"u1"}]"""), noAliases?.people)
        assertNull(noAliases?.userIdAliases)

        val badPeople = Recording(obj("""{"people":[{"id":"u1"},"u2"],"userIdAliases":{}}""")).rosterPeople(users)
        assertNull(badPeople?.people)
        assertEquals(obj("{}"), badPeople?.userIdAliases)

        val aliasesNotAnObject = Recording(obj("""{"people":[],"userIdAliases":["u2"]}""")).rosterPeople(users)
        assertEquals(emptyList<JsonObject>(), aliasesNotAnObject?.people)
        assertNull(aliasesNotAnObject?.userIdAliases)
    }

    // MARK: - #122 organizationWeekDayKeys

    private val sevenDays = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
    private val week = JsonObject(mapOf(
        "startDayKey" to JsonPrimitive("2026-12-07"),
        "endDayKey" to JsonPrimitive("2026-12-13"),
        "dayKeys" to JsonArray(sevenDays.map(::JsonPrimitive)),
    ))

    @Test fun theWeekIsAskedOnceMemoisedWithTheDayAndZone() = runTest {
        val engine = Recording(week)
        assertEquals(week, engine.organizationWeek("2026-12-12", "Europe/London"))
        assertEquals(
            Asked("organizationWeekDayKeys", JsonArray(listOf(JsonPrimitive("2026-12-12"), JsonPrimitive("Europe/London"))), memo = true),
            engine.asked.single(),
        )
        assertEquals(sevenDays, organizationWeekDayKeysOf(week))
        assertEquals("2026-12-07", organizationWeekStartDayKeyOf(week))
    }

    @Test fun noWeekAnswerIsNull() = runTest {
        assertNull(Recording(null).organizationWeek("2026-12-12", "Europe/London"))
        assertNull(Recording(JsonPrimitive("2026-12-07")).organizationWeek("2026-12-12", "Europe/London"))
    }

    /** Materials' check, as the removed `organizationWeekDays`: seven texts or nothing. */
    @Test fun theDaysAreReadOnlyWhenThereAreSevenTexts() {
        assertNull(organizationWeekDayKeysOf(obj("""{"startDayKey":"","endDayKey":"","dayKeys":[]}""")))
        assertNull(organizationWeekDayKeysOf(obj("""{"dayKeys":["2026-12-07","2026-12-08"]}""")))
        assertNull(organizationWeekDayKeysOf(obj("""{"dayKeys":["a","b","c","d","e","f",7]}""")))
        assertNull(organizationWeekDayKeysOf(obj("""{"dayKeys":"2026-12-07"}""")))
        assertNull(organizationWeekDayKeysOf(obj("{}")))
    }

    /** My Profile's check, as the removed `organizationWeekStartDayKey`: non-empty text or nothing. */
    @Test fun theMondayIsReadOnlyWhenItIsNonEmptyText() {
        assertNull(organizationWeekStartDayKeyOf(obj("""{"startDayKey":"","endDayKey":"","dayKeys":[]}""")))
        assertNull(organizationWeekStartDayKeyOf(obj("""{"startDayKey":null}""")))
        assertNull(organizationWeekStartDayKeyOf(obj("""{"startDayKey":20261207}""")))
        assertNull(organizationWeekStartDayKeyOf(obj("{}")))
        // Only `startDayKey` is read: a week whose days are not seven still gives its Monday, as before.
        assertEquals("2026-12-07", organizationWeekStartDayKeyOf(obj("""{"startDayKey":"2026-12-07","dayKeys":[]}""")))
    }
}
