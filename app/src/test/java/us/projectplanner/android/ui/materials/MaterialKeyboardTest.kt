package us.projectplanner.android.ui.materials

import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import org.junit.Assert.assertEquals
import org.junit.Test

/** The materials boxes start with a capital letter where the iPhone's do: words, not an address, an email or a phone number. */
class MaterialKeyboardTest {
    @Test fun wordsStartWithACapitalLetter() {
        val words = materialKeyboard(KeyboardType.Text)
        assertEquals(KeyboardCapitalization.Sentences, words.capitalization)
        assertEquals(KeyboardType.Text, words.keyboardType)
    }

    @Test fun anAddressAnEmailAndANumberDoNot() = listOf(KeyboardType.Uri, KeyboardType.Email, KeyboardType.Phone).forEach { type ->
        assertEquals(KeyboardCapitalization.None, materialKeyboard(type).capitalization)
        assertEquals(type, materialKeyboard(type).keyboardType)
    }
}
