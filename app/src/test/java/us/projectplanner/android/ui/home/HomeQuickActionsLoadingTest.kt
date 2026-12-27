package us.projectplanner.android.ui.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Home's Quick actions never stay blank while the organisation document is slow or missing: as iOS
 * (`HomeView.quickActionsIconGrid` draws from the profile it has), the grid is asked for at once with no creator yet and
 * again once the document answers. Which tiles show stays the rulebook's (stand-in answers here).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeQuickActionsLoadingTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    /** The creator each `isOrganizationSuperAdmin` call was given (null: none yet). */
    private val creators = mutableListOf<String?>()

    private inner class Engine(private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent")
            val value: JsonElement = when (function) {
                "isOrganizationSuperAdmin" -> {
                    val creator = (args[1].jsonObject["creatorUserId"] as? JsonPrimitive)?.content
                    creators += creator
                    JsonPrimitive(creator == "u1")
                }
                "homeQuickActionTitle" -> JsonPrimitive("Title ${(args[0] as JsonPrimitive).content}")
                // Stand-in: the organisation's creator also gets the billing tile.
                "homeQuickActionLayout", "homeQuickActionChoices" -> {
                    val user = args[if (function == "homeQuickActionLayout") 1 else 0].jsonObject
                    val owner = (user["organizationSuperAdmin"] as? JsonPrimitive)?.content == "true"
                    JsonArray((if (owner) listOf("staff-tasks", "staff-billing") else listOf("staff-tasks")).map(::JsonPrimitive))
                }
                "homeQuickActionRemovable" -> JsonPrimitive(true)
                // Stand-ins that differ from the old Swift-copied keys, so a key Kotlin made itself would show.
                "homeQuickActionOrderStorageKey" -> JsonPrimitive("rulebook-order:${(args[0] as JsonPrimitive).content}")
                "homeQuickActionHintStorageKey" -> JsonPrimitive("rulebook-hint:${(args[0] as JsonPrimitive).content}")
                else -> return RuleAnswer.NoAnswer("not canned")
            }
            return RuleAnswer.Value(value)
        }
    }

    private class Listener(val organization: Flow<PlannedRows>, override val retryAsks: Flow<Unit>? = null) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = organization
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private class Store(private var shown: Boolean = true) : HomeQuickActionStore {
        val saved = mutableListOf<List<String>>()

        /** Every key the model read or wrote under. */
        val keys = mutableListOf<String>()
        override fun order(key: String): List<String>? { keys += key; return saved.lastOrNull() }
        override fun setOrder(key: String, ids: List<String>) { keys += key; saved += ids }
        override fun hintShown(key: String): Boolean { keys += key; return shown }
        override fun markHintShown(key: String) { keys += key; shown = true }
    }

    private val session = Session(
        uid = "u1",
        email = "me@example.test",
        organizationId = "org1",
        organizationName = "Test",
        timeZone = "Europe/London",
        permissionLevel = "admin",
        user = JsonObject(emptyMap()),
        userDocument = JsonObject(mapOf("role" to JsonPrimitive("admin"))),
    )

    private fun tiles(model: HomeQuickActionsViewModel) = (model.state.value as HomeQuickActionsState.Ready).tiles.map { it.id }

    /** A tile's words are `homeQuickActionTitle`'s for this person (1.188.0, point 83), whatever other tiles they have; the line break stays. */
    @Test fun addUsersTileSaysAddOperativeToAnOperativesManager() = runBlocking<Unit> {
        val manager = JsonObject(mapOf("role" to JsonPrimitive("manager")))
        val admin = JsonObject(mapOf("role" to JsonPrimitive("admin")))
        suspend fun title(user: JsonObject): String {
            val rules = object : RulebookEngine by Engine() {
                override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when (function) {
                    "homeQuickActionTitle" -> RuleAnswer.Value(JsonPrimitive(if (args[1] == manager) "Add\noperative" else "Add\nuser"))
                    "homeQuickActionRemovable" -> RuleAnswer.Value(JsonPrimitive(true))
                    else -> RuleAnswer.Value(JsonArray(listOf("staff-add-user", "staff-manage-users").map(::JsonPrimitive)))
                }
                override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
            }
            val ready = HomeQuickActionsViewModel.build(rules, user, JsonObject(emptyMap()), saved = null) as HomeQuickActionsState.Ready
            return ready.tiles.first { it.id == "staff-add-user" }.title
        }
        assertEquals("Add\noperative", title(manager))
        assertEquals("Add\nuser", title(admin))
    }

    @Test fun theGridIsDrawnBeforeTheOrganisationDocumentAnswers() {
        val organization = MutableSharedFlow<PlannedRows>(extraBufferCapacity = 4)
        val model = HomeQuickActionsViewModel(Engine(), Listener(organization), Store())
        model.open(session)
        // Nothing from the listener yet: the grid is there already, with no creator passed.
        assertEquals(listOf("staff-tasks"), tiles(model))
        assertEquals(listOf<String?>(null), creators)
    }

    @Test fun onlyTheEmptyCacheAnsweringStillGivesTheGrid() {
        val organization = MutableSharedFlow<PlannedRows>(extraBufferCapacity = 4)
        val model = HomeQuickActionsViewModel(Engine(), Listener(organization), Store())
        model.open(session)
        organization.tryEmit(PlannedRows(emptyList(), fromCache = true, failedSources = 0))
        assertEquals(listOf("staff-tasks"), tiles(model))
    }

    @Test fun theDocumentArrivingAsksTheRulebookAgainWithTheCreator() {
        val organization = MutableSharedFlow<PlannedRows>(extraBufferCapacity = 4)
        val model = HomeQuickActionsViewModel(Engine(), Listener(organization), Store())
        model.open(session)
        val doc = StoredDocument("org1", JsonObject(mapOf("creatorUserId" to JsonPrimitive("u1"))))
        organization.tryEmit(PlannedRows(listOf(doc), fromCache = false, failedSources = 0))
        assertEquals(listOf("staff-tasks", "staff-billing"), tiles(model))
        assertEquals("u1", creators.last())
    }

    @Test fun aMissingDocumentStillGivesTheGrid() {
        val organization = MutableSharedFlow<PlannedRows>(extraBufferCapacity = 4)
        val model = HomeQuickActionsViewModel(Engine(), Listener(organization), Store())
        model.open(session)
        organization.tryEmit(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        assertEquals(listOf("staff-tasks"), tiles(model))
    }

    @Test fun noAnswerIsCouldntLoadTheRulesNeverABlankGrid() {
        val model = HomeQuickActionsViewModel(Engine(silent = setOf("isOrganizationSuperAdmin")), Listener(MutableSharedFlow()), Store())
        model.open(session)
        assertEquals(HomeQuickActionsState.RulesUnavailable, model.state.value)
        val noWords = HomeQuickActionsViewModel(Engine(silent = setOf("homeQuickActionTitle")), Listener(MutableSharedFlow()), Store())
        noWords.open(session)
        assertTrue(noWords.state.value is HomeQuickActionsState.RulesUnavailable)
    }

    /** Known issue #1761: the rules went as Home was opened. "Try again" somewhere else is enough for the grid too. */
    @Test fun aGridWithNoAnswerIsAskedAgainOnTryAgainAnywhere() {
        val silent = mutableSetOf("homeQuickActionLayout")
        val retries = ReadRetries()
        val model = HomeQuickActionsViewModel(Engine(silent), Listener(MutableSharedFlow(), retries.asked), Store())
        model.open(session)
        assertEquals(HomeQuickActionsState.RulesUnavailable, model.state.value)
        silent.clear()
        retries.ask()
        assertEquals(listOf("staff-tasks"), tiles(model))
        val before = creators.size
        retries.ask()
        assertEquals("a grid that is there is left alone", before, creators.size)
    }

    @Test fun customiseAndSavingWaitForTheOrganisationDocument() {
        // Review of #309: an order saved before the creator is known would drop the creator's own tiles.
        val organization = MutableSharedFlow<PlannedRows>(extraBufferCapacity = 4)
        val store = Store()
        val model = HomeQuickActionsViewModel(Engine(), Listener(organization), store)
        model.open(session)
        model.toggleCustomise()
        assertEquals(false, model.customising.value)
        model.remove("staff-tasks")
        assertTrue(store.saved.isEmpty())
        val doc = StoredDocument("org1", JsonObject(mapOf("creatorUserId" to JsonPrimitive("u1"))))
        organization.tryEmit(PlannedRows(listOf(doc), fromCache = false, failedSources = 0))
        model.toggleCustomise()
        assertEquals(true, model.customising.value)
        model.remove("staff-billing")
        assertEquals(listOf(listOf("staff-tasks")), store.saved)
    }

    private fun ownedOrganization() = PlannedRows(
        listOf(StoredDocument("org1", JsonObject(mapOf("creatorUserId" to JsonPrimitive("u1"))))), fromCache = false, failedSources = 0,
    )

    @Test fun theOrderIsReadAndSavedOnlyUnderTheRulebooksKey() {
        val organization = MutableSharedFlow<PlannedRows>(extraBufferCapacity = 4)
        val store = Store()
        val model = HomeQuickActionsViewModel(Engine(), Listener(organization), store)
        model.open(session)
        organization.tryEmit(ownedOrganization())
        model.toggleCustomise()
        model.remove("staff-billing")
        assertEquals(listOf(listOf("staff-tasks")), store.saved)
        assertTrue("got ${store.keys}", store.keys.isNotEmpty())
        assertTrue("got ${store.keys}", store.keys.all { it == "rulebook-order:u1" || it == "rulebook-hint:u1" })
        assertTrue(store.keys.contains("rulebook-order:u1"))
    }

    @Test fun theHintIsNotedUnderTheRulebooksKey() {
        val organization = MutableSharedFlow<PlannedRows>(extraBufferCapacity = 4)
        val store = Store(shown = false)
        val model = HomeQuickActionsViewModel(Engine(), Listener(organization), store)
        model.open(session)
        organization.tryEmit(ownedOrganization())
        model.toggleCustomise()
        assertEquals(true, model.hint.value)
        model.dismissHint()
        assertEquals(false, model.hint.value)
        // Asked once (hintShown) and noted once (markHintShown), both under the rulebook's hint key.
        assertEquals(listOf("rulebook-hint:u1", "rulebook-hint:u1"), store.keys.filter { it.contains("hint") })
        assertTrue("got ${store.keys}", store.keys.all { it == "rulebook-order:u1" || it == "rulebook-hint:u1" })
        // Shown once: the next Customise has no hint.
        model.toggleCustomise()
        model.toggleCustomise()
        assertEquals(false, model.hint.value)
    }

    @Test fun noAnswerForAKeyIsCouldntLoadTheRulesAndNothingIsReadOrSaved() {
        listOf("homeQuickActionOrderStorageKey", "homeQuickActionHintStorageKey").forEach { function ->
            val organization = MutableSharedFlow<PlannedRows>(extraBufferCapacity = 4)
            val store = Store()
            val model = HomeQuickActionsViewModel(Engine(silent = setOf(function)), Listener(organization), store)
            model.open(session)
            organization.tryEmit(ownedOrganization())
            assertEquals(function, HomeQuickActionsState.RulesUnavailable, model.state.value)
            model.toggleCustomise()
            model.remove("staff-tasks")
            assertEquals(function, false, model.customising.value)
            assertTrue(function, store.keys.isEmpty() && store.saved.isEmpty())
        }
    }
}
