package com.example.nikonbridge.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.nikonbridge.camera.CameraDevice
import com.example.nikonbridge.camera.CameraRepository
import com.example.nikonbridge.camera.ConnectionState
import com.example.nikonbridge.data.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** UI state holder shared by all screens. */
class BridgeViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = SettingsStore(app)
    val repo = CameraRepository(app, settings)

    val state: StateFlow<ConnectionState> = repo.state
    val photos = repo.photos
    val progress = repo.progress
    val syncedIds = repo.syncedIds

    private val _devices = MutableStateFlow<List<CameraDevice>>(emptyList())
    val devices: StateFlow<List<CameraDevice>> = _devices.asStateFlow()

    private val _discovering = MutableStateFlow(false)
    val discovering: StateFlow<Boolean> = _discovering.asStateFlow()

    fun discover() = viewModelScope.launch {
        _discovering.value = true
        _devices.value = repo.discover()
        _discovering.value = false
    }

    fun connect(ip: String, name: String = "Nikon", joinHotspot: Boolean = false) =
        viewModelScope.launch { repo.connect(ip, name, joinHotspot) }

    fun disconnect() = repo.disconnect()
    fun refreshPhotos() = viewModelScope.launch { repo.refreshPhotos() }
    fun download(handles: List<Int>) = viewModelScope.launch { repo.download(handles) }
    fun syncAll() = viewModelScope.launch { repo.syncAll() }
    fun capture() = viewModelScope.launch { repo.capture() }

    fun clearSyncRecords() = viewModelScope.launch { settings.clearSyncRecords() }

    override fun onCleared() {
        super.onCleared()
        repo.release()
    }
}
