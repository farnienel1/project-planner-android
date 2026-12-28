package us.projectplanner.android.walk

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import us.projectplanner.android.MainActivity
import us.projectplanner.android.ProjectPlannerApp
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.ui.aControl
import us.projectplanner.android.ui.badlyNamed
import us.projectplanner.android.ui.andAbove
import us.projectplanner.android.ui.Faint
import us.projectplanner.android.ui.hardToRead
import us.projectplanner.android.ui.wordsUnderThePhonesBar
import us.projectplanner.android.ui.legal.LegalPack
import us.projectplanner.android.ui.settings.AppearancePreference
import us.projectplanner.android.ui.settings.SharedPreferencesAppearanceStore
import us.projectplanner.android.ui.settings.ThemeChoice
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The real app on a phone, signed in, against the Firebase emulators (`.github/workflows/whole-app-walk.yml`), and the hands
 * and eyes to use it: open, tap, type, sign, go back, look. Each part of docs/release/PHONE_WALKTHROUGH.md is a test class on
 * this one; a step has the walkthrough's number. A step that finds something wrong writes it down and the next one goes on;
 * the part fails at its end if there was any.
 *
 * Skipped by every other run of the app's tests: only [WalkRunner] starts it.
 */
abstract class WalkRig {
    @get:Rule val rule: ComposeTestRule = createEmptyComposeRule()

    internal val instrumentation = InstrumentationRegistry.getInstrumentation()
    internal val app get() = instrumentation.targetContext.applicationContext as ProjectPlannerApp
    internal val phone by lazy { WalkPhone(instrumentation) }
    private var scenario: ActivityScenario<MainActivity>? = null
    internal lateinit var book: WalkBook
        private set
    internal var person = ""
    private val found = mutableListOf<String>()
    private val shut = linkedSetOf<String>()
    private val remarks = linkedSetOf<String>()

    /** How many texts [canBeRead] measured in this step. */
    private var measured = 0

    @Before
    fun onlyAgainstTheEmulators() {
        assumeTrue("The whole-app walk runs only with its own runner and the Firebase emulators", instrumentation is WalkRunner)
        WalkRunner.requireDemo(app)
        WalkRunner.requireCutOff()
    }

    @After
    fun close() {
        scenario?.close()
    }

    // MARK: - A part and its steps

    /** Puts the invented company into the emulators: the script runs this before the part. */
    internal fun seedTheCompany() = runBlocking {
        val state = withTimeout(90_000) { app.engine.state.first { it != EngineState.Starting } }
        check(state is EngineState.Ready) { "The rulebook did not start: $state" }
        WalkSeed(app.engine, LegalPack.load(app).version).run()
    }

    internal fun part(name: String, who: WalkSeed.Who, body: () -> Unit) {
        person = who.key
        book = WalkBook(app, name)
        launch()
        body()
        book.close()
        assertTrue("${book.faults.size} of ${book.lines.size} steps found something wrong\n${book.table()}", book.faults.isEmpty())
    }

    /**
     * One step: [did] is what the hands do, the answer of [body] what the eyes saw. Tried once: a step that was already done
     * (before a crash) is passed over, and so is one that this run was not asked for ([ONLY]). Whatever stops it, or it calls
     * [fault] for, is its result.
     */
    internal fun step(id: String, did: String, body: () -> String) {
        if (book.isDone(id) || (ONLY.isNotEmpty() && id !in ONLY)) return
        found.clear()
        shut.clear()
        remarks.clear()
        measured = 0
        book.start(id, person, did)
        var broken = false
        val saw = try {
            body()
        } catch (e: Throwable) {
            broken = e !is AssertionError && e !is NotThere
            found += (if (broken) "${e.javaClass.simpleName}: " else "") + (e.message ?: "").lineSequence().filter { it.isNotBlank() }.take(3).joinToString(" ") +
                if (broken) e.stackTrace.take(4).joinToString("") { " at $it" } else ""
            runCatching { shot("$id-stopped") }
            runCatching { seen().let { File(book.folder, "${fileName(id)}-stopped.txt").writeText("tags:\n${it.tags.sorted().joinToString("\n")}\n\nwords:\n${it.texts.joinToString("\n")}\n") } }
            runCatching { "on the page: ${seen().texts.take(12)}" }.getOrDefault("")
        }
        val result = when { broken -> WalkBook.CRASH; found.isNotEmpty() -> WalkBook.FAULT; shut.isNotEmpty() -> WalkBook.BLOCKED; else -> WalkBook.OK }
        book.finish(WalkBook.Line(id, person, did, (found + shut.map { "blocked here: $it" } + remarks.take(12).map { "note: $it" } + (if (remarks.size > 12) "note: and ${remarks.size - 12} more" else "") + "$measured texts measured" + saw).filter { it.isNotBlank() }.joinToString(" / ").take(2_000), result))
        // An exception out of the app's own drawing leaves nothing to go on with: the script starts the app again after this step.
        if (broken && runCatching { seen() }.isFailure) throw IllegalStateException("The app cannot go on after step $id")
    }

    /** A step no virtual phone can do, written in the table so that nobody thinks it was tried. */
    internal fun byHand(id: String, did: String, why: String) {
        if (!book.isDone(id)) book.finish(WalkBook.Line(id, person, did, why, WalkBook.BY_HAND))
    }

    /** Something wrong, written down; the step goes on. */
    internal fun fault(what: String) {
        found += what
    }

    /** Not wrong, but worth a line in the step's row: the hands did it in another way than a finger does. */
    internal fun remark(what: String) {
        remarks += what
    }

    internal fun keep(id: String, tags: List<String>) = book.keep(id, tags)
    internal fun keptBy(id: String) = book.keptBy(id)
    internal fun isDone(id: String) = book.isDone(id)

    /**
     * Closes the app as a swipe on the phone's list of open apps does: its process ends (scripts/whole-app-walk.sh), and the
     * part goes on in a new one with the steps after the ones done. Only between two steps.
     */
    internal fun swipeAway(): Nothing = throw SwipedAway()

    private class SwipedAway : Exception("Closed on purpose: the script opens the app again and goes on")

    /** How the phone tells the app to look now: its text size, bold text, light or dark, which way up. */
    internal fun configuration(): Configuration {
        val now = Configuration()
        scenario?.onActivity { now.setTo(it.resources.configuration) }
        return now
    }

    // MARK: - Signing in and out

    internal fun launch() {
        scenario?.close()
        if (DARK) AppearancePreference(SharedPreferencesAppearanceStore(app)).save(ThemeChoice.Dark)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        await(60) { "signIn.email" in it.tags || "tab.bar" in it.tags }
    }

    /** Signed in as [who], by typing on the sign-in page, if they are not yet. Somebody else is signed out first. */
    internal fun signIn(who: WalkSeed.Who) {
        person = who.key
        // A page inside a tab has no tab bar either: whoever is signed in is so on any page but this one.
        if ("signIn.email" !in await(20) { "signIn.email" in it.tags || "tab.bar" in it.tags }.tags) {
            if (FirebaseAuth.getInstance().currentUser?.uid == who.uid) return
            signOut()
        }
        type("signIn.email", who.email)
        type("signIn.password", WalkSeed.PASSWORD)
        shot("sign-in")
        tap("signIn.signIn")
        val s = await(90) { "tab.bar" in it.tags || "signIn.error" in it.tags }
        if ("tab.bar" !in s.tags) throw NotThere("Not signed in after 90 s; tags ${s.tags.take(20)}, words ${s.texts.take(20)}")
    }

    internal fun signOut() {
        home()
        tap("tab.more")
        tap("menu.signOut")
        tap("more.signOutConfirm")
        val s = await(30) { "signIn.email" in it.tags }
        if ("signIn.email" !in s.tags) throw NotThere("Sign out did not end on the sign-in page: ${s.texts.take(12)}")
    }

    // MARK: - Eyes

    /**
     * What is on the screen now, dialogs and sheets included. [shut]: what the page could not show because it comes from the
     * internet, which nothing here may reach (scripts/whole-app-walk-lock.sh); the app's words about that are not in [texts].
     */
    internal class Seen(val tags: Set<String>, val texts: List<String>, val turning: Boolean, val layers: Int, val shut: Set<String> = emptySet()) {
        val loading get() = turning || tags.any { it.endsWith(".loading") } || texts.any { it.startsWith("Loading") }
        operator fun contains(words: String) = texts.any { it.contains(words, ignoreCase = true) }
        operator fun plus(more: Seen) = Seen(tags + more.tags, (texts + more.texts).distinct(), more.turning, more.layers, shut + more.shut)
    }

    internal fun nodes(matcher: SemanticsMatcher = SemanticsMatcher("anything") { true }): List<SemanticsNode> =
        rule.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

    internal fun seen(): Seen {
        val all = nodes()
        val shut = linkedSetOf<String>()
        val texts = all.flatMap { node ->
            val said = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)
            // Only there, and only in those words: the same words anywhere else on the page, or others there, are a fault.
            if (node.config.getOrNull(SemanticsProperties.TestTag) == SHARE_LINKS && said == listOf(NO_ANSWER)) {
                shut += "the active share links, which the website keeps (\"$NO_ANSWER\")"
                emptyList()
            } else said
        }
        val tags = all.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.toSet()
        if (tags.any { it.endsWith(MAP) }) shut += "the map's pictures, which are openstreetmap.org's"
        return Seen(
            tags, texts.filter { it.isNotBlank() }.distinct(),
            all.any { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) == ProgressBarRangeInfo.Indeterminate }, all.count { it.isRoot }, shut,
        )
    }

    /** Real time goes by, and the page's own clock with it (the test rule holds that one). */
    internal fun pass(millis: Long = 250) {
        Thread.sleep(millis)
        rule.mainClock.advanceTimeBy(millis)
    }

    /** Looks until [until] is true, at most [seconds]; the last look either way. */
    internal fun await(seconds: Int = 20, until: (Seen) -> Boolean): Seen {
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        var now = seen()
        while (!until(now) && SystemClock.elapsedRealtime() < end) {
            pass()
            now = seen()
        }
        return now
    }

    /** Waits for these words to be on the page; writes a fault down if they do not come. */
    internal fun expect(words: String, seconds: Int = 20): Boolean {
        if (words in await(seconds) { words in it } || words in whole(null)) return true
        fault("\"$words\" is not on the page")
        return false
    }

    /** Waits until what is stored is as [good] says (the app writes it a moment after its own page). */
    internal fun <T> awaitStored(what: String, seconds: Int = 30, read: () -> T, good: (T) -> Boolean): T {
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        var now = read()
        while (!good(now) && SystemClock.elapsedRealtime() < end) {
            pass(1_000)
            now = read()
        }
        if (!good(now)) fault("Not stored: $what. It is ${now.toString().take(300)}")
        return now
    }

    /**
     * The page, looked at as a person would: wait until it has loaded, a picture named [name], down to its end, another picture.
     * Writes down a rules message, an error, an endless wait, and what could not be seen because it is on the internet
     * ([Seen.shut]: the step is then "blocked here", not OK). [eachScreen] looks at every screen of the page on the way down.
     */
    internal fun whole(name: String?, eachScreen: () -> Unit = {}): Seen {
        await { !it.loading }
        // A tab keeps the place it was scrolled to.
        toTheTop()
        val top = await(if (name == null) 5 else 10) { !it.loading }
        if (name != null) {
            shot(name)
            stillLoading(top, "after 30 s")
        }
        eachScreen()
        var all = top
        var down = false
        var ends = 0
        var looks = 0
        // Looked at once more at its end: the last rows are drawn a moment after the page has come to rest.
        while (ends < 2 && looks++ < 16) {
            if (pageDown()) { down = true; ends = 0 } else { ends++; pass(500) }
            all += seen()
            if (name != null && ends == 0) canBeRead()
            eachScreen()
        }
        if (name != null) {
            // What is further down may only begin to load when it comes on the screen.
            val end = await(20) { !it.loading }
            all += end
            if (down) shot("$name-end")
            File(book.folder, "${fileName(name)}.txt").writeText("tags:\n${all.tags.sorted().joinToString("\n")}\n\nwords:\n${all.texts.joinToString("\n")}\n${all.shut.joinToString("") { "\nblocked here: $it\n" }}")
            stillLoading(end, "20 s after its end was on the screen")
            problems(all).forEach(::fault)
            shut += all.shut
        }
        return all
    }

    private fun stillLoading(s: Seen, since: String) {
        if (s.loading) fault("Still loading $since: ${s.tags.filter { it.endsWith(".loading") }} ${s.texts.filter { it.startsWith("Loading") }}${if (s.turning) " a turning circle" else ""}")
    }

    /** Every word on what is tagged [tag], one after another; "" when it is not on the page. */
    internal fun wordsOf(tag: String): String {
        fun words(node: SemanticsNode): List<String> = node.config.getOrNull(SemanticsProperties.EditableText)?.let { listOf(it.text) }.orEmpty() +
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::words)
        return nodes(hasTestTag(tag)).lastOrNull()?.let { words(it).filter(String::isNotBlank).distinct().joinToString(" ") }.orEmpty()
    }

    /** The first words on what is tagged [tag]: a card's title. */
    internal fun titleOf(tag: String): String {
        fun title(node: SemanticsNode): String? =
            node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull { it.text.isNotBlank() }?.text ?: node.children.firstNotNullOfOrNull { title(it) }
        return nodes(hasTestTag(tag)).lastOrNull()?.let { title(it) }.orEmpty()
    }

    /** What stands in the box tagged [tag], scrolled to first. */
    internal fun typedIn(tag: String): String {
        find(hasTestTag(tag), tag, 20)
        return nodes(hasTestTag(tag)).last().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
    }

    /** The words and tags the app uses when something is wrong. */
    private fun problems(s: Seen): List<String> =
        s.texts.filter { WRONG.containsMatchIn(it) }.map { "says \"${it.take(160)}\"" } +
            s.tags.filter { tag -> "rulesUnavailable" in tag || BAD_ENDS.any { tag.endsWith(it) } }.map { "shows $it" }

    internal fun shot(name: String) {
        pass(400)
        canBeRead()
        drawnAgain()
        val picture = screen() ?: return
        val small = Bitmap.createScaledBitmap(picture, picture.width / 2, picture.height / 2, true)
        File(book.folder, "%03d-%s.jpg".format(book.pictures + 1, fileName(name))).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 75, it) }
    }

    /**
     * Every word on the screen, against what is behind it in the picture ([hardToRead]), and every button's name ([badlyNamed]).
     * A word is written down only when a second picture, taken once the page has come to rest, says the same. That one is of the screen:
     * twice the window's own came from before the page was scrolled, and on 27 December the walk called two hundred words hard to
     * read that its pictures show plainly. What is still written down keeps the picture it was measured in, with the words boxed: most
     * are met on the way down a page, where no other picture is taken, and a hundred on 28 December could not be looked at.
     */
    private fun canBeRead() {
        val first = faint { measured++ }
        if (first == null) remark("the phone did not draw the page again within 3 s, so its words were not measured")
        val bar = phonesBar()
        wordsUnderThePhonesBar(onTop(nodes()), bar) { it.positionInWindow - it.positionInRoot }.forEach { remark("under the phone's own bar: \"$it\"") }
        if (!first.isNullOrEmpty()) {
            pass(600)
            Thread.sleep(1_000)
            var measuredIn: Bitmap? = null
            val second = faint(ofScreen = true, onPicture = { measuredIn = it }) {}.orEmpty()
            val both = second.filter { two -> first.any(two::isAlso) }
            both.forEach { remark("hard to read: $it") }
            // A picture that could not be kept (a full phone) is no fault of the page.
            measuredIn?.takeIf { both.isNotEmpty() }?.let { runCatching { keepBoxed(it, both) } }
        }
        badlyNamed(onTop(rule.onAllNodes(aControl()).fetchSemanticsNodes(atLeastOneRootRequired = false))).forEach { remark(it.take(240)) }
    }

    private fun keepBoxed(picture: Bitmap, words: List<Faint>) {
        val boxed = picture.copy(Bitmap.Config.ARGB_8888, true)
        val pen = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.MAGENTA }
        Canvas(boxed).run { words.forEach { drawRect(it.at.left - 6, it.at.top - 6, it.at.right + 6, it.at.bottom + 6, pen) } }
        val name = "%03d-hard-to-read-%s.jpg".format(book.pictures + 1, fileName(words.first().tag ?: words.first().words))
        File(book.folder, name).outputStream().use { boxed.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    }

    /**
     * Null: there is no picture of the page as it is now. The picture is of the window on top as the app drew it; before Android 14,
     * which can't give that of every window, and with [ofScreen], of the screen.
     */
    private fun faint(ofScreen: Boolean = false, onPicture: (Bitmap) -> Unit = {}, onLooked: () -> Unit): List<Faint>? {
        if (!drawnAgain()) return null
        val own = if (ofScreen) null else windowOnTop()
        val picture = own ?: screen() ?: return null
        val plain = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) else picture
        onPicture(plain)
        return hardToRead(plain, onTop(nodes()), { (if (own != null) it.positionInWindow else it.positionOnScreen) - it.positionInRoot }, phonesBar(), onLooked)
    }

    /** The view of the window on top. */
    private fun viewOnTop(): View? = (nodes().lastOrNull { it.isRoot }?.root as? ViewRootForTest)?.view

    /** How far down the phone's own bar reaches. */
    private fun phonesBar(): Float = viewOnTop()?.let { ViewCompat.getRootWindowInsets(it) }?.getInsets(WindowInsetsCompat.Type.statusBars())?.top?.toFloat() ?: 0f

    /**
     * The window on top drawn once more; false when it was not within 3 s. The test holds the page's clock, so the phone need not
     * have drawn what that clock last did: on 27 December words were looked for where they stood after a scroll, in pictures of the
     * page before it, and a hundred were called hard to read.
     */
    private fun drawnAgain(): Boolean {
        rule.waitForIdle()
        val view = viewOnTop() ?: return true
        val drawn = CountDownLatch(1)
        rule.runOnUiThread {
            view.viewTreeObserver.registerFrameCommitCallback { drawn.countDown() }
            view.rootView.invalidate()
            view.invalidate()
        }
        return drawn.await(3, TimeUnit.SECONDS)
    }

    /**
     * What the app last drew in the window on top. A picture of the screen won't do for measuring: a slow emulator puts a window on
     * the screen a second after the app has drawn it. The rectangle is given because Android then leaves out the margin that a menu
     * or a dialog keeps for its shadow. Null when the window closed meanwhile: then the screen's picture must do.
     */
    private fun windowOnTop(): Bitmap? {
        val view = viewOnTop() ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        val copied = ArrayBlockingQueue<PixelCopy.Result>(1)
        val asked = runCatching {
            val whole = Rect(0, 0, view.rootView.width, view.rootView.height)
            PixelCopy.request(PixelCopy.Request.Builder.ofWindow(view).setSourceRect(whole).build(), { it.run() }) { copied.offer(it) }
        }
        if (asked.isFailure) return null
        return copied.poll(5, TimeUnit.SECONDS)?.takeIf { it.status == PixelCopy.SUCCESS }?.bitmap
    }

    /** The whole screen, the phone's own bars too. */
    private fun screen(): Bitmap? {
        // From the window onto the screen.
        Thread.sleep(150)
        return instrumentation.uiAutomation.takeScreenshot()
    }

    /** Those of [some] that stand in the window on top. */
    private fun onTop(some: List<SemanticsNode>): List<SemanticsNode> {
        val top = nodes().lastOrNull { it.isRoot } ?: return emptyList()
        return some.filter { node -> node.andAbove().last().let { it.id == top.id && it.root === top.root } }
    }

    internal fun fileName(name: String) = name.replace(Regex("[^A-Za-z0-9]+"), "-").trim('-').take(80)

    // MARK: - Hands

    /** What the hands wanted is not on the page. */
    internal class NotThere(what: String) : Exception(what)

    internal fun one(tag: String): SemanticsNodeInteraction = rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).let { it[it.fetchSemanticsNodes().lastIndex] }

    /** Until [matcher] is on the page, scrolling its lists for it now and then. */
    internal fun find(matcher: SemanticsMatcher, what: String, seconds: Int) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        var look = 0
        while (nodes(matcher).isEmpty()) {
            if (look++ % 8 == 4 && scrollTo(matcher)) return
            if (SystemClock.elapsedRealtime() > end) {
                if (scrollTo(matcher)) return
                throw NotThere("$what is not on the page: ${seen().texts.take(15)}")
            }
            pass()
        }
    }

    internal fun find(tag: String) = find(hasTestTag(tag), tag, 20)

    private fun scrollTo(matcher: SemanticsMatcher): Boolean {
        val lists = rule.onAllNodes(hasScrollToNodeAction(), useUnmergedTree = true)
        for (i in lists.fetchSemanticsNodes(atLeastOneRootRequired = false).indices) if (runCatching { lists[i].performScrollToNode(matcher) }.isSuccess) return true
        return false
    }

    /** A finger on [node]. Where a touch cannot be made what the touch would do is called directly, and the row says so: a person may not be able to do it. */
    internal fun press(node: SemanticsNodeInteraction, what: String) {
        runCatching { node.performScrollTo() }
        runCatching { clearOfTheBars(node) }
        runCatching { node.performClick() }.onFailure { why ->
            node.performSemanticsAction(SemanticsActions.OnClick)
            remark("$what could not be touched (${why.message.orEmpty().lineSequence().first().take(120)}), so its action was called directly")
        }
        pass(400)
    }

    /** Moves the page so that [node] is under neither the tab bar nor the status bar, as a person would before tapping it. */
    private fun clearOfTheBars(node: SemanticsNodeInteraction) {
        repeat(3) {
            val at = node.fetchSemanticsNode()
            // The page itself: a list of its own in it (the hours to pick from) has been scrolled to the row already.
            val list = generateSequence(at.parent) { it.parent }.lastOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.config.getOrNull(SemanticsActions.ScrollBy) != null } ?: return
            val height = instrumentation.targetContext.resources.displayMetrics.heightPixels.toFloat()
            val middle = at.boundsInWindow.center.y
            val by = when { middle > height * 0.8f -> middle - height * 0.55f; middle < height * 0.12f -> middle - height * 0.4f; else -> return }
            rule.runOnUiThread { list.config[SemanticsActions.ScrollBy].action?.invoke(0f, by) }
            pass(400)
        }
    }

    /**
     * Taps what is tagged [tag]. While a page still fills in, what arrives above a button can move it off the list between the look
     * and the tap: nothing was pressed then, so it is looked for and tapped again, as a person would. Twice more, then it is a fault.
     */
    internal fun tap(tag: String, seconds: Int = 20) {
        repeat(3) { go ->
            find(hasTestTag(tag), tag, seconds)
            try {
                press(one(tag), tag)
                if (go > 0) remark("$tag was there to touch only at the ${if (go == 1) "second" else "third"} try")
                return
            } catch (moved: AssertionError) {
                if (go == 2 || "no longer in the tree" !in moved.message.orEmpty()) throw moved
                pass(1000)
            }
        }
    }

    /** Taps the last thing with exactly these words (a button in a dialog is above the page it covers), on the card tagged [inside] if one is named. */
    internal fun tapWords(words: String, inside: String? = null, seconds: Int = 20) {
        val matcher = hasText(words, ignoreCase = true).let { if (inside == null) it else it and hasAnyAncestor(hasTestTag(inside)) }
        find(matcher, "\"$words\"", seconds)
        val all = rule.onAllNodes(matcher)
        val merged = all.fetchSemanticsNodes(atLeastOneRootRequired = false)
        press(if (merged.isNotEmpty()) all[merged.lastIndex] else rule.onAllNodes(matcher, useUnmergedTree = true)[0], "\"$words\"")
    }

    /**
     * As a person does: the finger on the box, the keyboard comes up, then the words. (Put in while the keyboard was still
     * coming, the first words of a page were sometimes gone again: the keyboard's first message to the box was from before
     * them.) They must still be there a moment later.
     */
    internal fun type(tag: String, words: String) {
        find(hasTestTag(tag), tag, 20)
        runCatching { one(tag).performSemanticsAction(SemanticsActions.RequestFocus) }
        pass(900)
        one(tag).performTextReplacement(words)
        pass(600)
        if (words.isNotBlank() && nodes(hasTestTag(tag)).lastOrNull()?.config?.getOrNull(SemanticsProperties.EditableText)?.text?.isBlank() == true) {
            fault("\"$words\" was typed in $tag, and gone again")
            one(tag).performTextReplacement(words)
            pass(600)
        }
    }

    /** Types in the first box inside what is tagged [tag] (a time, whose boxes have no names of their own). */
    internal fun typeInside(tag: String, words: String) {
        val boxes = SemanticsMatcher.keyIsDefined(SemanticsActions.SetText) and hasAnyAncestor(hasTestTag(tag))
        find(boxes, "a box in $tag", 20)
        rule.onAllNodes(boxes, useUnmergedTree = true)[0].performTextReplacement(words)
        pass(300)
    }

    /** A signature: a finger drawn across the pad tagged [tag]. */
    internal fun sign(tag: String) {
        find(hasTestTag(tag), tag, 20)
        one(tag).performTouchInput {
            down(Offset(width * 0.2f, height * 0.6f))
            for (i in 1..12) moveTo(Offset(width * (0.2f + 0.05f * i), height * (if (i % 2 == 0) 0.7f else 0.35f)))
            up()
        }
        pass(400)
    }

    private fun toTheTop() {
        val scrolls = SemanticsMatcher("is scrolled down") {
            val range = it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            range != null && range.value() > 0f && it.config.getOrNull(SemanticsActions.ScrollBy) != null
        }
        repeat(6) {
            val i = nodes(scrolls).let { all -> all.indices.maxByOrNull { all[it].size.height } } ?: return
            rule.onAllNodes(scrolls, useUnmergedTree = true)[i].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -20_000f) }
            pass(300)
        }
    }

    /** One screen further down the page; false at its end, or when it does not scroll. */
    internal fun pageDown(): Boolean {
        val scrolls = SemanticsMatcher("scrolls down") {
            val range = it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            range != null && range.value() < range.maxValue() && it.config.getOrNull(SemanticsActions.ScrollBy) != null
        }
        val all = nodes(scrolls)
        val i = all.indices.maxByOrNull { all[it].size.height } ?: return false
        val height = all[i].size.height
        rule.onAllNodes(scrolls, useUnmergedTree = true)[i].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, height * 0.7f) }
        pass(300)
        return true
    }

    /** The phone's Back. A sheet or dialog is a window of its own, so it gets the system's; the page gets the app's handler. */
    internal fun back() {
        val layers = seen().layers
        if (layers > 1) {
            instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            pass(700)
            val dismiss = SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)
            if (seen().layers >= layers && nodes(dismiss).isNotEmpty() && runCatching { rule.onAllNodes(dismiss, useUnmergedTree = true)[0].performSemanticsAction(SemanticsActions.Dismiss) }.isSuccess) {
                remark("the phone's Back had not closed what was on top after a moment, so its own close was called")
            }
        } else {
            scenario?.onActivity { activity -> activity.onBackPressedDispatcher.takeIf(OnBackPressedDispatcher::hasEnabledCallbacks)?.onBackPressed() }
        }
        pass(500)
    }

    /** Back until the tab bar shows, then the Home tab. Starts the app's page again if Back does not get there. */
    internal fun home() {
        repeat(10) {
            val now = seen()
            if (now.layers == 1 && "tab.bar" in now.tags) {
                tap("tab.home")
                await(10) { "home.mainMenu" in it.tags }
                return
            }
            back()
        }
        launch()
        tap("tab.home")
    }

    /**
     * Taps [tag], once its page has stopped moving, and waits until another page is on the screen: other words on the same page
     * are no answer to the tap. (For what works on its own page, a filter or a switch, there is [tap].)
     */
    internal fun open(tag: String) {
        find(hasTestTag(tag), tag, 20)
        var before = seen()
        // Figures that arrive push the rows about: a finger waits for that.
        for (look in 1..10) {
            pass(400)
            val now = seen()
            if (now.tags == before.tags && now.texts == before.texts && !now.loading) break
            before = now
        }
        // Home and the lists of jobs have no such tag; Home's Main Menu button is on Home alone, however far down it is.
        fun pages(s: Seen) = s.tags.filter { it.endsWith(".page") || it == "home.mainMenu" }.toSet()
        fun stillThere(s: Seen) = tag in s.tags && s.layers == before.layers && pages(s) == pages(before)
        press(one(tag), tag)
        var after = await(8) { !stillThere(it) }
        if (stillThere(after) && (after.tags != before.tags || after.texts != before.texts)) {
            // The page got more of its own meanwhile, and the finger missed the row.
            press(one(tag), tag)
            after = await(8) { !stillThere(it) }
            remark("$tag was tapped twice: the page was still filling in at the first")
        }
        if (stillThere(after)) throw NotThere("Tapping $tag opened nothing: the page is still ${pages(after).ifEmpty { after.texts.take(6) }}")
    }

    // MARK: - The phone's other apps

    /** A picture of the page on top, and its words: another app's, so not in the app's own tree. */
    internal fun phonePage(name: String): List<WalkPhone.Thing> {
        val things = phone.things()
        shot(name)
        File(book.folder, "phone-${fileName(name)}.txt").writeText("${phone.appOnTop()}\n\n${things.joinToString("\n") { "$it   ${it.id} at ${it.x},${it.y}" }}\n")
        return things
    }

    /** Which app opened over ours, after a tap that asks the phone for its [what]. */
    internal fun otherApp(what: String, seconds: Int = 20): String {
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        while (SystemClock.elapsedRealtime() < end) {
            pass()
            val top = phone.appOnTop()
            if (top.isNotEmpty() && top != app.packageName) return top
        }
        throw NotThere("The phone's $what did not open; on the page: ${seen().texts.takeLast(12)}")
    }

    /**
     * The phone's [what] (its camera, a picker), which a tap in the app has just asked for, used until the app is back: a
     * finger on the first of [wanted] that is there, again and again. The answer says which app it was and what was tapped.
     */
    internal fun useThePhone(what: String, wanted: List<Regex>, seconds: Int = 90): String {
        val other = otherApp(what)
        Thread.sleep(1500)
        phonePage(what)
        val tapped = mutableListOf<String>()
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        while (SystemClock.elapsedRealtime() < end) {
            if (phone.ourAppIsOnTop()) {
                pass(500)
                return "$other: ${tapped.distinct().joinToString(", ")}"
            }
            val things = phone.things()
            val next = wanted.firstNotNullOfOrNull { name -> things.firstOrNull { it.works && it.isCalled(name) } }
            if (next != null) {
                phone.touch(next)
                tapped += next.toString()
            }
            Thread.sleep(2500)
        }
        val left = phonePage("$what stopped")
        backToTheApp()
        throw NotThere("The phone's $what ($other) did not give anything back after $seconds s; tapped ${tapped.distinct()}, left on ${left.take(25)}")
    }

    /** The phone's Back until our app is on top again. */
    internal fun backToTheApp() {
        repeat(8) {
            if (phone.ourAppIsOnTop()) return pass(500)
            phone.back()
        }
        launch()
    }

    /** Whether this walk was asked to look in the dark: the app then starts in its dark mode. */
    protected val startsDark get() = DARK

    private companion object {
        /** The whole walk in the app's dark mode (scripts/whole-app-walk.sh, its last word). */
        val DARK = InstrumentationRegistry.getArguments().getString("look") == "dark"

        /** Only these steps, when the run names any (`-e only "31;33"`); else all. */
        val ONLY: Set<String> = InstrumentationRegistry.getArguments().getString("only").orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val WRONG = Regex("couldn['’]t|could not|can['’]t be (shown|opened|read|loaded)|something went wrong|try again|may be offline|permission.denied|not opened|failed to|no answer", RegexOption.IGNORE_CASE)

        /** Under "Active share links" on Insurance & accreditations, and what stands there when the website does not answer. */
        const val SHARE_LINKS = "orgCompliance.links.message"
        const val NO_ANSWER = "That did not work. Try again."

        /** Every map of the app credits its pictures (ui/map/OsmMap.kt). */
        const val MAP = ".map.credit"

        val BAD_ENDS = listOf(".notRead", ".notOpened", ".notFound", ".error", ".failed", ".unavailable", ".notVisible")
    }
}
