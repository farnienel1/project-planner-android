package us.projectplanner.android.ui.compliance

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import us.projectplanner.android.ui.assertNoUnnamedToggles
import us.projectplanner.android.ui.assertIsNamedSwitch
import us.projectplanner.android.ui.assertIsSaidAsItAppears
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ComplianceCounts
import us.projectplanner.android.data.ComplianceDocumentType
import us.projectplanner.android.data.ComplianceEntryView
import us.projectplanner.android.data.CompliancePage
import us.projectplanner.android.data.ComplianceSectionView
import us.projectplanner.android.data.ComplianceShareLinkRow
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.rulebook.ComplianceShareCard
import us.projectplanner.android.rulebook.ComplianceShareLink
import us.projectplanner.android.rulebook.ComplianceShareLinkLine
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.components.PageState

@RunWith(AndroidJUnit4::class)
class InsuranceAccreditationsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val pl = ComplianceEntryView(
        "pl", "insurance", "Public liability", "Aviva", "P-1", "£10,000,000", "Valid to 31 Mar 2027", "green", true,
        "organizations/orgA/compliance/u_1.pdf",
    )
    private val old = ComplianceEntryView("old", "insurance", "Old PI", "", "", null, "Expired 1 Nov 2026", "red", false, "organizations/orgA/compliance/u_3.pdf")

    private val page = CompliancePage(
        title = "Insurance & accreditations",
        subtitle = "Your organisation’s certificates, ready to view and share.",
        hubGroup = "Compliance",
        allowed = true,
        noAccess = "Only an admin can open insurance & accreditations.",
        viewLabel = "View",
        counts = ComplianceCounts(2, 0, 1, 1),
        hubSubtitle = "2 documents · 1 needs attention",
        sections = listOf(
            ComplianceSectionView("insurance", "PI & PL insurance", "Public liability, professional indemnity", "No insurance certificates yet", "Upload your PL and PI certificates.", listOf(old, pl)),
            ComplianceSectionView("trade", "Trade-specific accreditations", "e.g. NICEIC", "No trade accreditations yet", "Upload scheme certificates.", emptyList()),
        ),
        shareLinkDays = 7,
        shareCard = ComplianceShareCard("Share link (works for 7 days, read only)", "Copy link", "Share"),
    )

    @Test fun statsSectionsAndRows() {
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = {}) }
        rule.onNodeWithText("Insurance & accreditations").assertIsDisplayed()
        rule.onNodeWithText("Your organisation’s certificates, ready to view and share.").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.stats").assertIsDisplayed()
        rule.onNodeWithText("Expiring soon").assertIsDisplayed()
        rule.onNodeWithText("PI & PL INSURANCE · 2").assertIsDisplayed()
        rule.onNodeWithText("Expired 1 Nov 2026").assertIsDisplayed()
        rule.onNodeWithText("Aviva · P-1 · £10,000,000").assertIsDisplayed()
        rule.onNodeWithText("Valid to 31 Mar 2027").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.empty.trade"))
        rule.onNodeWithText("No trade accreditations yet").assertIsDisplayed()
    }

    @Test fun viewAsksForTheDocument() {
        val viewed = mutableListOf<String>()
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = { viewed += it.id }) }
        rule.onNodeWithTag("orgCompliance.menu.insurance.pl").performClick()
        rule.onNodeWithTag("orgCompliance.view.insurance.pl").performClick()
        assertEquals(listOf("pl"), viewed)
    }

    /** The link can take seconds to come, and nothing said the tap was heard. */
    @Test fun aDocumentBeingFetchedSaysSoOnItsOwnRow() {
        var opening by mutableStateOf<String?>(null)
        val entry = page.sections.flatMap { it.entries }.first { it.id == "pl" }
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = {}, opening = opening) }
        rule.onNodeWithTag("orgCompliance.opening.insurance.pl", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle { opening = entry.path }
        rule.onNodeWithTag("orgCompliance.opening.insurance.pl", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.menu.insurance.pl").assertIsEnabled()
        rule.runOnIdle { opening = null }
        rule.onNodeWithTag("orgCompliance.opening.insurance.pl", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun uploadEditReplaceAndRemoveAskTheController() {
        val asked = mutableListOf<String>()
        val actions = ComplianceActionsUi(
            onUpload = { asked += "upload:${it.key}" },
            onEdit = { _, e -> asked += "edit:${e.id}" },
            onReplace = { _, e -> asked += "replace:${e.id}" },
            onRemove = { asked += "remove:${it.id}" },
        )
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = {}, actions = actions) }
        rule.onNodeWithTag("orgCompliance.upload.insurance").performClick()
        for (step in listOf("edit", "replace", "remove")) {
            rule.onNodeWithTag("orgCompliance.menu.insurance.pl").performClick()
            rule.onNodeWithTag("orgCompliance.$step.insurance.pl").performClick()
        }
        assertEquals(listOf("upload:insurance", "edit:pl", "replace:pl", "remove:pl"), asked)
    }

    @Test fun aZipThatCouldNotBeMadeSaysSoAndWhatHelps() {
        rule.setContent { Text(problemText(ComplianceProblem.ZipFailed)) }
        rule.onNodeWithText("The zip could not be made. Check this phone has free space, then try again.").assertIsDisplayed()
    }

    @Test fun ticksCountAndDownloadZip() {
        var zipped = 0
        val ticked = mutableStateListOf<String>()
        val actions = ComplianceActionsUi(
            onToggle = { if (!ticked.remove(it.id)) ticked += it.id },
            isTicked = { it.id in ticked },
            chosenCount = { ticked.size },
            onZip = { zipped += 1 },
        )
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = {}, actions = actions) }
        rule.onNodeWithText("Tick documents to download them as a zip or share them with a 7-day link.").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.zip").assertIsNotEnabled()
        rule.onNodeWithTag("orgCompliance.tick.insurance.pl").performClick()
        rule.onNodeWithTag("orgCompliance.zip").assertIsEnabled().performClick()
        assertEquals(1, zipped)
    }

    private val links = listOf(
        ComplianceShareLinkRow("link-1", ComplianceShareLinkLine("3 documents", "Expires 18 Dec 2026, 14:05 · Opened 2 times", null)),
        ComplianceShareLinkRow("link-2", ComplianceShareLinkLine("1 document", "Opened 1 time", "Stopped — creator is no longer an admin")),
    )
    private val shared = ComplianceUi(createdLink = ComplianceShareLink("link-1", "https://projectplanner.us/shared/compliance/token-1"), links = links, linksRead = true, linksHeading = "Links that are on: 2")

    @Test fun aShareLinkIsMadeCopiedSharedAndTurnedOff() {
        val asked = mutableListOf<String>()
        var ui by mutableStateOf(ComplianceUi())
        val actions = ComplianceActionsUi(
            chosenCount = { 2 },
            onCreateLink = { asked += "create" },
            onCopyLink = { asked += "copy:$it" },
            onShareLink = { asked += "share:$it" },
            onTurnOffLink = { asked += "off:${it.id}" },
        )
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = {}, ui = ui, actions = actions) }
        rule.onNodeWithTag("orgCompliance.createdLink").assertDoesNotExist()
        rule.onNodeWithTag("orgCompliance.createLink").assertUsable().assertIsEnabled().performClick()
        rule.runOnIdle { ui = ComplianceUi(sharing = true) }
        rule.onNodeWithTag("orgCompliance.createLink").assertIsNotEnabled()
        rule.onNodeWithTag("orgCompliance.zip").assertIsNotEnabled()
        rule.onNodeWithTag("orgCompliance.sharing").assertExists()
        rule.runOnIdle { ui = shared }
        rule.onNodeWithText("Share link (works for 7 days, read only)").assertUsable().assertIsSaidAsItAppears()
        rule.onNodeWithText("Copy link").assertUsable()
        rule.onNodeWithText("Share").assertUsable()
        rule.onNodeWithTag("orgCompliance.createdLink.copy").assertUsable().performClick()
        rule.onNodeWithTag("orgCompliance.createdLink.share").assertUsable().performClick()
        rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.links"))
        // Each says which link it turns off.
        for (link in links) rule.onNodeWithTag("orgCompliance.link.${link.id}.turnOff").assertContentDescriptionEquals("Turn off, ${link.line.title}")
        rule.onNodeWithTag("orgCompliance.link.link-2.turnOff").assertUsable().performClick()
        rule.onNodeWithText("LINKS THAT ARE ON: 2").assertExists()
        rule.onNodeWithText("3 documents").assertExists()
        rule.onNodeWithText("Expires 18 Dec 2026, 14:05 · Opened 2 times").assertExists()
        rule.onNodeWithText("1 document").assertExists()
        rule.onNodeWithText("Stopped — creator is no longer an admin").assertExists()
        val url = "https://projectplanner.us/shared/compliance/token-1"
        assertEquals(listOf("create", "copy:$url", "share:$url", "off:link-2"), asked)
    }

    /** What the data layer gives when the documents were not read ([NotRead]): the page with nothing in it. */
    private fun unreadPage(why: NotRead) = PageState.Ready(page.copy(counts = ComplianceCounts(0, 0, 0, 0), sections = page.sections.map { it.copy(entries = emptyList()) }), unread = why)

    /** Known issue #1920. Failed before: "Could not load this list" stood in the links' place too, so a link that was on could not be turned off. */
    @Test fun aLinkThatWasReadCanBeTurnedOffWhileTheDocumentsWereNotRead() {
        val asked = mutableListOf<String>()
        var read by mutableStateOf(ComplianceUi(links = links, linksRead = true, linksHeading = "Links that are on: 2"))
        rule.setContent {
            InsuranceAccreditationsContent(unreadPage(NotRead.FAILED), message = null, onBack = {}, onView = {}, ui = read, actions = ComplianceActionsUi(onTurnOffLink = { asked += "off:${it.id}" }))
        }
        rule.onNodeWithTag("orgCompliance.notRead").assertIsDisplayed()
        // Still nothing about the documents themselves.
        for (tag in listOf("orgCompliance.stats", "orgCompliance.zipBar", "orgCompliance.section.insurance")) rule.onNodeWithTag(tag).assertDoesNotExist()
        rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.links"))
        rule.onNodeWithText("LINKS THAT ARE ON: 2").assertExists()
        rule.onNodeWithTag("orgCompliance.link.link-2.turnOff").assertUsable().assertIsEnabled().performClick()
        assertEquals(listOf("off:link-2"), asked)
        // Grey without a signal, and the page says why.
        rule.runOnIdle { read = read.copy(shareOffline = "Turning off a link needs a connection.") }
        rule.onNodeWithTag("orgCompliance.link.link-2.turnOff").assertIsNotEnabled()
        rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.offline"))
        rule.onNodeWithText("Turning off a link needs a connection.").assertIsDisplayed()
    }

    /** Known issue #1920: links nobody has read either are never said to be none. */
    @Test fun withNothingReadThePageSaysNothingOfTheLinksButWhyTheyCouldNotBeRead() {
        var ui by mutableStateOf(ComplianceUi())
        rule.setContent { InsuranceAccreditationsContent(unreadPage(NotRead.FAILED), message = null, onBack = {}, onView = {}, ui = ui) }
        rule.onNodeWithTag("orgCompliance.notRead").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.links").assertDoesNotExist()
        rule.runOnIdle { ui = ComplianceUi(linksProblem = ComplianceProblem.Words("The links could not be loaded. Try again.")) }
        rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.links"))
        rule.onNodeWithText("The links could not be loaded. Try again.").assertUsable()
        rule.onNodeWithText("ACTIVE SHARE LINKS").assertExists() // no number: "0" would say there are none
        rule.onNodeWithTag("orgCompliance.links.card").assertDoesNotExist()
    }

    @Test fun withoutATickNoLinkCanBeMadeAndLinksThatCouldNotBeReadSaySo() {
        var ui by mutableStateOf(ComplianceUi(linksProblem = ComplianceProblem.Words("The links could not be loaded. Try again.")))
        var again = 0
        rule.setContent {
            InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = {}, ui = ui, actions = ComplianceActionsUi(onReloadLinks = { again += 1 }))
        }
        rule.onNodeWithTag("orgCompliance.createLink").assertIsNotEnabled()
        rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.links"))
        rule.onNodeWithText("The links could not be loaded. Try again.").assertUsable()
        rule.onNodeWithText("ACTIVE SHARE LINKS").assertExists() // no number: "0" would say there are none
        rule.runOnIdle { ui = ComplianceUi(linksProblem = ComplianceProblem.RulesUnavailable) }
        rule.onNodeWithTag("orgCompliance.links.rulesUnavailable").assertUsable()
        rule.onNodeWithTag("orgCompliance.links.retry").assertUsable().performClick()
        assertEquals(1, again)
    }

    /** At the largest text, in dark mode and on a small phone the link and its buttons can be read and pressed. */
    @Test fun shareLinksStayUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = {}, ui = shared, actions = ComplianceActionsUi(chosenCount = { 2 }))
        }) { _ ->
            // The three parts are one item of the list, which can be higher than a small phone.
            rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.zipBar"))
            for (tag in listOf("orgCompliance.zip", "orgCompliance.createLink", "orgCompliance.createdLink.copy", "orgCompliance.createdLink.share")) {
                rule.onNodeWithTag(tag).assertUsable()
                rule.textOf(tag).assertTextNotCut()
            }
            rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.links"))
            for (link in links) {
                rule.onNodeWithTag("orgCompliance.link.${link.id}.turnOff").assertUsable()
                rule.assertTextsNotCut("orgCompliance.link.${link.id}")
            }
        }
    }

    @Test fun offlineGreysTheChanges() {
        val offline = ComplianceUi(saveOffline = "You're offline. Connect to save this.", zipOffline = "You're offline.", shareOffline = "You're offline.", links = links)
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = {}, ui = offline) }
        rule.onNodeWithTag("orgCompliance.offline").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.upload.insurance").assertIsNotEnabled()
        rule.onNodeWithTag("orgCompliance.menu.insurance.pl").performClick()
        rule.onNodeWithTag("orgCompliance.edit.insurance.pl").assertIsNotEnabled()
        rule.onNodeWithTag("orgCompliance.view.insurance.pl").assertIsEnabled().performClick()
        rule.onNodeWithTag("orgCompliance.createLink").assertIsNotEnabled()
        rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.links"))
        rule.onNodeWithTag("orgCompliance.link.link-1.turnOff").assertIsNotEnabled()
    }

    @Test fun theFormShowsTheSectionFieldsAndItsProblem() {
        val section = ComplianceSectionView(
            "insurance", "PI & PL insurance", "", "", "", emptyList(),
            issuerLabel = "Insurer", referenceLabel = "Policy number", coverLabel = "Cover amount",
            documentTypes = listOf(ComplianceDocumentType("public_liability", "Public liability")),
        )
        val form = ComplianceForm(
            mode = ComplianceFormMode.Add(section), docType = "public_liability", docTypeLabel = "Public liability",
            title = "Public liability", titleTouched = false, issuer = "", reference = "", cover = "", hasExpiry = false, expiresOn = "",
            problem = ComplianceProblem.ChooseFile,
        )
        var saved = 0
        rule.setContent {
            ComplianceFormDialog(form, labels = mapOf("save" to "Save", "cancel" to "Cancel", "docType" to "Type"), saveOffline = null,
                onEdit = {}, onChooseFile = {}, onSave = { saved += 1 }, onClose = {})
        }
        rule.onNodeWithText("Add to PI & PL insurance").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.form.chooseFile").assertIsDisplayed()
        rule.onNodeWithText("Choose a file.").assertIsDisplayed()
        rule.onNodeWithText("Insurer (optional)").assertExists()
        rule.onNodeWithText("Cover amount (optional)").assertExists()
        rule.onNodeWithTag("orgCompliance.form.save").performClick()
        assertEquals(1, saved)
    }

    @Test fun aFileThatCannotBeOpenedSaysSo() {
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = "This file cannot be opened.", onBack = {}, onView = {}) }
        rule.onNodeWithTag("orgCompliance.message").assertIsDisplayed()
        rule.onNodeWithText("This file cannot be opened.").assertIsDisplayed()
    }

    @Test fun notAnAdmin() {
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page.copy(allowed = false, sections = emptyList())), message = null, onBack = {}, onView = {}) }
        rule.onNodeWithTag("orgCompliance.noAccess").assertIsDisplayed()
        rule.onNodeWithText("Only an admin can open insurance & accreditations.").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.stats").assertDoesNotExist()
    }

    @Test fun noRulesIsNeverAnEmptyPage() {
        rule.setContent { InsuranceAccreditationsContent(PageState.RulesUnavailable, message = null, onBack = {}, onView = {}) }
        rule.onNodeWithTag("orgCompliance.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    /**
     * "Has an expiry date" is one switch named by its label (iOS `Toggle(orgComplianceLabel("expiryToggle"), isOn:)`):
     * TalkBack never reads a bare "Switch, off", and a tap on the words turns it on and shows the date.
     */
    @Test fun theExpirySwitchIsNamedAndItsWordsTurnItOn() {
        val section = ComplianceSectionView(
            "insurance", "PI & PL insurance", "", "", "", emptyList(),
            issuerLabel = "Insurer", referenceLabel = "Policy number", coverLabel = "Cover amount",
            documentTypes = listOf(ComplianceDocumentType("public_liability", "Public liability")),
        )
        var form by mutableStateOf(
            ComplianceForm(
                mode = ComplianceFormMode.Add(section), docType = "public_liability", docTypeLabel = "Public liability",
                title = "Public liability", titleTouched = false, issuer = "", reference = "", cover = "", hasExpiry = false, expiresOn = "",
            ),
        )
        rule.setContent {
            ComplianceFormDialog(
                form, labels = mapOf("save" to "Save", "cancel" to "Cancel", "docType" to "Type", "expiryToggle" to "Has an expiry date"),
                saveOffline = null, onEdit = { change -> form = change(form) }, onChooseFile = {}, onSave = {}, onClose = {},
            )
        }
        rule.onNodeWithTag("orgCompliance.form.page").performScrollToNode(hasTestTag("orgCompliance.form.hasExpiry"))
        rule.onNodeWithTag("orgCompliance.form.hasExpiry").assertIsNamedSwitch("Has an expiry date").assertIsOff()
        rule.onNodeWithText("Has an expiry date", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(true, form.hasExpiry)
        rule.onNodeWithTag("orgCompliance.form.hasExpiry").assertIsOn()
        rule.assertNoUnnamedToggles()
    }

    /**
     * Owner decision 14 Dec (match the iPhone): "Has an expiry date" can be switched while saving, as on iOS, whose
     * `Toggle` is never disabled (`InsuranceAccreditationsView.swift:552`; only Cancel is, :586).
     */
    @Test fun whileSavingTheExpirySwitchCanBeFlippedAsOnIos() {
        val section = ComplianceSectionView(
            "insurance", "PI & PL insurance", "", "", "", emptyList(),
            issuerLabel = "Insurer", referenceLabel = "Policy number", coverLabel = "Cover amount",
            documentTypes = listOf(ComplianceDocumentType("public_liability", "Public liability")),
        )
        var form by mutableStateOf(
            ComplianceForm(
                mode = ComplianceFormMode.Add(section), docType = "public_liability", docTypeLabel = "Public liability",
                title = "Public liability", titleTouched = false, issuer = "", reference = "", cover = "", hasExpiry = false, expiresOn = "",
                saving = true,
            ),
        )
        var edits = 0
        rule.setContent {
            ComplianceFormDialog(
                form, labels = mapOf("save" to "Save", "cancel" to "Cancel", "docType" to "Type", "expiryToggle" to "Has an expiry date"),
                saveOffline = null, onEdit = { change -> edits++; form = change(form) }, onChooseFile = {}, onSave = {}, onClose = {},
            )
        }
        rule.onNodeWithTag("orgCompliance.form.page").performScrollToNode(hasTestTag("orgCompliance.form.hasExpiry"))
        rule.onNodeWithTag("orgCompliance.form.hasExpiry").assertIsNamedSwitch("Has an expiry date").assertIsOff().assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(1, edits)
        assertEquals(true, form.hasExpiry)
        rule.onNodeWithTag("orgCompliance.form.hasExpiry").assertIsOn()
    }

    /**
     * Owner decision 14 Dec (Q-compliance, match the iPhone): while saving, Choose file stays usable, as iOS's, which
     * is never disabled (`InsuranceAccreditationsView.swift:527`), and Cancel is off (`.disabled(saving)`, :586); the
     * sheet can't be swiped away either (`.interactiveDismissDisabled(saving)`, :598), so Android's back arrow is gone
     * while saving.
     */
    @Test fun whileSavingChooseFileWorksAndCancelIsOffAsOnIos() {
        val section = ComplianceSectionView(
            "insurance", "PI & PL insurance", "", "", "", emptyList(),
            issuerLabel = "Insurer", referenceLabel = "Policy number", coverLabel = "Cover amount",
            documentTypes = listOf(ComplianceDocumentType("public_liability", "Public liability")),
        )
        var form by mutableStateOf(
            ComplianceForm(
                mode = ComplianceFormMode.Add(section), docType = "public_liability", docTypeLabel = "Public liability",
                title = "Public liability", titleTouched = false, issuer = "", reference = "", cover = "", hasExpiry = false, expiresOn = "",
                saving = true,
            ),
        )
        var chosen = 0
        var closed = 0
        rule.setContent {
            ComplianceFormDialog(
                form, labels = mapOf("save" to "Save", "cancel" to "Cancel", "docType" to "Type"),
                saveOffline = null, onEdit = {}, onChooseFile = { chosen++ }, onSave = {}, onClose = { closed++ },
            )
        }
        rule.onNodeWithTag("orgCompliance.form.chooseFile").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(1, chosen)
        rule.onNodeWithTag("orgCompliance.form.back").assertDoesNotExist()
        rule.onNodeWithTag("orgCompliance.form.page").performScrollToNode(hasTestTag("orgCompliance.form.cancel"))
        rule.onNodeWithTag("orgCompliance.form.cancel").assertIsNotEnabled().performClick()
        rule.waitForIdle()
        assertEquals(0, closed)
        // iOS: a spinner in Save's place.
        rule.onNodeWithTag("orgCompliance.form.saving").assertIsDisplayed().assertContentDescriptionEquals("Saving")
        rule.onNodeWithTag("orgCompliance.form.save").assertDoesNotExist()
        form = form.copy(saving = false)
        rule.waitForIdle()
        rule.onNodeWithTag("orgCompliance.form.save").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.form.saving").assertDoesNotExist()
        rule.onNodeWithTag("orgCompliance.form.cancel").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(1, closed)
        rule.onNodeWithTag("orgCompliance.form.back").assertExists()
        // A picked file still being copied: said beside "Choose a file", and Save waits for it.
        form = form.copy(reading = true)
        rule.waitForIdle()
        rule.onNodeWithTag("orgCompliance.form.save").assertIsNotEnabled()
        rule.onNodeWithTag("orgCompliance.form.page").performScrollToNode(hasTestTag("orgCompliance.form.fileCard"))
        rule.onNodeWithTag("orgCompliance.form.reading").assertIsDisplayed().assertContentDescriptionEquals("Reading the file…")
        rule.onNodeWithTag("orgCompliance.form.chooseFile").assertIsEnabled()
    }
}
