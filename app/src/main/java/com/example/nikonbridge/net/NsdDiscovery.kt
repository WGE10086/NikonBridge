package com.example.nikonbridge.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Discovers cameras advertising PTP/IP over Bonjour/mDNS (_ptp._tcp.local).
 * Works in router/STA mode where the camera and phone share a network.
 */
class NsdDiscovery(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager

    data class CameraService(val name: String, val host: String, val port: Int)

    suspend fun discover(timeoutMs: Long = 4000): List<CameraService> =
        suspendCancellableCoroutine { cont ->
            val found = mutableListOf<CameraService>()
            var listener: NsdManager.DiscoveryListener? = null
            var resolved = 0
            val expected = 16

            fun finish() {
                listener?.let { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) {} }
                if (cont.isActive) cont.resume(found.distinctBy { it.host })
            }

            listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String?) {}
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) { finish() }
                override fun onDiscoveryStopped(serviceType: String?) {}
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) { finish() }

                override fun onServiceFound(service: NsdServiceInfo) {
                    if (!service.serviceType.contains("_ptp")) return
                    if (resolved++ >= expected) return
                    nsd.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(service: NsdServiceInfo?, errorCode: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            info.host?.hostAddress?.let { host ->
                                found.add(CameraService(info.serviceName, host, info.port))
                            }
                        }
                    })
                }
                override fun onServiceLost(service: NsdServiceInfo?) {}
            }

            val timeout = android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ finish() }, timeoutMs)
            cont.invokeOnCancellation { finish() }
            try { nsd.discoverServices("_ptp._tcp.", NsdManager.PROTOCOL_DNS_SD, listener) }
            catch (_: Exception) { finish() }
            @Suppress("UNUSED_VARIABLE") val keepTimeout = timeout
        }
}
