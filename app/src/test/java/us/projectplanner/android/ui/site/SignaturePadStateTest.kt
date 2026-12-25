package us.projectplanner.android.ui.site

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The signature kept while the page is made again (the phone turned): every stroke, a dot too, exactly as drawn. */
class SignaturePadStateTest {
    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any) = true
    }

    private fun keptAndBack(pad: SignaturePadState): SignaturePadState {
        val kept = with(SignaturePadState.Saver) { scope.save(pad) }
        return SignaturePadState.Saver.restore(kept!!)!!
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

    @Test fun anEmptyPadStaysEmpty() = assertFalse(keptAndBack(SignaturePadState()).hasDrawing)
}
