package us.projectplanner.android.ui.subcontractors

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.SubcontractorDocument
import java.io.File
import us.projectplanner.android.ui.AppEnded
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.dates.OrgCalendarForTests
import us.projectplanner.android.ui.dates.WithOrgCalendar
import us.projectplanner.android.ui.dates.waitForDayGrid

/**
 * A firm's document sheets (iOS `SubcontractorDocumentUploadSheet`, `SubcontractorDocumentExpirySheet`) with canned
 * rulebook answers for the expiry day ([ExpiryDays]): the organisation's today and a day's words. No Firebase.
 */
@RunWith(AndroidJUnit4::class)
class SubcontractorDocumentDialogsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Canned answers: [today] for `dayKeyInOrganizationZone`, "d Mon yyyy" words for `subcontractorDocumentExpiryDateText`. */
    private class Days(private val today: String?) : ExpiryDays {
        override suspend fun organisationToday(): String? = today
        override suspend fun dayText(dayKey: String): String? = when (dayKey) {
            "2026-12-12" -> "12 Dec 2026"
            "2026-12-20" -> "20 Dec 2026"
            "2027-01-01" -> "1 Jan 2027"
            else -> null
        }
    }

    private val calls = mutableListOf<String>()

    /** The organisation's calendar for the expiry picker (known issue #135), on the app's engine. */
    private val calendar = OrgCalendarForTests.calendar()

    private fun file(name: String) = PendingFile(UploadSource(File("/nonexistent/$name"), name, "application/pdf", photo = false), name)

    private fun upload(files: List<String> = listOf("Cover.pdf"), uploading: Boolean = false, today: String? = "2026-12-12") = rule.setContent {
        var pending by remember { mutableStateOf(PendingUpload("insurance", "Insurance", files.map(::file))) }
        WithOrgCalendar(calendar) {
            UploadDocumentsDialog(
                pending,
                uploading = uploading,
                expiryLabel = "Expiry date (optional)",
                viewModel = Days(today),
                onCancel = { calls += "cancel" },
                onDay = { pending = pending.copy(expiresOn = it) },
                onUpload = { calls += "upload:$it" },
            )
        }
    }

    private val cover = SubcontractorDocument("d1", "organizations/o/subcontractors/s1/documents/u_1.pdf", "Cover.pdf", "application/pdf", 1, "u", "2027-01-01")

    private fun editExpiry(edit: ExpiryEdit = ExpiryEdit("insurance", cover)) = rule.setContent {
        WithOrgCalendar(calendar) {
            EditExpiryDialog(edit, "Expiry date (optional)", Days("2026-12-12"), onCancel = { calls += "cancel" }, onSave = { calls += "save:$it" })
        }
    }

    /** A December day cell of the date picker. */
    private fun decemberDay(day: Int) = SemanticsMatcher("December $day") { node ->
        val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() +
            " " + node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        words.contains("December") && Regex("\\b$day\\b").containsMatchIn(words)
    }

    private val isSwitch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    // MARK: - Android ended the app (known issue #1542)

    @Test fun anotherDocumentHasItsOwnExpiryAfterAndroidEndedTheApp() {
        val app = AppEnded<ExpiryEdit>(rule) { edit ->
            WithOrgCalendar(calendar) {
                edit?.let { open -> EditExpiryDialog(open, "Expiry date (optional)", Days("2026-12-12"), onCancel = {}, onSave = { calls += "save:$it" }) }
            }
        }
        app.open(ExpiryEdit("insurance", cover))
        rule.onNodeWithTag("subdocs.editExpiry.expiry.toggle").performClick()
        rule.onNodeWithTag("subdocs.editExpiry.expiry.toggle").assertIsOff()
        app.end()
        app.open(ExpiryEdit("insurance", cover.copy(id = "d2", name = "Liability.pdf", expiresOn = "2026-12-20")))
        rule.onNodeWithTag("subdocs.editExpiry.expiry.toggle").assertIsOn()
        rule.onNodeWithTag("subdocs.editExpiry.save").performClick()
        assertEquals(listOf("save:2026-12-20"), calls)
    }

    /** Ended while files were uploading, or their copies went: what is picked next has no expiry until one is set. */
    @Test fun otherFilesHaveNoExpiryAfterAndroidEndedTheApp() {
        lateinit var app: AppEnded<PendingUpload>
        app = AppEnded(rule) { pending ->
            WithOrgCalendar(calendar) {
                pending?.let { open ->
                    UploadDocumentsDialog(
                        open, uploading = false, "Expiry date (optional)", Days("2026-12-12"), onCancel = {},
                        onDay = { day -> app.hold(open.copy(expiresOn = day)) }, onUpload = { calls += "upload:$it" },
                    )
                }
            }
        }
        val insurance = PendingUpload("insurance", "Insurance", listOf(file("Cover.pdf")))
        app.open(insurance)
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").performClick()
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").assertIsOn()
        app.end()
        app.open(PendingUpload("rams", "RAMS", listOf(file("Method.pdf"))))
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").assertIsOff()
        rule.onNodeWithTag("subdocs.upload.confirm").performClick()
        assertEquals(listOf("upload:null"), calls)
        // The same files back with the day chosen for them: `SubcontractorDocumentsControllerTest`.
    }

    /** Somebody else changed the date meanwhile: the sheet opens on it as it is now, never on what was half changed before. */
    @Test fun theSameDocumentsExpiryIsTheOneItHasNowAfterAndroidEndedTheApp() {
        val app = AppEnded<ExpiryEdit>(rule) { edit ->
            WithOrgCalendar(calendar) {
                edit?.let { open -> EditExpiryDialog(open, "Expiry date (optional)", Days("2026-12-12"), onCancel = {}, onSave = { calls += "save:$it" }) }
            }
        }
        app.open(ExpiryEdit("insurance", cover))
        rule.onNodeWithTag("subdocs.editExpiry.expiry.toggle").performClick()
        rule.onNodeWithTag("subdocs.editExpiry.expiry.toggle").assertIsOff()
        app.end()
        app.open(ExpiryEdit("insurance", cover.copy(expiresOn = "2028-01-01")))
        rule.onNodeWithTag("subdocs.editExpiry.expiry.toggle").assertIsOn()
        rule.onNodeWithTag("subdocs.editExpiry.save").performClick()
        assertEquals(listOf("save:2028-01-01"), calls)
    }

    // MARK: - Upload

    @Test fun oneFileShowsItsKindAndNameAndUploadsWithNoExpiry() {
        upload()
        rule.onNodeWithText("Upload document").assertIsDisplayed()
        rule.onNodeWithText("INSURANCE").assertIsDisplayed()
        rule.onNodeWithText("Cover.pdf").assertIsDisplayed()
        rule.onNodeWithText("The date applies to all", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("subdocs.upload.expiry.day").assertDoesNotExist()
        rule.onNodeWithTag("subdocs.upload.confirm").assertTextEquals("Upload").performClick()
        assertEquals(listOf("upload:null"), calls)
    }

    @Test fun severalFilesSayTheDateAppliesToAll() {
        upload(listOf("Cover.pdf", "Site.jpg"))
        rule.onNodeWithText("Upload 2 documents").assertIsDisplayed()
        rule.onNodeWithText("Site.jpg").assertIsDisplayed()
        rule.onNodeWithText("The date applies to all 2 files. Change one later with Edit expiry.").assertIsDisplayed()
    }

    /** iOS's sheet scrolls: with more files than the window has room for, the expiry switch under them is still reached. */
    @Test fun manyFilesLeaveTheExpirySwitchInReach() {
        upload(List(30) { "Certificate ${it + 1}.pdf" })
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").performScrollTo().assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").assertIsOn()
        rule.onNodeWithTag("subdocs.upload.confirm").assertIsDisplayed().performClick()
        assertEquals(listOf("upload:2026-12-12"), calls)
    }

    /** iOS `SubcontractorDocumentUploadSheet` (SubcontractorDocumentsSection.swift:336): two lines at most, then "…". */
    @Test fun aLongFileNameEndsInDots() {
        val name = "Public liability insurance certificate of the northern region ".repeat(4) + ".pdf"
        upload(listOf(name))
        rule.onNodeWithText(name, useUnmergedTree = true).assertTextMatchesIosLimit(lines = 2, ellipsis = true)
    }

    @Test fun cancelCallsCancel() {
        upload()
        rule.onNodeWithTag("subdocs.upload.cancel").assertTextEquals("Cancel").performClick()
        assertEquals(listOf("cancel"), calls)
    }

    @Test fun theExpirySwitchIsNamedForTalkBack() {
        upload()
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").assert(isSwitch).assert(hasText("Expiry date (optional)")).assertIsOff()
    }

    @Test fun turningTheExpiryOnStartsOnTheOrganisationsTodayAndUploadsIt() {
        upload()
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").assertIsOn()
        rule.onNodeWithText("12 Dec 2026", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("subdocs.upload.confirm").performClick()
        assertEquals(listOf("upload:2026-12-12"), calls)
    }

    @Test fun anotherDayCanBePickedOnTheCalendar() {
        upload()
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").performClick()
        rule.onNodeWithTag("subdocs.upload.expiry.day").performClick()
        rule.waitForDayGrid("December 2026")
        rule.onNode(decemberDay(20)).performClick()
        rule.onNodeWithTag("subdocs.upload.expiry.day.ok").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("20 Dec 2026", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("subdocs.upload.confirm").performClick()
        assertEquals(listOf("upload:2026-12-20"), calls)
    }

    @Test fun withNoRulebookTodayItSaysCouldntLoadTheRulesAndSetsNoDay() {
        upload(today = null)
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("subdocs.upload.expiry.day").assertDoesNotExist()
        rule.onNodeWithTag("subdocs.upload.confirm").performClick()
        assertEquals(listOf("upload:null"), calls)
    }

    @Test fun whileUploadingItShowsTheSpinnerAndCancelAndTheSwitchAreOff() {
        upload(uploading = true)
        rule.onNodeWithTag("subdocs.upload.busy").assertIsDisplayed()
        rule.onNodeWithTag("subdocs.upload.confirm").assertDoesNotExist()
        rule.onNodeWithTag("subdocs.upload.cancel").assertIsNotEnabled()
        rule.onNodeWithTag("subdocs.upload.expiry.toggle").assertIsNotEnabled()
    }

    // MARK: - Edit expiry

    @Test fun editExpiryShowsTheDocumentAndItsDayAndSavesIt() {
        editExpiry()
        rule.onNodeWithText("Edit expiry").assertIsDisplayed()
        rule.onNodeWithText("Cover.pdf").assertIsDisplayed()
        rule.onNodeWithTag("subdocs.editExpiry.expiry.toggle").assert(isSwitch).assert(hasText("Expiry date (optional)")).assertIsOn()
        rule.onNodeWithText("1 Jan 2027", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("subdocs.editExpiry.save").assertTextEquals("Save").performClick()
        assertEquals(listOf("save:2027-01-01"), calls)
    }

    @Test fun turningTheExpiryOffSavesNoDay() {
        editExpiry()
        rule.onNodeWithTag("subdocs.editExpiry.expiry.toggle").performClick()
        rule.onNodeWithTag("subdocs.editExpiry.expiry.day").assertDoesNotExist()
        rule.onNodeWithTag("subdocs.editExpiry.save").performClick()
        assertEquals(listOf("save:null"), calls)
    }

    @Test fun aRefusalShowsItsWordsAndCancelCalledCancel() {
        editExpiry(ExpiryEdit("insurance", cover, error = "This document was removed on another device."))
        rule.onNodeWithTag("subdocs.editExpiry.error").assertTextEquals("This document was removed on another device.")
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("cancel"), calls)
    }

    /** iOS `SubcontractorDocumentExpirySheet`: only Save is off while saving; Cancel closes the form and the save carries on. */
    @Test fun whileSavingSaveIsOffAndCancelClosesTheForm() {
        editExpiry(ExpiryEdit("insurance", cover, saving = true))
        rule.onNodeWithTag("subdocs.editExpiry.save").assertIsNotEnabled()
        rule.onNodeWithTag("subdocs.editExpiry.expiry.toggle").assertIsNotEnabled()
        rule.onNodeWithTag("subdocs.editExpiry.cancel").assertIsEnabled().performClick()
        assertEquals("closed once, and nothing saved again", listOf("cancel"), calls)
    }
}
