package com.example.nikonbridge.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.coroutines.resume

/** Helpers for joining a camera's Wi-Fi hotspot (AP mode) and reading the local IP. */
class CameraWifi(private val context: Context) {

    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var activeNetwork: Network? = null
    private var activeCallback: ConnectivityManager.NetworkCallback? = null

    /** Scan for Wi-Fi networks whose SSID looks like a Nikon camera hotspot. */
    fun scanNikonHotspots(): List<Hotspot> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            // On Android 10+ startScan requires location permission and is rate-limited.
            // Best-effort: callers should also offer manual SSID entry.
            try {
                @Suppress("MissingPermission")
                wifiManager.startScan()
            } catch (_: SecurityException) { return emptyList() }
        }
        @Suppress("MissingPermission")
        val results = try { wifiManager.scanResults } catch (_: SecurityException) { emptyList() }
        return results
            .filter { isNikonSsid(it.SSID) }
            .map { Hotspot(it.SSID, it.level, it.BSSID) }
            .distinctBy { it.ssid }
            .sortedByDescending { it.signal }
    }

    /**
     * Join a camera hotspot using WifiNetworkSpecifier (Android 10+). This does not
     * open the global Wi-Fi settings and keeps other traffic on mobile data.
     */
    suspend fun joinHotspot(ssid: String, password: String? = null): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .apply { if (!password.isNullOrEmpty()) setWpa2Passphrase(password) }
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        return suspendCancellableCoroutine { cont ->
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    activeNetwork = network
                    activeCallback = this
                    connectivity.bindProcessToNetwork(network)
                    if (cont.isActive) cont.resume(true)
                }
                override fun onUnavailable() {
                    if (cont.isActive) cont.resume(false)
                }
                override fun onLost(network: Network) { activeNetwork = null }
            }
            cont.invokeOnCancellation {
                try { connectivity.unregisterNetworkCallback(callback) } catch (_: Exception) {}
            }
            try {
                connectivity.requestNetwork(request, callback)
            } catch (_: SecurityException) {
                if (cont.isActive) cont.resume(false)
            }
        }
    }

    /** Release the process-bound camera network and restore default routing. */
    fun release() {
        connectivity.bindProcessToNetwork(null)
        activeCallback?.let { try { connectivity.unregisterNetworkCallback(it) } catch (_: Exception) {} }
        activeCallback = null
        activeNetwork = null
    }

    /** Return the first non-loopback IPv4 address on the active network. */
    fun localIp(): String? {
        activeNetwork?.let { network ->
            val link = connectivity.getLinkProperties(network)
            link?.linkAddresses?.forEach { addr ->
                if (addr.address is Inet4Address) return addr.address.hostAddress
            }
        }
        return NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }

    /** The camera's gateway is usually its PTP endpoint in AP mode. */
    fun gatewayIp(): String? {
        val network = activeNetwork ?: return null
        return connectivity.getLinkProperties(network)?.routes
            ?.firstOrNull { it.gateway is Inet4Address }?.gateway?.hostAddress
    }

    data class Hotspot(val ssid: String, val signal: Int, val bssid: String?)

    companion object {
        private val NIKON_SSID = Regex("^NIKON[_\\s].+", RegexOption.IGNORE_CASE)
        fun isNikonSsid(ssid: String): Boolean = NIKON_SSID.matches(ssid.trim('"'))
    }
}
