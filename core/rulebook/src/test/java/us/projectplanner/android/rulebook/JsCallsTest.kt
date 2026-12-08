package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        assertEquals(RuleAnswer.Value(JsonNull), answers[3])
        assertNull(answers[1].valueOrNull())
    }

    @Test fun aShortOrBrokenAnswerIsNoAnswerForEveryCall() {
        assertTrue(JsCalls.parseBatch("""["1"]""", calls).all { it is RuleAnswer.NoAnswer })
        assertTrue(JsCalls.parseBatch("garbage", calls).all { it is RuleAnswer.NoAnswer })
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

    @Test fun equalJsonComparesEqualWhateverItsKeyOrderOrNumberForm() {
        assertEquals(CanonicalJson.of("""{"b":1.0,"a":[2,"x"]}"""), CanonicalJson.of("""{"a":[2.00,"x"],"b":1}"""))
    }
}
