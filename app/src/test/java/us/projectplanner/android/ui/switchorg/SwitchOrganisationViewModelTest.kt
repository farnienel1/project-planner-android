package us.projectplanner.android.ui.switchorg

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.MembershipQueries
import us.projectplanner.android.data.OrganizationMemberships
import us.projectplanner.android.data.QueryRead
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.SessionRepository.SwitchCheck
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.endAll

/** Switch organisation while the rulebook has no answer, and after Try again (known issue #792). */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchOrganisationViewModelTest {
    private val gateRule = "offlineAvailability"
    private val listRule = "organizationSwitcherRows"

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        gateRule to { _ -> JsonPrimitive(OfflineAvailability.ONLINE_ONLY) },
        "sessionMembershipIds" to { _ -> JsonArray(listOf(JsonPrimitive("orgA"))) },
        "organizationIdFromValue" to { _ -> JsonPrimitive("") },
        "organizationIdsMatch" to { a -> JsonPrimitive(a[0] == a[1]) },
        listRule to { _ ->
            JsonArray(listOf(JsonObject(mapOf(
                "organizationId" to JsonPrimitive("orgA"), "name" to JsonPrimitive("Acme"), "role" to JsonPrimitive("Admin"), "current" to JsonPrimitive(true),
                "isTrial" to JsonPrimitive(false), "trialAccessBlocked" to JsonPrimitive(false), "subscriptionHasAccess" to JsonPrimitive(true),
                "canEnter" to JsonPrimitive(true), "note" to JsonNull,
            ))))
        },
        "ORGANIZATION_SWITCHER_TEXT" to { _ ->
            JsonObject(listOf(
                "title", "intro", "sectionHeader", "empty", "emptyHelp", "newOrganizationsNote", "loading", "trialPill", "lockedPill", "current", "subscriptionInactive",
            ).associateWith { JsonPrimitive(it) })
        },
    )

    /** The rules in [silent] have no answer. */
    private inner class Engine(val silent: MutableSet<String>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            rules[function]?.takeIf { function !in silent }?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    /** Whether the server answers which companies there are. */
    private var failing = false

    private inner class Failing : MembershipQueries {
        private fun read() = if (failing) QueryRead.Failed(IOException()) else QueryRead.Found(emptyList())
        override suspend fun listedIn(uid: String): QueryRead = read()
        override suspend fun createdBy(uid: String): QueryRead = read()
        override suspend fun memberships(uid: String): QueryRead = read()
    }

    private object NoDocuments : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = DocumentRead.Missing
        override suspend fun serverOnly(path: String): DocumentRead = DocumentRead.Missing
    }

    private val unread = UnreadSwitchRefusal()
    private val retries = ReadRetries()

    private fun page(
        vararg silent: String,
        request: suspend (String, String) -> SwitchCheck = { _, _ -> error("nobody switches here") },
        check: TestScope.(SwitchOrganisationViewModel, Engine) -> Unit,
    ) = runTest(UnconfinedTestDispatcher()) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val engine = Engine(mutableSetOf(*silent))
        val model = SwitchOrganisationViewModel(
            OrganizationMemberships(engine, NoDocuments, Failing(), { null }) { 0L }, request, OfflineGate(engine),
            object : Connectivity { override val isOnline = MutableStateFlow(true) }, unread, retries.asked,
        )
        try {
            model.open("first", "u1", "orgA", "Acme")
            check(model, engine)
        } finally {
            endAll(listOf(model))
            Dispatchers.resetMain()
        }
    }

    private fun SwitchOrganisationViewModel.shown() = ui.value.let { it.rulesUnavailable to it.rows?.map { row -> row.name } }

    /** Fails without the fix: the page kept the words after Try again had its answer, whichever question it was. */
    @Test fun tryAgainShowsTheListOnceTheRulebookAnswers() {
        for (question in listOf(gateRule, listRule)) page(question) { model, engine ->
            assertEquals(question, true, model.ui.value.rulesUnavailable)
            engine.silent.clear()
            model.refresh()
            runCurrent()
            assertEquals(question, false to listOf("Acme"), model.shown())
            assertEquals(question, false, model.ui.value.refreshing)
        }
    }

    /** Known issue #1761: the rules went as the page was opened; "Try again" on their own page over the app is enough for this one. */
    @Test fun tryAgainAnywhereIsEnough() = page(listRule) { model, engine ->
        engine.silent.clear()
        retries.ask()
        runCurrent()
        assertEquals(false to listOf("Acme"), model.shown())
    }

    /** "No organisations found" only when the server said so: a read that failed says that it did. */
    @Test fun aListTheServerDidNotGiveIsNotNoCompanies() = page { model, _ ->
        assertEquals(false, model.ui.value.notRead)
        failing = true
        model.refresh()
        runCurrent()
        assertEquals(true, model.ui.value.notRead)
        failing = false
        model.refresh()
        runCurrent()
        assertEquals(false, model.ui.value.notRead)
    }

    /** One answer of the two is not enough: nobody knows yet whether a company may be opened. */
    @Test fun theWordsStayWhileOneOfTheTwoHasNoAnswer() = page(gateRule, listRule) { model, engine ->
        engine.silent -= listRule
        model.refresh()
        runCurrent()
        assertEquals(true, model.ui.value.rulesUnavailable)
        engine.silent -= gateRule
        model.refresh()
        runCurrent()
        assertEquals(false to listOf("Acme"), model.shown())
    }

    /**
     * Fails without the fix: the phone turned, and the spinner on the company being asked about was gone (another could be
     * chosen as well), as were the words when it was refused. Opened anew, the page starts clean.
     */
    @Test fun aTurnedPhoneKeepsTheSwitchAndItsRefusal() {
        val answer = CompletableDeferred<SwitchCheck>()
        val asked = mutableListOf<String>()
        page(request = { _, id -> asked += id; answer.await() }) { model, _ ->
            val other = model.ui.value.rows!!.single().copy(id = "orgB", isOpen = false)
            model.choose(other)
            model.open("first", "u1", "orgA", "Acme")
            assertEquals("orgB", model.ui.value.switchingId)
            model.open("second", "u1", "orgA", "Acme")
            model.choose(other.copy(id = "orgC"))
            assertEquals(listOf("orgB"), asked)
            answer.complete(SwitchCheck.Refused("This company is locked."))
            runCurrent()
            model.open("second", "u1", "orgA", "Acme")
            assertEquals(null to "This company is locked.", model.ui.value.let { it.switchingId to it.refusal })
            model.open("third", "u1", "orgA", "Acme")
            assertEquals(null, model.ui.value.refusal)
        }
    }

    /** Known issue #1191: the page was left before the company answered. The refusal is then said over the app, once; read on the page, it is not. */
    @Test fun aRefusalAfterThePageWasLeftIsSaidOverTheApp() {
        val locked = SwitchCheck.Refused("This company is locked.")
        var answer = CompletableDeferred<SwitchCheck>()
        page(request = { _, _ -> answer.await() }) { model, _ ->
            val other = model.ui.value.rows!!.single().copy(id = "orgB", isOpen = false)
            // The phone turned: the page is left and comes back as the same visit.
            model.choose(other)
            model.left("first")
            model.open("first", "u1", "orgA", "Acme")
            answer.complete(locked)
            runCurrent()
            assertEquals("read on the page", null to locked.message, unread.refusal.value to model.ui.value.refusal)

            answer = CompletableDeferred()
            model.choose(other)
            model.left("first")
            answer.complete(locked)
            runCurrent()
            assertEquals(UnreadSwitchRefusal.Refusal("u1", locked), unread.refusal.value)

            // Another one chosen: what the last one came to is over, as on the iPhone. Let through, there is nothing to say.
            answer = CompletableDeferred()
            model.open("second", "u1", "orgA", "Acme")
            model.choose(other)
            assertEquals(null, unread.refusal.value)
            model.left("second")
            answer.complete(SwitchCheck.Allowed("orgB"))
            runCurrent()
            assertEquals(null, unread.refusal.value)
        }
    }
}
