package us.projectplanner.android.ui.components

import android.content.res.Configuration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * [WholeWordsAutoSize]'s smallest size, on the phone (Android's own text scaling, non-linear from ×1.3). Layout only,
 * no rule.
 */
@RunWith(AndroidJUnit4::class)
class WholeWordsAutoSizeTest {
    /**
     * #190 review M1: the bottom bar's names (`MainTabs.kt` `BarNameSize`: 10 sp, half, two lines, never under 10 dp)
     * can shrink to exactly 10 dp at each of Android's text sizes. In 0.5 sp steps alone they stopped above it (at ×1.8
     * at 6 sp, 10.8 dp), so a name that fits a tab at 10 dp could still be split there.
     */
    @Test fun theBarNamesCanShrinkToExactlyTenDpAtEveryTextSize() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val size = WholeWordsAutoSize(10.sp, minScale = 0.5f, lines = 2, minDrawn = 10.dp)
        val missed = listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f).mapNotNull { scale ->
            val config = Configuration(app.resources.configuration).apply { fontScale = scale }
            val density = Density(app.createConfigurationContext(config))
            val drawn = with(density) { size.smallest(density).toDp() }
            if (abs(drawn.value - 10f) > 0.05f) "×$scale: smallest drawn $drawn (${size.smallest(density)})" else null
        }
        assertTrue("The bar names stop above 10 dp:\n" + missed.joinToString("\n"), missed.isEmpty())
    }
}
