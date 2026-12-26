package us.projectplanner.android.ui.booking

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * "Operatives on site" on a firm's booking (iOS `SubcontractorBookingEditSheet`; rulebook 1.144.0 P75): who is ticked when
 * it opens, and the exact fields a save sends. The answers are the packed 1.161.0 rulebook's own
 * (`booking-firm-people-canned.json`, node); a call it was not run for has no answer, so the test also checks what the
 * editor passes. The booking names `c1` (the firm stores that person as `C1`) and `gone`, whom the firm no longer lists.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookingEditorFirmPeopleTest {
    private fun load(name: String): JsonObject = Json.parseToJsonElement(javaClass.getResource(name)!!.readText()).jsonObject
    private val base = load("/booking-editor-canned.json")
    private val canned = load("/booking-firm-people-canned.json")
    private val firm = canned["firm"]!!.jsonObject
    private val storedPeople = canned["booking"]!!.jsonObject.let { b -> JsonObject(listOf("bookedContactIds", "bookedOperativeNames").associateWith { b.getValue(it) }) }

    private var peopleAnswer = true
    private var sameIdAnswer = true

    private inner class Canned : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

        private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.content
        private fun by(name: String, key: String?): JsonElement = base[name]!!.jsonObject[key] ?: JsonNull

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            val value: JsonElement? = when (function) {
                "parseSubcontractorBookingDocument" -> canned["booking"]
                "normalizeDocumentId" -> if (sameIdAnswer) canned["same"]!!.jsonObject[text(args[0])] else null
                "subcontractorBookingPeopleWriteFields" -> if (!peopleAnswer || args[1] != firm || args[2] != storedPeople) null
                else canned["write"]!!.jsonObject[args[0].jsonArray.joinToString(",") { it.jsonPrimitive.content }]
                "isWeekendDayKey" -> by("weekendDay", DAY)
                "editSlotChoices", "editSlotSave", "editSlotBreakWarningHours", "editHoursOnlySave" -> EditSlotAnswers.answer(function, args)
                "unpaidBreakAppliesOnDay" -> by("breakApplies", DAY)
                "bookingBreakText" -> by("breakText", DAY)
                "payrollBreakOnDay" -> by("dayBreak", DAY)
                "weekendBookingNotes" -> by("notes", DAY)
                "bookingWheelTimes" -> by("wheel", "${text(args[0])}|${text(args[1])}")
                "bookingOnSiteHours" -> by("onSite", "${text(args[0])}|${text(args[1])}")
                "payrollHoursResult" -> base["result"]
                "payrollMultipliedHours" -> base["multiplied"]
                "customHoursBookingFields" -> args[0].jsonObject.let { by("customFields", "${text(it["startTime"])}-${text(it["endTime"])}-${text(it["isBreakRemoved"])}") }
                else -> null
            }
            return value?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: $function $args")
        }
    }

    private val requests = mutableListOf<BookingEditRequest?>()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun closeEditors() = scopes.forEach { it.cancel() }

    private fun TestScope.editor(firm: JsonObject? = this@BookingEditorFirmPeopleTest.firm): BookingEditorController {
        val target = BookingEditTarget(
            booking = EditableBooking(BookingCollection.SUBCONTRACTOR, "s-people", canned["bookingDoc"]!!.jsonObject),
            access = BookingAccess(JsonObject(emptyMap()), null, emptyList()),
            dayKey = DAY,
            personName = "Acme Sparks",
            initials = "AS",
            subtitle = "Wed 9 Dec",
            place = "J100 High St",
            policy = base["policy"]!!.jsonObject,
            organization = JsonObject(emptyMap()),
            canDelete = true,
            options = BookingEditOptions.SUBCONTRACTOR,
            firm = firm,
        )
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        return BookingEditorController(Canned(), target, "Europe/London", scope) { requests += it }
    }

    private fun BookingEditorController.ticked() = ui.value.onSite!!.people.filter { it.picked }.map { it.name }
    private fun written(picks: String) = canned["write"]!!.jsonObject.getValue(picks).jsonObject
    private fun savedNext() = (requests.single() as BookingEditRequest.Save).next

    @Test fun theFirmsPeopleShowInItsOrderWithTheBookedOnesTicked() = runTest {
        val c = editor()
        advanceUntilIdle()
        assertEquals(
            OnSite(
                "Acme Sparks",
                listOf(
                    // Booked as `c1`, on the firm as `C1`: the same id (`normalizeDocumentId`).
                    OnSitePerson("C1", "Sam Steele", "sam@acme.test", picked = true),
                    OnSitePerson("c2", "Ann Steele", null, picked = false),
                    OnSitePerson("c3", "Bo Steele", null, picked = false),
                ),
            ),
            c.ui.value.onSite,
        )
    }

    @Test fun anotherPersonTickedSendsTheIdsAndTheRulebooksNamesAndNothingElse() = runTest {
        val c = editor()
        advanceUntilIdle()
        c.togglePerson("c2")
        advanceUntilIdle()
        assertEquals(listOf("Sam Steele", "Ann Steele"), c.ticked())
        c.save()
        advanceUntilIdle()
        // The stored ids stay as stored (`c1`, `gone`), the new one goes after them.
        assertEquals(written("c1,gone,c2"), savedNext())
        assertEquals(setOf("bookedContactIds", "bookedOperativeNames"), savedNext().keys)
        assertNull((requests.single() as BookingEditRequest.Save).rate)
    }

    @Test fun someoneUntickedIsTakenOffTheBooking() = runTest {
        val c = editor()
        advanceUntilIdle()
        c.togglePerson("C1")
        c.save()
        advanceUntilIdle()
        assertEquals(written("gone"), savedNext())
    }

    @Test fun tickedOffAndOnAgainIsNoChange() = runTest {
        val c = editor()
        advanceUntilIdle()
        c.togglePerson("C1")
        c.togglePerson("C1")
        c.togglePerson("c2")
        c.togglePerson("c2")
        advanceUntilIdle()
        assertEquals(listOf("Sam Steele"), c.ticked())
        c.save()
        advanceUntilIdle()
        assertEquals(JsonObject(emptyMap()), savedNext())
    }

    @Test fun timesAloneNeverTouchThePeople() = runTest {
        val c = editor()
        advanceUntilIdle()
        c.setEnd(17 * 60)
        c.save()
        advanceUntilIdle()
        assertEquals(setOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"), savedNext().keys)
    }

    @Test fun timesAndPeopleGoInOneSave() = runTest {
        val c = editor()
        advanceUntilIdle()
        c.togglePerson("c2")
        c.setEnd(17 * 60)
        c.save()
        advanceUntilIdle()
        val next = savedNext()
        assertEquals(JsonPrimitive("17:00"), next["workEndTime"])
        assertEquals(written("c1,gone,c2"), JsonObject(next.filterKeys { it.startsWith("booked") }))
    }

    @Test fun noAnswerForThePeopleSavesNothingAndSaysSo() = runTest {
        val c = editor()
        advanceUntilIdle()
        peopleAnswer = false
        c.togglePerson("c2")
        c.save()
        advanceUntilIdle()
        assertTrue(requests.isEmpty())
        assertEquals(EditorMessage.RulesUnavailable, c.ui.value.error)
    }

    @Test fun noAnswerForWhoIsBookedShowsNoGuess() = runTest {
        sameIdAnswer = false
        val c = editor()
        advanceUntilIdle()
        assertTrue(c.ui.value.rulesUnavailable)
        assertNull(c.ui.value.onSite)
    }

    /** As the iPhone: no section when the firm is not loaded, or lists nobody. */
    @Test fun noSectionWithoutTheFirmOrItsPeople() = runTest {
        val notLoaded = editor(firm = null)
        val nobody = editor(firm = JsonObject(firm + ("contacts" to JsonArray(emptyList()))))
        advanceUntilIdle()
        for (c in listOf(notLoaded, nobody)) {
            assertNull(c.ui.value.onSite)
            assertEquals(false, c.ui.value.rulesUnavailable)
        }
    }

    private companion object {
        const val DAY = "2026-12-09"
    }
}
