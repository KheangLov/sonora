package com.sonora.music.data.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the phone can reach the internet right now, and whether that costs data. */
object Connectivity {
    data class Net(val online: Boolean = true, val unmetered: Boolean = false)

    private val _state = MutableStateFlow(Net())
    val state: StateFlow<Net> = _state.asStateFlow()
    val online: Boolean get() = _state.value.online

    fun init(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        _state.value = read(cm.getNetworkCapabilities(cm.activeNetwork))
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    _state.value = read(caps)
                }

                override fun onLost(network: Network) {
                    // A new default network (if any) reports itself right after.
                    _state.value = Net(online = false, unmetered = false)
                }
            })
        }
    }

    private fun read(caps: NetworkCapabilities?): Net {
        if (caps == null) return Net(online = false, unmetered = false)
        val online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            (Build.VERSION.SDK_INT >= 30 &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED))
        return Net(online, unmetered)
    }
}
