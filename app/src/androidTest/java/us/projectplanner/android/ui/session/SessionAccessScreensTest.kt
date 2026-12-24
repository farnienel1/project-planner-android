package us.projectplanner.android.ui.session

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionAccessWatch
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.data.SignedInUser
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.ui.gates.AccountDeactivatedGate
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.PageHost

/**
 * What a person sees when their account changes on the server while a page is open: the app's own watch, count, scope
 * key, page host and gate, put together as `AppRoot`'s `SessionScreens` does (its own pages need the live services).
 */
@RunWith(AndroidJUnit4::class)
class SessionAccessScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun person(role: String, vararg extra: Pair<String, JsonElement>) = JsonObject(
        mapOf("organizationId" to JsonPrimitive("o1"), "role" to JsonPrimitive(role), "isActive" to JsonPrimitive(true)) + extra,
    )

    /** The server's `users/u1`; the company and the membership never change here. */
    private val account = MutableStateFlow(person("manager"))

    private val listener = object : PlannedListener {
        override fun listenDocument(path: String): Flow<PlannedRows> = when {
            path == "users/u1" -> account.map { PlannedRows(listOf(StoredDocument("u1", it)), fromCache = false, failedSources = 0) }
            path.startsWith("organizations/") ->
                MutableStateFlow(PlannedRows(listOf(StoredDocument("o1", JsonObject(emptyMap()))), fromCache = false, failedSources = 0))
            else -> MutableStateFlow(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
    }

    private val noReads = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = error("no read here: $path")
        override suspend fun serverOnly(path: String): DocumentRead = error("no read here: $path")
    }

    /** The answers compared, from the stored role alone. */
    private object Rules : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            val role = (args[0] as JsonObject).getValue("role")
            return when (function) {
                "taskViewerRole", "effectivePermissions" -> RuleAnswer.Value(JsonObject(mapOf("role" to role)))
                "navigationPages" -> RuleAnswer.Value(JsonArray(listOf(role)))
                else -> RuleAnswer.NoAnswer("not here")
            }
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    /** `SessionRepository.reopen`'s answer for these accounts (the real one: `SessionRepositoryTest`). */
    private fun gate(user: JsonObject): SessionGate {
        if (user["isActive"] == JsonPrimitive(false)) return SessionGate.Deactivated("o1")
        return SessionGate.Open(Session(
            uid = "u1", email = null, organizationId = "o1", organizationName = "Test", timeZone = "Europe/London",
            permissionLevel = (user.getValue("role") as JsonPrimitive).content, user = user, userDocument = user,
        ))
    }

    private fun show() {
        val watch = SessionAccessWatch(Rules, listener, noReads) { _, _, _ -> gate(account.value) }
        val gates = AccessCount().count(watch.gates(SignedInUser("u1", null, emailVerified = true)) { gate(account.value) })
        rule.setContent {
            val ui by remember { gates }.collectAsState(initial = null)
            val (gate, access) = ui ?: return@setContent
            if (gate is SessionGate.Open) App(gate.session, access)
            else {
                ClearSessionViewModels()
                AccountDeactivatedGate(hasOther = false, onSwitch = {}, onSignOut = {})
            }
        }
    }

    @Composable
    private fun App(session: Session, access: Int) = SessionViewModelScope(key = sessionScopeKey(session, access)) {
        PageHost(
            selectTab = {},
            tabs = {
                val nav = LocalNavigator.current
                Column {
                    Text(session.permissionLevel, Modifier.testTag("home"))
                    Button(onClick = { nav.open("managersPage") }, modifier = Modifier.testTag("openPage")) { Text("Open") }
                }
            },
            page = {
                var typed by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(typed, onValueChange = { typed = it }, modifier = Modifier.testTag("page.notes"))
            },
        )
    }

    private fun openAPageAndType() {
        show()
        rule.onNodeWithTag("home").assertTextContains("manager")
        rule.onNodeWithTag("openPage").performClick()
        rule.onNodeWithTag("page.notes").performTextInput("Half a note")
    }

    private fun serverSays(user: JsonObject) {
        account.value = user
        rule.waitForIdle()
    }

    @Test fun aPersonDeactivatedWithAPageOpenSeesTheDeactivatedPage() {
        openAPageAndType()
        serverSays(person("manager", "isActive" to JsonPrimitive(false)))
        rule.onNodeWithTag("page.notes").assertDoesNotExist()
        rule.onNodeWithTag("home").assertDoesNotExist()
        rule.onNodeWithTag("accountDeactivated.signOut").assertIsDisplayed()
        // Made active again: straight back in, at Home, with nothing of the old page.
        serverSays(person("manager"))
        rule.onNodeWithTag("home").assertTextContains("manager")
        rule.onNodeWithTag("accountDeactivated.signOut").assertDoesNotExist()
        rule.onNodeWithTag("page.notes").assertDoesNotExist()
    }

    @Test fun aManagerMadeAnOperativeLeavesTheManagersPage() {
        openAPageAndType()
        serverSays(person("operative"))
        rule.onNodeWithTag("page.notes").assertDoesNotExist()
        rule.onNodeWithTag("home").assertTextContains("operative")
        // And back again, without a restart.
        serverSays(person("manager"))
        rule.onNodeWithTag("home").assertTextContains("manager")
    }

    @Test fun aHeartbeatKeepsThePageAndWhatWasTyped() {
        openAPageAndType()
        serverSays(person("manager", "lastSeenAt" to JsonPrimitive(1_796_000_000L), "fcmToken" to JsonPrimitive("token")))
        rule.onNodeWithTag("page.notes").assertTextContains("Half a note")
        serverSays(person("manager", "mobileNumber" to JsonPrimitive("07700 900000")))
        rule.onNodeWithTag("page.notes").assertTextContains("Half a note")
    }
}
