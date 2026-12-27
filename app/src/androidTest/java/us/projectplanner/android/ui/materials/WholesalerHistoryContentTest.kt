package us.projectplanner.android.ui.materials

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.WholesalerHistoryFilter
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The Wholesalers page's search and town, and a wholesaler's figures, "Recent activity" and quote and order history
 * (parity A51). Words as iOS `WholesalersListContent`, `WholesalerDetailView` and `WholesalerSendHistoryView`.
 */
@RunWith(AndroidJUnit4::class)
class WholesalerHistoryContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val acme = WholesalerUi("w-acme", "Acme", "Electrical", "1 High St, Leeds", "", listOf(ContactUi("c1", "Al", "al@acme.test", true)), city = "Leeds")
    private val order = WholesalerSendUi(
        "s1", isQuote = false, title = "Order · 2 items", summary = "Cable × 2 · Pipe × 1", delivery = "Monday 14 December at 08:00", ago = SentAgo.Days(3),
        sentAt = "5 Dec 2026 at 09:00", job = "J-1 · Site", materialsDay = "7 Dec 2026", sentBy = "Ada Admin",
        lines = listOf(SendLineUi("Cable", "2 Drum"), SendLineUi("Pipe", "1 Length")),
    )
    private val sent = WholesalerActivityUi.Shown(1, SentAgo.Days(3), listOf(order), listOf("J-1 · Site"), listOf("Ada Admin"))

    @Test fun theListShowsTheTownAndSearches() {
        var asked = ""
        rule.setContent {
            WholesalersContent(PageState.Ready(listOf(acme)), onBack = {}, onWholesaler = {}, query = "", onSearch = { asked = it }, totals = WholesalerTotals(7, 12))
        }
        rule.onNodeWithTag("wholesalers.count.value", useUnmergedTree = true).assertTextEquals("7")
        rule.onNodeWithText("Leeds", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("wholesalers.search").performTextInput("lee")
        assertEquals("lee", asked)
    }

    /** Known issue #1678: a search without a match said "No wholesalers yet". The iPhone's words (`ListNotRead`). */
    @Test fun aSearchWithoutAMatchIsNotAnEmptyList() {
        rule.setContent { WholesalersContent(PageState.Ready(emptyList()), onBack = {}, onWholesaler = {}, onAdd = {}, query = "zz", totals = WholesalerTotals(7, 12)) }
        rule.onNodeWithTag("wholesalers.page").performScrollToNode(hasTestTag("wholesalers.noMatch"))
        rule.onNodeWithText("No wholesalers match your search.").assertExists()
        rule.onNodeWithText("Try another word.").assertExists()
        rule.onNodeWithTag("wholesalers.empty").assertDoesNotExist()
    }

    /** Known issue #1678: what was sent to them was not read, so no filter is why there is nothing. */
    @Test fun aHistoryThatWasNotReadIsNotNone() {
        rule.setContent {
            WithSignal(online = false) {
                WholesalerHistoryContent(
                    "Acme", sent, WholesalerHistoryUi(WholesalerHistoryFilter(), PageState.Ready(emptyList(), unread = NotRead.WAITING)), "2026-12-08", onClose = {}, onFilter = {},
                )
            }
        }
        rule.onNodeWithTag("wholesalerHistory.page").performScrollToNode(hasTestTag("wholesalerHistory.notRead"))
        rule.onNodeWithTag("wholesalerHistory.none").assertDoesNotExist()
    }

    @Test fun nothingFoundOffersToAddOne() {
        var added = 0
        rule.setContent { WholesalersContent(PageState.Ready(emptyList()), onBack = {}, onWholesaler = {}, onAdd = { added++ }, query = "zz") }
        rule.onNodeWithText("+ Add Wholesaler").performClick()
        assertEquals(1, added)
    }

    @Test fun aWholesalersFiguresAndRecentActivity() {
        var opened = 0
        rule.setContent { WholesalerContent(PageState.Ready(acme), onBack = {}, activity = sent, onHistory = { opened++ }) }
        rule.onNodeWithTag("wholesaler.headingNote").assertTextEquals("Electrical · Leeds")
        rule.onNodeWithTag("wholesaler.totalOrders.value", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("wholesaler.lastOrder.value", useUnmergedTree = true).assertTextEquals("3 days ago")
        rule.onNodeWithTag("wholesaler.history").performClick()
        assertEquals(1, opened)
        rule.onNodeWithTag("wholesaler.page").performScrollToNode(hasTestTag("wholesaler.recent.s1"))
        rule.onNodeWithText("Required Monday 14 December at 08:00", useUnmergedTree = true).assertExists()
    }

    /** The three figures at the top: none of their words is split or cut, at the largest text on a small phone either. */
    @Test fun theFiguresAreWholeUnderEachCondition() {
        rule.showUnderEachCondition(content = { WholesalerContent(PageState.Ready(acme), onBack = {}, activity = sent) }) {
            for (stat in listOf("totalOrders", "contacts", "lastOrder")) rule.assertTextsNotCut("wholesaler.$stat")
        }
    }

    /** Someone who may not read the sends sees no figures of them; no answer from the rulebook says so and can be tried again. */
    @Test fun noFiguresWithoutAccessOrRules() {
        var shown by mutableStateOf<WholesalerActivityUi>(WholesalerActivityUi.Hidden)
        var retried = 0
        rule.setContent { WholesalerContent(PageState.Ready(acme), onBack = {}, activity = shown, onRetryActivity = { retried++ }) }
        rule.onNodeWithTag("wholesaler.totalOrders").assertDoesNotExist()
        rule.onNodeWithTag("wholesaler.history").assertDoesNotExist()
        rule.runOnIdle { shown = WholesalerActivityUi.RulesUnavailable }
        rule.onNodeWithTag("wholesaler.totalOrders.value", useUnmergedTree = true).assertTextEquals("—")
        rule.onNodeWithTag("wholesaler.activity.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("wholesaler.activity.retry").performClick()
        assertEquals(1, retried)
    }

    /** Nothing held and the server has not said so: "—", never a 0 that may be wrong. */
    @Test fun ordersNotReadYetAreNotCountedAsNone() {
        rule.setContent { WholesalerContent(PageState.Ready(acme), onBack = {}, activity = WholesalerActivityUi.Shown(null, null, emptyList(), emptyList(), emptyList())) }
        rule.onNodeWithTag("wholesaler.totalOrders.value", useUnmergedTree = true).assertTextEquals("—")
        rule.onNodeWithTag("wholesaler.lastOrder.value", useUnmergedTree = true).assertTextEquals("—")
        rule.onNodeWithTag("wholesaler.recent").assertDoesNotExist()
    }

    @Test fun theHistoryFiltersAndOpens() {
        var filter by mutableStateOf(WholesalerHistoryFilter("order"))
        rule.setContent {
            WholesalerHistoryContent("Acme", sent, WholesalerHistoryUi(filter, PageState.Ready(if (filter.requestType == "order") listOf(order) else emptyList())), "2026-12-08", onClose = {}, onFilter = { filter = it })
        }
        rule.onNodeWithTag("wholesalerHistory.clear").assertDoesNotExist()
        rule.onNodeWithTag("wholesalerHistory.job").performClick()
        rule.onNodeWithTag("wholesalerHistory.job.0").performClick()
        assertEquals("J-1 · Site", filter.job)
        rule.onNodeWithTag("wholesalerHistory.byDay").performClick()
        assertEquals("2026-12-08", filter.dayKey)
        rule.onNodeWithTag("wholesalerHistory.clear").performClick()
        assertEquals(WholesalerHistoryFilter("order"), filter)
        rule.onNodeWithTag("wholesalerHistory.page").performScrollToNode(hasTestTag("wholesalerHistory.send.s1"))
        rule.onNodeWithTag("wholesalerHistory.send.s1.names", useUnmergedTree = true).assertTextEquals("Cable · Pipe")
        rule.onNodeWithTag("wholesalerHistory.send.s1").performClick()
        rule.onNodeWithTag("wholesalerHistory.send.s1.line.0", useUnmergedTree = true).assertTextEquals("· Cable — 2 Drum")
        rule.onNodeWithTag("wholesalerHistory.page").performScrollToNode(hasTestTag("wholesalerHistory.type.quote"))
        rule.onNodeWithTag("wholesalerHistory.type.quote").performClick()
        rule.onNodeWithText("No quotes match your filters").assertExists()
    }

    @Test fun theWholesalersPagesUnderEachPhoneCondition() {
        var history by mutableStateOf(false)
        rule.showUnderEachCondition(content = {
            if (history) {
                WholesalerHistoryContent("Acme", sent, WholesalerHistoryUi(WholesalerHistoryFilter("order", dayKey = "2026-12-08"), PageState.Ready(listOf(order))), "2026-12-08", onClose = {}, onFilter = {})
            } else {
                WholesalerContent(PageState.Ready(acme), onBack = {}, activity = sent)
            }
        }) {
            rule.runOnIdle { history = false }
            rule.onNodeWithTag("wholesaler.page").performScrollToNode(hasTestTag("wholesaler.history"))
            rule.onNodeWithTag("wholesaler.history").assertUsable()
            rule.onNodeWithTag("wholesaler.page").performScrollToNode(hasTestTag("wholesaler.recent.s1"))
            rule.onNodeWithTag("wholesaler.recent.s1").assertExists()
            rule.runOnIdle { history = true }
            rule.onNodeWithTag("wholesalerHistory.close").assertUsable()
            listOf("job", "orderedBy", "byDay", "day", "clear").forEach { part ->
                rule.onNodeWithTag("wholesalerHistory.page").performScrollToNode(hasTestTag("wholesalerHistory.$part"))
                rule.onNodeWithTag("wholesalerHistory.$part").assertUsable()
            }
            rule.onNodeWithTag("wholesalerHistory.page").performScrollToNode(hasTestTag("wholesalerHistory.send.s1"))
            rule.onNodeWithTag("wholesalerHistory.send.s1").assertUsable()
        }
    }
}
