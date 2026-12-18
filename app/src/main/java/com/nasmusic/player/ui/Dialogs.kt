package com.nasmusic.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nasmusic.player.core.Song

@Composable
fun SongOptionsMenu(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    song: Song,
    onAddToPlaylist: () -> Unit,
    onEditTags: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = "更多操作")
        }
        if (expanded) {
            SongOptionsDropdown(
                onDismiss = { expanded = false },
                vm = vm, playerVm = playerVm, song = song,
                onAddToPlaylist = onAddToPlaylist,
                onEditTags = onEditTags
            )
        }
    }
}

/**
 * 列表行长按触发的小菜单栏：不占布局空间的锚点 Box + [SongOptionsDropdown]。
 * 由调用方用「被长按的歌曲 id」控制 expanded，收起 / 确认删除后 onDismiss 复位。
 */
@Composable
fun SongLongPressMenu(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    song: Song,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onEditTags: () -> Unit
) {
    if (expanded) {
        Box {
            SongOptionsDropdown(
                onDismiss = onDismiss,
                vm = vm, playerVm = playerVm, song = song,
                onAddToPlaylist = onAddToPlaylist,
                onEditTags = onEditTags
            )
        }
    }
}

/**
 * 歌曲操作菜单本体：图标按钮（[SongOptionsMenu]）与列表行长按共用同一套条目。
 * 调用方在 Box 内提供锚点；onDismiss 表示菜单（含删除确认）结束，可从界面移除。
 * 菜单项点击后自身置 expanded=false，删除确认对话框仍保留，直到确认/取消才 onDismiss。
 */
@Composable
fun SongOptionsDropdown(
    onDismiss: () -> Unit,
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    song: Song,
    onAddToPlaylist: () -> Unit,
    onEditTags: () -> Unit
) {
    var expanded by remember { mutableStateOf(true) }
    var confirmAction by remember { mutableStateOf<Int?>(null) } // 0=本地文件 1=本机缓存 2=服务器文件
    // 只有本机歌曲才能删除真实文件；网络/NAS 曲目不显示该入口
    val canDeleteLocal = !song.isNas && song.uri.startsWith("content://")
    // 服务器源文件删除：SMB/WebDAV/飞牛支持；在线音源不支持
    val canDeleteRemote = song.sourceType == com.nasmusic.player.core.SourceType.SMB ||
        song.sourceType == com.nasmusic.player.core.SourceType.WEBDAV ||
        song.sourceType == com.nasmusic.player.core.SourceType.FNOS

    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(if (song.isFavorite) "取消收藏" else "加入收藏") },
            onClick = { vm.toggleFavorite(song); onDismiss() }
        )
        DropdownMenuItem(
            text = { Text("下一首播放") },
            onClick = { playerVm.playNext(listOf(song)); onDismiss() }
        )
        DropdownMenuItem(
            text = { Text("加入播放列表…") },
            onClick = { onAddToPlaylist(); onDismiss() }
        )
        DropdownMenuItem(
            text = { Text("编辑标签") },
            onClick = { onEditTags(); onDismiss() }
        )
        // 手动下载歌词：自动匹配最佳版本并保存，成功/失败都有文字反馈；已有歌词时可重新下载
        DropdownMenuItem(
            text = { Text(if (song.lyricsUri != null) "重新下载歌词" else "下载歌词") },
            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
            onClick = { playerVm.autoDownloadLyrics(song); onDismiss() }
        )
        // 网络音源（SMB/WebDAV/飞牛/在线源）可下载到本地公共音乐目录，作为本地歌曲保存
        if (song.isNas) {
            val downloading by vm.downloading.collectAsStateWithLifecycle()
            val progress = downloading[song.id]
            DropdownMenuItem(
                text = { Text(if (progress != null) "下载中 $progress" else "下载到本地") },
                leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                enabled = progress == null,
                onClick = { vm.downloadSong(song); onDismiss() }
            )
        }
        if (canDeleteLocal) {
            DropdownMenuItem(
                text = { Text("删除本地文件", color = MaterialTheme.colorScheme.error) },
                leadingIcon = {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                // 菜单收起但组件保留，删除确认对话框接着显示
                onClick = { expanded = false; confirmAction = 0 }
            )
        }
        if (song.isNas) {
            DropdownMenuItem(
                text = { Text("删除本机缓存") },
                onClick = { expanded = false; confirmAction = 1 }
            )
            if (canDeleteRemote) {
                DropdownMenuItem(
                    text = { Text("删除服务器文件", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                    },
                    onClick = { expanded = false; confirmAction = 2 }
                )
            }
        }
    }

    if (confirmAction != null) {
        val action = confirmAction!!
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(
                when (action) {
                    0 -> "删除本地文件"
                    1 -> "删除本机缓存"
                    else -> "删除服务器文件"
                }
            ) },
            text = { Text(
                when (action) {
                    0 -> "确定要从手机中永久删除「${song.title}」吗？此操作不可撤销。"
                    1 -> "只删除「${song.title}」在本机的音频/歌词/封面缓存，服务器文件不受影响，之后可重新缓存。"
                    else -> "确定要删除服务器上的「${song.title}」吗？飞牛会移入回收站，SMB/WebDAV 为直接删除。会影响所有连接该音源的设备。"
                }
            ) },
            confirmButton = {
                TextButton(onClick = {
                    when (action) {
                        0 -> vm.deleteLocalSong(song)
                        1 -> vm.clearCachedSong(song)
                        2 -> vm.deleteRemoteSong(song)
                    }
                    onDismiss()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
        )
    }
}

@Composable
fun AddToPlaylistDialog(vm: MainViewModel, songIds: List<String>, onDismiss: () -> Unit) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("加入播放列表") },
        text = {
            if (playlists.isEmpty()) {
                Text("暂无播放列表，可直接新建一个")
            } else {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(playlists, key = { it.id }) { playlist ->
                        TextButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { vm.addToPlaylist(playlist.id, songIds); onDismiss() }
                        ) { Text(playlist.name) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.createPlaylist("新播放列表", songIds); onDismiss() }) {
                Text("新建并加入")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun CreatePlaylistDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建播放列表") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("列表名称") },
                singleLine = true
            )
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) vm.createPlaylist(name); onDismiss() }) {
                Text("创建")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun RenamePlaylistDialog(vm: MainViewModel, playlistId: String, current: String, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名播放列表") },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true)
        },
        confirmButton = {
            Button(onClick = { vm.renamePlaylist(playlistId, name); onDismiss() }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun EditTagsDialog(song: Song, vm: MainViewModel, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(song.title) }
    var artist by remember { mutableStateOf(song.artist) }
    var album by remember { mutableStateOf(song.album) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑标签") },
        text = {
            LazyColumn {
                item { OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("歌名") }, singleLine = true) }
                item { OutlinedTextField(value = artist, onValueChange = { artist = it }, label = { Text("歌手") }, singleLine = true) }
                item { OutlinedTextField(value = album, onValueChange = { album = it }, label = { Text("专辑") }, singleLine = true) }
            }
        },
        confirmButton = {
            Button(onClick = { vm.updateTags(song, title, artist, album); onDismiss() }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun AddSongsDialog(vm: MainViewModel, playlistId: String, onDismiss: () -> Unit) {
    val all by vm.songs.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf(setOf<String>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加歌曲（${selected.size}）") },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(all, key = { it.id }) { song ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            selected = if (song.id in selected) selected - song.id else selected + song.id
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = song.id in selected,
                            onCheckedChange = { checked ->
                                selected = if (checked) selected + song.id else selected - song.id
                            }
                        )
                        Text(song.title, modifier = Modifier.weight(1f), maxLines = 1)
                        if (song.isNas) SourceBadge(song)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { vm.addToPlaylist(playlistId, selected.toList()); onDismiss() }) {
                Text("添加")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
