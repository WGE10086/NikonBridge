package com.example.nikonbridge.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.nikonbridge.update.UpdateManager
import kotlinx.coroutines.launch

/** Settings for local album read + sync, plus online self-update. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: BridgeViewModel) {
    val context = LocalContext.current
    val chunk by vm.repo.settings.chunkSizeMb.collectAsState(initial = 4)
    val keepWifi by vm.repo.settings.keepWifiAlive.collectAsState(initial = true)
    val autoImport by vm.repo.settings.autoImport.collectAsState(initial = false)
    val downloadDir by vm.repo.settings.downloadDir.collectAsState(initial = "DCIM/NikonBridge")
    val syncedCount by vm.syncedIds.collectAsState()
    val updateState by vm.updateState.collectAsState()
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

            // ---- online self-update -------------------------------------------
            Text("在线更新", style = MaterialTheme.typography.titleMedium)
            Text(
                "当前版本: ${currentVersionLabel(context)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            UpdateStatus(
                state = updateState,
                context = context,
                onCheck = { vm.checkUpdate() },
                onDownload = { vm.downloadUpdate(it) },
                onInstall = { path ->
                    val apk = java.io.File(path)
                    if (UpdateManager.canInstallUnknownApps(context)) {
                        try {
                            UpdateManager.installApk(context, apk)
                        } catch (e: Exception) {
                            Toast.makeText(context, "安装失败: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        vm.resetUpdateState()
                        try {
                            context.startActivity(UpdateManager.unknownAppsSettingsIntent(context))
                            Toast.makeText(context, "请先允许本应用安装未知来源应用，再重试更新", Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            Toast.makeText(context, "无法打开安装权限设置: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onDismiss = { vm.resetUpdateState() }
            )

            Spacer(Modifier.height(8.dp))
            Text(
                "NikonBridge 仅在本机通过标准 PTP/IP（ISO 15740）与尼康相机通信，用于读取相册与同步照片。" +
                    "不含账号登录、AI 处理或任何云端照片业务；照片不会上传外部服务器。" +
                    "在线更新仅用于下载本应用自身的新版本安装包。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun UpdateStatus(
    state: UpdateUiState,
    context: Context,
    onCheck: () -> Unit,
    onDownload: (com.example.nikonbridge.update.UpdateInfo) -> Unit,
    onInstall: (String) -> Unit,
    onDismiss: () -> Unit
) {
    when (state) {
        is UpdateUiState.Idle -> {
            Button(onClick = onCheck, modifier = Modifier.fillMaxWidth()) { Text("检查更新") }
        }
        is UpdateUiState.Checking -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("正在检查更新…")
            }
        }
        is UpdateUiState.UpToDate -> {
            Text("已是最新版本", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("知道了") }
        }
        is UpdateUiState.Available -> {
            Text("发现新版本: ${state.info.versionName}", style = MaterialTheme.typography.titleSmall)
            Text(
                state.info.notes.take(160).ifBlank { "暂无更新说明" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = { onDownload(state.info) }, modifier = Modifier.fillMaxWidth()) { Text("下载并安装") }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("稍后") }
        }
        is UpdateUiState.Downloading -> {
            Text(if (state.progress >= 0) "正在下载: ${state.progress}%" else "正在下载…")
            LinearProgressIndicator(
                progress = (if (state.progress >= 0) state.progress else 0) / 100f,
                modifier = Modifier.fillMaxWidth()
            )
        }
        is UpdateUiState.ReadyToInstall -> {
            Text("下载完成，点击安装", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { onInstall(state.path) }, modifier = Modifier.fillMaxWidth()) { Text("安装更新") }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("取消") }
        }
        is UpdateUiState.NeedInstallPermission -> {
            Text("需要允许安装未知来源应用才能更新", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("知道了") }
        }
        is UpdateUiState.Error -> {
            Text("检查更新失败: ${state.message}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = onCheck, modifier = Modifier.fillMaxWidth()) { Text("重试") }
        }
    }
}

private fun currentVersionLabel(context: Context): String = try {
    val p = context.packageManager.getPackageInfo(context.packageName, 0)
    "${p.versionName} (${p.longVersionCode})"
} catch (_: Exception) {
    "未知"
}
