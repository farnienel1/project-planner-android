package us.projectplanner.android.ui.map

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.MapTile
import us.projectplanner.android.data.MapTileSource
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.ui.components.openOrSay
import us.projectplanner.android.ui.components.spokenByItsRow
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow

/**
 * Where the maps on a page get their pictures. No source by default, so a page shown on its own (a test, a preview)
 * never calls the network: the grey map still pans, zooms and shows its pins. The real screens provide
 * OpenStreetMap's ([us.projectplanner.android.data.OsmTileSource]).
 */
val LocalMapTiles = staticCompositionLocalOf<MapTileSource?> { null }

/** Where a map looks: a middle point and a zoom, or a request to show an area once the map knows its size. */
@Stable
class OsmMapState internal constructor(x: Double, y: Double, zoom: Double, showing: MapArea?) {
    /** An area to show: the degrees around [centre] that must be on the map (iOS `MKCoordinateRegion`). */
    data class MapArea(val centre: MapPoint, val latitudeSpan: Double, val longitudeSpan: Double = latitudeSpan)

    internal var x by mutableDoubleStateOf(x)
        private set
    internal var y by mutableDoubleStateOf(y)
        private set
    internal var zoom by mutableDoubleStateOf(zoom)
        private set
    internal var widthDp by mutableDoubleStateOf(0.0)
        private set
    internal var heightDp by mutableDoubleStateOf(0.0)
        private set
    private var waiting: MapArea? = showing

    constructor(area: MapArea) : this(MapMaths.x(area.centre.longitude), MapMaths.y(area.centre.latitude), START_ZOOM, area)

    /** The place in the middle of the map. */
    val centre: MapPoint get() = MapPoint(MapMaths.latitude(y), MapMaths.longitude(x))

    /** Moves the map to show [area]. */
    fun show(area: MapArea) {
        x = MapMaths.x(area.centre.longitude)
        y = MapMaths.y(area.centre.latitude)
        waiting = area
        settle()
    }

    fun zoomBy(steps: Double) = zoomTo(zoom + steps, widthDp / 2, heightDp / 2)

    internal fun resized(width: Double, height: Double) {
        widthDp = width
        heightDp = height
        settle()
    }

    private fun settle() {
        val area = waiting ?: return
        if (widthDp <= 0 || heightDp <= 0) return
        zoom = MapMaths.zoomToFit(area.centre.latitude, area.latitudeSpan, area.longitudeSpan, widthDp, heightDp)
        waiting = null
    }

    internal fun panBy(rightDp: Double, downDp: Double) {
        val world = MapMaths.worldDp(zoom)
        x = (x - rightDp / world).coerceIn(0.0, 1.0)
        y = (y - downDp / world).coerceIn(0.0, 1.0)
    }

    /** Zooms, keeping the place under ([atX], [atY]) (dp from the top left) where it is. */
    internal fun zoomTo(target: Double, atX: Double, atY: Double) {
        val before = MapMaths.worldDp(zoom)
        val next = target.coerceIn(MapMaths.MIN_ZOOM, MapMaths.MAX_ZOOM)
        val after = MapMaths.worldDp(next)
        x = (x + (atX - widthDp / 2) * (1 / before - 1 / after)).coerceIn(0.0, 1.0)
        y = (y + (atY - heightDp / 2) * (1 / before - 1 / after)).coerceIn(0.0, 1.0)
        zoom = next
    }

    /** The place shown at ([atX], [atY]), in dp from the top left. */
    internal fun placeAt(atX: Double, atY: Double): MapPoint {
        val world = MapMaths.worldDp(zoom)
        return MapPoint(
            MapMaths.latitude((y + (atY - heightDp / 2) / world).coerceIn(0.0, 1.0)),
            MapMaths.longitude((x + (atX - widthDp / 2) / world).coerceIn(0.0, 1.0)),
        )
    }

    /** Where [place] is on the map, in dp from the top left. */
    internal fun positionOf(place: MapPoint): Pair<Double, Double> {
        val world = MapMaths.worldDp(zoom)
        return (MapMaths.x(place.longitude) - x) * world + widthDp / 2 to (MapMaths.y(place.latitude) - y) * world + heightDp / 2
    }

    internal fun tiles(): List<MapTile> = MapMaths.tiles(x, y, zoom, widthDp, heightDp)

    companion object {
        private const val START_ZOOM = 10.0

        internal val Saver = listSaver<OsmMapState, Double>(
            save = { state ->
                val area = state.waiting
                listOf(state.x, state.y, state.zoom) + if (area == null) emptyList() else listOf(area.centre.latitude, area.centre.longitude, area.latitudeSpan, area.longitudeSpan)
            },
            restore = { v -> OsmMapState(v[0], v[1], v[2], if (v.size == 7) MapArea(MapPoint(v[3], v[4]), v[5], v[6]) else null) },
        )
    }
}

/** A map state that survives rotation, opened on [area]. */
@Composable
fun rememberOsmMapState(vararg keys: Any?, area: () -> OsmMapState.MapArea): OsmMapState =
    rememberSaveable(*keys, saver = OsmMapState.Saver) { OsmMapState(area()) }

/** A pin on the map. [label] is what a screen reader says; [colour] the pin's; [name] is written under it, null for none. */
data class MapPin(val id: String, val place: MapPoint, val label: String, val colour: Color, val name: String? = null)

/**
 * OpenStreetMap's map, drawn in Compose (owner, 8 Dec: the iPhone's tiles, no Google Maps key): drag to move, pinch or
 * double tap to zoom, + and − for anyone who can't, a pin for each of [pins], and OpenStreetMap's name, which its
 * licence asks to be shown. [onTap] gets the place tapped (the pin picker); [centreLabel] is what a screen reader offers
 * for anyone who can't touch a place: it taps the middle of the map. [interactive] false is a still picture (the job's
 * Location page, iOS `interactionModes: []`).
 */
@Composable
fun OsmMap(
    state: OsmMapState,
    pins: List<MapPin>,
    tag: String,
    modifier: Modifier = Modifier,
    selectedPin: String? = null,
    onPin: ((String) -> Unit)? = null,
    onTap: ((MapPoint) -> Unit)? = null,
    centreLabel: String? = null,
    interactive: Boolean = true,
) {
    val source = LocalMapTiles.current
    val density = LocalDensity.current.density
    val pictures = remember(source) { TilePictures() }
    val tapped by rememberUpdatedState(onTap)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Only while the page is on screen, as `repeatOnLifecycle(STARTED)`, but on Compose's own clock, which the tests move:
    // with the app in the background no missing picture is asked for again.
    if (source != null) LaunchedEffect(source, state, lifecycle) {
        lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged()
            .collectLatest { onScreen -> if (onScreen) pictures.follow(state, source) }
    }

    val description = stringResource(R.string.map_description)
    val gestures = if (!interactive) Modifier else Modifier
        .pointerInput(state, density) {
            detectTransformGestures { centroid, pan, zoom, _ ->
                state.panBy(pan.x / density.toDouble(), pan.y / density.toDouble())
                if (zoom != 1f) state.zoomTo(state.zoom + log2(zoom.toDouble()), centroid.x / density.toDouble(), centroid.y / density.toDouble())
            }
        }
        .pointerInput(state, density) {
            detectTapGestures(
                onDoubleTap = { at -> state.zoomTo(state.zoom + 1, at.x / density.toDouble(), at.y / density.toDouble()) },
                onTap = { at -> tapped?.invoke(state.placeAt(at.x / density.toDouble(), at.y / density.toDouble())) },
            )
        }
    Box(modifier.clipToBounds().background(EmptyMap).onSizeChanged { state.resized(it.width / density.toDouble(), it.height / density.toDouble()) }) {
        Box(
            Modifier.fillMaxSize().then(gestures).semantics {
                contentDescription = description
                if (centreLabel != null) onClick(centreLabel) { tapped?.invoke(state.centre); true }
            }.testTag(tag)
                .drawBehind { drawTiles(state, pictures) },
        )
        // Only the pins in view are drawn; which they are changes far less often than the map moves.
        val shown by remember(pins, state) {
            derivedStateOf {
                pins.filter { pin ->
                    val (x, y) = state.positionOf(pin.place)
                    x in -PIN_DP..state.widthDp + PIN_DP && y in -PIN_DP..state.heightDp + PIN_DP * 2
                }
            }
        }
        PinNames(shown.asReversed().filter { !it.name.isNullOrBlank() }.sortedByDescending { it.id == selectedPin }, state, tag)
        shown.forEach { pin -> key(pin.id) { Pin(pin, state, pin.id == selectedPin, "$tag.pin.${pin.id}", onPin) } }
        if (interactive) {
            Column(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                ZoomButton(Icons.Rounded.Add, stringResource(R.string.map_zoom_in), "$tag.zoomIn") { state.zoomBy(1.0) }
                ZoomButton(Icons.Rounded.Remove, stringResource(R.string.map_zoom_out), "$tag.zoomOut") { state.zoomBy(-1.0) }
            }
        }
        Credit(tag)
    }
}

/** The map's colour where a picture has not arrived (OpenStreetMap's land grey). */
private val EmptyMap = Color(0xFFE6E4DF)
private val OnMap = Color(0xFF1F2328)
private const val PIN_DP = 48.0

@Composable
private fun BoxScope.Pin(pin: MapPin, state: OsmMapState, selected: Boolean, tag: String, onPin: ((String) -> Unit)?) {
    val density = LocalDensity.current.density
    val glyph = if (selected) 48 else 40
    Box(
        Modifier.align(Alignment.TopStart)
            .offset {
                // The glyph's point (22 of its 24 units down) sits on the place.
                val (x, y) = state.positionOf(pin.place)
                val drop = PIN_DP - glyph * 2.0 / 24
                IntOffset(((x - PIN_DP / 2) * density).toInt(), ((y - drop) * density).toInt())
            }
            .zIndex(if (selected) 1f else 0f)
            .size(PIN_DP.dp)
            .then(if (onPin != null) Modifier.clickable(role = Role.Button) { onPin(pin.id) } else Modifier)
            .semantics(mergeDescendants = true) {
                contentDescription = pin.label
                if (onPin != null) this.selected = selected else role = Role.Image
            }
            .testTag(tag),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = Color.White, modifier = Modifier.size(glyph.dp))
        Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = pin.colour, modifier = Modifier.padding(bottom = 3.dp).size((glyph - 5).dp))
    }
}

/**
 * The names under the pins (iOS `MKMarkerAnnotationView`'s title), the first of [pins] first: the chosen one, then the pins
 * on top. A name that would stand on another is left out until the map is zoomed in, as on the iPhone. The pin itself says
 * its name to a screen reader.
 */
@Composable
private fun PinNames(pins: List<MapPin>, state: OsmMapState, tag: String) {
    val density = LocalDensity.current.density
    Layout(
        content = { pins.forEach { pin -> key(pin.id) { PinName(pin.name.orEmpty(), "$tag.name.${pin.id}") } } },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val names = measurables.map { it.measure(Constraints(maxWidth = NAME_WIDTH.roundToPx())) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val taken = mutableListOf<IntRect>()
            names.forEachIndexed { index, name ->
                val (x, y) = state.positionOf(pins[index].place)
                val at = IntRect(IntOffset((x * density).toInt() - name.width / 2, (y * density).toInt() + 2.dp.roundToPx()), IntSize(name.width, name.height))
                if (taken.none { it.overlaps(at) }) {
                    taken += at
                    name.place(at.topLeft)
                }
            }
        }
    }
}

private val NAME_WIDTH = 120.dp

/** One name, dark with a white edge, so it can be read on any part of the map. */
@Composable
private fun PinName(name: String, tag: String) {
    val style = TextStyle(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    Box {
        Text(
            name, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = style.copy(drawStyle = Stroke(width = with(LocalDensity.current) { 3.dp.toPx() }, join = StrokeJoin.Round)), modifier = Modifier.clearAndSetSemantics {},
        )
        Text(name, color = OnMap, maxLines = 2, overflow = TextOverflow.Ellipsis, style = style, modifier = Modifier.spokenByItsRow().testTag(tag))
    }
}

@Composable
private fun ZoomButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.padding(bottom = 6.dp).size(48.dp).clip(shape).background(Color.White).border(0.5.dp, Color(0x33000000), shape)
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = OnMap, modifier = Modifier.size(24.dp)) }
}

/** "© OpenStreetMap contributors", opening its copyright page (openstreetmap.org/copyright asks for both). */
@Composable
private fun BoxScope.Credit(tag: String) {
    val context = LocalContext.current
    Box(
        Modifier.align(Alignment.BottomStart).heightIn(min = 48.dp)
            .clickable(role = Role.Button) {
                openOrSay(context, R.string.open_no_browser) { context.startActivity(Intent(Intent.ACTION_VIEW, OSM_COPYRIGHT.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            .testTag("$tag.credit"),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            stringResource(R.string.map_credit), fontSize = 11.sp, color = OnMap,
            modifier = Modifier.background(Color.White.copy(alpha = 0.88f)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

private const val OSM_COPYRIGHT = "https://www.openstreetmap.org/copyright"

/** The pictures a map holds: the tiles in view, and the last ones it showed. */
private class TilePictures {
    val shown = mutableStateMapOf<MapTile, ImageBitmap>()
    private val order = LinkedHashSet<MapTile>()

    /**
     * Fetches the tiles in view as the map moves, and nothing else. A tile that leaves the view before it arrives is
     * given up; one that could not be had is asked for again while it is still in view.
     */
    suspend fun follow(state: OsmMapState, source: MapTileSource) = coroutineScope {
        val running = HashMap<MapTile, Job>()
        snapshotFlow { state.tiles() }.collect { wanted ->
            val inView = wanted.toHashSet()
            running.keys.filter { it !in inView }.forEach { running.remove(it)?.cancel() }
            wanted.forEach { tile ->
                order.remove(tile)
                order.add(tile)
                if (tile !in shown && running[tile]?.isActive != true) running[tile] = fetch(tile, source)
            }
            while (order.size > KEEP) {
                val oldest = order.first()
                if (oldest in inView) break
                order.remove(oldest)
                shown.remove(oldest)
            }
            // While the map is moving, look at where it is a few times a second, not on every frame.
            delay(SETTLE_MS)
        }
    }

    private fun CoroutineScope.fetch(tile: MapTile, source: MapTileSource) = launch {
        while (true) {
            val picture = source.tile(tile)?.let { png ->
                withContext(Dispatchers.Default) {
                    BitmapFactory.decodeByteArray(png, 0, png.size, BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 })?.asImageBitmap()
                }
            }
            if (picture != null) {
                shown[tile] = picture
                return@launch
            }
            delay(RETRY_MS)
        }
    }

    private companion object {
        const val KEEP = 96
        const val SETTLE_MS = 120L
        const val RETRY_MS = 15_000L
    }
}

/** Every tile in view, or the part of a wider one that covers it until its own picture arrives. */
private fun DrawScope.drawTiles(state: OsmMapState, pictures: TilePictures) {
    val world = MapMaths.worldDp(state.zoom) * density
    val left = size.width / 2 - state.x * world
    val top = size.height / 2 - state.y * world
    state.tiles().forEach { tile ->
        val side = world / 2.0.pow(tile.zoom)
        // Rounded to whole pixels on both edges, so neighbouring tiles meet without a line between them.
        val x0 = floor(left + tile.x * side).toInt()
        val y0 = floor(top + tile.y * side).toInt()
        val to = IntOffset(x0, y0)
        val on = IntSize(floor(left + (tile.x + 1) * side).toInt() - x0, floor(top + (tile.y + 1) * side).toInt() - y0)
        for (up in 0..tile.zoom.coerceAtMost(5)) {
            val picture = pictures.shown[MapTile(tile.zoom - up, tile.x shr up, tile.y shr up)] ?: continue
            val part = picture.width shr up
            if (part == 0) break
            val inside = (1 shl up) - 1
            drawImage(
                picture, srcOffset = IntOffset((tile.x and inside) * part, (tile.y and inside) * part), srcSize = IntSize(part, part),
                dstOffset = to, dstSize = on, filterQuality = FilterQuality.Medium,
            )
            break
        }
    }
}
