package us.projectplanner.android.ui.legal

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The legal pack the app ships reads, has the four documents web has, and says where it came from. */
class LegalPackTest {
    private val pack: LegalPack = Json { ignoreUnknownKeys = true }
        .decodeFromString(File("src/main/assets/legal/customer-legal-pack.json").readText())

    @Test fun fourDocumentsInWebOrder() {
        assertEquals(listOf("saas", "dpa", "aup", "privacy"), pack.documents.map { it.id })
        assertTrue(pack.documents.all { it.sections.isNotEmpty() && it.acceptLabel.isNotBlank() })
    }

    @Test fun takenFromWeb() {
        assertTrue(pack.source, pack.source.startsWith("project-planner-web lib/legal/customerLegalPack.ts @ "))
        assertTrue(pack.version.isNotBlank())
        assertNotNull("the toolbox talk paragraph iOS also shows in a box", pack.toolboxTalkDisclaimer)
    }

    @Test fun noPlaceholderLeft() {
        val text = pack.documents.joinToString(" ") { d -> d.sections.joinToString(" ") { it.paragraphs.joinToString(" ") } }
        assertTrue("an import value was not filled in", !text.contains("\${") && !text.contains("undefined"))
    }
}
