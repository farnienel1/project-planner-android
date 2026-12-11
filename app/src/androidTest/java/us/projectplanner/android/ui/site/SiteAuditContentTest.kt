package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.PersonalAuditItemView
import us.projectplanner.android.data.PersonalAuditView
import us.projectplanner.android.data.PersonalAuditsPage
import us.projectplanner.android.data.SiteAuditItemView
import us.projectplanner.android.data.SiteAuditView
import us.projectplanner.android.data.SiteAuditsPage
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.ui.components.PageState

@RunWith(AndroidJUnit4::class)
class SiteAuditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val audit = SiteAuditView(
        id = "a1", type = "Snags", customTitle = "Handover", jobNumber = "P1", jobName = "High Street", authorName = "Bo Boss",
        dayKey = "2026-12-07", dayText = "7 Dec 2026", createdAtMs = 1796634000000,
        items = listOf(
            SiteAuditItemView("i1", "Crack", "Hall", "", "Fill it", "https://files.test/crack.jpg"),
            SiteAuditItemView("i2", "Paint", "", "", "", null),
        ),
    )
    private val page = SiteAuditsPage(SiteJob("p1", "projects", "P1", "High Street"), listOf(audit))

    @Test fun aJobsAuditsList() {
        val opened = mutableListOf<String>()
        rule.setContent { JobSiteAuditsContent(PageState.Ready(page), onBack = {}, onOpen = { opened += it }) }
        rule.onNodeWithText("Site audits").assertIsDisplayed()
        rule.onNodeWithTag("siteAudits.row.a1").assertIsDisplayed()
        rule.onNodeWithText("Handover").assertIsDisplayed()
        rule.onNodeWithText("2 items").assertIsDisplayed()
        rule.onNodeWithText("7 Dec 2026").assertIsDisplayed()
        rule.onNodeWithTag("siteAudits.row.a1").performClick()
        assertEquals(listOf("a1"), opened)
    }

    @Test fun noAudits() {
        rule.setContent { JobSiteAuditsContent(PageState.Ready(page.copy(audits = emptyList())), onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("siteAudits.empty").assertIsDisplayed()
    }

    @Test fun anOperativeWithoutTheRuleSeesNoRules() {
        rule.setContent { JobSiteAuditsContent(PageState.RulesUnavailable, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("siteAudits.rulesUnavailable").assertIsDisplayed()
    }

    @Test fun theDetailShowsItemsAndOnlySafePhotos() {
        val photos = mutableListOf<String>()
        rule.setContent { SiteAuditDetailContent(PageState.Ready(page), "a1", onBack = {}, onOpenPhoto = { photos += it }) }
        rule.onNodeWithText("1. Crack").assertExists()
        rule.onNodeWithText("2. Paint").assertExists()
        rule.onNodeWithTag("siteAuditDetail.item.i2.photo").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditDetail.item.i1.photo", useUnmergedTree = true).performClick()
        assertEquals(listOf("https://files.test/crack.jpg"), photos)
    }

    @Test fun theHubBrowsesAndOpensPersonal() {
        val browsed = mutableListOf<String>()
        var personal = 0
        rule.setContent { SiteAuditHubScreen(onBack = {}, onBrowse = { browsed += it }, onPersonal = { personal++ }) }
        rule.onNodeWithTag("siteAudit.smallWorks").performClick()
        rule.onNodeWithTag("siteAudit.personal").performClick()
        assertEquals(listOf("smallWorks"), browsed)
        assertEquals(1, personal)
    }

    @Test fun personalAuditsWithTheRulebooksNote() {
        val personal = PersonalAuditsPage(
            "Personal", "Only you can see your personal site audits.",
            listOf(PersonalAuditView("pa1", "Site audit (General) · J-1 Shop · Tue 8 Dec", "General", "J-1", "Shop", "", "2026-12-08", "8 Dec 2026", "Bo",
                listOf(PersonalAuditItemView("it1", "Door", "Front", "Sticks", "", null)))),
        )
        rule.setContent { PersonalSiteAuditsContent(PageState.Ready(personal), onBack = {}, onOpen = {}) }
        rule.onNodeWithText("Only you can see your personal site audits.").assertIsDisplayed()
        rule.onNodeWithText("Site audit (General) · J-1 Shop · Tue 8 Dec").assertIsDisplayed()
    }

    @Test fun jobsBrowser() {
        val opened = mutableListOf<String>()
        rule.setContent { SiteAuditJobsContent(PageState.Ready(listOf(AuditJobRow("p1", "P1", "High Street", "1 High St"))), "projects", onBack = {}, onOpen = { opened += it }) }
        rule.onNodeWithTag("siteAuditJobs.row.p1").performClick()
        assertEquals(listOf("p1"), opened)
    }

    /** `parseSiteAuditDocument` / `parsePersonalSiteAuditDocument` do not dedupe ids: duplicates must not crash the lists. */
    @Test fun duplicateIdsDoNotCrashTheLists() {
        val item = audit.items.first()
        val doubled = audit.copy(items = listOf(item, item.copy(title = "Crack again")))
        rule.setContent { JobSiteAuditsContent(PageState.Ready(page.copy(audits = listOf(doubled, doubled.copy(customTitle = "Second")))), onBack = {}, onOpen = {}) }
        rule.onNodeWithText("Second").assertExists()
    }

    @Test fun duplicateItemIdsDoNotCrashTheDetail() {
        val item = audit.items.first()
        val doubled = page.copy(audits = listOf(audit.copy(items = listOf(item, item.copy(title = "Crack again")))))
        rule.setContent { SiteAuditDetailContent(PageState.Ready(doubled), "a1", onBack = {}, onOpenPhoto = {}) }
        rule.onNodeWithText("2. Crack again").assertExists()
    }

    @Test fun duplicatePersonalItemIdsDoNotCrash() {
        val item = PersonalAuditItemView("it1", "Door", "Front", "Sticks", "", null)
        val personal = PersonalAuditsPage(
            "Personal", "Only you can see your personal site audits.",
            listOf(PersonalAuditView("pa1", "Audit", "General", "J-1", "Shop", "", "2026-12-08", "8 Dec 2026", "Bo", listOf(item, item.copy(title = "Window")))),
        )
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(personal), "pa1", "Europe/London", onBack = {}) }
        rule.onNodeWithText("2. Window").assertExists()
    }

    /** iOS `SiteAuditDetailView` "Share": the parsed audit and the report job go to the controller. */
    @Test fun shareHandsTheAuditAndJobToTheReport() {
        val parsed = JsonObject(mapOf("id" to JsonPrimitive("a1")))
        val job = JsonObject(mapOf("clientName" to JsonPrimitive("RED Construction")))
        val ready = page.copy(audits = listOf(audit.copy(audit = parsed)), reportJob = job)
        val shared = mutableListOf<Pair<JsonObject, JsonObject?>>()
        rule.setContent { SiteAuditDetailContent(PageState.Ready(ready), "a1", onBack = {}, onOpenPhoto = {}, onShare = { a, j -> shared += a to j }) }
        rule.onNodeWithText("Share").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditDetail.share").performClick()
        assertEquals(listOf(parsed to job), shared)
    }

    @Test fun preparingDisablesShare() {
        rule.setContent { SiteAuditDetailContent(PageState.Ready(page), "a1", onBack = {}, onOpenPhoto = {}, report = SiteAuditReportUi(preparing = true)) }
        rule.onNodeWithText("Preparing…").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditDetail.share").assertIsNotEnabled()
    }

    @Test fun noRulesForTheReportSaysSoWithTryAgain() {
        var retried = 0
        val notice = SiteAuditReportNotice.RulesUnavailable { retried++ }
        rule.setContent { SiteAuditDetailContent(PageState.Ready(page), "a1", onBack = {}, onOpenPhoto = {}, report = SiteAuditReportUi(notice = notice)) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditDetail.share.retry").performClick()
        assertEquals(1, retried)
    }

    @Test fun aPdfThatCouldNotBeWrittenSaysSo() {
        rule.setContent { SiteAuditDetailContent(PageState.Ready(page), "a1", onBack = {}, onOpenPhoto = {}, report = SiteAuditReportUi(notice = SiteAuditReportNotice.Failed)) }
        rule.onNodeWithTag("siteAuditDetail.share.failed").assertIsDisplayed()
    }
}
