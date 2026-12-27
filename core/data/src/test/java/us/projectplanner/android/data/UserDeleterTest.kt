package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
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
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.rulebook.AccountsOnEmail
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
        /** By collection, with `:` and the field when it is asked by one: `users:__name__` is the company's list asked for one person. */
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
            "organizationIdFromValue" to { args -> args[0] },
            "USER_DELETE_ROWS_UNREAD_MESSAGE" to { _ -> JsonPrimitive("Nothing was deleted: their rows were not read.") },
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
        ) + cannedAccountRules + cannedLookBackRules)
        val sink = FakeSink()
        val jobs = mutableListOf<JsonObject>()
        val deleter = UserDeleter(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reads,
            jobsRecorder(jobs),
            MutableStateFlow(true), deletedNotices = deletedNotices, now = { Instant.parse("2026-12-21T10:00:00Z") },
        )
        return Setup(engine, sink, reads, deleter, jobs)
    }

    /** Who else was said to have their email, each time their jobs were cleared. */
    private val jobsOnEmail = mutableListOf<AccountsOnEmail>()

    /** The jobs each clearing was kept to, and those that name them when the delete is planned (null: not read). */
    private val jobsOnly = mutableListOf<Set<String>?>()
    private var jobsNaming: Set<String>? = emptySet()

    private fun jobsRecorder(into: MutableList<JsonObject>) = object : ManagedJobsRemoval {
        override suspend fun remove(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail, only: Set<String>?): UserEditSave {
            into += change
            jobsOnEmail += onEmail
            jobsOnly += only
            return UserEditSave.NothingToSave
        }
        override suspend fun naming(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail) = jobsNaming
    }

    private fun doc(id: String, data: String) = StoredDocument(id, json(data))

    private fun defaultReads() = Reads(
        documents = mapOf("users/o1" to JsonObject(operative - "id")),
        rows = mapOf(
            "users" to listOf(StoredDocument("a1", JsonObject(admin - "id")), StoredDocument("o1", JsonObject(operative - "id"))),
            "organizations/org1/operatives:email" to listOf(doc("r1", """{"email":"o1@x.test","firstName":"Olly","surname":"Operative"}""")),
            "organizations/org1/bookings:operativeId" to listOf(doc("b1", """{"operativeId":"o1","date":{"seconds":1766570400,"nanoseconds":0}}""")),
            "invitations" to listOf(doc("inv1", """{"email":"o1@x.test","organizationId":"org1"}""")),
        ),
    )

    /** [reads]' answers with these too. */
    private fun Reads.with(documents: Map<String, JsonObject?> = emptyMap(), rows: Map<String, List<StoredDocument>> = emptyMap(), failing: Set<String> = emptySet(), denied: Set<String> = emptySet()) =
        Reads(this.documents + documents, this.rows + rows, this.failing + failing, this.denied + denied)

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
        assertEquals(json("""{"id":"r1","email":"o1@x.test","userId":"","firstName":"Olly","surname":"Operative"}"""), row)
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
        assertEquals(json("""{"id":"r2","email":"","userId":"o1","firstName":"Olly"}"""), input["operativeRows"]!!.jsonArray[1])
        assertEquals(listOf("m1"), input.rowIds("managerRows"))
        assertEquals("each row keeps its own record", setOf("operatives/r1", "operatives/r2", "managers/m1"), input["formerRows"]!!.jsonObject.keys)
        assertTrue("bookings under those rows are read too", s.reads.asked.any { it.startsWith("organizations/org1/bookings:operativeId") && "r2" in it && "m1" in it })
    }

    @Test
    fun aRowFiledUnderTheirOwnIdGoes() = runTest {
        val s = setup(reads = defaultReads().with(documents = mapOf("organizations/org1/operatives/o1" to json("""{"firstName":"Olly"}"""))))
        assertEquals(listOf("r1", "o1"), planned(s).rowIds("operativeRows"))
        assertEquals(listOf("users/o1", "organizations/org1/userEmails/o1@x.test", "organizations/org1", "organizations/org1/operatives/o1", "organizations/org1/managers/o1"), s.reads.opened)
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
        assertEquals(json("""{"ids":["o1"],"email":"o1@x.test"}"""), JsonObject(judged.first { it.first == "r5" }.second.jsonObject - "accounts" - "emailClaimUserId"))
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

    /** 1.182.0, 1.186.0 (P812): the plan is told whose the company's claim on their email is, and every account of the company, theirs too. */
    @Test
    fun thePlanIsToldWhoseTheClaimOnTheirEmailIs() = runTest {
        val claim = "organizations/org1/userEmails/o1@x.test"
        suspend fun told(documents: Map<String, JsonObject?>) =
            planned(setup(reads = defaultReads().with(documents = documents))).let { it["emailClaimUserId"] to it.rowIds("accounts") }
        assertEquals("somebody's who is in no list of the company", JsonPrimitive("kim") to listOf("a1", "o1"), told(mapOf(claim to json("""{"userId":"kim"}"""))))
        assertEquals("no claim on it", JsonNull to listOf("a1", "o1"), told(emptyMap()))
        // No email, no claim: nothing is asked for.
        val none = setup(reads = defaultReads().with(documents = mapOf("users/o1" to json("""{"email":""}"""))))
        assertEquals(JsonNull, planned(none, loaded().copy(person = JsonObject(operative + ("email" to JsonPrimitive("")))))["emailClaimUserId"])
        assertFalse(none.reads.opened.any { "userEmails" in it })
    }

    private val claimPath = "organizations/org1/userEmails/o1@x.test"

    /** Two people on Olly's email: Kim, whose name and Operatives row [KIMS_ROW] are her own, and Far, whose own company is another one. */
    private fun sharedReads() = defaultReads().let { reads ->
        val kim = """{"organizationId":"org1","email":"O1@x.test","firstName":"Kim","surname":"Roe","formerUserIds":["old-kim"],"passwordSet":true}"""
        reads.with(
            documents = mapOf(
                claimPath to json("""{"userId":"kim"}"""),
                "organizations/org1" to json("""{"members":{"a1":"admin","o1":"operative","kim":"operative","far":"manager","hid":"manager"}}"""),
                "users/far" to json("""{"organizationId":"org2","email":"o1@x.test","name":"Far Away","passwordSet":false}"""),
                "organizations/org1/memberNames/old-kim" to json("""{"firstName":"Kimberley","surname":"Roe"}"""),
            ),
            rows = mapOf(
                "users" to reads.rows.getValue("users") + doc("kim", kim),
                "organizations/org1/operatives:email" to reads.rows.getValue("organizations/org1/operatives:email") + doc(KIMS_ROW, """{"email":"o1@x.test","firstName":"Kim","surname":"Roe"}"""),
            ),
            denied = setOf("users/hid"),
        )
    }

    /** 1.186.0 (P812): the rules are told who else has the email, with what tells them apart; what they keep is not read or planned. */
    @Test
    fun somebodyElseOnTheirEmailKeepsWhatIsTheirs() = runTest {
        val s = setup(reads = sharedReads(), notTheirs = setOf(KIMS_ROW))
        val input = planned(s)
        val people = input.getValue("accounts").jsonArray.map { it.jsonObject }
        assertEquals(listOf("a1", "o1", "kim", "far", "hid"), input.rowIds("accounts"))
        assertEquals(
            json("""{"id":"kim","email":"O1@x.test","firstName":"Kim","surname":"Roe","formerUserIds":["old-kim"],"passwordSet":true,"companyName":{"firstName":"Kimberley","surname":"Roe"}}"""),
            people[2],
        )
        assertEquals("a member whose own company is another one", json("""{"id":"far","email":"o1@x.test","name":"Far Away","formerUserIds":[],"passwordSet":false,"companyName":null}"""), people[3])
        assertEquals("one the security rules hide: nobody knows their email", json("""{"id":"hid"}"""), people[4])
        assertEquals("not said that they ever signed in: no, as web", JsonPrimitive(false), input.getValue("user").jsonObject["passwordSet"])
        // Each question gets the same people and claim.
        val told = AccountsOnEmail(people, "kim")
        val question = judged.first { it.first == KIMS_ROW }.second.jsonObject
        assertEquals(told.input(), question.filterKeys { it == "accounts" || it == "emailClaimUserId" })
        assertEquals(JsonPrimitive("kim"), input["emailClaimUserId"])
        assertEquals(listOf(told), jobsOnEmail)
        // Her row, and the bookings under it, are not in it.
        assertEquals(listOf("r1"), input.rowIds("operativeRows"))
        assertFalse(s.reads.asked.any { it.startsWith("organizations/org1/bookings") && KIMS_ROW in it })
        assertEquals(setOf("operatives/r1"), input["formerRows"]!!.jsonObject.keys)
    }

    /** When who has it cannot be read, nobody is deleted, in the rulebook's words. */
    @Test
    fun withTheClaimOnTheirEmailUnreadNothingIsDeleted() = runTest {
        for (failing in listOf(claimPath, "users", "organizations/org1", "users/far", "organizations/org1/memberNames/kim")) {
            val unread = setup(reads = sharedReads().with(failing = setOf(failing)))
            assertEquals(failing, UserDeleteResult.Failed("Nothing was deleted: the email was not checked."), unread.deleter.delete(session, loaded()))
            assertEquals(failing, emptyList<Any>(), unread.sink.batches + unread.sink.committed)
        }
        for (rule in cannedAccountRules.keys) {
            val s = setup(reads = sharedReads())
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
            // 1.188.0, point 81: in the rulebook's own words.
            assertEquals(read, UserDeleteResult.Failed("Nothing was deleted: their rows were not read."), s.deleter.delete(session, loaded()))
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

    /**
     * P483: the question is told of the signed-in person what the delete is (`userDeleteWrites`): it says whether today's bookings
     * go. Since 1.201.0 also whether the person's own company is another one, by the company their stored account names, as the
     * delete itself goes by.
     */
    @Test
    fun theQuestionIsToldWhoDeletesAsTheDeleteIs() = runTest {
        val manager = json("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")
        val admins = canned["staffAccountRoleAdmin"]!!
        for ((role, manages, own) in listOf(Triple(admins, false, "org1"), Triple(manager, true, "org1"), Triple(admins, false, "org2"))) {
            val person = loaded().let { it.copy(stored = JsonObject(it.stored + ("organizationId" to JsonPrimitive(own)))) }
            val asked = mutableListOf<JsonArray>()
            val rules = mapOf<String, (JsonArray) -> JsonElement>(
                "staffAccountRoleOf" to { _ -> role },
                "canManageOperatives" to { _ -> JsonPrimitive(true) },
                "ownCompanyIsAnother" to { a -> JsonPrimitive(a[0].jsonObject["homeOrganizationId"] != a[0].jsonObject["organizationId"]) },
                "deleteUserQuestion" to { a -> asked += a; json("""{"title":"T","message":"M","cancel":"C","confirm":"D"}""") },
            )
            assertEquals(DeleteUserQuestion("T", "M", "C", "D"), UserDeleter.question(CannedEngine(rules), session, person))
            assertEquals(json("""{"email":"o1@x.test","firstName":"Olly","surname":"Operative"}"""), asked.single()[0])
            assertEquals(JsonObject(mapOf("actorManagesOperatives" to JsonPrimitive(manages), "ownCompanyIsAnother" to JsonPrimitive(own != "org1"))), asked.single()[1])
            for (missing in rules.keys - (if (manages) emptySet<String>() else setOf("canManageOperatives"))) {
                assertEquals(missing, null, UserDeleter.question(CannedEngine(rules - missing), session, person))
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

    private val theirRecord = "organizations/org1/memberDetails/o1"

    /** The plan of an admin's delete since 1.195.0: this company's record of their details first, in a step of its own. */
    private fun withRecordStep(): Setup {
        val s = setup()
        val first = json("""{"step":"account","writes":[{"op":"delete","path":"$theirRecord","optional":true}]}""")
        val engine = CannedEngine(s.engine.answers + ("userDeleteWrites" to { _: JsonArray -> JsonArray(listOf(first) + canned["userDeleteWrites"]!!.jsonArray) }))
        val deleter = UserDeleter(engine, FirestoreWriter(engine, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(s.jobs), MutableStateFlow(true), now = { Instant.parse("2026-12-21T10:00:00Z") })
        return Setup(engine, s.sink, s.reads, deleter, s.jobs)
    }

    /** 1.195.0: a refusal of the record (or an answer that never came) stops nothing of the delete. */
    @Test
    fun theRecordOfTheirDetailsGoesFirstAndItsRefusalStopsNothing() = runTest {
        val plain = setup().also { assertEquals(UserDeleteResult.Deleted(null), it.deleter.delete(session, loaded())) }.sink.paths()
        for (refused in listOf<String?>(null, "permission-denied", "unavailable")) {
            val s = withRecordStep()
            s.sink.onUpdate = { path -> s.sink.answerAtOnce = if (path == theirRecord && refused != null) Result.failure(Refusal(refused)) else Result.success(Unit) }
            assertEquals("$refused", UserDeleteResult.Deleted(null), s.deleter.delete(session, loaded()))
            assertEquals("$refused", listOf(theirRecord), s.sink.paths().first())
            assertEquals("$refused", plain, s.sink.paths().filter { it != listOf(theirRecord) })
        }
    }

    /** A server the account batch reaches, whose answer is lost: Firestore sends it again, and the rules refuse the second. [saved]: whether the first was saved. */
    private suspend fun afterALostAnswer(saved: Boolean): Pair<UserDeleteResult, Setup> {
        val company = "organizations/org1"
        val stored = defaultReads().documents.toMutableMap()
        stored[company] = json("""{"members":{"a1":"admin","o1":"operative"}}""")
        val denied = mutableSetOf<String>()
        // Asked for them alone, the company's list of accounts shows whether they are there.
        val still = if (saved) emptyMap() else mapOf("users:__name__" to listOf(doc("o1", "{}")))
        val s = setup(reads = Reads(stored, defaultReads().rows + still, denied = denied))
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

    /**
     * Refused while their account still stands (an invited person, whom the company does not list): not done. With a read that
     * failed nobody can say, which was told as failed before 1.186.0 (`userDeleteStepOutcome`: `unknown`). Never done.
     */
    @Test
    fun aRefusedDeleteStaysRefusedWithTheirAccountThereOrNothingRead() = runTest {
        for (failing in listOf(emptySet(), setOf(claimPath))) {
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
            if (failing.isEmpty()) assertTrue("$result", result is UserDeleteResult.Failed) else assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), result)
            assertTrue(s.jobs.isEmpty())
        }
    }

    /** A server whose copies the test changes as writes reach it, and what the plan was asked for and told. */
    private inner class Server(afterwards: CoroutineScope = afterwardsScope()) {
        val documents = (defaultReads().documents + ("organizations/org1" to json("""{"members":{"a1":"admin","o1":"operative"}}""")) + ("organizations/org1/operatives/r1" to json("{}")) + ("invitations/inv1" to json("{}"))).toMutableMap()
        val rows = (defaultReads().rows + ("users:__name__" to listOf(doc("o1", "{}")))).toMutableMap()
        val failing = mutableSetOf<String>()
        val denied = mutableSetOf<String>()
        val told = mutableListOf<JsonObject>()
        val late = mutableListOf<UserDeleteResult>()
        var signedIn = true
        val s = setup(reads = Reads(documents, rows, failing, denied))
        var plans = 0
        val deleter = CannedEngine(s.engine.answers + ("userDeleteWrites" to { a: JsonArray -> plans++; planOf(a[0].jsonObject) })).let {
            UserDeleter(it, FirestoreWriter(it, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(s.jobs), MutableStateFlow(true), { _, person -> told += person }, afterwards = afterwards, lateWords = { _, name, end -> assertEquals("Olly Operative", name); late += end }, signedIn = { signedIn })
        }

        /** The canned plan without what the reads no longer have. */
        private fun planOf(input: JsonObject): JsonElement {
            val there = setOf("bookings", "operativeRows", "invitations").flatMap { input.rowIds(it) } + input.getValue("user").jsonObject["id"]!!.jsonPrimitive.content + "org1"
            return JsonArray(canned["userDeleteWrites"]!!.jsonArray.map { it.jsonObject }.filter { step ->
                step["step"] == JsonPrimitive("account") || step.getValue("writes").jsonArray.any { it.jsonObject["path"]!!.jsonPrimitive.content.substringAfterLast('/') in there }
            })
        }

        /** The account is gone: the rules show nothing under it any more, and no list has it. */
        fun takeAccount() {
            denied += listOf("users/o1", "users/o1/private/taxIds", "users/o1/orgMemberships/org1")
            rows -= "users:__name__"
            documents["organizations/org1"] = json("""{"members":{"a1":"admin"}}""")
        }
        fun refuse(code: String = "permission-denied") { s.sink.answerAtOnce = Result.failure(Refusal(code)) }
        fun accept() { s.sink.answerAtOnce = Result.success(Unit) }
        fun sent(path: String) = s.sink.paths().count { path in it }
        /** The bookings went. */
        fun bookingsGone() { rows["organizations/org1/bookings:operativeId"] = emptyList() }
        /** Nothing is answered; the account batch waits in Firestore's queue, whose own delete every read shows. */
        fun holdAccount() {
            s.sink.answerAtOnce = null
            s.sink.onUpdate = { if (it == "users/o1") { documents -= "users/o1"; rows -= "users:__name__"; documents["organizations/org1"] = json("""{"members":{"a1":"admin"}}""") } }
        }
        /** The server refuses the held batch: Firestore lets go of its deletes, and the person is there again. */
        fun refuseHeld() {
            s.sink.onUpdate = null
            documents["users/o1"] = JsonObject(operative - "id")
            documents["organizations/org1"] = json("""{"members":{"a1":"admin","o1":"operative"}}""")
            refuse()
            s.sink.finish!!(Refusal("permission-denied"))
        }
        fun untouched() = s.sink.committed.isEmpty() && s.jobs.isEmpty() && told.isEmpty() && sent("organizations/org1/operatives/r1") == 0 && sent("invitations/inv1") == 0
    }

    /**
     * Review of one-email: Firestore lays a delete it has not sent over every read, so the person reads as gone. Not known, whatever
     * is read; nothing follows, and a second press sends no second copy.
     */
    @Test
    fun aBatchStillInFirestoresQueueIsNotCalledDone() = runTest {
        val server = Server(backgroundScope)
        server.holdAccount()
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        val asked = server.s.reads.asked.toList()
        assertEquals("the page has lost them", UserDeleteResult.Unknown(NOT_KNOWN_GONE), server.deleter.delete(session, loaded()) { false })
        assertEquals("nothing is read over the queue", asked, server.s.reads.asked)
        assertEquals(listOf(1, 1), listOf(server.plans, server.s.sink.batches.size))
        assertTrue(server.untouched())
    }

    /** Answered while it is waited for: taken, the plan goes on; refused, they are still there and nothing else is touched. */
    @Test
    fun aHeldBatchIsWaitedFor() = runTest {
        val taken = Server(backgroundScope)
        taken.holdAccount()
        val done = async { taken.deleter.delete(session, loaded()) }
        advanceTimeBy(20_000)
        assertFalse(done.isCompleted)
        taken.accept()
        taken.s.sink.finish!!(null)
        assertEquals(UserDeleteResult.Deleted(null), done.await())
        assertEquals(listOf(1, 1, 1, 1, 1), listOf(taken.sent("users/o1"), taken.s.sink.committed.size, taken.sent("invitations/inv1"), taken.s.jobs.size, taken.told.size))

        val refused = Server(backgroundScope)
        refused.holdAccount()
        val stopped = async { refused.deleter.delete(session, loaded()) }
        advanceTimeBy(20_000)
        refused.refuseHeld()
        assertTrue("${stopped.await()}", stopped.await() is UserDeleteResult.Failed)
        assertEquals("once more without what the rules may refuse", 2, refused.sent("users/o1"))
        assertTrue(refused.untouched())
    }

    /** The server took the account hours later: what is left is told, and nothing is sent, nobody's jobs or notices touched. */
    @Test
    fun aLateAnswerIsOnlyTold() = runTest {
        jobsNaming = setOf("organizations/org1/projects/p1")
        val server = Server(backgroundScope)
        server.holdAccount()
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        server.accept()
        server.s.sink.finish!!(null)
        runCurrent()
        assertEquals(
            listOf<UserDeleteResult>(UserDeleteResult.Deleted(
                "Olly Operative was deleted, but removing their future bookings, their row in the Operatives and Managers lists and their invitation failed: ${UserEditor.NOT_CONFIRMED} Check the schedule. " +
                    "Olly Operative was deleted, but removing them from their jobs failed: ${UserEditor.NOT_CONFIRMED} Check their jobs' managers.",
                complete = false,
            )),
            server.late,
        )
        assertTrue(server.untouched())
        assertEquals(1, server.s.sink.batches.size)
    }

    /** Refused hours later: said, as nobody was deleted. The next press reads and plans anew. */
    @Test
    fun aLateRefusalIsTold() = runTest {
        val server = Server(backgroundScope)
        server.holdAccount()
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        server.refuseHeld()
        runCurrent()
        assertTrue("${server.late}", server.late.single() is UserDeleteResult.Failed)
        assertTrue(server.untouched())
        server.accept()
        assertEquals(UserDeleteResult.Deleted(null), server.deleter.delete(session, loaded()))
        assertEquals(2 to 1, server.plans to server.s.jobs.size)
    }

    /** What was theirs when they were deleted and has gone to somebody else since stays: only what both plans have is sent. */
    @Test
    fun aBookingMovedToAColleagueBeforeTheNextPressStays() = runTest {
        jobsNaming = setOf("organizations/org1/projects/p1")
        val server = Server(backgroundScope)
        server.holdAccount()
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        server.accept()
        server.s.sink.finish!!(null)
        runCurrent()
        // The booking is a colleague's now, under the same id, and the row is linked to somebody else.
        server.bookingsGone()
        server.rows["organizations/org1/operatives:email"] = emptyList()
        assertEquals(UserDeleteResult.Deleted(null), server.deleter.delete(session, loaded()))
        assertTrue("the booking stays", server.s.sink.committed.isEmpty())
        assertEquals(listOf(1, 0, 1), listOf(server.sent("users/o1"), server.sent("organizations/org1/operatives/r1"), server.sent("invitations/inv1")))
        assertEquals("off the jobs that named them then", listOf<Set<String>?>(setOf("organizations/org1/projects/p1")), jobsOnly)
        assertEquals(1, server.told.size)
    }

    /** Something of theirs that was not there when they were deleted is left alone, and said. */
    @Test
    fun whatCameLaterIsNotSent() = runTest {
        val server = Server(backgroundScope)
        val booking = server.rows.getValue("organizations/org1/bookings:operativeId")
        server.bookingsGone()
        server.holdAccount()
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        server.accept()
        server.s.sink.finish!!(null)
        server.rows["organizations/org1/bookings:operativeId"] = booking
        assertEquals(
            UserDeleteResult.Deleted("Olly Operative was deleted. It is not known yet whether their future bookings went too. Check the schedule.", complete = false),
            server.deleter.delete(session, loaded()),
        )
        assertTrue(server.s.sink.committed.isEmpty())
        assertEquals(1, server.sent("invitations/inv1"))
    }

    /** Added again before the next press: the old plan is dropped, and it is a new delete of who is there now. */
    @Test
    fun somebodyAddedAgainIsANewDelete() = runTest {
        val server = Server(backgroundScope)
        server.holdAccount()
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        server.accept()
        server.s.sink.onUpdate = null
        server.s.sink.finish!!(null)
        runCurrent()
        server.documents["users/o1"] = JsonObject(operative - "id")
        assertEquals(UserDeleteResult.Deleted(null), server.deleter.delete(session, loaded()))
        assertEquals("sent whole, with their account", listOf(2, 2, 1), listOf(server.plans, server.sent("users/o1"), server.s.sink.committed.size))
    }

    /** Whether their account is there cannot be read, or another account is signed in: nothing is sent, and what is left is said. */
    @Test
    fun aPlanThatCannotBeCheckedIsNotCarriedOn() = runTest {
        for (why in listOf("unread", "signed out", "accounts unread")) {
            val server = Server(backgroundScope)
            server.holdAccount()
            assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
            server.accept()
            server.s.sink.finish!!(null)
            runCurrent()
            when (why) {
                "unread" -> server.failing += "users/o1"
                "signed out" -> server.signedIn = false
                else -> server.failing += claimPath
            }
            val result = server.deleter.delete(session, loaded())
            val said = (result as UserDeleteResult.Deleted).notice!!
            assertTrue("$why $said", said.startsWith("Olly Operative was deleted, but removing their future bookings"))
            assertFalse(why, result.complete)
            assertTrue(why, server.untouched())
            assertEquals(why, 1, server.s.sink.batches.size)
        }
    }

    /** Another account on this phone has nothing to do with the first one's plan. */
    @Test
    fun anotherAccountsPlanIsNotCarriedOn() = runTest {
        val server = Server(backgroundScope)
        server.holdAccount()
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        server.accept()
        server.s.sink.onUpdate = null
        assertEquals(UserDeleteResult.Deleted(null), server.deleter.delete(session.copy(uid = "a2"), loaded()))
        assertEquals("planned from what it reads itself", listOf(2, 2), listOf(server.plans, server.sent("users/o1")))
        assertTrue("the first one is not told of it", server.late.isEmpty())
    }

    /** A delete still in the queue hides its person from every read, so who else has an email is not known: nobody else is deleted meanwhile. */
    @Test
    fun nobodyElseIsDeletedWhileADeleteWaits() = runTest {
        val server = Server(backgroundScope)
        server.holdAccount()
        val first = async { server.deleter.delete(session, loaded()) }
        runCurrent()
        val pat = json("""{"id":"p1","email":"o1@x.test","firstName":"Pat","surname":"Roe","organizationId":"org1"}""")
        server.documents["users/p1"] = JsonObject(pat - "id")
        val page = loaded().copy(stored = pat, person = pat)
        val unread = UserDeleteResult.Failed("Nothing was deleted: the email was not checked.")
        assertEquals("while it is being sent", unread, server.deleter.delete(session, page))
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), first.await())
        assertEquals("while it waits", unread, server.deleter.delete(session, page))
        assertEquals(1 to 1, server.plans to server.s.sink.batches.size)
        server.accept()
        server.s.sink.finish!!(null)
        runCurrent()
        assertTrue(server.deleter.delete(session, page) is UserDeleteResult.Deleted)
        assertEquals(2, server.plans)
    }

    /** One from before the app was started again, which no plan here knows of: the same. */
    @Test
    fun nobodyIsDeletedWhileAnOlderWriteWaits() = runTest {
        val s = setup()
        s.sink.answerAtOnce = null
        s.sink.update("users/kim", emptyMap()) {}
        s.sink.answerAtOnce = Result.success(Unit)
        assertEquals(UserDeleteResult.Failed("Nothing was deleted: the email was not checked."), s.deleter.delete(session, loaded()))
        assertTrue(s.sink.batches.isEmpty() && s.sink.committed.isEmpty() && s.jobs.isEmpty())
        s.sink.deliverHeld()
        assertEquals(UserDeleteResult.Deleted(null), s.deleter.delete(session, loaded()))
    }

    /** The first batch was refused and the one without the optional writes is held: its late answer says that the record was not kept. */
    @Test
    fun aHeldBatchWithoutTheOptionalWritesIsNotSentAgain() = runTest {
        val server = Server(backgroundScope)
        var batches = 0
        server.s.sink.onUpdate = { if (it == "users/o1") { if (++batches == 1) server.refuse() else { server.holdAccount(); server.s.sink.onUpdate!!("users/o1") } } }
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        val press = async { server.deleter.delete(session, loaded()) }
        runCurrent()
        server.s.sink.onUpdate = null
        server.accept()
        server.s.sink.finish!!(null)
        assertEquals(UserDeleteResult.Deleted(canned["FORMER_PERSON_RECORD_SKIPPED_MESSAGE"]!!.jsonPrimitive.content), press.await())
        assertEquals(listOf(2, 1, 1), listOf(server.sent("users/o1"), server.s.sink.committed.size, server.s.jobs.size))
        assertTrue("the press told it", server.late.isEmpty())
    }

    /** 1.186.0: any step whose answer was lost is seen done on the server, and the next one goes: nothing is sent twice, nothing told. */
    @Test
    fun aLostAnswerOfAnyStepCarriesOn() = runTest {
        val steps = listOf("users/o1", "organizations/org1/operatives/r1", "invitations/inv1")
        for (lost in steps) {
            val server = Server()
            server.s.sink.onUpdate = { path ->
                if (path in steps) server.accept()
                if (path == "users/o1") server.takeAccount()
                if (path == lost) { server.documents -= path; server.refuse() }
            }
            assertEquals(lost, UserDeleteResult.Deleted(null), server.deleter.delete(session, loaded()))
            assertEquals(lost, listOf(1, 1, 1), steps.map(server::sent))
            assertEquals(lost, 1 to 1, server.s.jobs.size to server.told.size)
        }
        // The bookings go in a transaction: refused, and their tombstone is there.
        val server = Server()
        server.s.sink.transactionErrors += Refusal("permission-denied")
        server.s.sink.beforeTransaction = { server.documents["organizations/org1/deletedBookings/b1"] = json("{}") }
        assertEquals(UserDeleteResult.Deleted(null), server.deleter.delete(session, loaded()))
        assertEquals(1, server.s.sink.transactionRuns)
        assertEquals(1, server.sent("invitations/inv1"))
    }

    /** Nobody can say whether the account went: never told as failed, nothing after it is done, and Delete pressed again does the rest once it is seen gone. */
    @Test
    fun anAccountNobodyKnowsOfIsCarriedOnAtTheNextPress() = runTest {
        val server = Server()
        server.s.sink.onUpdate = { if (it == "users/o1") { server.takeAccount(); server.failing += "users:__name__"; server.refuse("unavailable") } }
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        assertEquals("nothing after the account", 1, server.s.sink.batches.size)
        assertTrue(server.s.sink.committed.isEmpty() && server.s.jobs.isEmpty() && server.told.isEmpty())

        server.failing.clear()
        server.s.sink.onUpdate = { if (it == "users/o1") server.refuse() else if ("operatives" in it) server.accept() }
        assertEquals(UserDeleteResult.Deleted(null), server.deleter.delete(session, loaded()))
        assertEquals("their account is not sent again", listOf(2, 1), listOf(server.plans, server.sent("users/o1")))
        assertEquals(listOf(1, 1, 1), listOf(server.s.sink.committed.size, server.s.jobs.size, server.told.size))
        assertEquals(1, server.sent("invitations/inv1"))
    }

    /** The account is still there: nothing was deleted after all, so what they have is read and planned anew. */
    @Test
    fun aPlanIsNotCarriedOnWhileTheirAccountIsThere() = runTest {
        val server = Server()
        server.s.sink.onUpdate = { server.failing += "users/o1"; server.failing += "organizations/org1"; server.refuse() }
        assertEquals(UserDeleteResult.Unknown(NOT_KNOWN), server.deleter.delete(session, loaded()))
        server.failing.clear()
        server.s.sink.onUpdate = null
        server.accept()
        assertEquals(UserDeleteResult.Deleted(null), server.deleter.delete(session, loaded()))
        assertEquals(2, server.plans)
        assertEquals(1, server.s.jobs.size)
    }

    /** They are gone and it is not known whether the rest is: said so, and what is left is all that a second press sends. */
    @Test
    fun whatIsLeftIsFinishedAtTheNextPress() = runTest {
        val server = Server()
        val row = "organizations/org1/operatives/r1"
        server.s.sink.onUpdate = { path ->
            if (path == "users/o1") server.takeAccount()
            if (path == row) { server.failing += row; server.refuse("unavailable") }
        }
        server.s.sink.beforeTransaction = { server.bookingsGone() }
        assertEquals(
            UserDeleteResult.Deleted("Olly Operative was deleted. It is not known yet whether their row in the Operatives and Managers lists and their invitation went too.", complete = false),
            server.deleter.delete(session, loaded()),
        )
        assertEquals("their jobs and the admins' notice follow the account", 1 to 1, server.s.jobs.size to server.told.size)
        server.failing.clear()
        server.s.sink.onUpdate = null
        server.accept()
        assertEquals(UserDeleteResult.Deleted(null), server.deleter.delete(session, loaded()))
        assertEquals(listOf(2, 1, 2, 1), listOf(server.plans, server.sent("users/o1"), server.sent(row), server.sent("invitations/inv1")))
        assertEquals("once, not at each press", 1 to 1, server.s.jobs.size to server.told.size)
    }

    /** No answer about what the server has of it is no "failed" and no "done". */
    @Test
    fun withoutTheRulesAboutALostAnswerNothingIsClaimed() = runTest {
        for (rule in cannedLookBackRules.keys) {
            val server = Server()
            server.s.sink.onUpdate = { server.failing += "users/o1"; server.failing += "organizations/org1"; server.refuse() }
            val engine = CannedEngine(server.s.engine.answers - rule)
            val deleter = UserDeleter(engine, FirestoreWriter(engine, server.s.sink, PendingWrites(), waitMillis = 1_000), server.s.reads, jobsRecorder(server.s.jobs), MutableStateFlow(true))
            assertEquals(rule, UserDeleteResult.Unknown(if (rule == "userDeleteLeftMessage") UserEditor.RULES_UNAVAILABLE else NOT_KNOWN), deleter.delete(session, loaded()))
            assertTrue(rule, server.s.jobs.isEmpty())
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
        val rows = setup(reads = defaultReads().with(documents = mapOf("organizations/org1/operatives/r1" to json("{}"))))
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
                override suspend fun remove(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail, only: Set<String>?): UserEditSave = answer
                override suspend fun naming(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail) = emptySet<String>()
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

    /**
     * Delete follows the rulebook's answer for an admin of a second company: `userDeleteRefusal` is told their level here, and
     * nothing on Android asks whose own company theirs is ([UserDeleter], and `editUserAccess` for the pages).
     */
    @Test
    fun anAdminOfASecondCompanyDeletesAsTheRulebookSays() = runTest {
        val here = JsonObject(admin + ("homeOrganizationId" to JsonPrimitive("org2")))
        val visiting = Session(
            uid = "a1", email = "a@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London", permissionLevel = "admin", user = here, userDocument = here,
            otherCompany = OrganizationSessionInputs(membership = json("""{"role":"admin"}"""), membersRole = "admin", creatorUserId = "c1", lineManagerRecord = null),
        )
        val s = setup()
        val asked = mutableListOf<JsonArray>()
        var refusal: JsonElement = JsonNull
        val access = json(
            """{"canEdit":true,"targetIsSuperAdmin":false,"sections":{"lineManagers":true,"allowance":true,"sensitive":true,"permissions":true,"changeUserType":true,"activeAction":true,"adminMembershipWrite":true,"trade":true}}""",
        )
        val engine = CannedEngine(s.engine.answers + mapOf<String, (JsonArray) -> JsonElement>(
            "userDeleteRefusal" to { args -> asked += args; refusal },
            "editUserAccess" to { _ -> access },
        ))
        val deleter = UserDeleter(engine, FirestoreWriter(engine, s.sink, PendingWrites(), waitMillis = 1_000), s.reads, jobsRecorder(s.jobs), MutableStateFlow(true))
        assertEquals("what the pages go by", true, engine.editUserAccessHere(here, operative, "c1", "org1")!!.canEdit)
        for ((code, said) in listOf("creator" to "The company owner cannot be deleted.", "super_admin" to "The super admin cannot be deleted.")) {
            refusal = JsonPrimitive(code)
            assertEquals(UserDeleteResult.Refused(said), deleter.delete(visiting, loaded()))
        }
        assertTrue(s.sink.batches.isEmpty())
        refusal = JsonNull
        assertEquals(UserDeleteResult.Deleted(null), deleter.delete(visiting, loaded()))
        for (args in asked) {
            assertEquals(canned["staffAccountRoleAdmin"], args[0].jsonObject["role"])
            assertEquals(listOf("org1", "org1"), listOf(args[1].jsonObject["homeOrganizationId"], args[2].jsonObject["organizationId"]).map { it!!.jsonPrimitive.content })
        }
        assertFalse("no question about their own company", engine.calls.any { it == "operativesManagerWritesAccepted" || it == "ownCompanyIsAnother" })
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

    private companion object {
        const val KIMS_ROW = "r7"
        const val NOT_KNOWN = "It is not known yet whether Olly Operative was deleted. Check your connection, then press Delete again: it carries on where it stopped."
        const val NOT_KNOWN_GONE = "It is not known yet whether Olly Operative was deleted. Check your connection, then look for them in Manage Users."
    }
}

/** What a step that was refused came to, and its words: web `lostAnswer.ts`. The contract's samples answer on the emulator (`UserDeleteRulesTest`). */
internal val cannedLookBackRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "userDeleteLookBack" to { a -> a[0].jsonArray.filter { it.jsonObject["optional"] != JsonPrimitive(true) }.let { JsonArray(it.ifEmpty { a[0].jsonArray }) } },
    "userDeleteStepOutcome" to { a ->
        val looks = a[0].jsonArray.map { it.jsonObject }.map { look ->
            val write = look.getValue("write").jsonObject
            val read = look.getValue("read").jsonObject
            val there = read["state"] == JsonPrimitive("found")
            if (read["unsent"] == JsonPrimitive(true)) "unknown" else when (read.getValue("state").jsonPrimitive.content) {
                "refused" -> null
                "unreached" -> "unknown"
                else -> when (write.getValue("op").jsonPrimitive.content) {
                    "delete" -> !there
                    "set" -> there
                    else -> there && write.getValue("deleteFields").jsonArray.none { field ->
                        val (map, key) = field.jsonPrimitive.content.split('.')
                        key in (read["fields"]?.jsonObject?.get(map) as? JsonObject).orEmpty()
                    }
                }.let { if (it) "done" else "notDone" }
            }
        }
        JsonPrimitive(if ("notDone" in looks) "notDone" else if ("done" in looks && "unknown" !in looks) "done" else "unknown")
    },
    "userDeleteLeftMessage" to { a ->
        val input = a.single().jsonObject
        val name = input.getValue("name").jsonPrimitive.content
        val words = mapOf(
            "account" to "their entry in the company's member list", "bookings" to "their future bookings",
            "rosterRows" to "their row in the Operatives and Managers lists", "invitations" to "their invitation",
        )
        val left = input.getValue("left").jsonArray.map { words.getValue(it.jsonPrimitive.content) }
        val what = if (left.size < 2) left.joinToString() else "${left.dropLast(1).joinToString()} and ${left.last()}"
        val again = input["canPressAgain"] == JsonPrimitive(true)
        when {
            input["gone"] != JsonPrimitive(true) -> JsonPrimitive(
                "It is not known yet whether $name was deleted. Check your connection, then " +
                    if (again) "press Delete again: it carries on where it stopped." else "look for them in Manage Users.",
            )
            left.isEmpty() -> JsonNull
            else -> JsonPrimitive(
                (if (input["outcome"] == JsonPrimitive("notDone")) "$name was deleted, but removing $what failed: ${input.getValue("reason").jsonPrimitive.content}"
                else "$name was deleted. It is not known yet whether $what went too.") +
                    if (again) " Press Delete again to finish." else if (words.getValue("bookings") in left) " Check the schedule." else "",
            )
        }
    },
)
