package us.projectplanner.android.ui.site

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The signature kept while the page is made again (the phone turned): every stroke, a dot too, exactly as drawn. */
class SignaturePadStateTest {
    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any) = true
    }

    private fun keptAndBack(pad: SignaturePadState): SignaturePadState {
        val saver = SignaturePadState.saver("talk 1")
        val kept = with(saver) { scope.save(pad) }
        return saver.restore(kept!!)!!
    }

    @Test fun everyStrokeComesBackAsDrawn() {
        val pad = SignaturePadState().apply {
            start(Offset(1f, 2f)); extend(Offset(3.5f, 4.25f)); extend(Offset(5f, 6f))
            start(Offset(9f, 9f))
        }
        val back = keptAndBack(pad)
        assertEquals(listOf(listOf(Offset(1f, 2f), Offset(3.5f, 4.25f), Offset(5f, 6f)), listOf(Offset(9f, 9f))), back.strokes.map { it.toList() })
        back.extend(Offset(10f, 10f))
        assertEquals(listOf(Offset(9f, 9f), Offset(10f, 10f)), back.strokes.last().toList())
    }

    /** Signed sideways and turned back: the drawing is measured against the pad it was drawn on, not the narrower one. */
    @Test fun theWidestPadItWasDrawnOnIsKept() {
        val pad = SignaturePadState().apply { drawnOn(IntSize(2000, 440)); start(Offset(1900f, 2f)) }
        val back = keptAndBack(pad)
        back.drawnOn(IntSize(1000, 450))
        assertEquals(IntSize(2000, 450), back.size)
        back.clear()
        assertEquals(IntSize.Zero, back.size)
    }

    @Test fun anEmptyPadStaysEmpty() = assertFalse(keptAndBack(SignaturePadState()).hasDrawing)

    /** Android stops an app that keeps too much: a drawing longer than any signature is not kept, and never in part. */
    @Test fun aDrawingTooLongToKeepComesBackEmpty() {
        val pad = SignaturePadState().apply { repeat(5) { stroke -> repeat(SignaturePadState.MAX_KEPT_POINTS / 5) { i -> Offset(i.toFloat(), stroke.toFloat()).let { if (i == 0) start(it) else extend(it) } } } }
        assertEquals(SignaturePadState.MAX_KEPT_POINTS, keptAndBack(pad).strokes.sumOf { it.size })
        pad.extend(Offset(1f, 1f))
        assertFalse(keptAndBack(pad).hasDrawing)
    }

    @Test fun aDrawingIsNotGivenBackForAnythingElse() {
        val pad = SignaturePadState().apply { start(Offset(1f, 2f)) }
        val kept = with(SignaturePadState.saver("talk 1")) { scope.save(pad) }
        assertNull(SignaturePadState.saver("talk 2").restore(kept!!))
    }
}
