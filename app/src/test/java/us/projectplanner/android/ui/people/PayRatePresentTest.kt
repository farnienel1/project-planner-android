package us.projectplanner.android.ui.people

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.PayRateNotice

/**
 * The pay-rate notice keeps the data layer's state and names each person as iOS (name, else email), with the id Edit
 * user opens (iOS `directEditUser`).
 */
class PayRatePresentTest {
    private fun person(id: String, name: String?, email: String) = JsonObject(buildMap {
        put("id", JsonPrimitive(id))
        put("email", JsonPrimitive(email))
        name?.let { put("displayName", JsonPrimitive(it)) }
    })

    @Test fun theStatesPassThrough() {
        assertEquals(PayRateUi.Loading, payRateUi(PayRateNotice.Loading))
        assertEquals(PayRateUi.RulesUnavailable, payRateUi(PayRateNotice.RulesUnavailable))
        assertEquals(PayRateUi.Hidden, payRateUi(PayRateNotice.Hidden))
    }

    @Test fun eachPersonIsNamedOrElseTheirEmail() {
        val notice = PayRateNotice.Shown(listOf(person("sam", "Sam Self", "sam@example.test"), person("una", " ", "una@example.test")), "Set a rate")
        assertEquals(PayRateUi.Shown("Set a rate", listOf(NoticePerson("sam", "Sam Self"), NoticePerson("una", "una@example.test"))), payRateUi(notice))
    }

    @Test fun aTypeNobodyHasChosenGoesOnToTheTitle() {
        assertEquals(PayRateUi.Shown("Set a rate", listOf(NoticePerson("sam", "Sam Self")), typeNotSet = true), payRateUi(PayRateNotice.Shown(listOf(person("sam", "Sam Self", "sam@example.test")), "Set a rate", typeNotSet = true)))
    }

    @Test fun aPersonWithNoIdIsListedWithAnEmptyId() {
        val nameless = JsonObject(mapOf("email" to JsonPrimitive("x@example.test")))
        assertEquals(NoticePerson("", "x@example.test"), noticePersonOf(nameless))
    }
}
