package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The toolbox talk PDF's wrappers (ToolboxTalkPdfRules.kt) against the real packed rulebook: the contract's own samples (RULEBOOK §39, point 151). */
@RunWith(AndroidJUnit4::class)
class ToolboxTalkPdfRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    @Test fun everyContractTalkLaysOutThroughTheWrapper() = runTest {
        val samples = samples("toolboxTalkPdfLayout")
        assertEquals(
            listOf(
                "sent to two people, one signed", "from the library", "names of every kind, an app that draws every letter",
                "names of every kind, an app that does not say so", "a grown row starts the next page",
            ),
            samples.map { it.getValue("name").jsonPrimitive.content },
        )
        for (sample in samples) {
            val name = sample.getValue("name").jsonPrimitive.content
            val layout = engine.toolboxTalkPdfLayout(sample.getValue("input").jsonObject)!!
            assertEquals(name, parseDrawingLayout(sample.getValue("expected")), layout)
            val ops = layout.pages.flatMap { it.ops }
            assertTrue("$name: every op kind is known", ops.none { it is LayoutOp.Unknown })
            val widths = engine.siteAuditReportTextWidths(layout)!!
            assertEquals("$name: one width a text", ops.count { it is LayoutOp.Text }, widths.size)
            assertTrue("$name: widths are positive", widths.all { it > 0 })
        }
        val signed = engine.toolboxTalkPdfLayout(samples.first().getValue("input").jsonObject)!!.pages.flatMap { it.ops }.filterIsInstance<LayoutOp.Image>()
        assertEquals("the one signature, by the name the app gives its picture", engine.toolboxTalkPdfSignatureRefs(listOf("s1")), signed.map { it.ref })
    }

    @Test fun aSignaturesPictureIsNamedAsTheContractSays() = runTest {
        for (sample in samples("toolboxTalkPdfSignatureRef").also { assertEquals(1, it.size) }) {
            val id = (sample["args"]?.jsonArray?.single() ?: sample.getValue("input")).jsonPrimitive.content
            assertEquals(listOf(sample.getValue("expected").jsonPrimitive.content), engine.toolboxTalkPdfSignatureRefs(listOf(id)))
        }
        assertEquals(emptyList<String>(), engine.toolboxTalkPdfSignatureRefs(emptyList()))
    }
}
