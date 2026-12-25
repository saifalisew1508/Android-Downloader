package com.saif.downloader

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*

private fun ConnectivityManager.snapshot(): NetworkStatus {
    val network = activeNetwork ?: return NetworkStatus(Route.OFFLINE)
    val caps = getNetworkCapabilities(network) ?: return NetworkStatus(Route.UNKNOWN)
    val links = getLinkProperties(network)
    val route = when {
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) -> Route.PORTAL
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> Route.ONLINE
        else -> Route.LIMITED
    }
    val dns = when {
        links == null -> null
        !links.isPrivateDnsActive -> "Inactive"
        else -> links.privateDnsServerName ?: "Automatic"
    }
    val transport = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        else -> null
    }
    return NetworkStatus(route, caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN), dns,
        transport, !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
}

// Signal changes only. Read one coherent snapshot off the callback and UI threads,
// including when Android changes the default network before delivering onLost.
private fun networkChanges(context: Context) = callbackFlow<Unit> {
    val manager = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(Unit) }
        override fun onLost(network: Network) { trySend(Unit) }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(Unit) }
        override fun onLinkPropertiesChanged(network: Network, links: LinkProperties) { trySend(Unit) }
    }
    manager.registerDefaultNetworkCallback(callback)
    trySend(Unit)
    awaitClose { runCatching { manager.unregisterNetworkCallback(callback) } }
}.conflate().map {
    requireNotNull(context.getSystemService(ConnectivityManager::class.java)).snapshot()
}.distinctUntilChanged().catch { emit(NetworkStatus(Route.UNKNOWN)) }.flowOn(Dispatchers.IO)

@Composable
internal fun rememberNetworkStatus(): NetworkStatus {
    val context = LocalContext.current.applicationContext
    return remember(context) { networkChanges(context) }
        .collectAsStateWithLifecycle(initialValue = NetworkStatus()).value
}
