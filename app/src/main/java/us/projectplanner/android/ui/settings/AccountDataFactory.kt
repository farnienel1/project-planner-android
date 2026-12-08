package us.projectplanner.android.ui.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import us.projectplanner.android.data.AccountData
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.platformConfigAppPath
import us.projectplanner.android.ui.session.SessionDataViewModel

/**
 * The person's [AccountData] over the session's shared lists, with `platformConfig/app` at the rulebook's path
 * (`PLATFORM_CONFIG_APP_PATH`) for the data-check and private-pay switches.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun accountData(session: Session, shared: SessionDataViewModel, config: PlatformConfigRepository, scope: CoroutineScope): AccountData {
    val engine = shared.engine
    val platformConfig = flow { emit(engine.platformConfigAppPath()) }
        .flatMapLatest { path -> if (path.isNullOrBlank()) flowOf(null) else config.config(path) }
    return AccountData(engine, shared.organization(session), shared.listener, session, platformConfig, scope)
}
