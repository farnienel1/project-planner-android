package us.projectplanner.android.ui.gates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The words behind iOS `ReleaseReadinessTests`, checked without an emulator: the sign-out warning's plurals are iOS
 * `PendingSyncCount.message` word for word, and nothing on the forced-update cover or the lapsed gate names a link,
 * the website or a price. Which plural is picked for a count is Android's own (`pluralStringResource`); the emulator
 * test `ReleaseReadinessScreensTest` checks the picked sentence on screen.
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

    private fun plural(name: String, quantity: String): String {
        val plurals = elements.firstOrNull { it.tagName == "plurals" && it.getAttribute("name") == name }
        assertNotNull("no plurals $name in res/values", plurals)
        val items = plurals!!.getElementsByTagName("item")
        val item = (0 until items.length).map { items.item(it) as Element }.firstOrNull { it.getAttribute("quantity") == quantity }
        assertNotNull("no $quantity item in $name", item)
        return shown(item!!.textContent)
    }

    @Test fun theSignOutWarningIsTheIphonesWords() {
        assertEquals(
            "You have 1 change waiting to sync. Signing out will discard it.",
            plural("sign_out_waiting_message", "one").format(1),
        )
        assertEquals(
            "You have 3 changes waiting to sync. Signing out will discard them.",
            plural("sign_out_waiting_message", "other").format(3),
        )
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
