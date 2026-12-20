package com.example.nikonbridge.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Settings for local album read + sync behaviour. No account / AI / online options. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: BridgeViewModel) {
    val chunk by vm.repo.settings.chunkSizeMb.collectAsState(initial = 4)
    val keepWifi by vm.repo.settings.keepWifiAlive.collectAsState(initial = true)
    val autoImport by vm.repo.settings.autoImport.collectAsState(initial = false)
    val downloadDir by vm.repo.settings.downloadDir.collectAsState(initial = "DCIM/NikonBridge")
    val syncedCount by vm.syncedIds.collectAsState()
    val scope = rememberCoroutineScope()
    var dirDraft by remember(downloadDir) { mutableStateOf(downloadDir) }
    var confirmReset by remember { mutableStateOf(false) }

    Scaffold(topBar = { TopAppBar(title = { Text("设置") }) }) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("传输与同步", style = MaterialTheme.typography.titleMedium)

            Text("传输分块大小: $chunk MB", style = MaterialTheme.typography.titleSmall)
            Slider(
                value = chunk.toFloat(),
                onValueChange = { scope.launch { vm.repo.settings.setChunkSizeMb(it.toInt()) } },
                valueRange = 1f..8f,
                steps = 2
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("连接后自动导入新照片", modifier = Modifier.weight(1f))
                Switch(checked = autoImport, onCheckedChange = { scope.launch { vm.repo.settings.setAutoImport(it) } })
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("传输期间保持 Wi-Fi 连接", modifier = Modifier.weight(1f))
                Switch(checked = keepWifi, onCheckedChange = { scope.launch { vm.repo.settings.setKeepWifiAlive(it) } })
            }

            OutlinedTextField(
                value = dirDraft,
                onValueChange = { dirDraft = it },
                label = { Text("导入到相册的目录") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { scope.launch { vm.repo.settings.setDownloadDir(dirDraft.trim().ifEmpty { "DCIM/NikonBridge" }) } },
                modifier = Modifier.fillMaxWidth()
            ) { Text("保存目录") }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(4.dp))

            Text("同步记录: 已导入 $syncedCount 张", style = MaterialTheme.typography.bodyMedium)
            Text(
                "重置后可重新导入全部照片（不会删除相册中已有的文件）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!confirmReset) {
                OutlinedButton(onClick = { confirmReset = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("清除同步记录")
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            scope.launch { vm.clearSyncRecords() }
                            confirmReset = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f)
                    ) { Text("确认清除") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { confirmReset = false }, modifier = Modifier.weight(1f)) {
                        Text("取消")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Text(
                "NikonBridge 仅在本机通过标准 PTP/IP（ISO 15740）与尼康相机通信，用于读取相册与同步照片。" +
                    "不含账号登录、AI 处理或任何在线/云端业务，照片不会上传到外部服务器。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
