package us.projectplanner.android.data.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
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
 * [Connectivity] from Android's `ConnectivityManager`: online while any network offers the internet, as iOS reads
 * `NWPathMonitor`'s `.satisfied` (Core/SmartCacheService.swift). It says nothing about whether a server answers; a
 * slow server is the write layer's bounded wait (Pending sync).
 */
class AndroidConnectivity(context: Context, scope: CoroutineScope) : Connectivity {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    override val isOnline: StateFlow<Boolean> = callbackFlow {
        val online = mutableSetOf<Network>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                synchronized(online) { online += network; trySend(online.isNotEmpty()) }
            }

            override fun onLost(network: Network) {
                synchronized(online) { online -= network; trySend(online.isNotEmpty()) }
            }
        }
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        manager.registerNetworkCallback(request, callback)
        trySend(currentlyOnline())
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, currentlyOnline())

    private fun currentlyOnline(): Boolean =
        manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}
