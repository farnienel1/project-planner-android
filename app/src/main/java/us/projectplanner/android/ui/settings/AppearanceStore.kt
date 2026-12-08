package us.projectplanner.android.ui.settings

import androidx.annotation.StringRes
import us.projectplanner.android.R

/**
 * iOS `ThemePreference`: light, dark, or follow the phone. Only [Light] is offered on Android for now (Settings →
 * Appearance shows the others disabled), so no choice is stored yet.
 */
enum class ThemeChoice(val stored: String, @StringRes val label: Int) {
    Light("light", R.string.appearance_light),
    Dark("dark", R.string.appearance_dark),
    System("system", R.string.appearance_system);

    companion object {
        fun of(stored: String?): ThemeChoice = entries.firstOrNull { it.stored == stored } ?: System
    }
}
