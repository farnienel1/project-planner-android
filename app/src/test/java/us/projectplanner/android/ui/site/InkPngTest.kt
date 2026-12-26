package us.projectplanner.android.ui.site

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.HealthSafetySignatureImageSpec
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Inflater

/** The app's own small PNG of a signature on a toolbox talk or RAMS (RULEBOOK §1, 1.198.0), taken apart again. Android's reader: `HealthSafetyContentTest`. */
class InkPngTest {
    private val spec = HealthSafetySignatureImageSpec(maxWidth = 280, maxHeight = 90, levels = 4, maxBase64Length = 6000)

    /** The parts of a PNG by name, each with its length and its check right. */
    private fun parts(png: ByteArray): LinkedHashMap<String, ByteArray> {
        assertArrayEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10), png.copyOf(8))
        val file = ByteBuffer.wrap(png, 8, png.size - 8)
        val found = LinkedHashMap<String, ByteArray>()
        while (file.hasRemaining()) {
            val body = ByteArray(4 + file.getInt()).also(file::get)
            assertEquals("the check", CRC32().apply { update(body) }.value.toInt(), file.getInt())
            found[String(body, 0, 4, Charsets.US_ASCII)] = body.copyOfRange(4, body.size)
        }
        return found
    }

    private fun lines(data: ByteArray, size: Int): ByteArray = ByteArray(size).also { out ->
        val inflater = Inflater().apply { setInput(data) }
        assertEquals(size, inflater.inflate(out))
        assertEquals("nothing more", 0, inflater.inflate(ByteArray(1)))
        assertTrue(inflater.finished())
        inflater.end()
    }

    @Test fun everyPixelComesBack() {
        val alphas = intArrayOf(0, 30, 60, 255, 128, 200, 42, 43, 127, 213, 212, 1)
        val steps = InkPng.steps(alphas, 4)
        assertEquals("the nearest of four even steps", listOf(0, 0, 1, 3, 2, 2, 0, 1, 1, 3, 2, 0), steps.map { it.toInt() })
        val parts = parts(InkPng.encode(steps, 4, 3, 0xFF16202E.toInt(), 4))
        assertEquals(listOf("IHDR", "PLTE", "tRNS", "IDAT", "IEND"), parts.keys.toList())
        assertArrayEquals("4 by 3, a byte a pixel, a palette", byteArrayOf(0, 0, 0, 4, 0, 0, 0, 3, 8, 3, 0, 0, 0), parts["IHDR"])
        assertEquals("one ink", List(4) { listOf(0x16, 0x20, 0x2E) }, parts.getValue("PLTE").map { it.toInt() }.chunked(3))
        assertEquals("clear to full", listOf(0, 85, 170, 255), parts.getValue("tRNS").map { it.toInt() and 0xFF })
        val lines = lines(parts.getValue("IDAT"), 15)
        assertEquals(steps.toList(), lines.toList().chunked(5).flatMap { line -> line.drop(1).also { assertEquals(0, line[0].toInt()) } })
        assertEquals(0, parts.getValue("IEND").size)
    }

    private fun sizes(width: Float, height: Float, bytes: (Int, Int) -> Int): Pair<String?, List<Pair<Int, Int>>> {
        val drawn = mutableListOf<Pair<Int, Int>>()
        return TalkSignature.fitted(width, height, spec) { w, h, _ -> drawn += w to h; ByteArray(bytes(w, h)) } to drawn
    }

    @Test fun itKeepsItsShapeInsideTheRulebooksSize() {
        assertEquals("wide", listOf(280 to 28), sizes(1000f, 100f) { _, _ -> 10 }.second)
        assertEquals("tall", listOf(45 to 90), sizes(200f, 400f) { _, _ -> 10 }.second)
        assertEquals("never made larger", listOf(40 to 20), sizes(40f, 20f) { _, _ -> 10 }.second)
        assertEquals("a dot", listOf(1 to 1), sizes(0.2f, 0.2f) { _, _ -> 10 }.second)
    }

    /** What is drawn past the pad's edge is never shown, so it is not stored and does not make the signature small. */
    @Test fun onlyTheInkOnThePadIsMeasured() {
        val pad = IntSize(1000, 450)
        fun box(vararg stroke: Offset) = TalkSignature.inkBox(listOf(stroke.toList()), pad, 6f)
        val signature = arrayOf(Offset(100f, 200f), Offset(900f, 200f))
        assertEquals(Rect(97f, 197f, 903f, 203f), box(*signature))
        assertEquals("a tail far below the pad ends at its edge", Rect(97f, 197f, 903f, 450f), box(*signature, Offset(900f, 4_000f)))
        assertEquals("up and out, and back in", Rect(97f, 0f, 903f, 203f), box(*signature, Offset(900f, -4_000f), Offset(500f, -4_000f), Offset(500f, 100f)))
        // Out at the right halfway down: the line is cut, not only its end moved in.
        assertEquals(Rect(797f, 97f, 1000f, 306f), box(Offset(800f, 100f), Offset(1200f, 500f)))
        assertEquals("right across", Rect(0f, 197f, 1000f, 203f), box(Offset(-500f, 200f), Offset(5_000f, 200f)))
        assertEquals("a dot", Rect(7f, 7f, 13f, 13f), box(Offset(10f, 10f)))
        assertNull("never on the pad", box(Offset(1200f, 10f), Offset(1300f, 400f)))
        assertNull("past a corner", box(Offset(900f, -200f), Offset(1200f, 100f)))
        assertNull(TalkSignature.inkBox(emptyList(), pad, 6f))
    }

    @Test fun oneThatIsTooLongIsDrawnWithFewerPixels() {
        // 4,500 bytes are 6,000 characters: the longest there may be.
        val (png, drawn) = sizes(560f, 180f) { w, _ -> if (w > 210) 4_501 else 4_500 }
        assertEquals(listOf(280 to 90, 238 to 77, 202 to 65), drawn)
        assertEquals(6000, png!!.length)
        assertEquals(4_500, Base64.getDecoder().decode(png).size)
        assertNull("never one the rulebook does not allow", sizes(560f, 180f) { _, _ -> 4_501 }.first)
    }
}
