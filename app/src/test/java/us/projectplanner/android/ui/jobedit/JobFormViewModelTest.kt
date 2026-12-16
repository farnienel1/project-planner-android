package us.projectplanner.android.ui.jobedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.FormManager
import us.projectplanner.android.data.JobFormInput
import us.projectplanner.android.rulebook.JobManagerCandidate

/** The form's presentation (iOS `requiredFilledCount`, `isFormValid`, `applyMutualExclusion`, `pickerRows`, `applyingPicks`). */
class JobFormViewModelTest {
    private val mo = JobManagerCandidate("u-mo", listOf("u-mo"), "mo@example.com", "Mo Manager", "manager")
    private val al = JobManagerCandidate("u-al", listOf("u-al"), "al@example.com", "Al Admin", "admin")
    private val former = FormManager(id = "old-id", candidateId = null, name = "Fay Former", email = "fay@example.com", note = "Former manager — no longer a manager")
    private val moOnForm = FormManager(id = "MO-STORED", candidateId = "u-mo", name = "Mo Manager", email = "mo@example.com", note = null)

    private val full = JobFormInput(
        jobNumber = "P-1", siteName = "High Street", addressLine1 = "1 High St", townCity = "London", postcode = "SW1X 9HR",
        startDayKey = "2027-01-01", endDayKey = "2027-01-15", clientId = "c1", managers = listOf(moOnForm),
    )

    @Test fun allSevenRequiredFieldsCount() {
        assertEquals(7, JobFormViewModel.requiredFilled(full))
        assertEquals(0, JobFormViewModel.requiredFilled(JobFormInput()))
    }

    @Test fun aPinStandsForTheThreeAddressFields() {
        val pinned = full.copy(addressLine1 = "", townCity = "", postcode = "", usesPin = true, latitude = 51.5, longitude = -0.1)
        assertEquals(7, JobFormViewModel.requiredFilled(pinned))
    }

    @Test fun blankTextDoesNotCount() {
        assertEquals(6, JobFormViewModel.requiredFilled(full.copy(siteName = "   ")))
        assertEquals(6, JobFormViewModel.requiredFilled(full.copy(managers = emptyList())))
    }

    @Test fun editNeedsReferenceSiteClientAndAPlace() {
        assertTrue(JobFormViewModel.editValid(full))
        assertFalse(JobFormViewModel.editValid(full.copy(clientId = null)))
        assertFalse(JobFormViewModel.editValid(full.copy(postcode = "")))
        assertFalse(JobFormViewModel.editValid(full.copy(usesPin = true, latitude = null, longitude = null)))
        assertTrue(JobFormViewModel.editValid(full.copy(usesPin = true, latitude = 51.5, longitude = -0.1)))
    }

    @Test fun switchingToAPinKeepsTheAddressAsideAndBringsItBack() {
        val (pinMode, kept) = JobFormViewModel.switchLocation(full, pin = true, backup = null)
        assertTrue(pinMode.usesPin)
        assertEquals("", pinMode.addressLine1)
        assertEquals("", pinMode.postcode)
        assertEquals(full, kept)
        val (back, _) = JobFormViewModel.switchLocation(pinMode, pin = false, backup = kept)
        assertFalse(back.usesPin)
        assertEquals("1 High St", back.addressLine1)
        assertEquals("SW1X 9HR", back.postcode)
    }

    @Test fun switchingBackFromASetPinClearsItAndLeavesTheAddressEmpty() {
        val pinned = full.copy(usesPin = true, addressLine1 = "", townCity = "", postcode = "", latitude = 51.5, longitude = -0.1)
        val (back, _) = JobFormViewModel.switchLocation(pinned, pin = false, backup = full)
        assertNull(back.latitude)
        assertNull(back.longitude)
        assertEquals("", back.addressLine1)
    }

    @Test fun pickRowsListTheFormFirstThenCandidatesOnce() {
        val rows = JobFormViewModel.pickerRows(listOf(moOnForm, former), listOf(mo, al))
        assertEquals(listOf("u-mo", "old-id", "u-al"), rows.map { it.key })
        assertEquals("Former manager — no longer a manager", rows[1].note)
    }

    @Test fun applyingPicksKeepsTheStoredSpellingAndAddsNewOnesInListOrder() {
        val picked = JobFormViewModel.applyingPicks(listOf(moOnForm, former), listOf(mo, al), setOf("u-mo", "u-al"))
        assertEquals(listOf("MO-STORED", "u-al"), picked.map { it.id })
        assertEquals("u-al", picked[1].candidateId)
    }

    @Test fun untickingEveryoneLeavesNoManagers() {
        assertTrue(JobFormViewModel.applyingPicks(listOf(moOnForm), listOf(mo), emptySet()).isEmpty())
    }

    /** The job document and the form's checks aren't in the rulebook yet (web P222): every way in stays off. */
    @Test fun theWaysInAreOffUntilTheRulebookBuildsTheJob() {
        assertFalse(JobEditFlags.ENABLED)
    }
}
