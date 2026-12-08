package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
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
            if (CanonicalJson.of(day) != CanonicalJson.write(entry["expected"])) {
                failures += "$name: day differs: ${CanonicalJson.of(day).take(400)}"
            }
            val settings = engine.call("dailyOverviewSettings", JsonArray(listOf(entry.getValue("settingsInput"))))
            if (CanonicalJson.of(settings) != CanonicalJson.write(entry["settingsExpected"])) {
                failures += "$name: settings differ: ${CanonicalJson.of(settings).take(400)}"
            }
        }
        assertEquals("Daily Overview contract failures:\n${failures.joinToString("\n")}", 0, failures.size)
    }
}
