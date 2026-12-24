package us.projectplanner.android.ui.jobview

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.VisibilityPerson

/** The View page's search (iOS `ProjectVisibilitySettingsView.filteredUsers`, known issue #31): the rows shown, no rule. */
class VisibilitySearchTest {
    private val people = listOf(
        VisibilityPerson("ann", "Ann Active", "ann@example.test", "active", canSee = true),
        VisibilityPerson("ollie", "Ollie Op", "o.op@example.test", "active", canSee = false),
        VisibilityPerson("nameless", "sam@example.test", "sam@example.test", "active", canSee = true),
    )

    private fun ids(search: String) = people.matching(search).map { it.id }

    @Test fun aBlankSearchKeepsEveryone() {
        assertEquals(listOf("ann", "ollie", "nameless"), ids(""))
        assertEquals(listOf("ann", "ollie", "nameless"), ids("  "))
    }

    @Test fun itReadsNamesAndEmailsWhateverTheCase() {
        assertEquals(listOf("ann"), ids("ANN a"))
        assertEquals(listOf("ollie"), ids("O.OP@"))
        assertEquals(listOf("nameless"), ids("sam"))
        assertEquals(emptyList<String>(), ids("zed"))
    }
}
