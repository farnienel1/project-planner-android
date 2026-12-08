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
 * Time zones and ICU. The probes (scripts/make-tz-probes.mjs, rebuilt on every sync) cover both UK clock changes,
 * New Zealand's, local midnight in London and Auckland, Chatham, Kiritimati, Lord Howe, India, the year end and a
 * leap day. Each answer must equal Node's answer from the same script, and 13 must equal a hand-checked value.
 */
@RunWith(AndroidJUnit4::class)
class TimeZoneTest {
    @Test fun everyProbeMatchesNodeAndTheHandCheckedAnswers() = runTest {
        val probes = TestEngine.json("TimeZoneProbes.json").jsonObject.getValue("probes").jsonArray.map { it.jsonObject }
        val failures = mutableListOf<String>()
        var handChecked = 0
        for (p in probes) {
            val name = p.getValue("name").jsonPrimitive.content
            val got = if (p.getValue("kind").jsonPrimitive.content == "call") {
                CanonicalJson.of(TestEngine.engine.call(p.getValue("fn").jsonPrimitive.content, p.getValue("args").jsonArray))
            } else {
                CanonicalJson.of(TestEngine.engine.evaluateForTest(
                    "JSON.stringify((function(){return ${p.getValue("expr").jsonPrimitive.content}})())",
                ))
            }
            val node = CanonicalJson.of(p.getValue("node").jsonPrimitive.content)
            if (got != node) failures += "$name: phone=$got node=$node"
            p["expect"]?.jsonPrimitive?.content?.let { expect ->
                handChecked++
                if (got != CanonicalJson.of(expect)) failures += "HAND-CHECKED $name: phone=$got expected=$expect"
            }
        }
        assertTrue("probes present", probes.size > 400)
        assertEquals("hand-checked probes", 13, handChecked)
        assertEquals("time-zone failures:\n${failures.joinToString("\n")}", 0, failures.size)
    }
}
