package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsScheduledTalk
import us.projectplanner.android.data.HsScheduledTalks
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.HsTalkFacts
import us.projectplanner.android.data.SiteJob
import java.io.File
import java.io.IOException

/** One toolbox talk PDF at a time, its name and its temporary file (parity A54). What it draws: `ToolboxTalkPdfTest`. */
@OptIn(ExperimentalCoroutinesApi::class)
class ToolboxTalkPdfsTest {
    @get:Rule val temp = TemporaryFolder()

    private val issue = HsIssueView(
        "I1", "Ladders", "TBT-GEN-001", "General", false, null, null, "21 Dec 2026", null, "awaiting", 1, purpose = "Why", keyPoints = listOf("One"),
        signers = listOf(HsSignerView("u1", "Sam Site", "Electrician", true, "1 Dec 2026, 14:05")), talkFacts = HsTalkFacts("2", "approved"),
    )
    private val talk = ToolboxTalkDocument.signed(issue, "High Street")!!
    private val file = TalkPdfFile(File("talk.pdf"), 2)

    @Test fun aSignedTalkCarriesTheIssuesOwnFacts() {
        assertEquals(ToolboxTalkDocument("Ladders", "TBT-GEN-001", "General", HsTalkFacts("2", "approved"), "Why", listOf("One"), "High Street", "21 Dec 2026", issue.signers), talk)
        assertEquals("before signing it: the talk alone", talk.copy(project = null, weekText = null, signers = emptyList()), ToolboxTalkDocument.of(issue))
        assertEquals(true, ToolboxTalkDocument.signed(issue.copy(customTalk = true), "High Street")!!.custom)
        assertNull("RAMS, or a talk no longer found", ToolboxTalkDocument.signed(issue.copy(talkFacts = null), "High Street"))
    }

    /** The iPhone's page of a talk still scheduled has no "View signed toolbox talk". */
    @Test fun aTalkStillScheduledHasNoSignedTalkToView() {
        val page = HealthSafetyPage(SiteJob("j1", "project", "P1", "High Street"), operativeMode = false, issues = listOf(issue), rams = emptyList(), others = emptyList())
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
        pdfs.done()
        assertEquals(TalkPdf.Making, pdfs.state.value)
        gate.complete(Unit)
        assertEquals(TalkPdf.Made(file.file, 2, null), pdfs.state.value)
        assertEquals(listOf("TBT-GEN-001" to "Ladders safe"), written)
        pdfs.done()
        pdfs.make(talk, "Ladders signatures")
        assertEquals(TalkPdf.Made(file.file, 2, "Ladders signatures"), pdfs.state.value)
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
    }

    @Test fun theFileHasTheIPhonesName() {
        assertEquals("ToolboxTalk-Working_at_Height-1798104600.pdf", ToolboxTalkPdfFiles.fileName(false, "Working at Height", 1_798_104_600_999))
        assertEquals("CustomTBT-Signatures-Hot-works-1798104600.pdf", ToolboxTalkPdfFiles.fileName(true, "Hot-works", 1_798_104_600_000))
        assertEquals("a very long title still fits a file name", "ToolboxTalk-${"é".repeat(60)}-1.pdf", ToolboxTalkPdfFiles.fileName(false, "é".repeat(300), 1_000))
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
