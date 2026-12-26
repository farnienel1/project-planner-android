package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * VAT and UTR numbers that could not be read are never shown as blank (review of known issue #718): a save sends both,
 * so typing one over a blank would erase the other. My Profile through [AccountData.profile], Edit user's two rows
 * through [shownSensitiveFields], both on [taxIdsRead]. Each document answer is what [FirestorePlannedListener] gives
 * for it; the refusal by the real rules is in `OwnAccountRulesEmulatorTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TaxIdsReadTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val path = "users/ollie/private/taxIds"

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "sensitiveProfileDocPath" to { a -> JsonPrimitive("users/${a[0].jsonPrimitive.content}/private/taxIds") },
        // As `sensitiveProfile.ts`: the private document wins once it exists, else what is still on the users document.
        "resolveSensitiveProfile" to { a ->
            val input = a[0].jsonObject
            val from = input["privateDoc"] as? JsonObject ?: input.getValue("legacyUser").jsonObject
            JsonObject(listOf("utrNumber", "vatNumber").associateWith { from[it] ?: JsonPrimitive("") })
        },
        "maskSensitiveValue" to { a -> JsonPrimitive("•••• " + a[0].jsonPrimitive.content.takeLast(4)) },
        "SENSITIVE_VALUE_MAX" to { JsonPrimitive(20) },
        "SENSITIVE_EXPORT_OPTION_LABEL" to { JsonPrimitive("Include UTR and VAT number") },
        "canViewSensitiveProfile" to { JsonPrimitive(true) },
        // The rest of My Profile.
        "parseUserDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "parseOrganizationDocument" to { a -> a[1] },
        "parseOrganizationName" to { JsonPrimitive("Acme") },
        "displayOrganizationName" to { a -> a[0] },
        "securitySwitchOn" to { JsonPrimitive(false) },
        // Ollie's own company is this one.
        "payKeptInCompanyProfile" to { JsonPrimitive(false) },
        "ownCompanyIsAnother" to { JsonPrimitive(false) },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(false) },
        "taskViewerRole" to { json("{}") },
        "effectivePermissions" to { json("{}") },
        "personIdSet" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id"))) },
        "bookingIdsForAccount" to { JsonArray(emptyList()) },
        "ownReadIdsForAccount" to { JsonArray(emptyList()) },
        "formerLoginReadIds" to { JsonArray(emptyList()) },
        "readStoredRates" to { json("{}") },
        "resolveOrganizationCurrency" to { JsonPrimitive("GBP") },
        "employmentTypeOnDay" to { JsonPrimitive("paye") },
        "PAYRUN_SNAPSHOT_EMPLOYMENT_LABELS" to { json("""{"paye":"PAYE","selfEmployed":"Self-employed"}""") },
        "personQualifications" to { JsonArray(emptyList()) },
        "safeExternalUrl" to { JsonNull },
    )

    /** What the private document's listener says: [answer]. Everything else is the server's. */
    private inner class Store(val answer: MutableStateFlow<PlannedRows>) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = flowOf(PlannedRows(emptyList(), false, 0))
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(listOf(StoredDocument("ollie", me)), false, 0))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(listOf(StoredDocument("org1", json("{}"))), false, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> = if (path == this@TaxIdsReadTest.path) answer else flowOf(PlannedRows(emptyList(), false, 0))
    }

    /** An older app left a VAT number on the users document; the private document holds the numbers that count. */
    private val me = json("""{"id":"ollie","email":"ollie@example.test","vatNumber":"GBOLD"}""")
    private val session = Session("ollie", "ollie@example.test", "org1", "Acme", "Europe/London", "operative", me, me)
    private val saved = StoredDocument("taxIds", json("""{"vatNumber":"GB1234","utrNumber":"56789"}"""))

    private val offlineFirstOpen = PlannedRows(emptyList(), fromCache = true, failedSources = 0)
    private val refused = PlannedRows(emptyList(), fromCache = true, failedSources = 1, serverAnswered = true)
    private val serverSaysNone = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
    private val fromServer = PlannedRows(listOf(saved), fromCache = false, failedSources = 0)

    private inner class Pages(scope: TestScope, first: PlannedRows) {
        val answer = MutableStateFlow(first)
        private val engine = CannedEngine(rules)
        var profile: MyProfile? = null
        var rows: SensitiveFields? = null

        init {
            val store = Store(answer)
            val config = MutableStateFlow<JsonObject?>(null)
            val now = { 1_796_720_400_000L + scope.testScheduler.currentTime }
            val org = OrganizationData(engine, store, session, config, flowOf(emptyList()), scope.backgroundScope, nowMs = now)
            val account = AccountData(engine, org, store, session, config, scope.backgroundScope, nowMs = now)
            scope.backgroundScope.launch { account.profile.collect { if (it is AccountLoad.Ready) profile = it.value } }
            scope.backgroundScope.launch { taxIdsRead(engine, store, "ollie").collect { rows = shownSensitiveFields(engine, it, me) } }
        }

        fun closed(why: String) {
            val p = profile!!
            assertFalse("$why: My Profile", p.billingLoaded)
            assertEquals("$why: nothing is shown, the old copy included", listOf("", "", "", ""), listOf(p.vat, p.utr, p.vatSaved, p.utrSaved))
            assertEquals("$why: Edit user", SensitiveFields.NotLoaded, rows)
        }

        fun open(why: String, vat: String, utr: String) {
            val p = profile!!
            assertTrue("$why: My Profile", p.billingLoaded)
            assertEquals(why, vat to utr, p.vatSaved to p.utrSaved)
            val shown = rows as SensitiveFields.Shown
            assertEquals("$why: Edit user", vat to utr, shown.vat to shown.utr)
        }
    }

    @Test fun openedOfflineTheFirstTimeTheNumbersAreNotBlankButClosed() = runTest(UnconfinedTestDispatcher()) {
        Pages(this, offlineFirstOpen).closed("offline, nothing on the phone")
    }

    @Test fun aRefusedReadClosesThemEvenWithACopyOnThePhone() = runTest(UnconfinedTestDispatcher()) {
        val pages = Pages(this, refused)
        pages.closed("refused")
        pages.answer.value = refused.copy(documents = listOf(saved))
        pages.closed("refused, with a copy from before")
    }

    @Test fun anEmptyCacheThenTheServersAnswerOpensThem() = runTest(UnconfinedTestDispatcher()) {
        val pages = Pages(this, offlineFirstOpen)
        pages.closed("the phone has nothing")
        pages.answer.value = fromServer
        pages.open("the server has them", "GB1234", "56789")
    }

    @Test fun theServerSayingThereAreNoneOpensThem() = runTest(UnconfinedTestDispatcher()) {
        // Nothing private saved yet: what an older app left on the users document is shown (`resolveSensitiveProfile`).
        val pages = Pages(this, serverSaysNone)
        pages.open("none saved", "GBOLD", "")
        // The signal goes while the page is open: Firestore gives the same answer from the cache. The server did say so.
        pages.answer.value = serverSaysNone.copy(fromCache = true, serverAnswered = true)
        pages.open("none saved, now offline", "GBOLD", "")
    }

    @Test fun aCopyOnThePhoneIsShownOffline() = runTest(UnconfinedTestDispatcher()) {
        Pages(this, PlannedRows(listOf(saved), fromCache = true, failedSources = 0)).open("offline with a copy", "GB1234", "56789")
    }

    @Test fun theNumbersNeverPrint() {
        assertFalse(TaxIdsRead.Read(saved.data).toString().contains("GB1234"))
    }
}
