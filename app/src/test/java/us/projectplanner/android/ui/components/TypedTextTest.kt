package us.projectplanner.android.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    /** The page answers each in turn: "a" is not the answer to the second "a", and the deleted "b" never comes back. */
    @Test
    fun aDeletedLetterStaysDeleted() {
        val field = TypedText("")
        field.type("a")
        field.type("ab")
        field.type("a")
        for (late in listOf("a", "ab", "a")) {
            field.answered(late)
            assertEquals("after \"$late\"", "a", field.text)
        }
        field.answered("")
        assertEquals("and the page can empty it", "", field.text)
    }

    @Test
    fun typedDeletedAndTypedAgain() {
        val field = TypedText("")
        for (typed in listOf("J", "", "J", "Jo")) field.type(typed)
        for (late in listOf("J", "", "J")) {
            field.answered(late)
            assertEquals("after \"$late\"", "Jo", field.text)
        }
        field.answered("Jo")
        assertEquals("Jo", field.text)
    }

    /** The answers keep their order, so what comes after the page emptied the field is what the page holds now. */
    @Test
    fun afterThePageEmptiedTheFieldItsNextWordsShow() {
        val field = TypedText("")
        field.type("J")
        field.type("Jo")
        field.answered("J")
        field.answered("")
        assertEquals("emptied, though \"Jo\" was never answered", "", field.text)
        field.answered("Jo")
        assertEquals("Jo", field.text)
        field.answered("")
        field.type("K")
        assertEquals("K", field.text)
        field.answered("K")
        assertEquals("K", field.text)
    }

    @Test
    fun aPostcodePutInCapitalsLosesNoLetterTypedMeanwhile() {
        val field = TypedText("")
        field.type("s")
        field.answered("s")
        field.type("sw")
        field.answered("S")
        assertEquals("the capital of the letter before", "sw", field.text)
        field.type("sw1")
        field.answered("sw")
        field.answered("SW")
        assertEquals("sw1", field.text)
        field.answered("sw1")
        field.answered("SW1")
        assertEquals("the last one is shown as the page has it", "SW1", field.text)
        field.type("SW1a")
        field.answered("SW1A")
        assertEquals("SW1A", field.text)
    }

    /** The page's own word can look like a late answer to a letter since deleted: the field shows it once all is quiet. */
    @Test
    fun thePagesOwnWordThatLooksLateIsShownInTheEnd() {
        val field = TypedText("Ri")
        field.type("Rig")
        field.type("Ri")
        field.answered("Rig")
        assertEquals("Ri", field.text)
        field.show("Rig")
        assertEquals("Rig", field.text)
        field.answered("")
        assertEquals("", field.text)
    }

    /** What a slow page skipped is dropped once all is quiet, so its next word is not taken for one of them. */
    @Test
    fun onceQuietNothingTypedIsWaitedForAnyMore() {
        val field = TypedText("")
        for (typed in listOf("J", "", "J")) field.type(typed)
        assertFalse("the page has not answered", field.heard)
        field.answered("J")
        assertTrue("one answer for all three", field.heard)
        field.show("J")
        field.answered("")
        assertEquals("emptied by the page", "", field.text)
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
