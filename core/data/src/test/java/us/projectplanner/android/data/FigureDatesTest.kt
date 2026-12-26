package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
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

/** What a page's reads become when a stored date is on no calendar ([FigureReads]). */
class FigureDatesTest {
    private val engine = ReportEngine(*figureDateAnswers.toList().toTypedArray(), "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + ((a[1] as? JsonObject) ?: JsonObject(emptyMap()))) })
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
        val person = figuresObj("id" to "sam", "employmentTypeTransitionFrom" to "paye", "employmentTypeEffectiveAt" to 1796774400000)
        assertEquals(listOf(false, true), engine.payTypeUnread(listOf(person to null, person to figuresObj("employmentTypeEffectiveAt" to ODD_DATE))))
    }

    @Test fun noAnswerIsNeverAGoodDate() = runTest {
        val silent = ReportEngine()
        assertNull(FigureReads(silent).of("bookings" to good))
        assertNull(FigureReads(silent).datesUnread("bookings" to Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = good.documents)))
        assertNull(silent.payTypeUnread(listOf(figuresObj("id" to "sam") to null)))
        assertEquals("nothing to ask about", false, FigureReads(silent).datesUnread("bookings" to null))
    }
}
