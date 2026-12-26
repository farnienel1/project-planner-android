package us.projectplanner.android.walk

import android.content.Context
import android.util.Log
import java.io.File

/**
 * What one part of the walk did, written down line by line as it goes (`progress.tsv`), so that a crash loses nothing: the
 * next start of the same part (scripts/whole-app-walk.sh) sees which step was under way when the app stopped, writes that
 * down as a crash and goes on with the step after it. The files are pulled off the phone after every start.
 */
internal class WalkBook(context: Context, val part: String) {
    data class Line(val id: String, val person: String, val did: String, val saw: String, val result: String)

    val folder = File(context.getExternalFilesDir(null), "walk/$part").apply { mkdirs() }
    private val file = File(folder, "progress.tsv")
    private val started = LinkedHashMap<String, Line>()
    private val done = LinkedHashMap<String, Line>()
    private val kept = HashMap<String, List<String>>()

    init {
        if (file.exists()) for (row in file.readLines()) {
            val cells = row.split('\t')
            when (cells[0]) {
                START -> started[cells[1]] = Line(cells[1], cells[2], cells[3], "", "")
                DONE -> done[cells[1]] = Line(cells[1], cells[2], cells[3], cells[4], cells[5])
                KEPT -> kept[cells[1]] = cells[2].split(' ').filter { it.isNotEmpty() }
            }
        }
        started.values.filter { it.id !in done }.forEach { finish(it.copy(saw = "The app stopped (or hung) during this step; see crashes.txt", result = CRASH)) }
    }

    val pictures get() = folder.listFiles().orEmpty().count { it.name.endsWith(".jpg") }
    fun isDone(id: String) = id in done
    fun keptBy(id: String) = kept[id].orEmpty()
    val lines get() = done.values.toList()
    val faults get() = lines.filter { it.result !in FINE }

    fun start(id: String, person: String, did: String) {
        started[id] = Line(id, person, did, "", "")
        write(START, id, person, did)
    }

    fun keep(id: String, tags: List<String>) {
        kept[id] = tags
        write(KEPT, id, tags.joinToString(" "))
    }

    fun finish(line: Line) {
        done[line.id] = line
        write(DONE, line.id, line.person, line.did, line.saw, line.result)
        Log.i(WalkRunner.TAG, "$part | ${line.id} | ${line.person} | ${line.did} | ${line.saw} | ${line.result}")
    }

    /** Every step was tried: the script stops starting this part again. */
    fun close() = File(folder, "finished").writeText("yes")

    fun table() = lines.joinToString("\n") { "${it.result.padEnd(12)} ${it.id} | ${it.person} | ${it.did} | ${it.saw}" }

    private fun write(vararg cells: String) =
        file.appendText(cells.joinToString("\t") { it.replace(Regex("[\\t\\n\\r]+"), " ").trim() } + "\n")

    companion object {
        const val OK = "OK"
        const val FAULT = "FAULT"
        const val CRASH = "CRASH"

        /** A virtual phone cannot do this step: a person has to. */
        const val BY_HAND = "BY HAND"

        /** Everything there was to see is right, but a part of it was not seen: it comes from the internet, which nothing here may reach, or this phone could not do it (step 52's finger). */
        const val BLOCKED = "BLOCKED HERE"
        private val FINE = setOf(OK, BY_HAND, BLOCKED)
        private const val START = "start"
        private const val DONE = "done"
        private const val KEPT = "kept"
    }
}
