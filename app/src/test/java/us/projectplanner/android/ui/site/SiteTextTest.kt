package us.projectplanner.android.ui.site

import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class SiteTextTest {
    /** Swift's `String(format: "%.1f")` rounds a half to the even digit: 7.25 is "7.2" on the iPhone. */
    @Test fun hoursAreWrittenAsTheIPhoneWritesThem() {
        val written = listOf(0.0, 8.0, 7.5, 7.25, 7.75, 8.25, 8.04, 7.96, 0.1, 112.5).map(SiteText::hours)
        assertEquals(listOf("0", "8", "7.5", "7.2", "7.8", "8.2", "8", "8", "0.1", "112.5"), written)
        assertEquals(listOf("12.2", "12.8", "0.1"), listOf(12.25, 12.75, 0.0625).map(SiteText::hours))
    }

    @Test fun wordsStartWithACapitalLetterAndNumbersDoNot() {
        assertEquals(KeyboardCapitalization.Sentences, siteKeyboard().capitalization)
        assertEquals(KeyboardType.Text, siteKeyboard().keyboardType)
        assertEquals(KeyboardCapitalization.None, siteKeyboard(decimal = true).capitalization)
        assertEquals(KeyboardType.Decimal, siteKeyboard(decimal = true).keyboardType)
    }

    /** Read from the sources, so a new field is held to it too: Android's own keyboard starts every field with a small letter. */
    @Test fun everyFieldOfTheSitePagesSaysWhichKeyboard() {
        val fields = File("src/main/java/us/projectplanner/android/ui/site").listFiles { f -> f.extension == "kt" }.orEmpty().flatMap { file ->
            val source = file.readText()
            Regex("""\bOutlinedTextField\(""").findAll(source).map { file.name to call(source, it.range.last) }.toList()
        }
        assertEquals(true, fields.size >= 7)
        assertEquals(emptyList<String>(), fields.filter { (_, call) -> "keyboardOptions = " !in call }.map { it.first })
    }

    /** The call's `( … )` that opens at [open]. */
    private fun call(source: String, open: Int): String {
        var depth = 0
        for (i in open until source.length) {
            if (source[i] == '(') depth++
            if (source[i] == ')' && --depth == 0) return source.substring(open, i + 1)
        }
        return source.substring(open)
    }
}
