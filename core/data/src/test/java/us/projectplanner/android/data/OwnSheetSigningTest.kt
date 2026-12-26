package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/** What the person's own sheet offers at the bottom ([OwnSheetSigning]), with stand-in rulebook answers. */
class OwnSheetSigningTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val person = json("""{"id":"u1","firstName":"Sam","surname":"Jones"}""")
    private val inputs = OwnLabourInputs(
        person = person, payProfile = null, aliasUserIds = null, roster = listOf(person), bookings = listOf(json("""{"id":"b1","dateMs":1}""")),
        managerSiteBookings = emptyList(), operatives = emptyList(), jobs = listOf(json("""{"id":"p1","jobNumber":"J-1","siteName":"Station Rd","clientName":"x"}""")),
        payRateHistory = emptyList(), organization = JsonObject(emptyMap()), bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true,
        payProfileLoaded = true, rateHistoryLoaded = true,
    )
    private val request = OwnSignRequest("timesheet_u1_1", "u1", listOf("u1"), "2026-11-16", "2026-11-30", inputs)
    private val sheet = json("""{"revision":0}""")
    private val ready = SheetLabour.Ready(
        emptyList(), SheetLabourTotals("£510.00", "£12.00", "£522.00", extrasLabel = "Extras (price work & expenses)", priceWork = "£5.00", expenses = "£7.00"), emptyList(), mustSignAgain = false,
        payrollLines = listOf(json("""{"id":"op-b1-normal","amount":255}""")),
    )
    private val noChanges = json("""{"heading":"Changed by your line manager","summary":"","rows":[],"collapsedCount":0,"showAllLabel":null}""")
    private var changesAsked: JsonObject? = null
    private var recordAsked: JsonArray? = null
    private val record = Json.parseToJsonElement("""[{"bookingId":"b1","amountPence":25500}]""") as JsonArray

    private fun answers(maySign: Boolean = true, changes: JsonElement = noChanges): Map<String, (JsonArray) -> JsonElement> = mapOf(
        "timesheetRevisionDraftState" to { _ -> json("""{"personMaySign":$maySign}""") },
        "TIMESHEET_REVISION_DRAFT_REFUSED_MESSAGE" to { _ -> JsonPrimitive("Still being prepared.") },
        "TIMESHEET_REVIEW_AND_SIGN_REVISION_LABEL" to { _ -> JsonPrimitive("Review and sign again") },
        "personSignatureName" to { _ -> JsonPrimitive("Sam Jones") },
        "timesheetBookingDocuments" to { a -> a[0] },
        "timesheetReviewerChangesForPerson" to { a -> changesAsked = a[0].jsonObject; changes },
        "timesheetSignedLiveLines" to { a -> JsonArray((a[0] as JsonArray).map { JsonObject(it.jsonObject + ("live" to JsonPrimitive(true))) }) },
        "signedTimesheetBookingRecord" to { a -> recordAsked = a; record },
    )

    private suspend fun build(
        labour: SheetLabour = ready, signed: Boolean = false, selfSigned: Boolean = false, rules: Map<String, (JsonArray) -> JsonElement> = answers(),
    ) = OwnSheetSigning(CannedEngine(rules), "Europe/London").build(request, sheet, labour, signed, selfSigned, listOf(person, json("""{"id":"m1","firstName":"Pat","surname":"Lee","email":"p@x.test"}""")))

    @Test fun anUnsignedSheetOffersThePageWithTheSheetsOwnFigures() = runTest {
        val page = SignPage("Sam Jones", "£510.00", "£5.00", "£7.00", "£522.00", changes = null, request = request, shown = SignShown(sheet, bookings = record))
        assertEquals(SheetSigning(counterSigned = true, offer = SignOffer.Open(again = false, page = page)), build())
        assertEquals(SheetSigning(counterSigned = false, offer = SignOffer.Open(again = false, page = page)), build(selfSigned = true))
    }

    /** Days without a rate are said on the page and hold nothing back (RULEBOOK §8, 1.189.0). */
    @Test fun daysWithNoRateAreOnThePage() = runTest {
        val note = "Rate not set for 1 day, so the total does not include it."
        val open = build(labour = ready.copy(rateNote = note))!!.offer as SignOffer.Open
        assertEquals(note, open.page.rateNote)
        assertNull((build()!!.offer as SignOffer.Open).page.rateNote)
    }

    /** What the save compares (1.167.0, P601): the sheet and the bookings of the very figures on the page. */
    @Test fun thePageCarriesTheSheetAndBookingsItShows() = runTest {
        val page = (build()!!.offer as SignOffer.Open).page
        assertEquals(SignShown(sheet, bookings = record), page.shown)
        assertEquals("the lines the figures are of", json("""{"id":"op-b1-normal","amount":255,"live":true}"""), (recordAsked!![0] as JsonArray).single())
        assertEquals("b1", (recordAsked!![1] as JsonArray).single().jsonObject["id"]!!.let { (it as JsonPrimitive).content })
    }

    /** A copy without its labour is built again by the visit of somebody who signs their own sheet; a line manager's is theirs to save. */
    @Test fun aSignedCopyWithoutItsLabourIsTheSelfSignedPersonsToRebuild() = runTest {
        val frozen = ready.copy(copyBeingRebuilt = true)
        assertEquals(request, build(labour = frozen, signed = true, selfSigned = true)!!.rebuild)
        assertEquals("also while it must be signed again", request, build(labour = frozen.copy(mustSignAgain = true), signed = true, selfSigned = true)!!.rebuild)
        assertNull(build(labour = frozen, signed = true)!!.rebuild)
        assertNull(build(signed = true, selfSigned = true)!!.rebuild)
    }

    @Test fun aSignedSheetIsOfferedAgainOnlyWhenItMustBeSignedAgain() = runTest {
        assertEquals(SignOffer.Signed, build(signed = true)!!.offer)
        // Signed, and the bookings still loading: nothing says it must be signed again.
        assertEquals(SignOffer.Signed, build(labour = SheetLabour.Waiting("Loading bookings…", failed = false), signed = true)!!.offer)
        val again = build(labour = ready.copy(mustSignAgain = true), signed = true)!!.offer as SignOffer.Open
        assertEquals("the button's words are the rulebook's", true to "Review and sign again", again.again to again.againLabel)
        assertNull("a first signature has none", (build()!!.offer as SignOffer.Open).againLabel)
        assertNull("no words: no answer", build(labour = ready.copy(mustSignAgain = true), signed = true, rules = answers() - "TIMESHEET_REVIEW_AND_SIGN_REVISION_LABEL"))
    }

    @Test fun whileTheFiguresAreNotKnownThereIsNoButton() = runTest {
        assertEquals(SignOffer.Held("Loading bookings…", failed = false), build(labour = SheetLabour.Waiting("Loading bookings…", failed = false))!!.offer)
        assertEquals(SignOffer.Held("Not loaded.", failed = true), build(labour = SheetLabour.Waiting("Not loaded.", failed = true))!!.offer)
        assertEquals(SignOffer.Held("Failed.", failed = true), build(labour = SheetLabour.Failed("Failed."))!!.offer)
        // The last bookings the phone has are shown and never signed (`timesheetSnapshotReady`).
        val lastKnown = ready.copy(held = SheetLabour.Waiting("Loading bookings…", failed = false))
        assertEquals(SignOffer.Held("Loading bookings…", failed = false), build(labour = lastKnown)!!.offer)
        assertEquals("nor signed again", SignOffer.Held("Loading bookings…", failed = false), build(labour = lastKnown.copy(mustSignAgain = true), signed = true)!!.offer)
        assertEquals(SignOffer.Signed, build(labour = lastKnown, signed = true)!!.offer)
    }

    @Test fun aDraftRevisionIsNeverOffered() = runTest {
        assertEquals(SignOffer.Held("Still being prepared.", failed = false), build(rules = answers(maySign = false))!!.offer)
        assertEquals(SignOffer.Held("Still being prepared.", failed = false), build(signed = true, rules = answers(maySign = false))!!.offer)
    }

    @Test fun theLineManagersChangesAreTheRulesWords() = runTest {
        val changes = json(
            """{"heading":"Changed by your line manager","summary":"4 bookings changed by Pat Lee","rows":[{"dayLabel":"Mon 16 Nov","title":"J-1 · Station Rd",
                "beforeText":"07:30–16:00","afterText":"07:30–19:00","chipLabel":"Changed","tone":"amber","accessibilityLabel":"Monday 16 November: times changed"}],
                "collapsedCount":3,"showAllLabel":"Show all (4)"}""",
        )
        val page = (build(rules = answers(changes = changes))!!.offer as SignOffer.Open).page
        assertEquals(
            SheetChanges(
                "Changed by your line manager", "4 bookings changed by Pat Lee",
                listOf(SheetChangeRow("Mon 16 Nov", "J-1 · Station Rd", "07:30–16:00", "07:30–19:00", "Changed", "amber", "Monday 16 November: times changed")),
                3, "Show all (4)",
            ),
            page.changes,
        )
        val asked = changesAsked!!
        assertEquals(sheet, asked["sheet"])
        assertEquals("a job by its name, nothing else", json("""{"id":"p1","jobNumber":"J-1","name":"Station Rd"}"""), (asked["jobs"] as JsonArray).single())
        assertEquals(json("""{"id":"m1","firstName":"Pat","surname":"Lee"}"""), (asked["roster"] as JsonArray)[1])
        assertEquals("the booking's day is given as the rule reads it", JsonPrimitive(1), (asked["liveBookings"] as JsonArray).single().jsonObject["date"])
    }

    @Test fun noAnswerIsRulesUnavailable() = runTest {
        for (rule in listOf("timesheetRevisionDraftState", "personSignatureName", "timesheetBookingDocuments", "timesheetReviewerChangesForPerson", "timesheetSignedLiveLines", "signedTimesheetBookingRecord")) {
            assertNull(rule, build(rules = answers() - rule))
        }
        assertNull(build(rules = answers(maySign = false) - "TIMESHEET_REVISION_DRAFT_REFUSED_MESSAGE"))
    }
}
