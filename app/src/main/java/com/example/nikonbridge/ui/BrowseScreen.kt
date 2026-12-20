package com.example.nikonbridge.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.example.nikonbridge.R
import com.example.nikonbridge.camera.PhotoObject
import com.example.nikonbridge.camera.TransferProgress
import kotlinx.coroutines.launch

/** Photo grid with multi-select, "synced" markers and batched/resumable import. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(vm: BridgeViewModel) {
    val photos by vm.photos.collectAsState()
    val progress by vm.progress.collectAsState()
    val syncedIds by vm.syncedIds.collectAsState()
    val selected = remember { mutableStateListOf<Int>() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val pendingCount = photos.count { it.syncId !in syncedIds }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.browse_title)) },
                actions = {
                    IconButton(onClick = { scope.launch { vm.syncAll() } }, enabled = pendingCount > 0) {
                        Icon(Icons.Default.Sync, contentDescription = "同步全部")
                    }
                    IconButton(onClick = { scope.launch { vm.refreshPhotos() } }) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新")
                    }
                }
            )
        },
        floatingActionButton = {
            if (selected.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    icon = { Icon(Icons.Default.Download, null) },
                    text = { Text("导入 ${selected.size} 张") },
                    onClick = {
                        scope.launch {
                            vm.download(selected.toList())
                            snackbar.showSnackbar("导入完成")
                            selected.clear()
                        }
                    }
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Text(
                if (pendingCount > 0) "共 ${photos.size} 张 · 待同步 $pendingCount 张" else "共 ${photos.size} 张 · 已全部同步",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            if (photos.isEmpty()) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("相机中没有照片，或尚未连接")
                }
                return@Column
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(110.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(photos, key = { it.handle }) { photo ->
                    PhotoTile(
                        photo,
                        progress[photo.handle],
                        synced = photo.syncId in syncedIds,
                        selected = photo.handle in selected,
                        onClick = {
                            if (photo.handle in selected) selected.remove(photo.handle)
                            else selected.add(photo.handle)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoTile(
    photo: PhotoObject,
    progress: TransferProgress?,
    synced: Boolean,
    selected: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .aspectRatio(1f)
            .selectable(selected = selected, onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        )
    ) {
        Box(Modifier.fillMaxSize(), Alignment.BottomStart) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text(if (photo.isRaw) "NEF" else "JPG", style = MaterialTheme.typography.labelLarge)
            }
            if (synced) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "已同步",
                    tint = Color(0xFF2E7D32),
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp)
                )
            }
            Text(
                photo.name.take(14),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(6.dp)
            )
            progress?.let { p ->
                when (p.state) {
                    TransferProgress.State.DONE -> {}
                    TransferProgress.State.FAILED -> Text(
                        "失败·点按重试",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.TopCenter).padding(2.dp)
                    )
                    TransferProgress.State.PAUSED -> Text(
                        "已暂停·可续传",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.TopCenter).padding(2.dp)
                    )
                    else -> LinearProgressIndicator(
                        progress = { p.percent / 100f },
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(4.dp)
                    )
                }
            }
        }
    }
}
