package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** A job's site audits (`SiteAuditRules.kt`, RULEBOOK §29, §37) answered by the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class SiteAuditRulesTest {
    private val engine get() = TestEngine.engine
    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val audits = listOf(
        obj("""{"id":"a1","projectId":"p1","type":"Snags","visibleToOperatives":true,"createdByUserId":"boss","dateMs":1,"items":[{"id":"i1","imageURL":"https://x"},{"id":"i2"}]}"""),
        obj("""{"id":"a2","projectId":"p2","type":"General","visibleToOperatives":false,"createdByUserId":"boss","dateMs":2,"items":[]}"""),
        obj("""{"id":"a3","projectId":"p3","type":"Old type","visibleToOperatives":false,"createdByUserId":"pat-old","dateMs":3,"items":[]}"""),
    )

    @Test fun whoMayOpenAndAddSiteAudits() = runTest {
        assertEquals(true, engine.canOpenSiteAudit(obj("""{"role":"admin","adminAccess":true}""")))
        assertEquals(true, engine.canOpenSiteAudit(obj("""{"role":"manager","manager":true}""")))
        assertEquals(true, engine.canOpenSiteAudit(obj("""{"role":"operative","operativeMode":true,"permissions":{"operativeMode":true,"siteAudit":true}}""")))
        assertEquals(false, engine.canOpenSiteAudit(obj("""{"role":"operative","operativeMode":true,"permissions":{"operativeMode":true,"siteAudit":false}}""")))
    }

    @Test fun theFourTypesAndTheChipAnAuditIsUnder() = runTest {
        assertEquals(listOf("Pre-Start", "General", "Variations", "Snags"), engine.siteAuditTypes())
        assertEquals(listOf("Snags", "General", "General"), engine.siteAuditTypeChips(listOf("Snags", "Old type", "")))
        assertEquals(emptyList<String>(), engine.siteAuditTypeChips(emptyList()))
    }

    @Test fun theFiguresAboveTheList() = runTest {
        val stats = engine.siteAuditListStats(audits)
        assertEquals(SiteAuditListStats(3, 2, 1, listOf("Pre-Start" to 0, "General" to 2, "Variations" to 0, "Snags" to 1)), stats)
        assertEquals(0, engine.siteAuditListStats(emptyList())!!.auditCount)
    }

    /** An operative sees what is marked visible and what they wrote, under a former id too; a manager sees everything. */
    @Test fun whichAuditsAPersonSees() = runTest {
        fun ids(rows: List<JsonObject>?) = rows!!.map { it.text("id") }
        assertEquals(listOf("a1", "a3"), ids(engine.siteAuditsVisibleToViewer(audits, operativeMode = true, viewerIds = listOf("pat", "pat-old"))))
        assertEquals(listOf("a1"), ids(engine.siteAuditsVisibleToViewer(audits, operativeMode = true, viewerIds = listOf("pat"))))
        assertEquals(listOf("a1", "a2", "a3"), ids(engine.siteAuditsVisibleToViewer(audits, operativeMode = false, viewerIds = emptyList())))
        assertEquals(listOf("p3"), engine.siteAuditAuthoredJobIds(audits, listOf("pat", "pat-old")))
        assertEquals(emptyList<String>(), engine.siteAuditAuthoredJobIds(audits, emptyList()))
    }

    @Test fun aPhotosTakenMomentAndTheReference() = runTest {
        assertEquals(
            listOf(1_796_000_000_000L, 5L, null),
            engine.siteAuditItemTakenMsEach(listOf(obj("""{"imageCapturedAtMs":1796000000000,"createdAtMs":5}"""), obj("""{"createdAtMs":5}"""), obj("{}"))),
        )
        assertEquals(listOf("SA-J1042-1796000000"), engine.siteAuditReferenceCodes(listOf(obj("""{"projectJobNumber":"J 1042","createdAtMs":1796000000000}"""))))
    }

    /** P131 (b): how a photo of a job's audit is stored. */
    @Test fun aPhotosSizeAndQuality() = runTest {
        assertEquals(SiteAuditPhotoSpec(maxLongEdge = 1280, quality = 0.72), engine.siteAuditPhotoSpec())
    }

    /** A new audit is written whole; a change never writes who made it, or when, again. */
    @Test fun theFieldsWritten() = runTest {
        val next = obj("""{"id":"a1","organizationId":"org1","createdByUserId":"pat","createdAt":"moment","customTitle":"","items":[{"id":"i1","title":"Door"}]}""")
        val made = engine.siteAuditWriteFields(null, next)!!
        val set = made["set"]!!.jsonObject
        assertEquals("pat", set.text("createdByUserId"))
        assertEquals("moment", set.text("createdAt"))
        assertEquals(next["items"], set["items"])
        assertEquals(JsonArray(emptyList()), made["remove"])
        val changed = engine.siteAuditWriteFields(next, JsonObject(next + obj("""{"customTitle":"Plant room","createdByUserId":"sam"}""")))!!["set"]!!.jsonObject
        assertEquals("Plant room", changed.text("customTitle"))
        assertNull(changed["createdByUserId"])
    }
}
