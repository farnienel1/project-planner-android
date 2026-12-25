package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The person's own photo and name on Home and in Settings follow their live `users/{uid}` (iOS `userStore.currentUser`;
 * known issue #1160): the session's copy is from when the company opened, so a photo saved in My Profile stayed the old
 * one there until the app was started again. The canned rules answer as the readers do for these documents.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SignedInPersonTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val atSignIn = json("""{"firstName":"Olly","surname":"Op","displayName":"Olly Op"}""")
    private val changed = json("""{"firstName":"Ollie","surname":"Op","displayName":"Ollie Op","profilePhotoURL":"https://photos.test/new.jpg"}""")
    private val session = Session("ollie", "ollie@example.test", "org1", "Acme", "Europe/London", "operative", atSignIn, atSignIn)

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "parseUserDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "parseOrganizationDocument" to { a -> a[1] },
        "parseOrganizationName" to { JsonPrimitive("Acme") },
        "displayOrganizationName" to { a -> a[0] },
        "safeExternalUrl" to { a -> a[0] },
        "dataCheckPanelEnabled" to { JsonPrimitive(false) },
        "dataCheckPanelVisible" to { JsonPrimitive(false) },
        "settingsHeaderText" to { a ->
            fun given(name: String) = (a[0].jsonObject[name] as? JsonPrimitive)?.content.orEmpty()
            JsonObject(mapOf(
                "displayName" to JsonPrimitive("${given("firstName")} ${given("surname")}"), "organizationLine" to JsonPrimitive("Acme"),
                "roleBadge" to JsonNull, "initials" to JsonPrimitive("OO"),
            ))
        },
    )

    /** Firestore with [own], the person's `users/{uid}` as its listener gives it; the organisation, and nothing else. */
    private class Store(val own: MutableStateFlow<PlannedRows>, override val retryAsks: Flow<Unit>? = null) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = flowOf(none)
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(none)
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> =
            flowOf(PlannedRows(listOf(StoredDocument("org1", JsonObject(emptyMap()))), false, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> = if (path == "users/ollie") own else flowOf(none)
    }

    private fun rows(document: JsonObject) = PlannedRows(listOf(StoredDocument("ollie", document)), false, 0)

    @Test fun aPhotoAndANameChangedWhileTheAppIsOpenAreTheOnesShown() = runTest(UnconfinedTestDispatcher()) {
        val store = Store(MutableStateFlow(none))
        val shown = mutableListOf<SignedInPerson>()
        backgroundScope.launch { signedInPerson(CannedEngine(rules), store, session).collect { shown += it } }
        val before = SignedInPerson("Olly", "Op", "Olly Op", null)
        assertEquals(listOf(before), shown)
        store.own.value = rows(atSignIn)
        assertEquals("the same document changes nothing", listOf(before), shown)
        store.own.value = rows(changed)
        val after = SignedInPerson("Ollie", "Op", "Ollie Op", "https://photos.test/new.jpg")
        assertEquals(listOf(before, after), shown)
        // The document not there for a moment (a lost listener): the last one shown stays.
        store.own.value = none
        assertEquals(listOf(before, after), shown)
    }

    @Test fun withoutTheRulebooksAnswerTheSessionsCopyStays() = runTest(UnconfinedTestDispatcher()) {
        val shown = mutableListOf<SignedInPerson>()
        val store = Store(MutableStateFlow(rows(changed)))
        backgroundScope.launch { signedInPerson(CannedEngine(rules - "parseUserDocument"), store, session).collect { shown += it } }
        assertEquals(listOf(SignedInPerson.of(atSignIn)), shown)
    }

    /** A new photo that came while the rulebook had no answer: Try again on any page brings it, though the document does not change again. */
    @Test fun aChangeWithoutAnAnswerIsAskedAboutAgainOnTryAgain() = runTest(UnconfinedTestDispatcher()) {
        val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val answers = (rules - "parseUserDocument").toMutableMap()
        val store = Store(MutableStateFlow(rows(changed)), asked)
        val shown = mutableListOf<SignedInPerson>()
        backgroundScope.launch { signedInPerson(CannedEngine(answers), store, session).collect { shown += it } }
        assertEquals(listOf("Olly"), shown.map { it.firstName })
        answers["parseUserDocument"] = rules.getValue("parseUserDocument")
        asked.emit(Unit)
        assertEquals(listOf("Olly", "Ollie"), shown.map { it.firstName })
    }

    /** Back on Home from My Profile: the page collects again, and starts with what it last showed, not the sign-in copy. */
    @Test fun openedAgainItStartsWithTheLastOneShown() = runTest(UnconfinedTestDispatcher()) {
        val store = Store(MutableStateFlow(rows(changed)))
        val person = signedInPerson(CannedEngine(rules), store, session)
        person.first { it.firstName == "Ollie" }
        store.own.value = none
        assertEquals("Ollie", person.first().firstName)
    }

    @Test fun theSettingsHeaderShowsThem() = runTest(UnconfinedTestDispatcher()) {
        val store = Store(MutableStateFlow(rows(atSignIn)))
        val account = account(store)
        var hub: SettingsHub? = null
        backgroundScope.launch { account.hub.collect { if (it is AccountLoad.Ready) hub = it.value } }
        assertEquals("Olly Op" to null, hub?.let { it.header.displayName to it.photoUrl })
        store.own.value = rows(changed)
        assertEquals("Ollie Op" to "https://photos.test/new.jpg", hub?.let { it.header.displayName to it.photoUrl })
    }

    private fun TestScope.account(store: Store): AccountData {
        val engine = CannedEngine(rules)
        val config = MutableStateFlow<JsonObject?>(null)
        val now = { 1_796_720_400_000L + testScheduler.currentTime }
        val org = OrganizationData(engine, store, session, config, flowOf(emptyList()), backgroundScope, nowMs = now)
        return AccountData(engine, org, store, session, config, backgroundScope, nowMs = now)
    }

    private companion object {
        val none = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
    }
}
