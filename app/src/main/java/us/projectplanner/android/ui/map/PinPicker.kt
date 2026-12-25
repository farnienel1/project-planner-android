package us.projectplanner.android.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.clearOfTheSides
import us.projectplanner.android.ui.components.ppNavyPlainBar
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPSystem

/** Where a map opens when nothing says otherwise: central London, as the iPhone's. */
internal val London = MapPoint(51.5074, -0.1278)

/** How much of the map the pin picker and a chosen job show, in degrees (iOS span 0.02). */
internal const val JOB_SPAN = 0.02

private val PointSaver = listSaver<MapPoint?, Double>(
    save = { it?.let { p -> listOf(p.latitude, p.longitude) } ?: emptyList() },
    restore = { if (it.size == 2) MapPoint(it[0], it[1]) else null },
)

/**
 * iOS `MapPinPickerView` ("Set pin on map") as a full-screen page: the map opens on [pin], else on [start]; a tap drops
 * the red "Site" pin and another moves it. "Use this pin" hands it over, Cancel leaves everything as it was.
 */
@Composable
fun PinPickerDialog(pin: MapPoint?, start: MapPoint?, onCancel: () -> Unit, onUse: (MapPoint) -> Unit, saving: Boolean = false, message: String? = null) {
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PinPickerContent(pin, start, onCancel, onUse, saving, message)
    }
}

@Composable
internal fun PinPickerContent(pin: MapPoint?, start: MapPoint?, onCancel: () -> Unit, onUse: (MapPoint) -> Unit, saving: Boolean = false, message: String? = null) {
    var chosen by rememberSaveable(stateSaver = PointSaver) { mutableStateOf(pin) }
    val map = rememberOsmMapState { OsmMapState.MapArea(pin ?: start ?: London, JOB_SPAN) }
    Column(Modifier.fillMaxSize().background(PPInk.Page).clearOfTheSides().testTag("pinPicker")) {
        Column(Modifier.fillMaxWidth().ppNavyPlainBar().statusBarsPadding().padding(horizontal = 8.dp).padding(bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("pinPicker.cancel")) {
                    Text(stringResource(R.string.pin_picker_cancel), color = Color.White)
                }
                val ready = chosen != null && !saving
                TextButton(onClick = { chosen?.let(onUse) }, enabled = ready, modifier = Modifier.testTag("pinPicker.use")) {
                    Text(
                        stringResource(if (saving) R.string.pin_picker_saving else R.string.pin_picker_use),
                        color = if (ready) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Text(
                stringResource(R.string.pin_picker_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White,
                modifier = Modifier.padding(horizontal = 12.dp).semantics { heading() },
            )
        }
        Text(
            message ?: stringResource(R.string.pin_picker_hint),
            style = MaterialTheme.typography.bodyMedium, color = if (message != null) PPInk.RedText else PPInk.Ink2,
            // Read out when it changes: the pin that was not saved is said while the reader is still on "Use this pin".
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("pinPicker.message"),
        )
        OsmMap(
            map,
            pins = listOfNotNull(chosen?.let { MapPin("site", it, stringResource(R.string.pin_picker_site), PPSystem.Red) }),
            tag = "pinPicker.map",
            modifier = Modifier.weight(1f).fillMaxWidth(),
            onTap = { if (!saving) chosen = it },
            centreLabel = if (saving) null else stringResource(R.string.pin_picker_centre),
        )
        Spacer(Modifier.navigationBarsPadding())
    }
}
