package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The Payrun Snapshot's reads (known issue #570, RULEBOOK §7 "Built only from complete reads"), as web's
 * `loadPayrunSnapshotInputs`: everyone's timesheets under every id and the six collections, all of them or none.
 */
class PayrunRecordsTest {
    private val org = "organizations/org-1"
    private val names = mapOf(
        "OVERTIME_REQUESTS_COLLECTION" to "overtimeRequests", "OVERTIME_REVIEWS_COLLECTION" to "overtimeReviews", "OVERTIME_REPORTS_COLLECTION" to "overtimeReports",
        "PAYE_CLAIM_REPORTS_COLLECTION" to "payeClaimReports", "PRICE_WORK_ITEMS_COLLECTION" to "priceWorkItems", "EXPENSE_ITEMS_COLLECTION" to "expenseItems",
    )
    private val engine = ReportEngine(
        *names.map { (constant, name) -> constant to { _: JsonArray -> JsonPrimitive(name) } }.toTypedArray(),
        "reportReadsCheck" to ReportWorld().engine.answers.getValue("reportReadsCheck"),
    )
    private val reads = ReportServerReads().apply {
        collections["$org/settings?userId=ollie"] = listOf(StoredDocument("sheet-1", figuresObj("userId" to "ollie")))
        collections["$org/settings?userId=inv-ollie"] = listOf(StoredDocument("sheet-2", figuresObj("userId" to "inv-ollie")))
        names.values.forEach { collections["$org/$it"] = listOf(StoredDocument("$it-1", figuresObj("userId" to "pat"))) }
    }
    private val people = listOf(PayrunSnapshotPerson("ollie", "Ollie Op", listOf("ollie", "inv-ollie")), PayrunSnapshotPerson("pat", "Pat Paye", listOf("pat")))

    private suspend fun read() = readPayrunRecords(engine, reads, "org-1", people)

    @Test fun everythingIsReadAndFiledWhereItBelongs() = runTest {
        val stored = (read() as PayrunRecords.Read).stored
        assertEquals(listOf("sheet-1", "sheet-2"), stored.sheets.map { it.id })
        assertEquals(
            listOf("overtimeRequests-1", "overtimeReviews-1", "overtimeReports-1", "payeClaimReports-1", "priceWorkItems-1", "expenseItems-1"),
            listOf(stored.overtimeRequests, stored.overtimeReviews, stored.overtimeReports, stored.payeClaimReports, stored.priceWork, stored.expenses).map { it.single().id },
        )
        val check = engine.input("reportReadsCheck")
        assertEquals(strings(), check["timesheetsFailedNames"])
        assertEquals(JsonPrimitive(false), check["payrunRecordsFailed"])
    }

    /** One of a person's ids failing is enough: their figures could be too low. */
    @Test fun aSheetThatCannotBeReadNamesThePerson() = runTest {
        reads.failing += "$org/settings?userId=inv-ollie"
        assertTrue(read() is PayrunRecords.Stopped)
        val check = engine.input("reportReadsCheck")
        assertEquals(strings("Ollie Op"), check["timesheetsFailedNames"])
        assertEquals(JsonPrimitive(false), check["payrunRecordsFailed"])
    }

    @Test fun anyCollectionThatCannotBeReadStopsIt() = runTest {
        for (name in names.values) {
            reads.failing.clear()
            reads.failing += "$org/$name"
            assertTrue(name, read() is PayrunRecords.Stopped)
            assertEquals(name, JsonPrimitive(true), engine.input("reportReadsCheck")["payrunRecordsFailed"])
        }
    }

    /** The rulebook would let it through though a read failed, or has no words: never a Snapshot from part of it. */
    @Test fun aFailedReadIsNeverShownWhateverTheCheckSays() = runTest {
        reads.failing += "$org/expenseItems"
        engine.answers["reportReadsCheck"] = { figuresObj("ready" to true, "failedNames" to strings(), "message" to JsonNull) }
        assertEquals(PayrunRecords.RulesUnavailable, read())
        engine.answers -= "reportReadsCheck"
        assertEquals(PayrunRecords.RulesUnavailable, read())
    }

    @Test fun peopleAreReadUnderEveryIdAndNamedByTheRulebook() = runTest {
        engine.answers["personIdSet"] = { strings("ollie", "inv-ollie", " ") }
        engine.answers["weeklyReportPersonName"] = { JsonPrimitive("Ollie Op") }
        assertEquals(listOf(people[0]), engine.payrunSnapshotPeople(listOf(figuresObj("id" to "ollie"))))
        engine.answers -= "weeklyReportPersonName"
        assertEquals(null, engine.payrunSnapshotPeople(listOf(figuresObj("id" to "ollie"))))
    }
}
