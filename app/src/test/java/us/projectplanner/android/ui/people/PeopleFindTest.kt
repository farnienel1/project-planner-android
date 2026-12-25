package us.projectplanner.android.ui.people

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.FoundPeople
import us.projectplanner.android.data.PeopleAnswer
import us.projectplanner.android.data.PeopleAsk
import us.projectplanner.android.data.PeopleState
import us.projectplanner.android.data.RosterRow

/** The search box and the filter sheet of the people pages (A58, #251): what they hold, and how their answer is shown. */
class PeopleFindTest {
    private fun row(id: String, segment: String = "active") = RosterRow(JsonObject(mapOf("id" to JsonPrimitive(id), "displayName" to JsonPrimitive(id))), segment, "", "—")
    private val ann = row("ann")
    private val dan = row("dan")
    private val people = PeopleState.Ready(
        lists = mapOf("admins" to emptyList(), "managers" to listOf(dan), "operatives" to listOf(ann, dan, row("pat", "pending"))),
        viewerIsAdmin = true, viewerManagesOperatives = true, missingLineManager = emptyList(), missingLevel = emptyList(), missingLevelMessage = "",
        organizationHasNoUsers = false, fromCache = false, failedSources = 0,
    )

    private fun answer(found: FoundPeople, search: String? = "an", kind: String = "operatives", state: PeopleState.Ready = people) =
        PeopleAnswer(state, PeopleAsk(kind, "active", search), kind, found, null)

    /** The box shows what was typed at once, whatever the rules have answered so far. */
    @Test fun theBoxesKeepTheirOwnText() {
        val find = PeopleFindState()
        find.open("operatives", searches = true)
        "ann".indices.forEach { find.searchFor("ann".take(it + 1)) }
        find.filterField("surname")
        find.filterText("smi")
        assertEquals(listOf("ann", "surname", "smi"), listOf(find.search, find.field, find.text))
        assertEquals(PeopleAsk("operatives", "active", "ann", "surname", "smi"), find.ask.value)
    }

    @Test fun managersHasNoSearchBox() {
        val find = PeopleFindState()
        find.open("managers", searches = false)
        find.searchFor("ann")
        assertNull(find.ask.value.search)
        find.startAgain()
        assertNull(find.ask.value.search)
    }

    /** iOS: another role tab is Active again with nothing searched for; Active / Inactive / Pending keeps the search. */
    @Test fun anotherRoleTabEmptiesTheSearch() {
        val find = PeopleFindState().apply { open("admins", searches = true) }
        find.searchFor("ann")
        find.showSegment(RosterSegment.Pending)
        assertEquals("ann" to "pending", find.search to find.ask.value.segment)
        find.showList("admins")
        assertEquals("the tab that is open already", "ann", find.search)
        find.showList("managers")
        assertEquals("" to PeopleAsk("managers", "active", ""), find.search to find.ask.value)
    }

    @Test fun thePageOpensAgainWithNothingLookedFor() {
        val find = PeopleFindState().apply { open("operatives", searches = true) }
        find.searchFor("ann"); find.filterField("email"); find.filterText("x"); find.showSegment(RosterSegment.Inactive)
        find.startAgain()
        assertEquals(listOf("", "", null), listOf(find.search, find.text, find.field))
        assertEquals(PeopleAsk("operatives", "active", ""), find.ask.value)
    }

    @Test fun theCountsStayTheWholeListsWhateverIsFound() {
        val whole = mapOf(RosterSegment.Active to 2, RosterSegment.Inactive to 0, RosterSegment.Pending to 1)
        val roster = rosterUi(answer(FoundPeople.Ready(listOf(dan), "Filter: Surname - x")), people)
        assertEquals(whole to listOf("dan"), roster.counts to roster.rows.map { it.id })
        assertEquals("Filter: Surname - x" to "an", roster.find.filterLine to roster.find.searched)
        val used = manageUsersUi(answer(FoundPeople.Ready(listOf(dan))), people) as ManageUsersUi.Ready
        assertEquals(Triple(whole, listOf("dan"), RoleTab.Operatives), Triple(used.counts, used.rows.map { it.id }, used.tab))
    }

    /** No answer shows nobody and says so: never the whole list, never "no matches". */
    @Test fun noAnswerIsNotAnEmptyListOrTheWholeOne() {
        mapOf(FoundPeople.RulesUnavailable to PeopleListState.RulesUnavailable, FoundPeople.Loading to PeopleListState.Loading).forEach { (found, list) ->
            val roster = rosterUi(answer(found), people)
            assertEquals(list to emptyList<PersonRowUi>(), roster.find.list to roster.rows)
            assertEquals("the header stays", 2, roster.counts[RosterSegment.Active])
            assertEquals(list, (manageUsersUi(answer(found), people) as ManageUsersUi.Ready).find.list)
        }
    }

    @Test fun whoMayNotManageUsersIsStillToldSo() {
        val nobody = people.copy(viewerIsAdmin = false, viewerManagesOperatives = false)
        assertEquals(ManageUsersUi.AccessDenied, manageUsersUi(answer(FoundPeople.Ready(listOf(dan)), state = nobody), nobody))
        val empty = people.copy(organizationHasNoUsers = true)
        assertEquals(ManageUsersUi.NoUsers, manageUsersUi(answer(FoundPeople.Ready(emptyList()), state = empty), empty))
    }

    @Test fun theSearchedWordsAreTrimmedForTheirMessage() {
        assertEquals("ann", findUi(answer(FoundPeople.Ready(emptyList()), search = " ann ")).searched)
        assertEquals("", findUi(answer(FoundPeople.Ready(emptyList()), search = "  ")).searched)
        assertEquals("", findUi(answer(FoundPeople.Ready(emptyList()), search = null)).searched)
    }
}
