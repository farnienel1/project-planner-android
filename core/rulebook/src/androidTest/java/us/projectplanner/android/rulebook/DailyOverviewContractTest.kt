package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Ignore
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Daily Overview (RULEBOOK §6, 1.118.0, P16): every `dailyOverviewDays` golden day in the cross-platform contract gives
 * exactly the expected day and settings through Android's engine. Web's twin: `crossPlatformContract.test.ts`
 * (`dailyOverviewDay(entry.input)` and `dailyOverviewSettings(entry.settingsInput)`). iOS twin: the fixture test in
 * web `docs/ios-handoff/p16-daily-overview.md` step 3.
 */
@RunWith(AndroidJUnit4::class)
class DailyOverviewContractTest {
    private val engine get() = TestEngine.engine

    @Test fun everyGoldenDayIsExactlyTheContractsDay() = runTest {
        val days = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("dailyOverviewDays").jsonArray
        assertTrue("the golden days are in the contract", days.size >= 15)
        val failures = mutableListOf<String>()
        for (entry in days.map { it.jsonObject }) {
            val name = entry.getValue("name").jsonPrimitive.content
            val day = engine.call("dailyOverviewDay", JsonArray(listOf(entry.getValue("input"))))
            val got = (day as? RuleAnswer.Value)?.json?.jsonObject
            if (got == null) {
                failures += "$name: no answer: ${CanonicalJson.of(day)}"
            } else {
                // Known issue #8: `dayLabel` comes from the WebView's own date formatting, which differs by version.
                val want = entry.getValue("expected").jsonObject
                firstDifference("", JsonObject(got - "dayLabel"), JsonObject(want - "dayLabel"))?.let { failures += "$name: day differs at $it" }
            }
            val settings = engine.call("dailyOverviewSettings", JsonArray(listOf(entry.getValue("settingsInput"))))
            if (CanonicalJson.of(settings) != CanonicalJson.write(entry["settingsExpected"])) {
                failures += "$name: settings differ: ${CanonicalJson.of(settings).take(400)}"
            }
        }
        assertEquals("Daily Overview contract failures:\n${failures.joinToString("\n")}", 0, failures.size)
    }

    /**
     * Known issue #8: the rulebook makes `dayLabel` with the platform's date formatting (`Intl`), so the WebView on
     * Android 16 writes "Tuesday 17 November 2026" where Node and Android 17 write "Tuesday, 17 November 2026". Waits
     * for the web fix (the label built without `Intl`); then remove @Ignore and the exclusion above.
     */
    @Ignore("Known issue #8: dayLabel depends on the WebView's date formatting; waits for the web fix")
    @Test fun everyGoldenDayHasTheContractsDayLabel() = runTest {
        val days = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("dailyOverviewDays").jsonArray
        val failures = days.map { it.jsonObject }.mapNotNull { entry ->
            val day = engine.call("dailyOverviewDay", JsonArray(listOf(entry.getValue("input"))))
            val got = (day as? RuleAnswer.Value)?.json?.jsonObject?.get("dayLabel")
            val want = entry.getValue("expected").jsonObject["dayLabel"]
            if (CanonicalJson.write(got) == CanonicalJson.write(want)) null else "${entry["name"]}: got $got, expected $want"
        }
        assertEquals(failures.joinToString("\n"), 0, failures.size)
    }

    /** The first path where [got] and [want] differ, with both values, so a failure says what moved. */
    private fun firstDifference(path: String, got: JsonElement?, want: JsonElement?): String? {
        if (CanonicalJson.write(got) == CanonicalJson.write(want)) return null
        if (got is JsonObject && want is JsonObject) {
            for (key in (got.keys + want.keys).sorted()) firstDifference("$path.$key", got[key], want[key])?.let { return it }
        }
        if (got is JsonArray && want is JsonArray) {
            if (got.size != want.size) return "$path: ${got.size} items, expected ${want.size}"
            got.indices.forEach { i -> firstDifference("$path[$i]", got[i], want[i])?.let { return it } }
        }
        return "$path: got ${CanonicalJson.write(got).take(200)}, expected ${CanonicalJson.write(want).take(200)}"
    }
}
