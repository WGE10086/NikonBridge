package com.example.nikonbridge.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.nikonbridge.ptp.Ptp
import kotlinx.coroutines.launch

/** Remote control / live view screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(vm: BridgeViewModel) {
    var lastCapture by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Scaffold(topBar = { TopAppBar(title = { Text("遥控拍摄") }) }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            // Live-view frame is rendered by the repository polling loop in a full build.
            Card(
                modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("实时取景画面\n（PTP/IP 帧轮询）", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(16.dp))

            Button(
                onClick = {
                    scope.launch {
                        val handle = vm.repo.capture()
                        lastCapture = if (handle != null) "已拍摄，句柄 $handle" else "拍摄失败或相机未响应"
                    }
                },
                modifier = Modifier.size(96.dp).aspectRatio(1f),
                shape = MaterialTheme.shapes.large
            ) {
                Icon(Icons.Default.Camera, contentDescription = "快门")
            }
            Spacer(Modifier.height(12.dp))
            lastCapture?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text("拍摄参数", style = MaterialTheme.typography.titleMedium)
            PropertyRow("ISO", Ptp.PROP_ISO, vm)
            PropertyRow("光圈", Ptp.PROP_APERTURE, vm)
            PropertyRow("快门", Ptp.PROP_SHUTTER, vm)
            PropertyRow("白平衡", Ptp.PROP_WHITE_BALANCE, vm)
        }
    }
}

@Composable
private fun PropertyRow(label: String, prop: Int, vm: BridgeViewModel) {
    var value by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(prop) { value = vm.repo.readRemoteSetting(prop) }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Text(value?.let { if (it < 0) "只读/不可用" else it.toString() } ?: "—")
    }
}
