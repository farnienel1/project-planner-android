package us.projectplanner.android.ui.materials

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.MaterialLineInput
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.MaterialCatalogueCounts
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertBeside
import us.projectplanner.android.ui.assertLiftedTile
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsMatchIosLimit
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.showAtNormalTextOn
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.theme.PPFamily

@RunWith(AndroidJUnit4::class)
class MaterialsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val days = (7..13).map { d ->
        val key = "2026-12-%02d".format(d)
        MaterialsDayChip(key, listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[d - 7], "$d", selected = d == 8, hasLines = d == 8 || d == 10)
    }
    private val draft = MaterialLineUi(
        id = "m1", name = "Twin & Earth 2.5mm", brand = "Prysmian", code = "TE25", size = "", category = "", hasLink = false, fromCatalogue = true,
        quantity = "2no 50m drums", status = "draft", statusLabel = "Draft", who = "Ada Admin", sent = null,
    )
    private val ordered = draft.copy(id = "m2", name = "Back box", brand = "", code = "", fromCatalogue = false, status = "ordered", statusLabel = "Ordered", sent = SentAgo.Days(5))

    private fun ready(lines: List<MaterialLineUi> = listOf(draft, ordered), operative: Boolean = false, history: Boolean = true) = PageState.Ready(
        JobMaterialsUi(
            weekTitle = "7 – 13 Dec 2026", weekCount = 3, days = days, selectedDayMonth = "8 Dec", selectedMedium = "8 Dec 2026",
            lines = lines, canViewHistory = history, operativeMode = operative,
        ),
    )

    private val weeks = mutableListOf<Int>()
    private val picked = mutableListOf<Int>()
    private var historyOpened = 0

    private fun show(ui: PageState<JobMaterialsUi>) = rule.setContent {
        JobMaterialsContent(ui, onBack = {}, onWeek = { weeks += it }, onDay = { picked += it }, onHistory = { historyOpened++ })
    }

    @Test fun oneItemIsNotOneItems() {
        show(PageState.Ready(ready(lines = listOf(draft)).value.copy(weekCount = 1)))
        rule.onNodeWithTag("materials.week.count").assertTextEquals("1 item this week")
        rule.onNodeWithTag("materials.dayTitle").assertTextEquals("8 Dec · 1 item")
    }

    @Test fun theWeekStripAndTheDaysLines() {
        show(ready())
        rule.onNodeWithTag("materials.title").assertTextEquals("Materials")
        rule.onNodeWithTag("materials.week.title").assertTextEquals("7 – 13 Dec 2026")
        rule.onNodeWithTag("materials.week.count").assertTextEquals("3 items this week")
        rule.onNodeWithTag("materials.day.2026-12-10.dot", useUnmergedTree = true).assertExists().assertContentDescriptionEquals("Has materials")
        rule.onNodeWithTag("materials.day.2026-12-08.dot", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("materials.dayTitle").assertTextEquals("8 Dec · 2 items")
        rule.onNodeWithTag("materials.line.m1.quantity").assertTextEquals("2no 50m drums")
        rule.onNodeWithTag("materials.line.m1.subtitle").assertTextEquals("Prysmian · TE25")
        rule.onNodeWithTag("materials.line.m1.status").assertTextEquals("DRAFT")
        rule.onNodeWithTag("materials.line.m1.meta").assertTextEquals("Not yet sent")
        rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.line.m2"))
        rule.onNodeWithTag("materials.line.m2.status").assertTextEquals("ORDERED")
        rule.onNodeWithTag("materials.line.m2.meta").assertTextEquals("Ada Admin · 5 days ago")
        rule.onNodeWithTag("materials.line.m2.subtitle").assertTextEquals("Custom item · no catalogue match")
    }

    @Test fun theArrowsMoveTheWeekAndADayIsChosen() {
        show(ready())
        rule.onNodeWithTag("materials.week.next").performClick()
        rule.onNodeWithTag("materials.week.previous").performClick()
        rule.onNodeWithTag("materials.day.2026-12-10").performClick()
        assertEquals(listOf(1, -1), weeks)
        assertEquals(listOf(3), picked)
    }

    /** #240: in operative mode a person edits and deletes their own lines, and nobody else's. */
    @Test fun anOperativeChangesOnlyTheirOwnLines() {
        val edited = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        fun opened(id: String) = MaterialLineOpened(id, MaterialLineInput(name = "Glue", dayKey = "2026-12-08", quantity = "1"), null, null)
        val ui = ready(lines = listOf(draft.copy(mayManage = true, opened = opened("m1")), ordered.copy(mayManage = false, opened = opened("m2"))), operative = true)
        rule.setContent {
            JobMaterialsContent(ui, onBack = {}, onWeek = {}, onDay = {}, onHistory = {}, onEdit = { edited += it.id }, onDelete = { id, name -> deleted += "$id $name" })
        }
        rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.line.m1"))
        rule.onNodeWithTag("materials.line.m1").performClick()
        rule.onNodeWithTag("materials.line.m1").performTouchInput { longClick() }
        rule.onNodeWithTag("materials.line.m1.delete").performClick()
        rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.line.m2"))
        rule.onNodeWithTag("materials.line.m2").assertHasNoClickAction()
        assertEquals(listOf("m1"), edited)
        assertEquals("the line and its name", listOf("m1 Twin & Earth 2.5mm"), deleted)
    }

    /** iOS `MaterialsDraftSendBanner`: under the lines or the empty day, opening the Send list of the day it names. */
    @Test fun aDraftReadyToSendOpensItsDay() {
        var ui by mutableStateOf(ready(lines = emptyList()).value.copy(draftDay = "2026-12-10", draftLineIds = listOf("m3", "m4"), cutOff = "16:00"))
        val opened = mutableListOf<Pair<String, List<String>>>()
        rule.setContent { JobMaterialsContent(PageState.Ready(ui), onBack = {}, onWeek = {}, onDay = {}, onHistory = {}, onSendDraft = { day, lines -> opened += day to lines }) }
        rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.draftBanner"))
        rule.onNodeWithText("Draft ready to send", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("materials.draftBanner.cutOff", useUnmergedTree = true).assertTextEquals("Cut-off 16:00 today")
        rule.onNodeWithTag("materials.draftBanner").performClick()
        assertEquals("its day, with only its drafts", listOf("2026-12-10" to listOf("m3", "m4")), opened)
        rule.runOnIdle { ui = ui.copy(cutOff = null) }
        rule.onNodeWithTag("materials.draftBanner.cutOff", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle { ui = ui.copy(draftDay = null) }
        rule.onNodeWithTag("materials.draftBanner").assertDoesNotExist()
    }

    /** RULEBOOK §28 (1.187.0): a line with no day at all is under "No date" below the day's lines, and is opened from there. */
    @Test fun linesWithNoDayAreUnderNoDate() {
        val edited = mutableListOf<String>()
        val undated = draft.copy(id = "m9", name = "Glue", mayManage = true, opened = MaterialLineOpened("m9", MaterialLineInput(name = "Glue", dayKey = "", quantity = "1"), null, null))
        var ui by mutableStateOf(ready().value.copy(noDateLines = listOf(undated), noDateText = "No date"))
        rule.setContent { JobMaterialsContent(PageState.Ready(ui), onBack = {}, onWeek = {}, onDay = {}, onHistory = {}, onEdit = { edited += it.id }) }
        rule.onNodeWithTag("materials.dayTitle").assertTextEquals("8 Dec · 2 items")
        rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.noDate"))
        rule.onNodeWithText("No date").assertIsDisplayed()
        rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.line.m9"))
        rule.onNodeWithTag("materials.line.m9").performClick()
        assertEquals(listOf("m9"), edited)
        // A day with nothing keeps its own words, with the line below them.
        rule.runOnIdle { ui = ui.copy(lines = emptyList()) }
        rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.empty"))
        rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.line.m9"))
        rule.runOnIdle { ui = ui.copy(noDateLines = emptyList(), noDateText = "") }
        rule.onNodeWithTag("materials.noDate").assertDoesNotExist()
    }

    @Test fun theHistoryButtonOnlyWhenTheRulebookAllows() {
        show(ready(history = false))
        rule.onNodeWithTag("materials.history").assertDoesNotExist()
    }

    @Test fun theHistoryButtonOpensTheHistory() {
        show(ready())
        rule.onNodeWithTag("materials.history").performClick()
        assertEquals(1, historyOpened)
    }

    @Test fun anEmptyDayForStaffAndForAnOperative() {
        show(ready(lines = emptyList()))
        rule.onNodeWithText("No materials for 8 Dec 2026").assertIsDisplayed()
        rule.onNodeWithText("Add what you need delivered on this day.").assertIsDisplayed()
    }

    /** Known issue #1221: "No materials for this day" stood here for a job this phone had never opened, without a signal. */
    @Test fun materialsThatWereNotReadAreNotNone() {
        val none = ready(lines = emptyList()).copy(unread = NotRead.WAITING)
        rule.setContent { WithSignal(online = false) { JobMaterialsContent(none, onBack = {}, onWeek = {}, onDay = {}, onHistory = {}) } }
        rule.onNodeWithTag("materials.notRead").assertIsDisplayed()
        rule.onNodeWithTag("materials.notRead.title").assertTextEquals("Couldn’t load materials")
        rule.onNodeWithTag("materials.empty").assertDoesNotExist()
        rule.onNodeWithTag("materials.week.count").assertDoesNotExist()
        rule.onNodeWithText("0 items", substring = true).assertDoesNotExist()
    }

    @Test fun wholesalersThatWereNotReadAreNotNone() {
        rule.setContent { WithSignal(online = false) { WholesalersContent(PageState.Ready(emptyList(), unread = NotRead.WAITING), onBack = {}, onWholesaler = {}) } }
        rule.onNodeWithTag("wholesalers.notRead").assertIsDisplayed()
        rule.onNodeWithTag("wholesalers.notRead.title").assertTextEquals("Couldn’t load wholesalers")
        rule.onNodeWithTag("wholesalers.empty").assertDoesNotExist()
        rule.onNodeWithTag("wholesalers.count").assertDoesNotExist()
    }

    @Test fun anEmptyDayForAnOperative() {
        show(ready(lines = emptyList(), operative = true))
        rule.onNodeWithTag("materials.empty").assertTextEquals("No materials for this day")
    }

    @Test fun noRulesSaysSo() {
        show(PageState.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    /** The pull indicator's spinner (Material's indeterminate progress); the page itself has none once ready. */
    private val spinner = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)

    /**
     * iOS `MaterialsView` `.refreshable` (:63): a pull starts one refresh, the indicator spins while it runs and goes
     * when it is done, and the day's lines stay on screen throughout (iOS keeps the list, also when the load fails).
     */
    private fun pullShowsTheIndicatorUntilDone(largeFont: Boolean) {
        var pulls = 0
        var refreshing by mutableStateOf(false)
        rule.setContent {
            val page: @Composable () -> Unit = {
                JobMaterialsContent(
                    ready(), onBack = {}, onWeek = {}, onDay = {}, onHistory = {},
                    refresh = PageRefresh(refreshing) { pulls++; refreshing = true },
                )
            }
            if (largeFont) SmallPhoneLargeFont(page) else page()
        }
        rule.onNodeWithTag("materials.refreshable").assertExists()
        rule.onAllNodes(spinner, useUnmergedTree = true).assertCountEquals(0)

        rule.onNodeWithTag("materials.page").performTouchInput { swipeDown(startY = top + 10f, endY = bottom, durationMillis = 600) }
        rule.waitForIdle()
        assertEquals(1, pulls)
        rule.onAllNodes(spinner, useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithTag("materials.dayTitle").assertExists()

        refreshing = false
        rule.waitForIdle()
        rule.onAllNodes(spinner, useUnmergedTree = true).assertCountEquals(0)
        rule.onNodeWithTag("materials.dayTitle").assertExists()
        assertEquals(1, pulls)
    }

    @Test fun aPullRefreshesAndTheIndicatorShowsUntilDone() = pullShowsTheIndicatorUntilDone(largeFont = false)

    /** The same on a small phone at twice the font size. */
    @Test fun aPullRefreshesOnASmallPhoneWithLargeText() = pullShowsTheIndicatorUntilDone(largeFont = true)

    /** The page given no refresh (tests, and before this change) has no pull. */
    @Test fun withoutARefreshThereIsNoPull() {
        show(ready())
        rule.onNodeWithTag("materials.refreshable").assertDoesNotExist()
    }

    /** iOS `MaterialsOrderHistorySheet` with nothing sent: the big lifted clock over the words (MaterialsProjectListUI.swift:452). */
    @Test fun anEmptyHistoryHasTheIphonesTile() {
        rule.setContent { JobMaterialHistoryContent(PageState.Ready(MaterialHistoryUi(true, emptyList())), onBack = {}) }
        rule.assertLiftedTile("materialsHistory.empty", PPFamily.Plan, on = PPInk.Card)
    }

    /** iOS's "Could not load history" (MaterialsProjectListUI.swift:436–450), never "No quotes or orders" after a read that failed. */
    @Test fun aHistoryThatCouldNotLoadSaysSo() {
        var ui by mutableStateOf<PageState<MaterialHistoryUi>>(PageState.Ready(MaterialHistoryUi(true, emptyList()), offline = true))
        rule.setContent { JobMaterialHistoryContent(ui, onBack = {}) }
        rule.assertLiftedTile("materialsHistory.failed", PPFamily.Alert, on = PPInk.Card)
        rule.onNodeWithText("Could not load history").assertIsDisplayed()
        rule.onNodeWithTag("materialsHistory.empty").assertDoesNotExist()
        rule.runOnIdle { ui = PageState.Ready(MaterialHistoryUi(true, emptyList())) }
        rule.onNodeWithTag("materialsHistory.failed").assertDoesNotExist()
        rule.onNodeWithTag("materialsHistory.empty").assertExists()
    }

    @Test fun theHistoryListsSendsAndOpensOne() {
        val send = MaterialSendUi(
            id = "s1", isQuote = false, sentAt = "5 Dec 2026 at 09:00", itemCount = 1, sentBy = "Ada Admin",
            recipients = listOf(RecipientUi("Sam", "sam@cef.test", "CEF"), RecipientUi("Tia", "tia@x.test", null), RecipientUi("Uma", "uma@x.test", null)),
            lines = listOf(SendLineUi("Twin & Earth", "2no 50m drums")), delivery = "Monday 14 December at 08:00",
        )
        rule.setContent { JobMaterialHistoryContent(PageState.Ready(MaterialHistoryUi(true, listOf(send))), onBack = {}) }
        rule.onNodeWithTag("materialsHistory.send.s1.required", useUnmergedTree = true).assertTextEquals("Required Monday 14 December at 08:00")
        rule.onNodeWithTag("materialsHistory.title").assertTextEquals("Quote & order history")
        rule.onNodeWithTag("materialsHistory.send.s1.kind", useUnmergedTree = true).assertTextEquals("ORDER")
        rule.onNodeWithText("1 item · sent by Ada Admin", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("materialsHistory.send.s1.to", useUnmergedTree = true).assertTextEquals("To: Sam (CEF), Tia +1 more")
        rule.onNodeWithTag("materialsHistory.send.s1.toggle").performClick()
        rule.onNodeWithText("MATERIALS ON THIS ORDER").assertIsDisplayed()
        rule.onNodeWithText("2no 50m drums", useUnmergedTree = true).assertExists()
    }

    /** Long names on a closed card end in "…", as SwiftUI's `lineLimit(2)`: never cut with nothing to say so. */
    @Test fun longNamesOnAClosedHistoryCardEndInDots() {
        val long = "A very long name that goes on and on and does not fit on one line of any phone"
        val send = MaterialSendUi(
            id = "s1", isQuote = false, sentAt = "5 Dec 2026 at 09:00", itemCount = 2, sentBy = "Ada Admin",
            recipients = listOf(RecipientUi(long, "sam@cef.test", long), RecipientUi(long, "tia@x.test", null)),
            lines = listOf(SendLineUi(long, "2no 50m drums"), SendLineUi(long, "3no")), delivery = "",
        )
        rule.setContent { JobMaterialHistoryContent(PageState.Ready(MaterialHistoryUi(true, listOf(send))), onBack = {}) }
        rule.onNodeWithTag("materialsHistory.send.s1.to", useUnmergedTree = true).assertTextMatchesIosLimit(2, ellipsis = true)
        rule.onNodeWithTag("materialsHistory.send.s1.names", useUnmergedTree = true).assertTextMatchesIosLimit(2, ellipsis = true)
    }

    @Test fun aHistoryTheRoleMayNotSee() {
        rule.setContent { JobMaterialHistoryContent(PageState.Ready(MaterialHistoryUi(false, emptyList())), onBack = {}) }
        rule.onNodeWithTag("materialsHistory.notAvailable").assertTextEquals("Quote & order history isn't available for your role.")
    }

    @Test fun whenALineWasSentIsWordedFromTheRulebooksDayCount() {
        val sent = Instant.parse("2026-12-08T09:00:00Z").toEpochMilli()
        assertEquals(SentAgo.Minutes(30), MaterialsFormat.sentAgo(sent, sent + 30 * 60_000L, "2026-12-08", 0))
        assertEquals(SentAgo.Hours(3), MaterialsFormat.sentAgo(sent, sent + 200 * 60_000L, "2026-12-08", 0))
        assertEquals(SentAgo.Yesterday, MaterialsFormat.sentAgo(sent, sent + 2 * 3_600_000L, "2026-12-08", 1))
        assertEquals(SentAgo.Days(6), MaterialsFormat.sentAgo(sent, sent, "2026-12-02", 6))
        assertEquals(SentAgo.On("1 Dec 2026"), MaterialsFormat.sentAgo(sent, sent, "2026-12-01", 7))
        rule.setContent {
            Text(
                listOf(SentAgo.Minutes(0), SentAgo.Minutes(5), SentAgo.Hours(2), SentAgo.Yesterday, SentAgo.Days(3), SentAgo.On("1 Dec 2026"))
                    .map { sentText(it) }.joinToString("|"),
                modifier = Modifier.testTag("sent"),
            )
        }
        rule.onNodeWithTag("sent").assertTextEquals("now|5 min ago|2 hr ago|Yesterday|3 days ago|1 Dec 2026")
    }

    @Test fun anEmptyHistory() {
        rule.setContent { JobMaterialHistoryContent(PageState.Ready(MaterialHistoryUi(true, emptyList())), onBack = {}) }
        rule.onNodeWithText("No quotes or orders for this job yet").assertIsDisplayed()
    }

    private val twin = CatalogueRowUi("c-twin", "Twin & Earth 2.5mm", "Prysmian", "TE25", "Drum", "50m", "", "Electrical", "2 Nov 2026", "Ada Admin")
    private val socket = CatalogueRowUi("c-socket", "Socket", "N/A", null, "Each", "", "", "Other", null, "")

    @Test fun theCatalogueOpensACategoryAndAnItem() {
        val opened = mutableListOf<String>()
        val ui = PageState.Ready(CatalogueUi(2, listOf(CatalogueGroupUi("Electrical", listOf(twin)), CatalogueGroupUi("Other", listOf(socket))), null))
        rule.setContent { MaterialCatalogueContent(ui, "", onBack = {}, onSearch = {}, onItem = { opened += it }) }
        rule.onNodeWithTag("catalogue.count").assertTextEquals("2")
        rule.onNodeWithTag("catalogue.row.c-twin").assertDoesNotExist()
        rule.onNodeWithTag("catalogue.group.Electrical").performClick()
        rule.onNodeWithTag("catalogue.row.c-twin.unit", useUnmergedTree = true).assertTextEquals("Drum · 50m in one")
        rule.onNodeWithTag("catalogue.row.c-twin").performClick()
        assertEquals(listOf("c-twin"), opened)
    }

    /** The page comes back as it was left after Cancel or Save, as it does from under the iPhone's sheet. */
    @Test fun aPageUnderItsSheetComesBackAsItWasLeft() {
        val ui = PageState.Ready(CatalogueUi(2, listOf(CatalogueGroupUi("Electrical", listOf(twin)), CatalogueGroupUi("Other", listOf(socket))), null))
        var covered by mutableStateOf(false)
        rule.setContent { PageUnderSheet(covered) { MaterialCatalogueContent(ui, "", onBack = {}, onSearch = {}, onItem = {}) } }
        rule.onNodeWithTag("catalogue.group.Electrical").performClick()
        rule.onNodeWithTag("catalogue.row.c-twin").assertExists()
        rule.runOnIdle { covered = true }
        rule.onNodeWithTag("catalogue.page").assertDoesNotExist()
        rule.runOnIdle { covered = false }
        rule.onNodeWithTag("catalogue.row.c-twin").assertExists()
        rule.onNodeWithTag("catalogue.row.c-socket").assertDoesNotExist()
    }

    /** iOS `emptyCatalogue` with a `store.errorMessage`: never "No catalogue items yet" after a read that failed. */
    @Test fun aCatalogueThatCouldNotLoadSaysSo() {
        var ui by mutableStateOf<PageState<CatalogueUi>>(PageState.Ready(CatalogueUi(0, emptyList(), null), offline = true))
        rule.setContent { MaterialCatalogueContent(ui, "", onBack = {}, onSearch = {}, onItem = {}) }
        rule.onNodeWithText("Catalogue could not be loaded").assertExists()
        rule.onNodeWithTag("catalogue.empty").assertDoesNotExist()
        rule.runOnIdle { ui = PageState.Ready(CatalogueUi(0, emptyList(), null)) }
        rule.onNodeWithTag("catalogue.failed").assertDoesNotExist()
        rule.onNodeWithText("No catalogue items yet").assertExists()
    }

    /** iOS `heroCard`: Brands, Categories, Added today, of the whole catalogue whatever is searched. */
    @Test fun theHeaderHasTheThreeFigures() {
        val counts = Answered(MaterialCatalogueCounts(brands = 12, categories = 7, addedToday = 3))
        var ui by mutableStateOf(CatalogueUi(2, listOf(CatalogueGroupUi("Electrical", listOf(twin))), null, counts))
        rule.setContent { MaterialCatalogueContent(PageState.Ready(ui), "", onBack = {}, onSearch = {}, onItem = {}) }
        fun figures() = mapOf("brands" to ("Brands" to "12"), "categories" to ("Categories" to "7"), "addedToday" to ("Added today" to "3")).forEach { (tag, shown) ->
            rule.onNodeWithTag("catalogue.stat.$tag.label", useUnmergedTree = true).assertTextEquals(shown.first)
            rule.onNodeWithTag("catalogue.stat.$tag.value", useUnmergedTree = true).assertTextEquals(shown.second)
        }
        figures()
        // TalkBack says a figure with its label, in one stop (iOS `.accessibilityElement(children: .combine)`; known issue #1332).
        rule.onNode(hasText("Brands") and hasText("12")).assertExists()
        ui = CatalogueUi(2, emptyList(), listOf(socket), counts)
        rule.onNodeWithTag("catalogue.matches").assertTextEquals("1 match")
        figures()
    }

    @Test fun noAnswerForTheFiguresKeepsTheCatalogue() {
        val ui = PageState.Ready(CatalogueUi(2, listOf(CatalogueGroupUi("Electrical", listOf(twin))), null, Answered(null)))
        rule.setContent { MaterialCatalogueContent(ui, "", onBack = {}, onSearch = {}, onItem = {}) }
        rule.onNodeWithTag("catalogue.stats.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("catalogue.stat.brands.value", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("catalogue.count").assertTextEquals("2")
        rule.onNodeWithTag("catalogue.group.Electrical").performClick()
        rule.onNodeWithTag("catalogue.row.c-twin").assertIsDisplayed()
    }

    @Test fun theCataloguesFiguresUnderEachPhoneCondition() {
        val ui = PageState.Ready(CatalogueUi(2480, listOf(CatalogueGroupUi("Electrical", listOf(twin))), null, Answered(MaterialCatalogueCounts(1204, 118, 1500))))
        rule.showUnderEachCondition(content = { MaterialCatalogueContent(ui, "", onBack = {}, onSearch = {}, onItem = {}) }) {
            listOf("brands", "categories", "addedToday").forEach {
                rule.onNodeWithTag("catalogue.stat.$it.value", useUnmergedTree = true).assertUsable().assertTextNotCut()
                rule.onNodeWithTag("catalogue.stat.$it.label", useUnmergedTree = true).assertUsable().assertTextNotCut()
            }
            rule.onNodeWithTag("catalogue.page").performScrollToNode(hasTestTag("catalogue.group.Electrical"))
            rule.onNodeWithTag("catalogue.group.Electrical").assertUsable()
        }
    }

    @Test fun aCatalogueSearchShowsItsMatches() {
        val ui = PageState.Ready(CatalogueUi(2, emptyList(), listOf(socket)))
        rule.setContent { MaterialCatalogueContent(ui, "sock", onBack = {}, onSearch = {}, onItem = {}) }
        rule.onNodeWithTag("catalogue.matches").assertTextEquals("1 match")
        rule.onNodeWithTag("catalogue.row.c-socket.brand", useUnmergedTree = true).assertTextEquals("N/A")
        rule.onNodeWithTag("catalogue.row.c-socket.unit", useUnmergedTree = true).assertTextEquals("Each")
    }

    @Test fun noCatalogueMatch() {
        rule.setContent { MaterialCatalogueContent(PageState.Ready(CatalogueUi(2, emptyList(), emptyList())), "zz", onBack = {}, onSearch = {}, onItem = {}) }
        rule.onNodeWithTag("catalogue.noMatch").assertTextEquals("No items match")
    }

    @Test fun anItemsDetails() {
        rule.setContent { CatalogueItemContent(PageState.Ready(twin), onBack = {}) }
        rule.onNodeWithTag("catalogueItem.title").assertTextEquals("Item details")
        rule.onNodeWithText("Code: TE25").assertIsDisplayed()
        rule.onNodeWithText("Drum · 50m in one").assertIsDisplayed()
        rule.onNodeWithText("2 Nov 2026 by Ada Admin").assertIsDisplayed()
    }

    @Test fun aRemovedItemSaysSo() {
        rule.setContent { CatalogueItemContent(PageState.Ready(null), onBack = {}) }
        rule.onNodeWithTag("catalogueItem.gone").assertIsDisplayed()
    }

    private val acme = WholesalerUi(
        "w-acme", "acme electrical", "Electrical", "1 High St, Leeds", "AC-1",
        listOf(ContactUi("c1", "Al", "al@acme.test", true), ContactUi("c2", "Bea", "", false), ContactUi("c3", "Cy", "cy@acme.test", false)),
    )

    @Test fun wholesalersListTheirContacts() {
        val opened = mutableListOf<String>()
        rule.setContent { WholesalersContent(PageState.Ready(listOf(acme)), onBack = {}, onWholesaler = { opened += it }) }
        rule.onNodeWithTag("wholesalers.count.value", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("wholesalers.contacts.value", useUnmergedTree = true).assertTextEquals("3")
        rule.onNodeWithTag("wholesalers.row.w-acme.contacts", useUnmergedTree = true).assertTextEquals("3 contacts")
        rule.onNodeWithTag("wholesalers.row.w-acme.more", useUnmergedTree = true).assertTextEquals("+1 more contact")
        rule.onNodeWithText("No email", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("wholesalers.row.w-acme").performClick()
        assertEquals(listOf("w-acme"), opened)
    }

    /** A long contact name goes on to a second line and leaves "PRIMARY" whole; a long email ends in "…". */
    @Test fun aLongContactNameLeavesPrimaryWhole() {
        val long = acme.copy(contacts = listOf(ContactUi("c1", "Alexandria Featherstonehaugh Cholmondeley of the Trade Counter", "alexandria.featherstonehaugh.cholmondeley@a-very-long-firm-name.test", true)))
        var detail by mutableStateOf(false)
        rule.setContent {
            OnPhone(1f, dark = false, size = SmallPhoneSize) {
                if (detail) WholesalerContent(PageState.Ready(long), onBack = {}) else WholesalersContent(PageState.Ready(listOf(long)), onBack = {}, onWholesaler = {})
            }
        }
        rule.onNodeWithText("PRIMARY", useUnmergedTree = true).assertTextNotCut()
        rule.onNodeWithTag("wholesalers.row.w-acme.email.c1", useUnmergedTree = true).assertTextMatchesIosLimit(1, ellipsis = true)
        rule.runOnIdle { detail = true }
        rule.onNodeWithText("PRIMARY", useUnmergedTree = true).assertTextNotCut()
    }

    /** The letter in a contact's circle stands whole at the largest text, on the list and on the wholesaler's own page. */
    @Test fun aContactsLetterIsNotCut() {
        var detail by mutableStateOf(false)
        val one = acme.copy(contacts = listOf(ContactUi("c1", "Quentin", "q@acme.test", true)))
        rule.showUnderEachCondition(content = {
            if (detail) WholesalerContent(PageState.Ready(one), onBack = {}) else WholesalersContent(PageState.Ready(listOf(one)), onBack = {}, onWholesaler = {})
        }) { _ ->
            for ((page, row) in listOf("wholesalers.page" to "wholesalers.row.w-acme", "wholesaler.page" to "wholesaler.contact.c1")) {
                detail = page == "wholesaler.page"
                rule.onNodeWithTag(page).performScrollToNode(hasTestTag(row))
                rule.onNode(hasText("Q") and hasAnyAncestor(hasTestTag(row)), useUnmergedTree = true).assertTextNotCut()
            }
        }
    }

    @Test fun noWholesalersYet() {
        rule.setContent { WholesalersContent(PageState.Ready(emptyList()), onBack = {}, onWholesaler = {}) }
        rule.onNodeWithText("No wholesalers yet").assertIsDisplayed()
    }

    @Test fun aWholesalersContactsAndDetails() {
        rule.setContent { WholesalerContent(PageState.Ready(acme), onBack = {}) }
        rule.onNodeWithTag("wholesaler.heading").assertTextEquals("acme electrical")
        // GroupTitle upper-cases its text.
        rule.onNodeWithText("CONTACTS · 3").assertIsDisplayed()
        // Shown greyed out for a contact with no email, as iOS.
        rule.onNodeWithTag("wholesaler.contact.c1.email", useUnmergedTree = true).assertIsEnabled()
        rule.onNodeWithTag("wholesaler.contact.c2.email", useUnmergedTree = true).assertIsNotEnabled()
        rule.onNodeWithTag("wholesaler.page").performScrollToNode(hasTestTag("wholesaler.account"))
        rule.onNodeWithText("AC-1", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("1 High St, Leeds", useUnmergedTree = true).assertExists()
    }

    @Test fun aRemovedWholesalerSaysSo() {
        rule.setContent { WholesalerContent(PageState.Ready(null), onBack = {}) }
        rule.onNodeWithTag("wholesaler.gone").assertIsDisplayed()
    }

    /**
     * Launch checklist 6.7: a job's Materials at the largest text, in dark mode, on a small phone and all together: the
     * week arrows and title, each day of the week strip, the day's title with History and Send, both lines (name,
     * quantity, status and who sent it) and "Draft ready to send", each drawn whole and reachable, the arrows, days and
     * buttons pressable.
     */
    @Test fun materialsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val sent = mutableListOf<String>()
        val added = mutableListOf<String>()
        val ui = PageState.Ready(ready().value.copy(draftDay = "2026-12-10", cutOff = "16:00"))
        rule.showUnderEachCondition(content = {
            JobMaterialsContent(ui, onBack = {}, onWeek = { weeks += it }, onDay = { picked += it }, onHistory = { historyOpened++ }, onSend = { sent += it }, onSendDraft = { day, _ -> sent += day }, onAdd = { added += it })
        }) { condition ->
            rule.onNodeWithTag("materials.back").assertUsable()
            rule.onNodeWithTag("materials.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("materials.week.previous").assertUsable().performClick()
            rule.onNodeWithTag("materials.week.next").assertUsable().performClick()
            listOf("materials.week.title", "materials.week.count").forEach { rule.onNodeWithTag(it).assertUsable().assertTextNotCut() }
            days.forEach { day ->
                rule.onNodeWithTag("materials.day.${day.dayKey}").assertUsable()
                // iOS `MaterialsDayStrip`: weekday and date with no line limit and no scale (MaterialsProjectListUI.swift:64–70).
                rule.assertTextsMatchIosLimit("materials.day.${day.dayKey}", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            }
            rule.onNodeWithTag("materials.day.2026-12-10").performClick()
            rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.dayTitle"))
            // One line, shrinking to 80 %, then "…": iOS `lineLimit(1)` + `minimumScaleFactor(0.8)` (MaterialsProjectListUI.swift:251–252).
            rule.onNodeWithTag("materials.dayTitle").assertUsable().assertTextMatchesIosLimit(lines = 1, ellipsis = true)
            // iOS `Button("Quote/Order History")`: no line limit, no scale (MaterialsProjectListUI.swift:255–262).
            rule.onNodeWithTag("materials.history").assertUsable().assertTextMatchesIosLimit(lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true).performClick()
            rule.onNodeWithTag("materials.send").assertUsable().performClick()
            rule.onNodeWithTag("materials.add").assertUsable().performClick()
            rule.assertTextsNotCut("materials.add")
            listOf("m1", "m2").forEach { id ->
                rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.line.$id"))
                rule.onNodeWithTag("materials.line.$id").assertUsable()
                // iOS `MaterialsLineCard`: the meta one line, then "…" (`lineLimit(1)`, MaterialsProjectListUI.swift:137–140);
                // the name (:122–125), the brand line (:127–129), the quantity badge (:771) and the status pill (:786)
                // have no line limit and no scale.
                rule.onNodeWithTag("materials.line.$id.meta", useUnmergedTree = true).assertTextMatchesIosLimit(lines = 1, ellipsis = true)
                rule.assertTextsMatchIosLimit("materials.line.$id", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true, except = hasTestTag("materials.line.$id.meta"))
            }
            if (condition.dark) rule.textOf("materials.line.m2.meta").assertStandsOutInDark()
            // iOS `MaterialsDraftSendBanner`: two lines of text with no limit (MaterialsProjectListUI.swift:166–198).
            rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.draftBanner"))
            rule.assertTextsMatchIosLimit("materials.draftBanner", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            rule.onNodeWithTag("materials.draftBanner").assertUsable().performClick()
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { listOf(-1, 1) }.flatten(), weeks)
        assertEquals(List(times) { 3 }, picked)
        assertEquals(times, historyOpened)
        assertEquals(List(times) { listOf("2026-12-08", "2026-12-10") }.flatten(), sent)
        assertEquals(List(times) { "2026-12-08" }, added)
    }

    /**
     * #191 review M1: at normal text on a 360 and a 412 dp phone, a long line name wraps beside its quantity badge
     * (MaterialsProjectListUI.swift:119–132), and Quote/Order History and Send stay on the day title's line, the title
     * one line shrinking to 80 % then "…" (:247–270), as iOS.
     */
    @Test fun theQuantityAndTheDayButtonsStayBesideTheirWordsAtNormalText() {
        val long = draft.copy(name = "Twin & Earth 2.5mm grey PVC cable")
        val ui = ready(lines = List(12) { if (it == 0) long else ordered.copy(id = "m${it + 2}") }).let {
            PageState.Ready(it.value.copy(selectedDayMonth = "28 Dec"))
        }
        rule.showAtNormalTextOn(content = {
            JobMaterialsContent(ui, onBack = {}, onWeek = {}, onDay = {}, onHistory = {})
        }) {
            rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.send"))
            rule.assertBeside(hasTestTag("materials.dayTitle"), "materials.history")
            rule.assertBeside(hasTestTag("materials.dayTitle"), "materials.send")
            // #191 review H1: the spacer takes only what the title and History leave, so both are whole at normal text.
            rule.onNodeWithTag("materials.dayTitle").assertTextNotCut()
            rule.onNodeWithTag("materials.history").assertTextNotCut()
            rule.onNodeWithTag("materials.page").performScrollToNode(hasTestTag("materials.line.m1.quantity"))
            rule.assertBeside(hasText("Twin & Earth 2.5mm grey PVC cable"), "materials.line.m1.quantity")
        }
    }

    /** Known issue #792: the catalogue's figures have a Try again under their words. */
    @Test fun figuresWithNoAnswerHaveATryAgain() {
        var asks = 0
        val ui = PageState.Ready(CatalogueUi(2, listOf(CatalogueGroupUi("Electrical", listOf(twin))), null, Answered(null)))
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asks++ }) { MaterialCatalogueContent(ui, "", onBack = {}, onSearch = {}, onItem = {}) } }
        rule.onNodeWithTag("catalogue.stats.retry").assertIsDisplayed().performClick()
        assertEquals(1, asks)
    }

    /** Known issue #1227: a catalogue this phone had never read was "No catalogue items yet", with three figures of 0. */
    @Test fun aCatalogueThatWasNotReadIsNotAnEmptyOne() {
        rule.setContent {
            WithSignal(online = false) {
                MaterialCatalogueContent(PageState.Ready(CatalogueUi(0, emptyList(), null), unread = NotRead.WAITING), "", onBack = {}, onSearch = {}, onItem = {})
            }
        }
        rule.onNodeWithTag("catalogue.notRead").assertIsDisplayed()
        rule.onNodeWithTag("catalogue.count").assertTextEquals("–")
        rule.onNodeWithTag("catalogue.empty").assertDoesNotExist()
    }
}
