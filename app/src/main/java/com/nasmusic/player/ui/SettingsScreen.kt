@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.nasmusic.player.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.nasmusic.player.core.AUDIO_EXTENSIONS
import com.nasmusic.player.core.DownloadFolder
import com.nasmusic.player.core.formatDuration
import com.nasmusic.player.core.formatSize
import com.nasmusic.player.data.LyricsSource

@Composable
@Suppress("UNUSED_PARAMETER")
fun SettingsScreen(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    nav: NavController,
    // 横屏双栏内嵌时传入：音效在右栏切换，左侧播放卡片保持不动；竖屏整页时为空走导航。
    onOpenSound: (() -> Unit)? = null,
    // 音乐去重入口：内嵌在播放页时用它切换面板；独立设置页为空走导航。
    onOpenDedupe: (() -> Unit)? = null
) {
    val settings by vm.settingsState.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val sleepRemaining by playerVm.sleepRemainingMs.collectAsStateWithLifecycle()
    // 歌词源地址随服务自动探测结果刷新，显示的就是实际生效的原地址
    val musicDlBaseUrl by vm.musicDlBaseUrl.collectAsStateWithLifecycle()
    val musicDlStatus by vm.musicDlStatus.collectAsStateWithLifecycle()
    val musicDlSources by vm.musicDlSources.collectAsStateWithLifecycle()
    val musicDlSelected by vm.musicDlSelected.collectAsStateWithLifecycle()
    var cacheVersion by remember { mutableStateOf(0) }
    var cacheInfo by remember { mutableStateOf(0 to 0L) }
    var limit by remember(settings.cacheLimitMb) { mutableStateOf(settings.cacheLimitMb.toFloat()) }
    var threshold by remember(settings.minDurationSec) { mutableStateOf(settings.minDurationSec.toFloat()) }
    var manualRule by remember { mutableStateOf("") }
    // 两个文件夹列表都默认折叠，避免规则很多时把设置页撑得很长；折叠状态旋转后保留
    var foldersExpanded by rememberSaveable { mutableStateOf(false) }
    var excludedExpanded by rememberSaveable { mutableStateOf(false) }
    var confirmPurge by remember { mutableStateOf(false) }
    var confirmClearCache by remember { mutableStateOf(false) }

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> uri?.let { vm.addFolder(it) } }

    LaunchedEffect(cacheVersion) { cacheInfo = vm.cacheState() }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp)
    ) {
        Text(
            "设置",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp)
        )

        // 音效中心入口（蝰蛇 / 车载），独立页面承载完整调音面板
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .clickable {
                    if (onOpenSound != null) onOpenSound()
                    else nav.navigate("soundEffect") { launchSingleTop = true }
                },
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("音效中心", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Text(
                        when (settings.soundMode) {
                            "VIPER" -> "蝰蛇音效 · ${com.nasmusic.player.core.ViperPreset.from(settings.viperPreset).label}"
                            "CAR" -> "车载音效 · ${com.nasmusic.player.core.CarPreset.from(settings.carPreset).label}"
                            else -> "蝰蛇音效 / 车载音效 · 当前原生直通"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // 音乐去重入口：原播放页「更多」菜单项，按用户要求移到设置页统一收纳
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .clickable {
                    if (onOpenDedupe != null) onOpenDedupe()
                    else nav.navigate("dedupe") { launchSingleTop = true }
                },
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.CleaningServices,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("音乐去重", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "扫描重复歌曲，按音质挑选保留并删除多余文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        SectionCard("主题外观", Icons.Default.Palette, collapsible = true) {
            val dark = LocalIsDarkTheme.current
            val activeKey = LocalThemePaletteKey.current
            val currentMode = ThemeMode.fromKey(settings.themeMode)

            Text("切换模式", style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 6.dp)
            ) {
                ThemeMode.values().forEach { mode ->
                    TinyChip(
                        text = mode.label,
                        selected = currentMode == mode,
                        onClick = { vm.setThemeMode(mode.key) }
                    )
                    Spacer(Modifier.width(6.dp))
                }
            }
            InfoText(currentMode.hint, Modifier.padding(top = 6.dp))

            if (currentMode == ThemeMode.SCHEDULE) {
                var start by remember(settings.scheduleStartHour) {
                    mutableStateOf(settings.scheduleStartHour.toFloat())
                }
                var end by remember(settings.scheduleEndHour) {
                    mutableStateOf(settings.scheduleEndHour.toFloat())
                }
                Text(
                    "浅色时段 ${start.toInt()}:00 – ${end.toInt()}:00（其余时间自动为深色）",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp)
                )
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 4.dp)
                ) {
                    listOf(7 to 19, 6 to 18, 8 to 20, 9 to 22).forEach { (s, e) ->
                        TinyChip(
                            text = "$s–${e}点",
                            selected = settings.scheduleStartHour == s && settings.scheduleEndHour == e,
                            onClick = { vm.setScheduleHours(s, e) }
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                }
                Text(
                    "浅色开始 ${start.toInt()}:00",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Slider(
                    value = start,
                    onValueChange = { start = it.coerceAtMost(end - 1f) },
                    onValueChangeFinished = { vm.setScheduleHours(start.toInt(), end.toInt()) },
                    valueRange = 0f..11f,
                    steps = 10
                )
                Text("浅色结束 ${end.toInt()}:00", style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = end,
                    onValueChange = { end = it.coerceAtLeast(start + 1f) },
                    onValueChangeFinished = { vm.setScheduleHours(start.toInt(), end.toInt()) },
                    valueRange = 12f..24f,
                    steps = 11
                )
            }

            Text(
                "配色方案（${ThemePalettes.count { !it.dynamic || isDynamicThemeAvailable() }} 套）",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 12.dp)
            )
            ThemePalettes
                .filter { !it.dynamic || isDynamicThemeAvailable() }
                .chunked(2)
                .forEach { rowItems ->
                    Row(Modifier.padding(top = 8.dp)) {
                        rowItems.forEach { spec ->
                            Box(Modifier.weight(1f)) {
                                PaletteCard(
                                    spec = spec,
                                    selected = activeKey == spec.key,
                                    dark = dark,
                                    onClick = { vm.setThemePalette(spec.key) }
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            InfoText(
                "每套配色都含浅色与深色两组；切换后立即生效，无需重启。" +
                    if (isDynamicThemeAvailable()) " 动态取色读取系统壁纸颜色。"
                    else " 当前系统版本不支持动态取色。",
                Modifier.padding(top = 8.dp)
            )
            SettingSwitchRow(
                "封面取色背景",
                "默认关闭，播放页始终使用你选中的固定主题色；开启后才随专辑封面换色",
                settings.artworkTint
            ) { vm.setArtworkTint(it) }
            // 竖屏播放页色源：跟随封面（每首歌个性色，默认）/ 跟随主题色（TEAL 下还原参考图青绿）
            Text("播放页色源（竖屏）", style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 12.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp)) {
                listOf("ARTWORK" to "跟随封面", "THEME" to "跟随主题色").forEach { (key, label) ->
                    TinyChip(
                        text = label,
                        selected = settings.playerColorSource == key,
                        onClick = { vm.setPlayerColorSource(key) }
                    )
                    Spacer(Modifier.width(6.dp))
                }
            }
            InfoText(
                "跟随封面：播放页取当前专辑主色，每首歌不同；跟随主题色：使用上方所选配色" +
                    "（选「水纹青绿」即还原参考图青绿氛围）。",
                Modifier.padding(top = 6.dp)
            )
            SettingSwitchRow(
                "水波纹光影",
                "竖屏播放页背景叠加缓慢漂移的水纹光斑；性能敏感设备可关闭",
                settings.waterRipple
            ) { vm.setWaterRipple(it) }
            SettingSwitchRow(
                "自动下载专辑封面",
                "本地无封面时联网匹配并缓存；匹配不到则显示动态光影封面",
                settings.autoDownloadCover
            ) { vm.setAutoDownloadCover(it) }
            OutlinedButton(
                onClick = { vm.clearCoverCache() },
                modifier = Modifier.padding(top = 4.dp)
            ) { Text("清空封面缓存") }
        }

        SectionCard("常规行为", Icons.Default.Settings, collapsible = true) {
            SettingSwitchRow("启动时自动扫描本地音乐", checked = settings.autoScanOnStart) { vm.setAutoScan(it) }
            SettingSwitchRow("播放记忆", "恢复上次队列与播放位置", settings.restorePlayback) { vm.setRestorePlayback(it) }
        }

        SectionCard("扫描过滤（短音频 / 排除文件夹）", Icons.Default.Tune, collapsible = true) {
            Text(
                "最短时长：${threshold.toInt()} 秒",
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = threshold,
                onValueChange = { threshold = it },
                onValueChangeFinished = { vm.setMinDurationSec((threshold / 5f).toInt() * 5) },
                valueRange = 0f..120f
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf(0, 10, 15, 20, 30, 60, 120).forEach { seconds ->
                    TinyChip(
                        text = if (seconds == 0) "不限" else "${seconds}s",
                        selected = settings.minDurationSec == seconds,
                        onClick = { vm.setMinDurationSec(seconds) }
                    )
                    Spacer(Modifier.width(6.dp))
                }
            }
            InfoText(
                "低于该时长的音频（录音、提示音、语音片段等）不会进入音乐库，修改后立即从列表移除。",
                Modifier.padding(top = 6.dp)
            )

            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = settings.excludedFolders.isNotEmpty()) {
                        excludedExpanded = !excludedExpanded
                    }
            ) {
                Text(
                    "已排除的文件夹（${settings.excludedFolders.size}）",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    if (excludedExpanded) Icons.Default.KeyboardArrowUp
                    else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (excludedExpanded) "收起已排除列表" else "展开已排除列表",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (settings.excludedFolders.isEmpty()) {
                InfoText("暂无排除规则", Modifier.padding(top = 4.dp))
            } else if (excludedExpanded) {
                settings.excludedFolders.sorted().forEach { rule ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            rule,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { vm.restoreFolder(rule) }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "恢复该文件夹",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            } else {
                InfoText("点击上方标题展开已排除列表", Modifier.padding(top = 4.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                OutlinedTextField(
                    value = manualRule,
                    onValueChange = { manualRule = it },
                    placeholder = { Text("输入文件夹名或路径片段") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = {
                        vm.excludeFolder(manualRule)
                        manualRule = ""
                    },
                    enabled = manualRule.isNotBlank()
                ) { Text("排除") }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .clickable(enabled = folders.isNotEmpty()) {
                        foldersExpanded = !foldersExpanded
                    }
            ) {
                Text(
                    "从音乐库中选择要排除并移除的文件夹（${folders.size}）",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    if (foldersExpanded) Icons.Default.KeyboardArrowUp
                    else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (foldersExpanded) "收起文件夹列表" else "展开文件夹列表",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (folders.isEmpty()) {
                InfoText("音乐库里暂时没有文件夹", Modifier.padding(top = 4.dp))
            } else if (foldersExpanded) {
                folders.take(20).forEach { folder ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            folder,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { vm.excludeFolder(folder) }) {
                            Text("排除并移除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                if (folders.size > 20) InfoText("仅显示前 20 个，其余可在「音乐库 → 文件夹」中排除")
            } else {
                InfoText("点击上方标题展开文件夹列表", Modifier.padding(top = 4.dp))
            }

            Row(modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = { confirmPurge = true }) { Text("立即清理") }
                OutlinedButton(
                    onClick = { vm.rescanAfterRestore() },
                    modifier = Modifier.padding(start = 8.dp)
                ) { Text("重新扫描") }
            }
            InfoText(
                "排除只影响本应用的音乐库索引，不会删除手机或 NAS 上的文件；恢复规则后重新扫描即可找回。",
                Modifier.padding(top = 6.dp)
            )
        }

        SectionCard("音乐列表", Icons.Default.LibraryMusic, collapsible = true) {
            Row {
                OutlinedButton(onClick = { vm.scanLocal() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("  重新扫描")
                }
                OutlinedButton(
                    onClick = { folderLauncher.launch(null) },
                    modifier = Modifier.weight(1f).padding(start = 8.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("  添加文件夹")
                }
            }
            InfoText(
                "本地扫描基于 MediaStore，手动添加使用系统文件选择器，兼容分区存储。",
                Modifier.padding(top = 8.dp)
            )
        }

        // 搜索结果 / 网络音源下载目录：输入框右侧「+」打开系统文件夹选择器，
        // 选中的目录树会真正作为写入目标（不再只是填一个地址）。
        SectionCard("搜索下载文件夹", Icons.Default.Folder, collapsible = true) {
            val context = LocalContext.current
            // 折叠会移除 content 组合，用 rememberSaveable 保住未保存的输入与待选目录，
            // 展开后不会突然跳回已保存值。
            var folderInput by rememberSaveable(settings.downloadFolder) {
                mutableStateOf(settings.downloadFolder)
            }
            // 本次新选中的目录，点「保存」时写入；未新选时沿用已保存的目录。
            var pendingTree by rememberSaveable { mutableStateOf<String?>(null) }
            val treeLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocumentTree()
            ) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
                pendingTree = uri.toString()
                // 清空子目录输入：直接存到所选文件夹，用户需要时再自行填子目录名。
                folderInput = ""
            }
            val activeTree = pendingTree ?: settings.downloadTreeUri
            val pickedLabel = remember(activeTree) {
                if (activeTree.isBlank()) null
                else runCatching {
                    DocumentFile.fromTreeUri(context, Uri.parse(activeTree))?.name
                }.getOrNull() ?: "已选文件夹"
            }
            Text("下载保存位置", style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                OutlinedTextField(
                    value = folderInput,
                    onValueChange = { folderInput = it },
                    placeholder = { Text(DownloadFolder.DEFAULT) },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { treeLauncher.launch(null) }) {
                            Icon(Icons.Default.Add, contentDescription = "选择本地文件夹")
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = {
                    vm.setDownloadFolder(folderInput, activeTree)
                    pendingTree = null
                }) { Text("保存") }
            }
            // 生效位置读已保存设置，不是输入框的临时值：点「保存」后这里立刻刷新，
            // 明确显示新下载会落到哪个文件夹，未保存的改动单独提示「待保存」。
            val savedPath = DownloadFolder.effectivePath(settings.downloadFolder, settings.downloadTreeUri)
            val pendingPath = DownloadFolder.effectivePath(folderInput, activeTree)
            val hasPending = pendingPath != savedPath
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "当前下载位置",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        savedPath,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Text(
                        if (settings.downloadTreeUri.isNotBlank()) "自定义文件夹 · 通过系统文件夹选择器选中"
                        else "系统「音乐」公共目录",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    if (pickedLabel != null) {
                        Text(
                            "已选文件夹：$pickedLabel" +
                                if (folderInput.isBlank()) " · 直接保存到该文件夹"
                                else " · 子目录：${DownloadFolder.displayPath(folderInput)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    if (hasPending) {
                        Text(
                            "待保存：$pendingPath（点「保存」后生效）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
                TextButton(onClick = {
                    pendingTree = null
                    vm.setDownloadFolder(DownloadFolder.DEFAULT, "")
                }) { Text("恢复默认") }
            }
            InfoText(
                "点右侧「+」用系统文件夹选择器直接选目录，保存后在线搜索结果与网络音源歌曲都下载到该目录；" +
                    "输入框可另填其下的子目录名（可用 / 分隔多级），留空即直接保存。未选目录时下载到「音乐」目录下的这个文件夹。" +
                    "为空或含非法字符时自动回落到 NasMusic；仅对保存后的新下载生效，已下载的文件不会移动。" +
                    "上方「当前下载位置」显示的是保存后真正生效的完整路径；未点保存的改动会提示「待保存」。",
                Modifier.padding(top = 6.dp)
            )
        }

        // 设置页不再重复展示，避免多音源入口分散。

        SectionCard("在线歌词", Icons.Default.MusicNote, collapsible = true) {
            SettingSwitchRow(
                "自动下载歌词",
                "缺少歌词时自动匹配并保存到本机",
                settings.autoDownloadLyrics
            ) { vm.setAutoDownloadLyrics(it) }
            Text("歌词源", style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp)
            ) {
                LyricsSource.values().forEach { source ->
                    TinyChip(
                        text = source.label,
                        selected = settings.lyricsSource == source.key,
                        onClick = { vm.setLyricsSource(source.key) }
                    )
                    Spacer(Modifier.width(6.dp))
                }
            }
            if (musicDlStatus.state == "connected") {
                // 服务已连接：桌面工程 SUPPORTED_SOURCES 的四个平台全部加载，
                // 搜索走 /api/search 四路并发，下载歌词走每条结果自己的 /api/lyric/<token>。
                Text(
                    "搜索音源 · 已启用 ${musicDlSelected.size}/${musicDlSources.size}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 10.dp)
                )
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 4.dp)
                ) {
                    musicDlSources.forEach { source ->
                        TinyChip(
                            text = source.label,
                            selected = source.id in musicDlSelected,
                            onClick = { vm.toggleMusicDlSource(source.id) }
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                }
                InfoText(
                    "下载歌词固定使用「搜索下载源」：与搜索下载音乐同一台服务、同一个 token，"
                        + "只是把地址从 /api/stream/<token> 换成 /api/lyric/<token>。"
                        + "桌面工程四个音源（咪咕 / 网易云 / 酷我 / QQ）的每条结果都带这个 token，"
                        + "下载到本地的歌曲也会记住它，可随时重新下载同一份歌词。"
                        + "仅当该源没有歌词时才回落到 LRCLIB / 网易云音乐；下载歌词会一并保存同一 token 的专辑封面。",
                    Modifier.padding(top = 6.dp)
                )
                Text(
                    "下载歌词源地址（= 搜索下载音乐源）：$musicDlBaseUrl/api/lyric/<token>",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
                InfoText(
                    "已连接 · <token> 是每首歌在服务端注册表里的标识，四路音源通用；服务地址变化时自动更新，不需要手填。",
                    Modifier.padding(top = 2.dp)
                )
            } else {
                Text(
                    "音源服务未连接" + if (musicDlStatus.detail.isBlank()) "" else "：${musicDlStatus.detail}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp)
                )
                InfoText(
                    "搜索音源需要在连接服务后才能查看与切换（咪咕音乐只有服务端能提供）；"
                        + "未连接时搜索页自动使用内置的四个同名音源，不影响正常搜索与播放。"
                        + "歌词此时回落到 LRCLIB / 网易云音乐，也可在上方「歌词源」里直接指定。",
                    Modifier.padding(top = 2.dp)
                )
                TextButton(onClick = { vm.loadMusicDlSources() }) { Text("重新检测") }
            }
            Text(
                "时间偏移：${settings.lyricsOffsetMs} ms",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 10.dp)
            )
            Row {
                OutlinedButton(onClick = { playerVm.adjustLyricsOffset(-500L) }) { Text("-0.5s") }
                OutlinedButton(
                    onClick = { playerVm.adjustLyricsOffset(500L) },
                    modifier = Modifier.padding(start = 8.dp)
                ) { Text("+0.5s") }
                OutlinedButton(
                    onClick = {
                        vm.setLyricsOffset(0L)
                        playerVm.adjustLyricsOffset(0L)
                    },
                    modifier = Modifier.padding(start = 8.dp)
                ) { Text("重置") }
            }
            OutlinedButton(
                onClick = { vm.clearDownloadedLyrics() },
                modifier = Modifier.padding(top = 6.dp)
            ) { Text("清除已下载歌词") }
        }

        SectionCard("NAS 缓存（LRU）", Icons.Default.Storage, collapsible = true) {
            Text("缓存上限：${limit.toInt()} MB", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = limit,
                onValueChange = { limit = it },
                onValueChangeFinished = {
                    vm.setCacheLimitMb(limit.toInt())
                    vm.enforceCacheLimit()
                    cacheVersion++
                },
                valueRange = 64f..2048f
            )
            InfoText("已缓存 ${cacheInfo.first} 首 · ${formatSize(cacheInfo.second)}（不写入系统媒体库）")
            Row(Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = { confirmClearCache = true }) { Text("清空缓存") }
                OutlinedButton(
                    onClick = { playerVm.cacheQueue() },
                    modifier = Modifier.padding(start = 8.dp)
                ) { Text("缓存当前列表") }
            }
        }

        SectionCard("睡眠定时器", Icons.Default.Timer, collapsible = true) {
            if (sleepRemaining > 0) {
                Text("剩余 ${formatDuration(sleepRemaining)}", style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf(15, 30, 60).forEach { minutes ->
                    OutlinedButton(
                        onClick = { playerVm.startSleepTimer(minutes) },
                        modifier = Modifier.padding(end = 8.dp)
                    ) { Text("${minutes}分") }
                }
                OutlinedButton(onClick = { playerVm.cancelSleepTimer() }) { Text("取消") }
            }
        }

        SectionCard("关于", Icons.Default.Info, collapsible = true) {
            InfoText("支持格式：${AUDIO_EXTENSIONS.sorted().joinToString(", ").uppercase()}")
            InfoText(
                "Kotlin · Compose · MVVM · Room · Media3 · SMBJ · OkHttp",
                Modifier.padding(top = 4.dp)
            )
            InfoText(
                "${runCatching {
                    @Suppress("DEPRECATION")
                    LocalContext.current.packageManager
                        .getPackageInfo(LocalContext.current.packageName, 0).versionName
                }.getOrDefault("") ?: ""} · 轻量 · 无广告 · 支持车机/平板双栏",
                Modifier.padding(top = 4.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
    }

    if (confirmPurge) {
        AlertDialog(
            onDismissRequest = { confirmPurge = false },
            title = { Text("立即清理曲库") },
            text = { Text("将按当前的时长阈值与排除规则，从应用曲库索引中移除匹配的歌曲。手机 / NAS 上的原文件不会被删除。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.purgeFiltered()
                    confirmPurge = false
                }) { Text("清理", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmPurge = false }) { Text("取消") } }
        )
    }
    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text("清空缓存") },
            text = { Text("将删除已缓存的 NAS 歌曲音频，之后再次播放需要重新联网下载。此操作不会影响曲库索引。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearCache()
                    cacheVersion++
                    confirmClearCache = false
                }) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClearCache = false }) { Text("取消") } }
        )
    }
}

/** 主题卡片：用该配色自身渲染一张迷你界面预览，所见即所得。 */
@Composable
private fun PaletteCard(
    spec: ThemePalette,
    selected: Boolean,
    dark: Boolean,
    onClick: () -> Unit
) {
    val scheme = if (spec.dynamic) MaterialTheme.colorScheme else spec.scheme(dark)
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(108.dp)
            .clip(shape)
            .background(scheme.surface)
            .then(
                if (selected) Modifier.border(2.dp, scheme.primary, shape)
                else Modifier.border(1.dp, scheme.outline.copy(alpha = 0.5f), shape)
            )
            .clickable(onClick = onClick)
            .padding(10.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                spec.swatch.forEach { color ->
                    Box(Modifier.size(14.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(4.dp))
                }
                Spacer(Modifier.weight(1f))
                if (selected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = "已选择",
                        tint = scheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth(0.82f)
                    .height(7.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(scheme.onSurface.copy(alpha = 0.26f))
            )
            Spacer(Modifier.height(5.dp))
            Box(
                Modifier
                    .fillMaxWidth(0.52f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(scheme.onSurface.copy(alpha = 0.14f))
            )
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        spec.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.onSurface,
                        maxLines = 1
                    )
                    Text(
                        spec.desc,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(scheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = scheme.onPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
