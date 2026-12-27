package us.projectplanner.android.ui.site

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsScheduledTalk
import us.projectplanner.android.data.HsScheduledTalks
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.HsTalkPdf
import us.projectplanner.android.data.SignaturePictureRead
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.HealthSafetySignaturePicture
import us.projectplanner.android.rulebook.LayoutOp
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.File
import java.io.IOException

/** One toolbox talk PDF at a time, its name and its temporary file (parity A54). What it draws: `ToolboxTalkPdfTest`. */
@OptIn(ExperimentalCoroutinesApi::class)
class ToolboxTalkPdfsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private val sent = HsTalkPdf.sent(
        json("""{"id":"TBT-GEN-001","title":"Ladders","isGeneral":true,"trades":[],"purpose":"Why","keyPoints":["One"],"status":"approved","version":2,"source":"library","fileURL":"private"}"""),
        json("""{"id":"I1","talkId":"TBT-GEN-001","weekCommencingMs":1797811200000}"""),
        listOf(
            json("""{"id":"s1","issueId":"I1","userId":"u1","status":"signed","signedAtMs":1796133900000,"signatureImageBase64":"ink"}""") to HealthSafetySignaturePicture("ink"),
            json("""{"id":"s2","issueId":"I1","userId":"u2","status":"pending","signedAtMs":null}""") to HealthSafetySignaturePicture(),
        ),
    )
    private val people = listOf(json("""{"id":"U1","firstName":"Sam","surname":"Site"}"""))
    private val issue = HsIssueView(
        "I1", "Ladders", "TBT-GEN-001", "General", false, null, null, "21 Dec 2026", null, "awaiting", 1, purpose = "Why", keyPoints = listOf("One"),
        signers = listOf(HsSignerView("u1", "Sam Site", "Electrician", true, "1 Dec 2026, 14:05")), talkPdf = sent,
    )
    private val page = HealthSafetyPage(SiteJob("j1", "project", "P1", "High Street"), operativeMode = false, issues = listOf(issue), rams = emptyList(), others = emptyList(), pdfPeople = people)
    private val talk = ToolboxTalkDocument.signed(page, issue)!!
    private val file = TalkPdfFile(File("talk.pdf"), 2)

    @Test fun aSignedTalkCarriesTheIssuesOwnFacts() {
        assertEquals(ToolboxTalkDocument("Ladders", "TBT-GEN-001", "General", "Why", sent.copy(users = people, projectLabel = "P1"), "21 Dec 2026", issue.signers), talk)
        assertEquals("before signing it: the talk alone", talk.copy(pdf = HsTalkPdf(sent.talk), weekText = null, signers = emptyList()), ToolboxTalkDocument.of(issue))
        assertEquals("a job without a number", "High Street", ToolboxTalkDocument.signed(page.copy(job = page.job.copy(jobNumber = "")), issue)!!.pdf.projectLabel)
        assertEquals(true, ToolboxTalkDocument.signed(page, issue.copy(customTalk = true))!!.custom)
        assertNull("RAMS, or a talk no longer found", ToolboxTalkDocument.signed(page, issue.copy(talkPdf = null)))
    }

    /** Point 151 (1.188.0): the page is the rulebook's `toolboxTalkPdfLayout`, given the talk, its week, signatures and people. */
    @Test fun theRulebookLaysTheTalkOut() = runTest {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        var silent: String? = null
        val engine = object : RulebookEngine {
            override val state = MutableStateFlow<EngineState>(EngineState.Starting)
            override suspend fun start() = Unit
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
                asked += function to args
                val answer: JsonElement? = when (function) {
                    silent -> null
                    "toolboxTalkPdfLayout" -> json("""{"page":{"width":595,"height":842},"info":{},"pages":[{"number":1,"ops":[{"kind":"text","x":26,"baseline":44,"size":13,"bold":true,"color":"#FFFFFF","text":"PROJECT"},{"kind":"image","ref":"signature:s1","x":1,"y":2,"w":40,"h":10}]}]}""")
                    "siteAuditReportTextWidth" -> JsonPrimitive(61.5)
                    "SITE_AUDIT_REPORT_COLORS" -> json("""{"border":"#EEF0F3"}""")
                    "toolboxTalkPdfSignatureRef" -> JsonPrimitive("signature:" + args[0].jsonPrimitive.content)
                    else -> null
                }
                return answer?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(function)
            }
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
        }
        val plan = engine.toolboxTalkPlan(talk.pdf, listOf(40 to 10, null), "Europe/London")!!
        assertEquals(
            json(
                """{"talk":{"id":"TBT-GEN-001","title":"Ladders","isGeneral":true,"trades":[],"purpose":"Why","keyPoints":["One"],"status":"approved","version":2},
                "issue":{"weekCommencingMs":1797811200000},
                "signatures":[{"id":"s1","userId":"u1","status":"signed","signedAtMs":1796133900000,"image":{"width":40,"height":10}},{"id":"s2","userId":"u2","status":"pending","signedAtMs":null,"image":null}],
                "users":[{"id":"U1","firstName":"Sam","surname":"Site"}],"projectLabel":"P1","timeZone":"Europe/London","drawsAllLetters":true}""",
            ),
            asked.single { it.first == "toolboxTalkPdfLayout" }.second.single(),
        )
        assertEquals(LayoutOp.Image("signature:s1", 1.0, 2.0, 40.0, 10.0), plan.layout.pages.single().ops.last())
        assertEquals(listOf("signature:s1", "signature:s2"), plan.signatureRefs)
        assertEquals(listOf(61.5) to "#EEF0F3", plan.textWidths to plan.missingPictureFill)
        for (function in listOf("toolboxTalkPdfLayout", "siteAuditReportTextWidth", "SITE_AUDIT_REPORT_COLORS", "toolboxTalkPdfSignatureRef")) {
            silent = function
            assertNull("$function without an answer: no page", engine.toolboxTalkPlan(talk.pdf, listOf(40 to 10, null), "Europe/London"))
        }
    }

    /** Rulebook 1.198.0: a picture that is a document of its own is read once and printed; one that cannot be read, and there is no file. */
    @Test fun everySignaturesPictureIsReadBeforeTheFileIsMade() = runTest {
        val path = "settings/healthSafety_projects_P1_signature_i1__u1"
        val elsewhere = talk.copy(
            pdf = talk.pdf.copy(signatures = talk.pdf.signatures.map { if (it.imageBase64 == null) it else it.copy(imageBase64 = null, imagePath = path) }),
            signers = talk.signers.map { if (it.signed) it.copy(imageBase64 = null, imagePath = path) else it },
        )
        val asked = mutableListOf<String>()
        val whole = withPictures(elsewhere) { asked += it; SignaturePictureRead.Read("ink") }
        assertEquals(listOf("ink", null), whole.pdf.signatures.map { it.imageBase64 })
        assertEquals(talk.signers.map { if (it.signed) "ink" else null }, whole.signers.map { it.imageBase64 })
        assertEquals(listOf(path), asked)
        assertEquals("signed without a picture", listOf(null, null), withPictures(elsewhere) { SignaturePictureRead.Read(null) }.pdf.signatures.map { it.imageBase64 })
        assertTrue(runCatching { withPictures(elsewhere) { SignaturePictureRead.NotLoaded } }.exceptionOrNull() is java.io.IOException)
        assertEquals("one in the row is printed as before", talk, withPictures(talk) { error("not asked") })
    }

    /** On a slow line a talk with many signatures takes as long as its slowest picture, not as long as all of them together. */
    @Test fun theSignaturesPicturesAreReadAtTheSameTime() = runTest {
        val signed = talk.pdf.signatures.first()
        val many = talk.copy(pdf = talk.pdf.copy(signatures = List(30) { signed.copy(imageBase64 = null, imagePath = "settings/s$it") }), signers = emptyList())
        val whole = withPictures(many) { delay(2_000); SignaturePictureRead.Read("ink of $it") }
        assertEquals(List(30) { "ink of settings/s$it" }, whole.pdf.signatures.map { it.imageBase64 })
        assertEquals(2_000L, currentTime)
    }

    /** The iPhone's page of a talk still scheduled has no "View signed toolbox talk". */
    @Test fun aTalkStillScheduledHasNoSignedTalkToView() {
        assertEquals(talk, ToolboxTalkDocument.toView(page, issue))
        val waiting = page.copy(issues = emptyList(), scheduled = HsScheduledTalks(talks = listOf(HsScheduledTalk(issue, "Ladders", "Scheduled for 17 Dec 2026, 08:00", "1 recipient"))))
        assertNull(ToolboxTalkDocument.toView(waiting, issue))
    }

    @Test fun oneIsMadeAtATimeThenSharedOrShown() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        val written = mutableListOf<Pair<String, String>>()
        val pdfs = ToolboxTalkPdfs(backgroundScope, { "$it safe" }) { document, name -> written += document.reference to name; gate.await(); file }
        pdfs.make(talk)
        pdfs.make(talk.copy(reference = "second press"))
        assertEquals(TalkPdf.Making("Ladders"), pdfs.state.value)
        gate.complete(Unit)
        assertEquals(TalkPdf.Made(file.file, 2, null), pdfs.state.value)
        assertEquals(listOf("TBT-GEN-001" to "Ladders safe"), written)
        pdfs.done()
        pdfs.make(talk, "Ladders signatures")
        assertEquals(TalkPdf.Made(file.file, 2, "Ladders signatures"), pdfs.state.value)
    }

    /** Known issue #1842: its page says it is on its way, and closed, nothing opens by itself later and the next one can be made. */
    @Test fun closingThePageOfOneOnItsWayStopsIt() = runTest(UnconfinedTestDispatcher()) {
        val gates = List(2) { CompletableDeferred<Unit>() }
        var asked = 0
        var stopped = 0
        val pdfs = ToolboxTalkPdfs(backgroundScope, { it }) { _, _ ->
            try { gates[asked++].await() } catch (e: CancellationException) { stopped++; throw e }
            file
        }
        pdfs.make(talk, "Ladders signatures")
        assertEquals(TalkPdf.Making("Ladders signatures"), pdfs.state.value)
        pdfs.done()
        assertEquals(1, stopped)
        assertNull(pdfs.state.value)
        pdfs.make(talk)
        gates[0].complete(Unit)
        assertEquals("the first one is not taken for it", TalkPdf.Making("Ladders"), pdfs.state.value)
        gates[1].complete(Unit)
        assertEquals(TalkPdf.Made(file.file, 2, null), pdfs.state.value)
    }

    /** A write that cannot be stopped half way ends after its page closed: what it came to is said to nobody. */
    @Test fun whatEndsAfterItsPageClosedOpensNothing() = runTest(UnconfinedTestDispatcher()) {
        for (fails in listOf(true, false)) {
            val onDisk = CompletableDeferred<Unit>()
            val pdfs = ToolboxTalkPdfs(backgroundScope, { it }) { _, _ ->
                withContext(NonCancellable) { onDisk.await() }
                if (fails) throw IOException("full") else file
            }
            pdfs.make(talk, "Ladders signatures")
            pdfs.done()
            onDisk.complete(Unit)
            assertNull(pdfs.state.value)
        }
    }

    @Test fun aFailureIsSaidAndCanBeTriedAgain() = runTest(UnconfinedTestDispatcher()) {
        var name: String? = "Ladders"
        val pdfs = ToolboxTalkPdfs(backgroundScope, { name }) { _, _ -> throw IOException("full") }
        pdfs.make(talk)
        assertEquals(TalkPdf.Failed, pdfs.state.value)
        pdfs.done()
        assertNull(pdfs.state.value)
        name = null
        pdfs.make(talk)
        assertEquals("no file without the rulebook's name", TalkPdf.RulesUnavailable, pdfs.state.value)
        val noPage = ToolboxTalkPdfs(backgroundScope, { it }) { _, _ -> null }
        noPage.make(talk)
        assertEquals("nor without its page", TalkPdf.RulesUnavailable, noPage.state.value)
    }

    @Test fun theFileHasTheIPhonesName() {
        assertEquals("ToolboxTalk-Working_at_Height-1798104600.pdf", ToolboxTalkPdfFiles.fileName(false, "Working at Height", 1_798_104_600_999))
        assertEquals("CustomTBT-Signatures-Hot-works-1798104600.pdf", ToolboxTalkPdfFiles.fileName(true, "Hot-works", 1_798_104_600_000))
    }

    /** The title in the name is the rulebook's: safe (`fileNameSafeText`), then shortened to 60 characters (`fileNameWithin`, 1.201.0). */
    @Test fun aLongTitleIsShortenedByTheRulebook() = runTest {
        val answers = mutableMapOf<String, (JsonArray) -> JsonElement>("fileNameSafeText" to { JsonPrimitive("Hot-works") }, "fileNameWithin" to { JsonPrimitive("Hot") })
        val asked = mutableListOf<Pair<String, JsonArray>>()
        val engine = object : RulebookEngine {
            override val state = MutableStateFlow<EngineState>(EngineState.Starting)
            override suspend fun start() = Unit
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
                asked += function to args
                return answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned")
            }
            override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
        }
        assertEquals("Hot", ToolboxTalkPdfFiles.safeTitle(engine, "Hot/works"))
        assertEquals(
            listOf("fileNameSafeText" to JsonArray(listOf(JsonPrimitive("Hot/works"))), "fileNameWithin" to JsonArray(listOf(JsonPrimitive("Hot-works"), JsonPrimitive(60)))), asked,
        )
        for (function in listOf("fileNameSafeText", "fileNameWithin")) {
            val kept = answers.remove(function)!!
            assertNull(function, ToolboxTalkPdfFiles.safeTitle(engine, "Hot/works"))
            answers[function] = kept
        }
        answers["fileNameSafeText"] = { it[0] }
        answers["fileNameWithin"] = { JsonPrimitive(it[0].jsonPrimitive.content.take(it[1].jsonPrimitive.content.toInt())) }
        val title = ToolboxTalkPdfFiles.safeTitle(engine, "é".repeat(300))!!
        assertEquals("a very long title still fits a file name", "ToolboxTalk-${"é".repeat(60)}-1.pdf", ToolboxTalkPdfFiles.fileName(false, title, 1_000))
    }

    @Test fun signingOutRemovesEveryTalkPdfAndNothingElse() = runBlocking {
        val uid = MutableStateFlow<String?>("ada")
        for (name in listOf("toolbox-talk-1", "view-2")) File(temp.root, name).apply { mkdirs() }
        val watching = launch { ToolboxTalkPdfFiles.clearWhenSignedOut(uid) { temp.root } }
        uid.subscriptionCount.first { it > 0 }
        yield()
        assertEquals(setOf("toolbox-talk-1", "view-2"), temp.root.list()!!.toSet())
        uid.value = null
        withTimeout(5_000) { while (File(temp.root, "toolbox-talk-1").exists()) yield() }
        assertEquals(listOf("view-2"), temp.root.list()!!.toList())
        watching.cancel()
    }
}
