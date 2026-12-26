package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Materials, catalogue and wholesaler wrappers (MaterialsRules.kt) against the real packed rulebook; expected values
 * are node's answers. Roles are typed [JsonElement], the type these wrappers take.
 */
@RunWith(AndroidJUnit4::class)
class MaterialsRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    /** A catalogue item as stored (`materialCatalog`), Timestamps as `{ seconds, nanoseconds }`. */
    private val cable = objOf(
        """{"name":"Twin and earth 2.5mm","brand":"Prysmian","productCode":"6242Y25","defaultUnit":"Drum","orderUnit":"Drum",
           "contentAmount":100,"contentMeasure":"m","size":"2.5mm","category":"Cable","createdAt":{"seconds":1790000000,"nanoseconds":0},
           "createdByUserId":"boss","createdByName":"Lee Boss"}""",
    )

    @Test fun jobIdsGetTheirOtherCaseSpelling() = runTest {
        assertEquals(
            listOf("abc-1", "ABC-1", "ABC-2", "abc-2", "Mixed-3"),
            engine.jobIdQueryValues(listOf("abc-1", "ABC-2", "Mixed-3", " abc-1 ", "")),
        )
        assertEquals(emptyList<String>(), engine.jobIdQueryValues(emptyList()))
    }

    /** 1.188.0 (point 138): the contract's rows of a job whose id is not a UUID, each job asked for on its own. */
    @Test fun aJobsOwnRowsAmongSeveralJobs() = runTest {
        val sample = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .single { it.getValue("function").jsonPrimitive.content == "jobRecordRows" }
        val (rows, job) = sample.getValue("args").jsonArray.let { a -> a[0].jsonArray.map { it.jsonObject } to a[1].jsonPrimitive.content }
        val mine = sample.getValue("expected").jsonArray.map { it.jsonObject }
        assertEquals(listOf(mine, listOf(rows[2]), emptyList()), engine.jobRecordRowsOfEach(rows, listOf(job, "job_43", "job_44")))
        assertEquals(emptyList<List<JsonObject>>(), engine.jobRecordRowsOfEach(rows, emptyList()))
    }

    /** 1.188.0 (point 138): every `jobRecordIds` entry of the contract, also a job whose id is not a UUID and a blank one. */
    @Test fun aJobsMaterialsAreAskedForUnderEveryIdTheyMayBeFiledUnder() = runTest {
        val entries = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == "jobRecordIds" }
        assertEquals(3, entries.size)
        for (e in entries) assertEquals(e.getValue("expected").jsonArray.map { it.jsonPrimitive.content }, engine.jobRecordIds(e.getValue("input").jsonPrimitive.content))
    }

    @Test fun theWeekRunsMondayToSundayInTheOrganisationZone() = runTest {
        val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
        assertEquals(week, engine.organizationWeek("2026-12-12", zone)?.let(::organizationWeekDayKeysOf))
        assertEquals(week, engine.organizationWeek("2026-12-07", zone)?.let(::organizationWeekDayKeysOf))
        // Not a day key: the rulebook answers no days, so the wrapper has no week.
        assertNull(engine.organizationWeek("12/12/2026", zone)?.let(::organizationWeekDayKeysOf))
    }

    @Test fun orderHistoryIsForStaffOutsideOperativeMode() = runTest {
        val admin: JsonElement = objOf("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false}""")
        val manager: JsonElement = objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")
        val adminAsOperative: JsonElement = objOf("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":true}""")
        assertEquals(true, engine.canViewMaterialOrderHistory(admin))
        assertEquals(true, engine.canViewMaterialOrderHistory(manager))
        assertEquals(false, engine.canViewMaterialOrderHistory(adminAsOperative))
        // No role: the rule throws, so there is no answer (the screen says "Couldn't load the rules").
        assertNull(engine.canViewMaterialOrderHistory(JsonNull))
    }

    @Test fun onlyAdminsManageTheCatalogue() = runTest {
        val admin: JsonElement = objOf("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false}""")
        val manager: JsonElement = objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")
        val leveledAdmin: JsonElement = objOf("""{"level":" Admin "}""")
        val leveledManager: JsonElement = objOf("""{"level":"manager"}""")
        assertEquals(true, engine.canManageMaterialCatalogue(admin))
        assertEquals(false, engine.canManageMaterialCatalogue(manager))
        assertEquals(true, engine.canManageMaterialCatalogue(leveledAdmin))
        assertEquals(false, engine.canManageMaterialCatalogue(leveledManager))
        assertEquals(false, engine.canManageMaterialCatalogue(JsonNull))
    }

    /**
     * P782 (1.179.0): the day a line stands on, in the organisation's zone as the wrapper passes it: the stored day, else
     * that of `date`, else the day it was added (`addedAt`, else `createdAt`). A line with none of them has no day.
     */
    @Test fun aLineStoredWithoutADayHasTheDayItWasAddedInTheOrganisationZone() = runTest {
        fun stored(id: String, vararg dates: Pair<String, JsonElement>) =
            StoredDocument(id, JsonObject(objOf("""{"projectId":"job1","material":"Cable","quantity":2,"unit":"Drum"}""") + dates))
        // 23:30 UTC on 30 June 2026: already 1 July in London, still 30 June in New York.
        val halfPastEleven = JsonObject(mapOf("seconds" to JsonPrimitive(1782862200), "nanoseconds" to JsonPrimitive(0)))
        val lines = listOf(
            stored("added", "addedAt" to halfPastEleven),
            stored("created", "createdAt" to halfPastEleven),
            stored("dated", "addedAt" to halfPastEleven, "date" to JsonPrimitive("2026-07-09")),
            stored("day", "addedAt" to halfPastEleven, "date" to JsonPrimitive("2026-07-09"), "dayKey" to JsonPrimitive("2026-07-10")),
            stored("none"),
        )
        suspend fun days(timeZone: String) = answered(engine.parseMaterialLines(lines, timeZone)).map { it.text("dayKey") }
        assertEquals(listOf("2026-07-01", "2026-07-01", "2026-07-09", "2026-07-10", null), days(zone))
        assertEquals(listOf("2026-06-30", "2026-06-30", "2026-07-09", "2026-07-10", null), days("America/New_York"))
    }

    @Test fun sendRecordsAreReadWithTheirDeliveryDayOnlyForOrders() = runTest {
        val stored = objOf(
            """{"projectId":"job1","sentAt":{"seconds":1796990400,"nanoseconds":0},"requestType":"Order","materialsDate":"2026-12-14",
               "deliveryRequiredAt":{"seconds":1797152400,"nanoseconds":0},"sentBy":"Lee Boss",
               "recipients":[{"name":"Sales","email":"sales@cef.test","wholesalerName":"CEF"},{"name":"No email"}],
               "lines":[{"materialId":"m1","name":"Twin and earth 2.5mm","quantity":2,"unit":"Drum","brand":"Prysmian","quantityText":"2 Drums (100 m each)"},{"name":"no id"}]}""",
        )
        val quote = JsonObject(stored + ("requestType" to JsonPrimitive("Quote")))
        val rows = answered(
            engine.parseMaterialSendRecords(
                listOf(
                    StoredDocument("s1", stored),
                    StoredDocument("s2", quote),
                    StoredDocument("s3", objOf("""{"sentAt":{"seconds":1796990400}}""")),
                ),
                zone,
            ),
        )
        assertEquals(
            listOf(
                objOf(
                    """{"id":"s1","projectId":"job1","requestType":"order","sentAtMs":1796990400000,"materialsDayKey":"2026-12-14",
                       "materialsDateMs":1797249600000,"deliveryRequiredAtMs":1797152400000,"sentBy":"Lee Boss",
                       "recipients":[{"name":"Sales","email":"sales@cef.test","wholesalerName":"CEF"}],
                       "lines":[{"materialId":"m1","name":"Twin and earth 2.5mm","quantity":2,"unit":"Drum","brand":"Prysmian","productCode":null,"lengthDisplay":null,"quantityText":"2 Drums (100 m each)"}]}""",
                ),
                objOf(
                    """{"id":"s2","projectId":"job1","requestType":"quote","sentAtMs":1796990400000,"materialsDayKey":"2026-12-14",
                       "materialsDateMs":1797249600000,"deliveryRequiredAtMs":null,"sentBy":"Lee Boss",
                       "recipients":[{"name":"Sales","email":"sales@cef.test","wholesalerName":"CEF"}],
                       "lines":[{"materialId":"m1","name":"Twin and earth 2.5mm","quantity":2,"unit":"Drum","brand":"Prysmian","productCode":null,"lengthDisplay":null,"quantityText":"2 Drums (100 m each)"}]}""",
                ),
            ),
            rows,
        )
    }

    @Test fun catalogueItemsAreReadAndANamelessOneIsLeftOut() = runTest {
        val rows = answered(
            engine.parseMaterialCatalogue(
                listOf(StoredDocument("c1", cable), StoredDocument("c2", objOf("""{"brand":"x"}""")), StoredDocument("c3", objOf("""{"name":"Back box"}"""))),
            ),
        )
        assertEquals(
            listOf(
                objOf(
                    """{"id":"c1","name":"Twin and earth 2.5mm","brand":"Prysmian","productCode":"6242Y25","defaultUnit":"Drum","orderUnit":"Drum",
                       "contentAmount":100,"contentMeasure":"m","size":"2.5mm","length":null,"lengthUnit":null,"category":"Cable",
                       "createdAtMs":1790000000000,"createdByUserId":"boss","createdByName":"Lee Boss","updatedAtMs":null}""",
                ),
                objOf(
                    """{"id":"c3","name":"Back box","brand":"","productCode":null,"defaultUnit":"Number","orderUnit":"Each","contentAmount":null,
                       "contentMeasure":null,"size":null,"length":null,"lengthUnit":null,"category":"Other","createdAtMs":null,
                       "createdByUserId":"","createdByName":"","updatedAtMs":null}""",
                ),
            ),
            rows,
        )
    }

    @Test fun wholesalersHaveExactlyOnePrimaryContact() = runTest {
        val rows = answered(
            engine.parseWholesalers(
                listOf(
                    StoredDocument(
                        "w1",
                        objOf(
                            """{"name":"CEF Leeds","address":"Kirkstall Rd","trade":"Electrical","accountNumber":"A-1","primaryContactId":"k2",
                               "contacts":[{"id":"k1","name":"Ann","email":"ann@cef.test","isPrimary":true},{"id":"k2","name":"Bob","email":"bob@cef.test","phone":"0113"},{"name":"","email":""}],
                               "createdAt":{"seconds":1790000000,"nanoseconds":0}}""",
                        ),
                    ),
                    StoredDocument("w2", objOf("""{"name":"Edmundson","contacts":[{"name":"Cat","email":"cat@ed.test"}]}""")),
                    StoredDocument("w3", objOf("""{"contacts":[]}""")),
                ),
            ),
        )
        assertEquals(
            objOf(
                """{"id":"w1","name":"CEF Leeds","address":"Kirkstall Rd","trade":"Electrical","accountNumber":"A-1","primaryContactId":"k2",
                   "contacts":[{"id":"k1","idStored":true,"name":"Ann","email":"ann@cef.test","phone":null,"isPrimary":false,"createdAtMs":null},
                   {"id":"k2","idStored":true,"name":"Bob","email":"bob@cef.test","phone":"0113","isPrimary":true,"createdAtMs":null}],
                   "createdAtMs":1790000000000,"updatedAtMs":1790000000000}""",
            ),
            rows[0],
        )
        // No stored primary or contact id: the first contact is primary, under the rulebook's derived id.
        assertEquals(
            objOf(
                """{"id":"w2","name":"Edmundson","address":null,"trade":null,"accountNumber":null,"primaryContactId":"7EE9EBE8-BFE0-89E2-B618-D70A09FCD378",
                   "contacts":[{"id":"7EE9EBE8-BFE0-89E2-B618-D70A09FCD378","idStored":false,"name":"Cat","email":"cat@ed.test","phone":null,"isPrimary":true,"createdAtMs":null}],
                   "createdAtMs":null,"updatedAtMs":null}""",
            ),
            rows[1],
        )
        assertEquals(2, rows.size)
    }

    @Test fun orderUnitsAreTheRulebooks() = runTest {
        val units = answered(engine.materialOrderUnitDetails())
        assertEquals(listOf("Each", "Box", "Pack", "Drum", "Reel", "Coil", "Pallet", "Length", "Metre"), units.keys.toList())
        assertEquals(
            objOf(
                """{"label":"Drum","singular":"drum","plural":"drums","hint":"Cable on a drum. Add the metres on one drum (50 m).",
                   "measures":["m"],"decimalQuantity":false,"legacyUnit":"Drum"}""",
            ),
            units["Drum"]!!.jsonObject,
        )
    }

    /** Known issue #420 (1): what a line's status is called, by the statuses the line reader gives. */
    @Test fun theStatusWordsAreTheRulebooks() = runTest {
        assertEquals(mapOf("draft" to "Draft", "sentForQuote" to "Sent for quote", "ordered" to "Ordered"), engine.materialStatusLabels())
    }

    @Test fun rowTextsComeFromTheRulebookInOneTrip() = runTest {
        val rows = answered(engine.parseMaterialCatalogue(listOf(StoredDocument("c1", cable), StoredDocument("c3", objOf("""{"name":"Back box","size":"1"}""")))))
        assertEquals(
            listOf(MaterialTexts("2.5mm", "Prysmian", "100m"), MaterialTexts("", "N/A", "")),
            engine.materialTexts(rows),
        )
        assertEquals(emptyList<MaterialTexts>(), engine.materialTexts(emptyList()))
    }

    @Test fun sendLinesKeepTheirStoredTextOrAreWrittenOut() = runTest {
        assertEquals(
            listOf("2 Drums (100 m each)", "1 Box", "3 Lengths · Length: 3 m", "2.5 Metre", "1 Number"),
            engine.materialSendLineTexts(
                objsOf(
                    """[{"quantityText":"2 Drums (100 m each)","quantity":2,"unit":"Drum"},{"quantity":1,"unit":"Box"},
                       {"quantity":3,"unit":"Length","lengthDisplay":"3 m"},{"quantity":2.5,"unit":"Metre"},{}]""",
                ),
            ),
        )
    }

    @Test fun onlyAnOrderHasADeliveryDay() = runTest {
        assertEquals(true, engine.materialOrderIncludesDeliveryRequired("Order"))
        assertEquals(true, engine.materialOrderIncludesDeliveryRequired(" order "))
        assertEquals(false, engine.materialOrderIncludesDeliveryRequired("Quote"))
        assertEquals(false, engine.materialOrderIncludesDeliveryRequired(null))
    }

    @Test fun searchRanksTheCataloguesRecords() = runTest {
        val items = answered(
            engine.parseMaterialCatalogue(
                listOf(
                    StoredDocument("c1", cable),
                    StoredDocument("c4", objOf("""{"name":"Twin and earth 1.5mm","brand":"Doncaster","category":"Cable","size":"1.5mm"}""")),
                    StoredDocument("c5", objOf("""{"name":"Metal back box 35mm","category":"Boxes"}""")),
                ),
            ),
        )
        val records = answered(engine.catalogueSearchRecords(items))
        assertEquals(
            objsOf(
                """[{"name":"Twin and earth 2.5mm","brand":"Prysmian","productCode":"6242Y25","category":"Cable","size":"2.5mm","length":null},
                   {"name":"Twin and earth 1.5mm","brand":"Doncaster","productCode":null,"category":"Cable","size":"1.5mm","length":null},
                   {"name":"Metal back box 35mm","brand":"","productCode":null,"category":"Boxes","size":null,"length":null}]""",
            ),
            records,
        )
        assertEquals(listOf(0), engine.rankMaterialRecords("twin 2.5", records))
        // Same score: by name.
        assertEquals(listOf(1, 0), engine.rankMaterialRecords("twin", records))
        assertEquals(listOf(2), engine.rankMaterialRecords("back box", records))
        // An empty query keeps every record in order; no match is an empty list, not "no answer".
        assertEquals(listOf(0, 1, 2), engine.rankMaterialRecords("", records))
        assertEquals(emptyList<Int>(), engine.rankMaterialRecords("zzzz", records))
        assertEquals(emptyList<JsonElement>(), engine.catalogueSearchRecords(emptyList()))
    }

    /** Every contract case of `materialAddedNotices` (P341): the job's managers, never the adder or an inactive one. */
    @Test fun whoIsToldOfANewMaterialIsTheContracts() = runTest {
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == "materialAddedNotices" }
        assertEquals(2, calls.size)
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            fun text(name: String) = input.getValue(name).jsonPrimitive.content
            fun list(name: String) = input.getValue(name).jsonArray.map { it.jsonObject }
            val rows = engine.materialAddedNotices(
                text("organizationId"), input.getValue("job").jsonObject, text("materialName"), text("addedByName"), text("adder"), list("managers"), list("roster"),
            )
            assertEquals(c.getValue("name").jsonPrimitive.content, c["expected"], JsonArray(rows!!))
        }
    }
}
