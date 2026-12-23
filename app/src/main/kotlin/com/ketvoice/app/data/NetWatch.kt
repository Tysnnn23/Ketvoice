package com.ketvoice.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/** 9.2: tells [Net] that the phone went from one network to another (Wi-Fi, mobile), so that no request waits on the former one. */
internal object NetWatch : ConnectivityManager.NetworkCallback() {
    @Volatile private var current: Network? = null
    @Volatile private var lost = false

    /** Off the main thread: a call to another process. */
    fun start(context: Context) {
        runCatching { context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(this) }
    }

    override fun onAvailable(network: Network) {
        val before = current
        current = network
        // The first word is the network the app started on: its connections are good.
        if (lost || (before != null && before != network)) Net.renew()
        lost = false
    }

    override fun onLost(network: Network) { lost = true }
}
