package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.showUnderEachCondition

/** [PPSwitch]: the iPhone's white knob on a switch that is on, in light and dark mode, whether or not it can be changed. */
@RunWith(AndroidJUnit4::class)
class PPSwitchContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theKnobIsWhiteWhileOnUnderEachCondition() = rule.showUnderEachCondition(content = {
        Column {
            PPSwitch(checked = true, onCheckedChange = null, modifier = Modifier.testTag("on"))
            PPSwitch(checked = true, onCheckedChange = null, modifier = Modifier.testTag("fixed"), enabled = false)
        }
    }) {
        for (tag in listOf("on", "fixed")) {
            val image = rule.onNodeWithTag(tag).captureToImage()
            // The knob is 24 across in a track 32 high, 4 from its end.
            assertEquals(tag, Color.White, image.toPixelMap()[image.width - image.height / 2, image.height / 2])
        }
    }
}
