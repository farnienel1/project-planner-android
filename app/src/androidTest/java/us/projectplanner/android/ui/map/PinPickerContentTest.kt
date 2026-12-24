package us.projectplanner.android.ui.map

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.MapTile
import us.projectplanner.android.data.MapTileSource
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import java.util.concurrent.CopyOnWriteArrayList

/** "Set pin on map" (iOS `MapPinPickerView`), and the map under it. No test calls the network. */
@RunWith(AndroidJUnit4::class)
class PinPickerContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val office = MapPoint(51.5074, -0.1278)
    private val used = mutableListOf<MapPoint>()
    private var cancels = 0

    private fun show(pin: MapPoint? = null, saving: Boolean = false) =
        rule.setContent { PinPickerContent(pin, office, onCancel = { cancels++ }, onUse = { used += it }, saving = saving) }

    private fun tapTheMap() {
        rule.onNodeWithTag("pinPicker.map").performTouchInput { click(center) }
        // The map waits a moment to tell a tap from a double tap.
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    @Test fun aTapDropsThePinAndUseThisPinHandsItOver() {
        show()
        rule.onNodeWithTag("pinPicker.use").assertIsNotEnabled()
        rule.onNodeWithTag("pinPicker.message").assertTextEquals("Tap the map where the site is.")
        tapTheMap()
        rule.onNodeWithTag("pinPicker.map.pin.site").assertIsDisplayed()
        rule.onNodeWithTag("pinPicker.use").assertIsEnabled().performClick()
        // The middle of the map is where it opened: the office.
        assertEquals(office.latitude, used.single().latitude, 0.0005)
        assertEquals(office.longitude, used.single().longitude, 0.0005)
    }

    @Test fun aPinAlreadySetIsShownAndKeptUnlessMoved() {
        val pin = MapPoint(51.4975, -0.1612)
        show(pin)
        rule.onNodeWithTag("pinPicker.map.pin.site").assertIsDisplayed()
        rule.onNodeWithTag("pinPicker.use").performClick()
        assertEquals(listOf(pin), used)
        rule.onNodeWithTag("pinPicker.map").performTouchInput { swipeLeft() }
        tapTheMap()
        rule.onNodeWithTag("pinPicker.use").performClick()
        assertTrue("the map moved, so the middle is further east", used.last().longitude > pin.longitude)
    }

    @Test fun cancelHandsNothingOver() {
        show()
        tapTheMap()
        rule.onNodeWithTag("pinPicker.cancel").performClick()
        assertEquals(1, cancels)
        assertTrue(used.isEmpty())
    }

    @Test fun whileSavingNothingCanBePressed() {
        show(office, saving = true)
        rule.onNodeWithTag("pinPicker.use").assertIsNotEnabled()
        rule.onNodeWithTag("pinPicker.cancel").assertIsNotEnabled()
        rule.onNodeWithText("Saving…").assertIsDisplayed()
    }

    /** The map asks its source for the tiles in view, each once, and for nothing else. */
    @Test fun onlyTheTilesInViewAreAskedFor() {
        val asked = CopyOnWriteArrayList<MapTile>()
        val state = OsmMapState(OsmMapState.MapArea(office, 0.02))
        val source = MapTileSource { tile -> asked += tile; null }
        rule.setContent { CompositionLocalProvider(LocalMapTiles provides source) { OsmMap(state, emptyList(), "map") } }
        rule.waitUntil(5_000) { asked.isNotEmpty() }
        rule.runOnIdle { assertEquals(state.tiles().toSet(), asked.toSet()) }
        assertEquals(asked.size, asked.distinct().size)
    }

    @Test fun underEachCondition() {
        rule.showUnderEachCondition(content = { PinPickerContent(office, office, onCancel = {}, onUse = {}) }) {
            rule.onNodeWithTag("pinPicker.cancel").assertUsable()
            rule.onNodeWithTag("pinPicker.use").assertUsable()
            rule.onNodeWithText("Set pin on map").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("pinPicker.message").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("pinPicker.map.zoomIn").assertUsable()
            rule.onNodeWithTag("pinPicker.map.zoomOut").assertUsable()
            rule.onNodeWithTag("pinPicker.map.credit").assertUsable()
        }
    }
}
