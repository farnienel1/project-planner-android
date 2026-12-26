package us.projectplanner.android.ui.pay.claims

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.data.DownloadAnswer
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text
import java.io.File
import java.io.IOException

/**
 * What is drawn into a personal site audit's PDF (iOS `PersonalSiteAuditPDF.makeData`, web `buildPersonalSiteAuditPdf`), shared from its
 * page or attached to a claim: a photo that cannot be fetched, read or held in memory has the rulebook's note in its place.
 */
class AuditCopyPdfTest {
    @get:Rule val temp = TemporaryFolder()

    private val rows = """{"title":"Site audit","lines":["Job number: J-77"],"items":[
        {"heading":"1. Crack","lines":["Wall"],"imagePath":"audits/crack.jpg"},
        {"heading":"2. Paint","lines":[],"imagePath":"audits/paint.jpg"},
        {"heading":"3. Note","lines":["No photo"],"imagePath":""}]}"""

    private inner class Engine(private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when (function) {
            in silent -> RuleAnswer.NoAnswer("silent: $function")
            "personalSiteAuditPdfRows" -> RuleAnswer.Value(Json.parseToJsonElement(rows))
            "SITE_AUDIT_PDF_PHOTO_SPEC" -> RuleAnswer.Value(Json.parseToJsonElement("""{"maxLongEdge":1280,"quality":0.85}"""))
            "PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE" -> RuleAnswer.Value(JsonPrimitive(NOTE))
            "storedFileTarget" -> RuleAnswer.Value(JsonObject(mapOf("kind" to JsonPrimitive("url"), "url" to args[0])))
            "detectUploadContentType" -> RuleAnswer.Value(JsonPrimitive("image/jpeg"))
            else -> RuleAnswer.NoAnswer("not canned: $function")
        }
    }

    /** What was drawn, in order; [photo] is what drawing one comes to. */
    private class Sheet(val maxLongEdge: Int, private val photo: (String) -> Boolean) : AuditCopySheet {
        val drawn = mutableListOf<String>()
        override fun title(value: String) { drawn += "title $value" }
        override fun line(value: String) { drawn += "line $value" }
        override fun heading(value: String) { drawn += "heading $value" }
        override fun photo(file: File): Boolean = file.readText().let { name -> photo(name).also { if (it) drawn += "photo $name" } }
        override fun note(value: String) { drawn += "note $value" }
        override fun write(file: File) = file.writeText("pdf")
    }

    private var sheet: Sheet? = null
    private val viewer get() = File(temp.root, "viewer")

    private suspend fun made(
        engine: Engine = Engine(), offline: String? = null,
        copyFile: (File, JsonObject) -> File = { dir, audit -> auditCopyFile(dir, audit.text("id")) },
        photo: (String) -> Boolean = { true },
    ): AuditCopyMade {
        val fetcher = StoredFileFetcher(engine, { error("no link is asked for") }, { url, into ->
            if (url == offline) throw IOException("offline")
            into.writeText(url)
            DownloadAnswer(200, "image/jpeg")
        }, { viewer })
        return AuditCopyPdf(engine, fetcher, "Europe/London", { File(temp.root, "copies") }, copyFile) { _, edge -> Sheet(edge, photo).also { sheet = it } }
            .makeChecked(JsonObject(mapOf("id" to JsonPrimitive("a1"), "date" to JsonPrimitive("2026-12-08"))))
    }

    private fun drawn(crack: String, paint: String) = listOf(
        "title Site audit", "line Job number: J-77", "heading 1. Crack", "line Wall", crack, "heading 2. Paint", paint, "heading 3. Note", "line No photo",
    )

    @Test fun everyPhotoIsDrawnUnderItsWords() = runTest {
        val copy = made() as AuditCopyMade.Made
        assertEquals("pdf", copy.file.readText())
        assertEquals(drawn("photo audits/crack.jpg", "photo audits/paint.jpg"), sheet!!.drawn)
        assertEquals("`SITE_AUDIT_PDF_PHOTO_SPEC`", 1280, sheet!!.maxLongEdge)
        assertTrue("the fetched photos are gone", viewer.listFiles().orEmpty().isEmpty())
    }

    @Test fun theCopyIsWrittenToTheFileItsPageAsksFor() = runTest {
        assertTrue("a claim's own copy", (made() as AuditCopyMade.Made).file.name.startsWith("site-audit-a1-"))
        val shared = (made(copyFile = ::personalAuditPdfFile) as AuditCopyMade.Made).file
        assertEquals("personal-site-audit-2026-12-08.pdf", shared.name)
        assertEquals("pdf", shared.readText())
    }

    @Test fun aPhotoThatCannotBeReadHasTheRulebooksNoteInItsPlace() = runTest {
        val expected = drawn("note $NOTE", "photo audits/paint.jpg")
        assertTrue(made(offline = "audits/crack.jpg") is AuditCopyMade.Made)
        assertEquals("not fetched", expected, sheet!!.drawn)
        assertTrue(made { it != "audits/crack.jpg" } is AuditCopyMade.Made)
        assertEquals("no picture", expected, sheet!!.drawn)
        assertTrue(made { if (it == "audits/crack.jpg") throw OutOfMemoryError() else true } is AuditCopyMade.Made)
        assertEquals("no memory for it", expected, sheet!!.drawn)
    }

    @Test fun noAnswerIsNoRulesAndNothingIsDrawn() = runTest {
        for (silent in listOf("personalSiteAuditPdfRows", "SITE_AUDIT_PDF_PHOTO_SPEC", "PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE", "storedFileTarget")) {
            sheet = null
            assertEquals(silent, AuditCopyMade.RulesUnavailable, made(Engine(setOf(silent))))
            assertEquals(silent, null, sheet)
            assertTrue(silent, viewer.listFiles().orEmpty().isEmpty())
        }
    }

    private companion object {
        const val NOTE = "This file could not be read when the report was made. Open it in the app."
    }
}
