package com.nasmusic.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nasmusic.player.core.Song

/** 顶部搜索框输入时显示的浮层结果；本地音乐与已入库的 NAS 音乐统一检索。 */
@Composable
fun SearchResultsPanel(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    onPicked: (() -> Unit)? = null
) {
    val results by vm.searchResults.collectAsStateWithLifecycle()
    val state by playerVm.state.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val history by vm.searchHistory.collectAsStateWithLifecycle()
    var addTarget by remember { mutableStateOf<Song?>(null) }
    var editTarget by remember { mutableStateOf<Song?>(null) }

    Column(Modifier.fillMaxSize()) {
        // 搜索历史：输入为空时常驻展示，点击直接复用关键词，可单条删除或一键清空
        if (query.isBlank() && history.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    "搜索历史",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = 6.dp)
                )
                TextButton(onClick = { vm.clearSearchHistory() }, modifier = Modifier.padding(start = 8.dp)) {
                    Text("清空历史")
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(history, key = { it }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { vm.setQuery(item); vm.rememberSearch(item) }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.removeSearchHistory(item) }) {
                            Icon(Icons.Default.Close, contentDescription = "删除该历史", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            return@Column
        }
        Text(
            if (results.isEmpty()) "没有找到匹配的歌曲" else "找到 ${results.size} 首 · 点击即可播放",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )
        if (results.isEmpty()) {
            Box(Modifier.weight(1f)) { EmptyState("换个关键词试试，或检查扫描过滤规则") }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(results, key = { it.id }) { song ->
                    SongRow(
                        song = song,
                        playing = state.currentSong?.id == song.id,
                        onClick = {
                            playerVm.playSongs(results, results.indexOf(song))
                            onPicked?.invoke()
                        },
                        trailing = {
                            SongOptionsMenu(
                                vm = vm,
                                playerVm = playerVm,
                                song = song,
                                onAddToPlaylist = { addTarget = song },
                                onEditTags = { editTarget = song }
                            )
                        }
                    )
                }
            }
        }
    }

    addTarget?.let { song ->
        AddToPlaylistDialog(vm, listOf(song.id), onDismiss = { addTarget = null })
    }
    editTarget?.let { song ->
        EditTagsDialog(song, vm, onDismiss = { editTarget = null })
    }
}
