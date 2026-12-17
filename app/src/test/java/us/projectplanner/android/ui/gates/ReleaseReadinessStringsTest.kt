package us.projectplanner.android.ui.gates

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The words behind iOS `ReleaseReadinessTests`, checked without an emulator: nothing on the forced-update cover or the
 * lapsed gate names a link, the website or a price. The sign-out warning's words are the rulebook's
 * (`signOutConfirmationText`, P38): `SignOutRulesTest` (core:rulebook) and `ReleaseReadinessScreensTest` check them.
 */
class ReleaseReadinessStringsTest {
    private val files = File("src/main/res/values").listFiles { f -> f.name.endsWith(".xml") }.orEmpty().toList()

    private val elements: List<Element> = files.flatMap { file ->
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val children = root.childNodes
        (0 until children.length).mapNotNull { children.item(it) as? Element }
    }

    /** Android resource text as shown: `\'` and `\"` unescaped (the only escapes these strings use). */
    private fun shown(raw: String) = raw.replace("\\'", "'").replace("\\\"", "\"")

    private fun string(name: String): String {
        val element = elements.firstOrNull { it.tagName == "string" && it.getAttribute("name") == name }
        assertNotNull("no string $name in res/values", element)
        return shown(element!!.textContent)
    }

    @Test fun theForcedUpdateAndLapsedGatesNameNoLinkOrPrice() {
        val shownOnTheGates = listOf(
            // ForcedUpdateScreen
            "update_required", "update_body", "open_play_store",
            // SubscriptionLapsedGate (its message is the rulebook's, checked in ReleaseReadinessRulesTest)
            "gate_switch_organisation", "sign_out", "delete_account_button",
        )
        for (name in shownOnTheGates) {
            val text = string(name)
            for (banned in listOf("http", "www", "web", "£")) {
                assertFalse("\"$banned\" in $name: $text", text.lowercase().contains(banned))
            }
        }
    }
}
