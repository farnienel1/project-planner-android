package us.projectplanner.android.ui.job

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.JobDetailState
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.VariationsPage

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

    /** P32: the Active users tile's number is `jobTileBadges`' own; without an answer it shows none, never 0. */
    @Test fun theActiveUsersTileShowsTheRulebooksNumber() {
        val state = ready(null).copy(tiles = listOf(JobTile.Variations, JobTile.ActiveUsers), badges = mapOf("activeUsers" to 3))
        assertEquals(listOf(null, 3), (JobDetailViewModel.present(state) as JobUi.Ready).tiles.map { it.badge })
        assertNull((JobDetailViewModel.present(state.copy(badges = emptyMap())) as JobUi.Ready).tiles.last().badge)
    }

    /** iOS `countOpenVariations`: the Variations tile's number is `openVariationCount`, and none until it is known. */
    @Test fun theVariationsTileShowsHowManyAreOpen() {
        val state = ready(null).copy(tiles = listOf(JobTile.Variations))
        fun badge(open: Int?) = (JobDetailViewModel.present(state, open) as JobUi.Ready).tiles.single().badge
        assertEquals(2, badge(2))
        assertNull(badge(null))
        val page = VariationsPage(SiteJob.find(emptyList(), "J1", "projects"), allowed = true, trackerEnabled = false, variations = emptyList(), openCount = 2, hours = 0.0, cost = null)
        assertEquals(2, JobDetailViewModel.openVariations(SiteState.Ready(page, offline = false)))
        assertNull("not theirs to see", JobDetailViewModel.openVariations(SiteState.Ready(page.copy(allowed = false), offline = false)))
        assertNull("not read", JobDetailViewModel.openVariations(SiteState.Ready(page.copy(openCount = 0), offline = false, unread = NotRead.WAITING)))
        assertNull(JobDetailViewModel.openVariations(SiteState.Loading))
        assertNull(JobDetailViewModel.openVariations(SiteState.RulesUnavailable))
    }

    /** The iPhone's job page and the website's name the client and the managers to everyone, operatives too. */
    @Test fun anOperativeSeesTheClientAndTheManagers() {
        val job = JsonObject(mapOf("jobNumber" to JsonPrimitive("P1"), "client" to JsonObject(mapOf("name" to JsonPrimitive("Acme")))))
        val ui = JobDetailViewModel.present(ready(null).copy(job = job, operativeMode = true, managerNames = listOf("Mo Manager"))) as JobUi.Ready
        assertEquals("Acme", ui.client)
        assertEquals("Mo Manager", ui.managers)
    }
}
