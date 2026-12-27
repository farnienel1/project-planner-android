package us.projectplanner.android.ui.components

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The words of every question and notice scroll and its buttons stay in sight, because each is the app's own [AlertDialog]
 * (known issue #982). Read from the sources, so a new one is held to it too; `AlertDialogContentTest` shows it on the phone.
 */
class DialogsScrollTest {
    /** Files that may use Material's box itself, each with its reason. Only the frame is one: it is drawn with it. */
    private val materialsOwn = setOf("AlertDialog.kt")

    private val sources = File("src/main").walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }

    @Test fun everyBoxIsTheAppsOwn() {
        val material = Regex("""androidx\.compose\.material3\.(\*|(Basic)?AlertDialog\b)""")
        assertEquals(materialsOwn, sources.filterValues { material.containsMatchIn(it) }.keys)
    }

    /** A sheet of Material's own would make the phone's clock dark over a navy page (known issue #1498; `StatusBarContentTest`). */
    @Test fun everySheetIsTheAppsOwn() {
        val material = Regex("""androidx\.compose\.material3\.(\*|ModalBottomSheet\b)""")
        assertEquals(setOf("ModalBottomSheet.kt"), sources.filterValues { material.containsMatchIn(it) }.keys)
    }

    /** From the call's `(` to the `)` that closes it. */
    private fun call(source: String, open: Int): String {
        var depth = 0
        for (i in open until source.length) {
            if (source[i] == '(') depth++
            if (source[i] == ')' && --depth == 0) return source.substring(open, i + 1)
        }
        return source.substring(open)
    }

    /** A list or a scroll of its own in the box would crash: a scroll inside a scroll has no end to its height. */
    @Test fun nothingInABoxScrollsByItself() {
        val scrolls = Regex("""verticalScroll\(|\bLazy(Column|VerticalGrid|VerticalStaggeredGrid)\(""")
        val boxes = (sources - materialsOwn).flatMap { (name, source) ->
            Regex("""(?<![\w.])AlertDialog\(""").findAll(source).map { name to call(source, it.range.last) }.toList()
        }
        assertTrue("${boxes.size} found", boxes.size >= 100)
        assertEquals(emptyList<String>(), boxes.filter { (_, box) -> scrolls.containsMatchIn(box) }.map { it.first })
    }
}
