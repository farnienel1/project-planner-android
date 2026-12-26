package us.projectplanner.android.ui.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.tabs.MainTab

/** Where a person is after their access changed ([OpenPlace], known issue #713). Its screens: `SessionAccessScreensTest`. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenPlaceTest {
    /** The answers `accessTakenAway` compares, from the toggles stored; [go] false: no answer. */
    private class Rules(private val go: CompletableDeferred<Boolean> = CompletableDeferred(true)) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when {
            !go.await() -> RuleAnswer.NoAnswer("no rules")
            function == "taskViewerRole" -> RuleAnswer.Value(JsonObject(mapOf("role" to JsonPrimitive("manager"))))
            function == "effectivePermissions" -> RuleAnswer.Value(args[0])
            function == "isOrganizationSuperAdmin" -> RuleAnswer.Value(JsonPrimitive(false))
            function == "navigationPages" -> RuleAnswer.Value(JsonArray(emptyList()))
            else -> RuleAnswer.NoAnswer("not here: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private fun session(vararg on: String) = JsonObject(on.associateWith { JsonPrimitive(true) }).let { user ->
        Session(
            uid = "u1", email = null, organizationId = "o1", organizationName = "Test", timeZone = "Europe/London",
            permissionLevel = "manager", user = user, userDocument = user,
        )
    }

    private val page = Page("person", mapOf("id" to "u2"))

    /** On the Operatives tab with a page open, as a manager with the materials toggle. */
    private fun onOperatives() = OpenPlace().apply {
        enter(0)
        at(session("materials"), 0) { listOf(page) }
        tab = MainTab.Operatives
    }

    @Test fun anotherAccessStartsAtHomeUntilTheRulebookAnswers() = runTest {
        val place = onOperatives()
        val now = session("materials", "projects")
        val go = CompletableDeferred<Boolean>()
        place.enter(1)
        assertEquals("before anything of the new access is drawn", MainTab.Home, place.tab)
        place.at(now, 1) { emptyList() }
        val back = async { place.back(now, Rules(go)) }
        runCurrent()
        assertEquals("still asking", MainTab.Home, place.tab)
        go.complete(true)
        val left = back.await()!!
        assertEquals(MainTab.Operatives to listOf(page), left.tab to left.pages)
        assertNull("once", place.back(now, Rules()))
    }

    /** The tap and the change reach the app in one frame, so the page opened (or closed) was never drawn that way. */
    @Test fun aPageOpenedOrClosedJustBeforeTheChangeCounts() = runTest {
        val now = session("materials", "projects")
        val next = Page("task", mapOf("id" to "t1"))
        suspend fun after(tap: MutableList<Page>.() -> Unit): List<Page> {
            val stack = mutableListOf(page)
            val place = OpenPlace().apply { at(session("materials"), 0) { stack.toList() } }
            stack.tap()
            place.enter(1)
            place.at(now, 1) { emptyList() }
            return place.back(now, Rules())!!.pages
        }
        assertEquals(listOf(page, next), after { add(next) })
        assertEquals(emptyList<Page>(), after { clear() })
    }

    @Test fun somethingTakenAwayOrNoAnswerStaysAtHome() = runTest {
        for ((now, rules) in listOf(session("projects") to Rules(), session("materials", "projects") to Rules(CompletableDeferred(false)))) {
            val place = onOperatives()
            place.enter(1)
            place.at(now, 1) { emptyList() }
            assertNull(place.back(now, rules))
            assertEquals(MainTab.Home, place.tab)
        }
    }

    /** Two documents of one change reach the phone one after the other. */
    @Test fun aSecondChangeBeforeTheAnswerIsJudgedFromTheFirstPlace() = runTest {
        val place = onOperatives()
        place.enter(1)
        place.at(session("materials", "projects"), 1) { emptyList() }
        place.enter(2)
        val more = session("materials", "projects", "wholesalers")
        place.at(more, 2) { emptyList() }
        assertEquals(MainTab.Operatives, place.back(more, Rules())!!.tab)

        val less = onOperatives()
        less.enter(1)
        less.at(session("materials", "projects"), 1) { emptyList() }
        less.enter(2)
        less.at(session("projects"), 2) { emptyList() }
        assertNull("the second one took something away", less.back(session("projects"), Rules()))
    }

    @Test fun aTabChosenMeanwhileIsNotLeft() = runTest {
        val place = onOperatives()
        val now = session("materials", "projects")
        place.enter(1)
        place.at(now, 1) { emptyList() }
        place.tab = MainTab.Settings
        assertNull(place.back(now, Rules()))
        assertEquals(MainTab.Settings, place.tab)
    }

    @Test fun theSameAccessMovesNobody() = runTest {
        val place = onOperatives()
        place.enter(0)
        assertEquals(MainTab.Operatives, place.tab)
        assertNull(place.back(session("materials"), Rules()))
    }
}
