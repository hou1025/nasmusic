@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.nasmusic.player.ui

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nasmusic.player.core.DedupeEngine
import com.nasmusic.player.core.Song
import com.nasmusic.player.core.SourceType
import com.nasmusic.player.core.formatDuration
import com.nasmusic.player.core.formatSize
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * 「音乐去重」页面。
 *
 * 分组展示、每组推荐保留项、可试听、勾选后批量处理、阈值即时可调、随时停止；
 * 可限定「扫描文件夹」（本地目录 / NAS / 飞牛 / WebDAV 共享目录）。
 * 删除动作是真删源文件：本地文件走系统删除授权，网络源删服务器文件，
 * 底部整行按钮就是「确定删除 N 首」，点击前待删清单直接可见。
 */
@Composable
fun DedupeScreen(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    onBack: (() -> Unit)? = null,
    embedded: Boolean = false,
    dedupeVm: DedupeViewModel = viewModel()
) {
    val progress by dedupeVm.progress.collectAsStateWithLifecycle()
    val groups by dedupeVm.groups.collectAsStateWithLifecycle()
    val settings by dedupeVm.settings.collectAsStateWithLifecycle()
    val selected by dedupeVm.selected.collectAsStateWithLifecycle()
    val ignored by dedupeVm.ignored.collectAsStateWithLifecycle()
    val folderScope by dedupeVm.folderScope.collectAsStateWithLifecycle()
    val folderOptions by dedupeVm.folderOptions.collectAsStateWithLifecycle()
    val scopeSize by dedupeVm.scopeSize.collectAsStateWithLifecycle()
    val scopeComposition by dedupeVm.scopeComposition.collectAsStateWithLifecycle()
    val sourceScope by dedupeVm.sourceScope.collectAsStateWithLifecycle()
    val libraryComposition by dedupeVm.libraryComposition.collectAsStateWithLifecycle()

    var showFolderPicker by remember { mutableStateOf(false) }
    var showDeletePage by remember { mutableStateOf(false) }
    var showDeleteList by remember { mutableStateOf(true) }
    var armed by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<Song?>(null) }

    LaunchedEffect(Unit) { dedupeVm.message.collect { toast = it } }
    LaunchedEffect(toast) { if (toast.isNotBlank()) { delay(3500); toast = "" } }
    LaunchedEffect(selected) { armed = false }
    LaunchedEffect(armed) { if (armed) { delay(8000); armed = false } }

    // 「打开本地文件夹」：用系统文件选择器选目录，按目录名匹配曲库中已入库的文件夹。
    // 曲库里的 Song 带完整元数据（时长/码率/大小）且能复用已验证的删除能力，去重更准也更安全。
    val openFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val name = runCatching {
                DocumentsContract.getTreeDocumentId(uri)
                    .substringAfterLast(':').substringAfterLast('/')
            }.getOrNull().orEmpty()
            val match = folderOptions.firstOrNull {
                name.isNotBlank() && (it.label.equals(name, ignoreCase = true) ||
                    it.path.contains(name, ignoreCase = true))
            }
            if (match != null) {
                dedupeVm.setFolder(match.key)
                dedupeVm.emit("已切换扫描范围：${match.label}（${match.count} 首）")
            } else {
                dedupeVm.emit("该文件夹未加入曲库，请先在曲库里扫描添加后再去重")
            }
        }
    }

    val selectedSongs = remember(groups, selected) {
        groups.flatMap { it.items }.map { it.song }.filter { selected.contains(it.id) }
    }
    val selectedBytes = selectedSongs.sumOf { it.sizeBytes }
    val wholeGroupSelected = remember(groups, selected) {
        groups.any { g -> g.items.all { selected.contains(it.song.id) } }
    }
    val wastedTotal = groups.sumOf { it.wastedBytes }
    val sourceScopeLabel = when (sourceScope) {
        "local" -> "本地音乐"
        "network" -> "网络音乐"
        else -> "全部曲库"
    }
    val scopeLabel = folderScope?.let { f ->
        folderOptions.firstOrNull { it.key == f }?.label ?: f
    } ?: sourceScopeLabel

    Column(Modifier.fillMaxSize()) {
        if (!embedded) {
            SimpleTopBar(
                title = "音乐去重",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { showFolderPicker = true }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "选择扫描文件夹")
                    }
                    IconButton(onClick = { dedupeVm.start() }, enabled = !progress.running) {
                        Icon(Icons.Default.Refresh, contentDescription = "重新分析")
                    }
                }
            )
        }

        // 概览 / 控制 / 重复分组统一放进一个可滚动列表（横屏右栏矮，避免列表被挤到 0 高度）。
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 扫描范围：本地文件夹与网络源共享目录都可选择
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "扫描范围",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                scopeLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "本地 ${scopeComposition.first} 首 + 网络 ${scopeComposition.second} 首 · 一起查重",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { showFolderPicker = true }) { Text("选择") }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "范围内 $scopeSize 首 · 发现 ${groups.size} 组重复 · 可释放 ${formatSize(wastedTotal)}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            progress.message.ifBlank { "点击「开始分析」查找重复歌曲" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "已找到 ${progress.pairsFound} 对相似 · 当前阈值下 ${groups.size} 组 · 待删除 ${selectedSongs.size} 首",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (progress.running) {
                            Spacer(Modifier.height(10.dp))
                            val total = progress.total.coerceAtLeast(1)
                            LinearProgressIndicator(
                                progress = { progress.done.toFloat() / total.toFloat() },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "${progress.done}/${progress.total} · 已找到 ${progress.pairsFound} 对相似",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (progress.running) {
                        Button(onClick = { dedupeVm.stop() }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("停止")
                        }
                    } else {
                        Button(onClick = { dedupeVm.start() }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (groups.isEmpty() && progress.phase == "idle") "开始分析" else "重新分析")
                        }
                    }
                    if (ignored.isNotEmpty()) {
                        OutlinedButton(onClick = { dedupeVm.restoreIgnored() }) {
                            Text("恢复忽略 ${ignored.size}")
                        }
                    }
                }
            }

            item {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "相似率下限",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.width(76.dp)
                        )
                        Slider(
                            value = settings.threshold,
                            onValueChange = { dedupeVm.setThreshold(it) },
                            valueRange = 0.35f..0.95f,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${(settings.threshold * 100).roundToInt()}%",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.width(42.dp)
                        )
                    }
                    Text(
                        "拖动即时重新分组，不需要重新分析。数值越低越宽松，可能出现误报。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 没有重复分组时不再显示占位图标 / 常驻提示，保持页面干净；
            // 仅「分析中」或「出错」时给出必要反馈。
            if (groups.isEmpty() && (progress.running || progress.phase == "error")) {
                item {
                    Box(
                        Modifier.fillMaxWidth().height(72.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (progress.running) {
                            CircularProgressIndicator()
                        } else {
                            Text(
                                progress.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            } else if (groups.isNotEmpty()) {
                item {
                    Text(
                        "重复歌曲 · 共 ${groups.size} 组",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                items(groups, key = { it.id }) { group ->
                    DedupeGroupCard(
                        group = group,
                        selected = selected,
                        onToggle = { dedupeVm.toggleSelected(it) },
                        onPreview = { playerVm.playSongs(listOf(it)) },
                        onDelete = { deleteTarget = it },
                        onIgnore = { dedupeVm.ignoreGroup(group.id) }
                    )
                }
            }
        }

        // 底部精简状态条：选择操作与删除确认移到独立页面，不再挡住重复歌曲列表
        if (groups.isNotEmpty()) {
            Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    if (toast.isNotBlank()) {
                        Text(
                            toast,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = { dedupeVm.selectWorstQuality() }) { Text("按音质选差") }
                        TextButton(onClick = { dedupeVm.selectAllNonKeepers() }) { Text("全选") }
                        TextButton(onClick = { dedupeVm.clearSelection() }) { Text("清空") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "已选 ${selectedSongs.size} 首 · 可释放 ${formatSize(selectedBytes)}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "删的是本地 / NAS / 飞牛 / WebDAV 源文件，不可恢复",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Button(
                            onClick = { showDeletePage = true },
                            enabled = selected.isNotEmpty() && !progress.running
                        ) { Text("去删除") }
                    }
                }
            }
        }
    }

    // 文件夹选择：全部曲库 / 打开本地文件夹 / 曲库中已入库的本地与网络源目录
    if (showFolderPicker) {
        AlertDialog(
            onDismissRequest = { showFolderPicker = false },
            title = { Text("选择扫描文件夹") },
            text = {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        "只对该文件夹内的音乐查重。文件夹来自已加入曲库的本地目录与 NAS / 飞牛 / WebDAV 共享目录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { dedupeVm.setFolder(null); showFolderPicker = false }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("全部曲库", style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold)
                            Text("不限定文件夹", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (folderScope == null && sourceScope == "all") Icon(Icons.Default.Check,
                            contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp))
                    }
                    // 本地 / 网络两大区域：一键只扫某一来源，可与下面的文件夹范围叠加。
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                dedupeVm.setSourceScope("local"); showFolderPicker = false
                            }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.LibraryMusic, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("本地音乐", style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold)
                            Text("只扫描本机的 ${libraryComposition.first} 首歌曲",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (sourceScope == "local") Icon(Icons.Default.Check,
                            contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp))
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                dedupeVm.setSourceScope("network"); showFolderPicker = false
                            }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Cloud, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("网络音乐", style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold)
                            Text("只扫描 NAS / 飞牛 / WebDAV / 在线音源的 ${libraryComposition.second} 首歌曲",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (sourceScope == "network") Icon(Icons.Default.Check,
                            contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp))
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                showFolderPicker = false
                                openFolderLauncher.launch(null)
                            }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("打开本地文件夹…", style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold)
                            Text("用系统文件选择器选一个目录", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (folderOptions.isEmpty()) {
                        Text(
                            "曲库里还没有可分组的文件夹",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp)
                        )
                    }
                    folderOptions.forEach { opt ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    if (opt.key == folderScope)
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                    else Color.Transparent,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { dedupeVm.setFolder(opt.key); showFolderPicker = false }
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(opt.label, style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${opt.sourceLabels.joinToString(" / ")} · ${opt.count} 首",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(opt.path, style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (opt.key == folderScope) Icon(Icons.Default.Check,
                                contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFolderPicker = false }) { Text("关闭") }
            }
        )
    }

    // 分组内单曲的删除（同样真删源文件）
    deleteTarget?.let { song ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除源文件") },
            text = {
                Text(
                    "「${song.title}」的源文件将被删除，此操作不可恢复。" +
                        if (song.sourceType == SourceType.ONLINE)
                            "在线音源不支持删除服务器文件，请改用「仅移出曲库」。"
                        else "系统可能弹出确认框，请按提示授权。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    vm.deleteSongsBatch(listOf(song)) { dedupeVm.refreshAfterDelete() }
                }) { Text("仍要删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
    // 独立删除确认页：逐首核对清单 + 仅移出曲库 / 确定删除
    if (showDeletePage) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showDeletePage = false }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回去重列表")
                    }
                    Text("确认删除", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    "逐首核对要删除的歌曲。确认后删除本地 / NAS / 飞牛 / WebDAV 上的源文件，不可恢复。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
                if (wholeGroupSelected) {
                    Text(
                        "⚠ 有分组被整组选中，删除后这首歌的所有副本都会消失。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(selectedSongs, key = { it.id }) { song ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .padding(10.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    "${song.title} · ${song.artist.ifBlank { "未知歌手" }}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    listOfNotNull(
                                        DedupeEngine.qualityLabel(song),
                                        song.sourceLabel,
                                        if (song.sizeBytes > 0) formatSize(song.sizeBytes) else null,
                                        song.uri.substringAfterLast('/').substringAfterLast(92.toChar())
                                            .ifBlank { null }
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { dedupeVm.removeSelectedFromLibrary(); showDeletePage = false },
                        enabled = selected.isNotEmpty() && !progress.running,
                        modifier = Modifier.weight(1f)
                    ) { Text("仅移出曲库") }
                    Button(
                        onClick = {
                            if (!armed) {
                                armed = true
                            } else {
                                armed = false
                                showDeletePage = false
                                vm.deleteSongsBatch(selectedSongs) { dedupeVm.refreshAfterDelete() }
                            }
                        },
                        enabled = selected.isNotEmpty() && !progress.running,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            if (armed) "再点一次确认删除"
                            else "确定删除 ${selectedSongs.size} 首（源文件）"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DedupeGroupCard(
    group: com.nasmusic.player.core.DuplicateGroup,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onPreview: (Song) -> Unit,
    onDelete: (Song) -> Unit,
    onIgnore: () -> Unit
) {
    val keeper = group.items.first()
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        keeper.song.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${group.items.size} 个版本 · 可释放 ${formatSize(group.wastedBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onIgnore) { Text("忽略") }
            }
            Spacer(Modifier.height(6.dp))
            group.items.forEachIndexed { index, item ->
                val isSelected = selected.contains(item.song.id)
                // 用底色一眼区分「会保留」和「将被移出」，避免删错歌
                val rowBg = when {
                    isSelected -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                    item.isKeeper -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    else -> Color.Transparent
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(rowBg, RoundedCornerShape(8.dp))
                        .clickable { onToggle(item.song.id) }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        // 第 1 行：状态 + 这首歌自己的歌名（组内每首都显示，不再只显示保留项标题）
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = when {
                                    isSelected -> MaterialTheme.colorScheme.error
                                    item.isKeeper -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.secondaryContainer
                                },
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    when {
                                        isSelected -> "将删除"
                                        item.isKeeper -> "保留 · 音质最好"
                                        else -> "未选中"
                                    },
                                    color = when {
                                        isSelected -> MaterialTheme.colorScheme.onError
                                        item.isKeeper -> MaterialTheme.colorScheme.onPrimary
                                        else -> MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                item.song.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        // 第 2 行：歌手 + 相似率
                        Text(
                            listOfNotNull(
                                item.song.artist.ifBlank { "未知歌手" },
                                if (index > 0) "相似 ${(item.similarity * 100).roundToInt()}%" else null
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // 第 3 行：音质 + 来源 + 大小 + 时长（音质用主色突出，方便比较）
                        Text(
                            listOfNotNull(
                                DedupeEngine.qualityLabel(item.song),
                                item.song.sourceLabel,
                                if (item.song.sizeBytes > 0) formatSize(item.song.sizeBytes) else null,
                                if (item.song.durationMs > 0) formatDuration(item.song.durationMs) else null
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // 第 4 行：文件名 / 路径，用来区分同一首歌的不同副本
                        Text(
                            item.song.uri.substringAfterLast('/').substringAfterLast('\\')
                                .ifBlank { item.song.uri },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!item.isKeeper && item.reason.isNotBlank()) {
                            Text(
                                item.reason,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = { onPreview(item.song) }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = "试听",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (!item.isKeeper) {
                        IconButton(onClick = { onDelete(item.song) }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "删除源文件",
                                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                if (index < group.items.lastIndex) Spacer(Modifier.height(4.dp))
            }
        }
    }


}
