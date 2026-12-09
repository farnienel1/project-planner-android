package us.projectplanner.android.ui.session

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key as composeKey
import androidx.compose.runtime.remember
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * Holds one [ViewModelStore] per signed-in session. It lives in the Activity's store, so a session's view models
 * survive rotation; [clear] ends them.
 */
class SessionStores : ViewModel() {
    private val stores = mutableMapOf<String, ViewModelStore>()

    /** The store for [key]. Any other session's store is cleared first: only one session is ever live. */
    fun store(key: String): ViewModelStore {
        stores.keys.filter { it != key }.forEach(::clear)
        return stores.getOrPut(key) { ViewModelStore() }
    }

    /** Clears every session's store but [keep]'s (a gate's own scope, opened on the same screen). */
    fun clearAll(keep: String? = null) {
        stores.keys.filter { it != keep }.forEach(::clear)
    }

    fun clear(key: String) {
        stores.remove(key)?.clear()
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

/**
 * Every `hiltViewModel()` / `viewModel()` inside [content] belongs to the session [key] (uid and organisation), not
 * to the Activity. When [content] leaves the screen for any reason but a configuration change (sign-out, a gate
 * closing, another account or organisation), those view models are cleared, so no organisation data outlives the
 * session. The composition below is keyed too, so remembered UI state (selected tab, scroll, typed text) starts
 * afresh for another account or organisation. Known issue #7.
 *
 * A tab view model's `SavedStateHandle` survives rotation but not process death (the Activity saves only its own
 * handles). That is deliberate for organisation data: tab view models must reload, never rely on it.
 */
@Composable
fun SessionViewModelScope(key: String, content: @Composable () -> Unit) {
    val activityOwner = checkNotNull(LocalViewModelStoreOwner.current) { "No ViewModelStoreOwner" }
    val activity = LocalActivity.current
    val stores: SessionStores = viewModel(activityOwner)
    val owner = remember(key, stores) { SessionOwner(stores.store(key), activityOwner) }
    DisposableEffect(key, stores) {
        onDispose {
            if (activity?.isChangingConfigurations != true) stores.clear(key)
        }
    }
    composeKey(key) {
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { content() }
    }
}

/**
 * Shown on screens with no open session (signed out, a gate). Clears any session store a rotation left behind, but
 * not [keep]: the scope of the gate on screen now ([SessionViewModelScope] with that key), whose view models are
 * created before this effect runs and must not be cleared under it.
 */
@Composable
fun ClearSessionViewModels(keep: String? = null) {
    val activityOwner = checkNotNull(LocalViewModelStoreOwner.current) { "No ViewModelStoreOwner" }
    val stores: SessionStores = viewModel(activityOwner)
    LaunchedEffect(stores, keep) { stores.clearAll(keep) }
}

/** Uses the Activity's factory (Hilt's), so `hiltViewModel()` works unchanged inside the scope. */
private class SessionOwner(
    override val viewModelStore: ViewModelStore,
    private val parent: ViewModelStoreOwner,
) : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = (parent as HasDefaultViewModelProviderFactory).defaultViewModelProviderFactory

    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras((parent as HasDefaultViewModelProviderFactory).defaultViewModelCreationExtras)
            .apply { set(VIEW_MODEL_STORE_OWNER_KEY, this@SessionOwner) }
}
