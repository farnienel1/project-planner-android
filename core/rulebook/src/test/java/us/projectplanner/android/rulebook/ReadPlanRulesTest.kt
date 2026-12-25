package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Reading a plan's query shapes (plumbing). The plans themselves are tested against the real rulebook on the emulator. */
class ReadPlanRulesTest {
    private fun plan(json: String) = plannedQueries(Json.parseToJsonElement(json))

    @Test fun everyShapeThePlansUseIsRead() {
        val queries = plan(
            """{"queries":[
              {"collection":"projects","kind":"all"},
              {"collection":"smallWorks","kind":"documents","ids":["a","A"]},
              {"collection":"bookings","kind":"own","field":"operativeId","op":"in","values":["u1","r1"]},
              {"collection":"holidayBookings","kind":"own","anyOf":[
                 {"field":"userId","op":"in","values":["u1","x@y.test"]},{"field":"operativeId","op":"in","values":["u1"]}]}
            ]}""",
        )
        assertEquals(
            listOf(
                PlannedQuery.All("projects"),
                PlannedQuery.Documents("smallWorks", listOf("a", "A")),
                PlannedQuery.Where("bookings", "operativeId", "in", listOf("u1", "r1")),
                PlannedQuery.AnyOf("holidayBookings", listOf("userId" to listOf("u1", "x@y.test"), "operativeId" to listOf("u1"))),
            ),
            queries,
        )
    }

    /** The inbox's plan (`notificationInboxQueryPlan`): only the newest rows, as many as the plan says. */
    @Test fun aPlanMayAskForTheNewestOnly() {
        fun inbox(end: String) = plan("""{"queries":[{"collection":"notifications","kind":"own","field":"userId","op":"==","values":["u1"],$end}]}""")
        assertEquals(
            listOf(PlannedQuery.Where("notifications", "userId", "==", listOf("u1"), PlannedQuery.Newest("createdAt", 150))),
            inbox(""""orderBy":"createdAt","direction":"desc","limit":150"""),
        )
        assertNull("oldest first is not known here", inbox(""""orderBy":"createdAt","direction":"asc","limit":150"""))
        assertNull("no limit", inbox(""""orderBy":"createdAt","direction":"desc""""))
    }

    @Test fun anEmptyPlanReadsNothing() {
        assertEquals(emptyList<PlannedQuery>(), plan("""{"readsEveryBooking":false,"queries":[]}"""))
    }

    @Test fun anUnknownShapeIsNoAnswerNotAGuess() {
        assertNull(plan("""{"queries":[{"collection":"bookings","kind":"someNewKind"}]}"""))
        assertNull(plan("""{"queries":[{"collection":"bookings","kind":"own","field":"x","op":"array-contains","values":["a"]}]}"""))
        assertNull(plan("""{"queries":[{"collection":"bookings","kind":"documents","ids":[1]}]}"""))
        assertNull(plan("""null"""))
        assertNull(plan("""{"queries":"all"}"""))
    }
}
