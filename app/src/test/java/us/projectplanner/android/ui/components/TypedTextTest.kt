package us.projectplanner.android.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/** A field's own words, while the page's answers to them come late. */
class TypedTextTest {
    @Test
    fun aLateAnswerNeverTakesALetterBack() {
        val field = TypedText("")
        field.type("J")
        field.type("Jo")
        field.answered("J")
        assertEquals("Jo", field.text)
        field.type("Joe")
        field.answered("Jo")
        field.answered("Joe")
        assertEquals("Joe", field.text)
    }

    /** A slow page answers the last letters only. */
    @Test
    fun answersThatWereSkippedAreNotWaitedFor() {
        val field = TypedText("")
        field.type("J")
        field.type("Jo")
        field.type("Joe")
        field.answered("Joe")
        field.answered("J")
        assertEquals("an old word again is the page's own", "J", field.text)
    }

    @Test
    fun wordsThePageSetsItselfAreShown() {
        val field = TypedText("Ann")
        field.answered("")
        assertEquals("emptied", "", field.text)
        field.type("sw1a1aa")
        field.answered("sw1a1aa")
        field.answered("SW1A 1AA")
        assertEquals("the page writes the postcode as it is stored", "SW1A 1AA", field.text)
    }
}
