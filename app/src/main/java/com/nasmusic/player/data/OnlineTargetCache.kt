package com.nasmusic.player.data

import com.nasmusic.player.core.AudioTarget
import com.nasmusic.player.core.OnlineTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * 在线搜索结果的「直链注册表」，对应参考项目 MusicDL-WebPlayer 的 TrackRegistry：
 * 结果在用户点击之前就把公开发布的音频直链解析好并缓存，播放 / 下载直接复用，
 * 不必每次点击都重新走一遍解析网络往返（这正是 Web 版"搜完即点即播"的关键）。
 *
 * 设计取舍：
 * - 只预热用户首屏真正看得到的前几条，并发限制为 2，避免八音源同时打接口触发限流；
 * - 试听口径预热（preferLossless = false），走 320K/128K 官方直链，避开易 429 的无损镜像；
 * - 失败按 uid 冷却，不做自动重试；TTL 到期自然淘汰；
 * - 新一批结果到来会取消上一批预热，旧关键词不会继续占用网络。
 *
 * 边界：只缓存平台公开发布的音频地址，不做付费校验绕过、账号提权或 DRM 破解。
 */
class OnlineTargetCache(private val resolver: OnlineMusicResolver) {

    private data class Entry(val target: AudioTarget, val at: Long)

    /** uid -> 已解析的公开直链。 */
    private val resolved = ConcurrentHashMap<String, Entry>()
    /** uid -> 上次解析失败时间，用于冷却。 */
    private val failed = ConcurrentHashMap<String, Long>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(MAX_CONCURRENT)
    private var warmJob: Job? = null

    /** 命中未过期的缓存则直接返回，播放/下载可跳过 resolve。 */
    fun get(uid: String): AudioTarget? {
        val entry = resolved[uid] ?: return null
        if (System.currentTimeMillis() - entry.at > TTL_MS) {
            resolved.remove(uid)
            return null
        }
        return entry.target
    }

    /** 任何一次成功解析（含自动换源）都回填注册表，后续重复点击秒开。 */
    fun put(track: OnlineTrack, target: AudioTarget) {
        resolved[track.uid] = Entry(target, System.currentTimeMillis())
        failed.remove(track.uid)
    }

    /**
     * 预热一批结果（应传入与 UI 完全相同的 [com.nasmusic.player.core.arrangeOnlineResults] 顺序，
     * 保证预热的就是首屏条目）。取消上一批，避免旧关键词残留任务。
     */
    fun warm(tracks: List<OnlineTrack>) {
        warmJob?.cancel()
        warmJob = scope.launch {
            coroutineScope {
                tracks.take(WARM_LIMIT).map { track ->
                    async {
                        if (get(track.uid) != null) return@async
                        val lastFail = failed[track.uid] ?: 0L
                        if (System.currentTimeMillis() - lastFail < FAIL_COOLDOWN_MS) return@async
                        gate.withPermit {
                            val target = resolver.resolve(track, preferLossless = false).getOrNull()
                            if (target == null) {
                                failed[track.uid] = System.currentTimeMillis()
                            } else {
                                put(track, target)
                            }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    fun cancelWarm() {
        warmJob?.cancel()
        warmJob = null
    }

    private companion object {
        const val TTL_MS = 10 * 60 * 1000L
        const val FAIL_COOLDOWN_MS = 60 * 1000L
        const val WARM_LIMIT = 6
        const val MAX_CONCURRENT = 2
    }
}
