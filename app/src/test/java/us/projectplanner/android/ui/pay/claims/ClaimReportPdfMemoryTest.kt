package us.projectplanner.android.ui.pay.claims

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** A claim report with more evidence than the phone has memory for is one that could not be made (null), never an app that closes. */
class ClaimReportPdfMemoryTest {
    @get:Rule val temp = TemporaryFolder()

    private val answers = mapOf(
        "payeClaimReportRows" to """{"documentTitle":"Expenses report","columns":[],"rows":[]}""",
        "payeClaimEvidencePages" to """[{"path":"claims/receipt.jpg","drawAs":"image"}]""",
        "PAYE_CLAIM_REPORT_CAPTIONS" to """{"company":"Company","name":"Name","generated":"Generated","period":"Period","items":"Items","evidence":"Evidence",
            "date":"Date","jobNumber":"Job number","amount":"Amount","approvedBy":"Approved by","agreedWith":"Agreed with"}""",
    )

    private val engine = object : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answers[function]?.let { RuleAnswer.Value(Json.parseToJsonElement(it)) } ?: RuleAnswer.NoAnswer("not canned: $function")
    }

    private val words = ClaimWords("", "", "", "", "", "", "", "", "", "", "", "Evidence", "", "", "", "", "", "", "", "", "", "Not drawn", "Unreadable", emptyMap())

    @Test fun aReportThereIsNoMemoryForCouldNotBeMade() = runTest {
        var asked = 0
        val pdf = ClaimReportPdf(engine, "Europe/London", fetch = { asked += 1; throw OutOfMemoryError() }, brand = { null }, folder = { temp.root })
        assertNull(pdf.make(JsonObject(emptyMap()), "Pat Paye", words))
        assertEquals("the evidence was reached", 1, asked)
    }
}
