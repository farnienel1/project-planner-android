package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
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
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.RulesWaitedFor
import java.time.Instant

/**
 * The materials quote and order emails (parity A49) against canned rulebook answers. `material-request-canned.json`
 * was produced by running the packed `canonical-business.js` 1.128.0 with node: the two lines are the line reader's own
 * rows (`parseMaterialLineDocument`), and each entry of `calls` is a function, the exact arguments Android must pass and
 * the rulebook's answer. The fake engine answers only a call whose arguments match exactly, so these tests also prove
 * the input Android builds: the role to `canSendMaterialOrders`, the addresses to `materialOrderRecipientCheck`, the
 * status and type to `materialSendStatusUpdate` and the record to `materialSendRecordCreateDocument` (iOS
 * `MaterialsSendListSheet.proceedSend`, `FirebaseBackend.materialSendRecordPayload`). The real engine is tested on the
 * emulator (`MaterialRequestRulesTest`).
 */
class MaterialRequestSenderTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-request-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject
    private val now: Long = refs["now"]!!.jsonPrimitive.longOrNull!!
    private val lines = refs["lines"]!!.jsonArray.map { it.jsonObject }
    private val saved = refs["saved"]!!.jsonArray.map { it.jsonPrimitive.content }
    private val delivery = refs["delivery"]!!.jsonPrimitive.content

    private class Canned(private val calls: List<JsonObject>, var silent: Set<String> = emptySet()) : RulebookEngine {
        val missed = mutableListOf<String>()
        val all get() = calls.map { it["function"]!!.jsonPrimitive.content }.toSet()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function $args")
            }
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    /** Answers each send with the next of [answers] (the last one again when they run out). */
    private class FakeTransport(vararg answers: MaterialEmailAnswer) : MaterialEmailTransport {
        private val queue = answers.toMutableList()
        val sent = mutableListOf<MaterialEmailRequest>()
        override suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer {
            sent += request
            return if (queue.size > 1) queue.removeAt(0) else queue.first()
        }
    }

    private fun engine(silent: Set<String> = emptySet(), more: List<JsonObject> = emptyList()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject } + recipientKeys + otherRecords + more, silent)

    private val unconfirmedWords = JsonObject(mapOf(
        "function" to JsonPrimitive("MATERIAL_SEND_UNCONFIRMED_SAFE_MESSAGE"), "args" to JsonArray(emptyList()), "answer" to JsonPrimitive("It may already have been sent."),
    ))

    private val sentAnswer = MaterialEmailAnswer.Sent(sentCount = 2, failed = emptyList(), deduped = false)

    /** A manager (`taskViewerRole` of an empty user document): `canSendMaterialOrders` allows. */
    private val session = Session(
        uid = "u1", email = "ada@org.test", organizationId = "org1", organizationName = "TEST Electrical",
        timeZone = "Europe/London", permissionLevel = "manager",
        user = refs["user"]!!.jsonObject,
        userDocument = JsonObject(emptyMap()),
    )

    /** An operative: `canSendMaterialOrders` says no. */
    private val operative = session.copy(permissionLevel = "operative", userDocument = JsonObject(mapOf("role" to JsonPrimitive("operative"))))

    private var ids = 0

    private fun sender(engine: Canned, sink: WriteSink, transport: MaterialEmailTransport, online: Boolean = true, log: (String) -> Unit = {}) = MaterialRequestSender(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), transport, MutableStateFlow(online),
        newId = { if (ids++ == 0) "r1" else "r$ids" }, nowMs = { now }, log = log,
    )

    private fun input(type: String = "order", typed: List<String> = listOf("One@Other.test")) = MaterialSendInput(
        requestType = type, jobId = "j1", jobNumber = "P-104", siteName = "Acme House", siteAddress = "1 High Street, Leeds",
        dayKey = "2026-12-10", lines = lines,
        recipients = listOf(MaterialSendRecipient("Sam", "sam@supplies.test", "TEST-Supplies")) +
            typed.map { MaterialSendRecipient(if (it == "One@Other.test") "One Off" else it, it, null) },
        savedContactEmails = saved, sendAsPlainText = false, deliveryAt = delivery,
    )

    @Test fun anOrderIsOneMaterialRequestCallToTheRulebooksAddresses() = runTest {
        val engine = engine()
        val transport = FakeTransport(sentAnswer)
        val result = sender(engine, FakeSink(), transport).send(session, input())
        assertEquals(engine.missed.toString(), MaterialSendResult.Sent(recipientCount = 2, itemCount = 2), result)
        val request = transport.sent.single()
        // `materialOrderRecipientCheck`'s saved then typed addresses, lower case; the sender is copied by `ccCaller`.
        assertEquals(listOf("sam@supplies.test", "one@other.test"), request.to)
        assertEquals("r1", request.requestId)
        assertEquals("only the person who pressed Order sends it", "u1", request.senderUid)
        val body = MaterialRequestEmailPayload.body(request)
        assertEquals("org1", body["orgId"]!!.jsonPrimitive.content)
        assertEquals("material_request", body["template"]!!.jsonPrimitive.content)
        assertEquals("r1", body["requestId"]!!.jsonPrimitive.content)
        val data = body["data"]!!.jsonObject
        assertEquals(
            setOf(
                "requestType", "jobId", "jobNumber", "siteName", "siteAddress", "materials", "sendAsPlainText", "fromCaller", "ccCaller",
                "deliveryRequiredAt", "senderPhone", "recipientNames",
            ),
            data.keys,
        )
        assertEquals("order", data["requestType"]!!.jsonPrimitive.content)
        assertEquals("j1", data["jobId"]!!.jsonPrimitive.content)
        assertEquals(delivery, data["deliveryRequiredAt"]!!.jsonPrimitive.content)
        assertEquals("07700 900999", data["senderPhone"]!!.jsonPrimitive.content)
        // Known issue #1596: everybody in `to`, a saved contact and a typed address alike, by their own name.
        assertEquals(mapOf("sam@supplies.test" to "Sam", "one@other.test" to "One Off"), data["recipientNames"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content })
        val (pipe, box) = data["materials"]!!.jsonArray.map { it.jsonObject }
        // The reader's own fields, as iOS `materialLines` sends them; no key for a missing brand, code or notes.
        assertEquals(setOf("material", "quantity", "unit", "brand", "productCode", "orderUnit"), pipe.keys)
        assertEquals("N/A", pipe["brand"]!!.jsonPrimitive.content)
        assertEquals(setOf("material", "quantity", "unit", "notes", "orderUnit"), box.keys)
        assertEquals("Grey", box["notes"]!!.jsonPrimitive.content)
    }

    /** The typed address's name put right. */
    private fun renamed() = input().let { it.copy(recipients = it.recipients.map { to -> if (to.name == "One Off") to.copy(name = "Ana") else to }) }

    /** Each email that left: its request id and whom the typed address's greets. */
    private fun greeted(sent: List<MaterialEmailRequest>) = sent.map { it.requestId to it.names["one@other.test"] }

    /**
     * An order that may have gone goes again word for word, whatever name was put right since: with other names the supplier
     * could get it twice. Once it is confirmed, the next order has the new name.
     */
    @Test fun aNamePutRightAfterAnUnconfirmedSendIsStillTheSameEmail() = runTest {
        val transport = FakeTransport(MaterialEmailAnswer.Unconfirmed, MaterialEmailAnswer.StillSending, sentAnswer)
        val s = sender(engine(more = listOf(unconfirmedWords)), FakeSink(), transport)
        assertTrue(s.send(session, input()) is MaterialSendResult.Unconfirmed)
        repeat(2) { assertTrue(s.send(session, renamed()) is MaterialSendResult.Sent) }
        val (again, next) = greeted(transport.sent).let { it.dropLast(1) to it.last() }
        assertEquals(List(3) { "r1" to "One Off" }, again)
        assertEquals("a new order, with its own request id", "Ana" to true, next.second to (next.first != "r1"))
    }

    /** The same while the first press is still on its way. One that was refused has not gone, so the next takes the new name. */
    @Test fun onlyAnEmailThatMayHaveGoneKeepsItsNames() = runTest {
        val held = HeldTransport(presses = 2)
        val s = sender(engine(), FakeSink(), held)
        listOf(input(), renamed()).map { pressed -> async { s.send(session, pressed) } }.awaitAll()
        assertEquals(List(2) { "r1" to "One Off" }, greeted(held.sent))

        val refused = FakeTransport(MaterialEmailAnswer.Refused(503, "busy"), sentAnswer)
        ids = 0
        val t = sender(engine(), FakeSink(), refused)
        for (pressed in listOf(input(), renamed())) t.send(session, pressed)
        assertEquals(listOf("r1" to "One Off", "r1" to "Ana"), greeted(refused.sent))
    }

    /** Pressed again while the first order's records are still being written: the same email, so with the same names. */
    @Test fun aNamePutRightWhileTheOrderIsRecordedIsStillTheSameEmail() = runTest {
        val transport = FakeTransport(sentAnswer)
        val sink = FakeSink().apply { answerAtOnce = null }
        val s = sender(engine(), sink, transport)
        val first = async { s.send(session, input()) }
        testScheduler.runCurrent()
        assertFalse("its records are not written yet", first.isCompleted)
        val second = async { s.send(session, renamed()) }
        testScheduler.runCurrent()
        assertEquals(List(2) { "r1" to "One Off" }, greeted(transport.sent))
        listOf(first, second).awaitAll()
    }

    /** Two contacts with one address get one email: greeted by the first one's name, as on web. An address nobody is sent to is not named. */
    @Test fun oneAddressIsGreetedByItsFirstName() = runTest {
        val twice = input().let { it.copy(recipients = it.recipients + MaterialSendRecipient("Sam's twin", "SAM@supplies.test", null)) }
        val check = Json.parseToJsonElement("""{"ok":true,"saved":["sam@supplies.test"],"typed":[],"self":true}""")
        val rules = canned["calls"]!!.jsonArray.map { it.jsonObject }.filter { it["function"]!!.jsonPrimitive.content != "materialOrderRecipientCheck" } + JsonObject(mapOf(
            "function" to JsonPrimitive("materialOrderRecipientCheck"), "answer" to check,
            "args" to JsonArray(listOf(JsonObject(mapOf(
                "recipients" to JsonArray(twice.recipients.map { JsonPrimitive(it.email) }), "savedContactEmails" to JsonArray(saved.map(::JsonPrimitive)), "senderEmail" to JsonPrimitive(session.email),
            )))),
        )) + key("SAM@supplies.test") + recordWith { row ->
            mapOf("recipients" to JsonArray(row["recipients"]!!.jsonArray + JsonObject(mapOf(
                "name" to JsonPrimitive("Sam's twin"), "email" to JsonPrimitive("SAM@supplies.test"), "wholesalerName" to JsonNull,
            ))))
        }
        val transport = FakeTransport(sentAnswer)
        val engine = Canned(rules + recipientKeys)
        sender(engine, FakeSink(), transport).send(session, twice)
        assertEquals(engine.missed.toString(), mapOf("sam@supplies.test" to "Sam"), transport.sent.singleOrNull()?.names)
    }

    private val oneRefused = MaterialEmailAnswer.Sent(sentCount = 1, failed = listOf("one@other.test"), deduped = false)

    private fun recordOf(sink: FakeSink) = sink.written.filter { "/materialSendRecords/" in it.first }

    private fun statusesOf(sink: FakeSink) = sink.written.filter { "/materials/" in it.first }.map { it.second["status"] }

    /** `materialRecipientEmailKey` of each address: trimmed, lower case (`MaterialRequestRulesTest` asks the real one). */
    private fun key(email: String) =
        JsonObject(mapOf("function" to JsonPrimitive("materialRecipientEmailKey"), "args" to JsonArray(listOf(JsonPrimitive(email))), "answer" to JsonPrimitive(email.lowercase())))

    /** The two people an order goes to, as they were typed. */
    private val recipientKeys = listOf("sam@supplies.test", "One@Other.test").map(::key)

    /** And the address the service names as refused. */
    private val keys = listOf(key("one@other.test"))

    /** The canned record of this order as [change] has it, in what is asked and in the answer; every other field as canned. */
    private fun recordWith(change: (JsonObject) -> Map<String, JsonElement>): JsonObject {
        val call = canned["calls"]!!.jsonArray.map { it.jsonObject }.first { it["function"]!!.jsonPrimitive.content == "materialSendRecordCreateDocument" }
        val answer = call["answer"]!!.jsonObject
        fun JsonObject.changed() = JsonObject(this + change(this))
        return JsonObject(call + mapOf(
            "args" to JsonArray(listOf(call["args"]!!.jsonArray.single().jsonObject.changed())),
            "answer" to JsonObject(answer + ("set" to answer["set"]!!.jsonObject.changed())),
        ))
    }

    /** That record without its second recipient. */
    private fun recordWithoutTheSecond() = recordWith { mapOf("recipients" to JsonArray(it["recipients"]!!.jsonArray.take(1))) }

    /** That record of the email after another one (its own id), and with the second recipient's name put right ([renamed]). */
    private val otherRecords: List<JsonObject> = (1..9).flatMap { id ->
        listOf("One Off", "Ana").map { name ->
            recordWith { row ->
                val (first, second) = row["recipients"]!!.jsonArray.map { it.jsonObject }
                mapOf("id" to JsonPrimitive("r$id"), "recipients" to JsonArray(listOf(first, JsonObject(second + ("name" to JsonPrimitive(name))))))
            }
        }
    }

    /**
     * Web `MaterialsSendListSheet.proceedSend` (owner decisions 3 Nov and 26 Dec): the address is named, the lines move on
     * and the record, which the job's history and a wholesaler's last order read, leaves that address out and nothing else.
     */
    @Test fun anAddressTheServiceRefusedIsNamedToTheSenderAndLeftOutOfTheRecord() = runTest {
        val engine = engine(more = keys + recordWithoutTheSecond())
        val sink = FakeSink()
        val result = sender(engine, sink, FakeTransport(oneRefused)).send(session, input())
        assertEquals(engine.missed.toString(), MaterialSendResult.Sent(recipientCount = 1, itemCount = 2, refused = listOf("one@other.test")), result)
        val record = recordOf(sink).single().second
        assertEquals(listOf("sam@supplies.test"), (record["recipients"] as List<*>).map { (it as Map<*, *>)["email"] })
        ids = 0
        val whole = FakeSink().also { sender(engine(), it, FakeTransport(sentAnswer)).send(session, input()) }
        assertEquals((recordOf(whole).single().second - "recipients").keys, (record - "recipients").keys)
        assertEquals(recordOf(whole).single().second["lines"], record["lines"])
        assertEquals(listOf<Any?>("ordered", "ordered"), statusesOf(sink))
    }

    /** An answer that names everybody as refused leaves nobody to record. */
    @Test fun withEverybodyNamedAsRefusedNoRecordIsWritten() = runTest {
        val sink = FakeSink()
        val all = MaterialEmailAnswer.Sent(sentCount = 1, failed = listOf("sam@supplies.test", "one@other.test"), deduped = false)
        sender(engine(more = keys), sink, FakeTransport(all)).send(session, input())
        assertTrue(recordOf(sink).isEmpty())
    }

    /** Who was refused cannot be told apart without the rulebook: no record that may name them. */
    @Test fun withoutTheRulebooksAnswerForARefusedAddressNoRecordIsWritten() = runTest {
        val sink = FakeSink()
        sender(engine(), sink, FakeTransport(oneRefused)).send(session, input())
        assertTrue(recordOf(sink).isEmpty())
    }

    @Test fun withNoneRefusedNobodyIsNamed() = runTest {
        val sink = FakeSink()
        assertEquals(MaterialSendResult.Sent(2, 2, refused = emptyList()), sender(engine(), sink, FakeTransport(sentAnswer)).send(session, input()))
        val recipients = recordOf(sink).single().second["recipients"] as List<*>
        assertEquals(listOf("sam@supplies.test", "One@Other.test"), recipients.map { (it as Map<*, *>)["email"] })
    }

    /** The function answers 502 when the service took none of them (`functions/email/handler.js`). */
    @Test fun withEveryAddressRefusedNothingIsRecordedAndNoLineChanges() = runTest {
        val answer = MaterialRequestEmailPayload.answer(
            502, """{"sent":false,"error":"The email provider did not accept the message: bad address","failed":["sam@supplies.test","one@other.test"]}""",
        )
        val sink = FakeSink()
        assertEquals(
            MaterialSendResult.EmailRefused("The email provider did not accept the message: bad address"),
            sender(engine(), sink, FakeTransport(answer)).send(session, input()),
        )
        assertTrue(sink.written.isEmpty())
    }

    /** The release app writes these lines to the phone's log too (launch check 5.4). */
    @Test fun theLogHoldsNoAddressIdOrServerMessage() = runTest {
        val logged = mutableListOf<String>()
        val sink = FakeSink().apply { answerAtOnce = Result.failure(IllegalStateException("No document at organizations/org1/materials/m1")) }
        sender(engine(more = keys + recordWithoutTheSecond()), sink, FakeTransport(oneRefused)) { logged += it }.send(session, input())
        val falling = engine()
        val silencing = object : MaterialEmailTransport {
            override suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer {
                falling.silent = setOf("materialRecipientEmailKey")
                return oneRefused
            }
        }
        sender(falling, FakeSink(), silencing) { logged += it }.send(session, input())
        assertTrue(logged.toString(), "materials/send: addresses refused: 1" in logged)
        assertTrue("a write that failed is still logged: $logged", logged.any { "was not written" in it })
        assertTrue("so is a record the rules gave no answer for: $logged", logged.any { "no rulebook answer" in it })
        val ids = lines.map { it["id"]!!.jsonPrimitive.content }
        val personal = listOf("@", "org1", "organizations/", "No document", "r1") + ids
        assertEquals(emptyList<String>(), logged.filter { line -> personal.any { it in line } })
    }

    @Test fun aQuoteLeavesTheDeliveryOutAsTheRulebookSays() = runTest {
        val engine = engine()
        val transport = FakeTransport(sentAnswer)
        sender(engine, FakeSink(), transport).send(session, input(type = "quote"))
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        assertNull(transport.sent.single().deliveryRequiredAt)
        assertFalse(MaterialRequestEmailPayload.data(transport.sent.single()).containsKey("deliveryRequiredAt"))
    }

    @Test fun afterASendEachLineGetsTheRulebooksStatusAndTheRecordIsWritten() = runTest {
        val engine = engine()
        val sink = FakeSink()
        sender(engine, sink, FakeTransport(sentAnswer)).send(session, input())
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        val updates = sink.written.filter { (path, _) -> path.contains("/materials/") }
        assertEquals(listOf("organizations/org1/materials/m1", "organizations/org1/materials/m2"), updates.map { it.first })
        val stamped = mapOf("lastSentAt" to "TIMESTAMP($now)", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")
        assertEquals(mapOf("status" to "ordered", "lastSentRequestType" to "Order") + stamped, updates[0].second)
        assertEquals(mapOf("status" to "ordered", "lastSentRequestType" to "Order") + stamped, updates[1].second)

        val (path, record, merge) = sink.sets.single()
        assertEquals("organizations/org1/materialSendRecords/r1", path)
        assertFalse("a new record is written whole", merge)
        assertEquals("Order", record["requestType"])
        assertEquals("j1", record["projectId"])
        assertEquals("Ada Admin", record["sentBy"])
        assertEquals("TIMESTAMP($now)", record["sentAt"])
        assertEquals("TIMESTAMP(1796860800000)", record["materialsDate"])
        assertEquals("TIMESTAMP(${Instant.parse(delivery).toEpochMilli()})", record["deliveryRequiredAt"])
        assertEquals(
            listOf(
                mapOf("name" to "Sam", "email" to "sam@supplies.test", "wholesalerName" to "TEST-Supplies"),
                mapOf("name" to "One Off", "email" to "One@Other.test"),
            ),
            record["recipients"],
        )
        @Suppress("UNCHECKED_CAST")
        val recordLines = record["lines"] as List<Map<String, Any?>>
        assertEquals(listOf("2no lengths", "10no"), recordLines.map { it["quantityText"] })
        assertEquals("u1", record["updatedBy"])
        assertEquals("android", record["updatedFrom"])
    }

    /**
     * A server that answers each write by itself: [refuses] gives the code it refuses a write of these documents with, null when
     * it takes it. Not [answering], it keeps every answer until [answerNow]; the ones to a write of [slow] in any case.
     */
    private class Server(private var answering: Boolean = true, private val slow: String? = null, private val refuses: (List<String>) -> String? = { null }) : WriteSink by FakeSink() {
        /** The documents of each write handed over, in order, and of those the server took. */
        val handed = mutableListOf<List<String>>()
        val taken = mutableListOf<String>()
        private val waiting = mutableListOf<() -> Unit>()

        private fun write(paths: List<String>, onComplete: (Throwable?) -> Unit) {
            handed += paths
            val answer = {
                val code = refuses(paths)
                if (code == null) taken += paths
                onComplete(code?.let { Refusal(it) })
            }
            if (answering && slow !in paths) answer() else waiting += answer
        }

        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = write(listOf(path), onComplete)
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = write(listOf(path), onComplete)
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = write(ops.map { it.path }, onComplete)

        fun answerNow() {
            answering = true
            waiting.toList().also { waiting.clear() }.forEach { it() }
        }
    }

    private val record = "organizations/org1/materialSendRecords/r1"
    private fun line(id: String) = "organizations/org1/materials/$id"

    /** How the rulebook reads a refusal (`editOfMissingDocumentIsRefused`): "not-found" is a document that is gone. */
    private val readsRefusals = listOf(true, false).flatMap { create -> listOf("not-found", "permission-denied").map { create to it } }.map { (create, code) ->
        JsonObject(mapOf(
            "function" to JsonPrimitive("editOfMissingDocumentIsRefused"), "answer" to JsonPrimitive(!create && code == "not-found"),
            "args" to JsonArray(listOf(JsonObject(mapOf("isCreate" to JsonPrimitive(create), "exists" to JsonNull, "code" to JsonPrimitive(code))))),
        ))
    } + JsonObject(mapOf("function" to JsonPrimitive("EDIT_OF_MISSING_DOCUMENT_MESSAGE"), "args" to JsonArray(emptyList()), "answer" to JsonPrimitive("Deleted on another device.")))

    /**
     * The email went and the signal dropped: all of it is with Firestore at once, the record first, so it goes out later even if
     * the app is closed now, and the page waits once. Failed before: 40 waits one after the other, and the record after them.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aLongOrderIsHandedOverAtOnceAndWaitedForOnce() = runTest {
        for (count in listOf(40, 501)) {
            ids = 0
            val many = List(count) { i -> JsonObject(lines[i % 2] + ("id" to JsonPrimitive("m$i"))) }
            val manysRecord = recordWith { row ->
                val two = row["lines"]!!.jsonArray.map { it.jsonObject }
                mapOf("lines" to JsonArray(List(count) { i -> JsonObject(two[i % 2] + ("materialId" to JsonPrimitive("m$i"))) }))
            }
            val engine = engine(more = listOf(manysRecord))
            val server = Server(answering = false)
            val started = currentTime
            val sending = async { sender(engine, server, FakeTransport(sentAnswer)).send(session, input().copy(lines = many)) }
            testScheduler.runCurrent()
            assertEquals(engine.missed.toString(), listOf(record) + many.map { line(it["id"]!!.jsonPrimitive.content) }, server.handed.flatten())
            assertEquals("each on its own, so that none is refused with another", List(1 + count) { 1 }, server.handed.map { it.size })
            assertEquals("held by Firestore is not refused", MaterialSendResult.Sent(2, count), sending.await())
            assertEquals("one wait", 1_000, currentTime - started)
        }
    }

    /** The email has gone all the same, and what was not refused is stored. Failed before: only a line in the phone's log. */
    @Test fun whatTheServerRefusesIsSaidBesideSent() = runTest {
        for ((refused, stored) in listOf("/" to emptyList<String>(), record to listOf(line("m1"), line("m2")), "/materials/" to listOf(record), line("m1") to listOf(record, line("m2")))) {
            ids = 0
            val server = Server { paths -> "permission-denied".takeIf { paths.any { refused in it } } }
            val result = sender(engine(more = readsRefusals), server, FakeTransport(sentAnswer)).send(session, input())
            assertEquals(refused, MaterialSendResult.Sent(2, 2, recorded = false), result)
            assertEquals(refused, stored, server.taken)
        }
    }

    /**
     * Known issue #1746: the app is closed while an order waits for a signal, and somebody deletes one of its lines before that goes
     * out. Nobody is there to send anything again. Failed before: the lines were one batch, and all of them stayed "Draft".
     */
    @Test fun aLineDeletedWhileTheAppIsClosedTakesNothingWithIt() = runTest {
        var gone = false
        val server = Server(answering = false) { paths -> "not-found".takeIf { gone && line("m1") in paths } }
        val engine = engine(more = readsRefusals)
        val closed = CoroutineScope(coroutineContext + Job()).also { it.cancel() }
        val s = MaterialRequestSender(
            engine, FirestoreWriter(engine, server, PendingWrites(), waitMillis = 1_000), FakeTransport(sentAnswer), MutableStateFlow(true),
            newId = { "r1" }, nowMs = { now }, later = closed,
        )
        assertEquals("held on this phone", MaterialSendResult.Sent(2, 2), s.send(session, input()))
        gone = true
        server.answerNow()
        assertEquals("each handed over once", listOf(listOf(record), listOf(line("m1")), listOf(line("m2"))), server.handed)
        assertEquals(listOf(record, line("m2")), server.taken)
    }

    /** Somebody deleted a line of the list while the email went: the record and the other lines are stored all the same. */
    @Test fun aLineDeletedMeanwhileTakesNothingWithIt() = runTest {
        val server = Server { paths -> "not-found".takeIf { line("m1") in paths } }
        val result = sender(engine(more = readsRefusals), server, FakeTransport(sentAnswer)).send(session, input())
        assertEquals("it has no status to change", MaterialSendResult.Sent(2, 2), result)
        assertEquals(listOf(record, line("m2")), server.taken)
    }

    /** The same answers once the page has stopped waiting: a line that is gone takes nothing with it, and a real refusal is told, once for all the lines. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aRefusalAfterTheWaitIsToldToo() = runTest {
        for ((refused, code, told) in listOf(Triple(line("m1"), "not-found", 0), Triple(line("m1"), "permission-denied", 1), Triple("/materials/", "permission-denied", 1))) {
            ids = 0
            val late = mutableListOf<MaterialSendInput>()
            val server = Server(answering = false) { paths -> code.takeIf { paths.any { refused in it } } }
            val engine = engine(more = readsRefusals)
            val s = MaterialRequestSender(
                engine, FirestoreWriter(engine, server, PendingWrites(), waitMillis = 1_000), FakeTransport(sentAnswer), MutableStateFlow(true),
                newId = { "r1" }, nowMs = { now }, lateRefused = { _, input -> late += input }, later = CoroutineScope(coroutineContext),
            )
            assertEquals(code, MaterialSendResult.Sent(2, 2), s.send(session, input()))
            assertTrue(code, late.isEmpty())
            server.answerNow()
            testScheduler.runCurrent()
            assertEquals("$refused $code", listOf(record, line("m1"), line("m2")).filterNot { refused in it }, server.taken)
            assertEquals("$refused $code", List(told) { input() }, late)
        }
    }

    /**
     * One part of a send refused in time and another only after the wait: the page has said it beside "sent" by then. Failed before:
     * the same was said over the app as well.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun whatThePageHasSaidIsNotSaidOverTheAppToo() = runTest {
        for (slow in listOf(line("m2"), record)) {
            var late = 0
            val server = Server(slow = slow) { "permission-denied" }
            val engine = engine(more = readsRefusals)
            val s = MaterialRequestSender(
                engine, FirestoreWriter(engine, server, PendingWrites(), waitMillis = 1_000), FakeTransport(sentAnswer), MutableStateFlow(true),
                newId = { "r1" }, nowMs = { now }, lateRefused = { _, _ -> late++ }, later = CoroutineScope(coroutineContext),
            )
            assertEquals(slow, MaterialSendResult.Sent(2, 2, recorded = false), s.send(session, input()))
            server.answerNow()
            testScheduler.runCurrent()
            assertEquals(slow, 0, late)
        }
    }

    /** Something unexpected while a late refusal is dealt with is logged, by its kind only. Failed before: it ended the app. */
    @Test fun aSurpriseInALateAnswerIsLogged() = runTest {
        val logged = CompletableDeferred<String>()
        val server = Server(answering = false) { "permission-denied" }
        val engine = engine(more = readsRefusals)
        val s = MaterialRequestSender(
            engine, FirestoreWriter(engine, server, PendingWrites(), waitMillis = 1_000), FakeTransport(sentAnswer), MutableStateFlow(true),
            newId = { "r1" }, nowMs = { now }, log = { if ("late answer" in it) logged.complete(it) }, lateRefused = { _, _ -> error("organizations/org1") },
        )
        s.send(session, input())
        server.answerNow()
        assertEquals("materials/send: a late answer was not dealt with: IllegalStateException", logged.await())
    }

    /** Which stored fields are moments is the rulebook's answer (P404): one it does not name is stored as it came. */
    @Test fun onlyTheFieldsTheRulebookNamesAreStoredAsTimestamps() = runTest {
        val calls = canned["calls"]!!.jsonArray.map { it.jsonObject }.map { call ->
            val answer = call["answer"] as? JsonObject
            if (answer == null || "timestampFields" !in answer) return@map call
            JsonObject(call + ("answer" to JsonObject(answer + ("timestampFields" to JsonArray(listOf(JsonPrimitive("materialsDate")))))))
        }
        val sink = FakeSink()
        sender(Canned(calls + recipientKeys), sink, FakeTransport(sentAnswer)).send(session, input())
        val line = sink.written.first { (path, _) -> path.contains("/materials/") }.second
        assertFalse("$line", "TIMESTAMP" in line["lastSentAt"].toString())
        val record = sink.sets.single().second
        assertFalse("$record", "TIMESTAMP" in record["sentAt"].toString())
        assertEquals("TIMESTAMP(1796860800000)", record["materialsDate"])
    }

    @Test fun aQuoteOfAnOrderedLineKeepsItOrdered() = runTest {
        val engine = engine()
        val sink = FakeSink()
        sender(engine, sink, FakeTransport(sentAnswer)).send(session, input(type = "quote"))
        val updates = sink.written.filter { (path, _) -> path.contains("/materials/") }.map { it.second["status"] to it.second["lastSentRequestType"] }
        assertEquals(listOf("sentForQuote" to "Quote", "ordered" to "Quote"), updates)
        assertFalse("a quote record has no delivery", sink.sets.single().second.containsKey("deliveryRequiredAt"))
    }

    @Test fun someoneTheRulebookRefusesSendsNothing() = runTest {
        val sink = FakeSink()
        val transport = FakeTransport(sentAnswer)
        val result = sender(engine(), sink, transport).send(operative, input())
        assertEquals(MaterialSendResult.Refused("Only admins and managers can send quotes and orders."), result)
        assertTrue(transport.sent.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineNothingIsSentOrQueued() = runTest {
        val sink = FakeSink()
        val transport = FakeTransport(sentAnswer)
        val result = sender(engine(), sink, transport, online = false).send(session, input())
        assertEquals(MaterialSendResult.OnlineOnly("Connect to the internet to change this"), result)
        assertTrue(transport.sent.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun tooManyTypedAddressesIsTheRulebooksRefusal() = runTest {
        val transport = FakeTransport(sentAnswer)
        val result = sender(engine(), FakeSink(), transport).send(session, input(typed = listOf("a@x.test", "b@x.test", "c@x.test", "d@x.test")))
        assertEquals(
            MaterialSendResult.Refused("Add at most 3 email addresses that are not saved on a wholesaler. Save a regular supplier as a wholesaler contact."),
            result,
        )
        assertTrue(transport.sent.isEmpty())
    }

    /** iOS `beginSend`'s first checks, asked before the one-wholesaler check and the review: the same answers as [MaterialRequestSender.send]'s, and nothing goes. */
    @Test fun theCheckGivesSendsRefusalsAndSendsNothing() = runTest {
        val sink = FakeSink()
        val transport = FakeTransport(sentAnswer)
        val s = sender(engine(), sink, transport)
        assertEquals(null, s.check(session, input()))
        assertEquals(MaterialSendResult.Refused("Only admins and managers can send quotes and orders."), s.check(operative, input()))
        assertEquals(
            MaterialSendResult.Refused("Add at most 3 email addresses that are not saved on a wholesaler. Save a regular supplier as a wholesaler contact."),
            s.check(session, input(typed = listOf("a@x.test", "b@x.test", "c@x.test", "d@x.test"))),
        )
        assertEquals(MaterialSendResult.OnlineOnly("Connect to the internet to change this"), sender(engine(), sink, transport, online = false).check(session, input()))
        assertEquals(MaterialSendResult.RulesUnavailable, sender(engine(setOf("materialOrderRecipientCheck")), sink, transport).check(session, input()))
        assertTrue(transport.sent.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noRulebookAnswerSendsNothing() = runTest {
        for (fn in listOf("canSendMaterialOrders", "offlineAvailability", "materialOrderRecipientCheck", "materialOrderIncludesDeliveryRequired", "materialSendLineQuantityFields", "personSignatureName", "materialRecipientEmailKey",
            // What is stored once it has gone. Failed before: the email went, and the order was in no history.
            "organizationDayStartMs", "syncWriteAllowed", "writeMetadataFields", "materialSendStatusUpdate", "materialSendRecordCreateDocument",
        )) {
            val transport = FakeTransport(sentAnswer)
            val sink = FakeSink()
            assertEquals(fn, MaterialSendResult.RulesUnavailable, sender(engine(setOf(fn)), sink, transport).send(session, input()))
            assertTrue(fn, transport.sent.isEmpty())
            assertTrue(fn, sink.written.isEmpty())
        }
    }

    /** The rules answer until the email goes and not after it. Failed before: sent, with the lines as they were and no record. */
    @Test fun anOrderTheRulesFallSilentAfterIsStillRecorded() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val transport = object : MaterialEmailTransport {
            override suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer {
                engine.silent = setOf("materialSendStatusUpdate", "materialSendRecordCreateDocument", "organizationDayStartMs", "materialRecipientEmailKey")
                return sentAnswer
            }
        }
        assertEquals(MaterialSendResult.Sent(2, 2), sender(engine, sink, transport).send(session, input()))
        assertEquals(listOf<Any?>("ordered", "ordered"), statusesOf(sink))
        val (path, record) = recordOf(sink).single()
        assertEquals("organizations/org1/materialSendRecords/r1", path)
        ids = 0
        val whole = FakeSink().also { sender(engine(), it, FakeTransport(sentAnswer)).send(session, input()) }
        assertEquals("the same record", recordOf(whole).single().second, record)
    }

    /**
     * The same with the engine gone for good and "Couldn't load the rules" over the app: only what the page asks waits for "Try again"
     * ([RulesWaitedFor]). Failed before: the send waited too, so with the app closed there the order was in no history.
     */
    @Test fun anOrderTheRulesAreLostAfterIsRecordedWithoutWaitingForThem() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val transport = object : MaterialEmailTransport {
            override suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer {
                engine.silent = engine.all
                return sentAnswer
            }
        }
        val s = MaterialRequestSender(
            engine, FirestoreWriter(engine(), sink, PendingWrites(), waitMillis = 1_000), transport, MutableStateFlow(true),
            newId = { "r1" }, nowMs = { now }, pages = RulesWaitedFor(engine, { "u1" }, MutableStateFlow("u1")),
        )
        // On its own: what follows the email cannot be stopped, so a send that waits would keep this test waiting with it.
        val sent = CoroutineScope(UnconfinedTestDispatcher(testScheduler)).async { s.send(session, input()) }
        testScheduler.advanceUntilIdle()
        assertTrue("the send waits for the rules", sent.isCompleted)
        assertEquals(MaterialSendResult.Sent(2, 2), sent.await())
        assertEquals(listOf<Any?>("ordered", "ordered"), statusesOf(sink))
        assertEquals("organizations/org1/materialSendRecords/r1", recordOf(sink).single().first)
        val asked = async { s.maySend(session) }
        testScheduler.advanceUntilIdle()
        assertFalse("the page's own question waits", asked.isCompleted)
        asked.cancel()
    }

    /** Nothing went for want of the rules: pressed again it goes, and the order after that is a new email. */
    @Test fun aPressTheRulesDidNotAnswerLeavesNothingBehind() = runTest {
        val engine = engine(silent = setOf("materialSendRecordCreateDocument"))
        val transport = FakeTransport(sentAnswer)
        val s = sender(engine, FakeSink(), transport)
        assertEquals(MaterialSendResult.RulesUnavailable, s.send(session, input()))
        engine.silent = emptySet()
        repeat(2) { assertEquals(MaterialSendResult.Sent(2, 2), s.send(session, input())) }
        assertEquals("two emails", 2, transport.sent.map { it.requestId }.toSet().size)
    }

    @Test fun anUnconfirmedEmailKeepsItsRequestIdForSendAgain() = runTest {
        val sink = FakeSink()
        val transport = FakeTransport(MaterialEmailAnswer.Unconfirmed, MaterialEmailAnswer.Unconfirmed, sentAnswer, sentAnswer)
        val s = sender(engine(more = listOf(unconfirmedWords)), sink, transport)
        assertEquals("tried once more by itself, then said in the rulebook's words", MaterialSendResult.Unconfirmed("It may already have been sent."), s.send(session, input()))
        assertEquals(2, transport.sent.size)
        assertTrue("nothing is recorded until it is confirmed", sink.written.isEmpty())
        assertEquals(MaterialSendResult.Sent(2, 2), s.send(session, input()))
        // The same email again: the first press's id, so the function answers from that send (iOS `MaterialRequestRetryIds`).
        assertEquals(List(3) { transport.sent[0].requestId }, transport.sent.map { it.requestId })
        // Confirmed: the next press is a new email with a new id.
        s.send(session, input())
        assertNotEquals(transport.sent[2].requestId, transport.sent[3].requestId)
    }

    /** Somebody else signed in before the second try, or there was no connection for it: the first may have gone, so it is not "not sent". */
    @Test fun anUnconfirmedEmailStaysSoWhenTheSecondTryDoesNotGo() = runTest {
        // Without a connection the rulebook has it tried once more (`materialSendRetryStep`).
        for ((second, tries) in listOf(MaterialEmailAnswer.NotSignedIn to 2, MaterialEmailAnswer.NoConnection to 3)) {
            val transport = FakeTransport(MaterialEmailAnswer.Unconfirmed, second)
            val s = sender(engine(more = listOf(unconfirmedWords)), FakeSink(), transport)
            assertEquals("$second", MaterialSendResult.Unconfirmed("It may already have been sent."), s.send(session, input()))
            assertEquals("$second", tries, transport.sent.size)
        }
        assertEquals("nothing went before it", MaterialSendResult.NotSignedIn, sender(engine(), FakeSink(), FakeTransport(MaterialEmailAnswer.NotSignedIn)).send(session, input()))
    }

    /** Holds every send until [presses] of them are on their way; then each one is sent. */
    private inner class HeldTransport(private val presses: Int) : MaterialEmailTransport {
        private val all = CompletableDeferred<Unit>()
        val sent = mutableListOf<MaterialEmailRequest>()
        override suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer {
            sent += request
            if (sent.size == presses) all.complete(Unit)
            all.await()
            return sentAnswer
        }
    }

    /**
     * Quote or Order pressed, the page left, opened again and pressed again while the first email is on its way: the
     * function sends it once, and it has one record (known issue #1260). Pressed once more after that, it is a new email.
     */
    @Test fun theSameEmailPressedAgainWhileItIsSentIsOneRecord() = runTest {
        val transport = HeldTransport(presses = 2)
        val sent = transport.sent
        val engine = engine()
        val sink = FakeSink()
        val s = sender(engine, sink, transport)
        val presses = List(2) { async { s.send(session, input()) } }.awaitAll()
        assertEquals(engine.missed.toString(), List(2) { MaterialSendResult.Sent(2, 2) }, presses)
        assertEquals("one request id", listOf("r1", "r1"), sent.map { it.requestId })
        assertEquals("one record", setOf("organizations/org1/materialSendRecords/r1"), recordOf(sink).map { it.first }.toSet())
        s.send(session, input())
        assertNotEquals("r1", sent.last().requestId)
    }

    /**
     * Two days' lists of one job with the same materials, for the same delivery, ordered one after the other while the first
     * is on its way: two emails and two records, never "Order placed" with one email (known issue #1260). The first list read
     * again and pressed again, its lines marked as ordered meanwhile, is still the first email.
     */
    @Test fun theSameMaterialsOnAnotherDaysListAreAnotherEmail() = runTest {
        // The rulebook's canned record of the first list, as it is for the second: its own id, lines and day.
        val nextRecord = canned["calls"]!!.jsonArray
            .first { it.jsonObject["function"]!!.jsonPrimitive.content == "materialSendRecordCreateDocument" }.toString()
            .replace("\"r1\"", "\"r2\"").replace("\"m1\"", "\"n1\"").replace("\"m2\"", "\"n2\"").replace("1796860800000", "1796947200000")
        val nextStart = JsonObject(mapOf(
            "function" to JsonPrimitive("organizationDayStartMs"),
            "args" to JsonArray(listOf(JsonPrimitive("2026-12-11"), JsonPrimitive("Europe/London"))),
            "answer" to JsonPrimitive(1796947200000),
        ))
        val engine = engine(more = listOf(Json.parseToJsonElement(nextRecord).jsonObject, nextStart))
        val sink = FakeSink()
        val transport = HeldTransport(presses = 3)
        val s = sender(engine, sink, transport)
        val next = input().copy(dayKey = "2026-12-11", lines = lines.mapIndexed { i, line ->
            JsonObject(line + mapOf("id" to JsonPrimitive("n${i + 1}"), "dayKey" to JsonPrimitive("2026-12-11")))
        })
        val readAgain = input().copy(lines = lines.map { JsonObject(it + mapOf("status" to JsonPrimitive("ordered"), "lastSentAtMs" to JsonPrimitive(now))) })
        val presses = listOf(input(), next, readAgain).map { pressed -> async { s.send(session, pressed) } }.awaitAll()
        assertEquals(engine.missed.toString(), List(3) { MaterialSendResult.Sent(2, 2) }, presses)
        assertEquals(emptyList<String>(), engine.missed)
        assertEquals("a request id for each list", listOf("r1", "r2", "r1"), transport.sent.map { it.requestId })
        assertEquals(
            "a record for each list, on its own day",
            mapOf(
                "organizations/org1/materialSendRecords/r1" to "TIMESTAMP(1796860800000)",
                "organizations/org1/materialSendRecords/r2" to "TIMESTAMP(1796947200000)",
            ),
            recordOf(sink).associate { (path, record) -> path to record["materialsDate"] },
        )
    }

    /**
     * Two presses of one email: the first is sent and recorded while the second is still waiting, and then the second is not
     * confirmed. Send again is still the same email, as its words promise, so the supplier never gets it twice.
     */
    @Test fun aSecondPressThatIsNotConfirmedKeepsTheFirstOnesRequestId() = runTest {
        for (second in listOf(MaterialEmailAnswer.Unconfirmed, MaterialEmailAnswer.StillSending, MaterialEmailAnswer.NoConnection)) {
            ids = 0
            val pressedAgain = CompletableDeferred<Unit>()
            val recorded = CompletableDeferred<Unit>()
            val sent = mutableListOf<MaterialEmailRequest>()
            var later: MaterialEmailAnswer = second
            val transport = object : MaterialEmailTransport {
                override suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer {
                    sent += request
                    if (sent.size == 1) {
                        pressedAgain.await()
                        return sentAnswer
                    }
                    pressedAgain.complete(Unit)
                    recorded.await()
                    return later
                }
            }
            val s = sender(engine(more = listOf(unconfirmedWords)), FakeSink(), transport)
            val first = async { s.send(session, input()) }
            val again = async { s.send(session, input()) }
            assertEquals("$second", MaterialSendResult.Sent(2, 2), first.await())
            recorded.complete(Unit)
            assertFalse("$second", again.await() is MaterialSendResult.Sent)
            later = sentAnswer
            assertEquals("$second", MaterialSendResult.Sent(2, 2), s.send(session, input()))
            assertEquals("$second", setOf("r1"), sent.map { it.requestId }.toSet())
            // Sent and recorded: the next press is a new email.
            s.send(session, input())
            assertNotEquals("$second", "r1", sent.last().requestId)
        }
    }

    /**
     * Pressed again while the first is on its way, and the rules give that press no answer: "try again" after the first was
     * sent is still that email, so the supplier gets one. The press after it is a new one.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aSecondPressTheRulesDidNotAnswerKeepsTheFirstOnesRequestId() = runTest {
        val pressedAgain = CompletableDeferred<Unit>()
        val transport = ScriptedTransport({ pressedAgain.await(); sentAnswer }, { sentAnswer })
        val engine = engine()
        val s = sender(engine, FakeSink(), transport)
        val first = async { s.send(session, input()) }
        testScheduler.runCurrent()
        assertEquals("the first is on its way", 1, transport.sent.size)
        engine.silent = setOf("materialSendRecordCreateDocument")
        assertEquals(MaterialSendResult.RulesUnavailable, s.send(session, input()))
        engine.silent = emptySet()
        pressedAgain.complete(Unit)
        assertEquals(MaterialSendResult.Sent(2, 2), first.await())
        assertEquals(MaterialSendResult.Sent(2, 2), s.send(session, input()))
        assertEquals(listOf("r1", "r1"), transport.sent.map { it.requestId })
        s.send(session, input())
        assertNotEquals("r1", transport.sent.last().requestId)
    }

    /** Each call is answered by the next of [answers], which may wait; the last one again when they run out. */
    private class ScriptedTransport(vararg answers: suspend () -> MaterialEmailAnswer) : MaterialEmailTransport {
        private val queue = answers.toMutableList()
        val sent = mutableListOf<MaterialEmailRequest>()
        override suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer {
            sent += request
            val answer = if (queue.size > 1) queue.removeAt(0) else queue.first()
            return answer()
        }
    }

    /** The other way round: the second press is not confirmed while the first one's statuses and record are still being written. */
    @Test fun aSecondPressThatEndsBeforeTheFirstIsRecordedKeepsItsRequestIdToo() = runTest {
        val pressedAgain = CompletableDeferred<Unit>()
        val transport = ScriptedTransport(
            { pressedAgain.await(); sentAnswer },
            { pressedAgain.complete(Unit); MaterialEmailAnswer.Unconfirmed },
            { MaterialEmailAnswer.Unconfirmed },
            { sentAnswer },
        )
        // No answer from the server: each write of the first press waits its second.
        val sink = FakeSink().apply { answerAtOnce = null }
        val s = sender(engine(more = listOf(unconfirmedWords)), sink, transport)
        val first = async { s.send(session, input()) }
        val again = async { s.send(session, input()) }
        assertEquals(MaterialSendResult.Unconfirmed("It may already have been sent."), again.await())
        assertTrue("the first is still being recorded", first.isActive)
        sink.answerAtOnce = Result.success(Unit)
        assertEquals(MaterialSendResult.Sent(2, 2), first.await())
        assertEquals("Send again", MaterialSendResult.Sent(2, 2), s.send(session, input()))
        assertEquals(List(4) { "r1" }, transport.sent.map { it.requestId })
        // Sent and recorded: the next press is a new email.
        s.send(session, input())
        assertNotEquals("r1", transport.sent.last().requestId)
    }

    /**
     * The first press gets no answer until the second has been sent and recorded. "Order placed" was the last word on that
     * email: the same lines ordered again on purpose are a new one, not "already sent" and nothing for the supplier.
     */
    @Test fun aFirstPressThatIsNotConfirmedAfterTheSecondWasSentKeepsNothing() = runTest {
        val secondSent = CompletableDeferred<Unit>()
        val transport = ScriptedTransport(
            { secondSent.await(); MaterialEmailAnswer.Unconfirmed },
            { sentAnswer },
            { MaterialEmailAnswer.Unconfirmed },
            { sentAnswer },
        )
        val s = sender(engine(more = listOf(unconfirmedWords)), FakeSink(), transport)
        val first = async { s.send(session, input()) }
        val again = async { s.send(session, input()) }
        assertEquals(MaterialSendResult.Sent(2, 2), again.await())
        secondSent.complete(Unit)
        assertEquals(MaterialSendResult.Unconfirmed("It may already have been sent."), first.await())
        assertEquals(List(3) { "r1" }, transport.sent.map { it.requestId })
        s.send(session, input())
        assertNotEquals("r1", transport.sent.last().requestId)
    }

    /** Pressed twice more while the first is on its way, and told that it is being sent: once the first is sent, the next order is a new email. */
    @Test fun pressesToldThatItIsBeingSentLeaveTheRequestIdToTheOneSendingIt() = runTest {
        val told = CompletableDeferred<Unit>()
        val transport = ScriptedTransport({ told.await(); sentAnswer }, { MaterialEmailAnswer.StillSending }, { MaterialEmailAnswer.StillSending }, { sentAnswer })
        val s = sender(engine(), FakeSink(), transport)
        val first = async { s.send(session, input()) }
        val others = List(2) { async { s.send(session, input()) } }.awaitAll()
        assertEquals(List(2) { MaterialSendResult.StillSending }, others)
        told.complete(Unit)
        assertEquals(MaterialSendResult.Sent(2, 2), first.await())
        assertEquals(List(3) { "r1" }, transport.sent.map { it.requestId })
        s.send(session, input())
        assertNotEquals("r1", transport.sent.last().requestId)
    }

    /** `materialSendRetryStep`: two tries more after a dropped connection (0.5 s, then 1.5 s), with one request id. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aDroppedConnectionIsTriedAgainByItself() = runTest {
        val engine = engine()
        val transport = FakeTransport(MaterialEmailAnswer.NoConnection, MaterialEmailAnswer.NoConnection, sentAnswer)
        assertEquals(engine.missed.toString(), MaterialSendResult.Sent(2, 2), sender(engine, FakeSink(), transport).send(session, input()))
        assertEquals(2_000, currentTime)
        assertEquals(1, transport.sent.map { it.requestId }.toSet().size)

        val dead = FakeTransport(MaterialEmailAnswer.NoConnection)
        val sink = FakeSink()
        assertEquals(MaterialSendResult.OnlineOnly("Connect to the internet to change this"), sender(engine(), sink, dead).send(session, input()))
        assertEquals("the press and two more", 3, dead.sent.size)
        assertTrue(sink.written.isEmpty())
    }

    /** A refusal, a send still going, and no answer about trying again: one call only. */
    @Test fun nothingElseIsTriedAgain() = runTest {
        for ((answer, silent) in listOf(
            MaterialEmailAnswer.Refused(403, "no") to emptySet(), MaterialEmailAnswer.StillSending to emptySet(),
            MaterialEmailAnswer.NoConnection to setOf("materialSendRetryStep"),
        )) {
            val transport = FakeTransport(answer)
            sender(engine(silent), FakeSink(), transport).send(session, input())
            assertEquals("$answer", 1, transport.sent.size)
        }
    }

    /**
     * The first try may have gone: the function answers 409 "already being sent" to the second as long as it remembers the first.
     * Failed before: "It will be checked again shortly", which nothing did, or "Email not sent".
     */
    @Test fun whateverTheSecondTrySaysTheFirstMayHaveGone() = runTest {
        for (second in listOf(MaterialEmailAnswer.StillSending, MaterialEmailAnswer.Refused(503, "busy"), MaterialEmailAnswer.NotConfigured, MaterialEmailAnswer.NotSignedIn)) {
            val transport = FakeTransport(MaterialEmailAnswer.Unconfirmed, second)
            val sink = FakeSink()
            val result = sender(engine(more = listOf(unconfirmedWords)), sink, transport).send(session, input())
            assertTrue("$second: $result", result is MaterialSendResult.Unconfirmed)
            assertEquals("$second", 2, transport.sent.size)
            assertTrue("$second", sink.written.isEmpty())
        }
    }

    /**
     * Send again a moment after a press that was not confirmed: the function still answers "already being sent", with nobody sending
     * it. Failed before: "It will be checked again shortly". The same email, until it is sent.
     */
    @Test fun sendAgainAfterAnUnconfirmedPressIsStillNotConfirmed() = runTest {
        val transport = FakeTransport(MaterialEmailAnswer.Unconfirmed, MaterialEmailAnswer.StillSending, MaterialEmailAnswer.StillSending, sentAnswer)
        val s = sender(engine(more = listOf(unconfirmedWords)), FakeSink(), transport)
        repeat(2) { assertTrue("press ${it + 1}", s.send(session, input()) is MaterialSendResult.Unconfirmed) }
        assertEquals(MaterialSendResult.Sent(2, 2), s.send(session, input()))
        assertEquals(List(4) { "r1" }, transport.sent.map { it.requestId })
    }

    /** `materialSendLineQuantityFields`: "50 m" goes in the email and the record, for m and mm only. */
    @Test fun whatIsInOneIsSentAsItsLengthToo() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val transport = FakeTransport(sentAnswer)
        val result = sender(engine, sink, transport).send(session, input().copy(lines = listOf(refs["drum"]!!.jsonObject)))
        assertEquals(engine.missed.toString(), MaterialSendResult.Sent(2, 1), result)
        val line = MaterialRequestEmailPayload.data(transport.sent.single())["materials"]!!.jsonArray.single().jsonObject
        assertEquals("50 m", line["lengthDisplay"]!!.jsonPrimitive.content)
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        @Suppress("UNCHECKED_CAST")
        assertEquals("50 m", (sink.sets.single().second["lines"] as List<Map<String, Any?>>).single()["lengthDisplay"])
    }

    /** No words from the rulebook: still "not confirmed" (the screen says it may have gone), never "the rules did not load", which reads as not sent. */
    @Test fun anUnconfirmedEmailWithoutTheRulebooksWordsIsStillUnconfirmed() = runTest {
        val transport = FakeTransport(MaterialEmailAnswer.Unconfirmed)
        assertEquals(MaterialSendResult.Unconfirmed(null), sender(engine(), FakeSink(), transport).send(session, input()))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aTransportThatNeverAnswersIsUnconfirmedAndKeepsItsRequestId() = runTest {
        // The send runs where nothing can cancel it, so it has its own limit: a transport that hangs (a token or the
        // call never coming back) counts as "not confirmed" after SEND_LIMIT_MS, never a spinner for ever (review of #297).
        val sink = FakeSink()
        val answered = FakeTransport(sentAnswer)
        var hung: MaterialEmailRequest? = null
        val transport = object : MaterialEmailTransport {
            override suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer {
                if (hung == null) {
                    hung = request
                    awaitCancellation()
                }
                return answered.send(request)
            }
        }
        val s = sender(engine(), sink, transport)
        val started = currentTime
        // The rulebook tries an unconfirmed send once more, 0.5 s later.
        assertEquals(MaterialSendResult.Sent(2, 2), s.send(session, input()))
        assertEquals(MaterialRequestSender.SEND_LIMIT_MS + 500, currentTime - started)
        assertEquals("Trying again reuses the request id, so the function never emails it twice", hung!!.requestId, answered.sent.single().requestId)
    }

    @Test fun theFunctionsAnswersReadAsIOSReadsThem() {
        assertEquals(MaterialEmailAnswer.Sent(2, listOf("x@y.test"), false),
            MaterialRequestEmailPayload.answer(200, """{"sentCount":2,"results":[{"id":"a"},{"id":"b"}],"failed":["x@y.test"]}"""))
        assertEquals(MaterialEmailAnswer.Sent(1, emptyList(), true), MaterialRequestEmailPayload.answer(200, """{"results":[{"id":"a"}],"deduped":true}"""))
        assertEquals(MaterialEmailAnswer.StillSending, MaterialRequestEmailPayload.answer(409, """{"inProgress":true}"""))
        assertEquals(MaterialEmailAnswer.Unconfirmed, MaterialRequestEmailPayload.answer(502, """{"unconfirmed":true}"""))
        assertEquals(
            MaterialEmailAnswer.Refused(409, "The job number does not match this job. Reopen the job and send again."),
            MaterialRequestEmailPayload.answer(409, """{"error":"The job number does not match this job. Reopen the job and send again."}"""),
        )
        // The Retry-After header is kept as it came, for `timesheetExportEmailRetry`.
        assertEquals("7", (MaterialRequestEmailPayload.answer(429, """{"error":"Too many"}""", "7") as MaterialEmailAnswer.Refused).retryAfter)
        assertEquals(MaterialEmailAnswer.Refused(500, "the email service answered 500"), MaterialRequestEmailPayload.answer(500, "oops"))
        assertEquals(MaterialEmailAnswer.Refused(200, "the email service did not confirm delivery"), MaterialRequestEmailPayload.answer(200, """{"sentCount":0}"""))
    }

    @Test fun theFunctionsRefusalIsShownAndNothingIsRecorded() = runTest {
        val sink = FakeSink()
        val result = sender(engine(), sink, FakeTransport(MaterialEmailAnswer.Refused(403, "You cannot send materials for this job."))).send(session, input())
        assertEquals(MaterialSendResult.EmailRefused("You cannot send materials for this job."), result)
        assertTrue(sink.written.isEmpty())
    }
}
