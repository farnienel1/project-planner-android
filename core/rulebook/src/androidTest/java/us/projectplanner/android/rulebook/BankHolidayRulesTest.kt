package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Bank holiday wrappers (BankHolidayRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class BankHolidayRulesTest {
    private val engine get() = TestEngine.engine

    /** Raw Nager.Date rows: a national day, a Scotland-only day, a Northern Ireland-only day and a duplicate date. */
    private val rows = arrOf(
        """[{"date":"2026-01-01","localName":"New Year's Day","name":"New Year's Day","countryCode":"GB","global":true,"counties":null},
           {"date":"2026-01-02","localName":"2nd January","name":"2nd January","countryCode":"GB","global":false,"counties":["GB-SCT"]},
           {"date":"2026-03-17","localName":"Saint Patrick's Day","name":"Saint Patrick's Day","countryCode":"GB","global":false,"counties":["GB-NIR"]},
           {"date":"2026-01-01","localName":"dup","name":"dup","global":true}]""",
    )

    @Test fun theNagerCountryIsGbForUkRegions() = runTest {
        assertEquals("GB", engine.bankHolidayNagerCountry("UK"))
        assertEquals("GB", engine.bankHolidayNagerCountry("GB-SCT"))
        assertEquals("GB", engine.bankHolidayNagerCountry(""))
        assertEquals("IE", engine.bankHolidayNagerCountry("IE"))
    }

    @Test fun onlyTheRegionsDaysAreKeptOncePerDaySorted() = runTest {
        val newYear = """{"dayKey":"2026-01-01","name":"New Year's Day"}"""
        val second = """{"dayKey":"2026-01-02","name":"2nd January"}"""
        assertEquals(objsOf("[$newYear,$second]"), engine.bankHolidaysForRegion(rows, "GB-SCT"))
        assertEquals(objsOf("[$newYear]"), engine.bankHolidaysForRegion(rows, "GB-ENG"))
        assertEquals(
            objsOf("""[$newYear,$second,{"dayKey":"2026-03-17","name":"Saint Patrick's Day"}]"""),
            engine.bankHolidaysForRegion(rows, "UK"),
        )
    }

    /** 1.176.0: every status of the contract, and no answer from the service, through the typed wrapper. */
    @Test fun whatTheServiceSaidIsTheContractsAnswer() = runTest {
        val words = mapOf("list" to BankHolidayServiceAnswer.Rows, "none" to BankHolidayServiceAnswer.None, "failed" to BankHolidayServiceAnswer.Failed)
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == "bankHolidayServiceAnswer" }
        assertEquals(words.values.toSet(), calls.map { c ->
            val want = words.getValue(c.getValue("expected").jsonPrimitive.content)
            assertEquals(c.getValue("name").jsonPrimitive.content, want, engine.bankHolidayServiceAnswer(c.getValue("input").jsonPrimitive.intOrNull))
            want
        }.toSet())
    }
}
