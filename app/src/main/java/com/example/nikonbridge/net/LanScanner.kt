package com.example.nikonbridge.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Probes port 15740 across the local subnet to find a camera in STA/router mode.
 * Uses a bounded thread pool so a /24 finishes quickly without flooding the LAN.
 */
class LanScanner(private val context: Context) {

    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    data class Result(val ip: String, val rttMs: Long)

    suspend fun scan(timeoutMs: Int = 350): List<Result> = suspendCancellableCoroutine { cont ->
        val prefix = subnetPrefix() ?: run {
            if (cont.isActive) cont.resume(emptyList())
            return@suspendCancellableCoroutine
        }
        val found = ConcurrentLinkedQueue<Result>()
        val pool = Executors.newFixedThreadPool(24)
        val tasks = (1..254).map { host ->
            Runnable {
                val ip = "$prefix.$host"
                val start = System.nanoTime()
                try {
                    Socket().use { s ->
                        s.connect(InetSocketAddress(ip, 15740), timeoutMs)
                        val rtt = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                        found.add(Result(ip, rtt))
                    }
                } catch (_: Exception) { }
            }
        }
        try {
            tasks.forEach { pool.execute(it) }
            pool.shutdown()
            val done = pool.awaitTermination(12, TimeUnit.SECONDS)
            if (cont.isActive) cont.resume(found.sortedBy { it.rttMs })
        } finally {
            pool.shutdownNow()
        }
    }

    /** Probe a single IP (used when the user enters an address manually). */
    fun probe(host: String, timeoutMs: Int = 1000): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, 15740), timeoutMs); true }
    } catch (_: Exception) { false }

    private fun subnetPrefix(): String? {
        val network: Network = connectivity.activeNetwork ?: return null
        val lp: LinkProperties = connectivity.getLinkProperties(network) ?: return null
        lp.linkAddresses.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }
            ?.let { addr ->
                val parts = addr.address.hostAddress?.split(".") ?: return null
                if (parts.size == 4) return "${parts[0]}.${parts[1]}.${parts[2]}"
            }
        return null
    }
}
