package app.vyta.shared.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Process-lifetime monitor of the default network, so it is registered once and never unregistered. "Online"
 * means the network claims to reach the internet and the system validated it; a captive portal counts as offline.
 * Requires `ACCESS_NETWORK_STATE`.
 */
class AndroidNetworkMonitor(
    context: Context,
) : NetworkMonitor {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val online = MutableStateFlow(currentlyOnline())

    override val isOnline: StateFlow<Boolean> get() = online

    init {
        manager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    online.value = capabilities.isOnline()
                }

                override fun onLost(network: Network) {
                    // Another network may have taken over at the same moment; the answer is the current state.
                    online.value = currentlyOnline()
                }
            },
        )
    }

    private fun currentlyOnline(): Boolean = manager.getNetworkCapabilities(manager.activeNetwork)?.isOnline() == true

    private fun NetworkCapabilities.isOnline(): Boolean =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
