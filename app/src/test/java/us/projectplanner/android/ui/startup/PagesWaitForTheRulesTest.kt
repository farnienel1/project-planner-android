package us.projectplanner.android.ui.startup

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a page asks while "Couldn't load the rules" lies over the app waits for the rules, whichever page it is, because every view
 * model has the engine that waits (`ForPages`; `RulesWaitedForTest` shows that it does). Known issue #1761: many ask once and keep
 * what they are told. Read from the sources, so a new view model is held to it too.
 */
class PagesWaitForTheRulesTest {
    /** The one that starts the engine and shows its page: it is not a page that waits for it. */
    private val plain = setOf("StartupViewModel")

    private val sources = File("src/main").walk().filter { it.extension == "kt" }.map { it.readText() }.toList()

    @Test fun everyViewModelHasTheEngineThatWaits() {
        val constructor = Regex("""@HiltViewModel\s+(?:internal )?class (\w+)[^(]*@Inject constructor\(([^)]*RulebookEngine[^)]*)\)""")
        val found = sources.flatMap { source -> constructor.findAll(source).map { it.groupValues[1] to it.groupValues[2] } }.toMap()
        assertTrue("only ${found.keys}", found.size > 20)
        assertEquals(plain, found.filterValues { "ForPages" !in it }.keys)
    }

    /** What pages ask through without a view model of their own. */
    @Test fun soDoTheDaysTheInitialsAndTheReportLine() {
        for (asks in listOf("@ForPages fun rulesForPages()", "class AppNameInitials @Inject constructor(@ForPages ", "fun provideFileReporter(@ForPages ", "fun provideOfflineGate(@ForPages ")) {
            assertTrue(asks, sources.any { asks in it })
        }
    }

    /** Once an order's email has gone nothing may wait: it is recorded with what the rules said before (`MaterialRequestSenderTest`). */
    @Test fun aMaterialOrdersSendDoesNot() {
        assertTrue(sources.any { "fun provideMaterialEmailSending(engine: RulebookEngine, @ForPages pages: RulebookEngine," in it && "pages = pages," in it })
    }
}
