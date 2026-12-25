package us.projectplanner.android.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.ui.components.PPInk

/**
 * The job grid's legend: each of the rulebook's words beside the colour of the tiles it stands for. The words are
 * `JOB_SCHEDULE_LEGEND`'s, in its order, which core:rulebook `MirroredIosCallsRulesTest` checks against the real engine.
 */
class LegendTonesTest {
    private val words = listOf("Standard", "Std + OT", "OT only", "Ann. leave", "Half day")

    @Test
    fun eachWordHasTheColourOfItsTiles() {
        assertEquals(
            listOf("Standard" to "standard", "Std + OT" to "split", "OT only" to "otOnly", "Ann. leave" to "leave", "Half day" to "halfDay"),
            legendTones(words),
        )
        assertEquals(
            listOf(PPInk.GreenTint, PPInk.VioletTint, PPInk.RedTint, PPInk.AmberTint, PPInk.BlueTint),
            legendTones(words).map { (_, tone) -> toneColours(tone)?.first },
        )
    }

    @Test
    fun aWordThisAppDoesNotKnowHasNoSquare() {
        assertEquals("Night" to null, legendTones(words + "Night").last())
    }
}
