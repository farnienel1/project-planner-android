package us.projectplanner.android.data

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.ClashLane
import us.projectplanner.android.rulebook.ClashRegion
import us.projectplanner.android.rulebook.ClashTimeline

/**
 * The page's cards ([WarningCards]): what each rule row becomes, which cards may be dismissed, and what a missing answer
 * leaves. The stand-in answers with what node gave from the packed script for the same rows (`warningCard`,
 * `warningDismissRequest`, `unbookedWarningDays`, `WARNING_DISMISS_COPY`); the real engine is checked on the emulator
 * (`WarningCardRulesTest`, `ScheduleDataTest.theCardsAndTheirDismissAreTheRulebooks`).
 */
class WarningCardsTest {
    private fun row(kind: String, key: String, dayKey: String, rule: String) =
        NoticeRow(key, kind, dayKey, "title", "message", rule = Json.parseToJsonElement(rule).jsonObject)

    private val ada = row(NoticeRow.UNBOOKED, "unbooked-2026-12-15-u-ada", "2026-12-15", """{"id":"unbooked-2026-12-15-u-ada","dayKey":"2026-12-15"}""")
    private val bob = row(NoticeRow.UNBOOKED, "unbooked-2026-12-15-u-bob", "2026-12-15", """{"id":"unbooked-2026-12-15-u-bob","dayKey":"2026-12-15"}""")
    private val leave = row(NoticeRow.LEAVE, "leave-clash-2026-11-17-u-sam-L2", "2026-11-17", """{"id":"leave-clash-2026-11-17-u-sam-L2","dayKey":"2026-11-17"}""")
    private val expired = row(NoticeRow.QUALIFICATION, "qual-op1-cscs", "2026-12-05", """{"id":"qual-op1-cscs","operativeId":"op1","qualificationId":"cscs","dayKey":"2026-12-05","daysUntilExpiry":-3}""")
    private val expiring = row(NoticeRow.QUALIFICATION, "qual-op2-ipaf", "2026-12-20", """{"id":"qual-op2-ipaf","operativeId":"op2","qualificationId":"ipaf","dayKey":"2026-12-20","daysUntilExpiry":3}""")
    private val clash = ClashCard("b1|b2", "operative", "2026-12-08", "Ollie Op", emptyList())

    private val entries = listOf(
        Json.parseToJsonElement("""{"bookingId":"b1","startMinutes":450,"endMinutes":720}""").jsonObject,
        Json.parseToJsonElement("""{"bookingId":"b2","startMinutes":600,"endMinutes":960,"timeLabel":"All day"}""").jsonObject,
    )

    /** Node's `WARNING_DISMISS_COPY`. */
    private val dismissCopy = Json.parseToJsonElement(
        """{"title":"Dismiss this warning?","body":"Are you sure you would like to dismiss this warning? Any warnings that are dismissed will not reappear again.","notice":"All admins will get a notification with who dismissed it and what was dismissed. It also appears in the notification centre on Home.","confirm":"Dismiss permanently","confirming":"Dismissing…","cancel":"Keep warning","button":"Dismiss","failed":"Could not dismiss this warning. Try again."}""",
    )

    private val asked = mutableListOf<JsonObject>()

    private fun card(input: JsonObject): JsonElement {
        asked += input
        return when (val kind = input.getValue("kind").jsonPrimitive.content) {
            "leave" -> Json.parseToJsonElement("""{"kind":"leave","title":"Booked during annual leave","severity":"high","severityLabel":"HIGH","sentence":[{"text":"Sam Twologins is booked.","strong":false}],"people":[{"id":null,"name":"Sam Twologins","subtitle":"Full day annual leave · 17 November 2026","badge":null}],"lines":[[{"text":"Yard","strong":true},{"text":" 07:30–16:00 overlaps leave 07:30–16:00","strong":false}]],"note":null,"bookLabel":null,"dismissible":true}""")
            "qualification" -> {
                val gone = input.getValue("row").jsonObject.getValue("daysUntilExpiry").jsonPrimitive.content.toInt() < 0
                Json.parseToJsonElement("""{"kind":"qualification","title":"${if (gone) "Qualification expired" else "Qualification expiry"}","severity":"low","severityLabel":"LOW","sentence":[{"text":"CSCS","strong":false}],"people":[],"lines":[],"note":${if (gone) "\"Dismissing hides this for everyone until a new expiry date is saved.\"" else "null"},"dismissible":$gone}""")
            }
            else -> error("not asked for $kind")
        }
    }

    private val answers: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "unbookedWarningDays" to { a ->
            assertEquals(listOf(ada.rule, bob.rule), (a[0] as JsonArray).toList())
            Json.parseToJsonElement("""[{"dayKey":"2026-12-15","people":[{"id":"unbooked-2026-12-15-u-ada"},{"id":"unbooked-2026-12-15-u-bob"}],"card":{"kind":"unbooked","title":"Unbooked labour","severity":"high","severityLabel":"HIGH","sentence":[{"text":"2 people are not booked on ","strong":false},{"text":"15 December 2026","strong":true},{"text":".","strong":false}],"people":[{"id":"unbooked-2026-12-15-u-ada","name":"Ada Booked","subtitle":"Unbooked labour","badge":"−8h"},{"id":"unbooked-2026-12-15-u-bob","name":"Bob Free","subtitle":"Unbooked labour","badge":"−3.5h"}],"lines":[],"note":null,"bookLabel":"Book labour for this day","dismissible":true},"dismiss":{"kind":"unbooked","label":"Unbooked labour","keys":["unbooked-2026-12-15-u-ada","unbooked-2026-12-15-u-bob"],"title":"Unbooked labour","detail":"Unbooked labour on Tue 15 Dec 2026: Ada Booked, Bob Free. 2 people are not booked."}}]""")
        },
        "warningCard" to { a -> card(a[0].jsonObject) },
        "warningDismissRequest" to { a ->
            assertEquals("leave", a[0].jsonObject.getValue("kind").jsonPrimitive.content)
            Json.parseToJsonElement("""{"kind":"leave","label":"Annual leave","keys":["leave-clash-2026-11-17-u-sam-L2"],"title":"Booked during annual leave","detail":"Sam Twologins on Tue 17 Nov 2026: Booked during annual leave."}""")
        },
        "WARNING_DISMISS_COPY" to { _ -> dismissCopy },
        // Node's `WARNING_CARD_ACTION_LABELS`.
        "WARNING_CARD_ACTION_LABELS" to { _ -> Json.parseToJsonElement("""{"bookDay":"Book labour for this day","openDailyOverview":"Open daily overview","annualLeave":"Annual leave","approveClash":"Approve for weekly report","showTimeline":"Show full timeline","hideTimeline":"Hide full timeline","openMaterials":"Open materials","openOperative":"Open operative"}""") },
        "formatClockMinutes" to { a -> a[0].jsonPrimitive.int.let { JsonPrimitive("%02d:%02d".format(it / 60, it % 60)) } },
        "clashOverlapAnalysis" to { a ->
            assertEquals(entries, (a[0] as JsonArray).toList())
            Json.parseToJsonElement("""{"regions":[{"startMinutes":600,"endMinutes":720,"concurrency":2}],"minutes":120,"peak":2,"startMinutes":600,"endMinutes":720}""")
        },
        "clashEntryIsAllDay" to { a -> JsonPrimitive(a[0].jsonObject["timeLabel"]?.jsonPrimitive?.content == "All day") },
    )

    @Test fun aDaysUnbookedPeopleShareOneCardThatDismissesThemAll() = runTest {
        val cards = WarningCards.of(CannedEngine(answers), listOf(ada, clash, bob))
        val day = cards.byRow.getValue(ada.key)
        // The same card for both rows, and none for the clash: it brings its own (P544, [ClashWarningRows]).
        assertEquals(day, cards.byRow.getValue(bob.key))
        assertEquals(setOf(ada.key, bob.key), cards.byRow.keys)
        assertEquals("unbooked-day-2026-12-15", day.key)
        assertEquals("2026-12-15", day.dayKey)
        assertEquals("Unbooked labour", day.title)
        assertEquals("high", day.severity)
        assertEquals(listOf(CardWords("2 people are not booked on ", false), CardWords("15 December 2026", true), CardWords(".", false)), day.sentence)
        assertEquals(listOf(CardPerson("Ada Booked", "−8h"), CardPerson("Bob Free", "−3.5h")), day.people)
        val ask = day.dismiss as NoticeDismiss.Ask
        assertEquals(listOf(ada.key, bob.key), ask.keys)
        assertEquals("Unbooked labour on Tue 15 Dec 2026: Ada Booked, Bob Free. 2 people are not booked.", ask.detail)
        assertEquals("Dismiss this warning?", cards.copy!!.title)
    }

    @Test fun aLeaveCardKeepsItsBookingsLineAndAsksFirst() = runTest {
        val card = WarningCards.of(CannedEngine(answers), listOf(leave)).byRow.getValue(leave.key)
        assertEquals(listOf(listOf(CardWords("Yard", true), CardWords(" 07:30–16:00 overlaps leave 07:30–16:00", false))), card.lines)
        assertEquals(listOf(leave.key), (card.dismiss as NoticeDismiss.Ask).keys)
        // The rule's own row goes back in, untouched.
        assertEquals(leave.rule, asked.single()["row"])
    }

    @Test fun onlyAnExpiredQualificationMayBeDismissed() = runTest {
        val cards = WarningCards.of(CannedEngine(answers), listOf(expired, expiring)).byRow
        assertEquals(NoticeDismiss.Qualification("op1", "cscs", "2026-12-05"), cards.getValue(expired.key).dismiss)
        assertEquals("Dismissing hides this for everyone until a new expiry date is saved.", cards.getValue(expired.key).note)
        assertNull(cards.getValue(expiring.key).dismiss)
    }

    /** One family with no answer keeps its plain rows; the others still have their cards. */
    @Test fun aFamilyWithNoAnswerHasNoCardAndTheOthersStay() = runTest {
        val noDays = WarningCards.of(CannedEngine(answers - "unbookedWarningDays"), listOf(ada, leave)).byRow
        assertEquals(setOf(leave.key), noDays.keys)
        val noRequest = WarningCards.of(CannedEngine(answers - "warningDismissRequest"), listOf(ada, bob, leave)).byRow
        assertEquals(setOf(ada.key, bob.key), noRequest.keys)
    }

    /**
     * Without the question's words nothing can be asked. The cards still show and still say which of them has a Dismiss,
     * so the page can say "Couldn't load the rules — try again" where it would be.
     */
    @Test fun withoutTheQuestionsWordsTheCardsStillSayWhichHaveADismiss() = runTest {
        val cards = WarningCards.of(CannedEngine(answers - "WARNING_DISMISS_COPY"), listOf(ada, bob, leave, expired))
        assertNull(cards.copy)
        assertEquals(4, cards.byRow.size)
        assertEquals(WarningCards.of(CannedEngine(answers), listOf(ada, bob, leave, expired)).byRow, cards.byRow)
        assertTrue(cards.byRow.values.all { it.dismiss != null })
    }

    /** A clash brings its own card, so only the question's words are asked for; with nothing active, nothing is. */
    @Test fun nothingButClashesAsksOnlyForTheQuestionsWords() = runTest {
        val engine = CannedEngine(answers)
        val cards = WarningCards.of(engine, listOf(clash))
        assertEquals(emptyMap<String, NoticeCard>(), cards.byRow)
        assertEquals("Dismiss permanently", cards.copy!!.confirm)
        assertEquals(listOf("WARNING_DISMISS_COPY", "WARNING_CARD_ACTION_LABELS"), engine.calls)
        assertEquals("Open operative", cards.labels!!.openOperative)
        assertEquals("Approve for weekly report" to "Open daily overview", cards.labels!!.approveClash to cards.labels!!.openDailyOverview)
        val none = CannedEngine(answers)
        assertEquals(NoticeCards(), WarningCards.of(none, emptyList()))
        assertEquals(emptyList<String>(), none.calls)
    }

    /** A clash's drawing is its own entries through `clashOverlapAnalysis`; with any answer missing there is no drawing. */
    @Test fun aClashIsDrawnFromItsOwnEntries() = runTest {
        val drawn = clash.copy(cardId = "card", entries = entries)
        val cards = WarningCards.of(CannedEngine(answers), listOf(clash, drawn))
        assertEquals(mapOf("card" to ClashTimeline(listOf(ClashLane(450, 720, false), ClashLane(600, 960, true)), listOf(ClashRegion(600, 720)))), cards.timelines)
        assertEquals("07:00", cards.hourLabels[420])
        assertEquals(25, cards.hourLabels.size)
        for (missing in listOf("clashOverlapAnalysis", "clashEntryIsAllDay", "formatClockMinutes")) {
            val without = WarningCards.of(CannedEngine(answers - missing), listOf(drawn))
            assertEquals(missing, emptyMap<String, ClashTimeline>(), without.timelines)
            assertEquals("the words stay", "Dismiss permanently", without.copy!!.confirm)
        }
    }

    /** `bookLabel` and who the card is about: a day's people in the card's order, a leave row's account first. */
    @Test fun aCardKnowsWhoToBookAndWhosePageToOpen() = runTest {
        val adaNamed = ada.copy(rule = JsonObject(ada.rule!! + ("personKey" to JsonPrimitive("u-ada"))))
        val bobNamed = bob.copy(rule = JsonObject(bob.rule!! + mapOf("operativeId" to JsonPrimitive("op-bob"), "personKey" to JsonPrimitive("u-bob"), "userId" to JsonPrimitive("u-bob"))))
        val bookable = mapOf<String, (JsonArray) -> JsonElement>("unbookedWarningDays" to { a ->
            val answer = answers.getValue("unbookedWarningDays")(JsonArray(listOf(JsonArray((a[0] as JsonArray).map { row -> JsonObject(row.jsonObject.filterKeys { it == "id" || it == "dayKey" }) })))) as JsonArray
            val only = answer.single().jsonObject
            JsonArray(listOf(JsonObject(only + ("card" to JsonObject(only.getValue("card").jsonObject + ("bookLabel" to JsonPrimitive("Book labour for this day")))))))
        })
        val day = WarningCards.of(CannedEngine(answers + bookable), listOf(adaNamed, bobNamed)).byRow.getValue(ada.key)
        assertEquals("Book labour for this day", day.bookLabel)
        assertEquals(listOf("u-ada", "u-bob", "op-bob"), day.personIds)
        assertEquals(listOf("op1"), WarningCards.of(CannedEngine(answers), listOf(expired)).byRow.getValue(expired.key).personIds)
    }

    /** Known issue #792: Try again asks for the cards again while a row has none or the buttons have no words, and never starts the scan again. */
    @Test fun tryAgainAsksForTheCardsAgainNotTheScan() = runTest {
        for (missing in listOf("WARNING_DISMISS_COPY", "WARNING_CARD_ACTION_LABELS", "warningCard")) {
            val answering = MutableStateFlow(false)
            val engine = CannedEngine(answers + (missing to { a: JsonArray -> if (answering.value) answers.getValue(missing)(a) else JsonNull }))
            var scans = 0
            val scan = flow<WarningsState> { scans++; emit(WarningsState.Ready(active = listOf(leave), approved = emptyList(), fallbackNotice = null, fromCache = false, failedSources = 0)); awaitCancellation() }
            val asked = MutableSharedFlow<Unit>()
            val seen = MutableStateFlow<WarningsState?>(null)
            val reading = backgroundScope.launch { WarningCards.with(engine, scan, asked).collect { seen.value = it } }
            fun answered(state: WarningsState?) = (state as? WarningsState.Ready)?.cards?.let { it.copy != null && it.labels != null && leave.key in it.byRow } == true
            seen.first { it != null }
            assertFalse(missing, answered(seen.value))
            answering.value = true
            asked.subscriptionCount.first { it > 0 }
            asked.emit(Unit)
            seen.first { answered(it) }
            assertEquals(missing, 1, scans)
            reading.cancel()
        }
    }
}
