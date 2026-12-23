package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Warnings' material cut-off and unverified-account wrappers (WarningNoticeRules.kt) answer from the real packed
 * rulebook (1.122.2). Every expected value is what node answered for the same input with the packed
 * `canonical-business.js`.
 */
@RunWith(AndroidJUnit4::class)
class WarningNoticeRulesTest {
    private val engine get() = TestEngine.engine
    private fun <T> answered(value: T?): T = value ?: throw AssertionError("no answer")
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun with(base: JsonObject, vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(base + pairs.associate { (k, v) -> k to Json.parseToJsonElement(v) })
    private fun List<JsonObject>.ids() = map { (it["id"] as JsonPrimitive).content }

    // Monday 14 Dec 2026, 17:00 in London: after the default 16:00 cut-off. Tomorrow is Tuesday 15 Dec.
    private val material = json(
        """{"now":"2026-12-14T17:00:00Z","timeZone":"Europe/London","cutOff":null,
        "projects":[{"id":"j1","jobNumber":"C1","siteName":"One"},{"id":"j2","jobNumber":"C2","siteName":"Two"},{"id":"j3","jobNumber":"","siteName":"Three"}],
        "bookings":[{"projectId":"j1","status":"confirmed","dayKey":"2026-12-15"},{"projectId":"j2","status":"tentative","dayKey":"2026-12-15"},
                    {"projectId":"j3","status":"cancelled","dayKey":"2026-12-15"},{"projectId":"j3","status":"confirmed","dayKey":"2026-12-16"}],
        "materials":[{"id":"m1","projectId":"j1","status":"draft","dayKey":"2026-12-15"},{"id":"m2","projectId":"j1","status":"ordered","dayKey":"2026-12-15"}],
        "sendRecords":[],"scope":null}""",
    )

    @Test fun afterTheCutOffEachBookedJobWithUnorderedOrNoLinesWarns() = runTest {
        val rows = answered(engine.materialCutOffWarningRows(material))
        assertEquals(listOf("materials-j1-2026-12-15", "materials-j2-2026-12-15"), rows.ids())
        val c1 = rows[0]
        assertEquals("Material order not placed", (c1["title"] as JsonPrimitive).content)
        assertEquals("Materials for C1 were not fully ordered by the cut-off 16:00 for tomorrow's work (1 line still not ordered).", (c1["message"] as JsonPrimitive).content)
        assertEquals("C1 One", (c1["projectLabel"] as JsonPrimitive).content)
        assertEquals("2026-12-15", (c1["dayKey"] as JsonPrimitive).content)
        assertEquals("materials-j1-2026-12-15", (c1["resolutionKey"] as JsonPrimitive).content)
        assertEquals(1, (c1["unorderedCount"] as JsonPrimitive).content.toInt())
        assertEquals("No materials have been ordered for C2 tomorrow's work (cut-off 16:00).", (rows[1]["message"] as JsonPrimitive).content)
        assertEquals(0, (rows[1]["unorderedCount"] as JsonPrimitive).content.toInt())
    }

    @Test fun anOrderSendRecordCountsTheLineAsOrderedWithoutCase() = runTest {
        val ordered = answered(engine.materialCutOffWarningRows(with(material, "sendRecords" to """[{"requestType":"order","materialIds":["M1"]}]""")))
        assertEquals(listOf("materials-j2-2026-12-15"), ordered.ids())
        // A quote is not an order.
        val quoted = answered(engine.materialCutOffWarningRows(with(material, "sendRecords" to """[{"requestType":"quote","materialIds":["m1"]}]""")))
        assertEquals(listOf("materials-j1-2026-12-15", "materials-j2-2026-12-15"), quoted.ids())
    }

    @Test fun beforeTheCutOffOrWhenSwitchedOffThereAreNoRows() = runTest {
        assertEquals(emptyList<JsonObject>(), answered(engine.materialCutOffWarningRows(with(material, "now" to "\"2026-12-14T15:59:00Z\""))))
        assertEquals(emptyList<JsonObject>(), answered(engine.materialCutOffWarningRows(with(material, "cutOff" to """{"materialOrderCutOff":false}"""))))
    }

    @Test fun aSaturdayWarnsOnlyWhenItsSwitchIsOn() = runTest {
        val friday = with(material, "now" to "\"2026-12-18T17:00:00Z\"", "bookings" to """[{"projectId":"j1","status":"confirmed","dayKey":"2026-12-19"}]""")
        assertEquals(emptyList<JsonObject>(), answered(engine.materialCutOffWarningRows(friday)))
        val on = with(friday, "cutOff" to """{"materialOrderCutOff":true,"materialCutOffHour":16,"materialCutOffMinute":0,"materialCutOffOnSaturday":true,"materialCutOffOnSunday":false}""")
        assertEquals(listOf("materials-j1-2026-12-19"), answered(engine.materialCutOffWarningRows(on)).ids())
    }

    @Test fun aRestrictedViewerSeesOnlyTheirJobs() = runTest {
        val scoped = with(material, "scope" to """{"kind":"jobs","jobIds":["j2"],"personIds":[],"personEmails":[],"unbookedLabour":false}""")
        assertEquals(listOf("materials-j2-2026-12-15"), answered(engine.materialCutOffWarningRows(scoped)).ids())
    }

    // Monday 14 Dec 2026, noon in London.
    private val unverified = json(
        """{"referenceIso":"2026-12-14T12:00:00Z","timeZone":"Europe/London","scope":null,
        "operatives":[{"id":"o1","email":"Ann@X.com","name":"Ann Able","isActive":true},{"id":"o2","email":"bob@x.com","name":"Bob Brown","isActive":true},
          {"id":"o3","email":"cat@x.com","name":"Cat Cole","isActive":true},{"id":"o4","email":"dan@x.com","name":"Dan Dee","isActive":true},
          {"id":"o5","email":"eve@x.com","name":"Eve East","isActive":true},{"id":"o6","email":"fay@x.com","name":"Fay Fox","isActive":false},
          {"id":"o7","email":"gus@x.com","name":"","isActive":true}],
        "people":[
          {"email":"ann@x.com","isActive":true,"passwordSet":false,"createdAtIso":"2026-12-08T09:00:00Z","isOperativeMode":true,"ghost":false},
          {"email":"bob@x.com","isActive":true,"passwordSet":false,"createdAtIso":"2026-12-11T09:00:00Z","isOperativeMode":true,"ghost":false},
          {"email":"cat@x.com","isActive":true,"passwordSet":false,"createdAtIso":"2026-12-01T09:00:00Z","isOperativeMode":true,"ghost":true},
          {"email":"dan@x.com","isActive":true,"passwordSet":true,"createdAtIso":"2026-12-01T09:00:00Z","isOperativeMode":true,"ghost":false},
          {"email":"eve@x.com","isActive":true,"passwordSet":false,"createdAtIso":"2026-12-01T09:00:00Z","isOperativeMode":false,"ghost":false},
          {"email":"fay@x.com","isActive":true,"passwordSet":false,"createdAtIso":"2026-12-01T09:00:00Z","isOperativeMode":true,"ghost":false},
          {"email":"gus@x.com","isActive":true,"passwordSet":false,"createdAtIso":"","isOperativeMode":true,"ghost":false}]}""",
    )

    @Test fun onlyAnOperativeModeAccountWithNoPasswordAfterThreeWorkingDaysIsListed() = runTest {
        // Bob: two working days (Fri, Mon). Cat: a ghost. Dan: has a password. Eve: not operative mode. Fay: inactive row.
        // Gus: no creation time.
        val rows = answered(engine.unverifiedOperativeRows(unverified))
        assertEquals(listOf("unverified-o1"), rows.ids())
        assertEquals(json("""{"id":"unverified-o1","operativeId":"o1","operativeName":"Ann Able","email":"ann@x.com","title":"Unverified operative","message":"Ann Able has not verified their account","severity":"low"}"""), rows[0])
    }

    @Test fun threeWorkingDaysCountTheFirstDay() = runTest {
        val people = """[{"email":"ann@x.com","isActive":true,"passwordSet":false,"createdAtIso":"2026-12-10T09:00:00Z","isOperativeMode":true,"ghost":false}]"""
        assertEquals(listOf("unverified-o1"), answered(engine.unverifiedOperativeRows(with(unverified, "people" to people))).ids())
    }

    @Test fun aRestrictedViewerSeesOnlyPeopleInScope() = runTest {
        val byEmail = with(unverified, "scope" to """{"kind":"jobs","jobIds":[],"personIds":["o9"],"personEmails":["ann@x.com"],"unbookedLabour":false}""")
        assertEquals(listOf("unverified-o1"), answered(engine.unverifiedOperativeRows(byEmail)).ids())
        val nobody = with(unverified, "scope" to """{"kind":"jobs","jobIds":[],"personIds":["o9"],"personEmails":[],"unbookedLabour":false}""")
        assertEquals(emptyList<JsonObject>(), answered(engine.unverifiedOperativeRows(nobody)))
    }
}
