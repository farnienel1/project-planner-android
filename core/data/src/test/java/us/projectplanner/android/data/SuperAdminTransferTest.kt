package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SuperAdminQuestion
import us.projectplanner.android.rulebook.text

/**
 * Change Super Admin's write (parity A56) with canned answers: what is read, asked and sent, and that nothing is written
 * when a rule refuses, does not answer, or a read fails. The real rules are tested on the emulator (`UserEditRulesTest`).
 */
class SuperAdminTransferTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val ada = json("""{"id":"a1","email":"a@x.test","organizationId":"org1","displayName":"Ada Admin"}""")
    private val bea = json("""{"id":"b1","email":"b@x.test","organizationId":"org1","displayName":"Bea Boss"}""")
    private val visitor = json("""{"id":"v1","email":"v@x.test","organizationId":"org2","displayName":"Vic Visitor"}""")
    private val left = json("""{"id":"l1","email":"l@x.test","organizationId":"org1","displayName":"Lee Left"}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", ada, ada)

    private class Reads(val organization: ServerRead<JsonObject?>, val users: ServerRead<List<StoredDocument>>) : UserDeleteReads {
        val asked = mutableListOf<String>()
        override suspend fun document(path: String): ServerRead<JsonObject?> { asked += path; return organization }
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            asked += "$collectionPath $equals"
            return users
        }
    }

    private fun stored(person: JsonObject) = StoredDocument((person["id"] as JsonPrimitive).content, JsonObject(person - "id"))
    private val organization = ServerRead.Found(json("""{"creatorUserId":"a1"}"""))
    private val everyone = ServerRead.Found(listOf(stored(ada), stored(bea)))

    private val writes = Json.parseToJsonElement(
        """[{"path":"organizations/org1","kind":"organization","fields":{"creatorUserId":"b1","members.b1":"admin"}},
            {"path":"users/b1","kind":"userProfile","fields":{"isSuperAdmin":true,"permissions.adminAccess":true}},
            {"path":"users/b1/orgMemberships/org1","kind":"membership","fields":{"role":"admin","isSuperAdmin":true,"permissions.adminAccess":true}}]""",
    )

    /** A stand-in question about [name]. */
    private fun asking(name: JsonElement) = JsonObject(mapOf("title" to JsonPrimitive("TITLE"), "message" to name, "cancel" to JsonPrimitive("NO"), "confirm" to JsonPrimitive("YES")))

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "rosterPeople" to { a -> JsonObject(mapOf("people" to a[0], "aliasToCanonicalId" to JsonObject(emptyMap()))) },
        "canChangeSuperAdmin" to { a -> JsonPrimitive(a[2].jsonObject["creatorUserId"] == a[0].jsonObject["id"]) },
        "superAdminChangeQuestion" to { a -> asking(a[0].jsonObject.getValue("displayName")) },
        // As the rulebook (1.179.0): nobody whose own company is another one than the one given.
        "superAdminSuccessors" to { a ->
            JsonArray(a[0].jsonArray.filter { it.jsonObject["id"] != a[1] && it.jsonObject["organizationId"] == a[2].jsonObject["organizationId"] })
        },
        "SUPER_ADMIN_SUCCESSOR_EMPTY" to { _ -> JsonPrimitive("NOBODY") },
        "SUPER_ADMIN_CHANGE_SUBTITLE" to { _ -> JsonPrimitive("SUBTITLE") },
        "superAdminTransferWrites" to { _ -> writes },
        "ownCompanyIsAnother" to cannedWriteRules.getValue("ownCompanyIsAnother"),
        "memberLineManagerPath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/memberLineManagers/${a[1].jsonPrimitive.content}") },
        "parseMemberLineManagerDocuments" to { a -> JsonObject(a[0].jsonArray.associate { it.jsonObject.text("id")!!.lowercase() to it.jsonObject.getValue("data") }) },
        // As the rulebook for somebody whose own company is another one: the record here, or nobody.
        "withOrganizationLineManager" to { a -> JsonObject(a[0].jsonObject + ("assignedManagerUserIds" to ((a[1].jsonObject["record"] as? JsonObject)?.get("assignedManagerUserIds") ?: JsonArray(emptyList())))) },
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "writeMetadataFields" to { _ -> json("""{"updatedBy":"a1","updatedFrom":"android"}""") },
        "editOfMissingDocumentIsRefused" to { _ -> JsonPrimitive(false) },
    )

    private inner class Setup(
        rules: Map<String, (JsonArray) -> JsonElement> = this@SuperAdminTransferTest.rules,
        val reads: Reads = Reads(organization, everyone),
        online: Boolean = true,
    ) {
        val inputs = mutableListOf<JsonObject>()
        /** The company `canChangeSuperAdmin` was asked of. */
        val asked = mutableListOf<JsonElement?>()
        val engine = CannedEngine(rules.mapValues { (name, answer) ->
            when (name) {
                "superAdminTransferWrites" -> { a: JsonArray -> inputs += a[0].jsonObject; answer(a) }
                "canChangeSuperAdmin" -> { a: JsonArray -> asked += a[2].jsonObject["organizationId"]; answer(a) }
                else -> answer
            }
        })
        val sink = FakeSink().apply {
            (reads.organization as? ServerRead.Found)?.value?.let { docs["organizations/org1"] = it }
            (reads.users as? ServerRead.Found)?.value?.forEach { docs["users/${it.id}"] = it.data }
        }
        val transfer = SuperAdminTransfer(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reads, MutableStateFlow(online))
        suspend fun to(id: String) = transfer.transfer(session, listOf(ada, bea, left, visitor), id)
        /** Nothing changed, and nothing waits on the phone that could land later. */
        val nothingWritten get() = sink.batches.isEmpty() && sink.written.isEmpty() && sink.committedUpdates.isEmpty() && sink.committedMerges.isEmpty() && sink.committed.all { it.isEmpty() }
    }

    @Test fun superAdminIsPassedOnInOneTransaction() = runTest {
        val s = Setup()
        assertEquals(SuperAdminTransferResult.Changed, s.to("b1"))
        assertEquals(listOf("users [(organizationId, org1)]"), s.reads.asked)
        val asked = s.inputs.single()
        assertEquals(JsonPrimitive("a1"), asked["fromUserId"])
        assertEquals(JsonPrimitive("b1"), asked["toUserId"])
        assertEquals(JsonPrimitive("a1"), asked["previousCreatorUserId"])
        // The visitor is the page's own copy; somebody deleted since the page was read is not asked about.
        assertEquals(listOf("a1", "b1", "v1"), asked["roster"]!!.jsonArray.map { (it.jsonObject["id"] as JsonPrimitive).content })
        // Each with the company their own account names (1.191.0): the rule never writes the account of the visitor.
        assertEquals(listOf("org1", "org1", "org2").map(::JsonPrimitive), asked["roster"]!!.jsonArray.map { it.jsonObject["homeOrganizationId"] })
        assertEquals("asked for the open company", listOf(JsonPrimitive("org1")), s.asked.distinct())
        val (company, person) = s.sink.committedUpdates
        assertEquals("organizations/org1" to mapOf("creatorUserId" to "b1", "members.b1" to "admin", "updatedAt" to "SERVER_TIME"), company)
        assertEquals("users/b1", person.first)
        assertEquals(listOf(true, "android"), listOf(person.second["permissions.adminAccess"], person.second["updatedFrom"]))
        // A merge: the membership's other keys stay.
        assertEquals(
            listOf("users/b1/orgMemberships/org1" to mapOf("role" to "admin", "isSuperAdmin" to true, "organizationId" to "org1", "permissions" to mapOf("adminAccess" to true), "updatedAt" to "SERVER_TIME")),
            s.sink.committedMerges,
        )
        assertTrue("nothing in a batch, which would wait on the phone", s.sink.batches.isEmpty() && s.sink.written.isEmpty())
    }

    /**
     * 1.191.0: a creator whose own company is another one is not among the people the server lists for this one. They pass it on
     * all the same, and the rule is told whose their account is, so that it is not written.
     */
    @Test fun aCreatorOfAnotherCompanyPassesItOn() = runTest {
        val elsewhere = JsonObject(ada + ("organizationId" to JsonPrimitive("org2")))
        val s = Setup(reads = Reads(organization, ServerRead.Found(listOf(stored(bea)))))
        s.sink.docs["users/a1"] = JsonObject(elsewhere - "id")
        // The page's own copy of them names the open company, their own beside it (`organizationSessionUser`).
        val copy = JsonObject(ada + ("homeOrganizationId" to JsonPrimitive("org2")))
        assertEquals(SuperAdminTransferResult.Changed, s.transfer.transfer(session, listOf(copy, bea), "b1"))
        val roster = s.inputs.last().getValue("roster").jsonArray.map { it.jsonObject }
        assertEquals(mapOf("b1" to "org1", "a1" to "org2"), roster.associate { it.text("id") to it.text("homeOrganizationId") })
    }

    /**
     * 1.191.0: whoever passes it on approves their own leave and timesheets from then on only without a line manager here, so the
     * rule is given the one of this company and never the one on their account. Not read: nothing changes.
     */
    @Test fun aCreatorOfAnotherCompanyKeepsTheirLineManagerHere() = runTest {
        val record = "organizations/org1/memberLineManagers/a1"
        fun setup(here: JsonObject?) = Setup(reads = Reads(organization, ServerRead.Found(listOf(stored(bea))))).apply {
            sink.docs["users/a1"] = json("""{"email":"a@x.test","organizationId":"org2","displayName":"Ada Admin","assignedManagerUserIds":["z9"]}""")
            here?.let { sink.docs[record] = it }
        }
        suspend fun Setup.pass() = transfer.transfer(session, listOf(JsonObject(ada + ("homeOrganizationId" to JsonPrimitive("org2"))), bea), "b1")
        for ((here, expected) in listOf(json("""{"assignedManagerUserIds":["b1"]}""") to """["b1"]""", null to "[]")) {
            val s = setup(here)
            assertEquals(SuperAdminTransferResult.Changed, s.pass())
            assertEquals(Json.parseToJsonElement(expected), s.inputs.last().getValue("roster").jsonArray.map { it.jsonObject }.first { it.text("id") == "a1" }["assignedManagerUserIds"])
        }
        val refused = setup(null).apply { sink.refusesMissingRead = { it == record } }
        assertTrue(refused.pass() is SuperAdminTransferResult.Failed)
        assertTrue(refused.nothingWritten)
        // Somebody of this company has theirs on their account: no record is looked for.
        val home = Setup().apply { sink.refusesMissingRead = { it == record } }
        assertEquals(SuperAdminTransferResult.Changed, home.to("b1"))
    }

    /** A batch the server did not answer would stay on the phone and land after somebody else was chosen elsewhere. */
    @Test fun noAnswerFromTheServerLeavesNothingBehindThatCouldLandLater() = runTest {
        val s = Setup()
        s.sink.answerAtOnce = null
        s.sink.transactionErrors.addLast(Refusal("unavailable"))
        assertTrue(s.to("b1") is SuperAdminTransferResult.Failed)
        assertTrue(s.nothingWritten)
        assertEquals("a1", s.sink.docs["organizations/org1"]!!.text("creatorUserId"))
    }

    /** The list was read, then the website made Cal the Super Admin: what is read in the transaction says so. */
    @Test fun somebodyElseWasMadeSuperAdminMeanwhile() = runTest {
        val s = Setup()
        s.sink.beforeTransaction = { s.sink.docs["organizations/org1"] = json("""{"creatorUserId":"c1"}""") }
        assertEquals(SuperAdminTransferResult.NoLongerSuperAdmin, s.to("b1"))
        assertTrue(s.nothingWritten)
    }

    /** Bea left after the list was read; and the rule is asked about the person as they are stored now. */
    @Test fun thePersonChosenIsReadAgainInTheTransaction() = runTest {
        val gone = Setup()
        gone.sink.beforeTransaction = { gone.sink.docs.remove("users/b1") }
        assertEquals(SuperAdminTransferResult.NoLongerASuccessor, gone.to("b1"))
        assertTrue(gone.nothingWritten)
        val renamed = Setup()
        renamed.sink.beforeTransaction = { renamed.sink.docs["users/b1"] = JsonObject(bea - "id" + ("displayName" to JsonPrimitive("Bea Boss-Smith"))) }
        assertEquals(SuperAdminTransferResult.Changed, renamed.to("b1"))
        assertEquals("Bea Boss-Smith", renamed.inputs.last()["roster"]!!.jsonArray.map { it.jsonObject }.first { it.text("id") == "b1" }.text("displayName"))
    }

    /** Everybody the rule writes is read in the transaction too: here Lee, still marked Super Admin. */
    @Test fun everybodyWrittenIsReadAgain() = runTest {
        val more = JsonArray(writes.jsonArray + json("""{"path":"users/l1","kind":"userProfile","fields":{"isSuperAdmin":false}}"""))
        val s = Setup(rules + ("superAdminTransferWrites" to { _ -> more }), Reads(organization, ServerRead.Found(listOf(stored(ada), stored(bea), stored(left)))))
        s.sink.beforeTransaction = { s.sink.docs["users/l1"] = JsonObject(left - "id" + ("displayName" to JsonPrimitive("Lee Now"))) }
        assertEquals(SuperAdminTransferResult.Changed, s.to("b1"))
        assertEquals("Lee Now", s.inputs.last()["roster"]!!.jsonArray.map { it.jsonObject }.first { it.text("id") == "l1" }.text("displayName"))
    }

    /** It landed and only the answer was lost: Firestore runs it again, or gives up. Either way it is done, once. */
    @Test fun aLostAnswerIsNotSaidToHaveFailed() = runTest {
        val again = Setup()
        again.sink.lostReplies.addLast(null)
        assertEquals(SuperAdminTransferResult.Changed, again.to("b1"))
        assertEquals("written once", 2, again.sink.committedUpdates.size)
        val gaveUp = Setup(reads = Reads(ServerRead.Found(json("""{"creatorUserId":"b1"}""")), everyone))
        gaveUp.sink.docs["organizations/org1"] = json("""{"creatorUserId":"a1"}""")
        gaveUp.sink.lostReplies.addLast(Refusal("unavailable"))
        assertEquals(SuperAdminTransferResult.Changed, gaveUp.to("b1"))
    }

    /** The answer was lost and the server cannot be asked either: it may have landed, so it is not said to have failed. */
    @Test fun aLostAnswerThatCannotBeCheckedIsSaidToBeUnconfirmed() = runTest {
        fun unreachable(change: FakeSink.() -> Unit) = Setup(reads = Reads(ServerRead.Failed("unavailable", "offline"), everyone)).apply {
            sink.docs["organizations/org1"] = json("""{"creatorUserId":"a1"}""")
            sink.change()
        }
        assertEquals(SuperAdminTransferResult.Unconfirmed, unreachable { lostReplies.addLast(Refusal("unavailable")) }.to("b1"))
        val refused = unreachable { transactionErrors.addLast(Refusal("permission-denied")) }
        assertTrue("a refusal is an answer", refused.to("b1") is SuperAdminTransferResult.Failed)
        assertTrue(refused.nothingWritten)
    }

    /** The security rules refuse the read of a record that is gone. Somebody else's refused record is a real refusal. */
    @Test fun aPersonDeletedMeanwhileIsNoLongerASuccessor() = runTest {
        fun gone(path: String) = Setup().apply {
            sink.refusesMissingRead = { it == path }
            sink.beforeTransaction = { sink.docs.remove(path) }
        }
        val chosen = gone("users/b1")
        assertEquals(SuperAdminTransferResult.NoLongerASuccessor, chosen.to("b1"))
        val others = listOf(gone("organizations/org1"), gone("users/a1"))
        others.forEach { assertTrue(it.to("b1") is SuperAdminTransferResult.Failed) }
        assertTrue((others + chosen).all { it.nothingWritten })
    }

    @Test fun nothingIsWrittenWhenItMayNotBePassedOn() = runTest {
        val somebodyElses = Setup(reads = Reads(ServerRead.Found(json("""{"creatorUserId":"b1"}""")), everyone))
        assertEquals(SuperAdminTransferResult.NoLongerSuperAdmin, somebodyElses.to("b1"))
        val gone = Setup(reads = Reads(organization, ServerRead.Found(listOf(stored(ada)))))
        assertEquals(SuperAdminTransferResult.NoLongerASuccessor, gone.to("b1"))
        val offline = Setup(online = false)
        assertEquals(SuperAdminTransferResult.Offline, offline.to("b1"))
        val unread = listOf(
            Setup(reads = Reads(ServerRead.Found(null), everyone)),
            Setup(reads = Reads(organization, ServerRead.Failed("unavailable", "offline"))),
        )
        unread.forEach { assertTrue(it.to("b1") is SuperAdminTransferResult.Failed) }
        assertTrue((unread + somebodyElses + gone + offline).all { it.nothingWritten })
        assertEquals("offline asks nothing", emptyList<String>(), offline.reads.asked)
    }

    @Test fun withoutTheRulesNothingIsWritten() = runTest {
        for (missing in listOf("canChangeSuperAdmin", "superAdminSuccessors", "SUPER_ADMIN_SUCCESSOR_EMPTY", "rosterPeople", "superAdminTransferWrites")) {
            val s = Setup(rules - missing)
            assertEquals(missing, SuperAdminTransferResult.RulesUnavailable, s.to("b1"))
            assertTrue(missing, s.nothingWritten)
        }
    }

    /** 1.196.0: the rule answers null when it refuses, a ghost for one: that is said, and it is not "no answer". */
    @Test fun whatTheRuleRefusesIsNotWrittenAndSaysSo() = runTest {
        val refused = Setup(rules + ("superAdminTransferWrites" to { _ -> JsonNull }))
        assertEquals(SuperAdminTransferResult.Refused, refused.to("b1"))
        assertTrue(refused.nothingWritten)
        assertEquals("nobody's record changed", "a1", refused.sink.docs["organizations/org1"]!!.text("creatorUserId"))
    }

    /** 1.196.0: both rules are told who is a ghost, on the rows the list is made from and on the stored rows the writes are. */
    @Test fun theRulesAreToldWhoIsAGhost() = runTest {
        val gus = json("""{"id":"g1","email":"g@x.test","organizationId":"org1","displayName":"Gus Ghost","ghost":true}""")
        val listedOf = mutableListOf<JsonArray>()
        val notGhosts = rules + ("superAdminSuccessors" to { a: JsonArray ->
            listedOf += a[0].jsonArray
            JsonArray(a[0].jsonArray.filter { it.jsonObject["id"] != a[1] && it.jsonObject["ghost"] != JsonPrimitive(true) })
        })
        val s = Setup(notGhosts, Reads(organization, ServerRead.Found(listOf(stored(ada), stored(bea), stored(gus)))))
        assertEquals("a ghost is not one of them", SuperAdminTransferResult.NoLongerASuccessor, s.to("g1"))
        assertTrue(s.nothingWritten)
        assertEquals(SuperAdminTransferResult.Changed, s.to("b1"))
        for (rows in listedOf + listOf(s.inputs.last()["roster"]!!.jsonArray)) {
            assertEquals(JsonPrimitive(true), rows.map { it.jsonObject }.first { it.text("id") == "g1" }["ghost"])
        }
    }

    @Test fun theServersRefusalIsSaid() = runTest {
        val s = Setup()
        s.sink.transactionErrors.addLast(Refusal("permission-denied"))
        val result = s.to("b1")
        assertTrue(result.toString(), result is SuperAdminTransferResult.Failed)
        assertTrue(s.nothingWritten)
    }

    @Test fun offeredOnlyWhereTheRuleSays() = runTest {
        val engine = CannedEngine(rules)
        assertEquals(
            SuperAdminChange(listOf(SuperAdminSuccessor("b1", "Bea Boss", "b@x.test", SuperAdminQuestion("TITLE", "Bea Boss", "NO", "YES"))), "NOBODY", "SUBTITLE"),
            superAdminOffer(engine, ada, ada, "a1", listOf(ada, bea), "org1")!!.change,
        )
        assertEquals(null, superAdminOffer(engine, ada, ada, "b1", listOf(ada, bea), "org1")!!.change)
        assertEquals("no answer", null, superAdminOffer(CannedEngine(rules - "canChangeSuperAdmin"), ada, ada, "a1", listOf(ada, bea), "org1"))
        assertEquals("nobody is offered without the question", null, superAdminOffer(CannedEngine(rules - "superAdminChangeQuestion"), ada, ada, "a1", listOf(ada, bea), "org1"))
        // Members who can be made an administrator are asked for only by Delete my account.
        val cal = json("""{"id":"c1","email":"c@x.test","organizationId":"org1","displayName":"Cal Crew"}""")
        val members = rules + ("superAdminSuccessors" to { _: JsonArray -> JsonArray(listOf(bea)) }) +
            ("superAdminPromotable" to { a: JsonArray -> JsonArray(a[0].jsonArray.filter { it.jsonObject["id"] == cal["id"] && a[1] == ada["id"] && a[2].jsonObject["organizationId"] == cal["organizationId"] }) }) +
            ("superAdminChangeQuestion" to { a: JsonArray -> asking(JsonPrimitive("${a[0].jsonObject.text("displayName")} ${a.getOrNull(1)}")) })
        val both = superAdminOffer(CannedEngine(members), ada, ada, "a1", listOf(ada, bea, cal), "org1", withMembers = true)!!.change!!
        assertEquals(listOf(SuperAdminSuccessor("b1", "Bea Boss", "b@x.test", SuperAdminQuestion("TITLE", "Bea Boss null", "NO", "YES"))), both.successors)
        assertEquals(
            listOf(SuperAdminSuccessor("c1", "Cal Crew", "c@x.test", SuperAdminQuestion("TITLE", """Cal Crew {"makeAdmin":true}""", "NO", "YES"), makeAdmin = true)), both.promotable,
        )
        assertEquals("not asked elsewhere", emptyList<SuperAdminSuccessor>(), superAdminOffer(CannedEngine(members), ada, ada, "a1", listOf(ada, bea, cal), "org1")!!.change!!.promotable)
        assertEquals("no answer", null, superAdminOffer(CannedEngine(members - "superAdminPromotable"), ada, ada, "a1", listOf(ada, bea, cal), "org1", withMembers = true))
        // An administrator here whose account is another company's is not among them (1.179.0, P796).
        val visitor = JsonObject(bea + ("organizationId" to JsonPrimitive("org2")))
        assertEquals(SuperAdminChange(emptyList(), "NOBODY", "SUBTITLE"), superAdminOffer(engine, ada, ada, "a1", listOf(ada, visitor), "org1")!!.change)
    }
}
