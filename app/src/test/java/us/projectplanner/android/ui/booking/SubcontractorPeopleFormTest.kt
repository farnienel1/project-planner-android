package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * "Operatives on site" form state. The firm and the booking are the readers' answers from the packed script
 * (`booking-editor-c2-canned.json`: `parseSubcontractorDocument`, `parseSubcontractorBookingDocument`).
 */
class SubcontractorPeopleFormTest {
    private val canned = Json.parseToJsonElement(javaClass.getResource("/booking-editor-c2-canned.json")!!.readText()).jsonObject
    private val firm = canned["firm"]!!.jsonObject
    private val booking = canned["parseSub"]!!.jsonObject

    @Test fun theSectionIsTheFirmsContactsWithTheStoredTicks() {
        val people = SubcontractorPeopleForm.people("Acme Sparks", firm, booking)!!
        assertEquals(
            listOf(SubcontractorContact("c-ann", "Ann Spark", "ann@example.test"), SubcontractorContact("c-bob", "Bob Wire", "")),
            people.contacts,
        )
        assertEquals(listOf("c-ann"), people.storedContactIds)
    }

    @Test fun noFirmOrNoContactsMeansNoSection() {
        assertNull(SubcontractorPeopleForm.people("Acme Sparks", null, booking))
        assertNull(SubcontractorPeopleForm.people("Acme Sparks", JsonObject(firm - "contacts"), booking))
    }

    @Test fun aTickTogglesAndOnlyAChangeIsSent() {
        val ticked = SubcontractorPeopleForm.toggle(listOf("c-ann"), "c-bob")
        assertEquals(listOf("c-ann", "c-bob"), ticked)
        assertEquals(listOf("c-ann", "c-bob"), SubcontractorPeopleForm.changed(listOf("c-ann"), ticked))
        assertNull(SubcontractorPeopleForm.changed(listOf("c-ann"), SubcontractorPeopleForm.toggle(ticked, "c-bob")))
        // The same ids in another order are not a change (iOS stores a set).
        assertNull(SubcontractorPeopleForm.changed(listOf("c-bob", "c-ann"), listOf("c-ann", "c-bob")))
        // Everyone unticked: firm-wide attendance, an empty list.
        assertEquals(emptyList<String>(), SubcontractorPeopleForm.changed(listOf("c-ann"), SubcontractorPeopleForm.toggle(listOf("c-ann"), "c-ann")))
    }
}
