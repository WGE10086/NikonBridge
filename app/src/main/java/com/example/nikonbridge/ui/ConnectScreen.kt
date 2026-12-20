package com.example.nikonbridge.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.nikonbridge.R
import com.example.nikonbridge.camera.CameraDevice
import com.example.nikonbridge.camera.ConnectionSource
import com.example.nikonbridge.camera.ConnectionState

/** Connect screen: discover cameras or enter an IP manually. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectScreen(vm: BridgeViewModel, onConnected: () -> Unit) {
    val context = LocalContext.current
    val devices by vm.devices.collectAsState()
    val discovering by vm.discovering.collectAsState()
    val state by vm.state.collectAsState()
    var manualIp by remember { mutableStateOf("192.168.0.1") }
    var showManual by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { vm.discover() }

    fun ensurePermissionsAndDiscover() {
        val perms = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
        val granted = perms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        if (granted) vm.discover() else permissionLauncher.launch(perms)
    }

    LaunchedEffect(Unit) { ensurePermissionsAndDiscover() }

    LaunchedEffect(state) {
        if (state is ConnectionState.Connected) onConnected()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.connect_title)) },
                actions = {
                    IconButton(onClick = { ensurePermissionsAndDiscover() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).fillMaxSize()) {
            Text(
                stringResource(R.string.connect_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            OutlinedButton(onClick = { showManual = !showManual }, modifier = Modifier.fillMaxWidth()) {
                Text("手动输入 IP 地址")
            }
            if (showManual) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = manualIp,
                    onValueChange = { manualIp = it },
                    label = { Text("相机 IP") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { vm.connect(manualIp.trim()) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = manualIp.isNotBlank()
                ) { Text(stringResource(R.string.connect_action)) }
            }

            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("已发现的相机", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (discovering) {
                    Spacer(Modifier.width(8.dp))
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
            Spacer(Modifier.height(8.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(devices) { device -> DeviceRow(device) { vm.connect(device.address, device.name, device.source == ConnectionSource.HOTSPOT) } }
                if (devices.isEmpty() && !discovering) {
                    item { Text("未发现相机。请开启相机的 Wi-Fi 功能，或手动输入 IP。") }
                }
            }

            if (state is ConnectionState.Error) {
                Spacer(Modifier.height(12.dp))
                Text(
                    (state as ConnectionState.Error).message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(device: CameraDevice, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                Text("${device.address} · ${device.source}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("连接", color = MaterialTheme.colorScheme.primary)
        }
    }
}
