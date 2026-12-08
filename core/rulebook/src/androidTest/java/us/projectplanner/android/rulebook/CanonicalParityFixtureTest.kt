package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * iOS twin: `CanonicalParityFixtureTests`. Every case in web `lib/canonical/parity-fixture.json` gives the
 * expected answer through the real engine, sent in batches of 50 the way screens will send them.
 */
@RunWith(AndroidJUnit4::class)
class CanonicalParityFixtureTest {
    @Test fun everyParityCasePasses() = runTest {
        val cases = TestEngine.json("CanonicalParityFixture.json").jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue("fixture has cases", cases.size > 100)
        val failures = mutableListOf<String>()
        cases.chunked(50).forEach { chunk ->
            val answers = TestEngine.engine.batch(chunk.map {
                RuleCall(it.getValue("function").jsonPrimitive.content, it.getValue("args").jsonArray)
            })
            chunk.zip(answers).forEach { (case, answer) ->
                val want = CanonicalJson.write(case["expected"])
                val have = CanonicalJson.of(answer)
                if (want != have) {
                    failures += "${case.getValue("name").jsonPrimitive.content} " +
                        "(${case.getValue("function").jsonPrimitive.content}): expected ${want.take(300)} got ${have.take(300)}"
                }
            }
        }
        assertEquals("parity failures:\n${failures.joinToString("\n")}", 0, failures.size)
    }
}
