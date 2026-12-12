package us.projectplanner.android.ui.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.content.edit
import us.projectplanner.android.R

/**
 * iOS `ThemePreference`: light, dark, or follow the phone ("System"). Stored as iOS stores it: the raw value
 * (`light` / `dark` / `system`) under `appAppearanceMode` in this phone's own preferences (iOS `UserDefaults`), never in
 * Firestore. A per-platform choice (RULEBOOK §15), so no rulebook function decides it.
 */
enum class ThemeChoice(val stored: String, @StringRes val label: Int) {
    Light("light", R.string.appearance_light),
    Dark("dark", R.string.appearance_dark),
    System("system", R.string.appearance_system);

    /** iOS `uiUserInterfaceStyle`: light → light, dark → dark, system → whatever the phone is in ([systemDark]). */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        Light -> false
        Dark -> true
        System -> systemDark
    }

    companion object {
        /** iOS `AppSettings.theme` default: `.light` ("Default to light mode always"). */
        val DEFAULT = Light

        /** iOS `ThemePreference(rawValue:)`: an unknown or missing value keeps the default. */
        fun of(stored: String?): ThemeChoice = entries.firstOrNull { it.stored == stored } ?: DEFAULT
    }
}

/** Where the choice is kept on this phone. */
interface AppearanceStore {
    fun get(): String?
    fun set(value: String)

    companion object {
        /** iOS `AppSettingsStore.appearanceDefaultsKey`. */
        const val KEY = "appAppearanceMode"
    }
}

/** Reads and saves the choice: [ThemeChoice.of] on read, the raw value on save. */
class AppearancePreference(private val store: AppearanceStore) {
    fun load(): ThemeChoice = ThemeChoice.of(store.get())
    fun save(choice: ThemeChoice) = store.set(choice.stored)
}

/** The app's own preferences file on this phone (never backed up: `allowBackup` is off). */
class SharedPreferencesAppearanceStore(context: Context) : AppearanceStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun get(): String? = if (prefs.contains(AppearanceStore.KEY)) prefs.getString(AppearanceStore.KEY, null) else null

    override fun set(value: String) {
        prefs.edit { putString(AppearanceStore.KEY, value) }
    }

    private companion object {
        const val FILE = "appearance"
    }
}
