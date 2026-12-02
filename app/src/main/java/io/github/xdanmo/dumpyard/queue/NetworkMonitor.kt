package io.github.xdanmo.dumpyard.queue

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface NetworkStatusProvider {
    fun isOnline(): Boolean
    fun isUnmetered(): Boolean
    val onlineState: StateFlow<Boolean>
        get() = MutableStateFlow(isOnline())
}

class AndroidNetworkStatusProvider(
    context: Context,
) : NetworkStatusProvider {
    private val appContext = context.applicationContext
    private val cm = appContext.getSystemService(ConnectivityManager::class.java)
    private val _onlineState = MutableStateFlow(computeOnline())
    override val onlineState: StateFlow<Boolean> = _onlineState.asStateFlow()

    init {
        runCatching {
            cm?.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        _onlineState.value = computeOnline()
                    }

                    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                        _onlineState.value = hasValidatedInternet(networkCapabilities)
                    }

                    override fun onLost(network: Network) {
                        _onlineState.value = computeOnline()
                    }
                },
            )
        }
    }

    override fun isOnline(): Boolean = computeOnline().also { _onlineState.value = it }

    override fun isUnmetered(): Boolean {
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun computeOnline(): Boolean {
        val manager = cm ?: return false
        val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return hasValidatedInternet(caps)
    }

    companion object {
        internal fun hasValidatedInternet(caps: NetworkCapabilities): Boolean =
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
