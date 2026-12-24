package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Site audit and Health & Safety wrappers (SiteRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class SiteRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun personalAuditConstantsAreTheRulebooks() = runTest {
        assertEquals("personalSiteAudits", engine.personalSiteAuditsCollection())
        assertEquals("Only you can see your personal site audits.", engine.personalSiteAuditPrivateNote())
        assertEquals("Personal", engine.personalSiteAuditSectionLabel())
        assertEquals(listOf("talks", "issues", "signatures", "ramsDocuments", "otherDocuments"), engine.healthSafetyArrayFields())
    }

    /** Which audits somebody may see (§29): the contract's operative (under a former id) and manager. */
    @Test fun everyVisibleAuditsSampleAnswersAsTheContract() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == "siteAuditsVisibleToViewer" }
        assertTrue(samples.size >= 2)
        for (sample in samples) {
            val args = sample.getValue("args").jsonArray
            val viewer = args[1].jsonObject
            assertEquals(
                sample.getValue("name").jsonPrimitive.content, sample.getValue("expected").jsonArray.map { it.jsonObject },
                engine.siteAuditsVisibleToViewer(args[0].jsonArray.map { it.jsonObject }, viewer.flag("operativeMode")!!, viewer.getValue("viewerIds").jsonArray.map { it.jsonPrimitive.content }),
            )
        }
    }

    @Test fun personalAuditsAreTheOwnersNewestFirstWithTheirTitles() = runTest {
        val audits = objsOf(
            """[{"id":"a1","ownerUserId":"u1","date":"2026-12-01"},{"id":"a2","ownerUserId":"u1","date":"2026-12-10"},
               {"id":"a3","ownerUserId":"u2","date":"2026-12-11"}]""",
        )
        assertEquals(listOf(audits[1], audits[0]), engine.personalSiteAuditsFor(audits, "u1"))
        assertEquals(
            listOf("Site audit (Fire) · 1042 Mill Lane · Sat 12 Dec", "Roof check"),
            engine.personalSiteAuditTitles(objsOf("""[{"type":"Fire","jobNumber":"1042","jobName":"Mill Lane","date":"2026-12-12"},{"customTitle":"Roof check"}]""")),
        )
        assertEquals(listOf("12 Dec 2026", ""), engine.dayKeyTextEach(listOf("2026-12-12", "x")))
    }

    @Test fun healthSafetyIdsRowsAndIssueStatusesAreTheRulebooks() = runTest {
        assertEquals(listOf("healthSafety_projects_J1"), engine.healthSafetyDocumentIds("J1", false))
        assertEquals(listOf("healthSafety_smallWorks_J1"), engine.healthSafetyDocumentIds("J1", true))
        assertEquals(
            arrOf("""[{"id":"A","fileURL":"https://example.test/a.pdf"},{"id":"b","fileURL":"https://example.test/b.pdf"},{"id":"c"}]"""),
            engine.mergeHealthSafetyRowCopies(
                arrOf("""[{"id":"a","fileURL":""},{"id":"b","fileURL":"https://example.test/b.pdf"}]"""),
                arrOf("""[{"id":"A","fileURL":"https://example.test/a.pdf"},{"id":"c"}]"""),
            ),
        )
        val issues = objsOf(
            """[{"id":"i1","recipientUserIds":["u1","u2"],"status":"open"},{"id":"i2","recipientUserIds":["u1"],"status":"scheduled"},
               {"id":"i3","recipientUserIds":["u1"],"status":"open"}]""",
        )
        val signatures = objsOf("""[{"issueId":"I1","userId":"u1","status":"signed"},{"issueId":"i1","userId":"U2","status":"signed"}]""")
        assertEquals(listOf("complete", "scheduled", "awaiting"), engine.healthSafetyIssueStatuses(issues, signatures))
    }
}
