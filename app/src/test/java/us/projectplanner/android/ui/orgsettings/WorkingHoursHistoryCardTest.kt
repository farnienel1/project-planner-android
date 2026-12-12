package us.projectplanner.android.ui.orgsettings

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.PayrollPolicyHistoryRow

/** Who sees the Working hours history card (A72): iOS `showsHistory, !historyRows.isEmpty`. */
class WorkingHoursHistoryCardTest {
    private val rows = listOf(PayrollPolicyHistoryRow("1970-01-01", "Since records began", "w", "o", "s", "u", inEffectToday = true, scheduled = false))

    @Test fun onlyAnAdminSeesTheCard() {
        assertEquals(HistoryCard.Rows(rows), historyCard(mayEdit = true, rows = rows))
        assertEquals(HistoryCard.Hidden, historyCard(mayEdit = false, rows = rows))
        // No permission answer yet is not an admin.
        assertEquals(HistoryCard.Hidden, historyCard(mayEdit = null, rows = rows))
    }

    @Test fun noRowsHidesTheCardAsOnIos() {
        assertEquals(HistoryCard.Hidden, historyCard(mayEdit = true, rows = emptyList()))
    }

    @Test fun noRulebookAnswerSaysSoToAnAdminOnly() {
        assertEquals(HistoryCard.RulesUnavailable, historyCard(mayEdit = true, rows = null))
        assertEquals(HistoryCard.Hidden, historyCard(mayEdit = false, rows = null))
    }
}
