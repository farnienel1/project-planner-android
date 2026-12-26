package us.projectplanner.android.ui.subcontractors

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

/** Who sees a firm's Insurance and RAMS documents, and who changes them ([firmDocumentsState], RULEBOOK §35, 1.188.0, point 73). */
class FirmDocumentsStateTest {
    private class Fake(private val answers: Map<String, String>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answers[function]?.let { RuleAnswer.Value(Json.parseToJsonElement(it)) } ?: RuleAnswer.NoAnswer("not here: $function")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private val answers = mapOf(
        "SUBCONTRACTOR_DOCUMENT_KINDS" to """["insurance","rams"]""",
        "SUBCONTRACTOR_DOCUMENT_LABELS" to """{"insurance":"Insurance","rams":"RAMS"}""",
        "parseSubcontractorDocuments" to """{"insurance":[],"rams":[]}""",
        "SUBCONTRACTOR_DOCUMENTS_EMPTY_TEXT" to "\"None\"",
        "SUBCONTRACTOR_DOCUMENT_EXPIRY_LABEL" to "\"Expiry\"",
    )
    private val nobody = JsonObject(emptyMap())
    private val session = Session("u1", null, "o1", "Test", "Europe/London", "manager", nobody, nobody)

    /** Null: hidden, "none": no answer, else whether they may be changed. */
    private suspend fun shown(manage: Boolean, page: Boolean?, answers: Map<String, String> = this.answers): Any? =
        when (val state = firmDocumentsState(Fake(answers), session, StoredDocument("s1", nobody), manage, 0L) { page }) {
            FirmDocumentsState.Hidden -> null
            is FirmDocumentsState.Ready -> state.mayChange
            else -> "none"
        }

    @Test fun whoHasThePageReadsThemAndWhoManagesChangesThem() = runTest {
        assertEquals("the company's creator with no admin mark", false, shown(manage = false, page = true))
        assertEquals("a manager with the toggle", true, shown(manage = true, page = true))
        assertEquals("without the page", null, shown(manage = false, page = false))
    }

    @Test fun noAnswerIsSaidAndNeverHidden() = runTest {
        assertEquals("none", shown(manage = false, page = null))
        assertEquals("none", shown(manage = false, page = true, answers = answers - "parseSubcontractorDocuments"))
    }
}
