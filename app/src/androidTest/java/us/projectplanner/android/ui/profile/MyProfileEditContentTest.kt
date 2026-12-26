package us.projectplanner.android.ui.profile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** My Profile's editors (A18, wave 3 slice 1) for fixed states. */
@RunWith(AndroidJUnit4::class)
class MyProfileEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun profile(billing: Boolean = true) = MyProfile(
        displayName = "Ann Smith", email = "ann@example.com", mobile = "0700", photoUrl = null, organizationName = "Acme",
        rateBasis = null, rate = null, employment = null, qualifications = emptyList(), billingVisible = billing,
        vat = "•••• 1234", utr = "", exportOptionLabel = "Include tax IDs", mobileSaved = "0700", vatSaved = "GB1234", utrSaved = "",
    )

    @Test fun theMobileNumberCanBeTypedAndSaveWaitsForAChange() {
        val typed = mutableListOf<String>()
        rule.setContent {
            MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, actions = ProfileActions(onMobile = { typed += it }))
        }
        rule.onNodeWithTag("settingsProfileDetail.save").assertIsNotEnabled()
        rule.onNodeWithTag("settingsProfileDetail.mobileNumber").performTextInput("1")
        assertEquals(1, typed.size)
    }

    /** Known issue #1562: a number typed back follows the stored one again, but never under what is being typed. Failed before: a key was lost. */
    @Test fun theMobileNumberKeepsWhatIsTypedUntilItIsLeft() {
        var stored by mutableStateOf("0700")
        rule.setContent { MyProfileContent(AccountLoad.Ready(profile().copy(mobile = stored, mobileSaved = stored)), onBack = {}) }
        val box = rule.onNodeWithTag("settingsProfileDetail.mobileNumber")
        box.requestFocus()
        stored = "0701"
        box.assertTextContains("0701")
        box.performTextReplacement("0799")
        stored = "0702"
        rule.waitForIdle()
        box.assertTextContains("0799")
        rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("sensitiveField.settingsProfileDetail.vatNumber.input"))
        rule.onNodeWithTag("sensitiveField.settingsProfileDetail.vatNumber.input").requestFocus()
        rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("settingsProfileDetail.mobileNumber"))
        box.assertTextContains("0702")
    }

    /**
     * Known issue #471: the measures of iOS `SettingsHubChrome` (a card's rows 14 inside its sides, a line between them the
     * same at both ends, the Billing title 14 under the card) and `SettingsStickySaveBar` (52 high). Fails without the
     * fix: the rows stood 16 inside and the button was 50 high.
     */
    @Test fun theCardsHaveTheIphonesMeasures() {
        rule.setContent { MyProfileContent(AccountLoad.Ready(profile()), onBack = {}) }
        fun left(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot().left
        assertEquals((16 + 14).dp.value, left("Name").value, 0.6f)
        assertEquals((16 + 14).dp.value, left("Mobile number").value, 0.6f)
        assertEquals("the title is 4 inside the page's edge", (16 + 4).dp.value, left("PROFILE IMAGE").value, 0.6f)
        val save = rule.onNodeWithTag("settingsProfileDetail.save").getUnclippedBoundsInRoot()
        assertEquals(52f, (save.bottom - save.top).value, 0.6f)
    }

    /** 1.195.0: in a company that is not their own, its number of them, or why there is none; one that was not read is not typed over. */
    @Test fun theNumberThisCompanyHasOrWhyThereIsNone() {
        val states = listOf("…" to false, "Not loaded" to false, "Not set" to true)
        var state by mutableStateOf(states.first())
        val none = profile().copy(mobile = null, mobileSaved = "")
        rule.showUnderEachCondition(content = { MyProfileContent(AccountLoad.Ready(none.copy(mobileNoneText = state.first, detailsRead = state.second)), onBack = {}) }) {
            for (shown in states) {
                rule.runOnIdle { state = shown }
                rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("settingsProfileDetail.mobileNumber"))
                rule.onNodeWithText(shown.first).assertTextNotCut()
                rule.onNodeWithTag("settingsProfileDetail.mobileNumber").apply { if (shown.second) assertIsEnabled() else assertIsNotEnabled() }
            }
        }
    }

    /** iOS `SettingsStickySaveBar`: what Save does, until something is changed; then that it would be lost. */
    @Test fun theBarSaysWhatSaveDoesAsIos() {
        var edit by mutableStateOf(ProfileEdit())
        rule.setContent { MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, edit = edit) }
        rule.onNodeWithTag("settingsProfileDetail.save.sentence").assertTextEquals("Changes are only saved when you press Save.")
        rule.runOnIdle { edit = ProfileEdit(mobile = "0711") }
        rule.onNodeWithTag("settingsProfileDetail.save.sentence").assertTextEquals("Save your changes, or they will be lost if you leave.")
    }

    /** Known issue #810: typed when Android closed the app, never kept, and said in plain words on every phone. */
    @Test fun aPrivateNumberThatWasNotKeptIsSaid() {
        val tag = "settingsProfileDetail.billingNotKept"
        val shown = listOf(
            ProfileNote.NotKept(vat = true, utr = false) to "The VAT number you typed was not kept when the app closed, because it is private. Type it again.",
            ProfileNote.NotKept(vat = false, utr = true) to "The UTR number you typed was not kept when the app closed, because it is private. Type it again.",
            ProfileNote.NotKept(vat = true, utr = true) to "The VAT and UTR numbers you typed were not kept when the app closed, because they are private. Type them again.",
        )
        val note = mutableStateOf(shown.first().first)
        rule.showUnderEachCondition(content = { MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, edit = ProfileEdit(notKept = note.value)) }) { condition ->
            for ((said, words) in shown) {
                note.value = said
                rule.waitForIdle()
                rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertTextEquals(words)
                rule.textOf(tag).assertTextNotCut()
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
        }
    }

    /** One number entered again and saved: that is said, and the other one is still asked for. */
    @Test fun aSaveDoesNotHideTheNumberStillToBeEntered() {
        rule.setContent {
            MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, edit = ProfileEdit(billingNote = ProfileNote.Saved, notKept = ProfileNote.NotKept(vat = false, utr = true)))
        }
        for (tag in listOf("settingsProfileDetail.billingNotKept", "settingsProfileDetail.billingMessage")) {
            rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag(tag))
            rule.onNodeWithTag(tag).assertExists()
        }
    }

    @Test fun aChangedMobileTurnsSaveOn() {
        var saved = 0
        rule.setContent {
            MyProfileContent(
                AccountLoad.Ready(profile()), onBack = {}, edit = ProfileEdit(mobile = "0711"),
                actions = ProfileActions(onSave = { saved++ }),
            )
        }
        rule.onNodeWithTag("settingsProfileDetail.save").assertIsEnabled().performClick()
        assertEquals(1, saved)
    }

    @Test fun theSavedVatShowsMaskedWithRemove() {
        val removed = mutableListOf<Boolean>()
        rule.setContent {
            MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, actions = ProfileActions(onVatRemoved = { removed += it }))
        }
        rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("sensitiveField.settingsProfileDetail.vatNumber.value"))
        rule.onNodeWithTag("sensitiveField.settingsProfileDetail.vatNumber.value").assertTextEquals("•••• 1234")
        rule.onNodeWithTag("sensitiveField.settingsProfileDetail.vatNumber.remove").performClick()
        assertEquals(listOf(true), removed)
    }

    @Test fun noBillingEditorsWhenTheRulebookHidesThem() {
        rule.setContent { MyProfileContent(AccountLoad.Ready(profile(billing = false)), onBack = {}) }
        rule.onNodeWithTag("sensitiveField.settingsProfileDetail.vatNumber.input").assertDoesNotExist()
    }

    // Web My Profile, `taxIdsState` "failed": its words in place of both fields (review of #718).
    @Test fun billingDetailsThatCouldNotBeReadShowNoFields() {
        rule.showUnderEachCondition(content = {
            MyProfileContent(AccountLoad.Ready(profile().copy(vat = "", vatSaved = "", billingLoaded = false)), onBack = {})
        }) { condition ->
            rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("settingsProfileDetail.billingNotLoaded"))
            rule.onNodeWithTag("settingsProfileDetail.billingNotLoaded").assertIsDisplayed()
                .assertTextEquals("Billing details could not be loaded. Try again later.").assertTextNotCut()
            rule.onNodeWithTag("sensitiveField.settingsProfileDetail.vatNumber.input").assertDoesNotExist()
            rule.onNodeWithTag("sensitiveField.settingsProfileDetail.utrNumber.input").assertDoesNotExist()
            if (condition.dark) rule.textOf("settingsProfileDetail.billingNotLoaded").assertStandsOutInDark()
        }
    }

    /** 1.189.0: a company open that is not their own, which has set neither yet: said in place of the rate and the type. */
    @Test fun aRateAndTypeThisCompanyHasNotSetSaySo() {
        rule.showUnderEachCondition(content = {
            MyProfileContent(AccountLoad.Ready(profile().copy(rateNotSet = "Rate not set", employment = "Not set")), onBack = {})
        }) { condition ->
            for ((tag, words) in listOf("settingsProfileDetail.rate" to "Rate not set", "settingsProfileDetail.employmentType" to "Not set")) {
                rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertIsDisplayed()
                rule.onNodeWithText(words).assertIsDisplayed().assertTextNotCut()
                if (condition.dark) rule.onNodeWithText(words).assertStandsOutInDark()
            }
            rule.onNodeWithTag("settingsProfileDetail.payNotRead").assertDoesNotExist()
        }
    }

    /** Their pay here could not be read: Edit user's words, no rate and no type, and Retry asks again. */
    @Test fun payThatCouldNotBeReadSaysSoWithRetry() {
        val words = "This person's pay here could not be read. Check your connection and try again."
        var retried = 0
        rule.showUnderEachCondition(content = {
            MyProfileContent(AccountLoad.Ready(profile().copy(payNotRead = words)), onBack = {}, actions = ProfileActions(onRetryPay = { retried++ }))
        }) { condition ->
            val before = retried
            rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("settingsProfileDetail.payNotRead.retry"))
            rule.onNodeWithTag("settingsProfileDetail.payNotRead.retry").assertUsable().performClick()
            assertEquals(before + 1, retried)
            rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("settingsProfileDetail.payNotRead"))
            rule.onNodeWithTag("settingsProfileDetail.payNotRead").assertTextEquals(words).assertTextNotCut()
            if (condition.dark) rule.textOf("settingsProfileDetail.payNotRead").assertStandsOutInDark()
            for (tag in listOf("settingsProfileDetail.rate", "settingsProfileDetail.employmentType")) rule.onNodeWithTag(tag).assertDoesNotExist()
        }
    }

    @Test fun aRefusedSaveSaysWhy() {
        rule.setContent {
            MyProfileContent(
                AccountLoad.Ready(profile()), onBack = {},
                edit = ProfileEdit(mobileNote = ProfileNote.Failed("Missing or insufficient permissions.")),
            )
        }
        rule.onNodeWithText("Could not save your mobile number: Missing or insufficient permissions.").assertIsDisplayed()
    }

    // iOS `LinkedRowCopyResult.errorMessage`: the number is saved, the Operatives row copy is not.
    @Test fun aFailedRowCopySaysSoInsteadOfSaved() {
        rule.setContent {
            MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, edit = ProfileEdit(mobileNote = ProfileNote.RowCopyFailed("Missing or insufficient permissions.")))
        }
        rule.onNodeWithText("Saved. Updating your Operatives record failed: Missing or insufficient permissions.").assertIsDisplayed()
    }

    @Test fun anUnansweredRowCopySaysTheRulesCouldNotBeRead() {
        rule.setContent {
            MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, edit = ProfileEdit(mobileNote = ProfileNote.RowCopyFailed(null)))
        }
        rule.onNodeWithText("Saved. Updating your Operatives record failed: the rules could not be read on this phone.").assertIsDisplayed()
    }

    // iOS `SettingsProfileDetailView`: "Change" beside the photo opens the "Profile photo" choice.
    @Test fun changeIsBesideThePhoto() {
        var changes = 0
        rule.setContent { MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, actions = ProfileActions(onChangePhoto = { changes++ })) }
        rule.onNodeWithTag("settingsProfileDetail.change").assertIsDisplayed().performClick()
        assertEquals(1, changes)
    }

    @Test fun whileUploadingASpinnerReplacesChange() {
        rule.setContent { MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, photo = ProfilePhotoUi(uploading = true)) }
        rule.onNodeWithTag("settingsProfileDetail.photoUploading").assertIsDisplayed()
        rule.onNodeWithTag("settingsProfileDetail.change").assertDoesNotExist()
    }

    // iOS `confirmationDialog("Profile photo")`: Take Photo only with a camera, Photo Library, Cancel.
    @Test fun theChoiceOffersTakePhotoOnlyWithACamera() {
        var library = 0
        rule.setContent {
            MyProfileContent(
                AccountLoad.Ready(profile()), onBack = {}, photo = ProfilePhotoUi(choosing = true),
                actions = ProfileActions(onTakePhoto = null, onPhotoLibrary = { library++ }),
            )
        }
        rule.onNodeWithTag("settingsProfileSheetsModifier.takePhoto").assertDoesNotExist()
        rule.onNodeWithText("Photo Library").performClick()
        rule.onNodeWithText("Cancel").assertIsDisplayed()
        assertEquals(1, library)
    }

    @Test fun theAlertSaysWhatIOSSays() {
        rule.setContent {
            MyProfileContent(
                AccountLoad.Ready(profile()), onBack = {},
                photo = ProfilePhotoUi(alert = PhotoAlert.CouldNotUpload("Profile photo is too large. It must be 2 MB or smaller.")),
            )
        }
        rule.onNodeWithText("Could not upload profile photo: Profile photo is too large. It must be 2 MB or smaller.").assertIsDisplayed()
        rule.onNodeWithTag("settingsProfileSheetsModifier.ok").assertIsDisplayed()
    }

    /** iOS `SensitiveFieldEditor`: a number shown, removed and taken back with Undo is masked again. */
    @Test fun aNumberTakenBackWithUndoIsMaskedAgain() {
        val draft = mutableStateOf(SensitiveDraft())
        rule.setContent {
            SensitiveEditor(
                label = "VAT number", placeholder = "If VAT registered", saved = "GB123456789", masked = "•••• 6789", draft = draft.value,
                enabled = true, tag = "vat", onType = {}, onRemoved = { draft.value = draft.value.copy(removed = it) },
            )
        }
        rule.onNodeWithTag("sensitiveField.vat.value").assertTextEquals("•••• 6789")
        rule.onNodeWithTag("sensitiveField.vat.toggle").performClick()
        rule.onNodeWithTag("sensitiveField.vat.value").assertTextEquals("GB123456789")
        rule.onNodeWithTag("sensitiveField.vat.remove").performClick()
        rule.onNodeWithTag("sensitiveField.vat.value").assertDoesNotExist()
        rule.onNodeWithTag("sensitiveField.vat.undo").performClick()
        rule.onNodeWithTag("sensitiveField.vat.value").assertTextEquals("•••• 6789")
    }

    /** iOS `profileValueRow`: a gap always stays between a title and its value, however long the value is. */
    @Test fun aLongValueNeverTouchesItsTitle() {
        val email = "alexandra.featherstonehaugh@northern-electrical-contractors.co.uk"
        val company = "Featherstonehaugh and Daughters Mechanical and Electrical Contractors Ltd"
        rule.setContent {
            OnPhone(1f, dark = false, size = SmallPhoneSize) {
                MyProfileContent(AccountLoad.Ready(profile().copy(email = email, organizationName = company)), onBack = {})
            }
        }
        listOf(Triple("email", "Email", email), Triple("organisation", "Organisation", company)).forEach { (row, title, value) ->
            val tag = "settingsProfileDetail.$row"
            rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag(tag))
            fun bounds(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).getUnclippedBoundsInRoot()
            val gap = bounds(value).left - bounds(title).right
            // An email too wide for its side goes under its title (`TwoSides`).
            assertTrue("$title and its value are $gap apart", gap >= 11.dp || bounds(value).top >= bounds(title).bottom)
        }
    }

    /** At the largest text the title used to leave its value a strip too narrow for a word. */
    @Test fun aValueKeepsItsWordsWholeUnderEachCondition() = rule.showUnderEachCondition(content = {
        MyProfileContent(AccountLoad.Ready(profile().copy(organizationName = "Northern Electrical Contractors Ltd")), onBack = {})
    }) {
        rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("settingsProfileDetail.organisation"))
        rule.assertTextsNotCut("settingsProfileDetail.organisation")
    }

    @Test fun changeTheNumberAndSaveStayUsableUnderEachCondition() {
        var saves = 0
        rule.showUnderEachCondition(content = {
            MyProfileContent(AccountLoad.Ready(profile()), onBack = {}, edit = ProfileEdit(mobile = "0711"), actions = ProfileActions(onSave = { saves++ }))
        }) {
            rule.onNodeWithTag("settingsProfileDetail.change").assertUsable()
            rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("settingsProfileDetail.mobileNumber"))
            rule.onNodeWithTag("settingsProfileDetail.mobileNumber").assertUsable()
            rule.onNodeWithTag("settingsProfileDetail.save").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, saves)
    }
}
