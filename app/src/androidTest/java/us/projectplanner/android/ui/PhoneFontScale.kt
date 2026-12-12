package us.projectplanner.android.ui

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import kotlin.math.abs

/**
 * Sets the phone's own font size (Settings › Display › Font size, `font_scale`) to [scale] for one test and puts it back
 * afterwards. A dialog or a bottom sheet opens in its own window, which reads the phone's font size and not the
 * test's [SmallPhoneLargeFont] density, so this is how their large-text checks see what a person with big text sees.
 * Put it outside the compose rule (`RuleChain`), so the activity starts with the big text already set.
 */
class PhoneFontScaleRule(private val scale: Float = 2f) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val before = shell("settings get system font_scale").trim()
            shell("settings put system font_scale $scale")
            try {
                awaitFontScale(scale)
                base.evaluate()
            } finally {
                if (before.toFloatOrNull() == null) shell("settings delete system font_scale") else shell("settings put system font_scale $before")
                awaitFontScale(before.toFloatOrNull() ?: 1f)
            }
        }
    }

    private fun shell(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
    }

    /** Waits until this app's configuration has the font size (the change reaches the app a moment later). */
    private fun awaitFontScale(expected: Float) {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (abs(resources.configuration.fontScale - expected) > 0.01f) {
            check(SystemClock.uptimeMillis() < deadline) { "The phone's font size did not become $expected (it is ${resources.configuration.fontScale})" }
            SystemClock.sleep(100)
        }
    }
}
