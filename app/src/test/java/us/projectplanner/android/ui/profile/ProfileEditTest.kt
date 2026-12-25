package us.projectplanner.android.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LinkedRowCopyResult
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled

/** My Profile's editor state (text-field glue only; what is written is the rulebook's). */
class ProfileEditTest {
    private fun profile(mobile: String = "0700", vat: String = "GB123", utr: String = "", billing: Boolean = true) = MyProfile(
        displayName = "Ann", email = "ann@example.com", mobile = mobile, photoUrl = null, organizationName = "Acme",
        rateBasis = null, rate = null, employment = null, qualifications = emptyList(), billingVisible = billing,
        vat = "•••123", utr = "", exportOptionLabel = "Include", mobileSaved = mobile, vatSaved = vat, utrSaved = utr,
    )

    @Test fun aSensitiveDraftSavesWhatWasTypedElseBlankAfterRemoveElseTheSavedValue() {
        assertEquals("GB9", SensitiveDraft(typed = " GB9 ").valueToSave("GB1"))
        assertEquals("", SensitiveDraft(removed = true).valueToSave("GB1"))
        assertEquals("GB1", SensitiveDraft().valueToSave("GB1"))
        assertFalse(SensitiveDraft().isDirty("GB1"))
        assertTrue(SensitiveDraft(removed = true).isDirty("GB1"))
        assertFalse(SensitiveDraft(removed = true).isDirty(""))
    }

    @Test fun theMobileIsDirtyOnlyWhenTheTrimmedDraftDiffers() {
        val p = profile()
        assertFalse(ProfileEdit().dirty(p))
        assertFalse(ProfileEdit(mobile = " 0700 ").mobileDirty(p))
        assertTrue(ProfileEdit(mobile = "0711").mobileDirty(p))
        assertEquals("0700", ProfileEdit().mobileShown(p))
    }

    @Test fun billingIsNeverDirtyWhenTheRulebookHidesIt() {
        val hidden = profile(billing = false)
        assertFalse(ProfileEdit(vat = SensitiveDraft(typed = "GB9")).billingDirty(hidden))
        assertTrue(ProfileEdit(vat = SensitiveDraft(typed = "GB9")).billingDirty(profile()))
    }

    /** Review of #718: the numbers could not be read, so a typed VAT must not be sent with a blank UTR beside it. */
    @Test fun billingThatCouldNotBeReadIsNeverSaved() {
        val unread = profile(vat = "", utr = "").copy(billingLoaded = false)
        val typed = ProfileEdit(vat = SensitiveDraft(typed = "GB9"))
        assertFalse(typed.billingDirty(unread))
        assertFalse(typed.dirty(unread))
        assertTrue("the mobile number still saves", typed.copy(mobile = "0711").dirty(unread))
        assertTrue("the server's answer opens it", typed.billingDirty(unread.copy(billingLoaded = true)))
    }

    @Test fun queuedValuesStandInForTheStoredOnes() {
        val edit = ProfileEdit(queued = QueuedValues(mobile = "0711", vat = "GB9", vatMasked = "•••GB9"))
        val p = profile()
        assertEquals("0711", edit.mobileShown(p))
        assertEquals("GB9", edit.vatSaved(p))
        assertEquals("•••GB9", edit.vatMasked(p))
        assertFalse(edit.dirty(p))
    }

    @Test fun aQueuedMobileIsTheBaseSoPuttingBackTheStoredNumberIsAChange() {
        // Stored A, queued B (offline, not sent yet), the person types A again: a save is needed, or B is replayed.
        val p = profile(mobile = "0700")
        val edit = ProfileEdit(mobile = "0700", queued = QueuedValues(mobile = "0711"))
        assertEquals("0711", edit.savedMobile(p))
        assertTrue(edit.mobileDirty(p))
        assertTrue(edit.dirty(p))
        assertFalse(ProfileEdit(mobile = "0711", queued = QueuedValues(mobile = "0711")).mobileDirty(p))
    }

    @Test fun theUnmaskedBillingValuesNeverPrint() {
        val printed = profile(vat = "GB123", utr = "98765").toString()
        assertFalse(printed.contains("GB123"))
        assertFalse(printed.contains("98765"))
        assertTrue(printed.contains("vatSaved=***"))
        assertTrue(printed.contains("utrSaved=***"))
    }

    @Test fun typingIsCutAtTheRulebooksMaximumAndUndoesARemove() {
        val edit = ProfileEdit(maxLength = 5)
        assertEquals(SensitiveDraft(typed = "12345"), edit.typed(SensitiveDraft(removed = true), "1234567"))
        assertEquals(SensitiveDraft(typed = "", removed = true), edit.typed(SensitiveDraft(removed = true), ""))
        assertEquals("1234567", ProfileEdit().typed(SensitiveDraft(), "1234567").typed)
    }

    // iOS `LinkedRowCopyResult.errorMessage`: only a failed or unanswered copy replaces "Mobile number saved.".
    @Test fun onlyAFailedOrUnansweredRowCopyLeavesANote() {
        assertEquals(ProfileNote.RowCopyFailed(null), LinkedRowCopyResult.RulesUnavailable.rowCopyNote())
        assertEquals(ProfileNote.RowCopyFailed("denied"), LinkedRowCopyResult.Failed("denied").rowCopyNote())
        listOf(
            LinkedRowCopyResult.NotOperative,
            LinkedRowCopyResult.NoRow,
            LinkedRowCopyResult.RowGone("r"),
            LinkedRowCopyResult.NothingToWrite("r"),
            LinkedRowCopyResult.Written("r"),
            LinkedRowCopyResult.PendingSync("r"),
        ).forEach { assertNull(it.toString(), it.rowCopyNote()) }
    }

    @Test fun discardingDropsTheDraftsAndNotesButKeepsWhatWasQueued() {
        val p = profile()
        val queued = QueuedValues(mobile = "0711")
        val edit = ProfileEdit(
            mobile = "0799", vat = SensitiveDraft(typed = "GB9"), utr = SensitiveDraft(removed = true), queued = queued,
            mobileNote = ProfileNote.Saved, billingNote = ProfileNote.SavedOffline, notKept = ProfileNote.NotKept(vat = true, utr = false), maxLength = 20,
        )
        assertTrue(edit.dirty(p))
        val left = edit.discarded()
        assertFalse(left.dirty(p))
        assertNull(left.mobile)
        assertEquals(SensitiveDraft(), left.vat)
        assertEquals(SensitiveDraft(), left.utr)
        assertNull(left.mobileNote)
        assertNull(left.billingNote)
        assertNull(left.notKept)
        assertEquals(queued, left.queued)
        assertEquals(20, left.maxLength)
    }

    /** Known issue #810: Android closed the app behind the photo's camera. The numbers never go to the phone's disk. */
    @Test fun theMobileComesBackAndThePrivateNumbersAreSaidNotToBeKept() {
        assertNull(ProfileEdit().filled())
        val typed = ProfileEdit(mobile = "0799", vat = SensitiveDraft(typed = "GB999"), utr = SensitiveDraft(typed = "9876543210"))
        val text = typed.filled()!!.asFilled()
        assertFalse(text, "GB999" in text || "9876543210" in text)

        val back = ProfileEdit(maxLength = 20).back(readFilled<FilledProfile>(text)!!)
        assertEquals(ProfileEdit(mobile = "0799", notKept = ProfileNote.NotKept(vat = true, utr = true), maxLength = 20), back)
        assertEquals("closed again before it was typed again: still said", back.notKept, ProfileEdit().back(back.filled()!!).notKept)

        // Only one was typed, and the other removed: a Remove is no number, so it stays pressed.
        val one = ProfileEdit(vat = SensitiveDraft(removed = true), utr = SensitiveDraft(typed = "9876543210"))
        assertEquals(ProfileEdit(vat = SensitiveDraft(removed = true), notKept = ProfileNote.NotKept(vat = false, utr = true)), ProfileEdit().back(one.filled()!!))

        // What was typed since stays, and nothing is said over it.
        val since = ProfileEdit(mobile = "0711", vat = SensitiveDraft(typed = "GB1"))
        assertEquals(since, since.back(typed.filled()!!))
    }

    /** The line names what is still to be entered again. Entering one number, or a Save and what it says, does not clear the other. */
    @Test fun whatWasNotKeptIsSaidUntilItIsEnteredAgain() {
        val both = ProfileEdit(mobile = "0799", billingNote = ProfileNote.Saved, notKept = ProfileNote.NotKept(vat = true, utr = true))
        val vat = SensitiveDraft(typed = "GB999")
        val utr = SensitiveDraft(typed = "9876543210")
        val vatTyped = both.withVat(vat)
        assertEquals("the last Save's words go, the other number's line stays", both.copy(vat = vat, billingNote = null, notKept = ProfileNote.NotKept(vat = false, utr = true)), vatTyped)
        assertEquals(ProfileNote.NotKept(vat = true, utr = false), both.withUtr(utr).notKept)
        assertNull(vatTyped.withUtr(utr).notKept)
        assertNull(ProfileEdit().withVat(vat).notKept)

        // The VAT number saved, or refused: its own words, and the UTR number is still asked for, also after the app closes again.
        for (said in listOf(ProfileNote.Saved, ProfileNote.SavedOffline, ProfileNote.Failed("offline"))) {
            val after = vatTyped.copy(vat = SensitiveDraft(), mobile = null, billingNote = said)
            assertEquals(ProfileNote.NotKept(vat = false, utr = true), after.notKept)
            assertEquals(after.notKept, ProfileEdit().back(after.filled()!!).notKept)
        }
    }
}
