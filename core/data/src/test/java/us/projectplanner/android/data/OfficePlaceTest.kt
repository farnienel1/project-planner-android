package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/** Where a map opens: the office's own pin, else the capital of the company's country (`companyMapCentre`), as iOS `resolveDefaultCenter`. */
class OfficePlaceTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private class Listener(private val organisation: JsonObject?) : PlannedListener {
        private fun rows(vararg rows: StoredDocument) = flowOf(PlannedRows(rows.toList(), fromCache = false, failedSources = 0))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = rows()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = rows()
        override fun listenDocument(path: String): Flow<PlannedRows> = rows()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> =
            if (organisation == null) rows() else rows(StoredDocument("org1", organisation))
    }

    private val answers = mapOf<String, (JsonArray) -> JsonElement>(
        "parseCompanyDetails" to { a -> a[0] },
        "siteMapPlacement" to { a ->
            val lat = a[0].jsonObject["latitude"]
            if (lat.toString() == "null" || lat.toString() == "0") json("""{"kind":"noAddress"}""") else JsonObject(json("""{"kind":"stored"}""") + ("coordinates" to a[0]))
        },
        "companyMapCentre" to { a ->
            assertEquals("nothing is looked up", "null", a[0].jsonObject["geocoded"].toString())
            json(if (a[0].jsonObject.text("countryCode") == "AE") """{"latitude":24.45,"longitude":54.38}""" else """{"latitude":51.5,"longitude":-0.1}""")
        },
    )

    private suspend fun place(organisation: String?, rules: Map<String, (JsonArray) -> JsonElement> = answers): OfficePlace? {
        val session = Session("u1", null, "org1", "TEST", "UTC", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        return officePlace(CannedEngine(rules), Listener(organisation?.let(::json)), session).toList().single()
    }

    @Test fun theOfficesOwnPinComesFirst() = runTest {
        assertEquals(OfficePlace(MapPoint(25.2, 55.3), saved = true), place("""{"countryCode":"AE","defaultLatitude":25.2,"defaultLongitude":55.3}"""))
    }

    /** Fails without the fix: the map of a company in Dubai opened on London. */
    @Test fun withNoPinTheMapOpensOnTheCountrysCapital() = runTest {
        assertEquals(OfficePlace(MapPoint(24.45, 54.38), saved = false), place("""{"countryCode":"AE"}"""))
        assertEquals("0, 0 is not a pin", OfficePlace(MapPoint(24.45, 54.38), saved = false), place("""{"countryCode":"AE","defaultLatitude":0,"defaultLongitude":0}"""))
    }

    @Test fun withoutTheCompanyOrAnAnswerThereIsNone() = runTest {
        assertEquals(null, place(null))
        assertEquals(null, place("""{"countryCode":"AE"}""", answers - "companyMapCentre"))
    }
}
