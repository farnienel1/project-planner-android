package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsCallsTest {
    private val calls = listOf(
        RuleCall("dayKeyInOrganizationZone", JsonArray(listOf(JsonPrimitive("2026-12-08T11:00:00Z"), JsonPrimitive("Pacific/Auckland")))),
        RuleCall("missing", JsonArray(emptyList())),
        RuleCall("thrower", JsonArray(emptyList())),
        RuleCall("returnsUndefined", JsonArray(emptyList())),
    )

    @Test fun eachCallIsBuiltLikeIosCallJson() {
        val code = JsCalls.batch(calls.take(1))
        assertTrue(code.startsWith("JSON.stringify(["))
        assertTrue(code.contains("ProjectPlannerCanonical[\"dayKeyInOrganizationZone\"]"))
        assertTrue("own exports only", code.contains("hasOwnProperty.call(ProjectPlannerCanonical,\"dayKeyInOrganizationZone\")"))
        assertTrue(code.contains("f.apply(null,[\"2026-12-08T11:00:00Z\",\"Pacific/Auckland\"])"))
        assertTrue(code.contains("JSON.stringify(r===undefined?null:r)"))
    }

    @Test fun aConstantIsReadAsAValueNotCalled() {
        val code = JsCalls.batch(listOf(RuleCall("SUBSCRIPTION_LAPSED_MESSAGE", JsonArray(emptyList()), constant = true)))
        assertTrue(code.contains("hasOwnProperty.call(ProjectPlannerCanonical,\"SUBSCRIPTION_LAPSED_MESSAGE\")"))
        assertTrue("a function is not a constant", code.contains("typeof v==='function'"))
        assertTrue("never called", !code.contains(".apply("))
    }

    @Test fun sortWithSortsACopyOfTheListWithTheExportedComparatorLikeIos() {
        // iOS `visibleSortedInboxNotifications`: `.sort(ProjectPlannerCanonical.compareInboxNotificationsByCreatedAt)` in the
        // script. Same own-export check as a call; a copy is sorted; not a list is no answer; never applied as a call.
        val list = JsonArray(listOf(JsonObject(mapOf("createdAt" to JsonPrimitive(1), "at" to JsonPrimitive(0)))))
        val code = JsCalls.batch(listOf(RuleCall("compareInboxNotificationsByCreatedAt", JsonArray(listOf(list)), sortWith = true)))
        assertTrue(code.contains("hasOwnProperty.call(ProjectPlannerCanonical,\"compareInboxNotificationsByCreatedAt\")"))
        assertTrue(code.contains("typeof f!=='function'"))
        assertTrue(code.contains("var a=[[{\"createdAt\":1,\"at\":0}]];"))
        assertTrue(code.contains("if(!Array.isArray(a[0]))return {threw:'not a list'}"))
        assertTrue(code.contains("var r=a[0].slice().sort(f);"))
        assertTrue("not applied as a call", !code.contains(".apply("))
        assertTrue(code.contains("JSON.stringify(r===undefined?null:r)"))
    }

    @Test fun aCallCannotAskForTwoWaysOfReadingIt() {
        // Before, sortWith silently won over mapKeys (and constant over both). Now the call is refused when built.
        val list = JsonArray(listOf(JsonArray(emptyList())))
        fun refused(build: () -> RuleCall) = assertThrows(IllegalArgumentException::class.java) { val _ = build() }
        refused { RuleCall("compareInboxNotificationsByCreatedAt", list, mapKeys = listOf("emailClaims"), sortWith = true) }
        refused { RuleCall("SUBSCRIPTION_LAPSED_MESSAGE", list, constant = true, sortWith = true) }
        refused { RuleCall("SUBSCRIPTION_LAPSED_MESSAGE", list, constant = true, mapKeys = listOf("emailClaims")) }
        refused { RuleCall("f", list, constant = true, mapKeys = listOf("emailClaims"), sortWith = true) }
        refused { RuleCall("formatMaterialDeliveryRequired", list, sortWith = true, dateArgs = listOf(0)) }
        refused { RuleCall("formatMaterialDeliveryRequired", list, mapKeys = listOf("emailClaims"), dateArgs = listOf(0)) }
        refused { RuleCall("SUBSCRIPTION_LAPSED_MESSAGE", list, constant = true, dateArgs = listOf(0)) }
        // One way each, or none, is fine.
        RuleCall("compareInboxNotificationsByCreatedAt", list, sortWith = true)
        RuleCall("linkedRosterRowFor", list, mapKeys = listOf("emailClaims"))
        RuleCall("SUBSCRIPTION_LAPSED_MESSAGE", list, constant = true)
        RuleCall("f", list, mapKeys = emptyList(), sortWith = false)
    }

    @Test fun mapKeysTurnTheNamedObjectsIntoMapsLikeIos() {
        // iOS `CanonicalBusinessEngine.callJSON(_:input:mapKeys:)`: `new Map(Object.entries(v))` for each named key whose
        // value is a plain object, then the call with the same input.
        val input = JsonObject(mapOf("emailClaims" to JsonObject(mapOf("a@x.test" to JsonPrimitive("u1")))))
        val code = JsCalls.batch(listOf(RuleCall("linkedRosterRowFor", JsonArray(listOf(input)), mapKeys = listOf("emailClaims"))))
        assertTrue(code.contains("var a=[{\"emailClaims\":{\"a@x.test\":\"u1\"}}];var i=a[0];var k=[\"emailClaims\"];"))
        assertTrue(code.contains("i[k[n]]=new Map(Object.entries(v))"))
        assertTrue("null and arrays are left alone", code.contains("if(v&&typeof v==='object'&&!Array.isArray(v))"))
        assertTrue(code.contains("var r=f.apply(null,a);"))
        assertTrue("own exports only", code.contains("hasOwnProperty.call(ProjectPlannerCanonical,\"linkedRosterRowFor\")"))
    }

    @Test fun dateArgsTurnTheNamedInstantsIntoDatesLikeIos() {
        // iOS `CanonicalBusinessEngine.formatMaterialDeliveryRequired`: `new Date(<iso>)` in the script, nil when it is not
        // an instant. Only the named argument changes; the zone stays a string.
        val args = JsonArray(listOf(JsonPrimitive("2026-12-11T08:00:00.000Z"), JsonPrimitive("Europe/London")))
        val code = JsCalls.batch(listOf(RuleCall("formatMaterialDeliveryRequired", args, dateArgs = listOf(0))))
        assertTrue(code.contains("var a=[\"2026-12-11T08:00:00.000Z\",\"Europe/London\"];var d=[0];"))
        assertTrue(code.contains("if(typeof s!=='string')return {threw:'not an instant'}"))
        assertTrue(code.contains("var t=new Date(s);if(isNaN(t.getTime()))return {threw:'not an instant'};a[d[n]]=t;"))
        assertTrue(code.contains("var r=f.apply(null,a);"))
        assertTrue("own exports only", code.contains("hasOwnProperty.call(ProjectPlannerCanonical,\"formatMaterialDeliveryRequired\")"))
        assertTrue(!JsCalls.batch(calls.take(1)).contains("new Date("))
    }

    @Test fun aCallWithoutMapKeysIsBuiltAsBefore() {
        val code = JsCalls.batch(calls.take(1))
        assertTrue(!code.contains("new Map("))
        assertTrue(!code.contains("var a="))
    }

    @Test fun aMapKeyCannotBreakOutOfItsString() {
        val code = JsCalls.batch(listOf(RuleCall("f", JsonArray(listOf(JsonObject(emptyMap()))), mapKeys = listOf("a\"];alert(1);//"))))
        assertTrue(code.contains("var k=[\"a\\\"];alert(1);//\"];"))
    }

    @Test fun aFunctionNameCannotBreakOutOfItsString() {
        val code = JsCalls.batch(listOf(RuleCall("a\"];alert(1);//", JsonArray(emptyList()))))
        assertTrue(code.contains("ProjectPlannerCanonical[\"a\\\"];alert(1);//\"]"))
    }

    @Test fun answersAreReadBackOnePerCall() {
        val text = """["\"2026-12-09\"",{"missing":true},{"threw":"bad input"},"null"]"""
        val answers = JsCalls.parseBatch(text, calls)
        assertEquals(RuleAnswer.Value(JsonPrimitive("2026-12-09")), answers[0])
        assertTrue(answers[1] is RuleAnswer.NoAnswer)
        assertTrue((answers[2] as RuleAnswer.NoAnswer).reason.contains("bad input"))
        // Only the call that failed says so: a missing function is the pack's fault, not what the call was given.
        assertEquals(listOf(false, false, true, false), answers.map { it.threw })
        assertEquals(RuleAnswer.Value(JsonNull), answers[3])
        assertNull(answers[1].valueOrNull())
    }

    @Test fun aShortOrBrokenAnswerIsNoAnswerForEveryCall() {
        assertTrue(JsCalls.parseBatch("""["1"]""", calls).all { it is RuleAnswer.NoAnswer })
        assertTrue(JsCalls.parseBatch("garbage", calls).all { it is RuleAnswer.NoAnswer })
        assertTrue(JsCalls.parseBatch("garbage", calls).none { it.threw })
    }

    @Test fun theMemoKeepsOnlyTheMostRecentAnswers() {
        val memo = AnswerMemo(2)
        memo.put("a", RuleAnswer.Value(JsonPrimitive(1)))
        memo.put("b", RuleAnswer.Value(JsonPrimitive(2)))
        memo.get("a")
        memo.put("c", RuleAnswer.Value(JsonPrimitive(3)))
        assertEquals(2, memo.size())
        assertNull("least recently used is dropped", memo.get("b"))
        assertEquals(RuleAnswer.Value(JsonPrimitive(1)), memo.get("a"))
    }

    /** Many small answers stay; what they take together is bounded, and one large answer is kept only while it is the newest. */
    @Test fun theMemoIsBoundedBySizeToo() {
        val memo = AnswerMemo(capacity = 100, maxChars = 40)
        fun answer(chars: Int) = RuleAnswer.Value(JsonPrimitive("x".repeat(chars - 2)))
        for (n in 0..9) memo.put("$n", answer(3))
        assertEquals("ten of four characters each", 10, memo.size())
        memo.put("a", answer(3))
        assertNull("the oldest made room", memo.get("0"))
        assertEquals(10, memo.size())
        // The same question again takes no more room.
        repeat(5) { memo.put("a", answer(3)) }
        assertEquals(10, memo.size())
        memo.put("big", answer(500))
        assertEquals(answer(500), memo.get("big"))
        assertEquals(1, memo.size())
        memo.put("b", answer(3))
        assertNull(memo.get("big"))
        assertEquals(answer(3), memo.get("b"))
    }

    /** A week's page asks for more than 64 different small answers: the app keeps them all. */
    @Test fun theAppKeepsAWholePagesAnswers() {
        val config = EngineConfig()
        val memo = AnswerMemo(config.memoEntries, config.memoChars)
        val questions = (1..500).map { JsCalls.memoKey("normalizeDocumentId", JsonArray(listOf(JsonPrimitive("Job-with-a-usual-id-$it")))) }
        questions.forEach { memo.put(it, RuleAnswer.Value(JsonPrimitive("job"))) }
        assertTrue(questions.all { memo.get(it) != null })
    }

    /** Stepping a day depends on nothing but the day and the step, so it is remembered: a scan steps the same days each time. */
    @Test fun steppingADayIsRemembered() = runBlocking<Unit> {
        val remembered = mutableListOf<Boolean>()
        val engine = object : RulebookEngine {
            override val state = MutableStateFlow<EngineState>(EngineState.Starting)
            override suspend fun start() = Unit
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
                remembered += memo
                return RuleAnswer.Value(JsonPrimitive("2026-12-27"))
            }
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
        }
        assertEquals("2026-12-27", engine.addCalendarDayKeys("2026-12-26", 1))
        assertEquals(listOf(true), remembered)
    }

    @Test fun equalJsonComparesEqualWhateverItsKeyOrderOrNumberForm() {
        assertEquals(CanonicalJson.of("""{"b":1.0,"a":[2,"x"]}"""), CanonicalJson.of("""{"a":[2.00,"x"],"b":1}"""))
    }
}
