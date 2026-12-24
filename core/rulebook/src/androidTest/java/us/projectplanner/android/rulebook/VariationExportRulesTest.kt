package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The variations workbook wrappers (VariationRules.kt "Workbook", parity A52) answer from the real packed rulebook
 * (RULEBOOK §22): `variationExportRows` with `VARIATION_EXPORT_COST_KEYS`, `variationExportFileName`, `currencySymbol`, and
 * `variationWorkbookText` with `VARIATION_WORKBOOK_TEXT` (1.166.0) for the words around the rows. iOS twins: `CanonicalBusinessEngine.variationExportRows`,
 * `variationExportFileName`, `OrgMoney.symbol`. Expected values are what the packed
 * `canonical-business.js` 1.122.2 answered under node.
 */
@RunWith(AndroidJUnit4::class)
class VariationExportRulesTest {
    private val engine get() = TestEngine.engine

    private val variations = Json.parseToJsonElement(
        """[
          {"id":"v2","voNumber":"VO-002","heading":"Moved wall","description":" Wall moved ","status":"submitted","createdByName":"Pat Lee","createdAtMs":1796115600000,
           "labour":[{"trade":"Joiner","hours":6,"operatives":2,"hoursEach":3}],"materials":[{"name":"Stud","quantity":"12"}],"customLines":[],
           "subcontractorLines":[{"name":"Acme","quoteNumber":"Q-9","quantity":2,"cost":150}],"evidence":[{"storagePath":"a"}],"numberHistory":[{"from":"VO-005","to":"VO-002"}]},
          {"id":"v1","voNumber":"VO-001","heading":"=SUM(A1)","description":"Socket","status":"open","createdByName":"Bo Boss","createdAtMs":1796029200000,
           "labour":[{"trade":"Electrician","hours":8}],"materials":[],"customLines":[{"name":"Skip","description":"8 yard","quantity":1,"cost":300}],"subcontractorLines":[],"evidence":[]},
          {"id":"v3","voNumber":"VO-003","heading":"Gone","isDeleted":true,"labour":[],"materials":[],"customLines":[],"subcontractorLines":[]}
        ]""",
    ).jsonArray.map { it.jsonObject }

    private fun n(v: Double) = VariationExportCell.Number(v)
    private fun t(v: String) = VariationExportCell.Text(v)

    @Test fun theRowsComeFromTheRulebookWithoutCosts() = runTest {
        val rows = engine.variationExportRows(variations, "Europe/London", "GBP", includeCost = false)!!
        assertEquals("GBP", rows.currency)
        assertEquals(false, rows.includeCost)
        assertEquals(setOf("customTotal", "subcontractorTotal", "totalCost", "cost", "lineTotal"), rows.costKeys)
        assertEquals(
            listOf("voNumber", "heading", "description", "status", "raisedBy", "raisedOn", "labourHours", "materialLines", "customTotal", "subcontractorTotal", "totalCost", "evidenceCount", "previousNumbers"),
            rows.summaryColumns.map { it.key },
        )
        assertEquals("VO no.", rows.summaryColumns.first().label)
        assertEquals(listOf("voNumber", "type", "description", "quantity", "unit", "hours", "cost", "lineTotal", "quoteNumber", "subcontractor"), rows.lineColumns.map { it.key })
        // Sorted by number, the removed one left out.
        assertEquals(listOf(t("VO-001"), t("VO-002")), rows.summaryRows.map { it["voNumber"] })
        val first = rows.summaryRows[0]
        assertEquals(t("=SUM(A1)"), first["heading"])
        assertEquals(t("Open"), first["status"])
        assertEquals(t("30 Nov 2026"), first["raisedOn"])
        assertEquals(n(8.0), first["labourHours"])
        assertEquals(VariationExportCell.Empty, first["totalCost"])
        assertEquals(VariationExportCell.Empty, first["previousNumbers"])
        assertEquals(t("VO-005"), rows.summaryRows[1]["previousNumbers"])
        assertEquals(t("Wall moved"), rows.summaryRows[1]["description"])
        assertEquals(n(2.0), rows.summaryTotals["count"])
        assertEquals(n(14.0), rows.summaryTotals["labourHours"])
        assertEquals(VariationExportCell.Empty, rows.summaryTotals["totalCost"])
        assertEquals(listOf("Labour", "Custom", "Labour", "Material", "Subcontractor").map(::t), rows.lineRows.map { it["type"] })
        assertEquals(t("Skip — 8 yard"), rows.lineRows[1]["description"])
        assertEquals(VariationExportCell.Empty, rows.lineRows[1]["cost"])
    }

    @Test fun withCostsTheMoneyIsThere() = runTest {
        val rows = engine.variationExportRows(variations, "Pacific/Auckland", "EUR", includeCost = true)!!
        assertEquals("EUR", rows.currency)
        assertEquals(true, rows.includeCost)
        assertEquals(n(300.0), rows.summaryTotals["customTotal"])
        assertEquals(n(300.0), rows.summaryTotals["subcontractorTotal"])
        assertEquals(n(600.0), rows.summaryTotals["totalCost"])
        assertEquals(n(150.0), rows.lineRows[4]["cost"])
        assertEquals(n(300.0), rows.lineRows[4]["lineTotal"])
    }

    /** Every sample the contract gives of the words. */
    @Test fun theWordsAroundTheRowsAreTheContracts() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"]?.jsonPrimitive?.content == "variationWorkbookText" }
        assertTrue(samples.isNotEmpty())
        for (sample in samples) {
            val input = sample.getValue("args").jsonArray.single().jsonObject
            fun word(key: String) = input[key]?.jsonPrimitive?.contentOrNull.orEmpty()
            val expected = sample.getValue("expected").jsonObject
            fun said(key: String) = expected.getValue(key).jsonPrimitive.content
            assertEquals(
                sample.getValue("name").toString(),
                VariationWorkbookText(
                    "Variations", "Line items", "Company logo", said("summaryTitle"),
                    expected.getValue("header").jsonArray.map { it.jsonObject.text("label")!! to it.jsonObject.text("value")!! },
                    said("totalsLabel"), said("linesTitle"), said("linesSubtitle"),
                ),
                engine.variationWorkbookText(
                    word("companyName"), word("jobNumber"), word("jobName"), input.getValue("generatedAtMs").jsonPrimitive.long, word("generatedBy"),
                    word("timeZone"), input.getValue("count").jsonPrimitive.double,
                ),
            )
        }
    }

    @Test fun fileNameSymbolAndDay() = runTest {
        assertEquals("P-1-2-variations.xlsx", engine.variationExportFileName("P 1/2"))
        assertEquals("variations-variations.xlsx", engine.variationExportFileName(""))
        assertEquals("£", engine.currencySymbol("GBP"))
        assertEquals("€", engine.currencySymbol("EUR"))
        assertEquals(listOf("1 Dec 2026"), engine.variationDateTextEach(listOf(1796115600000.0), "Pacific/Auckland"))
    }
}
