package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The materials WhatsApp wrappers (MaterialWhatsAppRules.kt, parity A49) answer from the real packed rulebook: the
 * message, the wa.me number and link, the refusal reasons (`materialWhatsAppRows`) and the default required delivery
 * (`defaultMaterialDeliveryRequiredAt`). iOS twins: `MaterialWhatsAppRulebook.rows(for:)`,
 * `CanonicalBusinessEngine.defaultMaterialDeliveryRequiredAt` (iOS `MaterialsTimesheetsParityTests`).
 */
@RunWith(AndroidJUnit4::class)
class MaterialWhatsAppRulesTest {
    private val engine get() = TestEngine.engine

    private val zone = "Europe/London"

    private suspend fun pipe(): JsonObject {
        val doc = JsonObject(
            mapOf(
                "material" to JsonPrimitive("Pipe"), "quantity" to JsonPrimitive(2), "unit" to JsonPrimitive("Length"),
                "brand" to JsonPrimitive("N/A"), "productCode" to JsonPrimitive("P1"), "projectId" to JsonPrimitive("j1"),
                "date" to JsonPrimitive("2026-12-10"), "status" to JsonPrimitive("draft"),
            ),
        )
        return engine.parseMaterialLines(listOf(StoredDocument("m1", doc)), zone)!!.single()
    }

    private suspend fun input(type: String, phone: String, deliveryAt: String?, timeZone: String = zone) = MaterialWhatsAppInput(
        requestType = type, organisationName = "TEST Electrical", requestingUserName = "Ada Admin", jobNumber = "P-104",
        projectName = "Acme House", projectAddress = "1 High Street\nLeeds", deliveryAt = deliveryAt, countryCode = "GB",
        timeZone = timeZone, materials = listOf(materialWhatsAppLine(pipe())),
        recipients = listOf(MaterialWhatsAppRecipient("c1", "Sam", "TEST-Supplies", phone)),
    )

    @Test fun anOrderToAMobileOpensWhatsAppWithTheMessage() = runTest {
        val delivery = engine.defaultMaterialDeliveryRequiredAt("2026-12-10T12:00:00.000Z", zone)
        assertEquals("2026-12-11T08:00:00.000Z", delivery)
        val row = engine.materialWhatsAppRows(input("order", "07700 900123", delivery))!!.single()
        assertEquals("c1", row.recipientId)
        assertTrue(row.ok)
        assertEquals("447700900123", row.digits)
        assertNull(row.reason)
        assertTrue(row.url!!.startsWith("https://wa.me/447700900123?text=Hi%20Sam%2C"))
        assertEquals(
            "Hi Sam,\n\nPlease see the following material order from TEST Electrical.\n\nMATERIAL ORDER\nJob: P-104\n" +
                "Project: Acme House\nProject address:\n1 High Street\nLeeds\nSupplier: TEST-Supplies\n" +
                "Required delivery: Friday 11 December at 08:00\n\nORDER DETAILS\n• Pipe — 2no lengths · N/A · Code P1\n\n" +
                "Please can you confirm availability and the expected delivery date?\n\nThanks,\nAda Admin\nTEST Electrical",
            row.message,
        )
    }

    @Test fun aQuoteWithNoMobileKeepsTheMessageAndSaysWhy() = runTest {
        val row = engine.materialWhatsAppRows(input("quote", "", null))!!.single()
        assertFalse(row.ok)
        assertNull(row.url)
        assertNull(row.digits)
        assertEquals("No mobile number is saved for this contact.", row.reason)
        assertTrue(row.message.contains("QUOTE REQUEST"))
        assertFalse(row.message.contains("Required delivery"))
    }

    @Test fun aLandlineIsRefused() = runTest {
        val row = engine.materialWhatsAppRows(input("order", "0113 496 0000", null))!!.single()
        assertFalse(row.ok)
        assertEquals("This looks like a landline. WhatsApp needs a mobile number.", row.reason)
    }

    @Test fun theDeliveryIsPrintedInTheOrganisationsZone() = runTest {
        val row = engine.materialWhatsAppRows(input("order", "07700 900123", "2026-12-11T08:00:00.000Z", "America/New_York"))!!.single()
        assertTrue(row.message.contains("Required delivery: Friday 11 December at 03:00"))
    }

    @Test fun aSaturdayDeliversOnMonday() = runTest {
        assertEquals("2026-12-14T08:00:00.000Z", engine.defaultMaterialDeliveryRequiredAt("2026-12-12T12:00:00.000Z", zone))
    }

    @Test fun theLineCarriesTheReadersFields() = runTest {
        val line = materialWhatsAppLine(pipe())
        assertEquals(JsonPrimitive("Pipe"), line["material"])
        assertEquals(JsonPrimitive("Length"), line["orderUnit"])
        assertEquals(JsonNull, line["lengthDisplay"])
        assertEquals(10, line.size)
    }

    // MARK: - The required delivery editor (iOS `MaterialRequiredDeliveryEditor`)

    @Test fun theEditorsDayAndTimeBecomeTheDeliveryInTheOrganisationsZone() = runTest {
        // iOS `dayBinding` / `timeBinding`: the picked day and the kept time (or the kept day and the picked time).
        assertEquals("2026-12-14T08:00:00.000Z", engine.materialDeliveryInstant("2026-12-14", 8 * 60, zone))
        assertEquals("2026-12-11T13:45:00.000Z", engine.materialDeliveryInstant("2026-12-11", 13 * 60 + 45, zone))
        assertEquals("2026-07-01T08:00:00.000Z", engine.materialDeliveryInstant("2026-07-01", 9 * 60, zone))
        assertEquals("2026-12-14T12:30:00.000Z", engine.materialDeliveryInstant("2026-12-14", 7 * 60 + 30, "America/New_York"))
    }

    @Test fun theDeliveryIsReadBackAsADayTimeAndLine() = runTest {
        assertEquals("2026-12-11", engine.dayKeyInOrganizationZone("2026-12-11T08:00:00.000Z", zone))
        assertEquals(480, engine.clockMinutesFromDeliveryInstant("2026-12-11T08:00:00.000Z", zone))
        assertEquals("Friday 11 December at 08:00", engine.formatMaterialDeliveryRequired("2026-12-11T08:00:00.000Z", zone))
        assertEquals(450, engine.clockMinutesFromDeliveryInstant("2026-12-14T12:30:00.000Z", "America/New_York"))
        assertEquals("Monday 14 December at 07:30", engine.formatMaterialDeliveryRequired("2026-12-14T12:30:00.000Z", "America/New_York"))
        assertEquals("Wednesday 1 July at 09:00", engine.formatMaterialDeliveryRequired("2026-07-01T08:00:00.000Z", zone))
    }

    @Test fun notAnInstantIsNoAnswer() = runTest {
        assertNull(engine.clockMinutesFromDeliveryInstant("not a time", zone))
        assertNull(engine.formatMaterialDeliveryRequired("not a time", zone))
    }

    @Test fun aClockChangeDayKeepsTheRulebooksAnswer() = runTest {
        // Known issue #340, fixed by web P440 (rulebook 1.135.0): the instant is the one the organisation's wall clock reads
        // 09:00 on that day, so 09:00 BST on the last Sunday of March is 08:00 UTC and reads back as 09:00.
        val at = engine.materialDeliveryInstant("2026-03-29", 9 * 60, zone)
        assertEquals("2026-03-29T08:00:00.000Z", at)
        assertEquals("Sunday 29 March at 09:00", engine.formatMaterialDeliveryRequired(at!!, zone))
    }
}
