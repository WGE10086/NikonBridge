package com.example.nikonbridge.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.nikonbridge.camera.CameraDevice
import com.example.nikonbridge.camera.CameraRepository
import com.example.nikonbridge.camera.ConnectionState
import com.example.nikonbridge.data.SettingsStore
import com.example.nikonbridge.update.UpdateCheckResult
import com.example.nikonbridge.update.UpdateInfo
import com.example.nikonbridge.update.UpdateManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** UI state for the online self-update flow. */
sealed class UpdateUiState {
    object Idle : UpdateUiState()
    object Checking : UpdateUiState()
    object UpToDate : UpdateUiState()
    data class Available(val info: UpdateInfo) : UpdateUiState()
    data class Downloading(val progress: Int) : UpdateUiState()
    data class ReadyToInstall(val path: String) : UpdateUiState()
    data class Error(val message: String) : UpdateUiState()
    object NeedInstallPermission : UpdateUiState()
}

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

    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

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

    // ---- online self-update ---------------------------------------------------

    fun checkUpdate() = viewModelScope.launch {
        _updateState.value = UpdateUiState.Checking
        _updateState.value = when (val r = UpdateManager.checkForUpdate(getApplication())) {
            is UpdateCheckResult.Available -> UpdateUiState.Available(r.info)
            UpdateCheckResult.UpToDate -> UpdateUiState.UpToDate
            is UpdateCheckResult.Error -> UpdateUiState.Error(r.message)
        }
    }

    fun downloadUpdate(info: UpdateInfo) = viewModelScope.launch {
        _updateState.value = UpdateUiState.Downloading(0)
        try {
            val apk = UpdateManager.downloadApk(getApplication(), info) { pct ->
                _updateState.value = UpdateUiState.Downloading(pct)
            }
            _updateState.value = UpdateUiState.ReadyToInstall(apk.absolutePath)
        } catch (e: Exception) {
            _updateState.value = UpdateUiState.Error(e.message ?: "下载失败")
        }
    }

    fun resetUpdateState() {
        _updateState.value = UpdateUiState.Idle
    }

    override fun onCleared() {
        super.onCleared()
        repo.release()
    }
}
