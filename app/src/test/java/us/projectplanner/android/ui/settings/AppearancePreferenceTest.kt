package us.projectplanner.android.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.ui.theme.PPAppearance

/**
 * Settings → Appearance on this phone, after iOS `ThemePreference` and `AppSettingsStore`: the raw values `light`,
 * `dark`, `system` under `appAppearanceMode`, default light, and "System" following the phone (iOS `.unspecified`).
 * Device only (RULEBOOK §15): no rulebook function is involved.
 */
class AppearancePreferenceTest {
    private class MemoryStore : AppearanceStore {
        var value: String? = null
        override fun get(): String? = value
        override fun set(value: String) { this.value = value }
    }

    @Test fun storedValuesAreIosRawValues() {
        assertEquals(listOf("light", "dark", "system"), ThemeChoice.entries.map { it.stored })
        assertEquals("appAppearanceMode", AppearanceStore.KEY)
    }

    @Test fun defaultIsLightAsOnIos() {
        assertEquals(ThemeChoice.Light, ThemeChoice.DEFAULT)
        assertEquals(ThemeChoice.Light, ThemeChoice.of(null))
        assertEquals(ThemeChoice.Light, AppearancePreference(MemoryStore()).load())
    }

    @Test fun unknownValuesKeepTheDefault() {
        // iOS `ThemePreference(rawValue:)` is case-sensitive and nil for anything else, so the default stays.
        assertEquals(ThemeChoice.Light, ThemeChoice.of(""))
        assertEquals(ThemeChoice.Light, ThemeChoice.of("Dark"))
        assertEquals(ThemeChoice.Light, ThemeChoice.of("auto"))
    }

    @Test fun eachStoredValueReadsBack() {
        assertEquals(ThemeChoice.Light, ThemeChoice.of("light"))
        assertEquals(ThemeChoice.Dark, ThemeChoice.of("dark"))
        assertEquals(ThemeChoice.System, ThemeChoice.of("system"))
    }

    @Test fun saveWritesTheRawValueAndLoadReadsIt() {
        val store = MemoryStore()
        val preference = AppearancePreference(store)
        assertNull(store.value)
        preference.save(ThemeChoice.Dark)
        assertEquals("dark", store.value)
        assertEquals(ThemeChoice.Dark, preference.load())
        preference.save(ThemeChoice.System)
        assertEquals("system", store.value)
        assertEquals(ThemeChoice.System, preference.load())
        preference.save(ThemeChoice.Light)
        assertEquals("light", store.value)
        assertEquals(ThemeChoice.Light, preference.load())
    }

    @Test fun lightAndDarkIgnoreThePhone() {
        assertFalse(ThemeChoice.Light.isDark(systemDark = false))
        assertFalse(ThemeChoice.Light.isDark(systemDark = true))
        assertTrue(ThemeChoice.Dark.isDark(systemDark = false))
        assertTrue(ThemeChoice.Dark.isDark(systemDark = true))
    }

    @Test fun systemFollowsThePhone() {
        assertFalse(ThemeChoice.System.isDark(systemDark = false))
        assertTrue(ThemeChoice.System.isDark(systemDark = true))
    }

    /** Picking a mode on the Appearance page saves it on the phone and applies it to the app at once. */
    @Test fun chooseSavesTheChoiceAndAppliesIt() {
        val store = MemoryStore()
        val before = PPAppearance.choice
        try {
            val viewModel = AppearanceViewModel(AppearancePreference(store))
            viewModel.choose(ThemeChoice.Dark)
            assertEquals("dark", store.value)
            assertEquals(ThemeChoice.Dark, PPAppearance.choice)
            assertTrue(PPAppearance.isDark)
            viewModel.choose(ThemeChoice.Light)
            assertEquals("light", store.value)
            assertEquals(ThemeChoice.Light, PPAppearance.choice)
            assertFalse(PPAppearance.isDark)
            viewModel.choose(ThemeChoice.System)
            assertEquals("system", store.value)
            assertEquals(ThemeChoice.System, PPAppearance.choice)
        } finally {
            PPAppearance.choice = before
        }
    }
}
