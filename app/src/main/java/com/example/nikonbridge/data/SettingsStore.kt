package com.example.nikonbridge.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("nikonbridge_settings")

/** Persisted preferences, backed by Jetpack DataStore. */
class SettingsStore(private val context: Context) {

    val lastCameraIp: Flow<String> = context.dataStore.data.map { it[KEY_LAST_IP] ?: "" }
    val lastCameraName: Flow<String> = context.dataStore.data.map { it[KEY_LAST_NAME] ?: "" }
    val chunkSizeMb: Flow<Int> = context.dataStore.data.map { it[KEY_CHUNK_MB] ?: 4 }
    val keepWifiAlive: Flow<Boolean> = context.dataStore.data.map { it[KEY_KEEP_WIFI] ?: true }
    val autoImport: Flow<Boolean> = context.dataStore.data.map { it[KEY_AUTO_IMPORT] ?: false }
    val liveViewQuality: Flow<Int> = context.dataStore.data.map { it[KEY_LV_QUALITY] ?: 1 }
    val downloadDir: Flow<String> = context.dataStore.data.map { it[KEY_DOWNLOAD_DIR] ?: "DCIM/NikonBridge" }

    /** Stable ids of photos already imported (name|size|date). Used to skip duplicates. */
    val syncedPhotoIds: Flow<Set<String>> =
        context.dataStore.data.map { it[KEY_SYNCED_IDS] ?: emptySet() }

    /** Byte offsets of interrupted downloads, keyed by photo id. */
    val partialOffsets: Flow<Map<String, Long>> = context.dataStore.data.map { prefs ->
        (prefs[KEY_PARTIAL_OFFSETS] ?: emptySet()).associate { entry ->
            val sep = entry.indexOf('=')
            if (sep > 0) entry.substring(0, sep) to (entry.substring(sep + 1).toLongOrNull() ?: 0L)
            else entry to 0L
        }
    }

    suspend fun saveCamera(ip: String, name: String) {
        context.dataStore.edit { prefs ->
            prefs[KEY_LAST_IP] = ip
            prefs[KEY_LAST_NAME] = name
        }
    }

    suspend fun setChunkSizeMb(mb: Int) = context.dataStore.edit { it[KEY_CHUNK_MB] = mb }
    suspend fun setKeepWifiAlive(enabled: Boolean) = context.dataStore.edit { it[KEY_KEEP_WIFI] = enabled }
    suspend fun setAutoImport(enabled: Boolean) = context.dataStore.edit { it[KEY_AUTO_IMPORT] = enabled }
    suspend fun setLiveViewQuality(q: Int) = context.dataStore.edit { it[KEY_LV_QUALITY] = q }
    suspend fun setDownloadDir(dir: String) = context.dataStore.edit { it[KEY_DOWNLOAD_DIR] = dir }

    /** Record a photo as fully imported. */
    suspend fun markSynced(id: String) {
        context.dataStore.edit { prefs ->
            prefs[KEY_SYNCED_IDS] = (prefs[KEY_SYNCED_IDS] ?: emptySet()) + id
            val offsets = (prefs[KEY_PARTIAL_OFFSETS] ?: emptySet()).filterNot { it.startsWith("$id=") }.toSet()
            prefs[KEY_PARTIAL_OFFSETS] = offsets
        }
    }

    /** Persist how many bytes of a photo have been transferred so far. */
    suspend fun setPartialOffset(id: String, offset: Long) {
        context.dataStore.edit { prefs ->
            val kept = (prefs[KEY_PARTIAL_OFFSETS] ?: emptySet()).filterNot { it.startsWith("$id=") }.toSet()
            prefs[KEY_PARTIAL_OFFSETS] = kept + "$id=$offset"
        }
    }

    /** Clear all sync history (used by "reset sync records"). */
    suspend fun clearSyncRecords() {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_SYNCED_IDS)
            prefs.remove(KEY_PARTIAL_OFFSETS)
        }
    }

    private companion object {
        val KEY_LAST_IP = stringPreferencesKey("last_camera_ip")
        val KEY_LAST_NAME = stringPreferencesKey("last_camera_name")
        val KEY_CHUNK_MB = intPreferencesKey("chunk_size_mb")
        val KEY_KEEP_WIFI = booleanPreferencesKey("keep_wifi_alive")
        val KEY_AUTO_IMPORT = booleanPreferencesKey("auto_import")
        val KEY_LV_QUALITY = intPreferencesKey("live_view_quality")
        val KEY_DOWNLOAD_DIR = stringPreferencesKey("download_dir")
        val KEY_SYNCED_IDS = stringSetPreferencesKey("synced_photo_ids")
        val KEY_PARTIAL_OFFSETS = stringSetPreferencesKey("partial_offsets")
    }
}
