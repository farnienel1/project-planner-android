package us.projectplanner.android.ui.site

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ProjectPlannerApp
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.HsTalkPdf
import us.projectplanner.android.data.SignaturePictureRead
import us.projectplanner.android.rulebook.LayoutOp
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * A toolbox talk's PDF (parity A54): the rulebook's own page (`toolboxTalkPdfLayout`, point 151 of 1.188.0) drawn whole with each
 * signature where it belongs, and an uploaded talk's signature sheet ([ToolboxTalkPdf]; iOS `HSCustomSignedTalkPDFBuilder`).
 * Uses the app's own engine (one sandbox per process).
 */
@RunWith(AndroidJUnit4::class)
class ToolboxTalkPdfTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val words get() = context.resources
    private val folder get() = File(context.cacheDir, "talk-pdf-test")
    private val engine: RulebookEngine by lazy { (context.applicationContext as ProjectPlannerApp).engine.also { runBlocking { it.start() } } }

    /** A solid black signature. */
    private val ink: String = ByteArrayOutputStream().also {
        Bitmap.createBitmap(40, 10, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }.compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray().let { Base64.encodeToString(it, Base64.NO_WRAP) }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun signature(id: String, person: String, signedAtMs: Long?, image: String? = ink) = HsTalkPdf.Signature(
        json("""{"id":"$id","userId":"$person","status":"${if (signedAtMs == null) "pending" else "signed"}","signedAtMs":$signedAtMs}"""), image.takeIf { signedAtMs != null },
    )

    private val pdf = HsTalkPdf(
        json("""{"id":"TBT-GEN-001","referenceCode":"TBT-GEN-001","title":"Ladders","isGeneral":true,"trades":[],"purpose":"Use ladders safely.","keyPoints":["Three points of contact","One rung in four"],"status":"approved","version":2}"""),
        json("""{"weekCommencingMs":1797811200000}"""),
        listOf(signature("s2", "u2", null), signature("s1", "u1", 1_796_133_900_000)),
        listOf(json("""{"id":"U1","firstName":"Sam","surname":"Site","tradeTypePreset":"Electrician"}"""), json("""{"id":"u2","firstName":"Jo","surname":"Bloggs"}""")),
        "C123",
    )
    private val sam = HsSignerView("u1", "Sam Site", "Electrician", true, "1 Dec 2026, 14:05", signedAtMs = 2_000, imageBase64 = ink)
    private val jo = HsSignerView("u2", "Jo Bloggs", "—", false, null)
    private val talk = ToolboxTalkDocument("Ladders", "TBT-GEN-001", "General", "Use ladders safely.", pdf, "21 Dec 2026", listOf(sam, jo))

    /** The words of each page of [talk], as the rulebook lays them out; every one inside its page. */
    private fun laidOut(talk: HsTalkPdf): List<List<String>> = runBlocking {
        val plan = engine.toolboxTalkPlan(talk, talk.signatures.map { it.imageBase64?.let { 40 to 10 } }, "Europe/London")!!
        val texts = plan.layout.pages.map { page -> page.ops.filterIsInstance<LayoutOp.Text>() }
        texts.flatten().zip(plan.textWidths).forEach { (text, width) ->
            assertTrue("$text inside the page", text.x >= 0 && text.x + width <= plan.layout.width && text.baseline > 0 && text.baseline < plan.layout.height)
        }
        texts.map { page -> page.map { it.text } }
    }

    private class Sheet(val texts: List<ToolboxTalkPdfText>, val pages: List<Bitmap>) {
        fun words() = texts.joinToString(" ") { it.text }
        fun dark() = pages.sumOf(::darkOf)
    }

    private fun sheet(document: ToolboxTalkDocument): Sheet {
        val pages = mutableListOf<Bitmap>()
        val texts = ToolboxTalkPdf.drawPages(document, words) { number ->
            assertEquals(pages.size + 1, number)
            Canvas(Bitmap.createBitmap(ToolboxTalkPdf.PAGE_W, ToolboxTalkPdf.PAGE_H, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); pages += it })
        }
        for (text in texts) {
            assertTrue("$text inside the page", text.x >= ToolboxTalkPdf.MARGIN - 1 && text.x + text.width <= ToolboxTalkPdf.PAGE_W - ToolboxTalkPdf.MARGIN + 1)
            assertTrue("$text on the page", text.baseline > 0 && text.baseline < ToolboxTalkPdf.PAGE_H)
        }
        return Sheet(texts, pages)
    }

    /** The app's own writer: the file and every page of it, drawn. */
    private fun <T> written(
        document: ToolboxTalkDocument, picture: suspend (String) -> SignaturePictureRead = { error("nothing to read") }, check: (TalkPdfFile, List<Bitmap>) -> T,
    ): T = runBlocking {
        folder.deleteRecursively()
        val made = ToolboxTalkPdfFiles(words, engine, "Europe/London", nowMs = { 1_798_104_600_000 }, picture = picture) { folder }.write(document, "Ladders")!!
        val pages = ParcelFileDescriptor.open(made.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                (0 until pdf.pageCount).map { number ->
                    pdf.openPage(number).use { page ->
                        Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT) }
                    }
                }
            }
        }
        check(made, pages).also { folder.deleteRecursively() }
    }

    /** Rulebook 1.198.0: a picture that is a document of its own is read first; one that cannot be read, and there is no PDF. */
    @Test fun aSignatureKeptElsewhereIsPrintedOrThereIsNoPdf() {
        val path = "settings/healthSafety_projects_P1_signature_i1__u1"
        val elsewhere = talk.copy(
            pdf = pdf.copy(signatures = pdf.signatures.map { if (it.imageBase64 == null) it else it.copy(imageBase64 = null, imagePath = path) }),
            signers = listOf(sam.copy(imageBase64 = null, imagePath = path), jo),
        )
        for (custom in listOf(false, true)) {
            val asked = mutableListOf<String>()
            val here = written(talk.copy(custom = custom)) { _, pages -> pages.sumOf(::darkOf) }
            assertEquals("$custom", here, written(elsewhere.copy(custom = custom), { asked += it; SignaturePictureRead.Read(ink) }) { _, pages -> pages.sumOf(::darkOf) })
            assertEquals("once, however often it is on the page", listOf(path), asked)
            assertTrue("signed without a picture", written(elsewhere.copy(custom = custom), { SignaturePictureRead.Read(null) }) { _, pages -> pages.sumOf(::darkOf) } < here)
            assertThrows(IOException::class.java) { written(elsewhere.copy(custom = custom), { SignaturePictureRead.NotLoaded }) { _, _ -> } }
        }
    }

    /** Rulebook 1.193.0: a name is printed as it was typed, whole, whatever letters it has, and every one is drawn. */
    @Test fun aNameOfAnyLettersIsWholeOnThePage() {
        val long = "Wolfeschlegelsteinhausenbergerdorffwelchevoralternwarengewissenhaft"
        val names = listOf("\u0141ukasz Wi\u015bniewski", "\u0418\u0432\u0430\u043d \u041f\u0435\u0442\u0440\u043e\u0432", "\u0645\u062d\u0645\u062f \u0639\u0644\u064a", "Kim $long")
        val people = names.mapIndexed { i, name -> name.split(" ").let { (first, last) -> json("""{"id":"n$i","firstName":"$first","surname":"$last"}""") } }
        val signed = names.indices.map { signature("sn$it", "n$it", 1_796_133_900_000) }
        val named = HsTalkPdf(pdf.talk, pdf.issue, signed, people, "C123")
        val words = laidOut(named).flatten()
        for (name in names.take(3)) assertTrue("$name in $words", name in words)
        assertTrue("the long name goes on over the next line, nothing of it lost: $words", words.joinToString("").contains(long))
        assertTrue("$words", words.none { "?" in it || "\u2026" in it })
        written(talk.copy(pdf = named)) { made, pages ->
            assertEquals(made.pages, pages.size)
            assertTrue("something is drawn on each page", pages.all { darkOf(it) > 0 })
        }
    }

    @Test fun aSignedTalkIsTheRulebooksPage() {
        assertEquals(
            listOf(
                "PROJECT", "PLANNER", "TOOLBOX TALK", "REF", "TBT-GEN-001", "Ladders", "TBT-GEN-001", "General H&S", "v2", "Approved",
                "PROJECT", "C123", "WEEK COMMENCING", "W/C 21 Dec 2026", "PRESENTED BY", "Project Planner",
                "PURPOSE", "Use ladders safely.", "KEY CONTROL POINTS", "Three points of contact", "One rung in four",
                "REFERENCES", "Master RAMS  ·  Relevant legislation  ·  Permit to Work (where applicable)",
                "ATTENDEE SIGN-OFF", "NAME", "TRADE", "SIGNATURE", "DATE & TIME", "Sam Site", "Electrician", "1 Dec 2026, 14:05", "Jo Bloggs", "Awaiting",
                "1 of 2 operatives signed.", "Generated by Project Planner · TBT-GEN-001 · v2",
            ),
            laidOut(pdf).single(),
        )
        written(talk) { made, pages ->
            assertEquals(1 to 1, made.pages to pages.size)
            assertTrue("the signature is on it", darkOf(pages.single()) > 50)
        }
        written(talk.copy(pdf = pdf.copy(signatures = listOf(signature("s2", "u2", null))))) { _, pages -> assertEquals("nobody else's ink", 0, darkOf(pages.single())) }
    }

    /** As web: a signed talk's table has the newest signature first, whatever order they are stored in. */
    @Test fun theNewestSignatureIsFirstAndWhoHasNotSignedLast() {
        val people = listOf("Ann Early" to 1_000L, "Jo Bloggs" to null, "Sam Site" to 2_000L, "Lee Late" to 3_000L)
        val names = people.map { it.first }.toSet()
        val shown = laidOut(
            pdf.copy(
                signatures = people.mapIndexed { n, (_, at) -> signature("s$n", "p$n", at) },
                users = people.mapIndexed { n, (name, _) -> json("""{"id":"p$n","firstName":"${name.substringBefore(' ')}","surname":"${name.substringAfter(' ')}"}""") },
            ),
        ).flatten()
        assertEquals(listOf("Lee Late", "Sam Site", "Ann Early", "Jo Bloggs"), shown.filter { it in names })
    }

    @Test fun aLibraryTalkAndTheBlankTemplateHaveNoOne() {
        val library = laidOut(HsTalkPdf(pdf.talk)).single().joinToString(" ")
        assertTrue(library, "PROJECT Library talk WEEK COMMENCING W/C - PRESENTED BY" in library && "DATE & TIME 0 of 1 operatives signed." in library)
        val blank = ToolboxTalkDocument.blank(words)
        val page = laidOut(blank.pdf).single().joinToString(" ")
        for (text in listOf("REF TBT-BLANK", "Toolbox Talk — blank template", "v1 Draft", "Write the purpose of this talk here.", "Key control point 1 Key control point 2 Key control point 3", "0 of 1 operatives signed.")) {
            assertTrue("$text in $page", text in page)
        }
        written(blank) { made, pages -> assertEquals(1 to 1, made.pages to pages.size) }
    }

    @Test fun aLongTalkRunsOnToMorePagesAndLosesNothing() {
        val points = List(40) { "Point $it: check the ladder before every use and never stand on the top three rungs, whatever the hurry" }
        val long = pdf.copy(
            talk = JsonObject(pdf.talk + ("keyPoints" to JsonArray(points.map { JsonPrimitive(it) }))),
            signatures = List(45) { signature("s$it", "p$it", 1_000L + it) }, users = List(45) { json("""{"id":"p$it","firstName":"Person","surname":"Number$it"}""") },
        )
        val pages = laidOut(long)
        assertTrue("${pages.size} pages", pages.size >= 5)
        val words = pages.flatten().filterNot { it.startsWith("Generated by") || it == "PROJECT" || it == "PLANNER" }.joinToString(" ")
        for (point in points) assertTrue(point, point in words)
        for (n in 0 until 45) assertTrue("person $n", "Person Number$n" in pages.flatten())
        assertTrue("45 of 45 operatives signed." in words)
        for (page in pages) {
            assertEquals("a footer a page", 1, page.count { it.startsWith("Generated by") })
            assertEquals("the table's heading on each of its pages", if (page.any { it.startsWith("Person ") }) 1 else 0, page.count { it == "NAME" })
        }
        written(talk.copy(pdf = long)) { made, drawn -> assertEquals(pages.size to pages.size, made.pages to drawn.size) }
    }

    @Test fun anUploadedTalksSheetListsWhoSignedFirst() {
        val ann = sam.copy(userId = "u3", name = "Ann Early", signedText = "30 Nov 2026, 08:00", signedAtMs = 1_000)
        val custom = talk.copy(custom = true, reference = "TBT-7F1C2D3E-0000-4000-8000-1234567890AB", signers = listOf(sam, ann, jo))
        val drawn = sheet(custom)
        val words = drawn.words()
        for (text in listOf("CUSTOM TOOLBOX TALK — SIGNATURES", "WHAT THIS TALK IS", "Trade: General    W/C 21 Dec 2026", "Use ladders safely.", "SIGNATURES & ACKNOWLEDGEMENTS", "Awaiting signature", "2 of 3 operatives signed.")) {
            assertTrue("$text in $words", text in words)
        }
        assertEquals(listOf("Ann Early", "Sam Site", "Jo Bloggs"), drawn.texts.map { it.text }.filter { it in setOf("Ann Early", "Sam Site", "Jo Bloggs") })
        assertTrue("both signatures", drawn.dark() > 200)
    }

    /** A signature sheet of many long names goes on to more pages, a footer on each, and loses nobody. */
    @Test fun aLongSignatureSheetRunsOnToMorePagesAndLosesNothing() {
        val people = List(45) { sam.copy(userId = "u$it", name = "Bartholomew Featherstonehaugh-Cholmondeley Number$it") }
        val drawn = sheet(talk.copy(custom = true, title = "Working at height on a scaffold in wind and rain with a great many people", signers = people))
        assertTrue("${drawn.pages.size} pages", drawn.pages.size >= 5)
        for (n in 0 until 45) assertTrue("person $n", Regex("Number$n\\b") in drawn.words())
        assertTrue("45 of 45 operatives signed." in drawn.words())
        assertEquals("a footer a page", drawn.pages.size, drawn.texts.count { it.text.startsWith("Generated by") })
        for (page in 1..drawn.pages.size) assertTrue(drawn.texts.filter { it.page == page && !it.text.startsWith("Generated") }.all { it.baseline < 802 })
    }

    @Test fun aBrokenSignatureNeverStopsThePdf() {
        for (bad in listOf("not base64 !!!", "", Base64.encodeToString(byteArrayOf(1, 2, 3), Base64.NO_WRAP))) assertNull(ToolboxTalkPdf.signature(bad))
        assertTrue("web's own picture address", ToolboxTalkPdf.signature("data:image/png;base64,$ink") != null)
        assertTrue("Sam Site" in sheet(talk.copy(custom = true, signers = listOf(sam.copy(imageBase64 = "???")))).words())
    }

    @Test fun aSignatureThatCannotBeReadIsALineOnTheRulebooksPage() {
        for ((image, drawn) in listOf("???" to false, "data:image/png;base64,$ink" to true)) {
            written(talk.copy(pdf = pdf.copy(signatures = listOf(signature("s1", "u1", 1_796_133_900_000, image))))) { _, pages -> assertEquals(image, drawn, darkOf(pages.single()) > 50) }
        }
    }

    @Test fun theFileIsAPdfUnderItsOwnName() {
        written(talk) { made, _ ->
            assertEquals("ToolboxTalk-Ladders-1798104600.pdf", made.file.name)
            assertEquals("%PDF", String(made.file.readBytes().copyOfRange(0, 4), Charsets.US_ASCII))
            assertEquals("the signatures are not left beside it", listOf(made.file.name), made.file.parentFile!!.list()!!.toList())
        }
    }

    @Test fun aSignatureSheetsFileHasItsOwnNameToo() {
        written(talk.copy(custom = true)) { made, pages ->
            assertEquals("CustomTBT-Signatures-Ladders-1798104600.pdf", made.file.name)
            assertEquals(made.pages, pages.size)
        }
    }

    private companion object {
        /** How much of [page] is the signature's own black. */
        fun darkOf(page: Bitmap) = (0 until page.height step 2).sumOf { y -> (0 until page.width step 2).count { x -> page.getPixel(x, y) == Color.BLACK } }
    }
}
