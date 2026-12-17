package us.projectplanner.android.ui.gates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SignOutConfirmationText
import us.projectplanner.android.rulebook.signOutConfirmationText
import us.projectplanner.android.rulebook.signOutFinishingSyncText

/**
 * The sign-out question's words, all the rulebook's (web P38): [question] is `signOutConfirmationText`, [finishing] is
 * `SIGN_OUT_FINISHING_SYNC_TEXT`. Null words: the engine had no answer ("Couldn't load the rules — try again").
 */
data class SignOutWords(val question: SignOutConfirmationText?, val finishing: String?)

/**
 * Site audit drafts kept on this phone, which iOS counts into the question (`SiteAuditDraftStore.draftCount`). Android
 * keeps none: a personal audit is filled in and saved in one go, never stored as a draft on the phone.
 */
private const val SITE_AUDIT_DRAFTS_ON_PHONE = 0

/** The app's one [RulebookEngine], for the sign-out question (shown before a session exists too, on the gates). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SignOutWordsEntryPoint {
    fun rulebookEngine(): RulebookEngine
}

/** The engine the sign-out question asks; null (the app) uses the app's one engine. Screen tests give a failing one. */
val LocalSignOutEngine = staticCompositionLocalOf<RulebookEngine?> { null }

/**
 * The words for [pendingCount] changes waiting, asked again when the count changes or the engine becomes ready. Null
 * while the engine starts; a failed or unsupported engine gives null words. Either way the question still opens with
 * "Couldn't load the rules — try again" and every action ([SignOutQuestion]): a sign-out is never blocked.
 */
@Composable
fun rememberSignOutWords(pendingCount: Int): SignOutWords? {
    val context = LocalContext.current
    val given = LocalSignOutEngine.current
    val engine = given ?: remember(context) {
        EntryPointAccessors.fromApplication(context.applicationContext, SignOutWordsEntryPoint::class.java).rulebookEngine()
    }
    val state by engine.state.collectAsStateWithLifecycle()
    val words by produceState<SignOutWords?>(null, engine, pendingCount, state) {
        value = when (state) {
            is EngineState.Ready -> SignOutWords(
                engine.signOutConfirmationText(pendingCount, SITE_AUDIT_DRAFTS_ON_PHONE),
                engine.signOutFinishingSyncText(),
            )
            EngineState.Starting -> value
            else -> SignOutWords(null, null)
        }
    }
    return words
}
