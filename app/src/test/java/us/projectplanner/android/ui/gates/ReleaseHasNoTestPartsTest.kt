package us.projectplanner.android.ui.gates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Launch check 5.4, read from the source: nothing for testing is in the app people install, and what the release app
 * writes to the phone's log never carries an error's own words (they can hold an address or a document's path).
 * `scripts/check-release-manifest.sh` checks the built release: not debuggable, no cleartext, no backups, its permissions.
 */
class ReleaseHasNoTestPartsTest {
    private val sources = listOf("src/main", "src/release", "../core/data/src/main", "../core/rulebook/src/main")

    /** Every line of shipped Kotlin outside comments, with its file. */
    private val lines: List<Pair<String, String>> = sources.flatMap { root -> File(root).walk().filter { it.extension == "kt" }.toList() }.flatMap { file ->
        file.readText().replace(Regex("""(?<!\S)/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("""(?<!:)//.*"""), "").lines().map { file.name to it }
    }

    @Test fun nothingForTestingIsInTheReleaseCode() {
        assertTrue("no code was read", lines.size > 50_000)
        val testing = Regex("""DebugAppCheck|StrictMode|useEmulator|10\.0\.2\.2|setWebContentsDebuggingEnabled|printStackTrace|Timber|\bprint(ln)?\(""")
        assertEquals(emptyList<Pair<String, String>>(), lines.filter { (_, line) -> testing.containsMatchIn(line) })
    }

    /** `Log.w(tag, "words", error)` prints the error's message and its trace: the kind of error is enough. */
    @Test fun noErrorIsWrittenWholeToTheLog() {
        val logs = lines.filter { (_, line) -> Regex("""\bLog\.[a-z]+\(""").containsMatchIn(line) }
        assertTrue("no log line was read", logs.isNotEmpty())
        assertEquals(emptyList<Pair<String, String>>(), logs.filter { (_, line) -> Regex("""\bLog\.[a-z]+\([^,]+,.*,\s*[\w.]+\)""").containsMatchIn(line) })
    }

    @Test fun theReleaseAppProvesItselfWithPlayIntegrityOnly() {
        val release = File("src/release/java").walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        assertTrue("PlayIntegrityAppCheckProviderFactory" in release)
        val build = File("build.gradle.kts").readText()
        assertEquals(listOf("debugImplementation"), Regex("""(\w+)"?\(libs\.firebase\.appcheck\.debug\)""").findAll(build).map { it.groupValues[1] }.toList())
        assertFalse("no build type is made debuggable by hand", Regex("""isDebuggable\s*=\s*true""").containsMatchIn(build))
    }
}
