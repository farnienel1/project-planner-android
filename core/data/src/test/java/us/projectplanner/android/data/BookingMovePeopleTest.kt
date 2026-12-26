package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/** Who a manager schedule booking's jobs are worked out from: only with the Operatives list read. */
class BookingMovePeopleTest {
    private val row = StoredDocument("op-1", JsonObject(emptyMap()))
    private val users = listOf(StoredDocument("u-1", JsonObject(emptyMap())))

    private fun list(items: List<StoredDocument>, fromCache: Boolean = false, failed: Int = 0) =
        Live.Rows(items.map { it.data }, fromCache, failed, stored = items)

    @Test fun theOperativesListCountsOnceItWasRead() {
        assertEquals(BookingMovePeople(users, listOf(row)), BookingMovePeople.of(users, list(listOf(row), fromCache = true)))
        assertEquals("nobody is on it", BookingMovePeople(users, emptyList()), BookingMovePeople.of(users, list(emptyList())))
    }

    /** Somebody on the list would pass for a manager who is not on it. */
    @Test fun anUnreadListIsNotAnEmptyOne() {
        assertNull(BookingMovePeople.of(users, Live.RulesUnavailable))
        assertNull(BookingMovePeople.of(users, list(emptyList(), fromCache = true)))
        assertNull(BookingMovePeople.of(users, list(emptyList(), failed = 1)))
    }
}
