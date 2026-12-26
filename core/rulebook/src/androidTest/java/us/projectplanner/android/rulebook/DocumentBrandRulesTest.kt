package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** `documentBrandRow` against the real packed rulebook (RULEBOOK §29.1). */
@RunWith(AndroidJUnit4::class)
class DocumentBrandRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun theLogoIsFittedWholeAndTheNameStandsBesideIt() = runTest {
        // 600 × 300 fits 44 high: 88 × 44, with 4 points of tile around it.
        val row = answered(engine.documentBrandRow(0f, 814f, 393f, "Raccord MEP Ltd", 600, 300, 4f))
        assertEquals(88f to 44f, row.logo!!.w to row.logo!!.h)
        assertEquals(96f to 52f, row.tile!!.w to row.tile!!.h)
        assertEquals(52f, row.height)
        assertEquals(listOf("Raccord MEP Ltd"), row.lines.map { it.text })
        assertEquals(row.tile!!.x + 96f + 12f, row.nameX, 0.05f)
        assertEquals("the row ends at the right margin", 814f, row.tile!!.x + row.width, 0.05f)
        assertTrue(row.nameRest.isEmpty())
    }

    /** No logo stored: the name alone at the right margin. */
    @Test fun withoutALogoTheNameStandsAlone() = runTest {
        val row = answered(engine.documentBrandRow(0f, 567f, 393f, "Raccord MEP Ltd", null, null, 0f))
        assertNull(row.logo)
        assertNull(row.tile)
        assertEquals(listOf("Raccord MEP Ltd"), row.lines.map { it.text })
        assertTrue("${row.nameX}", row.nameX > 567f - 393f && row.nameX < 567f)
    }

    /** Rulebook 1.193.0: Android has a font for every letter, so the name is printed as it was typed. */
    @Test fun everyLetterOfTheNameStays() = runTest {
        for (name in listOf("Łukasz i Synowie", "Иван Петров", "Bright & Søn ✓", "شركة محمد")) {
            assertEquals(listOf(name), answered(engine.documentBrandRow(0f, 814f, 393f, name, null, null, 0f)).lines.map { it.text })
        }
    }

    @Test fun aNameTooLongComesBackWholeAndAnEmptyOneLeavesTheLogoAlone() = runTest {
        val long = "The Very Long Company Name of Raccord Mechanical and Electrical Contractors ".repeat(3).trim()
        val row = answered(engine.documentBrandRow(0f, 814f, 393f, long, 600, 300, 4f))
        assertEquals(2, row.lines.size)
        assertEquals(long, (row.lines.map { it.text } + row.nameRest).joinToString(" "))
        val alone = answered(engine.documentBrandRow(0f, 814f, 393f, "", 600, 300, 4f))
        assertTrue(alone.lines.isEmpty())
        assertEquals(96f, alone.width)
    }
}
