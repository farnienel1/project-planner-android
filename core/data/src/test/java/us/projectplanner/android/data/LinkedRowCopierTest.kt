package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/*
 * The linked Operatives row copy's glue (LinkedRowCopy.kt; iOS `UserStore.linkedRowCopy` tests with fake reads and
 * write). The rulebook answers here are canned; which row and which fields are tested against the real rulebook on the
 * emulator (core/rulebook LinkedRosterRowRulesTest).
 */
class LinkedRowCopierTest {
    /** Answers by function name and keeps every call, with its map keys. */
    private class RecordingEngine(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        val calls = mutableListOf<RuleCall>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            this.calls += c
            answers[c.function]?.let { RuleAnswer.Value(it(c.args)) } ?: RuleAnswer.NoAnswer("not canned")
        }
        fun input(function: String): JsonObject = calls.last { it.function == function }.args[0].jsonObject
    }

    private class FakeReads(
        var claims: LinkedRowClaims = LinkedRowClaims.Read(mapOf("jo@example.test" to "uid-jo")),
        var row: StoredRowRead = StoredRowRead.Found(JsonObject(mapOf("phone" to JsonPrimitive("0700"), "email" to JsonPrimitive("jo@example.test")))),
    ) : LinkedRowReads {
        val claimReads = mutableListOf<List<String>>()
        val rowReads = mutableListOf<String>()
        override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims {
            claimReads += emails
            return claims
        }
        override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead {
            rowReads += "$organizationId/$rowId"
            return row
        }
    }

    private val rowAnswer: (JsonArray) -> JsonElement = { JsonObject(mapOf("id" to JsonPrimitive("R-jo"), "data" to JsonObject(emptyMap()))) }
    private var fields: JsonElement = JsonObject(mapOf(
        "set" to JsonObject(mapOf("phone" to JsonPrimitive("0712"))),
        "remove" to JsonArray(emptyList()),
    ))

    private fun engine(row: ((JsonArray) -> JsonElement)? = rowAnswer, withFields: Boolean = true) = RecordingEngine(
        cannedWriteRules + buildMap<String, (JsonArray) -> JsonElement> {
            row?.let { put("linkedRosterRowFor", it) }
            if (withFields) put("linkedRosterRowProfileFields", { _: JsonArray -> fields })
        },
    )

    private val sink = FakeSink()
    private val reads = FakeReads()
    private val session = Session(
        uid = "uid-jo", email = " Jo@Example.test ", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "operative", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun parsedUser(id: String, email: String, operativeMode: Boolean = true, mobile: String? = "0700") = JsonObject(mapOf(
        "id" to JsonPrimitive(id),
        "email" to JsonPrimitive(email),
        "mobileNumber" to (mobile?.let { JsonPrimitive(it) } ?: JsonNull),
        "permissions" to JsonObject(mapOf("operativeMode" to JsonPrimitive(operativeMode))),
    ))

    private fun parsedRow(id: String, email: String) = JsonObject(mapOf(
        "id" to JsonPrimitive(id),
        "email" to JsonPrimitive(email),
        "linkedUserId" to JsonNull,
        "isActive" to JsonPrimitive(true),
        "phone" to JsonPrimitive("0700"),
        "firstName" to JsonPrimitive("Jo"),
        "qualifications" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("cscs"), "name" to JsonPrimitive("CSCS"))))),
        "qualificationCertificateURLs" to JsonObject(mapOf("cscs" to JsonPrimitive("https://x.test/cscs"))),
        "qualificationExpiryDates" to JsonObject(mapOf("cscs" to JsonPrimitive(1796083200000))),
        "updatedAtMs" to JsonPrimitive(1796000000000),
    ))

    private fun inputs(operativeMode: Boolean = true) = LinkedRowInputs(
        profile = parsedUser("uid-jo", "jo@example.test", operativeMode),
        roster = listOf(parsedUser("UID-JO", "jo@example.test"), parsedUser("uid-ann", "ann@example.test")),
        rows = listOf(parsedRow("R-jo", "jo@example.test"), parsedRow("", "blank@example.test")),
        privatePay = true,
    )

    private fun copier(e: RecordingEngine) = LinkedRowCopier(e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), reads)

    @Test fun notAnOperativeReadsAndWritesNothing() = runTest {
        val e = engine()
        assertEquals(LinkedRowCopyResult.NotOperative, copier(e).copyOwnMobile(session, inputs(operativeMode = false), "0712"))
        assertTrue(reads.claimReads.isEmpty())
        assertTrue(e.calls.none { it.function == "linkedRosterRowFor" })
        assertTrue(sink.written.isEmpty())
    }

    @Test fun theRowTheRulebookNamesGetsItsFieldsWithMetadata() = runTest {
        val e = engine()
        assertEquals(LinkedRowCopyResult.Written("R-jo"), copier(e).copyOwnMobile(session, inputs(), " 0712 "))
        val (path, written) = sink.written.single()
        assertEquals("organizations/o1/operatives/R-jo", path)
        assertEquals(
            mapOf("phone" to "0712", "updatedBy" to "uid-jo", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            written,
        )
        assertEquals(listOf("o1/R-jo"), reads.rowReads)
    }

    @Test fun theRulebookGetsWhatIosPassesWithTheClaimsAsAMap() = runTest {
        val e = engine()
        copier(e).copyOwnMobile(session, inputs(), "0712")
        // The signed-in email and the profile's, tidied and without repeats (iOS `claimEmails`).
        assertEquals(listOf(listOf("jo@example.test")), reads.claimReads)
        val call = e.calls.single { it.function == "linkedRosterRowFor" }
        assertEquals(listOf("emailClaims"), call.mapKeys)
        val input = e.input("linkedRosterRowFor")
        assertEquals(JsonPrimitive("o1"), input["organizationId"])
        assertEquals(JsonPrimitive("self"), input["actor"])
        assertEquals(JsonPrimitive("jo@example.test"), input["signedInEmail"])
        assertEquals(JsonNull, input["previousEmail"])
        assertEquals(JsonObject(mapOf("jo@example.test" to JsonPrimitive("uid-jo"))), input["emailClaims"])
        // The profile carries the new number.
        val user = input["user"]!!.jsonObject
        assertEquals(JsonPrimitive("uid-jo"), user["id"])
        assertEquals(JsonPrimitive("0712"), user["data"]!!.jsonObject["mobileNumber"])
        // Users: the roster without the person's own copy (any case), then the saved profile.
        val users = (input["users"] as JsonArray).map { it.jsonObject["id"] }
        assertEquals(listOf(JsonPrimitive("uid-ann"), JsonPrimitive("uid-jo")), users)
        // Rows as web passes them (1.161.0): whose each is, and what one of two is preferred by; a row with no id is left out.
        val rows = input["rows"] as JsonArray
        assertEquals(1, rows.size)
        assertEquals(
            JsonObject(mapOf(
                "id" to JsonPrimitive("R-jo"),
                "email" to JsonPrimitive("jo@example.test"),
                "linkedUserId" to JsonNull,
                "isActive" to JsonPrimitive(true),
                "qualifications" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("cscs"), "name" to JsonPrimitive("CSCS"))))),
                "qualificationCertificateURLs" to JsonObject(mapOf("cscs" to JsonPrimitive("https://x.test/cscs"))),
                "qualificationExpiryDates" to JsonObject(mapOf("cscs" to JsonPrimitive(1796083200000))),
                "updatedAt" to JsonPrimitive(1796000000000),
            )),
            rows[0].jsonObject["data"],
        )
        // The fields rule gets the profile's data, the stored row, the actor and privatePay.
        val f = e.input("linkedRosterRowProfileFields")
        assertEquals(JsonPrimitive("0712"), f["user"]!!.jsonObject["mobileNumber"])
        assertEquals(JsonPrimitive("0700"), f["row"]!!.jsonObject["phone"])
        assertEquals(JsonPrimitive("self"), f["actor"])
        assertEquals(JsonPrimitive(true), f["privatePay"])
        assertEquals(JsonPrimitive("operatives"), f["kind"])
        assertEquals(listOf(JsonPrimitive("o1"), JsonNull, JsonNull), listOf(f["organizationId"], f["homeOrganizationId"], f["activeHere"]))
    }

    /** 1.179.0 (P796): the open company and the one their account names. Their status here goes on all their entries on its own (1.191.0). */
    @Test fun aStaffSaveSaysWhoseAccountItIsAndNeverTheirStatus() = runTest {
        val staff = engine()
        assertEquals(LinkedRowCopyResult.Written("R-jo"), copier(staff).copyStaffSave(session, inputs(), "uid-jo", inputs().profile, JsonPrimitive("o2")))
        val asked = staff.input("linkedRosterRowProfileFields")
        assertEquals(JsonPrimitive("staff"), asked["actor"])
        assertEquals(listOf(JsonPrimitive("o1"), JsonPrimitive("o2"), JsonNull), listOf(asked["organizationId"], asked["homeOrganizationId"], asked["activeHere"]))
        // Their own mobile on My Profile, in a second company: the session's copy names their own.
        val e = engine()
        copier(e).copyOwnMobile(session.copy(userDocument = JsonObject(mapOf("homeOrganizationId" to JsonPrimitive("o2")))), inputs(), "0712")
        assertEquals(JsonPrimitive("o2"), e.input("linkedRosterRowProfileFields")["homeOrganizationId"])
    }

    /** 1.195.0: the number a row may still have, for the company it is typed in to take off; not said when it is not known. */
    @Test fun theNumberTheyHadIsSaid() = runTest {
        val e = engine()
        copier(e).copyOwnMobile(session, inputs(), "", previousMobile = "0700")
        assertEquals(JsonPrimitive("0700"), e.input("linkedRosterRowProfileFields")["previousMobile"])
        copier(e).copyOwnMobile(session, inputs(), "0712")
        assertTrue("previousMobile" !in e.input("linkedRosterRowProfileFields"))
        copier(e).copyStaffSave(session, inputs(), "uid-jo", inputs().profile, JsonPrimitive("o2"), visitor = Visitor(listOf("jo@here.test"), "0701"))
        assertEquals(JsonPrimitive("0701"), e.input("linkedRosterRowProfileFields")["previousMobile"])
        assertTrue("the addresses this company has for them count", "jo@here.test" in reads.claimReads.last())
    }

    @Test fun aBlankNumberIsPassedAsNull() = runTest {
        val e = engine()
        copier(e).copyOwnMobile(session, inputs(), "   ")
        assertEquals(JsonNull, e.input("linkedRosterRowFor")["user"]!!.jsonObject["data"]!!.jsonObject["mobileNumber"])
    }

    @Test fun noRowOfTheirsWritesNothing() = runTest {
        val e = engine(row = { JsonNull })
        assertEquals(LinkedRowCopyResult.NoRow, copier(e).copyOwnMobile(session, inputs(), "0712"))
        assertTrue(reads.rowReads.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aGoneRowIsNeverCreated() = runTest {
        reads.row = StoredRowRead.Gone
        assertEquals(LinkedRowCopyResult.RowGone("R-jo"), copier(engine()).copyOwnMobile(session, inputs(), "0712"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aFailedRowReadIsReported() = runTest {
        reads.row = StoredRowRead.Failed("unavailable")
        assertEquals(LinkedRowCopyResult.Failed("unavailable"), copier(engine()).copyOwnMobile(session, inputs(), "0712"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRowThatAlreadyMatchesWritesNothing() = runTest {
        fields = JsonObject(mapOf("set" to JsonObject(emptyMap()), "remove" to JsonArray(emptyList())))
        assertEquals(LinkedRowCopyResult.NothingToWrite("R-jo"), copier(engine()).copyOwnMobile(session, inputs(), "0700"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noRulebookAnswerWritesNothing() = runTest {
        assertEquals(LinkedRowCopyResult.RulesUnavailable, copier(engine(row = null)).copyOwnMobile(session, inputs(), "0712"))
        assertEquals(LinkedRowCopyResult.RulesUnavailable, copier(engine(withFields = false)).copyOwnMobile(session, inputs(), "0712"))
        assertTrue(sink.written.isEmpty())
    }

    /** No answer about the claims is not "no claims": the row could be somebody else's. */
    @Test fun noAnswerAboutTheClaimIsNoCopy() = runTest {
        reads.claims = LinkedRowClaims.RulesUnavailable
        val e = engine()
        assertEquals(LinkedRowCopyResult.RulesUnavailable, copier(e).copyOwnMobile(session, inputs(), "0712"))
        assertTrue(e.calls.none { it.function == "linkedRosterRowFor" })
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRemovedPhoneAndANullInSetAreDeleted() = runTest {
        fields = JsonObject(mapOf(
            "set" to JsonObject(mapOf("tradeTypeCustom" to JsonNull)),
            "remove" to JsonArray(listOf(JsonPrimitive("phone"))),
        ))
        copier(engine()).copyOwnMobile(session, inputs(), "")
        val written = sink.written.single().second
        assertEquals("DELETE", written["phone"])
        assertEquals("DELETE", written["tradeTypeCustom"])
    }

    @Test fun aRefusedWriteIsReportedNotThrown() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertTrue(copier(engine()).copyOwnMobile(session, inputs(), "0712") is LinkedRowCopyResult.Failed)
    }

    @Test fun claimEmailsAreTrimmedLowerCaseAndUnique() {
        assertEquals(
            listOf("jo@example.test", "old@example.test"),
            LinkedRowCopier.claimEmails(listOf(" Jo@Example.test ", null, "", "jo@example.test", "old@example.test")),
        )
    }
}
