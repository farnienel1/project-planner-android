package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/*
 * The partly saved user type notice's data layer (parity A55, known issue #107) with a stand-in engine. Who is out of
 * sync is whatever `accountTypeSyncState` is canned to answer, so these tests check what Kotlin sends, when it asks,
 * and how it reads the answer, never the rule. The real rule runs on the emulator (core/rulebook
 * AccountTypeSyncStateRulesTest, core/data PeopleDataTest).
 */

private fun s(v: String) = JsonPrimitive(v)
private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(pairs.toMap())

private const val MESSAGE = "This person's user type was only partly saved. Press Save to finish it on every record."

/**
 * Answers `accountTypeSyncState` with `inSync` false for the ids in [outOfSync] (null: no answer),
 * `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE` with [message] (null: no answer) and `rosterPeople` with [folded] as its people
 * (null: no answer). Records every call.
 */
private class SyncCanned(
    private val outOfSync: Set<String>?,
    private val message: String? = MESSAGE,
    private val folded: List<JsonObject>? = emptyList(),
) : RulebookEngine {
    val calls = mutableListOf<RuleCall>()
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
        this.calls += c
        when (c.function) {
            "accountTypeSyncState" -> outOfSync?.let { out ->
                val id = c.args[0].jsonObject["person"]!!.jsonObject["id"]!!.jsonPrimitive.content
                RuleAnswer.Value(obj("inSync" to JsonPrimitive(id !in out)))
            }
            "ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE" -> message?.let { RuleAnswer.Value(s(it)) }
            "rosterPeople" -> folded?.let { RuleAnswer.Value(obj("people" to JsonArray(it), "userIdAliases" to obj())) }
            else -> null
        } ?: RuleAnswer.NoAnswer("not canned: ${c.function}")
    }
    fun named(function: String) = calls.count { it.function == function }
}

private fun person(id: String, role: String) = obj("id" to s(id), "organizationId" to s("org-a"), "role" to s(role), "displayName" to s(id))
private val ada = person("ada", "admin")
private val mia = person("mia", "manager")
private val ollie = person("ollie", "operative")
private val pat = person("pat", "operative")

private fun ready(admin: Boolean = true) = PeopleState.Ready(
    lists = mapOf(
        "admins" to listOf(RosterRow(ada, "active", "", "—")),
        "managers" to listOf(RosterRow(mia, "active", "", "—")),
        "operatives" to listOf(RosterRow(ollie, "active", "", "—"), RosterRow(pat, "pending", "", "—")),
    ),
    viewerIsAdmin = admin,
    viewerManagesOperatives = admin,
    missingLineManager = emptyList(),
    missingLevel = emptyList(),
    missingLevelMessage = "",
    organizationHasNoUsers = false,
    fromCache = false,
    failedSources = 0,
)

private fun orgRows(members: Map<String, String>?, failedSources: Int = 0): Live = Live.Rows(
    if (failedSources > 0) emptyList()
    else listOf(JsonObject(buildMap<String, JsonElement> { put("name", s("Acme")); if (members != null) put("members", JsonObject(members.mapValues { s(it.value) })) })),
    fromCache = false,
    failedSources = failedSources,
)

private val members = mapOf("ada" to "admin", "mia" to "admin", "ollie" to "operative")
private val read = MembersRead.Read(AccountTypeSyncInput.Members(members))
private val roster = listOf(ada, mia, ollie, pat)

@OptIn(ExperimentalCoroutinesApi::class)
class AccountTypeSyncNoticeBuilderTest {
    @Test fun theActivePeopleGoInOneBatchAgainstTheMembersMap() = runTest {
        val engine = SyncCanned(setOf("mia"))
        assertEquals(AccountTypeSyncNotice.Shown(listOf(mia), MESSAGE), AccountTypeSyncNoticeBuilder(engine, "org-a").notice(ready(), read, roster))
        // Ada, Mia and Ollie are active; Pat is pending, so not asked. Each with the open organisation and its map.
        val asked = engine.calls.filter { it.function == "accountTypeSyncState" }.map { it.args[0].jsonObject }
        assertEquals(listOf("ada", "mia", "ollie"), asked.map { it["person"]!!.jsonObject["id"]!!.jsonPrimitive.content })
        assertEquals(List(3) { s("org-a") }, asked.map { it["organizationId"] })
        assertEquals(List(3) { JsonObject(members.mapValues { s(it.value) }) }, asked.map { it["members"] })
        // The roster goes to `rosterPeople` for the same-email ids; nobody here has any.
        assertEquals(JsonArray(listOf(JsonArray(roster))), engine.calls.single { it.function == "rosterPeople" }.args)
        assertEquals(List(3) { JsonArray(emptyList()) }, asked.map { it["person"]!!.jsonObject["sameEmailUserIds"] })
    }

    @Test fun eachPersonCarriesTheFoldsSameEmailIds() = runTest {
        // 1.132.0 row 5 (P165, known issue #107 (1)): the rule finds `members` under a same-email id; iOS passes
        // `AppUser.sameEmailUserIds` from its folded roster.
        val folded = listOf(ada, JsonObject(mia + ("sameEmailUserIds" to JsonArray(listOf(s("mia-old"))))), ollie)
        val engine = SyncCanned(emptySet(), folded = folded)
        AccountTypeSyncNoticeBuilder(engine, "org-a").notice(ready(), read, roster)
        val asked = engine.calls.filter { it.function == "accountTypeSyncState" }.map { it.args[0].jsonObject["person"]!!.jsonObject }
        assertEquals(
            listOf(JsonArray(emptyList()), JsonArray(listOf(s("mia-old"))), JsonArray(emptyList())),
            asked.map { it["sameEmailUserIds"] },
        )
    }

    @Test fun noAnswerFromTheFoldIsRulesUnavailable() = runTest {
        val engine = SyncCanned(setOf("mia"), folded = null)
        assertEquals(AccountTypeSyncNotice.RulesUnavailable, AccountTypeSyncNoticeBuilder(engine, "org-a").notice(ready(), read, roster))
        assertEquals(0, engine.named("accountTypeSyncState"))
    }

    @Test fun noMembersMapIsPassedAsAbsent() = runTest {
        // 1.132.0 row 5: the rule then flags nobody (iOS passes nil). Before, Android passed an empty map.
        val engine = SyncCanned(emptySet())
        AccountTypeSyncNoticeBuilder(engine, "org-a").notice(ready(), MembersRead.Read(AccountTypeSyncInput.Members(null)), roster)
        val asked = engine.calls.filter { it.function == "accountTypeSyncState" }.map { it.args[0].jsonObject }
        assertEquals(3, asked.size)
        assertEquals(List(3) { null }, asked.map { it["members"] })
    }

    @Test fun noAnswerFromTheRuleIsRulesUnavailable() = runTest {
        assertEquals(AccountTypeSyncNotice.RulesUnavailable, AccountTypeSyncNoticeBuilder(SyncCanned(null), "org-a").notice(ready(), read, roster))
    }

    @Test fun noAnswerForTheMessageIsRulesUnavailable() = runTest {
        val engine = SyncCanned(setOf("mia"), message = null)
        assertEquals(AccountTypeSyncNotice.RulesUnavailable, AccountTypeSyncNoticeBuilder(engine, "org-a").notice(ready(), read, roster))
    }

    @Test fun everyoneInSyncIsHiddenWithoutAskingForTheMessage() = runTest {
        val engine = SyncCanned(emptySet())
        assertEquals(AccountTypeSyncNotice.Hidden, AccountTypeSyncNoticeBuilder(engine, "org-a").notice(ready(), read, roster))
        assertEquals(0, engine.named("ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE"))
    }

    @Test fun aNonAdminViewerOrAnUnreadMapAsksNothing() = runTest {
        val engine = SyncCanned(setOf("mia"))
        val builder = AccountTypeSyncNoticeBuilder(engine, "org-a")
        assertEquals(AccountTypeSyncNotice.Hidden, builder.notice(ready(admin = false), read, roster))
        assertEquals(AccountTypeSyncNotice.Loading, builder.notice(ready(), MembersRead.Unread, roster))
        assertEquals(emptyList<RuleCall>(), engine.calls)
    }

    /** Known issue #392: somebody on the roster has not been asked for yet, so nobody is named. */
    @Test fun withoutTheWholeRosterNobodyIsNamed() = runTest {
        val engine = SyncCanned(setOf("mia"))
        assertEquals(AccountTypeSyncNotice.Loading, AccountTypeSyncNoticeBuilder(engine, "org-a").notice(ready(), read, null))
        assertEquals(emptyList<RuleCall>(), engine.calls)
    }

    @Test fun aFailedOrganisationReadIsNoMembersMapAndHidesTheNotice() = runTest {
        // Known issue #107 (7): iOS keeps its last snapshot instead.
        val reads = membersReads(flowOf(orgRows(members, failedSources = 1))).toList()
        assertEquals(listOf(MembersRead.Unread, MembersRead.Read(null)), reads)
        val engine = SyncCanned(setOf("mia"))
        assertEquals(AccountTypeSyncNotice.Hidden, AccountTypeSyncNoticeBuilder(engine, "org-a").notice(ready(), reads.last(), roster))
        assertEquals(emptyList<RuleCall>(), engine.calls)
    }

    @Test fun noOrganisationDocumentIsNoReadAndNoMembersFieldIsAnAbsentMap() = runTest {
        assertEquals(MembersRead.Read(null), membersReads(flowOf(Live.Rows(emptyList(), false, 0))).toList().last())
        assertEquals(MembersRead.Read(AccountTypeSyncInput.Members(null)), membersReads(flowOf(orgRows(null))).toList().last())
    }

    @Test fun theNoticeMovesFromLoadingToShownWhenTheMembersMapArrives() = runTest {
        val organization = MutableSharedFlow<Live>()
        val builder = AccountTypeSyncNoticeBuilder(SyncCanned(setOf("mia")), "org-a")
        val seen = mutableListOf<AccountTypeSyncNotice>()
        val job = launch { membersReads(organization).map { builder.notice(ready(), it, roster) }.collect { seen += it } }
        runCurrent()
        assertEquals(listOf<AccountTypeSyncNotice>(AccountTypeSyncNotice.Loading), seen)
        organization.emit(orgRows(members))
        runCurrent()
        assertEquals(listOf(AccountTypeSyncNotice.Loading, AccountTypeSyncNotice.Shown(listOf(mia), MESSAGE)), seen)
        job.cancel()
    }
}
