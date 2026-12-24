package us.projectplanner.android.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import us.projectplanner.android.data.MapTileSource

/** The app-wide map tiles (DataModule), for maps on any screen. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface MapTilesEntryPoint {
    fun mapTiles(): MapTileSource
}

/** Gives the maps in [content] OpenStreetMap's pictures. Only the real screens use it (see [LocalMapTiles]). */
@Composable
fun WithMapTiles(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val tiles = remember { EntryPointAccessors.fromApplication(context.applicationContext, MapTilesEntryPoint::class.java).mapTiles() }
    CompositionLocalProvider(LocalMapTiles provides tiles, content = content)
}
