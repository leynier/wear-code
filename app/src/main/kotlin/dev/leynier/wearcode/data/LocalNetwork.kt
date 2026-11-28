package dev.leynier.wearcode.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import dev.leynier.wearcode.core.auth.Routes
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A watch usually reaches the internet through the phone's Bluetooth proxy, which cannot reach
 * LAN (or the phone's VPN) addresses, and Wear OS keeps Wi-Fi off unless an app asks for it. For
 * servers on private addresses the app asks for Wi-Fi and binds the process to it while in use.
 */
class LocalNetwork(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var wifi: Network? = null
    private val acquireLock = Mutex()

    /** True when Wi-Fi is bound (or already was); false when it did not come up in time. */
    suspend fun acquire(timeoutMs: Long = 10_000): Boolean = acquireLock.withLock {
        wifi?.let { return@withLock true }
        val available = CompletableDeferred<Network>()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                wifi = network
                connectivity.bindProcessToNetwork(network)
                available.complete(network)
            }

            override fun onLost(network: Network) {
                if (wifi == network) {
                    wifi = null
                    connectivity.bindProcessToNetwork(null)
                }
            }
        }
        synchronized(this) {
            callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
            callback = cb
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            connectivity.requestNetwork(request, cb)
            withTimeoutOrNull(timeoutMs) { available.await() } != null
        }.getOrDefault(false)
    }

    fun release() {
        synchronized(this) {
            callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
            callback = null
        }
        wifi = null
        connectivity.bindProcessToNetwork(null)
    }

    companion object {
        const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

        /** Only Android 17+ (API 37) gates LAN access behind this runtime permission. */
        fun permissionGranted(context: Context): Boolean =
            android.os.Build.VERSION.SDK_INT < 37 ||
                context.checkSelfPermission(PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED

        fun isPrivate(baseUrl: String): Boolean = Routes.isPrivate(baseUrl)
    }
}
