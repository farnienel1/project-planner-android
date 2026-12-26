package us.projectplanner.android.walk

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import com.google.firebase.auth.FirebaseAuth
import java.io.File
import java.util.zip.ZipFile

/** How the phones end a text that has no more room on its last line. */
internal const val ENDS_IN_DOTS = "ends in …"

/**
 * What the admin's steps need besides the app's own pages: the phone's camera, its files and its share list (they are other
 * apps, so they are used as a person does, by what is on the screen), aeroplane mode, and the files the app made.
 */
abstract class WalkHands : WalkRig() {
    private val touch: UiAutomation
        get() = instrumentation.uiAutomation.also { ui ->
            val info = ui.serviceInfo
            val wanted = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            if (info.flags and wanted != wanted) ui.serviceInfo = info.apply { flags = flags or wanted }
        }
    private val me get() = instrumentation.targetContext.packageName

    /** Signed in as [who]: whoever else is signed in signs out first. */
    internal fun actAs(who: WalkSeed.Who) {
        val now = FirebaseAuth.getInstance().currentUser?.uid
        if (now == who.uid) {
            person = who.key
            return home()
        }
        if (now != null) signOut()
        signIn(who)
    }

    // MARK: - The phone around the app

    internal fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(touch.executeShellCommand(command)).use { it.readBytes().decodeToString() }.trim()

    /** Something on the screen that is not the app's: its app, its name, its words and its place. */
    internal class Thing(val app: String, val id: String, val words: String, val place: Rect, val isOn: Boolean)

    /** Everything on the screen outside the app: the camera, the files, the share list. */
    internal fun things(): List<Thing> {
        val all = mutableListOf<Thing>()
        fun add(node: AccessibilityNodeInfo?, deep: Int) {
            if (node == null || deep > 60) return
            val place = Rect().also(node::getBoundsInScreen)
            val words = listOfNotNull(node.text, node.contentDescription).joinToString(" ")
            if (node.isVisibleToUser) all += Thing(node.packageName?.toString().orEmpty(), node.viewIdResourceName.orEmpty().substringAfter("id/"), words, place, node.isEnabled)
            for (i in 0 until node.childCount) add(node.getChild(i), deep + 1)
        }
        runCatching { touch.windows.map { it.root } + touch.rootInActiveWindow }.getOrDefault(emptyList()).filterNotNull().distinctBy { it.windowId }
            .filter { it.packageName != me && it.packageName != "com.android.systemui" }.forEach { runCatching { add(it, 0) } }
        return all
    }

    /** The app whose window has the finger now. */
    internal fun inFront(): String = runCatching { touch.rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty()

    private fun press(thing: Thing) {
        shell("input tap ${thing.place.centerX()} ${thing.place.centerY()}")
        SystemClock.sleep(900)
    }

    /** A picture of whatever is on the screen, the app's page or not. */
    internal fun look(name: String) {
        SystemClock.sleep(500)
        val picture = touch.takeScreenshot() ?: return
        val small = Bitmap.createScaledBitmap(picture, picture.width / 2, picture.height / 2, true)
        File(book.folder, "%03d-%s.jpg".format(book.pictures + 1, fileName(name))).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 75, it) }
    }

    private fun lost(what: String): Nothing {
        look("lost-$what")
        val all = things()
        File(book.folder, "lost-${fileName(what)}.txt").writeText("in front: ${inFront()}\n" + all.joinToString("\n") { "${it.app} | ${it.id} | ${it.words} | ${it.place.toShortString()}" })
        repeat(3) {
            if (inFront() != me) touch.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            SystemClock.sleep(900)
        }
        throw NotThere("$what; on the screen: ${all.map { it.words }.filter { it.isNotBlank() }.distinct().take(15)}")
    }

    /** Taps [tag], which opens the phone's camera, takes a picture and accepts it. */
    internal fun takePhoto(tag: String, picture: String) {
        tap(tag)
        val end = SystemClock.elapsedRealtime() + 90_000
        var away = false
        var accepted = false
        var pressed = 0L
        while (SystemClock.elapsedRealtime() < end) {
            val front = inFront()
            if (front == me || front.isEmpty()) {
                if (accepted && front == me) return run { pass(800) }
                if (away && front == me) lost("The camera gave no photo")
                pass(500)
                continue
            }
            away = true
            val all = things()
            val done = all.firstOrNull { it.id == "done_button" } ?: all.firstOrNull { it.words in setOf("Done", "OK", "Use photo") && it.app == front && pressed > 0 }
            val question = all.firstOrNull { it.words.trim().uppercase() in QUESTIONS }
            val shutter = all.firstOrNull { it.id == "shutter_button" } ?: all.firstOrNull { it.words == "Shutter" }
            when {
                done != null -> {
                    look(picture)
                    press(done)
                    accepted = true
                }
                question != null -> press(question)
                shutter != null && shutter.isOn && SystemClock.elapsedRealtime() - pressed > 8_000 -> {
                    SystemClock.sleep(1_500)
                    press(shutter)
                    pressed = SystemClock.elapsedRealtime()
                }
                else -> SystemClock.sleep(700)
            }
        }
        lost("The camera did not finish")
    }

    /** A certificate among the phone's downloads, for the steps that pick a file. */
    internal fun aFileOnThePhone(): String {
        val name = "walk-certificate.pdf"
        val downloads = instrumentation.targetContext.contentResolver
        val there = downloads.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(name), null)?.use { it.count > 0 } == true
        if (there) return name
        val document = PdfDocument()
        val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        page.canvas.drawText("Walk test certificate", 72f, 72f, Paint().apply { textSize = 24f })
        document.finishPage(page)
        val uri = checkNotNull(downloads.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
        }))
        downloads.openOutputStream(uri)?.use(document::writeTo)
        document.close()
        return name
    }

    /** Taps [tag], which opens the phone's files, and picks [name] there. */
    internal fun chooseFile(tag: String, name: String) {
        tap(tag)
        val end = SystemClock.elapsedRealtime() + 60_000
        var away = false
        var chosen = false
        var looks = 0
        while (SystemClock.elapsedRealtime() < end) {
            val front = inFront()
            if (front == me || front.isEmpty()) {
                if (chosen && front == me) return run { pass(800) }
                if (away && front == me) lost("The files gave nothing")
                pass(500)
                continue
            }
            away = true
            val all = things()
            val file = all.firstOrNull { it.words.startsWith(name.substringBeforeLast('.')) }
            when {
                chosen -> all.firstOrNull { it.words.uppercase() in setOf("OPEN", "SELECT") }?.let(::press) ?: SystemClock.sleep(700)
                file != null -> {
                    look("files")
                    press(file)
                    chosen = true
                }
                // Not among the recent ones: the list of places, then Downloads.
                ++looks > 6 -> (all.firstOrNull { it.words == "Downloads" && it.id == "title" } ?: all.firstOrNull { it.words == "Show roots" })?.let(::press) ?: SystemClock.sleep(700)
                else -> SystemClock.sleep(700)
            }
        }
        lost("The phone's files did not finish")
    }

    /** Taps [tag]: the phone's own share list must come up. Looks at it and goes back without sending. */
    internal fun shareOpens(tag: String, picture: String): String {
        tap(tag)
        val end = SystemClock.elapsedRealtime() + 60_000
        while (inFront().let { it == me || it.isEmpty() }) {
            if (SystemClock.elapsedRealtime() > end) throw NotThere("Tapping $tag opened no share list: ${seen().texts.take(15)}")
            pass(500)
        }
        SystemClock.sleep(1_500)
        look(picture)
        val words = things().map { it.words }.filter { it.isNotBlank() }.distinct().take(6)
        val front = inFront()
        backToTheApp()
        return "$front: $words"
    }

    /**
     * A file that the app hands to the phone's browser, as the iPhone does: the browser must come up with a link to Google's
     * file store. What the browser shows of it cannot be seen here: nothing on this phone reaches further than the emulators.
     */
    internal fun browserOpens(picture: String): String {
        val end = SystemClock.elapsedRealtime() + 40_000
        while (inFront().let { it == me || it.isEmpty() }) {
            if (SystemClock.elapsedRealtime() > end) throw NotThere("Nothing opened the file: ${seen().texts.takeLast(12)}")
            pass(500)
        }
        SystemClock.sleep(1_500)
        look(picture)
        val front = inFront()
        // The phone's own line about it: the browser has put pages of its own on top by now.
        val asked = shell("logcat -d -s ActivityTaskManager:I").lineSequence().lastOrNull { "START" in it && "act=android.intent.action.VIEW" in it }.orEmpty().trim()
        if ("dat=https://${WalkRunner.STORAGE}" !in asked) fault("$front was not asked for a stored file: ${asked.take(200)}")
        backToTheApp()
        return front
    }

    /** Aeroplane mode, as the phone's own switch does it. */
    internal fun aeroplane(on: Boolean) {
        shell("cmd connectivity airplane-mode ${if (on) "enable" else "disable"}")
        val now = await(60) { s -> s.tags.contains("offlineBanner") == on }
        if (("offlineBanner" in now.tags) != on) fault("Aeroplane mode ${if (on) "on" else "off"}: the bar at the top does not say so after 60 s")
    }

    // MARK: - More hands in the app

    /** The first tag on the page (scrolled through, if need be) that [pattern] matches as a whole. */
    internal fun tagLike(pattern: String, seconds: Int = 20): String {
        val regex = Regex(pattern)
        return await(seconds) { s -> s.tags.any(regex::matches) }.tags.filter(regex::matches).minOrNull()
            ?: whole(null).tags.filter(regex::matches).minOrNull() ?: throw NotThere("Nothing like $pattern is on the page: ${seen().texts.take(15)}")
    }

    /** Picks one row of a wheel or a menu: it is brought into view in its own list, which the page's own [tap] would scroll on. */
    internal fun choose(tag: String) {
        find(hasTestTag(tag), tag, 20)
        runCatching { one(tag).performScrollTo() }
        pass(300)
        one(tag).performSemanticsAction(SemanticsActions.OnClick)
        remark("$tag was picked by calling its action, not with a finger")
        pass(400)
    }

    /** The booking editor's END wheel, on the hour [hour] (and the quarter [minute]). */
    internal fun endAt(hour: Int, minute: Int = 0) {
        if ("bookingEditor.endTile" in await(15) { s -> "bookingEditor.endTile" in s.tags || s.tags.any { it.startsWith("bookingEditor.end.hour.") } }.tags) tap("bookingEditor.endTile")
        choose(tagLike("bookingEditor(\\.end)?\\.hour\\.$hour"))
        choose(tagLike("bookingEditor(\\.end)?\\.minute\\.$minute"))
    }

    internal fun hold(tag: String) {
        find(hasTestTag(tag), tag, 20)
        runCatching { one(tag).performScrollTo() }
        one(tag).performTouchInput { longClick() }
        pass(600)
    }

    internal fun isOn(tag: String): Boolean? {
        find(hasTestTag(tag), tag, 20)
        return generateSequence(one(tag).fetchSemanticsNode()) { it.children.firstOrNull() }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.ToggleableState) }?.let { it == ToggleableState.On }
    }

    /**
     * Presses whichever of [buttons] comes up until [done], at most [seconds]: questions and messages come in an order the app
     * decides. Answers with the words that were on each of them.
     */
    internal fun answer(seconds: Int, vararg buttons: String, picture: String, done: (Seen) -> Boolean): String {
        val said = mutableListOf<String>()
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        while (true) {
            val now = await(3) { s -> done(s) || s.tags.any { it in buttons } }
            val button = now.tags.firstOrNull { it in buttons }
            if (button != null) {
                shot(picture)
                said += "$button: ${wordsNear(button)}"
                // It may close by itself, or from the tap before, while the finger is on its way.
                runCatching { tap(button, 3) }.onFailure { if (button in seen().tags) throw it }
                await(5) { button !in it.tags }
            } else if (done(now)) return said.joinToString("; ")
            if (SystemClock.elapsedRealtime() > end) throw NotThere("Still not done after $seconds s ($said): ${now.texts.take(15)}")
        }
    }

    /** Whether the button tagged [tag] is there and not greyed out. */
    internal fun canBeTapped(tag: String): Boolean = nodes(hasTestTag(tag)).lastOrNull()?.config?.contains(SemanticsProperties.Disabled) == false

    /** The words of the sheet or message [tag] is on. */
    internal fun wordsNear(tag: String): String {
        val root = generateSequence(one(tag).fetchSemanticsNode()) { it.parent }.last()
        fun words(node: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::words)
        return words(root).distinct().joinToString(" · ").take(260)
    }

    /** The texts on the screen as they are drawn (not what somebody typed in a box, which moves along in it). */
    internal fun texts(): List<TextLayoutResult> = nodes().filter { SemanticsProperties.EditableText !in it.config }.flatMap { node ->
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { ask -> rule.runOnUiThread { ask(layouts) } }
        layouts
    }.filter { it.layoutInput.text.isNotBlank() }

    /** A text that is cut: all its [words], and [how]. */
    internal data class Cut(val words: String, val how: String) {
        override fun toString() = "\"${words.take(60)}\" ($how)"
    }

    /** The texts on the screen that are cut. */
    internal fun cutWords(): List<Cut> = texts().mapNotNull { text -> howCut(text)?.let { Cut(text.layoutInput.text.text, it) } }.distinct()

    /** The words on the screen that go on in the next line half way, as "Timesh/eets": all of it is there to read. */
    internal fun brokenWords(): List<String> = texts().flatMap { text ->
        val words = text.layoutInput.text.text
        (0 until text.lineCount - 1).map { text.getLineEnd(it) }.filter { it in 1 until words.length && words[it - 1].isLetterOrDigit() && words[it].isLetterOrDigit() }
            .map { end -> words.take(end).takeLastWhile { it.isLetterOrDigit() } + "/" + words.drop(end).takeWhile { it.isLetterOrDigit() } }
    }.distinct()

    /** As `assertTextNotCut` measures it (PhoneConditions.kt; why not `hasVisualOverflow` is written there), a pixel of slack. */
    private fun howCut(text: TextLayoutResult): String? {
        val last = text.lineCount - 1
        val widest = (0..last).maxOf { text.getLineRight(it) - text.getLineLeft(it) }
        return when {
            text.isLineEllipsized(last) -> ENDS_IN_DOTS
            text.multiParagraph.didExceedMaxLines || text.getLineEnd(last, visibleEnd = true) < text.layoutInput.text.trimEnd().length -> "its end is missing"
            widest > text.size.width + 1f -> "wider than its place"
            text.multiParagraph.height > text.size.height + 1f -> "taller than its place"
            else -> null
        }
    }

    /** The PDF [name] that was just tapped opens inside the app: its first page is drawn, not only the viewer around it. Then Back. */
    internal fun opensAsPdf(name: String) {
        val s = await(40) { "fileViewer.pdf.page.0" in it.tags || "fileViewer.message" in it.tags }
        shot(name)
        if ("fileViewer.pdf.page.0" !in s.tags) fault("$name did not open inside the app: ${s.texts.takeLast(6)}")
        back()
        await(10) { s2 -> s2.tags.none { it.startsWith("fileViewer") } }
    }

    // MARK: - Files the app made

    internal fun now() = System.currentTimeMillis()

    /** The newest file ending in [ending] that the app made since [since], waited for. */
    internal fun made(ending: String, since: Long, seconds: Int = 20): File {
        val context = instrumentation.targetContext
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        while (true) {
            listOf(context.cacheDir, context.filesDir).flatMap { it.walkTopDown().toList() }
                .filter { it.isFile && it.name.endsWith(ending, ignoreCase = true) && it.lastModified() >= since - 1_000 && it.length() > 0 }
                .maxByOrNull { it.lastModified() }?.let { return it }
            if (SystemClock.elapsedRealtime() > end) throw NotThere("The app made no $ending file")
            pass(500)
        }
    }

    /** Opens the PDF [file] as another app would, keeps it and a picture of its first page as [name], and says what it is. */
    internal fun pdf(file: File, name: String): String {
        file.copyTo(File(book.folder, "${fileName(name)}.pdf"), overwrite = true)
        return PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
            renderer.openPage(0).use { page ->
                val picture = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                page.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                File(book.folder, "%03d-%s.jpg".format(book.pictures + 1, fileName("$name first page"))).outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            }
            "${file.name}, ${renderer.pageCount} pages, ${file.length() / 1024} KB"
        }
    }

    /** Opens the Excel file [file], keeps it as [name], and gives the words in its cells. */
    internal fun excel(file: File, name: String): List<String> {
        file.copyTo(File(book.folder, "${fileName(name)}.xlsx"), overwrite = true)
        return ZipFile(file).use { zip ->
            zip.entries().asSequence().filter { it.name.startsWith("xl/") && it.name.endsWith(".xml") && ("sheet" in it.name || "sharedStrings" in it.name) }
                .flatMap { entry -> Regex("<(?:t|v)[^>]*>([^<]*)</").findAll(zip.getInputStream(entry).readBytes().decodeToString()).map { it.groupValues[1] } }
                .filter { it.isNotBlank() }.toList()
        }
    }

    private companion object {
        /** The camera's own first questions (where photos are taken, a hint), and the phone's permission question. */
        val QUESTIONS = setOf("NEXT", "NO THANKS", "GOT IT", "SKIP", "ALLOW", "WHILE USING THE APP", "ONLY THIS TIME", "DENY", "CONTINUE")
    }
}
