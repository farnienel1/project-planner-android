package us.projectplanner.android.ui.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import us.projectplanner.android.R
import javax.inject.Inject
import javax.inject.Singleton

/** iOS `ThemePreference`: light, dark, or follow the phone. */
enum class ThemeChoice(val stored: String, @StringRes val label: Int) {
    Light("light", R.string.appearance_light),
    Dark("dark", R.string.appearance_dark),
    System("system", R.string.appearance_system);

    companion object {
        fun of(stored: String?): ThemeChoice = entries.firstOrNull { it.stored == stored } ?: System
    }
}

/**
 * The colour mode, kept on this phone only (A20). It is a display preference, not business data, so it is never written
 * to Firestore (iOS keeps it in `AppSettingsStore`); the theme reads it in `MainActivity`.
 */
@Singleton
class AppearanceStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("pp.appearance", Context.MODE_PRIVATE)
    private val current = MutableStateFlow(ThemeChoice.of(prefs.getString(KEY, null)))
    val choice: StateFlow<ThemeChoice> = current.asStateFlow()

    fun choose(choice: ThemeChoice) {
        prefs.edit { putString(KEY, choice.stored) }
        current.value = choice
    }

    private companion object {
        const val KEY = "theme"
    }
}
