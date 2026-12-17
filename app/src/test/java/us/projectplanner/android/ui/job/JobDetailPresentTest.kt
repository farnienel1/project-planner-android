package us.projectplanner.android.ui.job

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.JobDetailState

/** Known issue #44: the Location page's Maps buttons open the rulebook's link (`openMapsForProject`) and no other. */
class JobDetailPresentTest {
    private fun ready(mapsUrl: String?) = JobDetailState.Ready(
        job = JsonObject(mapOf("jobNumber" to JsonPrimitive("P1"), "siteAddress" to JsonPrimitive("TBC"))),
        collection = "projects",
        status = "active",
        typeLabel = null,
        tiles = emptyList(),
        badges = emptyMap(),
        managerNames = emptyList(),
        progress = 0,
        deadline = JsonObject(emptyMap()),
        operativeMode = false,
        mapsUrl = mapsUrl,
        siteAddress = "TBC",
        fromCache = false,
        failedSources = 0,
    )

    @Test fun theMapsLinkIsTheRulebooks() {
        val pin = "https://www.google.com/maps?q=51.4975,-0.1612"
        assertEquals(pin, (JobDetailViewModel.present(ready(pin)) as JobUi.Ready).mapsUrl)
    }

    @Test fun noLinkHidesTheButtonsButKeepsTheAddress() {
        val ui = JobDetailViewModel.present(ready(null)) as JobUi.Ready
        assertNull(ui.mapsUrl)
        assertEquals("TBC", ui.location)
    }
}
