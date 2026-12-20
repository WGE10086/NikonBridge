package com.example.nikonbridge.camera

/** High-level view models for the UI layer. */

data class CameraDevice(
    val id: String,
    val name: String,
    val address: String,
    val source: ConnectionSource,
    val model: String? = null,
    val paired: Boolean = false
)

enum class ConnectionSource { HOTSPOT, LAN, NSD, MANUAL, USB }

data class PhotoObject(
    val handle: Int,
    val name: String,
    val format: Int,
    val size: Long,
    val date: String,
    val width: Int = 0,
    val height: Int = 0
) {
    val isRaw: Boolean get() = format == 0xB101
    val extension: String get() = if (isRaw) "NEF" else "JPG"
    /** Stable identity independent of the volatile PTP object handle. */
    val syncId: String get() = "$name|$size|$date"
}

data class TransferProgress(
    val handle: Int,
    val name: String,
    val transferred: Long,
    val total: Long,
    val state: State
) {
    enum class State { QUEUED, DOWNLOADING, DONE, FAILED, PAUSED }
    val percent: Int get() = if (total <= 0) 0 else ((transferred * 100) / total).toInt()
}

data class RemoteSettings(
    val liveViewSize: Int = 2,       // 2=VGA, 3=XGA
    val liveViewCompression: Int = 4, // 0=Basic, 4=Fine
    val iso: Int = -1,
    val aperture: Int = -1,
    val shutter: Int = -1,
    val exposureBias: Int = 0,
    val whiteBalance: Int = 2
)

sealed class ConnectionState {
    data object Disconnected : ConnectionState()
    data object Discovering : ConnectionState()
    data class Connecting(val address: String) : ConnectionState()
    data class Connected(val device: CameraDevice) : ConnectionState()
    data class Error(val message: String) : ConnectionState()
}
