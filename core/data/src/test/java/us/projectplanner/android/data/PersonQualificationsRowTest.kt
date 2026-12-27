package us.projectplanner.android.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Whose row a person's qualifications are read from, or that the first save makes one ([qualificationsOf], P674), with
 * hand-canned rulebook answers. The real answers: `QualificationsRulesTest`; the writes: `QualificationsEditorTest`.
 */
class PersonQualificationsRowTest {
    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private val me = json("""{"id":"u1","email":"mia@example.test","firstName":"Mia"}""")
    private val cal = json("""{"id":"u-cal","email":"cal@example.test","firstName":"Cal","formerUserIds":["u-cal-old"]}""")
    private val session = Session("u1", "mia@example.test", "org1", "Acme", "Europe/London", "manager", me, json("""{"role":"manager"}"""))
    private val stored = listOf(StoredDocument("op1", json("""{"email":"other@example.test"}""")))
    private val rows = Live.Rows(listOf(json("""{"id":"op1","email":"other@example.test"}""")), fromCache = false, failedSources = 0, stored = stored)
    private val users = PlannedRows(listOf(StoredDocument("u-cal", json("""{"email":"cal@example.test"}"""))), fromCache = false, failedSources = 0)

    private var asked = JsonObject(emptyMap())

    private suspend fun answer(plan: String, duplicate: JsonElement? = JsonNull, live: Live.Rows = rows, accounts: PlannedRows = users, claims: CompanyClaims = CompanyClaims.Read(emptyMap())): MyQualifications? {
        val rules = mutableMapOf<String, (JsonArray) -> JsonElement>(
            "qualificationRowPlan" to { a -> asked = a[0].jsonObject; json(plan) },
            "QUALIFICATION_ROW_NOT_LINKED_MESSAGE" to { _ -> JsonPrimitive("No operative record matches this email.") },
            "OPERATIVE_ROWS_NOT_LOADED_MESSAGE" to { _ -> JsonPrimitive("The Operatives list is still loading.") },
            "OPERATIVE_ROW_DUPLICATE_MESSAGE" to { _ -> JsonPrimitive("Already on the Operatives list.") },
            "personQualifications" to { _ -> JsonArray(listOf(json("""{"id":"Q1","name":"CSCS","expiryIso":null}"""))) },
        )
        if (duplicate != null) rules["operativeRowDuplicateOf"] = { a ->
            assertEquals(json("""{"id":"u-cal","email":"cal@example.test"}"""), a[0].jsonObject["draft"])
            assertEquals(listOf("org1", "true"), listOf("organizationId", "matchUsersByEmail").map { (a[0].jsonObject[it] as JsonPrimitive).content })
            duplicate
        }
        return CannedEngine(rules).qualificationsOf(session, "u-cal", listOf(cal), live, accounts, claims)
    }

    private val create = """{"decision":"create","rowId":"u-cal","viewerMayCreate":true,"message":null}"""

    @Test fun theRowTheRulebookNamesIsRead() = runTest {
        val mine = answer("""{"decision":"existing","rowId":"op1","viewerMayCreate":true,"message":null}""") as MyQualifications.Listed
        assertEquals(listOf("op1", null), listOf(mine.operativeId, mine.newRowFor))
        assertEquals(1, mine.items.size)
        assertEquals(json("""{"id":"u-cal","email":"cal@example.test","formerUserIds":["u-cal-old"]}"""), asked["person"])
        // Every account of the company as it is stored: whose an entry under an old login or a shared email is (#658).
        assertEquals(JsonArray(listOf(json("""{"email":"cal@example.test","id":"u-cal"}"""))), asked["users"])
        assertEquals(listOf("manager", "true"), listOf("viewerLevel", "listLoaded").map { (asked[it] as JsonPrimitive).content })
    }

    @Test fun somebodyWithNoRowStartsEmptyAndTheFirstSaveMakesIt() = runTest {
        assertEquals(MyQualifications.Listed(emptyList(), "u-cal", newRowFor = JsonObject(cal + ("homeOrganizationId" to JsonNull))), answer(create))
    }

    /** 1.179.0 (P796): the new row's rule is told the company their account names, never the one that is open. */
    @Test fun theRowIsMadeWithTheCompanyTheirAccountNames() = runTest {
        suspend fun home(account: String) =
            (answer(create, accounts = users.copy(documents = listOf(StoredDocument("u-cal", json(account))))) as MyQualifications.Listed).newRowFor!!["homeOrganizationId"]
        assertEquals(JsonPrimitive("org2"), home("""{"email":"cal@example.test","organizationId":"org2"}"""))
        // The signed-in person's own row in a second company: the open one, their own beside it.
        assertEquals(JsonPrimitive("org2"), home("""{"email":"cal@example.test","organizationId":"org1","homeOrganizationId":"org2"}"""))
        assertEquals(JsonPrimitive("org1"), home("""{"email":"cal@example.test","organizationId":"org1"}"""))
    }

    @Test fun whoMayNotMakeOneIsToldTheProfileIsNotLinked() = runTest {
        assertEquals(MyQualifications.NotLinked("No operative record matches this email."), answer("""{"decision":"create","rowId":"u-cal","viewerMayCreate":false,"message":null}"""))
        assertEquals(MyQualifications.NotLinked("No email."), answer("""{"decision":"none","rowId":null,"viewerMayCreate":true,"message":"No email."}"""))
    }

    /** 1.188.0 (point 139): an operative with no entry reads the rule's own words, whom to ask, in place of the page. */
    @Test fun anOperativeWithNoEntryIsToldWhomToAsk() = runTest {
        val words = "Your account is not linked to an operative profile yet. Ask an admin to link it in Manage Users."
        assertEquals(MyQualifications.NotLinked(words), answer("""{"decision":"create","rowId":"u-cal","viewerMayCreate":false,"message":"$words"}""", duplicate = null))
    }

    /** 1.184.0: the entry on their email is a colleague's. It is not opened, and no second one is made beside it. */
    @Test fun aColleaguesRowIsNotOpened() = runTest {
        val words = "The entry on the Operatives list with this email belongs to somebody else. Give each person their own email, then try again."
        assertEquals(MyQualifications.NotLinked(words), answer("""{"decision":"none","rowId":null,"viewerMayCreate":true,"message":"$words"}""", duplicate = null))
    }

    @Test fun aSecondRowForTheSamePersonIsNotOffered() = runTest {
        assertEquals(MyQualifications.NotLinked("Already on the Operatives list."), answer(create, duplicate = json("""{"existingRowId":"op1","reason":"account","accountId":"u-cal"}""")))
    }

    /** Only this phone's saved copy, or a list that failed: the rulebook is told it has not loaded. */
    @Test fun aListThatIsNotTheServersIsSaidToBeLoading() = runTest {
        val wait = """{"decision":"wait","rowId":null,"viewerMayCreate":true,"message":"Still loading."}"""
        for (live in listOf(rows.copy(fromCache = true, serverAnswered = false), rows.copy(failedSources = 1))) {
            assertEquals(MyQualifications.NotLinked("Still loading.", loading = true), answer(wait, live = live))
            assertEquals("false", (asked["listLoaded"] as JsonPrimitive).content)
        }
    }

    /** The accounts say who a row is linked to, so without them nobody can say it is not theirs already. */
    @Test fun noRowIsOfferedBeforeTheAccountsAreRead() = runTest {
        for (accounts in listOf(users.copy(fromCache = true, serverAnswered = false), users.copy(failedSources = 1))) {
            assertEquals(MyQualifications.NotLinked("The Operatives list is still loading.", loading = true), answer(create, accounts = accounts))
        }
    }

    /** Known issue #1489: whose entry it is, the accounts say. With a signal they are waited for; without one it opens at once. */
    @Test fun anEntryThatIsThereWaitsForTheAccountsWhileThereIsASignal() = runTest {
        val existing = answer("""{"decision":"existing","rowId":"op1","viewerMayCreate":true,"message":null}""")!!
        val unread = users.copy(fromCache = true, serverAnswered = false)
        val wait = AccountsWait()
        assertEquals(true, wait.holds(existing, unread, mayWait = true))
        assertEquals("read", false, wait.holds(existing, users, mayWait = true))
        assertEquals("open, it stays open", false, wait.holds(existing, unread, mayWait = true))
        val offline = AccountsWait()
        assertEquals("no signal", false, offline.holds(existing, unread, mayWait = false))
        assertEquals("back: the form is not taken away", false, offline.holds(existing, unread, mayWait = true))
        val told = AccountsWait()
        assertEquals("what is only said has nothing to wait for", false, told.holds(MyQualifications.NotLinked("No email."), unread, mayWait = true))
        assertEquals(true, told.holds(existing, unread, mayWait = true))
    }

    /** Wi-Fi without internet says there is a signal and brings no accounts: the page opens from the phone's copy after a while. */
    @Test fun aSignalThatBringsNothingIsNotWaitedForEver() = runTest {
        val existing = answer("""{"decision":"existing","rowId":"op1","viewerMayCreate":true,"message":null}""")!!
        val unread = users.copy(fromCache = true, serverAnswered = false)
        val wait = AccountsWait()
        val held = mutableListOf<Boolean>()
        backgroundScope.launch { wait.mayWait(flowOf(true)).collect { held += wait.holds(existing, unread, it) } }
        advanceTimeBy(ComplianceData.OFFLINE_WAIT_MS)
        assertEquals(listOf(true), held)
        runCurrent()
        assertEquals(listOf(true, false), held)
        // Read again after a while in the background: the form is not taken away for it.
        val again = mutableListOf<Boolean>()
        backgroundScope.launch { wait.mayWait(flowOf(true)).collect { again += wait.holds(existing, unread, it) } }
        runCurrent()
        assertEquals(listOf(false), again)
        assertEquals("no signal is not waited for", false, AccountsWait().mayWait(flowOf(false)).first())
    }

    /** 1.199.0: a new entry waits for the company's email claims, not where they are never asked for. */
    @Test fun aNewEntryWaitsForTheClaims() = runTest {
        assertEquals(MyQualifications.NotLinked("The Operatives list is still loading.", loading = true), answer(create, claims = CompanyClaims.Loading))
        assertEquals("said as not read", JsonNull, asked["emailClaims"])
        assertEquals("u-cal", (answer(create, claims = CompanyClaims.Unread) as MyQualifications.Listed).operativeId)
        assertNull("the rules could not say whose they are", answer(create, claims = CompanyClaims.RulesUnavailable))
        // An entry that is there waits for nothing.
        val existing = """{"decision":"existing","rowId":"op1","viewerMayCreate":true,"message":null}"""
        for (claims in listOf(CompanyClaims.Loading, CompanyClaims.Unread, CompanyClaims.RulesUnavailable)) assertEquals("op1", (answer(existing, claims = claims) as MyQualifications.Listed).operativeId)
        answer(existing, claims = CompanyClaims.Read(mapOf("cal@here.test" to "u-cal")))
        assertEquals(json("""{"cal@here.test":"u-cal"}"""), asked["emailClaims"])
    }

    @Test fun withoutAnAnswerNothingIsGuessed() = runTest {
        assertNull(answer(create, duplicate = null))
        assertNull(answer("""{"decision":"later","rowId":"u-cal","viewerMayCreate":true,"message":null}"""))
        assertNull(answer("""{"decision":"create","rowId":null,"viewerMayCreate":true,"message":null}"""))
    }
}
