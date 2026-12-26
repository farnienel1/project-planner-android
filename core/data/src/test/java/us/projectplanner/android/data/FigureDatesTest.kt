package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/** A date no calendar has: a day once stored in nanoseconds instead of milliseconds. */
internal const val ODD_DATE = 1796601600000000000L

/**
 * Stand-ins for the two rules about stored dates (1.190.0): a record that holds [ODD_DATE] has one; a person's pay type is not
 * known when they have a change of it with no day, or with that one. The real rules, and which fields count, are checked against the packed
 * rulebook in `JobsAndStoredDatesRulesTest`.
 */
internal val figureDateAnswers: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "recordDatesOffCalendar" to { a -> JsonPrimitive(ODD_DATE.toString() in a[1].toString()) },
    "employmentTypeChangeUnread" to { a ->
        fun stored(field: String) = (a[0] as? JsonObject)?.get(field)?.takeUnless { it is JsonNull }
        val day = stored("employmentTypeEffectiveAt") ?: stored("employmentTypeEffectiveAtMs")
        JsonPrimitive(stored("employmentTypeTransitionFrom") != null && (day == null || day == JsonPrimitive(ODD_DATE)))
    },
)

/**
 * A users document's change of employment type as `parseUserDocument` reads it: an old type with no day beside it is no change,
 * and one whose day no calendar has stays, without its day.
 */
internal fun readEmploymentChange(stored: JsonObject): JsonObject {
    if ("employmentTypeTransitionFrom" !in stored) return stored
    val day = stored["employmentTypeEffectiveAt"]?.takeUnless { it is JsonNull }
    val odd = ((day as? JsonPrimitive)?.longOrNull ?: 0) > 253_402_300_799_999
    return JsonObject(stored - "employmentTypeEffectiveAt" + mapOf(
        "employmentTypeTransitionFrom" to (stored.getValue("employmentTypeTransitionFrom").takeIf { day != null } ?: JsonNull),
        "employmentTypeEffectiveAtMs" to (day.takeUnless { odd } ?: JsonNull),
    ))
}

/** What a page's reads become when a stored date is on no calendar ([FigureReads]). */
class FigureDatesTest {
    private val engine = ReportEngine(
        *figureDateAnswers.toList().toTypedArray(),
        "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + ((a[1] as? JsonObject) ?: JsonObject(emptyMap()))) },
        "parseUserDocument" to { a -> JsonObject(readEmploymentChange(a[1].jsonObject) + ("id" to a[0])) },
    )
    private fun rows(vararg dates: Long) = PlannedRows(dates.map { StoredDocument("r$it", figuresObj("date" to it)) }, fromCache = false, failedSources = 0)
    private val good = rows(1796774400000)

    @Test fun oneOddDateAndNothingOfTheReadIsAFigure() = runTest {
        val figures = FigureReads(engine)
        assertEquals("as they were read", listOf(good, good), figures.of("bookings" to good, "managerSiteBookings" to good))
        val failed = PlannedRows(emptyList(), fromCache = false, failedSources = 1)
        assertEquals("both lists make one figure", listOf(failed, failed), figures.of("bookings" to good, "managerSiteBookings" to rows(1796774400000, ODD_DATE)))
        assertEquals("and so again from what is kept", listOf(failed), figures.of("managerSiteBookings" to rows(1796774400000, ODD_DATE)))
    }

    @Test fun aRecordIsAskedAboutOnce() = runTest {
        val figures = FigureReads(engine)
        repeat(3) { figures.of("bookings" to good) }
        assertEquals(1, engine.called("recordDatesOffCalendar").size)
        assertEquals("the whole record, as stored", listOf(JsonPrimitive("bookings"), figuresObj("date" to 1796774400000)), engine.called("recordDatesOffCalendar").single().toList())
    }

    @Test fun aLiveListIsAskedByItsStoredRecords() = runTest {
        val figures = FigureReads(engine)
        val odd = Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = rows(ODD_DATE).documents)
        assertEquals(true, figures.datesUnread("bookings" to odd, "managerSiteBookings" to null))
        assertEquals(false, figures.datesUnread("bookings" to odd.copy(stored = good.documents)))
    }

    /** With private pay the day is on the pay profile, not on the person. */
    @Test fun aChangeOfEmploymentTypeIsReadWithThePayProfile() = runTest {
        val person = figuresObj("id" to "sam", "employmentTypeTransitionFrom" to "paye", "employmentTypeEffectiveAtMs" to 1796774400000)
        assertEquals(listOf(false, true), engine.payTypeUnread(listOf(person to null, person to figuresObj("employmentTypeEffectiveAt" to ODD_DATE)), LONDON))
    }

    /**
     * An old type on the pay profile with no day beside it is no change of type to the users reader, so their pay is known. Failed
     * before: they could not sign, were left out of an export, and stopped everybody's Payrun Snapshot.
     */
    @Test fun anOldTypeWithNoDayOnThePayProfileIsNoChange() = runTest {
        val row = figuresObj("id" to "sam", "employmentType" to "self_employed", "employmentTypeTransitionFrom" to null, "employmentTypeEffectiveAtMs" to null)
        val old = "employmentTypeTransitionFrom" to "paye"
        val profiles = listOf(figuresObj(old), figuresObj(old, "employmentTypeEffectiveAt" to null), figuresObj(old, "employmentTypeEffectiveAt" to 1796774400000), figuresObj(old, "employmentTypeEffectiveAt" to ODD_DATE))
        assertEquals(listOf(false, false, false, true), engine.payTypeUnread(profiles.map { row to it }, LONDON))
        assertEquals("the zone the day is read in", figuresObj("timeZone" to LONDON), engine.called("parseUserDocument").first()[2])
    }

    /** The day no calendar has is on their users document: it counts until the profile stores another, or none. */
    @Test fun anUnreadableDayOnTheUsersDocumentStandsUntilTheProfileHasItsOwn() = runTest {
        val row = readEmploymentChange(figuresObj("id" to "sam", "employmentType" to "self_employed", "employmentTypeTransitionFrom" to "paye", "employmentTypeEffectiveAt" to ODD_DATE))
        val profiles = listOf(figuresObj("dayRate" to 150), figuresObj("employmentTypeTransitionFrom" to "paye"), figuresObj("employmentTypeEffectiveAt" to 1796774400000), figuresObj("employmentTypeEffectiveAt" to null))
        assertEquals(listOf(true, true, false, false), engine.payTypeUnread(profiles.map { row to it }, LONDON))
        assertEquals("no profile", listOf(true), engine.payTypeUnread(listOf(row to null), LONDON))
    }

    @Test fun noAnswerIsNeverAGoodDate() = runTest {
        val silent = ReportEngine()
        assertNull(FigureReads(silent).of("bookings" to good))
        assertNull(FigureReads(silent).datesUnread("bookings" to Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = good.documents)))
        assertNull(silent.payTypeUnread(listOf(figuresObj("id" to "sam") to null), LONDON))
        assertEquals("nothing to ask about", false, FigureReads(silent).datesUnread("bookings" to null))
        engine.answers -= "parseUserDocument"
        assertNull(engine.payTypeUnread(listOf(figuresObj("id" to "sam") to figuresObj("employmentTypeTransitionFrom" to "paye")), LONDON))
    }

    private companion object {
        const val LONDON = "Europe/London"
    }
}
