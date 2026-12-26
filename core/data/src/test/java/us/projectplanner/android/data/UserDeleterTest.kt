package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.StoredDocument
import java.time.Instant

/**
 * Delete user (parity A55, A56) against rulebook answers produced by running the packed `canonical-business.js` 1.133.0 (unchanged for delete since 1.59.0)
 * with node (`user-delete-canned.json`: `staffAccountRoleOf` (1.172.0, the contract's samples), `userDeleteRefusal`, `USER_DELETE_REFUSAL_MESSAGES`,
 * `lineManagerChangeBlock`, `invitationListConstraints`, `formerPersonRecordNeeded`, `formerPersonRecordFields`,
 * `userDeleteWrites`, `FORMER_PERSON_RECORD_SKIPPED_MESSAGE`; the person's rows, 1.178.0, in the contract's shape). Nothing here decides what is deleted: the tests check that
 * the deleter reads what iOS reads, hands the plan its input, and sends the plan's steps in order (bookings with their
 * tombstones in a transaction), drops an `optional` write the security rules refuse, and writes nothing when a rule
 * refuses or a read fails. The real engine is tested on the emulator (`UserDeleteRulesTest`).
 */
class UserDeleterTest {
    private val canned: JsonObject = Json.parseToJsonElement(javaClass.getResource("/user-delete-canned.json")!!.readText()).jsonObject

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val admin = json("""{"id":"a1","email":"a@x.test","firstName":"Ada","surname":"Admin","organizationId":"org1","role":"admin","permissions":{"adminAccess":true,"manager":true}}""")
    private val operative = json("""{"id":"o1","email":"o1@x.test","firstName":"Olly","surname":"Operative","organizationId":"org1","role":"operative","permissions":{"operativeMode":true}}""")

    private val session = Session(
        uid = "a1", email = "a@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London",
        permissionLevel = "admin", user = admin, userDocument = admin,
    )

    /** The server as the delete reads it: documents by path and query answers by collection (and field). */
    private class Reads(
        val documents: Map<String, JsonObject?> = emptyMap(),
        val rows: Map<String, List<StoredDocument>> = emptyMap(),
        val failing: Set<String> = emptySet(),
        /** Documents the security rules will not show. */
        val denied: Set<String> = emptySet(),
    ) : UserDeleteReads {
        val asked = mutableListOf<String>()
        /** The documents read, in order. */
        val opened: List<String> get() = asked.filter { ' ' !in it }
        override suspend fun document(path: String): ServerRead<JsonObject?> {
            asked += path
            if (path in failing) return ServerRead.Failed("unavailable", "offline")
            if (path in denied) return ServerRead.Failed("permission-denied", "not allowed")
            return ServerRead.Found(documents[path])
        }
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            val key = collectionPath + (inField?.let { ":$it" } ?: "")
            asked += "$key ${equals.joinToString { "${it.first}=${it.second}" }}${inValues}"
            if (key in failing) return ServerRead.Failed("unavailable", "offline")
            return ServerRead.Found(rows[key].orEmpty())
        }
    }

    private class Setup(val engine: CannedEngine, val sink: FakeSink, val reads: Reads, val deleter: UserDeleter, val jobs: MutableList<JsonObject>)

    /** The rows the rule was asked about, with the person it was given. */
    private val judged = mutableListOf<Pair<String, JsonElement>>()

    private fun setup(
        refusal: JsonElement = JsonNull,
        blocked: Boolean = false,
        reads: Reads = defaultReads(),
        recordNeeded: Boolean = true,
        /** The rows `personRosterRowBelongs` says are not theirs. */
        notTheirs: Set<String> = emptySet(),
        deletedNotices: OperativeDeletedNotices = OperativeDeletedNotices.None,
    ): Setup {
        val c = canned
        val engine = CannedEngine(mapOf<String, (JsonArray) -> JsonElement>(
            "staffAccountRoleOf" to { args -> if (args[0].jsonObject["id"]?.jsonPrimitive?.content == "a1") c["staffAccountRoleAdmin"]!! else c["staffAccountRoleOperative"]!! },
            "userDeleteRefusal" to { _ -> refusal },
            // 1.179.0: the sentence of the code, with the name in the one that has it.
            "userDeleteRefusalText" to { args ->
                val (code, name) = args.map { it.jsonPrimitive.content }
                if (code == "other_company") JsonPrimitive("$name's account belongs to another company, so it can only be deleted there.")
                else c["USER_DELETE_REFUSAL_MESSAGES"]!!.jsonObject.getValue(code)
            },
            "lineManagerChangeBlock" to { _ ->
                if (blocked) json("""{"blocked":true,"reports":[{"name":"Olly Operative"}],"message":"This person is a line manager."}""") else c["lineManagerChangeBlock"]!!
            },
            // As the rule plans them for o1: by email, by each account link, then the document under their own id.
            "personRosterRowsReadPlan" to { args ->
                val emails = args[0].jsonObject["emails"]!!.jsonArray.map { it.jsonPrimitive.content }.filter { it.isNotEmpty() }.distinct()
                val links = listOf("linkedUserId", "userId", "uid").joinToString { """{"field":"$it","op":"in","values":["o1","O1"]}""" }
                val byEmail = if (emails.isEmpty()) "" else """{"field":"email","op":"in","values":["${emails.joinToString("\",\"")}"]},"""
                json("""{"queries":[$byEmail$links],"documentIds":["o1"]}""")
            },
            "personRosterRowBelongs" to { args ->
                val id = args[0].jsonObject["id"]!!.jsonPrimitive.content
                judged += id to args[1]
                JsonPrimitive(id !in notTheirs)
            },
            "personRosterRowLink" to { args -> args[0].jsonObject["data"]!!.jsonObject["linkedUserId"] ?: JsonPrimitive("") },
            // 1.182.0 (P812): where the company's claim on their email is, and whose it says it is.
            "userEmailClaimPath" to { args -> args[1].jsonPrimitive.content.let { if (it.isEmpty()) JsonNull else JsonPrimitive("organizations/org1/userEmails/$it") } },
            "parseUserEmailClaim" to { args -> (args[0] as? JsonObject)?.get("userId") ?: JsonNull },
            "USER_DELETE_EMAIL_UNREAD_MESSAGE" to { _ -> JsonPrimitive("Nothing was deleted: the email was not checked.") },
            "invitationListConstraints" to { _ -> c["invitationListConstraints"]!! },
            "invitationReadErrorIsSkippable" to { args -> JsonPrimitive(args[0] == JsonPrimitive("permission-denied")) },
            "formerPersonRecordNeeded" to { _ -> JsonPrimitive(recordNeeded) },
            "PAY_RATE_HISTORY_COLLECTION" to { _ -> JsonPrimitive("operativeDayRateHistory") },
            "formerPersonRecordFields" to { args ->
                if (args[0].jsonObject["person"]!!.jsonObject["id"]!!.jsonPrimitive.content == "o1") c["formerPersonUser"]!! else c["formerPersonRow"]!!
            },
            "userDeleteWrites" to { _ -> c["userDeleteWrites"]!! },
            "FORMER_PERSON_RECORD_SKIPPED_MESSAGE" to { _ -> c["FORMER_PERSON_RECORD_SKIPPED_MESSAGE"]!! },
            "personSignatureName" to { _ -> JsonPrimitive("Olly Operative") },
            "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
            "writeMetadataFields" to { _ -> json("""{"updatedBy":"a1","updatedFrom":"android"}""") },
            "editOfMissingDocumentIsRefused" to { _ -> JsonPrimitive(false) },
        ))
        val sink = FakeSink()
        val jobs = mutableListOf<JsonObject>()
        val deleter = UserDeleter(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reads,
            jobsRecorder(jobs),
            MutableStateFlow(true), deletedNotices = deletedNotices, now = { Instant.parse("2026-12-21T10:00:00Z") },
        )
        return Setup(engine, sink, reads, deleter, jobs)
    }

    private fun jobsRecorder(into: MutableList<JsonObject>) = object : ManagedJobsRemoval {
        override suspend fun remove(session: Session, loaded: EditUserState.Ready, change: JsonObject): UserEditSave {
            into += change
            return UserEditSave.NothingToSave
        }
    }

    private fun doc(id: String, data: String) = StoredDocument(id, json(data))

    private fun defaultReads() = Reads(
        documents = mapOf("users/o1" to JsonObject(operative - "id")),
        rows = mapOf(
            "organizations/org1/operatives:email" to listOf(doc("r1", """{"email":"o1@x.test","firstName":"Olly","surname":"Operative"}""")),
            "organizations/org1/bookings:operativeId" to listOf(doc("b1", """{"operativeId":"o1","date":{"seconds":1766570400,"nanoseconds":0}}""")),
            "invitations" to listOf(doc("inv1", """{"email":"o1@x.test","organizationId":"org1"}""")),
        ),
    )

    /** [reads]' answers with these too. */
    private fun Reads.with(documents: Map<String, JsonObject?> = emptyMap(), rows: Map<String, List<StoredDocument>> = emptyMap(), failing: Set<String> = emptySet()) =
        Reads(this.documents + documents, this.rows + rows, this.failing + failing)

    /** [setup] with the plan's input kept, for the rows it was given. */
    private suspend fun planned(s: Setup, page: EditUserState.Ready = loaded()): JsonObject {
        val inputs = mutableListOf<JsonObject>()
        val engine = CannedEngine(s.engine.answers + ("userDeleteWrites" to { args: JsonArray -> inputs += args[0].jsonObject; canned["userDeleteWrites"]!! }))
        val deleter = UserDeleter(engine, FirestoreWriter(engine, FakeSink(), PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(mutableListOf()), MutableStateFlow(true))
        assertTrue(deleter.delete(session, page) is UserDeleteResult.Deleted)
        return inputs.single()
    }

    private fun JsonObject.rowIds(list: String) = getValue(list).jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }

    private fun loaded(): EditUserState.Ready {
        val summary = PersonState.Ready(operative, "Operative", "", "active", "—", "", ProfilePay.Hidden, emptyList(), false, 0, false)
        return EditUserState.Ready(
            summary = summary, stored = operative, person = operative, roster = listOf(admin, operative), storedRoster = listOf(admin, operative),
            members = json("""{"a1":"admin","o1":"operative"}"""), level = "operative", isSelf = false, viewerIsAdmin = true,
            ghost = false, superAdmin = false, canEdit = true,
            sections = EditUserSections(true, true, true, true, true, true, true),
            canChangeLineManager = true, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
            selectedLineManagerIds = emptyList(), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("t", "d", "n", on = true),
            sensitive = SensitiveFields.HeldByAdmin("Held"), active = true, lineManagerLockedMessage = "", adminLockedMessage = "",
            nameRefusedMessage = "", onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "Pending sync", offline = false,
            creatorUserId = "a1", canDelete = true,
        )
    }

    private fun FakeSink.paths(): List<List<String>> = batches.map { batch -> batch.map { it.path } }

    @Test
    fun sendsThePlanStepByStepAccountFirstBookingsInATransaction() = runTest {
        val s = setup()
        val result = s.deleter.delete(session, loaded())
        assertEquals(UserDeleteResult.Deleted(null), result)
        // The account batch first, exactly the plan's writes, with no write metadata (none on web or iOS).
        val account = s.sink.batches.first()
        assertEquals(
            listOf("users/o1", "users/o1/private/taxIds", "users/o1/orgMemberships/org1", "organizations/org1/userEmails/o1@x.test",
                "organizations/org1/memberNames/o1", "organizations/org1/memberLineManagers/o1", "organizations/org1", "organizations/org1/deletedPeople/o1"),
            account.map { it.path },
        )
        val members = account.filterIsInstance<SinkOp.UpdateDoc>().single()
        assertEquals(mapOf("members.o1" to "DELETE"), members.fields)
        val record = account.filterIsInstance<SinkOp.SetDoc>().single()
        assertEquals("SERVER_TIME", record.fields["deletedAt"])
        assertFalse("updatedBy" in record.fields)
        // The booking and its tombstone in one transaction.
        val booking = s.sink.committed.single()
        assertEquals(listOf("organizations/org1/bookings/b1", "organizations/org1/deletedBookings/b1"), booking.map { it.first })
        assertEquals(null, booking[0].second)
        assertEquals("SERVER_TIME", booking[1].second!!["deletedAt"])
        // Then the row with its record, then the invitation.
        assertEquals(listOf("organizations/org1/operatives/r1", "organizations/org1/deletedPeople/r1"), s.sink.paths()[1])
        assertEquals(listOf("invitations/inv1"), s.sink.paths()[2])
        // Off their jobs (`delete`), best effort.
        assertEquals("delete", s.jobs.single()["kind"]!!.jsonPrimitive.content)
    }

    /** Known issue #462: a manager who works as an operative is not an Operatives manager's to delete, even where the rule alone would let them. */
    @Test
    fun somebodyWhoseProfileIsNotTheirsToChangeIsNotDeleted() = runTest {
        val s = setup()
        val result = s.deleter.delete(session, loaded().copy(canEdit = false))
        assertEquals(UserDeleteResult.Refused("With the Operatives permission you can delete operatives only."), result)
        assertEquals("nothing is read or written", emptyList<Any>(), s.reads.asked + s.sink.batches + s.sink.committed)
    }

    /** Known issue #405: whether anything was paid is looked for in the list the rulebook names; with no name nobody is deleted. */
    @Test
    fun withNoNameForThePayHistoryNothingIsDeleted() = runTest {
        val s = setup()
        val sink = FakeSink()
        val engine = CannedEngine(s.engine.answers - "PAY_RATE_HISTORY_COLLECTION")
        val deleter = UserDeleter(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), defaultReads(), jobsRecorder(mutableListOf()), MutableStateFlow(true))
        assertEquals(UserDeleteResult.RulesUnavailable, deleter.delete(session, loaded()))
        assertEquals("nothing is written", emptyList<Any>(), sink.batches + sink.committed)
    }

    /** P775: the delete rule is given each person's `staffAccountRoleOf`, as web and iOS give it theirs; without it nothing is deleted. */
    @Test
    fun theRuleIsAskedWithTheRulebooksStaffRoles() = runTest {
        val asked = mutableListOf<JsonObject>()
        val s = setup()
        // A manager who works as an operative: both flags, as the rulebook reads role "manager" in operative mode.
        val both = json("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":true}""")
        fun deleter(answers: Map<String, (JsonArray) -> JsonElement>, sink: FakeSink) = CannedEngine(answers).let {
            UserDeleter(it, FirestoreWriter(it, sink, PendingWrites(), waitMillis = 1_000), defaultReads(), jobsRecorder(mutableListOf()), MutableStateFlow(true))
        }
        val sink = FakeSink()
        val answers = s.engine.answers + mapOf<String, (JsonArray) -> JsonElement>(
            "staffAccountRoleOf" to { args -> if (args[0].jsonObject["id"]?.jsonPrimitive?.content == "a1") canned["staffAccountRoleAdmin"]!! else both },
            "userDeleteRefusal" to { args ->
                asked += args[0].jsonObject
                asked += args[1].jsonObject
                JsonPrimitive("operatives_only")
            },
        )
        assertEquals(UserDeleteResult.Refused("With the Operatives permission you can delete operatives only."), deleter(answers, sink).delete(session, loaded()))
        assertEquals(listOf<JsonElement?>(canned["staffAccountRoleAdmin"], both), asked.map { it["role"] })
        assertEquals(UserDeleteResult.RulesUnavailable, deleter(s.engine.answers - "staffAccountRoleOf", sink).delete(session, loaded()))
        assertEquals("nothing is written", emptyList<Any>(), sink.batches + sink.committed)
    }

    @Test
    fun theInputHasWhatIosPasses() = runTest {
        val inputs = mutableListOf<JsonObject>()
        val s = setup()
        val engine = CannedEngine(s.engine.answers + ("userDeleteWrites" to { args: JsonArray -> inputs += args[0].jsonObject; canned["userDeleteWrites"]!! }))
        val deleter = UserDeleter(engine, FirestoreWriter(engine, FakeSink(), PendingWrites(), waitMillis = 1_000), defaultReads(), jobsRecorder(mutableListOf()), MutableStateFlow(true), now = { Instant.parse("2026-12-21T10:00:00Z") })
        deleter.delete(session, loaded())
        val input = inputs.single()
        assertEquals("org1", input["orgId"]!!.jsonPrimitive.content)
        assertEquals("android", input["platform"]!!.jsonPrimitive.content)
        assertEquals("a1", input["actorUserId"]!!.jsonPrimitive.content)
        assertEquals("Europe/London", input["tz"]!!.jsonPrimitive.content)
        assertEquals("2026-12-21T10:00:00Z", input["nowIso"]!!.jsonPrimitive.content)
        assertEquals(true, input["listedInMembers"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(false, input["actorManagesOperatives"]!!.jsonPrimitive.content.toBoolean())
        val booking = input["bookings"]!!.jsonArray.single().jsonObject
        assertEquals("b1", booking["id"]!!.jsonPrimitive.content)
        assertEquals("1766570400000", booking["dateMs"]!!.jsonPrimitive.content)
        val row = input["operativeRows"]!!.jsonArray.single().jsonObject
        assertEquals(json("""{"id":"r1","email":"o1@x.test","userId":""}"""), row)
        assertEquals("inv1", input["invitations"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
        assertTrue((input["formerRows"] as JsonObject).containsKey("operatives/r1"))
        assertEquals(canned["formerPersonUser"], input["formerPerson"])
        assertEquals("o1", input["user"]!!.jsonObject["id"]!!.jsonPrimitive.content)
    }

    /**
     * Known issue #390: a booking with no stored day. It is on no day, so the plan never removes it (iOS reads it as the
     * distant past, the same answer), and it still counts as history, so the person's name is kept for it.
     */
    @Test
    fun aBookingWithNoDayIsHistoryAndIsNeverRemoved() = runTest {
        val needed = mutableListOf<JsonObject>()
        val inputs = mutableListOf<JsonObject>()
        val s = setup()
        val engine = CannedEngine(s.engine.answers + mapOf<String, (JsonArray) -> JsonElement>(
            "formerPersonRecordNeeded" to { args -> needed += args[0].jsonObject; JsonPrimitive(true) },
            "userDeleteWrites" to { args -> inputs += args[0].jsonObject; canned["userDeleteWrites"]!! },
        ))
        val reads = Reads(
            documents = mapOf("users/o1" to JsonObject(operative - "id")),
            rows = mapOf("organizations/org1/bookings:operativeId" to listOf(doc("b0", """{"operativeId":"o1"}"""))),
        )
        val deleter = UserDeleter(engine, FirestoreWriter(engine, FakeSink(), PendingWrites(), waitMillis = 1_000), reads, jobsRecorder(mutableListOf()), MutableStateFlow(true), now = { Instant.parse("2026-12-21T10:00:00Z") })
        deleter.delete(session, loaded())
        assertEquals("1", needed.single()["bookings"]!!.jsonPrimitive.content)
        assertTrue(inputs.single()["bookings"]!!.jsonArray.isEmpty())
        assertTrue((inputs.single()["formerPerson"] as JsonObject).isNotEmpty())
    }

    /** Known issue #380: a row linked to the person's account, with no email or another spelling of it, goes with them, once. */
    @Test
    fun aRowLinkedByAccountGoesToo() = runTest {
        val linked = doc("r2", """{"linkedUserId":"o1","firstName":"Olly"}""")
        val s = setup(reads = defaultReads().with(rows = mapOf(
            "organizations/org1/operatives:linkedUserId" to listOf(linked, doc("r1", """{"email":"o1@x.test"}""")),
            "organizations/org1/operatives:uid" to listOf(linked),
            "organizations/org1/managers:userId" to listOf(doc("m1", """{"userId":"o1"}""")),
        )))
        val input = planned(s)
        assertEquals(listOf("r1", "r2"), input.rowIds("operativeRows"))
        assertEquals(json("""{"id":"r2","email":"","userId":"o1"}"""), input["operativeRows"]!!.jsonArray[1])
        assertEquals(listOf("m1"), input.rowIds("managerRows"))
        assertEquals("each row keeps its own record", setOf("operatives/r1", "operatives/r2", "managers/m1"), input["formerRows"]!!.jsonObject.keys)
        assertTrue("bookings under those rows are read too", s.reads.asked.any { it.startsWith("organizations/org1/bookings:operativeId") && "r2" in it && "m1" in it })
    }

    @Test
    fun aRowFiledUnderTheirOwnIdGoes() = runTest {
        val s = setup(reads = defaultReads().with(documents = mapOf("organizations/org1/operatives/o1" to json("""{"firstName":"Olly"}"""))))
        assertEquals(listOf("r1", "o1"), planned(s).rowIds("operativeRows"))
        assertEquals(listOf("users/o1", "organizations/org1/userEmails/o1@x.test", "organizations/org1/operatives/o1", "organizations/org1/managers/o1"), s.reads.opened)
    }

    /** What the rule says is not theirs stays, and nothing filed under it is touched. */
    @Test
    fun aLinkedRowOnSomebodyElsesEmailStays() = runTest {
        val s = setup(
            reads = defaultReads().with(rows = mapOf("organizations/org1/operatives:linkedUserId" to listOf(doc("r5", """{"linkedUserId":"o1","email":"kim@x.test"}""")))),
            notTheirs = setOf("r5"),
        )
        assertEquals(listOf("r1"), planned(s).rowIds("operativeRows"))
        assertFalse(s.reads.asked.any { it.startsWith("organizations/org1/bookings") && "r5" in it })
        assertEquals(json("""{"ids":["o1"],"email":"o1@x.test"}"""), judged.first { it.first == "r5" }.second)
    }

    /** The email that decides is the one on screen, else the stored one, in small letters. */
    @Test
    fun theirEmailIsTheOneOnScreenElseTheStoredOne() = runTest {
        suspend fun email(shown: String, stored: String): String {
            judged.clear()
            // A row linked to their account is read whatever their email.
            val s = setup(reads = defaultReads().with(
                documents = mapOf("users/o1" to json("""{"email":"$stored"}""")),
                rows = mapOf("organizations/org1/operatives:linkedUserId" to listOf(doc("r2", """{"linkedUserId":"o1"}"""))),
            ))
            s.deleter.delete(session, loaded().copy(person = JsonObject(operative + ("email" to JsonPrimitive(shown)))))
            return judged.first().second.jsonObject["email"]!!.jsonPrimitive.content
        }
        assertEquals("olly@x.test", email(shown = " Olly@X.test ", stored = "old@x.test"))
        assertEquals("old@x.test", email(shown = "", stored = "Old@X.test"))
        assertEquals("a blank one is passed as it is: the rule matches nobody by it", "", email(shown = "", stored = ""))
    }

    /** The plan matches rows and the email claim by the same email, so a row found on the stored one is not left behind. */
    @Test
    fun thePlanIsGivenTheEmailThatDecides() = runTest {
        val s = setup(reads = defaultReads().with(documents = mapOf("users/o1" to json("""{"email":"Old@X.test"}"""))))
        suspend fun email(shown: String) =
            planned(s, loaded().copy(person = JsonObject(operative + ("email" to JsonPrimitive(shown)))))["user"]!!.jsonObject["email"]!!.jsonPrimitive.content
        assertEquals("the one on screen", "olly@x.test", email(shown = " Olly@X.test "))
        assertEquals("none on screen: the stored one", "old@x.test", email(shown = ""))
    }

    /** 1.182.0 (P812): the plan is told whose the company's claim on their email is, and every account of the company, theirs too. */
    @Test
    fun thePlanIsToldWhoseTheClaimOnTheirEmailIs() = runTest {
        val claim = "organizations/org1/userEmails/o1@x.test"
        suspend fun told(documents: Map<String, JsonObject?>, page: EditUserState.Ready = loaded().copy(rosterWhole = true)) =
            planned(setup(reads = defaultReads().with(documents = documents)), page).let { it["emailClaimUserId"] to it["accountIds"] }
        val everyone = JsonArray(listOf(JsonPrimitive("a1"), JsonPrimitive("o1")))
        assertEquals("a colleague's", JsonPrimitive("kim") to everyone, told(mapOf(claim to json("""{"userId":"kim"}"""))))
        assertEquals("no claim on it", JsonNull to everyone, told(emptyMap()))
        assertEquals("the server's whole list is not in: no list", JsonPrimitive("kim") to JsonNull, told(mapOf(claim to json("""{"userId":"kim"}""")), loaded()))
        // No email, no claim: nothing is asked for.
        val none = setup(reads = defaultReads().with(documents = mapOf("users/o1" to json("""{"email":""}"""))))
        assertEquals(JsonNull, planned(none, loaded().copy(person = JsonObject(operative + ("email" to JsonPrimitive("")))))["emailClaimUserId"])
        assertFalse(none.reads.opened.any { "userEmails" in it })
    }

    /** When whose it is cannot be read, nobody is deleted, in the rulebook's words. */
    @Test
    fun withTheClaimOnTheirEmailUnreadNothingIsDeleted() = runTest {
        val unread = setup(reads = defaultReads().with(failing = setOf("organizations/org1/userEmails/o1@x.test")))
        assertEquals(UserDeleteResult.Failed("Nothing was deleted: the email was not checked."), unread.deleter.delete(session, loaded()))
        assertEquals(emptyList<Any>(), unread.sink.batches + unread.sink.committed)
        for (rule in listOf("userEmailClaimPath", "parseUserEmailClaim")) {
            val s = setup()
            val engine = CannedEngine(s.engine.answers - rule)
            val deleter = UserDeleter(engine, FirestoreWriter(engine, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(mutableListOf()), MutableStateFlow(true))
            assertEquals(rule, UserDeleteResult.RulesUnavailable, deleter.delete(session, loaded()))
            assertEquals(rule, emptyList<Any>(), s.sink.batches + s.sink.committed)
        }
    }

    /** Their open invitations are found by the same email: with none on screen they were not asked for, and stayed open. */
    @Test
    fun theirInvitationsAreAskedForByTheStoredEmailWhenNoneIsOnScreen() = runTest {
        suspend fun asked(shown: String, stored: String): Pair<List<String>, List<String>> {
            val s = setup(reads = defaultReads().with(documents = mapOf("users/o1" to json("""{"email":"$stored"}"""))))
            val emails = mutableListOf<String>()
            val engine = CannedEngine(s.engine.answers + ("invitationListConstraints" to { args: JsonArray ->
                emails += args[0].jsonObject["email"]!!.jsonPrimitive.content
                canned["invitationListConstraints"]!!
            }))
            val input = planned(Setup(engine, s.sink, s.reads, s.deleter, s.jobs), loaded().copy(person = JsonObject(operative + ("email" to JsonPrimitive(shown)))))
            return emails to input.rowIds("invitations")
        }
        assertEquals("the one on screen, as it is written", listOf("Olly@X.test") to listOf("inv1"), asked(shown = " Olly@X.test ", stored = "old@x.test"))
        assertEquals("none on screen: the stored one", listOf("Old@X.test") to listOf("inv1"), asked(shown = "", stored = "Old@X.test"))
        assertEquals("neither: nothing is asked", emptyList<String>() to emptyList<String>(), asked(shown = "", stored = ""))
    }

    @Test
    fun withARowNotReadOrNoAnswerAboutItNothingIsDeleted() = runTest {
        for (read in listOf("operatives:email", "operatives:linkedUserId", "operatives/o1", "managers:userId", "managers/o1")) {
            val s = setup(reads = defaultReads().with(failing = setOf("organizations/org1/$read")))
            assertTrue(read, s.deleter.delete(session, loaded()) is UserDeleteResult.Failed)
            assertEquals(read, emptyList<Any>(), s.sink.batches + s.sink.committed)
        }
        for (rule in listOf("personRosterRowsReadPlan", "personRosterRowBelongs", "personRosterRowLink")) {
            val s = setup()
            val engine = CannedEngine(s.engine.answers - rule)
            val deleter = UserDeleter(engine, FirestoreWriter(engine, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(mutableListOf()), MutableStateFlow(true))
            assertEquals(rule, UserDeleteResult.RulesUnavailable, deleter.delete(session, loaded()))
            assertEquals(rule, emptyList<Any>(), s.sink.batches + s.sink.committed)
        }
    }

    /** Known issue #381: the admins are told, of the person as they were, once the account is gone and never before. */
    @Test
    fun theDeleteTellsOfThePersonAsTheyWere() = runTest {
        val told = mutableListOf<JsonObject>()
        val s = setup(deletedNotices = { _, person -> told += person })
        s.sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        assertTrue(s.deleter.delete(session, loaded()) is UserDeleteResult.Failed)
        assertTrue("nobody is deleted, so nobody is told", told.isEmpty())

        s.sink.answerAtOnce = Result.success(Unit)
        assertEquals(UserDeleteResult.Deleted(null), s.deleter.delete(session, loaded()))
        assertEquals(
            JsonObject(json("""{"id":"o1","firstName":"Olly","surname":"Operative","email":"o1@x.test"}""") + ("role" to canned["staffAccountRoleOperative"]!!)),
            told.single(),
        )
    }

    @Test
    fun aFailedNoticeStillDeletes() = runTest {
        val s = setup()
        val notifier = OperativeDeletedNotifier(s.engine, rosters = { error("no connection") }, notices = { _, _ -> error("no connection") }, scope = backgroundScope)
        val deleter = UserDeleter(s.engine, FirestoreWriter(s.engine, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(mutableListOf()), MutableStateFlow(true), notifier)
        assertEquals(UserDeleteResult.Deleted(null), deleter.delete(session, loaded()))
        runCurrent()
    }

    /** P483: the question is told of the signed-in person what the delete is (`userDeleteWrites`): it says whether today's bookings go. */
    @Test
    fun theQuestionIsToldWhoDeletesAsTheDeleteIs() = runTest {
        val manager = json("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")
        for ((role, manages) in listOf(canned["staffAccountRoleAdmin"]!! to false, manager to true)) {
            val asked = mutableListOf<JsonArray>()
            val rules = mapOf<String, (JsonArray) -> JsonElement>(
                "staffAccountRoleOf" to { _ -> role },
                "canManageOperatives" to { _ -> JsonPrimitive(true) },
                "deleteUserQuestion" to { a -> asked += a; json("""{"title":"T","message":"M","cancel":"C","confirm":"D"}""") },
            )
            assertEquals(DeleteUserQuestion("T", "M", "C", "D"), UserDeleter.question(CannedEngine(rules), session, operative))
            assertEquals(json("""{"email":"o1@x.test","firstName":"Olly","surname":"Operative"}"""), asked.single()[0])
            assertEquals(JsonPrimitive(manages), asked.single()[1].jsonObject["actorManagesOperatives"])
            for (missing in rules.keys - (if (manages) emptySet<String>() else setOf("canManageOperatives"))) {
                assertEquals(missing, null, UserDeleter.question(CannedEngine(rules - missing), session, operative))
            }
        }
    }

    /** Only admins delete `managers` rows: an Operatives manager's plan has none, whatever was found. */
    @Test
    fun anOperativesManagersPlanHasNoManagersRows() = runTest {
        val inputs = mutableListOf<JsonObject>()
        val s = setup(reads = defaultReads().with(rows = mapOf("organizations/org1/managers:email" to listOf(doc("m1", """{"email":"o1@x.test"}""")))))
        val manager = json("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")
        val engine = CannedEngine(s.engine.answers + mapOf<String, (JsonArray) -> JsonElement>(
            "staffAccountRoleOf" to { args -> if (args[0].jsonObject["id"]?.jsonPrimitive?.content == "a1") manager else canned["staffAccountRoleOperative"]!! },
            "canManageOperatives" to { _ -> JsonPrimitive(true) },
            "userDeleteWrites" to { args -> inputs += args[0].jsonObject; canned["userDeleteWrites"]!! },
        ))
        val deleter = UserDeleter(engine, FirestoreWriter(engine, FakeSink(), PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(mutableListOf()), MutableStateFlow(true))
        deleter.delete(session, loaded())
        assertEquals(listOf("r1"), inputs.single().rowIds("operativeRows"))
        assertEquals(emptyList<String>(), inputs.single().rowIds("managerRows"))
    }

    @Test
    fun aRefusedOptionalRecordIsDroppedAndTold() = runTest {
        val s = setup()
        var first = true
        s.sink.onUpdate = { path ->
            if (path == "users/o1") s.sink.answerAtOnce = Result.success(Unit)
            if (path == "organizations/org1/deletedPeople/o1" && first) {
                first = false
                s.sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
            }
        }
        val result = s.deleter.delete(session, loaded())
        assertEquals(UserDeleteResult.Deleted(canned["FORMER_PERSON_RECORD_SKIPPED_MESSAGE"]!!.jsonPrimitive.content), result)
        // The account batch again, without its three optional writes.
        assertEquals(
            listOf("users/o1", "users/o1/private/taxIds", "users/o1/orgMemberships/org1", "organizations/org1/userEmails/o1@x.test", "organizations/org1"),
            s.sink.paths()[1],
        )
    }

    /** A server the account batch reaches, whose answer is lost: Firestore sends it again, and the rules refuse the second. [saved]: whether the first was saved. */
    private suspend fun afterALostAnswer(saved: Boolean): Pair<UserDeleteResult, Setup> {
        val company = "organizations/org1"
        val stored = defaultReads().documents.toMutableMap()
        stored[company] = json("""{"members":{"a1":"admin","o1":"operative"}}""")
        val denied = mutableSetOf<String>()
        val s = setup(reads = Reads(stored, defaultReads().rows, denied = denied))
        s.sink.onUpdate = { path ->
            if (path == "users/o1") {
                // Of an account that is gone the rules show nothing, not even that it is.
                denied += listOf("users/o1", "users/o1/private/taxIds", "users/o1/orgMemberships/org1")
                if (saved) stored[company] = json("""{"members":{"a1":"admin"}}""")
                s.sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
            } else if (path == "$company/operatives/r1" || path.startsWith("invitations/")) {
                s.sink.answerAtOnce = Result.success(Unit)
            }
        }
        return s.deleter.delete(session, loaded()) to s
    }

    /** GitHub's emulator, 25 Dec 2026: the person was deleted and the app said they were not. */
    @Test
    fun aDeleteWhoseAnswerWasLostIsDone() = runTest {
        val (result, s) = afterALostAnswer(saved = true)
        assertEquals(UserDeleteResult.Deleted(null), result)
        assertEquals("the account is not sent again", 1, s.sink.paths().count { "users/o1" in it })
        assertEquals("their jobs are cleared too", 1, s.jobs.size)
    }

    /** An account that cannot be read is not proof that it is gone: the company still lists them. */
    @Test
    fun aRefusedDeleteIsNotCalledDoneWhileTheCompanyStillListsThem() = runTest {
        val (result, s) = afterALostAnswer(saved = false)
        assertTrue("$result", result is UserDeleteResult.Failed)
        assertTrue(s.jobs.isEmpty())
    }

    /** Refused while their account still stands (an invited person, whom the company does not list), or while the server cannot be read: not done. */
    @Test
    fun aRefusedDeleteStaysRefusedWithTheirAccountThereOrNothingRead() = runTest {
        for (failing in listOf(emptySet(), setOf("organizations/org1/userEmails/o1@x.test"))) {
            // The company's list has lost them, so only their account, or the read that fails, says it was not saved.
            val stored = defaultReads().documents + ("organizations/org1" to json("""{"members":{"a1":"admin"}}"""))
            val denied = mutableSetOf<String>()
            val failsLater = mutableSetOf<String>()
            val s = setup(reads = Reads(stored, defaultReads().rows, failing = failsLater, denied = denied))
            s.sink.onUpdate = {
                failsLater += failing
                if (failing.isNotEmpty()) denied += "users/o1"
                s.sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
            }
            val result = s.deleter.delete(session, loaded())
            assertTrue("$failing $result", result is UserDeleteResult.Failed)
            assertTrue(s.jobs.isEmpty())
        }
    }

    @Test
    fun aRefusedAccountStepStopsTheDelete() = runTest {
        val s = setup()
        s.sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        val result = s.deleter.delete(session, loaded())
        assertTrue(result is UserDeleteResult.Failed)
        assertEquals(1, s.sink.batches.size)
        assertTrue(s.sink.committed.isEmpty())
        assertTrue(s.jobs.isEmpty())
    }

    /** The person is gone and the signal goes before their bookings: the rest waits for the phone to be back, and is done. */
    @Test
    fun aDeleteTheSignalCutOffIsFinished() = runTest {
        val online = MutableStateFlow(true)
        val s = setup()
        s.sink.transactionErrors += Refusal("unavailable")
        s.sink.beforeTransaction = { if (it == 1) online.value = false }
        val deleter = UserDeleter(s.engine, FirestoreWriter(s.engine, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(s.jobs), online)
        val result = async { deleter.delete(session, loaded()) }
        runCurrent()
        assertFalse("it waits for the phone to be back", result.isCompleted)
        online.value = true
        runCurrent()
        assertEquals(UserDeleteResult.Deleted(null), result.await())
        assertEquals("the bookings once more, and nothing else again", 2, s.sink.transactionRuns)
        assertEquals(1, s.sink.paths().count { "users/o1" in it })
        // Not back in time: what is left is said.
        val gone = setup()
        gone.sink.transactionErrors += Refusal("unavailable")
        gone.sink.beforeTransaction = { online.value = false }
        val stopped = UserDeleter(gone.engine, FirestoreWriter(gone.engine, gone.sink, PendingWrites(), waitMillis = 1_000), gone.reads, jobsRecorder(gone.jobs), online).delete(session, loaded())
        assertFalse((stopped as UserDeleteResult.Deleted).complete)
        assertEquals(1, gone.sink.transactionRuns)
    }

    /** Cut off after the server had it, and the look at it failed: the second send is refused, as all is gone, and it is done. */
    @Test
    fun aSecondSendRefusedBecauseTheFirstArrivedIsDone() = runTest {
        val writes = setup().also { it.deleter.delete(session, loaded()) }.sink.committed.flatten()
        assertTrue("the bookings go in a transaction", writes.isNotEmpty())
        val stored = defaultReads().documents.toMutableMap()
        val unread = writes.map { it.first }.toMutableSet()
        val s = setup(reads = Reads(stored, defaultReads().rows, failing = unread))
        s.sink.transactionErrors += listOf(Refusal("unavailable"), Refusal("permission-denied"))
        s.sink.beforeTransaction = { run ->
            if (run == 2) {
                for ((path, fields) in writes) stored[path] = fields?.let { json("{}") }
                unread.clear()
            }
        }
        assertEquals(UserDeleteResult.Deleted(null), s.deleter.delete(session, loaded()))
        assertEquals("sent twice, and looked at after each", 2, s.sink.transactionRuns)
    }

    /** iOS `PersonDeleteStopped`: the account is gone and a later step was refused, so what is left behind is said; it read as done. */
    @Test
    fun aDeleteThatStopsPartWaySaysWhatWasNotRemoved() = runTest {
        val s = setup()
        // Sent once more when the signal goes ([aDeleteTheSignalCutOffIsFinished]), and the signal is still gone.
        s.sink.transactionErrors += listOf(Refusal("unavailable"), Refusal("unavailable"))
        val bookings = s.deleter.delete(session, loaded()) as UserDeleteResult.Deleted
        assertFalse(bookings.complete)
        val said = bookings.notice!!
        assertTrue(said, said.startsWith("Olly Operative was deleted, but removing their future bookings, their row in the Operatives and Managers lists and their invitation failed: "))
        assertTrue(said, said.endsWith(" Check the schedule."))
        assertEquals("the steps after it are not sent", 1, s.sink.batches.size)
        // The bookings went and the row did not: only what is left is named, and the schedule needs no look.
        val rows = setup()
        rows.sink.onUpdate = { if (it == "organizations/org1/operatives/r1") rows.sink.answerAtOnce = Result.failure(Refusal("unavailable")) }
        val left = (rows.deleter.delete(session, loaded()) as UserDeleteResult.Deleted).notice!!
        assertTrue(left, left.startsWith("Olly Operative was deleted, but removing their row in the Operatives and Managers lists and their invitation failed: "))
        assertFalse(left, "schedule" in left)
    }

    /** The website's sentence (`EditUserProfile`), on the iPhone too: the jobs they managed still name them. */
    @Test
    fun jobsThatStillNameADeletedManagerAreSaid() = runTest {
        val s = setup()
        suspend fun told(answer: UserEditSave): UserDeleteResult {
            val jobs = object : ManagedJobsRemoval {
                override suspend fun remove(session: Session, loaded: EditUserState.Ready, change: JsonObject): UserEditSave = answer
            }
            return UserDeleter(s.engine, FirestoreWriter(s.engine, FakeSink(), PendingWrites(), waitMillis = 1_000), s.reads, jobs, MutableStateFlow(true)).delete(session, loaded())
        }
        fun sentence(reason: String) = "Olly Operative was deleted, but removing them from their jobs failed: $reason Check their jobs' managers."
        assertEquals(UserDeleteResult.Deleted(sentence("It was refused."), complete = false), told(UserEditSave.Failed("It was refused", partly = true)))
        assertEquals(UserDeleteResult.Deleted(sentence("the jobs could not be read."), complete = false), told(UserEditSave.Failed(UserEditor.JOBS_UNREAD, partly = true)))
        assertEquals(UserDeleteResult.Deleted(null), told(UserEditSave.Saved()))
    }

    /** 1.179.0 (P796): the rule is told the open company and the one their account names, and its sentence is said. */
    @Test
    fun somebodyOfAnotherCompanyIsNotDeletedHere() = runTest {
        val asked = mutableListOf<JsonArray>()
        val s = setup()
        val engine = CannedEngine(s.engine.answers + ("userDeleteRefusal" to { args: JsonArray ->
            asked.add(args)
            if (args[1].jsonObject["homeOrganizationId"] == args[2].jsonObject["organizationId"]) JsonNull else JsonPrimitive("other_company")
        }))
        val deleter = UserDeleter(engine, FirestoreWriter(engine, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(s.jobs), MutableStateFlow(true))
        val visitor = JsonObject(operative + ("organizationId" to JsonPrimitive("org2")))
        // The reader's person is this company's (`personHere`): the company is the stored account's.
        val refused = deleter.delete(session, loaded().copy(stored = visitor, canDelete = true))
        assertEquals(UserDeleteResult.Refused("Olly's account belongs to another company, so it can only be deleted there."), refused)
        assertEquals(listOf(JsonPrimitive("org2"), JsonPrimitive("org1")), listOf(asked.single()[1].jsonObject["homeOrganizationId"], asked.single()[2].jsonObject["organizationId"]))
        assertTrue(s.sink.batches.isEmpty() && s.sink.committed.isEmpty() && s.jobs.isEmpty() && s.reads.asked.isEmpty())
        // The words have no answer: nothing is made up, and nothing is written.
        val wordless = CannedEngine(engine.answers - "userDeleteRefusalText")
        val silent = UserDeleter(wordless, FirestoreWriter(wordless, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(s.jobs), MutableStateFlow(true))
        assertEquals(UserDeleteResult.RulesUnavailable, silent.delete(session, loaded().copy(stored = visitor)))
        assertTrue(s.sink.batches.isEmpty())
    }

    @Test
    fun aRuleRefusalWritesNothing() = runTest {
        val s = setup(refusal = JsonPrimitive("self"))
        assertEquals(UserDeleteResult.Refused("You cannot delete your own account here."), s.deleter.delete(session, loaded()))
        assertTrue(s.sink.batches.isEmpty())
        assertTrue(s.reads.asked.isEmpty())
    }

    @Test
    fun aLineManagerWithReportsIsNotDeleted() = runTest {
        val s = setup(blocked = true)
        val result = s.deleter.delete(session, loaded())
        assertEquals(UserDeleteResult.Refused("This person is a line manager.\n\n• Olly Operative"), result)
        assertTrue(s.sink.batches.isEmpty())
    }

    @Test
    fun aFailedReadStopsBeforeAnyWrite() = runTest {
        val s = setup(reads = Reads(documents = mapOf("users/o1" to JsonObject(operative - "id")), failing = setOf("organizations/org1/bookings:operativeId")))
        assertTrue(s.deleter.delete(session, loaded()) is UserDeleteResult.Failed)
        assertTrue(s.sink.batches.isEmpty())
    }

    @Test
    fun aRefusedInvitationQueryIsSkipped() = runTest {
        val s = setup()
        val reads = defaultReads()
        val refused = object : UserDeleteReads by reads {
            override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> =
                if (collectionPath == "invitations") ServerRead.Failed("permission-denied", "refused") else reads.query(collectionPath, equals, inField, inValues, limit)
        }
        val deleter = UserDeleter(s.engine, FirestoreWriter(s.engine, s.sink, PendingWrites(), waitMillis = 1_000), refused, jobsRecorder(mutableListOf()), MutableStateFlow(true))
        assertTrue(deleter.delete(session, loaded()) is UserDeleteResult.Deleted)
    }

    @Test
    fun offlineWritesNothing() = runTest {
        val s = setup()
        val deleter = UserDeleter(s.engine, FirestoreWriter(s.engine, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(mutableListOf()), MutableStateFlow(false))
        assertEquals(UserDeleteResult.Offline, deleter.delete(session, loaded()))
        assertTrue(s.sink.batches.isEmpty())
    }

    @Test
    fun readIdsAndSpellingsAreIosOnes() {
        assertEquals(listOf("o1", "old1"), UserDeleter.deleteReadPersonIds("o1", json("""{"formerUserIds":["old1","o1",""],"sameEmailUserIds":["s1"]}""")))
        assertEquals(listOf("Ab", "AB", "ab"), UserDeleter.idSpellings(listOf("Ab")))
    }
}
