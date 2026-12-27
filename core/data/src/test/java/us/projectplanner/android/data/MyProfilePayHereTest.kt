package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * 1.189.0, steps 3 and 8: what My Profile says of the pay of somebody who has a company open that is not their own. It is this
 * company's, from its pay profile of them, private pay on or off; never the 999 a day and the PAYE on their account, and never
 * "Self-employed" nobody chose. The rules are canned in their real shapes; `AccountDataTest` asks the real ones.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyProfilePayHereTest {
    private val payFields = setOf("payBasis", "dayRate", "hourlyRate", "employmentType", "employmentTypeTransitionFrom", "employmentTypeEffectiveAt")
    private fun JsonArray.ofAnother(): Boolean = this[0].jsonObject.let { (it["homeOrganizationId"] ?: JsonNull) !in listOf(JsonNull, it["organizationId"]) }

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "ownCompanyIsAnother" to { a -> JsonPrimitive(a.ofAnother()) },
        "payKeptInCompanyProfile" to { a -> JsonPrimitive(a.ofAnother() || a[0].jsonObject["privatePay"] == JsonPrimitive(true)) },
        "personPayProfileIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id")) + (a[0].jsonObject["formerUserIds"] as? JsonArray).orEmpty()) },
        "payProfilePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/payProfiles/${a[1].jsonPrimitive.content}") },
        "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
        "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + (a[1] as? JsonObject)?.getValue("fields")?.jsonObject.orEmpty()) },
        // Of somebody whose own company is another one: their account without its pay, this company's profile over it.
        "payEditorStartingValues" to { a ->
            val person = a[0].jsonObject
            val asked = a[2].jsonObject
            check(asked["privatePay"] == JsonPrimitive(true) && person["organizationId"] != asked["organizationId"]) { "asked for a member: $asked" }
            val record = JsonObject(person - payFields + (a[1] as? JsonObject)?.getValue("fields")?.jsonObject.orEmpty())
            figuresObj("record" to record, "employmentType" to (record["employmentType"] ?: JsonNull), "source" to "payProfile")
        },
        "employmentTypeNotChosen" to { a -> JsonPrimitive(a.ofAnother() && (a[0].jsonObject["employmentType"] ?: JsonNull) == JsonNull) },
        "EMPLOYMENT_TYPE_NOT_SET_LABEL" to { JsonPrimitive("Not set") },
        "TIMESHEET_RATE_NOT_SET_TEXT" to { JsonPrimitive("Rate not set") },
        "PAY_NOT_READ_MESSAGE" to { JsonPrimitive(NOT_READ) },
        "securitySwitchOn" to { a -> (a[0] as? JsonObject)?.get("privatePay") ?: JsonPrimitive(false) },
        // The reader: no type stored is self-employed.
        "parseUserDocument" to { a -> JsonObject(mapOf<String, JsonElement>("employmentType" to JsonPrimitive("self_employed")) + a[1].jsonObject + ("id" to a[0])) },
        "readStoredRates" to { a -> figuresObj("payBasis" to a[0].jsonObject["payBasis"], "dayRate" to a[0].jsonObject["dayRate"]) },
        "resolveOrganizationCurrency" to { JsonPrimitive("GBP") },
        "formatMoney" to { a -> JsonPrimitive("£" + a[0].jsonPrimitive.content.removeSuffix(".0")) },
        "employmentTypeOnDay" to { a -> a[0].jsonObject.getValue("employmentType") },
        "PAYRUN_SNAPSHOT_EMPLOYMENT_LABELS" to { figuresObj("paye" to "PAYE", "selfEmployed" to "Self-employed") },
        // The rest of My Profile.
        "sensitiveProfileDocPath" to { JsonPrimitive("users/ollie/private/taxIds") },
        "resolveSensitiveProfile" to { figuresObj("utrNumber" to "", "vatNumber" to "") },
        "maskSensitiveValue" to { JsonPrimitive("") },
        "SENSITIVE_VALUE_MAX" to { JsonPrimitive(20) },
        "SENSITIVE_EXPORT_OPTION_LABEL" to { JsonPrimitive("Include UTR and VAT number") },
        "canViewSensitiveProfile" to { JsonPrimitive(true) },
        "parseOrganizationDocument" to { a -> a[1] },
        "parseOrganizationName" to { JsonPrimitive("Acme") },
        "displayOrganizationName" to { a -> a[0] },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(false) },
        "taskViewerRole" to { JsonObject(emptyMap()) },
        "effectivePermissions" to { JsonObject(emptyMap()) },
        "personIdSet" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id"))) },
        "bookingIdsForAccount" to { JsonArray(emptyList()) },
        "ownReadIdsForAccount" to { JsonArray(emptyList()) },
        "formerLoginReadIds" to { JsonArray(emptyList()) },
        "personQualifications" to { a -> JsonArray((a[0].jsonObject.getValue("rows") as JsonArray).flatMap { it.jsonObject["qualifications"] as? JsonArray ?: JsonArray(emptyList()) }) },
        "parseOperativeDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "parseUserEmailClaim" to { a -> a[0].jsonObject.getValue("userId") },
        "rosterPeople" to { a -> figuresObj("people" to a[0]) },
        // As the rule for these entries: the one on an email the company gave the person.
        "operativeRowsForPerson" to { a ->
            val input = a[0].jsonObject
            JsonArray((input.getValue("operatives") as JsonArray).filter { (input["emailClaims"] as? JsonObject)?.get(it.jsonObject.getValue("email").jsonPrimitive.content) == input.getValue("person").jsonObject["id"] })
        },
        "safeExternalUrl" to { JsonNull },
    )

    /** The pay profiles here by id: under the login they have now ([own]) and an older one. */
    private inner class Store(
        val me: JsonObject, val own: MutableStateFlow<PlannedRows>, val older: PlannedRows, val lists: Map<String, MutableStateFlow<PlannedRows>>,
    ) : PlannedListener {
        val asked = mutableListOf<String>()

        /** The company's lists that were listened to. */
        val heard = mutableListOf<String>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            queries.singleOrNull()?.collection.let { name -> (lists[name] ?: flowOf(none)).onStart { heard += name.orEmpty() } }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(listOf(StoredDocument("ollie", me)), false, 0))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(listOf(StoredDocument("org-1", JsonObject(emptyMap()))), false, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> {
            if ("payProfiles" in path) asked += path
            return if (path == "organizations/org-1/payProfiles/ollie") own else flowOf(none)
        }
        override fun listenOldLoginDocument(path: String): Flow<PlannedRows> { asked += path; return flowOf(older) }
    }

    private val none = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
    private fun stored(vararg fields: Pair<String, Any?>) = PlannedRows(listOf(StoredDocument("p", figuresObj(*fields))), fromCache = false, failedSources = 0)
    private val paidHere = stored("employmentType" to "paye", "payBasis" to "day", "dayRate" to 150)
    private val failed = PlannedRows(emptyList(), fromCache = true, failedSources = 1, serverAnswered = true)

    /** Their account as another company keeps it. */
    private val account = figuresObj(
        "id" to "ollie", "email" to "ollie@x.test", "organizationId" to "org-1", "homeOrganizationId" to "org-2", "formerUserIds" to listOf("inv-ollie"),
        "payBasis" to "day", "dayRate" to 999, "employmentType" to "paye",
    )

    /** Rate, "Rate not set", type and "could not be read", in that order. */
    private fun MyProfile.pay() = listOf(rate, rateNotSet, employment, payNotRead)

    private inner class Page(
        scope: TestScope, first: PlannedRows, privatePay: Boolean = false, me: JsonObject = account, older: PlannedRows = none, without: String = "",
        level: String = "operative", lists: Map<String, MutableStateFlow<PlannedRows>> = emptyMap(), more: Map<String, (JsonArray) -> JsonElement> = emptyMap(),
    ) {
        val answer = MutableStateFlow(first)
        val store = Store(me, answer, older, lists)
        var state: AccountLoad<MyProfile>? = null
        val shown get() = (state as AccountLoad.Ready).value.pay()

        init {
            val engine = CannedEngine(rules + more - without)
            val session = Session("ollie", "ollie@x.test", "org-1", "Acme", "Europe/London", level, me, me)
            val config = MutableStateFlow<JsonObject?>(figuresObj("privatePay" to privatePay))
            val now = { 1_796_720_400_000L + scope.testScheduler.currentTime }
            val org = OrganizationData(engine, store, session, config, flowOf(emptyList()), scope.backgroundScope, nowMs = now)
            val data = AccountData(engine, org, store, session, config, scope.backgroundScope, nowMs = now, waitMs = 1_000)
            scope.backgroundScope.launch { data.profile.collect { state = it } }
        }
    }

    private fun page(test: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { test() }

    @Test fun whatThisCompanyPaysThemIsShownPrivatePayOnOrOff() = page {
        for (privatePay in listOf(false, true)) assertEquals("private pay $privatePay", listOf("£150", null, "PAYE", null), Page(this, paidHere, privatePay).shown)
        // Filed here under the login they had before.
        assertEquals("an older login's", listOf("£150", null, "PAYE", null), Page(this, none, older = paidHere).shown)
    }

    @Test fun aCompanyThatHasSetNothingSaysSo() = page {
        for (privatePay in listOf(false, true)) assertEquals("private pay $privatePay", listOf(null, "Rate not set", "Not set", null), Page(this, none, privatePay).shown)
        assertEquals("a rate and no type", listOf("£150", null, "Not set", null), Page(this, stored("payBasis" to "day", "dayRate" to 150)).shown)
        assertEquals("a type and no rate", listOf(null, "Rate not set", "Self-employed", null), Page(this, stored("employmentType" to "self_employed")).shown)
    }

    /** Neither is "no profile": no "Not set", no older login's pay, and the page itself still opens. */
    @Test fun aRefusedOrFailedReadIsNotCalledNotSet() = page {
        for (privatePay in listOf(false, true)) for (read in listOf(failed, failed.copy(refused = true))) {
            val open = Page(this, read, privatePay, older = paidHere)
            assertEquals("$privatePay $read", listOf(null, null, null, NOT_READ), open.shown)
            open.answer.value = paidHere
            assertEquals("the server answers", listOf("£150", null, "PAYE", null), open.shown)
        }
    }

    /** With no signal nothing is said for a moment, then that it could not be read; the page is offline then. */
    @Test fun withNoSignalItIsSaidAfterTheWait() = page {
        val open = Page(this, PlannedRows(emptyList(), fromCache = true, failedSources = 0))
        assertEquals(listOf(null, null, null, null), open.shown)
        advanceTimeBy(1_001)
        assertEquals(listOf(null, null, null, NOT_READ), open.shown)
        assertEquals(true, (open.state as AccountLoad.Ready).offline)
    }

    /** Everybody else as before: their account's pay with private pay off, and nothing else is asked for. */
    @Test fun anOrdinaryMembersPageIsAsItWas() = page {
        val home = JsonObject(account - "homeOrganizationId")
        val off = Page(this, failed, me = home)
        assertEquals(listOf("£999", null, "PAYE", null), off.shown)
        assertEquals(emptyList<String>(), off.store.asked)
        assertEquals("with private pay the profile goes over it", listOf("£150", null, "PAYE", null), Page(this, paidHere, privatePay = true, me = home).shown)
        assertEquals("none", listOf("£999", null, "PAYE", null), Page(this, none, privatePay = true, me = home).shown)
        assertEquals("one that failed", listOf("£999", null, "PAYE", null), Page(this, failed, privatePay = true, me = home).shown)
    }

    @Test fun withNoAnswerFromTheRulesNothingIsGuessed() = page {
        val pay = listOf(
            "ownCompanyIsAnother", "payKeptInCompanyProfile", "personPayProfileIds", "payProfilePath", "payEditorStartingValues", "employmentTypeNotChosen",
            "EMPLOYMENT_TYPE_NOT_SET_LABEL", "TIMESHEET_RATE_NOT_SET_TEXT",
        )
        for (gone in pay) assertEquals(gone, AccountLoad.RulesUnavailable, Page(this, none, without = gone).state)
        assertEquals(AccountLoad.RulesUnavailable, Page(this, failed, without = "PAY_NOT_READ_MESSAGE").state)
    }

    /**
     * 1.199.0 (§11): a visiting manager's own entry is on the email this company gave them. My Profile lists its qualifications, as
     * My Qualifications does; the page does not wait for the claims. An entry found by a booking id is still found.
     */
    @Test fun myProfileListsTheEntryOnTheEmailUsedHere() = page {
        fun entry(id: String, email: String, name: String) = StoredDocument(id, figuresObj("email" to email, "qualifications" to JsonArray(listOf(figuresObj("id" to name, "name" to name)))))
        val claims = PlannedRows(listOf(StoredDocument("ollie@here.test", figuresObj("userId" to "ollie"))), fromCache = false, failedSources = 0)
        fun lists() = mapOf(
            "operatives" to MutableStateFlow(PlannedRows(listOf(entry("op1", "ollie@here.test", "CSCS"), entry("op2", "kim@here.test", "IPAF"), entry("op3", "old@x.test", "First aid")), fromCache = false, failedSources = 0)),
            "userEmails" to MutableStateFlow(PlannedRows(emptyList(), fromCache = true, failedSources = 0)),
        )
        fun Page.names() = (state as AccountLoad.Ready).value.qualifications
        val byBookings: Map<String, (JsonArray) -> JsonElement> = mapOf("bookingIdsForAccount" to { JsonArray(listOf(JsonPrimitive("op3"))) })
        val open = Page(this, paidHere, level = "manager", lists = lists(), more = byBookings)
        assertEquals("the page does not wait", listOf("First aid"), open.names())
        open.store.lists.getValue("userEmails").value = claims
        assertEquals(listOf("CSCS", "First aid"), open.names())
        // The rulebook cannot say whose the claims are: not "None".
        val mute = Page(this, paidHere, level = "manager", lists = lists(), without = "parseUserEmailClaim")
        mute.store.lists.getValue("userEmails").value = claims
        assertEquals(AccountLoad.RulesUnavailable, mute.state)
        // An operative's page asks for no claims and is as it was.
        val operative = Page(this, paidHere, lists = lists(), more = byBookings)
        operative.store.lists.getValue("userEmails").value = claims
        assertEquals(listOf("First aid"), operative.names())
    }

    private companion object {
        const val NOT_READ = "This person's pay here could not be read. Check your connection and try again."
    }
}
