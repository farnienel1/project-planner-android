package us.projectplanner.android.ui.nav

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.pageDayKey

/**
 * Known issue #52: the `dayKey` a page is opened with goes through the rulebook (`addCalendarDayKeys(raw, 0)`), kept
 * only when it reads back as itself. The answers below are canned from the rulebook in Node (the emulator test
 * `PageDayKeyRulesTest` asks the real one); nothing here works a date out.
 */
class PageDayKeyTest {
    /** `addCalendarDayKeys(key, 0)` as the packed script answers it; a missing key is the script throwing. */
    private class Canned(private val answers: Map<String, String>) : RulebookEngine {
        val asked = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            check(function == "addCalendarDayKeys")
            val key = (args[0] as JsonPrimitive).content
            asked += key
            return answers[key]?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: RuleAnswer.NoAnswer("threw")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private val engine = Canned(
        mapOf(
            "2026-12-08" to "2026-12-08",
            "2026-02-30" to "2026-03-02",
            "2026-03-02" to "2026-03-02",
            "2026-1-5" to "2026-01-05",
            "2026-01-05" to "2026-01-05",
            "99999-01-01" to "+099999-01",
        ),
    )

    @Test fun aDayKeyIsKept() = runTest {
        assertEquals("2026-12-08", engine.pageDayKey("2026-12-08"))
    }

    @Test fun theRulebooksCalendarDayIsUsedAsIOSDoes() = runTest {
        assertEquals("2026-03-02", engine.pageDayKey("2026-02-30"))
        assertEquals("2026-01-05", engine.pageDayKey("2026-1-5"))
    }

    @Test fun textThatIsNotADayGivesNone() = runTest {
        assertNull(engine.pageDayKey("garbage"))
        assertNull(engine.pageDayKey("99999-01-01"))
        assertNull(engine.pageDayKey(""))
        assertNull(engine.pageDayKey(null))
    }

    @Test fun noKeyAsksNothing() = runTest {
        engine.pageDayKey(null)
        assertEquals(emptyList<String>(), engine.asked)
    }
}
