package us.projectplanner.android.data.offline

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Starts a replay pass whenever the phone is online with someone signed in: at launch, when the connection returns
 * and when the person signs in (iOS replays on reconnect and on launch, `SmartCacheService`). The pass itself is
 * [OutboxReplayer]; this only says when.
 *
 * The trigger is `offlineReplay` (`SYNC_WRITE_TRIGGERS`): it sends only what the person queued, never a re-save.
 */
class OutboxSync(
    private val online: Flow<Boolean>,
    private val signedInUserId: Flow<String?>,
    private val replayer: OutboxReplayer,
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(online, signedInUserId) { isOnline, uid -> if (isOnline) uid?.takeIf { it.isNotBlank() } else null }
                .distinctUntilChanged()
                // `collect`, not `collectLatest`: a pass is never cancelled half way, so a change Firestore already holds
                // is never left in the queue to be sent again.
                .collect { uid -> if (uid != null) replayer.replay(uid) }
        }
    }
}
