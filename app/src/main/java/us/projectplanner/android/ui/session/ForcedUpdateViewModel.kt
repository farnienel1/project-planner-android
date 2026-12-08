package us.projectplanner.android.ui.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.BuildConfig
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.appUpdateRequired
import us.projectplanner.android.rulebook.platformConfigAppPath
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/**
 * The forced-update gate (rulebook §18): `platformConfig/app`, live, and `appUpdateRequired` with this build's
 * versionCode. It covers everything, signed in or out, as on iOS. Without the path or an answer it never blocks.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ForcedUpdateViewModel @Inject constructor(
    engine: RulebookEngine,
    config: PlatformConfigRepository,
) : ViewModel() {
    val updateRequired: StateFlow<Boolean> = flow {
        // The path is a rulebook constant. If the engine has no answer (say it is restarting), ask again shortly;
        // meanwhile nothing is blocked.
        var path = engine.platformConfigAppPath()
        while (path.isNullOrBlank()) {
            delay(30.seconds)
            path = engine.platformConfigAppPath()
        }
        emit(path)
    }
        .flatMapLatest { path -> config.config(path) }
        .map { engine.appUpdateRequired(BuildConfig.VERSION_CODE, it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
}
