package us.projectplanner.android.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.MyProfile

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

    @Test fun queuedValuesStandInForTheStoredOnes() {
        val edit = ProfileEdit(queued = QueuedValues(mobile = "0711", vat = "GB9", vatMasked = "•••GB9"))
        val p = profile()
        assertEquals("0711", edit.mobileShown(p))
        assertEquals("GB9", edit.vatSaved(p))
        assertEquals("•••GB9", edit.vatMasked(p))
        assertFalse(edit.dirty(p))
    }

    @Test fun typingIsCutAtTheRulebooksMaximumAndUndoesARemove() {
        val edit = ProfileEdit(maxLength = 5)
        assertEquals(SensitiveDraft(typed = "12345"), edit.typed(SensitiveDraft(removed = true), "1234567"))
        assertEquals(SensitiveDraft(typed = "", removed = true), edit.typed(SensitiveDraft(removed = true), ""))
        assertEquals("1234567", ProfileEdit().typed(SensitiveDraft(), "1234567").typed)
    }
}
