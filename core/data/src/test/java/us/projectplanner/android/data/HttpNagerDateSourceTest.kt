package us.projectplanner.android.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * What the app makes of the bank holiday service's answers ([HttpNagerDateSource]). What each HTTP status means is the
 * contract's recorded answer (`bankHolidayServiceAnswer`; `BankHolidayRulesTest` runs the script itself).
 */
class HttpNagerDateSourceTest {
    @get:Rule val folder = TemporaryFolder()

    /** Answers with [status] (null: no connection) and [body]; counts what it is asked. */
    private class Service(var status: Int?, var body: String = "[]") : HttpClient {
        val asked = mutableListOf<String>()
        override suspend fun send(url: String, headers: Map<String, String>, body: ByteArray?): HttpAnswer {
            asked += url
            return HttpAnswer(status ?: throw IOException("offline"), emptyMap(), this.body.encodeToByteArray())
        }
    }

    private val christmas = """[{"date":"2026-12-25","name":"Christmas Day","global":true}]"""
    private val rows = Json.parseToJsonElement(christmas).jsonArray
    private val engine = ReportEngine("bankHolidayServiceAnswer" to { args ->
        ReportContract.answer("bankHolidayServiceAnswer", "HTTP ${(args[0] as JsonPrimitive).content}")
    })
    private var now = 1_796_720_400_000L
    private fun source(service: Service) = HttpNagerDateSource(engine, folder.root, service, baseUrl = "https://holidays.test", nowMs = { now })

    @Test fun theListIsAskedForOnceAndKept() = runTest {
        val service = Service(200, christmas)
        val source = source(service)
        assertEquals(rows, source.publicHolidays(2026, "GB"))
        assertEquals(rows, source.publicHolidays(2026, "GB"))
        assertEquals(listOf("https://holidays.test/2026/GB"), service.asked)
        // The saved copy serves the next start without a connection.
        assertEquals(rows, source(Service(null)).publicHolidays(2026, "GB"))
    }

    /** Known issue #29: a country the service has no list for was the same as a failure. */
    @Test fun aCountryWithNoListHasNoBankHolidays() = runTest {
        for (status in listOf(404, 204)) {
            val service = Service(status, "")
            val source = source(service)
            assertEquals("$status", JsonArray(emptyList()), source.publicHolidays(2026, "AE"))
            assertEquals("$status", JsonArray(emptyList()), source.publicHolidaysNow(2026, "AE"))
            assertEquals("$status", 1, service.asked.size)
            // A day later it is asked again.
            now += 24L * 60 * 60 * 1000
            service.status = 200
            service.body = christmas
            assertEquals("$status", rows, source.publicHolidays(2026, "AE"))
            File(folder.root, "bank-holidays").deleteRecursively()
        }
    }

    @Test fun anythingElseDidNotLoad() = runTest {
        for (status in listOf(null, 400, 429, 500)) assertEquals("$status", null, source(Service(status, christmas)).publicHolidays(2026, "GB"))
        assertEquals("not a list", null, source(Service(200, """{"error":"no"}""")).publicHolidays(2026, "GB"))
        // No answer from the rulebook: not known, so not "none".
        engine.answers -= "bankHolidayServiceAnswer"
        assertEquals(null, source(Service(404)).publicHolidays(2026, "GB"))
    }

    /** A page waits a minute before it asks again; somebody pressing Try again does not. */
    @Test fun tryAgainAsksAtOnce() = runTest {
        val service = Service(500)
        val source = source(service)
        assertEquals(null, source.publicHolidays(2026, "GB"))
        service.status = 200
        service.body = christmas
        assertEquals(null, source.publicHolidays(2026, "GB"))
        assertEquals(1, service.asked.size)
        assertEquals(rows, source.publicHolidaysNow(2026, "GB"))
        assertEquals(2, service.asked.size)
    }

    /** An old saved list is better than none while the service cannot be reached. */
    @Test fun anOldSavedListIsUsedWhenTheRefreshFails() = runTest {
        source(Service(200, christmas)).publicHolidays(2026, "GB")
        now = File(folder.root, "bank-holidays/GB-2026.json").lastModified() + 31L * 24 * 60 * 60 * 1000
        assertEquals(rows, source(Service(500)).publicHolidays(2026, "GB"))
    }

    /** One wrong 404 for the UK would count its bank holidays as leave for a day without a word. */
    @Test fun anOldSavedListStaysWhenTheServiceSaysItHasNone() = runTest {
        for (status in listOf(404, 204)) {
            File(folder.root, "bank-holidays").deleteRecursively()
            source(Service(200, christmas)).publicHolidays(2026, "GB")
            now = File(folder.root, "bank-holidays/GB-2026.json").lastModified() + 31L * 24 * 60 * 60 * 1000
            val service = Service(status, "")
            val source = source(service)
            assertEquals("$status", rows, source.publicHolidays(2026, "GB"))
            // Also while the service is not asked again, and for somebody who pressed Generate.
            assertEquals("$status", rows, source.publicHolidays(2026, "GB"))
            assertEquals("$status", rows, source.publicHolidaysNow(2026, "GB"))
            assertEquals("$status", 1, service.asked.size)
        }
    }

    @Test fun aCountryWithNoListIsLoadedNotMissing() = runTest {
        engine.answers["parseCompanyDetails"] = { figuresObj("bankHolidayRegionId" to "AE") }
        engine.answers["bankHolidayNagerCountry"] = { JsonPrimitive("AE") }
        engine.answers["bankHolidaysForRegion"] = { args -> args[0] }
        val years = setOf(2026)
        suspend fun answer(status: Int, pressed: Boolean) = BankHolidays(engine, source(Service(status)))
            .watch(flowOf(figuresObj("country" to "UAE")), flowOf(years), now = pressed).first { it.status(years) != HolidayStatus.Loading }
        for (pressed in listOf(false, true)) {
            assertEquals(BankHolidayYears(loaded = mapOf(2026 to emptyList())), answer(404, pressed))
            assertEquals(BankHolidayYears(missing = years), answer(500, pressed))
        }
    }
}
