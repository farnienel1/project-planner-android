package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The 1.149.0 card and Dismiss wrappers and the 1.159.0 clash cards (WarningCardRules.kt, P63 / P64, P544) answer from the real packed rulebook exactly as
 * the contract's own samples (`ruleCalls`), and the batched ones give the single calls' answers in order.
 */
@RunWith(AndroidJUnit4::class)
class WarningCardRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }
        .also { assertTrue("the contract has samples of $function", it.isNotEmpty()) }

    private fun JsonObject.name() = getValue("name").jsonPrimitive.content
    private fun JsonObject.input() = getValue("input").jsonObject

    @Test fun everyCardSampleAnswersAsTheContract() = runTest {
        val all = samples("warningCard")
        all.forEach { assertEquals(it.name(), it["expected"], engine.warningCard(it.input())) }
        assertEquals(all.map { it["expected"] }, engine.warningCards(all.map { it.input() }))
    }

    @Test fun everyDismissRequestSampleAnswersAsTheContract() = runTest {
        val all = samples("warningDismissRequest")
        all.forEach { assertEquals(it.name(), it["expected"], engine.warningDismissRequest(it.input())) }
        assertEquals(all.map { it["expected"] }, engine.warningDismissRequests(all.map { it.input() }))
    }

    @Test fun theUnbookedDaysAnswerAsTheContract() = runTest {
        samples("unbookedWarningDays").forEach { sample ->
            val rows = sample.getValue("args").jsonArray[0].jsonArray.map { it.jsonObject }
            assertEquals(sample.name(), sample["expected"], engine.unbookedWarningDays(rows)?.let(::JsonArray))
        }
    }

    @Test fun everyClashCardSampleAnswersAsTheContract() = runTest {
        samples("operativeClashCards").forEach { assertEquals(it.name(), it["expected"], engine.operativeClashCards(it.input())?.let(::JsonArray)) }
        samples("managerClashCards").forEach { assertEquals(it.name(), it["expected"], engine.managerClashCards(it.input())?.let(::JsonArray)) }
    }

    /** The drawing of the day: each card's own entries, with the overlap its words give, and "All day" where its row says so. */
    @Test fun aClashIsDrawnFromItsCardsOwnEntries() = runTest {
        val cards = (samples("operativeClashCards").flatMap { engine.operativeClashCards(it.input())!! } + samples("managerClashCards").flatMap { engine.managerClashCards(it.input())!! })
        val entries = cards.map { card -> card.getValue("entries").jsonArray.map { it.jsonObject } }
        val drawn = engine.clashTimelines(entries)!!
        assertEquals(cards.size, drawn.size)
        cards.forEachIndexed { i, card ->
            val times = card.getValue("card").jsonObject.getValue("entries").jsonArray.map { it.jsonObject.getValue("time").jsonPrimitive.content }
            assertEquals(times.map { it == "All day" }, drawn[i].lanes.map { it.allDay })
            assertTrue("a clash overlaps somewhere", drawn[i].regions.isNotEmpty() && drawn[i].regions.all { it.endMinutes > it.startMinutes })
        }
        val hours = engine.wholeHourLabels()!!
        assertEquals("00:00" to "24:00", hours[0] to hours[1440])
        assertEquals("07:00", hours[420])
    }

    @Test fun theCardsButtonsHaveTheRulebooksWords() = runTest {
        assertEquals(WarningActionLabels("Annual leave", "Open operative", "Show full timeline", "Hide full timeline", "Approve for weekly report", "Open daily overview"), engine.warningCardActionLabels())
    }

    /** P598 (owner, 23 Dec): a person whose account was erased is never a warning; the same bookings of a kept person are. */
    @Test fun anErasedPersonsDoubleBookingIsNoCard() = runTest {
        val sample = samples("operativeClashCards").first().input()
        assertEquals(listOf("Pat Lee"), engine.operativeClashCards(sample)?.map { it.getValue("name").jsonPrimitive.content })
        val erased = JsonArray(sample.getValue("users").jsonArray.map { user ->
            val row = user.jsonObject
            if (row.getValue("id").jsonPrimitive.content == "OP-1") JsonObject(row + mapOf("firstName" to JsonPrimitive("Deleted"), "surname" to JsonPrimitive("User"))) else row
        })
        assertEquals(emptyList<JsonObject>(), engine.operativeClashCards(JsonObject(sample + ("users" to erased))))
    }

    @Test fun everyDismissWritesSampleAnswersAsTheContract() = runTest {
        samples("warningDismissWrites").forEach { sample ->
            val input = sample.input()
            val answer = engine.warningDismissWrites(
                keys = input.getValue("keys").jsonArray.map { it.jsonPrimitive.content },
                resolvedKeys = input["resolvedKeys"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
                dismissedByUserId = input.getValue("dismissedByUserId").jsonPrimitive.content,
                platform = input.getValue("platform").jsonPrimitive.content,
            )
            val expected = sample["expected"]
            assertEquals(sample.name(), if (expected == null || expected is JsonNull) Maybe(null) else Maybe(expected.jsonArray.map { it.jsonObject }), answer)
        }
    }

    @Test fun everyQualificationDismissSampleAnswersAsTheContract() = runTest {
        samples("qualificationDismissWriteFields").forEach { sample ->
            val input = sample.input()
            fun text(name: String) = input.getValue(name).jsonPrimitive.content
            val expected = sample["expected"]
            assertEquals(
                sample.name(),
                Maybe(if (expected == null || expected is JsonNull) null else expected.jsonObject),
                engine.qualificationDismissWriteFields(text("operativeId"), text("qualificationId"), text("expiryDayKey"), text("dismissedByUserId"), text("platform")),
            )
        }
    }

    @Test fun everyRemovedNoticeSampleAnswersAsTheContract() = runTest {
        samples("warningRemovedNotice").forEach { sample ->
            val input = sample.input()
            assertEquals(sample.name(), sample["expected"], engine.warningRemovedNotice(input.getValue("actorName").jsonPrimitive.content, input.getValue("request").jsonObject))
        }
    }

    /** Every active admin and super admin, never the person who dismissed it (node, packed script; the contract has no sample). */
    @Test fun theActiveAdminsAreToldButNotTheActor() = runTest {
        val roster = objsOf(
            """[
              {"id":"admin1","isActive":true,"role":{"isAdmin":true,"isSuperAdmin":false,"isManager":false,"isOperativeMode":false}},
              {"id":"admin2","isActive":false,"role":{"isAdmin":true}},
              {"id":"admin3","isActive":true,"role":{"isSuperAdmin":true}},
              {"id":"m1","isActive":true,"role":{"isManager":true}}
            ]""",
        )
        assertEquals(listOf("admin1", "admin3"), engine.companyActivityRecipients(objOf("""{"id":"m1"}"""), roster))
        assertEquals(listOf("admin3"), engine.companyActivityRecipients(objOf("""{"id":"admin1"}"""), roster))
    }

    @Test fun theDismissQuestionIsTheRulebooksWords() = runTest {
        assertEquals(
            WarningDismissCopy(
                title = "Dismiss this warning?",
                body = "Are you sure you would like to dismiss this warning? Any warnings that are dismissed will not reappear again.",
                notice = "All admins will get a notification with who dismissed it and what was dismissed. It also appears in the notification centre on Home.",
                confirm = "Dismiss permanently",
                confirming = "Dismissing…",
                cancel = "Keep warning",
                button = "Dismiss",
                failed = "Could not dismiss this warning. Try again.",
            ),
            engine.warningDismissCopy(),
        )
    }
}
