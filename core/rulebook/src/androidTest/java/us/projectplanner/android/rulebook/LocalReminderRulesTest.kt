package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The reminders a phone sets on itself (LocalReminderRules.kt, RULEBOOK §13, P243, known issue #156) answer from the real
 * packed rulebook with the contract's own samples. iOS main cd9b924 still works these out in Swift.
 */
@RunWith(AndroidJUnit4::class)
class LocalReminderRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }

    /** The contract keeps a one-object call as `input`, any other as `args`. */
    private fun JsonObject.input() = (get("input") ?: getValue("args").jsonArray[0]).jsonObject
    private fun JsonObject.name() = getValue("name").jsonPrimitive.content

    @Test fun everyCutOffSampleAnswersAsTheContract() = runTest {
        val all = samples("materialCutOffReminderPlan")
        assertTrue("the contract has samples", all.size >= 7)
        all.forEach { sample ->
            val input = sample.input()
            val expected = (sample["expected"] as? JsonObject)?.let { plan ->
                MaterialCutOffReminder(
                    plan.text("title")!!, plan.text("body")!!, plan.getValue("hour").jsonPrimitive.long.toInt(), plan.getValue("minute").jsonPrimitive.long.toInt(),
                    plan.getValue("isoWeekdays").jsonArray.map { it.jsonPrimitive.long.toInt() },
                )
            }
            assertEquals(sample.name(), Maybe(expected), engine.materialCutOffReminderPlan(input.getValue("user").jsonObject, input["materialCutOff"] as? JsonObject))
        }
    }

    @Test fun everyQualificationSampleAnswersAsTheContract() = runTest {
        val all = samples("qualificationExpiryReminders")
        assertTrue("the contract has samples", all.size >= 4)
        all.forEach { sample ->
            val input = sample.input()
            val expected = sample.getValue("expected").jsonArray.map { it.jsonObject }
                .map { QualificationReminder(it.text("key")!!, it.text("title")!!, it.text("body")!!, it.getValue("fireAtMs").jsonPrimitive.long, it.getValue("endsAtMs").jsonPrimitive.long) }
            assertEquals(sample.name(), expected, engine.qualificationExpiryReminders(
                input.getValue("viewer").jsonObject, input.getValue("people").jsonArray.map { it.jsonObject }, input.getValue("operatives").jsonArray.map { it.jsonObject },
                input.getValue("nowMs").jsonPrimitive.long, input.text("timeZone")!!,
                (input["emailClaims"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content },
            ))
        }
        assertTrue("one with email claims (1.200.0)", all.any { "emailClaims" in it.input() })
    }

    /** The app passes the rows as the rulebook's own readers give them (`parseUserDocument`, `parseOperativeDocument`). */
    @Test fun rowsReadByTheRulebookGiveTheSameReminders() = runTest {
        val sample = samples("qualificationExpiryReminders").first { it.name().startsWith("a line manager") }
        val input = sample.input()
        fun documents(name: String) = input.getValue(name).jsonArray.map { it.jsonObject }.map { StoredDocument(it.text("id")!!, JsonObject(it - "id" + ("name" to JsonPrimitive("Pat Lee")))) }
        val people = engine.parseUsers(documents("people"), null, zone)!!
        val operatives = engine.parseOperatives(documents("operatives"), zone)!!
        val got = engine.qualificationExpiryReminders(input.getValue("viewer").jsonObject, people, operatives, input.getValue("nowMs").jsonPrimitive.long, zone)!!
            .filter { "-q1-" in it.key } // The sample's other one has no name, which the reader may leave out.
        val expected = sample.getValue("expected").jsonArray.map { it.jsonObject }.filter { "-q1-" in it.text("key")!! }
        assertTrue(expected.isNotEmpty())
        assertEquals(expected.map { it.text("key") }, got.map { it.key })
        assertEquals(expected.map { it.getValue("fireAtMs").jsonPrimitive.long }, got.map { it.fireAtMs })
    }

    @Test fun everyDeadlineSampleAnswersAsTheContract() = runTest {
        val all = samples("deadlineReminderNotices")
        assertTrue("the contract has samples", all.size >= 5)
        all.forEach { sample ->
            val input = sample.input()
            val expected = sample.getValue("expected").jsonArray.map { it.jsonObject }
                .map { DeadlineReminderNotice(it.text("type")!!, it.text("title")!!, it.text("message")!!, it.getValue("fireAtMs").jsonPrimitive.long, it.getValue("endsAtMs").jsonPrimitive.long) }
            val of = DeadlineOfJob(input.getValue("deadline").jsonObject, input.text("jobName")!!)
            assertEquals(sample.name(), listOf(expected), engine.deadlineReminderNotices(listOf(of), input.text("timeZone")!!))
        }
        assertEquals(emptyList<List<DeadlineReminderNotice>>(), engine.deadlineReminderNotices(emptyList(), zone))
    }

    /** A person is matched under an id from before their account was joined, whatever their level. */
    @Test fun aPersonsDeadlinesAreFoundUnderEveryIdTheyGoBy() = runTest {
        fun deadline(id: String, person: String) = JsonObject(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive(id), "assigneeUserIds" to JsonArray(listOf(JsonPrimitive(person)))))
        val roster = listOf(
            JsonObject(mapOf("id" to JsonPrimitive("u-lou"), "role" to JsonPrimitive("manager"), "formerUserIds" to JsonArray(listOf(JsonPrimitive("OLD-LOU"))))),
            JsonObject(mapOf("id" to JsonPrimitive("u-pat"), "role" to JsonPrimitive("operative"))),
        )
        val all = listOf(deadline("D1", "u-lou"), deadline("D2", "u-pat"), deadline("D3", "old-lou"))
        val now = 1774440000000L // 2026-03-25T12:00:00Z
        assertEquals(listOf("D1", "D3"), engine.deadlinesResponsibleFor(all, "u-lou", roster, now, zone)!!.map { it.text("id") })
        assertEquals(listOf("D2"), engine.deadlinesResponsibleFor(all, "u-pat", roster, now, zone)!!.map { it.text("id") })
        assertEquals(emptyList<JsonObject>(), engine.deadlinesResponsibleFor(all, "u-nobody", roster, now, zone))
    }

    /** The next moments across a clock change, New York, one that is exactly now, and none without a day. */
    @Test fun everyCutOffMomentSampleAnswersAsTheContract() = runTest {
        val all = samples("materialCutOffReminderInstants").filter { it.input()["plan"] is JsonObject }
        assertTrue("the contract has samples", all.size >= 4)
        all.forEach { sample ->
            val input = sample.input()
            val plan = input.getValue("plan").jsonObject
            val expected = sample.getValue("expected").jsonArray.map { it.jsonObject }.map { ReminderMoment(it.getValue("fireAtMs").jsonPrimitive.long, it.getValue("endsAtMs").jsonPrimitive.long) }
            assertEquals(sample.name(), expected, engine.materialCutOffReminderInstants(
                plan.getValue("hour").jsonPrimitive.long.toInt(), plan.getValue("minute").jsonPrimitive.long.toInt(), plan.getValue("isoWeekdays").jsonArray.map { it.jsonPrimitive.long.toInt() },
                input.getValue("nowMs").jsonPrimitive.long, input.text("timeZone")!!, input.getValue("count").jsonPrimitive.long.toInt(),
            ))
        }
    }

    private fun JsonObject.rows(name: String) = (get(name) as? JsonArray)?.map { it.jsonObject }
    private fun JsonObject.basis() = DeadlineReminderBasis(text("organizationId")!!, text("jobName").orEmpty(), text("timeZone")!!, rows("roster").orEmpty(), rows("catalogue").orEmpty())
    private fun JsonObject.nowMs() = (get("nowMs") as? JsonPrimitive)?.longOrNull

    /**
     * The inbox rows of a deadline's reminder and due morning (1.172.0, P679), whole and only for signed-in people on it; and
     * after a save that moved it, for an admin's phone and for anybody else's (1.188.0, point 67).
     */
    @Test fun everyReminderRowSampleAnswersAsTheContract() = runTest {
        val all = samples("deadlineReminderRowPlan")
        assertTrue("the contract has samples", all.size >= 25)
        all.forEach { sample ->
            val input = sample.input()
            val expected = sample.getValue("expected").jsonArray.map { it.jsonObject }.map { row ->
                assertEquals("${sample.name()}: only where none is stored", JsonPrimitive(true), row["createOnly"])
                DeadlineReminderRow(row.text("path")!!, CreateDocument(
                    CreateDocumentBuilder.NOTIFICATION, row.text("id")!!, row.getValue("set").jsonObject, row.getValue("timestampFields").jsonArray.map { it.jsonPrimitive.content },
                    serverTimeFields = emptyList(), withWriteMetadata = false,
                ), (row["ifTaken"] as? JsonObject)?.let { NoticePlace(it.text("id")!!, it.text("path")!!) })
            }
            assertEquals(sample.name(), expected, engine.deadlineReminderRowPlan(
                input.basis(), listOf(input.getValue("deadline").jsonObject), input.nowMs(), input["previous"] as? JsonObject, input.rows("stored"),
            ))
        }
        assertEquals(emptyList<DeadlineReminderRow>(), engine.deadlineReminderRowPlan(DeadlineReminderBasis("org", "", zone, emptyList(), emptyList()), emptyList(), null))
    }

    /** The rows an admin's save takes back: never one that was shown, and only this deadline's (1.188.0, point 67). */
    @Test fun everySampleOfTheRowsTakenBackAnswersAsTheContract() = runTest {
        val all = samples("deadlineReminderRowsToDelete")
        assertTrue("the contract has samples", all.size >= 9)
        all.forEach { sample ->
            val input = sample.input()
            assertEquals(
                sample.name(), sample.getValue("expected").jsonArray.map { it.jsonPrimitive.content },
                engine.deadlineReminderRowsToDelete(input.basis(), input.getValue("deadline").jsonObject, input.nowMs()!!, input.rows("stored")!!),
            )
        }
        // A row is about the deadline under the id the rows themselves carry.
        val planned = engine.deadlineReminderRowPlan(all.first().input().basis(), listOf(all.first().input().getValue("deadline").jsonObject), null)!!.first()
        assertEquals(planned.document.set.text("relatedId"), engine.stableManagerId(all.first().input().getValue("deadline").jsonObject.text("id")!!))
    }

    /**
     * Nobody is told twice (§13): the server pushes none of the types this phone sets its own alert for, and each follows
     * its My notifications toggle. The ones it does push are not set here.
     */
    @Test fun noneOfTheseTypesIsPushedAndEachHasItsToggle() = runTest {
        val toggles = mapOf(
            "material_order_cut_off" to "materialOrderCutOff", "qualification_expiry" to "qualificationExpiry",
            "deadline_reminder" to "tasksAssignedOrCompleted", "deadline_due" to "tasksAssignedOrCompleted",
        )
        val known = engine.parseUserNotificationPreferences(null)!!
        for ((type, toggle) in toggles) {
            assertEquals(type, false, engine.notificationDeliversDevicePush(type))
            assertEquals(type, true, engine.notificationAlertAllowed(null, type))
            assertTrue("$toggle is a toggle", toggle in known)
            assertEquals(type, false, engine.notificationAlertAllowed(JsonObject(mapOf(toggle to JsonPrimitive(false))), type))
        }
        assertEquals(true, engine.notificationDeliversDevicePush("deadline_assigned"))
    }
}
