package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The site map's placement wrappers (SiteRules.kt, RULEBOOK §21) against the real packed rulebook. Inputs and expected
 * values are web's own (`lib/canonical/siteMapPlacement.test.ts`).
 */
@RunWith(AndroidJUnit4::class)
class SiteMapPlacementRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val point = MapPoint(51.49, -0.16)

    private suspend fun place(job: String, lookup: PostcodeAnswer? = null): SiteMapPlacement {
        val row = objOf(job)
        val postcode = answered(engine.siteMapPostcodeEach(listOf(row))).single().value
        return answered(engine.siteMapPlacementEach(listOf(SiteMapSite(row, postcode, lookup)))).single()
    }

    @Test fun postcodesAreFoundInAnyCaseOrSpacing() = runTest {
        val jobs = listOf(
            """{"postcode":"Sw1x 9Hr"}""", """{"postcode":"SW1 X9HR"}""",
            """{"siteAddress":"45 Ludgate Hill, EC4M 7JU, Da, DAS"}""", """{"addressLine1":"1"}""",
        ).map(::objOf)
        assertEquals(listOf("SW1X 9HR", "SW1X 9HR", "EC4M 7JU", null), answered(engine.siteMapPostcodeEach(jobs)).map { it.value })
        assertEquals(emptyList<Answered<String>>(), engine.siteMapPostcodeEach(emptyList()))
    }

    @Test fun aStoredPinWinsThenCoordinatesInTheAddressThenThePostcode() = runTest {
        assertEquals(
            SiteMapPlacement("stored", MapPoint(51.5, -0.1), null),
            place("""{"latitude":51.5,"longitude":-0.1,"postcode":"W1F 9QY"}""", PostcodeAnswer.Found(MapPoint(1.0, 1.0))),
        )
        assertEquals(SiteMapPlacement("addressCoordinates", MapPoint(51.51278, -0.13805), null), place("""{"siteAddress":"51.51278, -0.13805"}"""))
        assertEquals(SiteMapPlacement("postcode", point, "SW1X 9HR"), place("""{"postcode":"Sw1x 9Hr"}""", PostcodeAnswer.Found(point)))
        assertEquals(SiteMapPlacement("pending", null, "SW1X 9HR"), place("""{"postcode":"Sw1x 9Hr"}"""))
        // 0, 0 is not a pin.
        assertEquals("noAddress", place("""{"latitude":0,"longitude":0}""").kind)
    }

    @Test fun theUnplacedAreListedWithTheReason() = runTest {
        val placements = listOf(
            place("""{"postcode":"SW1X 9HR"}""", PostcodeAnswer.NotFound),
            place("""{"postcode":"W1F 9QY"}""", PostcodeAnswer.Failed),
            place("""{"addressLine1":"1","addressLine2":"ccx","townCity":"vvv","postcode":"CCC"}"""),
            place("{}"),
            place("""{"postcode":"SW1X 9HR"}"""),
        )
        assertEquals(listOf("postcodeNotFound", "lookupFailed", "noPostcode", "noAddress", "pending"), placements.map { it.kind })
        assertEquals(listOf(true, true, true, true, false), engine.siteMapPlacementUnplacedEach(placements))
        assertEquals(
            listOf("Postcode SW1X 9HR not found", "Couldn’t reach the postcode lookup — retry", "No postcode in the address", "No address"),
            engine.siteMapUnplacedReasonEach(placements.take(4)),
        )
    }

    @Test fun completedJobsShowWithTheToggleOrWhenBooked() = runTest {
        val active = objOf("""{"id":"a","startDayKey":"2026-11-01","endDayKey":"2026-12-01"}""")
        val upcoming = objOf("""{"id":"u","startDayKey":"2026-12-10","endDayKey":"2026-12-20"}""")
        val completed = objOf("""{"id":"c","startDayKey":"2026-10-01","endDayKey":"2026-11-01"}""")
        val inactive = objOf("""{"id":"i","isLive":false,"startDayKey":"2026-11-01","endDayKey":"2026-12-01"}""")
        val jobs = listOf(active to false, upcoming to false, completed to false, completed to true, inactive to true)
        assertEquals(listOf(true, true, false, true, false), engine.siteMapJobShownEach(jobs, includeCompleted = false, dayKey = "2026-11-24", timeZone = zone))
        assertEquals(listOf(true, true, true, true, false), engine.siteMapJobShownEach(jobs, includeCompleted = true, dayKey = "2026-11-24", timeZone = zone))
    }

    @Test fun theLineCountsWhatCouldNotBePlaced() = runTest {
        assertEquals(Answered(null), engine.siteMapUnplacedText(0, 0))
        assertEquals(Answered("1 job could not be placed on the map."), engine.siteMapUnplacedText(1, 0))
        assertEquals(
            Answered("1 job could not be placed on the map. 1 job is waiting for the postcode lookup — retry."),
            engine.siteMapUnplacedText(1, 1),
        )
    }

    @Test fun thePostcodeAnswersAreRead() = runTest {
        val body = objOf(
            """{"status":200,"result":[{"query":"sw1x 9hr","result":{"latitude":51.49,"longitude":-0.16}},{"query":"ZZ1 1ZZ","result":null},{"query":7}]}""",
        )
        assertEquals(mapOf("SW1X 9HR" to PostcodeAnswer.Found(point), "ZZ1 1ZZ" to PostcodeAnswer.NotFound), engine.parsePostcodesIoBulk(body))
        assertEquals(emptyMap<String, PostcodeAnswer>(), engine.parsePostcodesIoBulk(JsonNull))
        assertEquals("https://api.postcodes.io/postcodes", engine.postcodesIoBulkUrl())
        assertEquals(100, engine.postcodesIoBulkLimit())
    }
}
