package us.projectplanner.android.data.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

/** Whether the phone has a connection right now. One source for every screen (parity A16). */
interface Connectivity {
    val isOnline: StateFlow<Boolean>
}

/**
 * [Connectivity] from Android's `ConnectivityManager`: online while the phone's default network offers the internet,
 * as iOS reads `NWPathMonitor`'s `.satisfied` (Core/SmartCacheService.swift; a captive Wi-Fi counts as online there
 * too). It says nothing about whether a server answers: a slow server is the write layer's bounded wait (Pending sync).
 *
 * Only the default-network callback sets the value after the first read, so a snapshot taken mid-handover can never
 * overwrite a later callback. If the callback cannot be registered, the phone is treated as online: no banner, and
 * every write still goes through the write layer's bounded wait.
 */
class AndroidConnectivity(context: Context, scope: CoroutineScope) : Connectivity {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    override val isOnline: StateFlow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
            }

            override fun onLost(network: Network) {
                trySend(false)
            }
        }
        val registered = runCatching { manager.registerDefaultNetworkCallback(callback) }.isSuccess
        if (!registered) trySend(true)
        awaitClose { if (registered) runCatching { manager.unregisterNetworkCallback(callback) } }
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, currentlyOnline())

    private fun currentlyOnline(): Boolean = runCatching {
        manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)
}
