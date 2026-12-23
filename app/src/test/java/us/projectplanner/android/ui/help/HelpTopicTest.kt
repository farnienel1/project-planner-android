package us.projectplanner.android.ui.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The open topic is kept across a rotation by its id (HelpScreen's saved state): every id reads back to its topic. */
class HelpTopicTest {
    @Test fun theSevenTopicsInTheIphoneOrder() {
        assertEquals(
            listOf("projects", "smallWorks", "operatives", "managers", "bookings", "clients", "settings"),
            HelpTopic.entries.map { it.id },
        )
    }

    @Test fun everyIdReadsBackToItsTopicAndNoIdToNone() {
        HelpTopic.entries.forEach { assertEquals(it, HelpTopic.of(it.id)) }
        assertNull(HelpTopic.of(null))
        assertNull(HelpTopic.of("unknown"))
    }
}
