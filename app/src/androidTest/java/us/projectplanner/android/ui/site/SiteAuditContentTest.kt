package us.projectplanner.android.ui.site

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.ui.unit.dp
import us.projectplanner.android.rulebook.SiteAuditLast
import us.projectplanner.android.rulebook.SiteAuditListStats
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.assertLiftedTile
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.PersonalAuditItemView
import us.projectplanner.android.data.PersonalAuditView
import us.projectplanner.android.data.PersonalAuditsPage
import us.projectplanner.android.data.SiteAuditItemView
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.data.SiteAuditView
import us.projectplanner.android.data.SiteAuditsPage
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertWordsOnlyRow
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.ViewerStyle
import us.projectplanner.android.data.SiteAuditBrowse
import us.projectplanner.android.data.SentMoment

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
        // iOS `SiteAuditAuditListCard`: who made it, under the job.
        rule.onNodeWithText("Bo Boss").assertIsDisplayed()
        rule.onNodeWithTag("siteAudits.row.a1").performClick()
        assertEquals(listOf("a1"), opened)
    }

    /** The iPhone's card says "1 items". */
    @Test fun oneItemIsNotOneItems() {
        rule.setContent { JobSiteAuditsContent(PageState.Ready(page.copy(audits = listOf(audit.copy(items = audit.items.take(1))))), onBack = {}, onOpen = {}) }
        rule.onNode(hasText("1 item") and hasAnyAncestor(hasTestTag("siteAudits.row.a1")), useUnmergedTree = true).assertExists()
    }

    @Test fun noAudits() {
        rule.setContent { JobSiteAuditsContent(PageState.Ready(page.copy(audits = emptyList())), onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("siteAudits.empty").assertIsDisplayed()
        // iOS `SiteAuditRevampViews.swift:103`.
        rule.assertLiftedTile("siteAudits.empty", PPFamily.System, 56.dp, on = PPInk.Card)
        rule.onNodeWithText("Create your first audit for this project.").assertDoesNotExist()
    }

    /** Known issue #1221: "No site audits" and 0 photos stood here for a job this phone had never opened, without a signal. */
    @Test fun auditsThatWereNotReadAreNotNone() {
        rule.setContent { WithSignal(online = false) { JobSiteAuditsContent(PageState.Ready(page.copy(audits = emptyList(), stats = SiteAuditListStats(0, 0, 0, emptyList())), unread = NotRead.WAITING), onBack = {}, onOpen = {}) } }
        rule.onNodeWithTag("siteAudits.notRead").assertIsDisplayed()
        rule.onNodeWithTag("siteAudits.empty").assertDoesNotExist()
        for (stat in listOf("audits", "photos")) rule.onNodeWithTag("siteAudits.stat.$stat.value", useUnmergedTree = true).assertTextEquals("–")
    }

    /** A person's own audits, the same; "Create" stays above the card. */
    @Test fun personalAuditsThatWereNotReadAreNotNone() {
        rule.setContent { WithSignal(online = false) { PersonalSiteAuditsContent(PageState.Ready(personalPage.copy(audits = emptyList()), unread = NotRead.WAITING), onBack = {}, onOpen = {}, onCreate = {}) } }
        rule.onNodeWithTag("personalAudits.create").assertIsDisplayed()
        rule.onNodeWithTag("personalAudits.notRead").assertIsDisplayed()
        rule.onNodeWithTag("personalAudits.empty").assertDoesNotExist()
    }

    @Test fun noAuditsUnderEachCondition() {
        rule.showUnderEachCondition(content = { JobSiteAuditsContent(PageState.Ready(page.copy(audits = emptyList())), onBack = {}, onOpen = {}, onAdd = {}) }) {
            rule.onNodeWithTag("siteAudits.page").performScrollToNode(hasTestTag("siteAudits.empty"))
            rule.onNodeWithText("Create your first audit for this project.").assertExists()
            rule.assertTextsNotCut("siteAudits.empty")
        }
    }

    /** iOS `emptyStateView` (SiteAuditView.swift:647–656): a green folder for projects, an amber tool for small works. */
    @Test fun noJobsToAudit() {
        var kind by mutableStateOf("projects")
        var browse by mutableStateOf(SiteAuditBrowse())
        rule.setContent { SiteAuditJobsContent(PageState.Ready(browse), kind, onBack = {}, onOpen = {}) }
        rule.assertLiftedTile("siteAuditJobs.empty", PPFamily.Sites, 56.dp, on = PPInk.Card)
        rule.onNodeWithText("No Projects").assertIsDisplayed()
        rule.onNodeWithText("Try switching the filter to All.").assertIsDisplayed()
        rule.runOnIdle { kind = "smallWorks" }
        rule.assertLiftedTile("siteAuditJobs.empty", PPFamily.Trade, 56.dp, on = PPInk.Card)
        rule.onNodeWithText("No Small Works").assertIsDisplayed()
        // An operative sees only the jobs they are booked on, so the second line says that instead (SiteAuditView.swift:657).
        rule.runOnIdle { browse = SiteAuditBrowse(operative = true) }
        rule.onNodeWithText("Try switching the filter to All.").assertDoesNotExist()
    }

    /** iOS `SiteAuditProjectsView` (SiteAuditView.swift:470–560): the job list's figures at the top, and its chips filter. */
    @Test fun theJobsFilterByStatus() {
        val jobs = listOf(SiteAuditJob("p1", "projects", "P1", "High Street", ""), SiteAuditJob("p2", "projects", "P2", "Low Road", ""))
        val browse = SiteAuditBrowse(jobs, mapOf("all" to 2, "active" to 1, "upcoming" to 1, "completed" to 0), mapOf("active" to setOf("p1"), "upcoming" to setOf("p2"), "completed" to emptySet()))
        rule.setContent { SiteAuditJobsContent(PageState.Ready(browse), "projects", onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("siteAuditJobs.count", useUnmergedTree = true).assertTextEquals("2")
        rule.onNodeWithTag("siteAuditJobs.stat.active.value", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("siteAuditJobs.row.p2").assertExists()
        rule.onNodeWithTag("siteAuditJobs.tab.active").performClick()
        rule.onNodeWithTag("siteAuditJobs.row.p1").assertExists()
        rule.onNodeWithTag("siteAuditJobs.row.p2").assertDoesNotExist()
        rule.onNodeWithTag("siteAuditJobs.tab.completed").performClick()
        rule.onNodeWithText("No Projects").assertExists()
    }

    /** iOS `JobAuditsHeader`: when the audit made last was sent, and by whom. That is not always the first of the list (rulebook 1.198.0). */
    @Test fun aJobsAuditsSayWhenTheLastWasSubmitted() {
        rule.setContent { JobSiteAuditsContent(PageState.Ready(page.copy(stats = SiteAuditListStats(1, 1, 0, listOf("Snags" to 1), SiteAuditLast("Kim Reed", 1796634000000)), lastSubmitted = SentMoment(1796634000000, "2026-12-07", 0))), onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("siteAudits.stat.audits.value", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("siteAudits.lastSubmitted").assertIsDisplayed()
        rule.onNodeWithText("by Kim Reed", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test fun anOperativeWithoutTheRuleSeesNoRules() {
        rule.setContent { JobSiteAuditsContent(PageState.RulesUnavailable, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("siteAudits.rulesUnavailable").assertIsDisplayed()
    }

    @Test fun theDetailShowsItemsAndOnlySafePhotos() {
        val photos = mutableListOf<FileViewerRequest>()
        rule.setContent { SiteAuditDetailContent(PageState.Ready(page), "a1", onBack = {}, onOpenPhoto = { photos += it }) }
        reachDetail("siteAuditDetail.item.i2")
        rule.onNodeWithText("2. Paint").assertExists()
        rule.onNodeWithTag("siteAuditDetail.item.i2.photo").assertDoesNotExist()
        reachDetail("siteAuditDetail.item.i1")
        rule.onNodeWithText("1. Crack").assertExists()
        reachDetail("siteAuditDetail.item.i1.photo")
        rule.onNodeWithTag("siteAuditDetail.item.i1.photo", useUnmergedTree = true).performClick()
        // The app's own viewer, with "Close" and no title, and what its "…" reports (SiteAuditView.swift:2297–2326).
        val link = "https://files.test/crack.jpg"
        assertEquals(listOf(FileViewerRequest(link, title = "", style = ViewerStyle.Attachment, report = FileReportTarget("site_audit", "a1", link, ""))), photos)
    }

    private fun reachDetail(tag: String) = rule.onNodeWithTag("siteAuditDetail.page").performScrollToNode(hasTestTag(tag))

    /** iOS shows each item's picture on the page (SiteAuditView.swift): asked for once shown, drawn when it is there, and still opened by a tap. */
    @Test fun aSavedAuditShowsItsPictures() {
        val link = "https://files.test/crack.jpg"
        val asked = mutableListOf<String>()
        val opened = mutableListOf<FileViewerRequest>()
        var held by mutableStateOf<Map<String, AuditPhoto<ImageBitmap>>>(emptyMap())
        rule.setContent {
            SiteAuditDetailContent(PageState.Ready(page), "a1", onBack = {}, onOpenPhoto = { opened += it }, photos = AuditPagePhotos(held, shown = { asked += it }))
        }
        reachDetail("siteAuditDetail.item.i1.photo")
        rule.waitForIdle()
        assertEquals(setOf(link), asked.toSet())
        rule.onNodeWithTag("siteAuditDetail.item.i1.photo.image", useUnmergedTree = true).assertDoesNotExist()
        // Known issue #900 (2): the tint is plain until then, as iOS's, and TalkBack still says what a tap does.
        rule.onNodeWithText("View photo", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("View photo").assertIsDisplayed()
        rule.runOnIdle { held = mapOf(link to AuditPhoto.Shown(ImageBitmap(8, 8))) }
        rule.onNodeWithTag("siteAuditDetail.item.i1.photo.image", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("View photo").performClick()
        assertEquals(listOf(link), opened.map { it.ref })
    }

    /** iOS's card at the top of an audit and its Client row (`SiteAuditDetailView` Summary). */
    @Test fun aSavedAuditSaysWhoItIsFor() {
        var job by mutableStateOf<JsonObject?>(JsonObject(mapOf("clientName" to JsonPrimitive("RED Construction"))))
        rule.setContent { SiteAuditDetailContent(PageState.Ready(page.copy(reportJob = job)), "a1", onBack = {}, onOpenPhoto = {}) }
        rule.onNodeWithTag("siteAuditDetail.card").assertIsDisplayed()
        reachDetail("siteAuditDetail.summary")
        rule.onNodeWithTag("siteAuditDetail.client").assertExists()
        rule.onNodeWithText("RED Construction").assertExists()
        job = null
        rule.onNodeWithTag("siteAuditDetail.client").assertDoesNotExist()
    }

    @Test fun theHubBrowsesAndOpensPersonal() {
        val browsed = mutableListOf<String>()
        var personal = 0
        rule.setContent { SiteAuditHubContent(onBack = {}, onBrowse = { browsed += it }, onPersonal = { personal++ }, personal = PageState.Ready("Personal"), timeZone = "Europe/London") }
        rule.onNodeWithTag("siteAudit.smallWorks").performClick()
        rule.onNodeWithTag("siteAudit.personal").performClick()
        assertEquals(listOf("smallWorks"), browsed)
        assertEquals(1, personal)
    }

    /** The name is the rulebook's (`PERSONAL_SITE_AUDIT_SECTION_LABEL`), never the app's own. */
    @Test fun thePersonalRowIsNamedByTheRulebook() {
        var name by mutableStateOf<PageState<String>>(PageState.Ready("My own"))
        rule.setContent { SiteAuditHubContent(onBack = {}, onBrowse = {}, onPersonal = {}, personal = name, timeZone = "Europe/London") }
        rule.onNodeWithText("My own").assertExists()
        rule.onNodeWithText("Personal").assertDoesNotExist()
        rule.runOnIdle { name = PageState.RulesUnavailable }
        rule.onNodeWithText("Couldn't load the rules — try again").assertExists()
    }

    /** The reference its report prints (`siteAuditReferenceCode`), when each photo was taken (`siteAuditItemTakenMs`) and its annotations. */
    @Test fun theDetailShowsTheReferenceAndWhenEachPhotoWasTaken() {
        val dated = audit.copy(reference = "SA-P1-1796634000", items = listOf(audit.items.first().copy(takenText = "7 Dec 2026, 14:05", annotations = "Left of the door")))
        rule.setContent { SiteAuditDetailContent(PageState.Ready(page.copy(audits = listOf(dated))), "a1", onBack = {}, onOpenPhoto = {}) }
        reachDetail("siteAuditDetail.summary")
        rule.onNodeWithText("SA-P1-1796634000").assertExists()
        reachDetail("siteAuditDetail.item.i1")
        rule.onNodeWithTag("siteAuditDetail.item.i1.taken", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Taken 7 Dec 2026, 14:05").assertExists()
        rule.onNodeWithText("Left of the door").assertExists()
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
        rule.setContent { SiteAuditJobsContent(PageState.Ready(SiteAuditBrowse(listOf(SiteAuditJob("p1", "projects", "P1", "High Street", "1 High St")), mapOf("all" to 1))), "projects", onBack = {}, onOpen = { opened += it }) }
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
        rule.onNodeWithTag("siteAuditDetail.page").performScrollToNode(hasText("2. Crack again"))
        rule.onNodeWithText("2. Crack again").assertExists()
    }

    @Test fun duplicatePersonalItemIdsDoNotCrash() {
        val item = PersonalAuditItemView("it1", "Door", "Front", "Sticks", "", null)
        val personal = PersonalAuditsPage(
            "Personal", "Only you can see your personal site audits.",
            listOf(PersonalAuditView("pa1", "Audit", "General", "J-1", "Shop", "", "2026-12-08", "8 Dec 2026", "Bo", listOf(item, item.copy(title = "Window")))),
        )
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(personal), "pa1", onBack = {}) }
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

    /** iOS `canEdit`: the card with its chevron and "Edit Site Audit" both open the form; neither is there without the right, and nobody deletes one. */
    @Test fun whoMayChangeAnAuditIsOfferedIt() {
        var ready by mutableStateOf(page.copy(audits = listOf(audit.copy(mayChange = true))))
        var opened = 0
        rule.setContent { SiteAuditDetailContent(PageState.Ready(ready), "a1", onBack = {}, onOpenPhoto = {}, onEdit = { opened++ }) }
        rule.onNodeWithText("Edit Site Audit").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditDetail.edit").performClick()
        rule.onNodeWithTag("siteAuditDetail.card").performClick()
        assertEquals(2, opened)
        rule.onNodeWithContentDescription("Edit audit details", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Delete", substring = true).assertDoesNotExist()
        rule.runOnIdle { ready = page }
        rule.onNodeWithTag("siteAuditDetail.edit").assertDoesNotExist()
        rule.onNodeWithContentDescription("Edit audit details", useUnmergedTree = true).assertDoesNotExist()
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
        rule.onNodeWithTag("siteAuditDetail.share.failed").assertIsDisplayed().assertTextEquals("The PDF could not be made. Try again.")
    }

    private val somePhotosMissing = "The PDF was made, but 4 of 6 photos could not be loaded and are shown as grey boxes. Check the connection and try again."

    /** iOS "Some photos are missing" (P130 (f)): nothing is shared before "Share anyway". */
    @Test fun aPdfWithPhotosMissingIsAskedAboutFirst() {
        val asked = mutableListOf<String>()
        var report by mutableStateOf(SiteAuditReportUi(missingPhotos = somePhotosMissing))
        rule.setContent {
            SiteAuditDetailContent(PageState.Ready(page), "a1", onBack = {}, onOpenPhoto = {}, report = report, onShareAnyway = { asked += "share" }, onCancelShare = { asked += "cancel" })
        }
        rule.onNodeWithText("Some photos are missing").assertIsDisplayed()
        rule.onNodeWithText(somePhotosMissing).assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Share anyway").performClick()
        assertEquals(listOf("cancel", "share"), asked)
        rule.runOnIdle { report = SiteAuditReportUi() }
        rule.onNodeWithText("Some photos are missing").assertDoesNotExist()
    }

    @Test fun theMissingPhotosAreSaidWholeUnderEachCondition() {
        rule.showUnderEachCondition(content = { MissingPhotosQuestion(somePhotosMissing, {}, {}) }) { condition ->
            rule.onNodeWithTag("siteAuditMissingPhotos.message").assertIsDisplayed()
            rule.assertTextsNotCut("siteAuditMissingPhotos.message")
            if (condition.dark) rule.textOf("siteAuditMissingPhotos.message").assertStandsOutInDark()
            for (button in listOf("share", "cancel")) rule.onNodeWithTag("siteAuditMissingPhotos.$button").assertUsable()
        }
    }

    /** Words taller than the phone (the largest text on a small one) scroll, and the two buttons stay in reach. */
    @Test fun theMissingPhotosScrollWhenTheyDoNotFit() {
        rule.setContent { MissingPhotosQuestion(List(30) { somePhotosMissing }.joinToString(" "), {}, {}) }
        val message = rule.onNode(hasScrollAction() and hasAnyDescendant(hasTestTag("siteAuditMissingPhotos.message")))
        val scrolled = message.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(scrolled.maxValue() > 0f)
        message.performTouchInput { swipeUp() }
        rule.runOnIdle { assertTrue(scrolled.value() > 0f) }
        for (button in listOf("share", "cancel")) rule.onNodeWithTag("siteAuditMissingPhotos.$button").assertIsDisplayed()
    }

    private val personalPage = PersonalAuditsPage(
        "Personal", "Only you can see your personal site audits.",
        listOf(PersonalAuditView("pa1", "Site audit (General) · J-1 Shop · Fri 11 Dec", "General", "J-1", "Shop", "", "2026-12-11", "11 Dec 2026", "Bo",
            listOf(PersonalAuditItemView("it1", "Door", "Front", "Sticks", "", 1796000000000, takenText = "11 Dec 2026, 14:05")),
            audit = JsonObject(mapOf("id" to JsonPrimitive("pa1"))))),
        createLabel = "Create Personal Site Audit",
    )

    /** iOS `PersonalSiteAuditsView`: the rulebook's create label opens the create page. */
    @Test fun personalAuditsOfferTheRulebooksCreateLabel() {
        var created = 0
        rule.setContent { PersonalSiteAuditsContent(PageState.Ready(personalPage), onBack = {}, onOpen = {}, onCreate = { created++ }) }
        rule.onNodeWithText("Create Personal Site Audit").assertIsDisplayed()
        rule.onNodeWithTag("personalAudits.create").performClick()
        assertEquals(1, created)
    }

    /** iOS `OvertimeTile` (PersonalSiteAuditViews.swift:59–62): each audit is a card with words only, its items counted under its title. */
    @Test fun aPersonalAuditsRowIsWordsWithItsItemCount() {
        val one = personalPage.audits.single()
        val two = one.copy(id = "pa2", title = "Fire doors", items = one.items + one.items.single().copy(id = "it2"))
        val opened = mutableListOf<String>()
        rule.setContent { PersonalSiteAuditsContent(PageState.Ready(personalPage.copy(audits = listOf(one, two))), onBack = {}, onOpen = { opened += it }) }
        rule.assertWordsOnlyRow("personalAudits.row.pa1", one.title)
        rule.onNodeWithTag("personalAudits.row.pa1.subtitle", useUnmergedTree = true).assertTextEquals("1 item")
        rule.onNodeWithTag("personalAudits.row.pa2.subtitle", useUnmergedTree = true).assertTextEquals("2 items")
        rule.onNodeWithTag("personalAudits.row.pa2").performClick()
        assertEquals(listOf("pa2"), opened)
    }

    /** `parsePersonalSiteAuditDocument` does not dedupe ids: two audits with one id must not crash the list. */
    @Test fun duplicatePersonalAuditIdsDoNotCrashTheList() {
        val audit = personalPage.audits.single()
        rule.setContent { PersonalSiteAuditsContent(PageState.Ready(personalPage.copy(audits = listOf(audit, audit.copy(title = "Second")))), onBack = {}, onOpen = {}) }
        rule.onNodeWithText("Second").assertExists()
    }

    /** Launch checklist 6.7: the largest text, dark mode, a small phone and all together. */
    @Test fun personalAuditsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { PersonalSiteAuditsContent(PageState.Ready(personalPage), onBack = {}, onOpen = {}, onCreate = {}) }) { condition ->
            rule.onNodeWithTag("personalAudits.page").performScrollToNode(hasTestTag("personalAudits.create"))
            rule.onNodeWithTag("personalAudits.create").assertUsable()
            rule.assertTextsNotCut("personalAudits.create")
            rule.onNodeWithTag("personalAudits.page").performScrollToNode(hasTestTag("personalAudits.row.pa1"))
            rule.onNodeWithTag("personalAudits.row.pa1").assertUsable()
            rule.assertTextsNotCut("personalAudits.row.pa1")
            if (condition.dark) rule.textOf("personalAudits.row.pa1").assertStandsOutInDark()
        }
    }

    /** Launch checklist 6.7, as above: the hub, a job list, a saved audit and a personal one (parity A53). */
    @Test fun theHubStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { SiteAuditHubContent(onBack = {}, onBrowse = {}, onPersonal = {}, personal = PageState.Ready("Personal"), timeZone = "Europe/London", onCreate = {}) }) {
            for (tag in listOf("siteAudit.new", "siteAudit.projects", "siteAudit.smallWorks", "siteAudit.personal")) {
                rule.onNodeWithTag("siteAudit.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun theJobListStaysUsableUnderEachCondition() {
        val browse = SiteAuditBrowse(listOf(SiteAuditJob("p1", "projects", "P1", "High Street", "1 High St")), mapOf("all" to 1))
        rule.showUnderEachCondition(content = { SiteAuditJobsContent(PageState.Ready(browse), "projects", onBack = {}, onOpen = {}) }) {
            for (tag in listOf("siteAuditJobs.tab.all", "siteAuditJobs.row.p1")) {
                rule.onNodeWithTag("siteAuditJobs.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun aJobsAuditsStayUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { JobSiteAuditsContent(PageState.Ready(page), onBack = {}, onOpen = {}) }) {
            rule.onNodeWithTag("siteAudits.page").performScrollToNode(hasTestTag("siteAudits.row.a1"))
            rule.onNodeWithTag("siteAudits.row.a1").assertUsable()
            rule.assertTextsNotCut("siteAudits.row.a1")
        }
    }

    @Test fun aSavedAuditStaysUsableUnderEachCondition() {
        val item = audit.items.first().copy(comments = "The frame has moved and the door sticks", takenText = "7 Dec 2026, 14:05")
        val shown = page.copy(audits = listOf(audit.copy(reference = "SA-P1-1796634000", items = listOf(item), mayChange = true)))
        rule.showUnderEachCondition(content = { SiteAuditDetailContent(PageState.Ready(shown), "a1", onBack = {}, onOpenPhoto = {}) }) { condition ->
            for (tag in listOf("siteAuditDetail.card", "siteAuditDetail.share", "siteAuditDetail.edit", "siteAuditDetail.summary", "siteAuditDetail.item.i1")) {
                rule.onNodeWithTag("siteAuditDetail.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            reachDetail("siteAuditDetail.item.i1.photo")
            rule.onNodeWithTag("siteAuditDetail.item.i1.photo", useUnmergedTree = true).assertUsable()
            if (condition.dark) rule.textOf("siteAuditDetail.item.i1").assertStandsOutInDark()
        }
    }

    @Test fun aPersonalAuditStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { PersonalSiteAuditContent(PageState.Ready(personalPage), "pa1", onBack = {}) }) { condition ->
            for (tag in listOf("personalAudit.share", "personalAudit.summary", "personalAudit.item.it1")) {
                rule.onNodeWithTag("personalAudit.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            if (condition.dark) rule.textOf("personalAudit.item.it1").assertStandsOutInDark()
        }
    }

    @Test fun noCreateButtonWithoutAHandler() {
        rule.setContent { PersonalSiteAuditsContent(PageState.Ready(personalPage), onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("personalAudits.create").assertDoesNotExist()
    }

    /** iOS `PersonalSiteAuditDetailView`: "Share PDF" hands the parsed audit over; the Taken line is the moment, with its time. */
    @Test fun personalDetailSharesThePdfAndShowsWhenEachPhotoWasTaken() {
        val shared = mutableListOf<JsonObject>()
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(personalPage), "pa1", onBack = {}, onShare = { shared += it }) }
        rule.onNodeWithText("Share PDF").assertIsDisplayed()
        // Known issue #900 (6): iOS's one line, and no Summary card.
        rule.onNodeWithTag("personalAudit.summary").assertTextEquals("Job number J-1 · Job name Shop · Bo · 1 item(s)")
        rule.onNodeWithText("Summary").assertDoesNotExist()
        rule.onNodeWithTag("personalAudit.item.it1.taken").assertExists()
        rule.onNodeWithText("Taken 11 Dec 2026, 14:05").assertExists()
        rule.onNodeWithTag("personalAudit.share").performClick()
        assertEquals(listOf(personalPage.audits.first().audit), shared)
    }

    @Test fun makingThePdfDisablesShare() {
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(personalPage), "pa1", onBack = {}, share = PersonalAuditShareUi(busy = true)) }
        rule.onNodeWithText("Making PDF…").assertIsDisplayed()
        rule.onNodeWithTag("personalAudit.share").assertIsNotEnabled()
    }

    @Test fun noRulesForThePdfSaysSoWithTryAgain() {
        var retried = 0
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(personalPage), "pa1", onBack = {}, share = PersonalAuditShareUi(rulesUnavailable = true), onRetryShare = { retried++ }) }
        rule.onNodeWithTag("personalAudit.share.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("personalAudit.share.retry").performClick()
        assertEquals(1, retried)
    }

    @Test fun aPersonalPdfThatCouldNotBeMadeSaysSo() {
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(personalPage), "pa1", onBack = {}, share = PersonalAuditShareUi(failed = true)) }
        rule.onNodeWithTag("personalAudit.share.failed").assertIsDisplayed()
    }

    // MARK: Photos on a personal audit's page (known issue #78 (8); iOS `PersonalSiteAuditDetailView` `Image(uiImage:)`)

    private val photoRef = "organizations/orgA/personalSiteAudits/u1/pa1/1796000000000.jpg"
    private val photoPage = PersonalAuditsPage(
        "Personal", "Only you can see your personal site audits.",
        listOf(PersonalAuditView("pa1", "Audit", "General", "J-1", "Shop", "", "2026-12-11", "11 Dec 2026", "Bo",
            listOf(
                PersonalAuditItemView("it1", "Door", "Front", "Sticks", "", null, photoRef = photoRef),
                PersonalAuditItemView("it2", "Window", "", "", "", null, photoRefused = true),
                PersonalAuditItemView("it3", "Floor", "", "", "", null),
            ))),
    )

    @Test fun eachPhotoIsAskedForWhenItsRowIsShown() {
        val asked = mutableListOf<String>()
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(photoPage), "pa1", onBack = {}, onPhoto = { asked += it }) }
        rule.waitForIdle()
        // Only the photo the rulebook lets open is fetched; nothing is drawn while it comes (as iOS).
        assertEquals(listOf(photoRef), asked)
        rule.onNodeWithTag("personalAudit.item.it1.photo.loading").assertExists()
        rule.onNodeWithTag("personalAudit.item.it1.photo").assertDoesNotExist()
        rule.onNodeWithTag("personalAudit.item.it3.photo.loading").assertDoesNotExist()
        rule.onNodeWithTag("personalAudit.item.it3.photo.failed").assertDoesNotExist()
    }

    /** A row holds its photo while it is on screen and lets the loader cancel its fetch when it leaves. */
    @Test fun aPhotoRowSaysWhenItLeavesTheScreen() {
        val events = mutableListOf<String>()
        var open by mutableStateOf(true)
        rule.setContent {
            if (open) {
                PersonalSiteAuditContent(PageState.Ready(photoPage), "pa1", onBack = {}, onPhotoShown = { events += "shown $it" }, onPhotoGone = { events += "gone $it" })
            }
        }
        rule.waitForIdle()
        assertEquals(listOf("shown $photoRef"), events)
        open = false
        rule.waitForIdle()
        assertEquals(listOf("shown $photoRef", "gone $photoRef"), events)
    }

    @Test fun aLoadedPhotoIsDrawnUnderItsWords() {
        val photos = mapOf<String, AuditPhoto<ImageBitmap>>(photoRef to AuditPhoto.Shown(ImageBitmap(40, 30)))
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(photoPage), "pa1", onBack = {}, photos = photos) }
        rule.onNodeWithTag("personalAudit.item.it1.photo").assertIsDisplayed()
        rule.onNodeWithTag("personalAudit.item.it1.photo.failed").assertDoesNotExist()
    }

    @Test fun aRefusedPhotoSaysItCouldNotBeRead() {
        val asked = mutableListOf<String>()
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(photoPage), "pa1", onBack = {}, onPhoto = { asked += it }) }
        rule.onNodeWithTag("personalAudit.item.it2.photo.failed").assertIsDisplayed()
        rule.onNodeWithText("This photo could not be read.").assertIsDisplayed()
        assertEquals(listOf(photoRef), asked)
    }

    @Test fun aPhotoThatCouldNotBeFetchedSaysItCouldNotBeRead() {
        val photos = mapOf<String, AuditPhoto<ImageBitmap>>(photoRef to AuditPhoto.Failed)
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(photoPage), "pa1", onBack = {}, photos = photos) }
        rule.onNodeWithTag("personalAudit.item.it1.photo.failed").assertIsDisplayed()
        rule.onNodeWithTag("personalAudit.item.it1.photo").assertDoesNotExist()
    }

    @Test fun noRulesForAPhotoSaysSoWithTryAgain() {
        val retried = mutableListOf<String>()
        val photos = mapOf<String, AuditPhoto<ImageBitmap>>(photoRef to AuditPhoto.RulesUnavailable)
        rule.setContent { PersonalSiteAuditContent(PageState.Ready(photoPage), "pa1", onBack = {}, photos = photos, onRetryPhoto = { retried += it }) }
        rule.onNodeWithTag("personalAudit.item.it1.photo.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("personalAudit.item.it1.photo.retry").performClick()
        assertEquals(listOf(photoRef), retried)
    }

    @Test fun noRulesForThePageSaysSo() {
        rule.setContent { PersonalSiteAuditContent(PageState.RulesUnavailable, "pa1", onBack = {}) }
        rule.onNodeWithTag("personalAudit.rulesUnavailable").assertIsDisplayed()
    }

    /** Known issue #1227: "0" and "No Projects" stood here for jobs this phone had never read. */
    @Test fun jobsToAuditThatWereNotReadAreNotNone() {
        rule.setContent { WithSignal(online = false) { SiteAuditJobsContent(PageState.Ready(SiteAuditBrowse(), unread = NotRead.WAITING), "projects", onBack = {}, onOpen = {}) } }
        rule.onNodeWithTag("siteAuditJobs.notRead").assertIsDisplayed()
        rule.onNodeWithTag("siteAuditJobs.count", useUnmergedTree = true).assertTextEquals("–")
        rule.onNodeWithTag("siteAuditJobs.stat.active.value", useUnmergedTree = true).assertTextEquals("–")
        rule.onNodeWithTag("siteAuditJobs.empty").assertDoesNotExist()
    }
}
