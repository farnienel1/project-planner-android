package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Variation wrappers (VariationRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class VariationRulesTest {
    private val engine get() = TestEngine.engine

    /** A stored `variations` document: one real and one blank labour line, a quantity-0 subcontractor line, one file. */
    private val stored = objOf(
        """{"orgId":"org1","parentType":"project","parentId":"job1","parentName":"C1 One","voNumber":"VO-002","sequence":2,"heading":"Extra sockets",
           "status":"open","numberHistory":[{"from":"VO-005"},{"from":"vo-002"},{"from":"VO-005"},{"from":"VO-004"}],
           "labour":[{"trade":"Electrician","hours":8,"operatives":2,"hoursEach":4},{"trade":"","hours":0}],
           "materials":[{"name":"Double socket","quantity":4,"unit":"Each"}],
           "subcontractorLines":[{"description":"Plasterer","quantity":0,"cost":120}],
           "evidence":[{"storagePath":"orgs/org1/v1/a.jpg","fileName":"a.jpg"},{"fileName":"nothing"}],
           "updatedAt":{"seconds":1796000000,"nanoseconds":0}}""",
    )

    private fun JsonObject.pick(vararg names: String): List<JsonElement?> = names.map { this[it] }

    private suspend fun rows(): List<JsonObject> = answered(
        engine.parseVariationDocuments(
            listOf(
                StoredDocument("v1", stored),
                StoredDocument("v2", objOf("""{"voNumber":"VO-001","sequence":1,"status":"Open","updatedAt":{"seconds":1790000000}}""")),
                StoredDocument("v3", objOf("""{"voNumber":"VO-010","sequence":3,"status":"closed","isDeleted":true}""")),
                StoredDocument("", objOf("{}")),
            ),
        ),
    )

    @Test fun variationDocumentsAreReadAndOneWithNoIdIsLeftOut() = runTest {
        val rows = rows()
        assertEquals(listOf("v1", "v2", "v3"), rows.map { (it["id"] as JsonPrimitive).content })
        val v1 = rows[0]
        assertEquals(
            listOf(JsonPrimitive("VO-002"), JsonPrimitive("open"), JsonPrimitive("job1"), JsonPrimitive(8), JsonPrimitive(1), JsonPrimitive(1796000000000L), JsonPrimitive(false)),
            v1.pick("voNumber", "status", "parentId", "totalLabourHours", "evidenceCount", "updatedAtMs", "isDeleted"),
        )
        // The blank labour line is dropped; the kept one gets the rulebook's derived id.
        assertEquals(
            arrOf("""[{"id":"D1328546-669C-8034-A270-19BC974BD2B6","idStored":false,"trade":"Electrician","hours":8,"operatives":2,"hoursEach":4}]"""),
            v1["labour"],
        )
        // A quantity of 0 counts as 1.
        assertEquals(
            arrOf("""[{"id":"E7DF8B35-71A8-86EF-9933-8927FC12DA65","idStored":false,"subcontractorId":"","name":"","quoteNumber":"","quantity":1,"cost":120,"lineTotal":120}]"""),
            v1["subcontractorLines"],
        )
        // Status is read case-blind; a stored id in the data stands in for a blank document id.
        assertEquals(JsonPrimitive("open"), rows[1]["status"])
        assertEquals(JsonPrimitive(true), rows[2]["isDeleted"])
        assertEquals(
            listOf("v9"),
            answered(engine.parseVariationDocuments(listOf(StoredDocument("", objOf("""{"id":"v9"}"""))))).map { (it["id"] as JsonPrimitive).content },
        )
    }

    @Test fun theJobsLogCopyIsReadFromAListOrAMap() = runTest {
        val listed = answered(
            engine.parseVariationLogDocument(
                "job1",
                objOf(
                    """{"items":[{"id":"v1","voNumber":"VO-001","status":"open","updatedAt":{"seconds":1795000000,"nanoseconds":0}},
                       {"voNumber":"VO-003","status":"closed","isDeleted":true},"junk"]}""",
                ),
            ),
        )
        assertEquals(
            listOf(
                listOf(JsonPrimitive("v1"), JsonPrimitive("VO-001"), JsonPrimitive("open"), JsonPrimitive(false), JsonPrimitive(1795000000000L)),
                listOf(JsonPrimitive("C9B387D1-30C4-802F-9ED2-6A37C95D6861"), JsonPrimitive("VO-003"), JsonPrimitive("closed"), JsonPrimitive(true), JsonNull),
            ),
            listed.map { it.pick("id", "voNumber", "status", "isDeleted", "updatedAtMs") },
        )
        val mapped = answered(engine.parseVariationLogDocument("job1", objOf("""{"items":{"v7":{"voNumber":"VO-007"}}}""")))
        assertEquals(listOf(listOf(JsonPrimitive("v7"), JsonPrimitive("VO-007"))), mapped.map { it.pick("id", "voNumber") })
        assertEquals(emptyList<JsonObject>(), engine.parseVariationLogDocument("job1", null))
    }

    @Test fun theLogsEntriesAreGivenAsStoredEachWithItsId() = runTest {
        val listed = answered(engine.variationLogItems("job1", objOf("""{"items":[{"id":"v1","voNumber":"VO-001"},{"voNumber":"VO-003"},"junk"]}""")))
        assertEquals(listOf(objOf("""{"id":"v1","voNumber":"VO-001"}"""), objOf("""{"voNumber":"VO-003"}""")), listed.map { it.data })
        assertEquals("v1", listed.first().id)
        // One stored without an id has the id the page reads it by.
        val read = answered(engine.parseVariationLogDocument("job1", objOf("""{"items":[{"id":"v1","voNumber":"VO-001"},{"voNumber":"VO-003"}]}""")))
        assertEquals(read.map { (it["id"] as JsonPrimitive).content }, listed.map { it.id })
        val mapped = answered(engine.variationLogItems("job1", objOf("""{"items":{"v7":{"voNumber":"VO-007"}}}""")))
        assertEquals(listOf("v7"), mapped.map { it.id })
        assertEquals(emptyList<StoredDocument>(), answered(engine.variationLogItems("job1", null)))
    }

    @Test fun mergingKeepsTheNewestCopyOfEachId() = runTest {
        val (v1, v2) = rows()
        val log = answered(engine.parseVariationLogDocument("job1", objOf("""{"items":[{"id":"v1","voNumber":"VO-001","updatedAt":{"seconds":1795000000}}]}""")))
        val merged = answered(engine.mergeVariationSources(listOf(v1), log + v2, emptyList()))
        assertEquals(
            listOf(listOf(JsonPrimitive("v1"), JsonPrimitive("VO-002")), listOf(JsonPrimitive("v2"), JsonPrimitive("VO-001"))),
            merged.map { it.pick("id", "voNumber") },
        )
        // A newer fallback copy wins over an older collection copy, ids matched case-blind.
        assertEquals(
            objsOf("""[{"id":"v1","voNumber":"new","updatedAtMs":5}]"""),
            engine.mergeVariationSources(objsOf("""[{"id":"V1","voNumber":"old","updatedAtMs":1}]"""), objsOf("""[{"id":"v1","voNumber":"new","updatedAtMs":5}]"""), emptyList()),
        )
        assertEquals(emptyList<JsonObject>(), engine.mergeVariationSources(objsOf("""[{"voNumber":"x"}]"""), emptyList(), emptyList()))
    }

    @Test fun theTrackerIsOnUnlessStoredOff() = runTest {
        assertEquals(
            objOf(
                """{"parentId":"job1","parentType":"project","enabled":true,"enabledAtMs":null,"enabledByUid":null,"numberingMode":"lockSubmitted",
                   "prefix":"VO-","padding":3,"version":0,"lockedByUid":null,"lockedByName":null,"lockedAtMs":null,"orderLocked":false,
                   "orderLockedByUid":null,"orderLockedByName":null,"orderLockedAtMs":null}""",
            ),
            engine.parseVariationTrackerDocument("job1", null),
        )
        // A padding out of 1–6 falls back to 3.
        assertEquals(
            objOf(
                """{"parentId":"job1","parentType":"project","enabled":true,"enabledAtMs":null,"enabledByUid":null,"numberingMode":"resequenceAll",
                   "prefix":"CO-","padding":3,"version":4,"lockedByUid":null,"lockedByName":null,"lockedAtMs":null,"orderLocked":true,
                   "orderLockedByUid":null,"orderLockedByName":"Lee","orderLockedAtMs":null}""",
            ),
            engine.parseVariationTrackerDocument(
                "job1",
                objOf("""{"prefix":"CO-","padding":9,"numberingMode":"resequenceAll","version":4,"orderLocked":true,"orderLockedByName":"Lee"}"""),
            ),
        )
        assertEquals(JsonPrimitive(false), engine.parseVariationTrackerDocument("job1", objOf("""{"enabled":false}"""))!!["enabled"])
    }

    @Test fun trackerOrderCountsAndTotalsLeaveOutRemovedRows() = runTest {
        val rows = rows()
        assertEquals(listOf("v2", "v4", "v1"), engine.variationTrackerOrder(rows + objOf("""{"id":"v4","sequence":2,"voNumber":"VO-001"}""")))
        assertEquals(
            objOf(
                """{"labourHours":8,"materialsCount":1,"customCount":0,"subcontractorCount":1,"customTotal":0,"subcontractorTotal":120,
                   "costTotal":120,"evidenceCount":1,"count":2}""",
            ),
            engine.variationListTotals(rows),
        )
        assertEquals(
            objOf(
                """{"labourHours":0,"materialsCount":0,"customCount":0,"subcontractorCount":0,"customTotal":0,"subcontractorTotal":0,
                   "costTotal":0,"evidenceCount":0,"count":0}""",
            ),
            engine.variationListTotals(emptyList()),
        )
        assertEquals(2, engine.openVariationCount(rows + objOf("""{"id":"x","status":"submitted"}""")))
        assertEquals(1, engine.openVariationCount(objsOf("""[{"status":" OPEN ","isDeleted":false},{"status":"open","isDeleted":true}]""")))
    }

    @Test fun perRowTotalsAndPreviousNumbers() = runTest {
        val (v1, v2) = rows()
        assertEquals(
            listOf(
                objOf("""{"labourHours":8,"materialsCount":1,"customCount":0,"subcontractorCount":1,"customTotal":0,"subcontractorTotal":120,"costTotal":120,"evidenceCount":1}"""),
                objOf("""{"labourHours":0,"materialsCount":0,"customCount":0,"subcontractorCount":0,"customTotal":0,"subcontractorTotal":0,"costTotal":0,"evidenceCount":0}"""),
            ),
            engine.variationTotalsEach(listOf(v1, objOf("{}"))),
        )
        // Not the current number, no repeats, any case.
        assertEquals(listOf(listOf("VO-005", "VO-004"), emptyList()), engine.variationPreviousNumbersEach(listOf(v1, v2)))
        assertEquals(emptyList<JsonObject>(), engine.variationTotalsEach(emptyList()))
    }

    @Test fun labourTextsAndLineTotals() = runTest {
        assertEquals(
            listOf("2 × 4h = 8h", "7.5h", "3 × 10h = 10h", "0h"),
            engine.variationLabourTextEach(objsOf("""[{"operatives":2,"hoursEach":4,"hours":8},{"hours":7.5},{"operatives":3,"hours":10},{}]""")),
        )
        // "1,095.50" is read and "95,50" is not (`typedMoney`, 1.181.0: refused before it is saved); a quantity of 0 counts as 1; a negative cost is 0.
        assertEquals(
            listOf(2191.0, 0.0, 120.0, 0.0, 15.5),
            engine.variationLineTotalEach(
                objsOf("""[{"quantity":"2","cost":"1,095.50"},{"quantity":"2","cost":"95,50"},{"quantity":0,"cost":120},{"quantity":3,"cost":-5},{"quantity":1.5,"cost":10.333}]"""),
            ),
        )
    }

    @Test fun costsAndRemovedEvidenceAreForStaffOutsideOperativeMode() = runTest {
        val admin = objOf("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false}""")
        val manager = objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")
        val adminAsOperative = objOf("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":true}""")
        val superAdmin = objOf("""{"isSuperAdmin":true,"isAdmin":false,"isManager":false,"isOperativeMode":false}""")
        assertEquals(listOf(true, true, false, true, false), listOf(admin, manager, adminAsOperative, superAdmin, objOf("{}")).map { engine.canSeeVariationCosts(it) })
        assertEquals(listOf(true, false, false, true, false), listOf(admin, manager, adminAsOperative, superAdmin, objOf("{}")).map { engine.canViewRemovedEvidence(it) })
        assertEquals("Removed evidence (3)", engine.removedEvidenceHeading(3))
        assertEquals("Removed evidence (0)", engine.removedEvidenceHeading(-2))
    }

    @Test fun moneyCurrencyAndLinks() = runTest {
        val amounts = listOf(1234.5, 0.0, -0.004, -12.345, 1000000.0)
        assertEquals(listOf("£1,234.50", "£0.00", "£0.00", "-£12.35", "£1,000,000.00"), engine.formatMoneyEach(amounts, "GBP"))
        assertEquals(listOf("€1,234.50", "€0.00", "€0.00", "-€12.35", "€1,000,000.00"), engine.formatMoneyEach(amounts, "EUR"))
        assertEquals("\$1,234.50", engine.formatMoneyEach(listOf(1234.5), "USD")!!.single())
        // A currency the rulebook doesn't offer is drawn in pounds.
        assertEquals(listOf("£1,234.50"), engine.formatMoneyEach(listOf(1234.5), "CHF"))
        assertEquals(emptyList<String>(), engine.formatMoneyEach(emptyList(), "GBP"))
        // Variations reads the currency through the one wrapper, AccountRules.kt's `resolveOrganizationCurrency` (known issue #112).
        assertEquals("EUR", engine.resolveOrganizationCurrency(objOf("""{"currencyCode":"eur"}""")))
        assertEquals("USD", engine.resolveOrganizationCurrency(objOf("""{"settings":{"currencyCode":"USD"}}""")))
        assertEquals("GBP", engine.resolveOrganizationCurrency(objOf("""{"currency":"xyz"}""")))
        assertEquals("GBP", engine.resolveOrganizationCurrency(objOf("{}")))
        assertEquals("GBP", engine.resolveOrganizationCurrency(null))
        assertEquals(
            listOf("https://example.test/a.pdf", "https://example.test/b", null, "http://localhost:8080/x", null, null, null, null),
            engine.safeExternalUrls(
                listOf("https://example.test/a.pdf", "  https://example.test/b", "http://example.test/c", "http://localhost:8080/x", "javascript:alert(1)", "ftp://example.test/x", "", null),
            ),
        )
        assertEquals(emptyList<String?>(), engine.safeExternalUrls(emptyList()))
    }
}
