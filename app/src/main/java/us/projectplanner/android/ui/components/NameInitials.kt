package us.projectplanner.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.nameInitials

/**
 * The initials in people's avatar circles, as the rulebook gives them (`nameInitials`; iOS `PlannerUIInitials.from`):
 * a Compose function cannot ask the engine, so the names drawn together are asked for in one trip and kept.
 */
@Stable
class NameInitials(private val ask: suspend (List<String>) -> Map<String, String>?) {
    private val known = mutableStateMapOf<String, String>()
    private val waiting = LinkedHashSet<String>()

    /** Null until the rulebook has answered. */
    operator fun get(name: String): String? = known[name]

    /** Main thread only, as every composition's effects are. */
    suspend fun load(name: String) {
        if (name in known) return
        waiting += name
        // The other names of the same page have asked by the time this one goes on.
        yield()
        if (waiting.isEmpty()) return
        val names = waiting.toList()
        waiting.clear()
        // Asked for the other rows too, so not dropped when this one scrolls away.
        withContext(NonCancellable) { ask(names) }?.let(known::putAll)
    }
}

/** One for the app, so a name already asked for shows at once on the next page. */
@Singleton
class AppNameInitials @Inject constructor(@ForPages engine: RulebookEngine) {
    val names = NameInitials { engine.nameInitials(it) }
}

/** Null (a screen test with none): the circles stay empty. */
val LocalNameInitials = staticCompositionLocalOf<NameInitials?> { null }

/** The rulebook's initials for [name]; empty until it has answered. */
@Composable
fun nameInitials(name: String): String {
    val initials = LocalNameInitials.current ?: return ""
    LaunchedEffect(initials, name) { initials.load(name) }
    return initials[name].orEmpty()
}

/** [letters] in the middle of a tile of [size]: a tile does not grow with the phone's text size, so its letters do not either. */
@Composable
fun LettersTile(letters: String, size: Dp, letterSize: Dp, shape: Shape, fill: Brush, color: Color = Color.White, weight: FontWeight = FontWeight.Bold) {
    Box(Modifier.size(size).clip(shape).background(fill), contentAlignment = Alignment.Center) {
        val (points, line) = with(LocalDensity.current) { letterSize.toSp() to (letterSize * 1.25f).toSp() }
        Text(letters, fontSize = points, lineHeight = line, fontWeight = weight, color = color, maxLines = 1, softWrap = false)
    }
}
