package us.projectplanner.android.ui.gates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import us.projectplanner.android.ui.home.onboardingTarget
import us.projectplanner.android.ui.home.quickActionTarget
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Launch check 7.7, checked without an emulator: no sentence promises something for later, every page a button can name
 * is one the app opens, and no button is given nothing to do. What stays says where the thing can be done instead ("use
 * the iPhone or web app"). What this cannot see is in `docs/reports/LAUNCH_AUDIT_24DEC.md`: a handler left out of a
 * call, a greyed-out button with no reason beside it, the rulebook's own words, and a page that refuses who opened it.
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
     * The one left on purpose: Home's Maintenance card is the iPhone's own (`HomeView.swift`), word for word and not
     * pressable there either (known issue #798).
     */
    private val allowed = setOf("home_maintenance_subtitle")

    @Test fun noSentencePromisesSomethingForLater() {
        assertTrue("no strings were read", shown.size > 500)
        val found = shown.filter { (name, text) -> name !in allowed && promises.any { it in text.lowercase() } }
        assertEquals("sentences that only say something isn't built", emptyList<Pair<String, String>>(), found)
    }

    /**
     * No sentence names a part of the app's own workings. The one left is the iPhone's too, word for word
     * (`MaterialRequestEmailClient.swift`).
     */
    @Test fun noSentenceNamesThePartsBehindTheApp() {
        val workings = listOf("firestore", "firebase", "sync id", "document id", "cloud function", "collection")
        val found = shown.filter { (name, text) -> name != "materials_email_not_configured" && workings.any { it in text.lowercase() } }
        assertEquals("sentences that name a part behind the app", emptyList<String>(), found.map { it.first })
    }

    private val main = File("src/main/java/us/projectplanner/android")

    /** Every shipped Kotlin file's code, without comments, by its path under the app's package. */
    private val code: Map<String, String> = main.walk().filter { it.extension == "kt" }.associate { file ->
        val text = file.readText().replace(Regex("""(?<!\S)/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("""(?<!:)//.*"""), "")
        file.relativeTo(main).invariantSeparatorsPath to text
    }

    /**
     * A handler given as `{ }` is a button that does nothing. The eleven left are not buttons anyone can press: five
     * dialogs that must be answered (two of them hold a form brought back without the rules: Try again or Cancel, known
     * issue #810), the window of "Couldn't load the rules" and "Update required" over the open app (Try again, or the Play
     * Store; known issues #1761 and #1825), the boxes over the page while somebody signs out and while the company of a
     * tapped notice opens (each goes with its answer), a switch that is off, a list with no button, and a PDF
     * already made (its page has no Try again).
     */
    @Test fun noButtonIsGivenNothingToDo() {
        assertTrue("no code was read", code.size > 200)
        val empty = Regex("""\b(on[A-Z]\w*) = \{\s*\}""")
        assertEquals(
            listOf(
                "ui/applock/AppLockScreens.kt onDismissRequest", "ui/booking/BookingSaveSheets.kt onDismissRequest", "ui/gates/GateScreens.kt onDismissRequest",
                "ui/gates/SigningOut.kt onDismissRequest",
                "ui/pay/OwnEntryFormParts.kt onDismissRequest", "ui/push/PushTaps.kt onDismissRequest", "ui/settings/SettingsParts.kt onValueChange", "ui/site/ToolboxTalkPdfs.kt onRetry",
                "ui/startup/RulesOverTheApp.kt onDismissRequest", "ui/tasks/TaskEditScreens.kt onDismissRequest", "ui/works/WorksListScreen.kt onButton",
            ),
            code.flatMap { (file, text) -> empty.findAll(text).map { "$file ${it.groupValues[1]}" } }.sorted(),
        )
    }

    /**
     * A link or an address opened in another app says so when no app takes it (`openOrSay`), or is one of the places
     * looked at one by one: their page says what to do, or they say it themselves.
     */
    @Test fun nothingIsHandedToAnotherAppInSilence() {
        val opens = Regex("""\b(startActivity|openUri)\(""")
        val silent = code.flatMap { (file, text) ->
            text.lines().filter { opens.containsMatchIn(it) && "openOrSay(" !in it && "createChooser(" !in it && "calendarChooser(" !in it }.map { file }
        }.toSortedSet()
        assertEquals(
            sortedSetOf(
                "ui/gates/GateScreens.kt", "ui/job/JobDetailScreen.kt", "ui/materials/MaterialSendListScreens.kt", "ui/notifications/NotificationsCheck.kt",
                "ui/site/SiteParts.kt", "ui/startup/StartupScreens.kt", "ui/viewer/FileViewer.kt",
            ),
            silent,
        )
    }

    /**
     * Android throws, and the app would stop, when no app on the phone opens a photo, a file or the camera. Photos and
     * files go through `rememberPhonePicker`, which says so; the pages that open the camera catch it and say so.
     */
    @Test fun aPhoneWithNoPickerOrCameraAppNeverStopsTheApp() {
        val launchers = code.flatMap { (file, text) -> text.lines().filter { "rememberLauncherForActivityResult(" in it && "import " !in it }.map { file to it } }
        assertTrue("no launcher was read", launchers.size > 3)
        val picking = launchers.filter { (file, line) -> file != "ui/files/PhonePicker.kt" && "TakePicture()" !in line && "RequestPermission()" !in line }
        assertEquals("pickers that do not use rememberPhonePicker", emptyList<Pair<String, String>>(), picking)
        val cameras = launchers.filter { "TakePicture()" in it.second }.map { it.first }
        val caught = Regex("""catch \(\w+: ActivityNotFoundException\)""")
        assertEquals("cameras with nothing said", emptyList<String>(), cameras.filter { !caught.containsMatchIn(code.getValue(it)) })
    }

    /**
     * Every Home tile the rulebook has opens a page. The list is the one `HomeQuickActionRulesTest` checks against the
     * packed rulebook on the emulator, so a tile added there fails here until it has a page.
     */
    @Test fun everyHomeTileOpensAPage() {
        val list = File("../core/rulebook/src/androidTest/java/us/projectplanner/android/rulebook/HomeQuickActionRulesTest.kt").readText()
            .substringAfter("private val everyTile = setOf(").substringBefore("\n    )")
        val tiles = Regex(""""([a-z-]+)"""").findAll(list).map { it.groupValues[1] }.toList()
        assertEquals("the tiles were read", 31, tiles.size)
        assertEquals("tiles that do nothing", emptyList<String>(), tiles.filter { quickActionTarget(it) == null })
        // `onboardingChecklist`'s destinations, as `HomeCardsContractTest` reads them from the packed rulebook.
        val steps = listOf("companyDetails", "workingHours", "paymentRuns", "manageUsers", "projects", "insuranceAccreditations")
        assertEquals("Getting started steps that do nothing", emptyList<String>(), steps.filter { onboardingTarget(it, "Insurance") == null })
    }

    /** Delete my account is offered on each page in front of the app that has it on the iPhone, and on no other. */
    @Test fun thePagesInFrontOfTheAppOfferDeleteMyAccountAsOnTheIphone() {
        val gates = code.getValue("ui/AppRoot.kt").substringAfter("private fun SignedInScreens(").substringBefore("\n}\n").split(Regex("""(?m)^        (?:is )?(?=SessionGate\.)""")).drop(1)
        assertTrue("the gates were read", gates.size > 8)
        val deletes = gates.filter { "onDelete = delete" in it || "onDeleteAccount = delete" in it }.map { it.substringAfter("SessionGate.").takeWhile(Char::isLetter) }
        assertEquals(listOf("OrganizationRefused", "Deactivated", "SubscriptionLapsed", "NoOrganization", "LegalTerms"), deletes)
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
