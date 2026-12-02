package io.github.xdanmo.dumpyard.queue

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings

interface NetworkStatusProvider {
    fun isOnline(): Boolean
    fun isUnmetered(): Boolean
}

class AndroidNetworkStatusProvider(
    private val context: Context,
) : NetworkStatusProvider {
    override fun isOnline(): Boolean {
        val airplaneOn = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        }.getOrDefault(false)
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return !airplaneOn
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return !airplaneOn && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun isUnmetered(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}
