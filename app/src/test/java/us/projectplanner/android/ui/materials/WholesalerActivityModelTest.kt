package us.projectplanner.android.ui.materials

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.SentMoment
import us.projectplanner.android.data.WholesalerSend
import us.projectplanner.android.data.WholesalerSends
import us.projectplanner.android.data.WholesalerSendsAccess

/** A wholesaler's figures and the history's menus from what was read (parity A51). */
class WholesalerActivityModelTest {
    private val now = 1_797_811_200_000
    private val send = WholesalerSend(
        record = JsonObject(mapOf("id" to JsonPrimitive("s1"), "requestType" to JsonPrimitive("order"), "sentBy" to JsonPrimitive("Ada Admin"))),
        sent = SentMoment(now - 3 * 86_400_000L, "2026-12-18", 3), title = "Order · 1 item", summary = "Cable × 2", delivery = "",
        materialsDayKey = "2026-12-18", lineTexts = emptyList(), job = "J-1 · Mill",
    )
    private val none = WholesalerSends(0, null, emptyList(), emptyList(), jobs = listOf("J-1 · Mill", "J-2 · Yard"), senders = listOf("Ada Admin", "Mia Manager"))
    private val one = none.copy(totalOrders = 1, lastOrder = send.sent, recent = listOf(send), history = listOf(send))

    private fun shown(sends: WholesalerSends, fromCache: Boolean = false, failedSources: Int = 0) =
        wholesalerActivityUi(ReadState.Ready(WholesalerSendsAccess.Allowed(sends), fromCache, failedSources), "Europe/London", now) as WholesalerActivityUi.Shown

    /** Before, a read that failed and a phone's empty copy both showed "Total orders 0". */
    @Test fun nothingHeldIsNoneOnlyWhenTheServerSaidSo() {
        assertEquals(0, shown(none).totalOrders)
        assertNull("the read failed", shown(none, failedSources = 1).totalOrders)
        assertNull("only this phone's copy", shown(none, fromCache = true).totalOrders)
    }

    @Test fun whatIsHeldIsShownAlsoOffline() {
        for (state in listOf(shown(one), shown(one, fromCache = true), shown(one, failedSources = 1))) {
            assertEquals(1, state.totalOrders)
            assertEquals(SentAgo.Days(3), state.lastOrder)
            assertEquals(listOf("s1"), state.recent.map { it.id })
        }
    }

    @Test fun theMenusAreEveryJobAndEverybodyWhoMayOrder() {
        assertEquals(none.jobs, shown(one).jobs)
        assertEquals(none.senders, shown(one).senders)
    }
}
