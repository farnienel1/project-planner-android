package us.projectplanner.android.ui.gates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Launch check 7.7, checked without an emulator: no sentence promises something for later, and every page a button can
 * name is one the app opens. What stays says where the thing can be done instead ("use the iPhone or web app").
 */
class NoDeadEndsTest {
    /** Every string, plural and array item in `res/values`, by name, with `\'` read as shown. */
    private val shown: List<Pair<String, String>> = File("src/main/res/values").listFiles { f -> f.name.endsWith(".xml") }.orEmpty().flatMap { file ->
        val children = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.childNodes
        (0 until children.length).mapNotNull { children.item(it) as? Element }.map { it.getAttribute("name") to it.textContent.replace("\\'", "'") }
    }

    /** Words that only say "not built". "Not yet sent" and "Expiring soon" are about the company's own things. */
    private val promises = listOf("coming soon", "later update", "future update", "on android yet", "android can't", "not built", "under construction")

    /**
     * The two left on purpose: Home's Maintenance card is the iPhone's own (`HomeView.swift`), word for word and not
     * pressable there either; the site map's line goes when the map itself is on the page (known issue #25).
     */
    private val allowed = setOf("home_maintenance_subtitle", "site_map_list_note")

    @Test fun noSentencePromisesSomethingForLater() {
        assertTrue("no strings were read", shown.size > 500)
        val found = shown.filter { (name, text) -> name !in allowed && promises.any { it in text.lowercase() } }
        assertEquals("sentences that only say something isn't built", emptyList<Pair<String, String>>(), found)
    }

    /** A route without a case falls to "This page couldn't be opened", which is a dead end. */
    @Test fun everyRouteOpensAPage() {
        val nav = "src/main/java/us/projectplanner/android/ui/nav"
        val routes = File("$nav/MenuCatalog.kt").readText().substringAfter("object Routes {").substringBefore("\n}\n")
        val names = Regex("""const val ([A-Z_]+) = """).findAll(routes).map { it.groupValues[1] }.toSet()
        assertTrue("no routes were read", names.size > 50)
        val cases = Regex("""((?:Routes\.[A-Z_]+,\s*)*Routes\.[A-Z_]+)\s*->""").findAll(File("$nav/PageRegistry.kt").readText())
            .flatMap { group -> Regex("""Routes\.([A-Z_]+)""").findAll(group.value).map { it.groupValues[1] } }.toSet()
        assertEquals("routes with no page", emptySet<String>(), names - cases)
    }
}
