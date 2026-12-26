package us.projectplanner.android.ui.site

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DrawingLayout
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.File

/**
 * The site audit report's controller (parity A53, iOS `SiteAuditDetailView.buildPDFPreview` / `SiteAuditPDFBuilder.makePDF`)
 * against canned rulebook answers: what it passes to `siteAuditReportInput` (the organisation zone, the parsed audit,
 * the job, the size of each photo that loaded and of the logo; nothing for a photo that did not), that it draws exactly
 * `siteAuditReportLayout`'s answer with `siteAuditReportTextWidth`'s widths, and that any missing rulebook answer gives
 * "Couldn't load the rules — try again" with Try again, never a guessed PDF. The real answers: `SiteAuditReportRulesTest`
 * (emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteAuditReportControllerTest {
    private class Engine(val answers: MutableMap<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private val layout = Json.parseToJsonElement(
        """{"page":{"width":595.28,"height":841.89},"fileName":"SiteAudit_P1_Snags_7Dec26.pdf","reference":"SA-P1-1",
            "pages":[{"number":1,"ops":[
              {"kind":"text","x":32,"baseline":40,"size":9,"bold":true,"color":"#D9DCE3","text":"SITE AUDIT REPORT"},
              {"kind":"image","ref":"i1","x":46,"y":250,"w":200,"h":150},
              {"kind":"text","x":32,"baseline":800,"size":9,"bold":false,"color":"#6B7280","text":"Page 1 of 1"}]}]}""",
    )

    private val audit = Json.parseToJsonElement(
        """{"id":"a1","projectJobNumber":"P1","projectName":"High Street","type":"Snags","authorName":"Bo Boss","dateMs":1796601600000,
            "createdAtMs":1796634000000,"items":[
              {"id":"i1","title":"Crack","imageURL":"https://files.test/crack.jpg"},
              {"id":"i2","title":"Paint","imageURL":"https://files.test/gone.jpg"},
              {"id":"i3","title":"Note","imageURL":null}]}""",
    ).jsonObject

    private val job = Json.parseToJsonElement("""{"clientName":"RED Construction","addressLine1":"1 Carnaby Street","addressLine2":null,"townCity":"London","postcode":"W1F 9QY"}""").jsonObject

    private fun engine() = Engine(
        mutableMapOf(
            "siteAuditReportInput" to { a -> JsonObject(mapOf("composed" to JsonPrimitive(true), "request" to a[0])) },
            "siteAuditReportLayout" to { _ -> layout },
            "siteAuditReportTextWidth" to { a -> JsonPrimitive(if ((a[0] as JsonPrimitive).content == "Page 1 of 1") 41.5 else 88.0) },
            // As the rulebook: a photo is gone when its file is (404), or came and is no picture; anything else may load next time.
            "siteAuditPhotoAnswer" to { a ->
                val answer = a[0].jsonObject
                JsonPrimitive(if (answer["drawable"] == JsonPrimitive(false) || answer["status"] == JsonPrimitive(404)) "never" else "tryAgain")
            },
            // Words when a photo is a grey box, nothing when every photo is in the PDF.
            "siteAuditPdfPhotosNotice" to { a ->
                fun count(name: String) = a[0].jsonObject.getValue(name).jsonPrimitive.content
                val gone = count("photosUnreadable")
                if (count("photosNotDrawn") == "0") JsonNull
                else JsonPrimitive("${count("photosNotDrawn")} of ${count("photos")} missing" + (if (gone == "0") "" else ", $gone gone"))
            },
            "SITE_AUDIT_PDF_PHOTO_SPEC" to { _ -> Json.parseToJsonElement("""{"maxLongEdge":1280,"quality":0.85}""") },
            // Constants come through `batch` with the constant's name (`RulebookEngine.constant`).
            "SITE_AUDIT_REPORT_COLORS" to { _ -> Json.parseToJsonElement("""{"ink":"#0B1020","border":"#EEF0F3"}""") },
        ),
    )

    private class Pictures(private val dir: File, private val answers: Map<String, (File) -> PictureLoad>) : ReportPictureLoader {
        val asked = mutableListOf<String>()
        val files = mutableListOf<File>()
        override suspend fun load(url: String): PictureLoad {
            asked += url
            val file = File.createTempFile("pic", ".jpg", dir).also { files += it }
            return answers[url]?.invoke(file) ?: PictureLoad.Missing().also { file.delete() }
        }
    }

    private class Writer : ReportPdfWriter {
        var drew: Triple<DrawingLayout, List<Double>, Map<String, File>>? = null
        var fill: String? = null
        var maxLongEdge: Int? = null
        var answer: File? = File("SiteAudit.pdf")
        var greyBoxes: Set<String> = emptySet()
        override suspend fun write(layout: DrawingLayout, textWidths: List<Double>, pictures: Map<String, File>, missingPictureFill: String, maxLongEdge: Int): WrittenReport? {
            drew = Triple(layout, textWidths, pictures)
            fill = missingPictureFill
            this.maxLongEdge = maxLongEdge
            return answer?.let { WrittenReport(it, greyBoxes) }
        }
    }

    private fun dir() = kotlin.io.path.createTempDirectory("report").toFile()

    private fun loaded(w: Int, h: Int, drawable: Boolean = true): (File) -> PictureLoad = { PictureLoad.Loaded(ReportPicture(it, w, h, drawable)) }

    private fun controller(
        scope: TestScope,
        engine: Engine,
        pictures: ReportPictureLoader,
        writer: ReportPdfWriter,
        logo: Answered<String>? = Answered("https://files.test/logo.png"),
    ) = SiteAuditReportController(engine, scope, pictures, writer, "Europe/London", "Raccord MEP", { logo })

    private fun request(engine: Engine): JsonObject =
        engine.asked.first { it.first == "siteAuditReportInput" }.second[0].jsonObject

    @Test fun theRulebookComposesLaysOutAndTheOpsAreDrawnThenShared() = runTest {
        val engine = engine()
        val pictures = Pictures(dir(), mapOf("https://files.test/crack.jpg" to loaded(1170, 2532), "https://files.test/logo.png" to loaded(400, 300)))
        val writer = Writer()
        val c = controller(this, engine, pictures, writer)
        c.share(audit, job)
        assertTrue(c.ui.value.preparing)
        advanceUntilIdle()

        assertEquals(setOf("https://files.test/crack.jpg", "https://files.test/gone.jpg", "https://files.test/logo.png"), pictures.asked.toSet())
        val sent = request(engine)
        assertEquals(JsonPrimitive("Europe/London"), sent["timeZone"])
        assertEquals(JsonPrimitive("Raccord MEP"), sent["organizationName"])
        assertEquals("a font for every letter (1.193.0)", JsonPrimitive(true), sent["drawsAllLetters"])
        assertEquals(job, sent["job"])
        assertEquals(audit, sent["audit"])
        // Only the photo that loaded has a size; the rulebook gives the others `SITE_AUDIT_REPORT_MISSING_PHOTO`.
        assertEquals(Json.parseToJsonElement("""{"i1":{"width":1170,"height":2532}}"""), sent["photos"])
        assertEquals(Json.parseToJsonElement("""{"width":400,"height":300}"""), sent["logo"])
        // The layout is asked with the input the rulebook composed, and drawn as answered.
        val layoutAsked = engine.asked.first { it.first == "siteAuditReportLayout" }.second[0].jsonObject
        assertEquals(JsonPrimitive(true), layoutAsked["composed"])
        val (drawnLayout, widths, files) = writer.drew!!
        assertEquals("SiteAudit_P1_Snags_7Dec26.pdf", drawnLayout.fileName)
        assertEquals(listOf(88.0, 41.5), widths)
        assertEquals(setOf("i1", "logo"), files.keys)
        // The grey box of a photo that did not load is `SITE_AUDIT_REPORT_COLORS.border`.
        assertEquals("#EEF0F3", writer.fill)
        assertEquals("`SITE_AUDIT_PDF_PHOTO_SPEC`", 1280, writer.maxLongEdge)
        // A photo is missing: said before anything is shared.
        assertNull(c.ui.value.share)
        assertEquals("1 of 2 missing", c.ui.value.missingPhotos)
        c.shareAnyway()
        assertEquals(File("SiteAudit.pdf"), c.ui.value.share)
        assertNull(c.ui.value.missingPhotos)
        assertFalse(c.ui.value.preparing)
        assertNull(c.ui.value.notice)
        // The downloaded pictures are removed once the PDF is written.
        assertTrue(pictures.files.none(File::exists))

        c.shared()
        assertNull(c.ui.value.share)
    }

    private val both = mapOf("https://files.test/crack.jpg" to loaded(4, 3), "https://files.test/gone.jpg" to loaded(3, 4))

    @Test fun aPdfWithEveryPhotoIsSharedAtOnce() = runTest {
        val c = controller(this, engine(), Pictures(dir(), both), Writer())
        c.share(audit, job)
        advanceUntilIdle()
        assertEquals(File("SiteAudit.pdf"), c.ui.value.share)
        assertNull(c.ui.value.missingPhotos)
    }

    /** Known issue #77 (3): the PDF is made as the audit opens, so Share has it at once and makes none; an audit changed since gets its own. */
    @Test fun aPdfMadeAheadIsSharedAtOnceAndMadeAgainForAChangedAudit() = runTest {
        val pictures = Pictures(dir(), both)
        val writer = Writer().apply { answer = File.createTempFile("SiteAudit", ".pdf", dir()) }
        val first = writer.answer!!
        val c = controller(this, engine(), pictures, writer, logo = Answered(null))
        c.prepare(audit, job)
        assertFalse("nothing is said while it is made ahead", c.ui.value.preparing)
        advanceUntilIdle()
        val asked = pictures.asked.size
        assertEquals(SiteAuditReportUi(), c.ui.value)
        c.prepare(audit, job)
        c.share(audit, job)
        advanceUntilIdle()
        assertEquals("the photos are fetched once", asked, pictures.asked.size)
        assertEquals(first, c.ui.value.share)
        c.shared()

        val changed = JsonObject(audit + ("customTitle" to JsonPrimitive("Riser")))
        writer.answer = File.createTempFile("SiteAudit", ".pdf", dir())
        c.prepare(changed, job)
        c.share(changed, job)
        assertTrue("Share waits for the one being made", c.ui.value.preparing)
        advanceUntilIdle()
        assertEquals(writer.answer, c.ui.value.share)
        assertEquals("one PDF of the changed audit", asked * 2, pictures.asked.size)
    }

    /** One made ahead with photos missing is made again on Share, as iOS: they may load now. One that could not be made is too. */
    @Test fun aPdfMadeAheadWithoutItsPhotosIsMadeAgain() = runTest {
        val answers = mutableMapOf("https://files.test/crack.jpg" to loaded(4, 3))
        val writer = Writer().apply { answer = null }
        val c = controller(this, engine(), Pictures(dir(), answers), writer, logo = Answered(null))
        c.prepare(audit, job)
        advanceUntilIdle()
        assertNull("not said before it is asked for", c.ui.value.notice)
        val pdf = File.createTempFile("SiteAudit", ".pdf", dir())
        writer.answer = pdf
        c.prepare(JsonObject(audit + ("customTitle" to JsonPrimitive("Riser"))), job)
        advanceUntilIdle()
        assertNull(c.ui.value.missingPhotos)
        answers["https://files.test/gone.jpg"] = loaded(3, 4)
        c.share(JsonObject(audit + ("customTitle" to JsonPrimitive("Riser"))), job)
        advanceUntilIdle()
        assertEquals(pdf, c.ui.value.share)
        assertNull(c.ui.value.missingPhotos)
    }

    /** A photo that loaded and then could not be decoded while it was drawn is a grey box too: counted once the PDF is written. */
    @Test fun aPhotoThatCouldNotBeDrawnIntoThePdfIsCounted() = runTest {
        val c = controller(this, engine(), Pictures(dir(), both), Writer().apply { greyBoxes = setOf("i2", LOGO) })
        c.share(audit, job)
        advanceUntilIdle()
        assertNull(c.ui.value.share)
        assertEquals("1 of 2 missing, 1 gone", c.ui.value.missingPhotos)
        c.shareAnyway()
        assertEquals(File("SiteAudit.pdf"), c.ui.value.share)
    }

    @Test fun cancelSharesNothingAndTheNextTapAsksAgain() = runTest {
        val c = controller(this, engine(), Pictures(dir(), emptyMap()), Writer())
        c.share(audit, job)
        advanceUntilIdle()
        assertEquals("2 of 2 missing", c.ui.value.missingPhotos)
        c.cancelShare()
        assertNull(c.ui.value.missingPhotos)
        c.shareAnyway()
        assertNull("the question is gone", c.ui.value.share)
        c.share(audit, job)
        advanceUntilIdle()
        assertEquals("2 of 2 missing", c.ui.value.missingPhotos)
    }

    /** The PDF of an audit just submitted: its photos are looked for again before it is shared, as on the iPhone. */
    @Test fun aMadePdfWithPhotosMissingIsMadeAgainWhenShared() = runTest {
        val pdf = File.createTempFile("SiteAudit", ".pdf", dir())
        var answers: Map<String, (File) -> PictureLoad> = emptyMap()
        val dir = dir()
        val c = controller(this, engine(), { url -> answers[url]?.invoke(File.createTempFile("pic", ".jpg", dir)) ?: PictureLoad.Missing() }, Writer().apply { answer = pdf }, logo = Answered(null))
        var asked = 0
        val ask: suspend () -> SiteAuditReportAsk = { asked++; SiteAuditReportAsk.Ready(audit, job) }
        c.make(ask)
        advanceUntilIdle()
        assertEquals("nothing is said before Share", SiteAuditReportUi(made = pdf, madeItems = 3), c.ui.value)
        c.shareMade(ask)
        advanceUntilIdle()
        assertEquals("2 of 2 missing", c.ui.value.missingPhotos)
        c.cancelShare()
        answers = both
        c.shareMade(ask)
        advanceUntilIdle()
        assertEquals(pdf, c.ui.value.share)
        assertNull(c.ui.value.missingPhotos)
        assertEquals(3, asked)
    }

    /** The audit has been saved since, so it is off this phone: the PDF already made can still be shared, once asked. */
    @Test fun aMadePdfThatCannotBeMadeAgainIsAskedAbout() = runTest {
        val pdf = File.createTempFile("SiteAudit", ".pdf", dir())
        val c = controller(this, engine(), Pictures(dir(), emptyMap()), Writer().apply { answer = pdf }, logo = Answered(null))
        c.make { SiteAuditReportAsk.Ready(audit, job) }
        advanceUntilIdle()
        c.shareMade { SiteAuditReportAsk.Failed }
        advanceUntilIdle()
        assertEquals(SiteAuditReportUi(made = pdf, madeItems = 3, missingPhotos = "2 of 2 missing"), c.ui.value)
        c.shareAnyway()
        assertEquals(pdf, c.ui.value.share)
        c.shared()
        // Swept from the viewer folder: there is nothing left to share.
        pdf.delete()
        c.shareMade { SiteAuditReportAsk.Failed }
        advanceUntilIdle()
        assertEquals(SiteAuditReportNotice.Failed, c.ui.value.notice)
        assertNull(c.ui.value.missingPhotos)
    }

    @Test fun noLogoAndAnUndecodableLogoGiveTheBadge() = runTest {
        for (logo in listOf(Answered<String>(null), Answered("https://files.test/logo.pdf"))) {
            val engine = engine()
            val pictures = Pictures(dir(), mapOf("https://files.test/logo.pdf" to loaded(612, 792, drawable = false)))
            val writer = Writer()
            controller(this, engine, pictures, writer, logo).share(audit, null)
            advanceUntilIdle()
            assertEquals(JsonNull, request(engine)["logo"])
            assertEquals(JsonNull, request(engine)["job"])
            assertFalse(LOGO in writer.drew!!.third)
        }
    }

    @Test fun aPhotoThePhoneCannotDecodeKeepsItsHeaderShapeAndIsTheGreyBox() = runTest {
        val engine = engine()
        val pictures = Pictures(dir(), mapOf("https://files.test/crack.jpg" to loaded(4032, 3024, drawable = false)))
        val writer = Writer()
        val c = controller(this, engine, pictures, writer)
        c.share(audit, job)
        advanceUntilIdle()
        assertEquals(Json.parseToJsonElement("""{"i1":{"width":4032,"height":3024}}"""), request(engine)["photos"])
        assertFalse("i1" in writer.drew!!.third)
        assertEquals("the grey box is counted, as one that never can be shown", "2 of 2 missing, 1 gone", c.ui.value.missingPhotos)
    }

    /** 1.187.0: photos that are gone are told from photos that did not load this time; the rulebook is asked about each one. */
    @Test fun photosThatAreGoneAreToldFromPhotosThatDidNotLoad() = runTest {
        fun missing(status: Int?): (File) -> PictureLoad = { it.delete(); PictureLoad.Missing(status) }
        for ((first, second, said) in listOf(
            Triple(404, null, "2 of 2 missing, 1 gone"), Triple(404, 404, "2 of 2 missing, 2 gone"),
            Triple(503, null, "2 of 2 missing"), Triple(200, 401, "2 of 2 missing, 1 gone"),
        )) {
            val engine = engine()
            val c = controller(this, engine, Pictures(dir(), mapOf("https://files.test/crack.jpg" to missing(first), "https://files.test/gone.jpg" to missing(second))), Writer())
            c.share(audit, job)
            advanceUntilIdle()
            assertEquals("$first and $second", said, c.ui.value.missingPhotos)
            assertEquals("the phone's own words", JsonPrimitive("phone"), engine.asked.first { it.first == "siteAuditPdfPhotosNotice" }.second[0].jsonObject["device"])
        }
    }

    @Test fun aSlowPhotoStopsAtTwentySecondsAndIsMissing() = runTest {
        val engine = engine()
        val slow = object : ReportPictureLoader {
            override suspend fun load(url: String): PictureLoad {
                delay(SiteAuditReportController.PHOTO_TIMEOUT_MS + 1)
                return PictureLoad.Missing()
            }
        }
        val c = controller(this, engine, slow, Writer())
        c.share(audit, job)
        advanceUntilIdle()
        assertEquals(JsonObject(emptyMap()), request(engine)["photos"])
        assertEquals(JsonNull, request(engine)["logo"])
        assertEquals("2 of 2 missing", c.ui.value.missingPhotos)
    }

    @Test fun noRulebookAnswerIsNeverAGuessedPdf() = runTest {
        // Asked once the PDF is drawn: what was drawn is deleted again.
        val afterDrawing = setOf("siteAuditPhotoAnswer", "siteAuditPdfPhotosNotice")
        for (missing in listOf("siteAuditReportInput", "siteAuditReportLayout", "siteAuditReportTextWidth", "SITE_AUDIT_REPORT_COLORS", "siteAuditPhotoAnswer", "siteAuditPdfPhotosNotice", "SITE_AUDIT_PDF_PHOTO_SPEC")) {
            val engine = engine().also { it.answers.remove(missing) }
            val drawn = File.createTempFile("SiteAudit", ".pdf", dir())
            val writer = Writer().apply { answer = drawn }
            val c = controller(this, engine, Pictures(dir(), if (missing == "siteAuditPhotoAnswer") emptyMap() else both), writer)
            c.share(audit, job)
            advanceUntilIdle()
            if (missing in afterDrawing) assertFalse(missing, drawn.exists()) else assertNull(missing, writer.drew)
            assertNull(c.ui.value.share)
            assertNull(missing, c.ui.value.made)
            val notice = c.ui.value.notice as SiteAuditReportNotice.RulesUnavailable
            // Try again builds it again once the rulebook answers.
            engine().answers[missing]?.let { engine.answers[missing] = it }
            notice.retry()
            advanceUntilIdle()
            if (c.ui.value.missingPhotos != null) c.shareAnyway()
            assertEquals(drawn, c.ui.value.share)
        }
    }

    @Test fun aLayoutThatIsNotALayoutIsNoAnswer() = runTest {
        val engine = engine().also { it.answers["siteAuditReportLayout"] = { _ -> JsonObject(mapOf("pages" to JsonArray(emptyList()))) } }
        val writer = Writer()
        val c = controller(this, engine, Pictures(dir(), emptyMap()), writer)
        c.share(audit, job)
        advanceUntilIdle()
        assertTrue(c.ui.value.notice is SiteAuditReportNotice.RulesUnavailable)
        assertNull(writer.drew)
    }

    @Test fun noAnswerForTheLogoOrAPictureIsNoRules() = runTest {
        val cases = listOf<Pair<Answered<String>?, Map<String, (File) -> PictureLoad>>>(
            null to emptyMap(),
            Answered<String>(null) to mapOf("https://files.test/crack.jpg" to { f: File -> f.delete(); PictureLoad.RulesUnavailable }),
        )
        for ((logo, answers) in cases) {
            val engine = engine()
            val writer = Writer()
            val c = controller(this, engine, Pictures(dir(), answers), writer, logo)
            c.share(audit, job)
            advanceUntilIdle()
            assertTrue(c.ui.value.notice is SiteAuditReportNotice.RulesUnavailable)
            assertTrue(engine.asked.none { it.first == "siteAuditReportInput" })
            assertNull(writer.drew)
        }
    }

    @Test fun aPdfThatCannotBeWrittenSaysSoAndSharesNothing() = runTest {
        val writer = Writer().apply { answer = null }
        val c = controller(this, engine(), Pictures(dir(), emptyMap()), writer)
        c.share(audit, job)
        advanceUntilIdle()
        assertEquals(SiteAuditReportNotice.Failed, c.ui.value.notice)
        assertNull(c.ui.value.share)
    }

    @Test fun atMostSixPhotosDownloadAtOnceAndEachHasItsOwnTwentySeconds() = runTest {
        val many = JsonObject(audit + ("items" to JsonArray((1..14).map { n ->
            Json.parseToJsonElement("""{"id":"p$n","title":"T$n","imageURL":"https://files.test/$n.jpg"}""")
        })))
        var running = 0
        var most = 0
        val dir = dir()
        val slowButInTime = object : ReportPictureLoader {
            override suspend fun load(url: String): PictureLoad {
                running += 1
                most = maxOf(most, running)
                // Each takes 15 s: 14 photos need three turns (45 s in all), but none is over its own 20 s.
                delay(15_000)
                running -= 1
                return PictureLoad.Loaded(ReportPicture(File.createTempFile("photo", ".jpg", dir), 4, 3, true))
            }
        }
        val engine = engine()
        controller(this, engine, slowButInTime, Writer(), Answered(null)).share(many, job)
        advanceUntilIdle()
        assertEquals(SiteAuditReportController.MAX_PARALLEL_PHOTOS, most)
        assertEquals(14, request(engine)["photos"]!!.jsonObject.size)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun twoItemsWithTheSameIdLeaveNoFileBehind() = runTest {
        val twice = JsonObject(audit + ("items" to Json.parseToJsonElement(
            """[{"id":"i1","title":"A","imageURL":"https://files.test/a.jpg"},{"id":"i1","title":"B","imageURL":"https://files.test/b.jpg"}]""",
        )))
        val pictures = Pictures(dir(), mapOf("https://files.test/a.jpg" to loaded(4, 3), "https://files.test/b.jpg" to loaded(3, 4)))
        val engine = engine()
        controller(this, engine, pictures, Writer(), Answered(null)).share(twice, job)
        advanceUntilIdle()
        assertEquals(2, pictures.files.size)
        assertTrue(pictures.files.none(File::exists))
        assertEquals(Json.parseToJsonElement("""{"i1":{"width":4,"height":3}}"""), request(engine)["photos"])
    }

    @Test fun aSecondTapWhilePreparingIsIgnored() = runTest {
        val engine = engine()
        val c = controller(this, engine, Pictures(dir(), emptyMap()), Writer())
        c.share(audit, job)
        c.share(audit, job)
        advanceUntilIdle()
        assertEquals(1, engine.asked.count { it.first == "siteAuditReportInput" })
    }

    private companion object {
        const val LOGO = SiteAuditReportController.LOGO_REF
    }

    /** Known issue #696 (1): the PDF of an audit just submitted is made at once and shared when asked, without making it again. */
    @Test fun aMadePdfIsSharedOnlyWhenAskedAndMadeAgainOnceItIsGone() = runTest {
        val pdf = File.createTempFile("SiteAudit", ".pdf", dir())
        val writer = Writer().apply { answer = pdf }
        val c = controller(this, engine(), Pictures(dir(), both), writer, logo = Answered(null))
        var asked = 0
        val ask: suspend () -> SiteAuditReportAsk = { asked++; SiteAuditReportAsk.Ready(audit, job) }
        c.make(ask)
        assertTrue(c.ui.value.preparing)
        advanceUntilIdle()
        assertEquals(SiteAuditReportUi(made = pdf, madeItems = 3), c.ui.value)
        c.shareMade(ask)
        assertEquals(pdf, c.ui.value.share)
        assertEquals(1, asked)
        c.shared()
        // Swept from the viewer folder after an hour.
        pdf.delete()
        c.shareMade(ask)
        advanceUntilIdle()
        assertEquals(2, asked)
        assertEquals(pdf, c.ui.value.share)
    }

    @Test fun whatCannotBeAskedIsSaid() = runTest {
        val c = controller(this, engine(), Pictures(dir(), emptyMap()), Writer(), logo = Answered(null))
        c.make { SiteAuditReportAsk.Failed }
        advanceUntilIdle()
        assertEquals(SiteAuditReportUi(notice = SiteAuditReportNotice.Failed), c.ui.value)
        var answers = false
        c.make { if (answers) SiteAuditReportAsk.Ready(audit, job) else SiteAuditReportAsk.RulesUnavailable }
        advanceUntilIdle()
        answers = true
        (c.ui.value.notice as SiteAuditReportNotice.RulesUnavailable).retry()
        advanceUntilIdle()
        assertNotNull(c.ui.value.made)
        assertNull("made, not shared", c.ui.value.share)
    }
}
