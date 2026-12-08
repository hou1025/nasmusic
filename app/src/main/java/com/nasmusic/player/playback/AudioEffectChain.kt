package com.nasmusic.player.playback

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Build
import androidx.annotation.RequiresApi
import com.nasmusic.player.core.SoundEffectState
import com.nasmusic.player.core.SoundMode
import com.nasmusic.player.core.ViperModules

/**
 * 音效引擎：把一组 Android 原生 AudioEffect 附加到 ExoPlayer 的 audioSessionId，
 * 对本地 / NAS / 在线音源统一生效（音频输出级处理，与音源协议无关）。
 *
 * 链路顺序（与蝰蛇音效的功能模块对应）：
 * 1. Equalizer      —— 10 段 IIR 均衡器（含"频谱扩展"对高频两段的提升）
 * 2. BassBoost      —— 动态低音
 * 3. Virtualizer    —— 场环绕
 * 4. PresetReverb   —— 数字混响（房间/大厅模拟）
 * 5. LoudnessEnhancer —— 回放增益（稳定歌曲间音量）
 * 6. DynamicsProcessing —— 限幅器（API 28+，防止破音）
 *
 * 说明：ViPER4Android 是系统级驱动（需 root），第三方 App 无法调用其私有引擎；
 * 本类用原生 API 复刻其可调模块，并提供"检测已装 V4A"提示用户避免叠加。
 * 所有效果创建均 try/catch：设备不支持时静默降级，绝不影响播放。
 */
class AudioEffectChain(private val context: Context) {

    /** 输出设备类型：外放 / 耳机 / 蓝牙 / USB / 其他。外放时启用专门的听感优化。 */
    enum class OutputKind(val label: String) {
        SPEAKER("手机外放"), WIRED("有线耳机"), BLUETOOTH("蓝牙设备"), OTHER("其他输出");

        val isSpeaker: Boolean get() = this == SPEAKER
    }

    companion object {
        /**
         * 读取当前连接的输出设备。优先判断蓝牙 / 有线 / USB，都没有则视为外放。
         * 用 GET_DEVICES_OUTPUTS 而非 isSpeakerphoneOn（后者是通话扬声器，与音乐无关）。
         */
        fun detectOutputKind(context: Context): OutputKind {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return OutputKind.SPEAKER
            val devices = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
                .getOrDefault(emptyArray())
            if (devices.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }) return OutputKind.BLUETOOTH
            if (devices.any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            }) return OutputKind.WIRED
            if (devices.any { it.type == AudioDeviceInfo.TYPE_HDMI }) return OutputKind.OTHER
            return OutputKind.SPEAKER
        }
    }

    /** 当前是否外放：attach / apply 时刷新，插拔设备后由 Service 重新 submit 触发。 */
    private var outputKind: OutputKind = detectOutputKind(context)

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var reverb: PresetReverb? = null
    private var loudness: LoudnessEnhancer? = null
    // DynamicsProcessing（API 28+）：同一 session 只能存在一个实例，
    // 因此把「多段动态低音(MBC)」与「总输出限幅(Limiter)」合并到同一个实例。
    // 用 Any 持有，避免低版本类引用问题。
    private var dynamics: Any? = null
    private var dynamicBassAvailable = false

    private var attachedSession = -1
    private var lastState = SoundEffectState()

    /** 各效果器是否在当前设备上创建成功，UI 据此提示"设备不支持"的项。 */
    data class Availability(
        val equalizer: Boolean = false,
        val bass: Boolean = false,
        val dynamicBass: Boolean = false,
        val clarityViaEq: Boolean = false,
        val surround: Boolean = false,
        val reverb: Boolean = false,
        val playbackGain: Boolean = false,
        val limiter: Boolean = false,
        val spectral: Boolean = false
    )

    var availability: Availability = Availability()
        private set

    /** 检测是否安装了 ViPER4Android（用于提示用户关闭其一，避免双重叠加）。 */
    fun isViperInstalled(): Boolean {
        val packages = listOf(
            "com.viperas.viper4android",
            "com.viperas.viper4android.fx",
            "com.viperas.v4a",
            "com.viperas.viper4android.googleplay",
            "com.viperas.viper4android.legacy"
        )
        val pm = context.packageManager
        return packages.any { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
        }
    }

    /**
     * 附加音效链到指定 audio session。ExoPlayer 的 sessionId 可能在 prepare 后才分配，
     * 因此 PlaybackService 在 onAudioSessionIdChanged 里调用本方法。
     */
    fun attach(sessionId: Int, state: SoundEffectState) {
        // 每次提交都刷新输出设备：插拔耳机 / 蓝牙连接后 Service 会重新 submit，
        // 外放优化随即开启或关闭，不需要用户手动切换。
        outputKind = detectOutputKind(context)
        // 无效 sessionId（如切轨时新 session 尚未分配）：先释放上一轮 session 的效果器，
        // 否则旧链会残留并与后续新链叠加。release() 本身幂等，重复调用安全。
        if (sessionId <= 0) {
            release()
            return
        }
        // 关键修复：效果器必须在 AudioTrack 建立时就 attach，之后只切 enabled 才会即时生效。
        // 旧实现在 OFF 时 release 掉全部效果器，等用户切到蝰蛇/车载再新建，
        // 新建的 effect 对「已经在播放的 AudioTrack」不起作用 → 表现为切了模式没声音变化。
        // 现在无论当前模式都先创建并 attach，启用/关闭只由 apply() 的 enabled 控制。
        // 同一 session 只更新参数，不重建效果器。
        if (sessionId == attachedSession) {
            apply(state)
            return
        }
        release()
        attachedSession = sessionId
        lastState = state

        // 在 IO 线程创建（调用方已切 Dispatchers.IO），避免 Binder 调用阻塞主线程。
        equalizer = runCatching { Equalizer(0, sessionId) }.getOrNull()
        bassBoost = runCatching { BassBoost(0, sessionId) }.getOrNull()
        virtualizer = runCatching { Virtualizer(0, sessionId) }.getOrNull()
        reverb = runCatching { PresetReverb(0, sessionId) }.getOrNull()
        loudness = runCatching { LoudnessEnhancer(sessionId) }.getOrNull()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            dynamics = runCatching { createDynamics(sessionId) }.getOrNull()
            dynamicBassAvailable = dynamics != null
        } else {
            dynamicBassAvailable = false
        }

        availability = Availability(
            equalizer = equalizer != null,
            bass = bassBoost != null,
            dynamicBass = dynamicBassAvailable,
            clarityViaEq = equalizer != null,
            surround = virtualizer != null,
            reverb = reverb != null,
            playbackGain = loudness != null,
            limiter = dynamics != null,
            spectral = equalizer != null
        )
        apply(state)
    }

    /** 实时应用配置：模式切换 / 调参 / 换预设后立即生效。 */
    fun apply(state: SoundEffectState) {
        lastState = state
        val on = state.mode != SoundMode.OFF
        // 原生直通：只把每个效果器的 enabled 置 false，绝不 release 实例。
        // 实例必须常驻在 AudioTrack 的 audio session 上，否则下次开启时新建的
        // effect 对当前已存在的 AudioTrack 无效（用户感知的「开关没效果」）。
        applyEqualizer(state, on)
        applyBass(state, on)
        applySurround(state, on)
        applyReverb(state, on)
        applyLoudness(state, on)
        // 动态低音(MBC) + 总输出限幅合并到同一实例，统一在此应用
        applyDynamics(state, on)
    }

    private fun applyEqualizer(state: SoundEffectState, on: Boolean) {
        val eq = equalizer ?: return
        runCatching {
            if (!on || (state.mode == SoundMode.VIPER &&
                        !ViperModules.enabled(state.viperModules, ViperModules.EQUALIZER))) {
                eq.enabled = false
                return@runCatching
            }
            val bands = eq.numberOfBands.toInt().coerceAtLeast(1)
            val min = eq.bandLevelRange[0].toInt()
            val max = eq.bandLevelRange[1].toInt()
            // 目标曲线始终是「逻辑 10 段」（60Hz~16kHz），与 UI 滑块一致。
            // 关键：Android 原生 Equalizer 多数设备只有 5 段，不能把 10 段曲线按索引
            // 截断成前 5 段（那样高频 6 段——频谱扩展/高频提亮——会完全丢失）。
            // 改为读取每个实际 band 的中心频率，按对数频率从 10 段曲线插值取样。
            val base = state.effectiveEqDb
            if (outputKind.isSpeaker) speakerEqRemap(base, state)
            // ViPER Clarity：官方建议增益 8~10dB；用 EQ 近似时作用在中频人声区
            // （500Hz~4kHz），按实际 band 的中心频率判断，避免 5 段设备上段号错位。
            val clarityDb = if (state.mode == SoundMode.VIPER &&
                ViperModules.enabled(state.viperModules, ViperModules.CLARITY)) {
                (state.effectiveClarity / 125.0).toInt().coerceIn(0, 6)
            } else if (state.mode == SoundMode.CAR) {
                (state.effectiveClarity / 140.0).toInt().coerceIn(0, 6)
            } else 0

            for (i in 0 until bands) {
                val centerHz = runCatching { eq.getCenterFreq(i.toShort()).toDouble() }
                    .getOrNull()
                    ?.takeIf { it > 0 }
                    ?: fallbackBandHz(i, bands)
                var db = eqAtHz(base, centerHz)
                if (centerHz in 500.0..4000.0) db += clarityDb
                eq.setBandLevel(i.toShort(), (db * 100).toInt().coerceIn(min, max).toShort())
            }
            eq.enabled = true
        }
    }

    /**
     * 手机外放专用 EQ 重映射。
     *
     * 小喇叭物理上推不动 60~200Hz，也不存在立体声场；把预设里投在这些维度的能量
     * 按「缺失基频」(missing fundamental) 心理声学搬到 250~600Hz 泛音区，
     * 大脑仍能感知到低音；同时加强 500Hz~4kHz 人声区——这是外放唯一能明显
     * 听出差异的频段。超低频/超高频不再堆增益，避免浪费功放 headroom。
     */
    private fun speakerEqRemap(curve: IntArray, state: SoundEffectState) {
        val lo = SoundEffectState.EQ_MIN_DB
        val hi = SoundEffectState.EQ_MAX_DB
        val bassScale = state.effectiveBass.coerceIn(0, SoundEffectState.STRENGTH_MAX)
            .toFloat() / SoundEffectState.STRENGTH_MAX
        // 60Hz / 170Hz：外放推不动，压低避免中频发闷
        curve[0] = curve[0].coerceAtMost(2)
        curve[1] = curve[1].coerceAtMost(3)
        // 310Hz / 600Hz：低音泛音区，把贝斯能量搬到这里
        curve[2] = (curve[2] + 2 + (3 * bassScale).toInt()).coerceIn(lo, hi)
        curve[3] = (curve[3] + 2 + (2 * bassScale).toInt()).coerceIn(lo, hi)
        // 1kHz / 3kHz / 6kHz：人声与乐器清晰度，外放最可听的维度
        curve[4] = (curve[4] + 2).coerceIn(lo, hi)
        curve[5] = (curve[5] + 2).coerceIn(lo, hi)
        curve[6] = (curve[6] + 1).coerceIn(lo, hi)
        // 12k 以上小喇叭几乎无输出，不再堆增益
        for (i in 7..9) curve[i] = curve[i].coerceAtMost(4)
    }

    /** 逻辑 10 段 EQ 的中心频率，与 UI 的 EqBands 刻度一致。 */
    private val logicalEqHz = doubleArrayOf(
        60.0, 170.0, 310.0, 600.0, 1000.0, 3000.0, 6000.0, 12000.0, 14000.0, 16000.0
    )

    /** 在逻辑 10 段曲线上按对数频率插值，得到任意频率处的目标增益(dB)。 */
    private fun eqAtHz(curve: IntArray, hz: Double): Double {
        if (hz <= logicalEqHz.first()) return curve[0].toDouble()
        if (hz >= logicalEqHz.last()) return curve[curve.lastIndex].toDouble()
        for (i in 1 until logicalEqHz.size) {
            if (hz <= logicalEqHz[i]) {
                val ratio = Math.log(hz / logicalEqHz[i - 1]) /
                        Math.log(logicalEqHz[i] / logicalEqHz[i - 1])
                return curve[i - 1] + (curve[i] - curve[i - 1]) * ratio
            }
        }
        return curve.last().toDouble()
    }

    /** 设备不报中心频率时的降级：按对数均分到 20Hz~20kHz。 */
    private fun fallbackBandHz(index: Int, total: Int): Double {
        val lo = Math.log(20.0)
        val hi = Math.log(20000.0)
        return Math.exp(lo + (hi - lo) * (index + 0.5) / total)
    }

    private fun applyBass(state: SoundEffectState, on: Boolean) {
        val bb = bassBoost ?: return
        runCatching {
            val allowed = on && (state.mode == SoundMode.CAR ||
                    ViperModules.enabled(state.viperModules, ViperModules.DYNAMIC_BASS))
            if (!allowed || state.effectiveBass == 0) {
                bb.enabled = false
                return@runCatching
            }
            // MBC 动态低音可用时，固定 BassBoost 降为 40%，避免两者叠加导致低频轰头；
            // 设备不支持 MBC 时 BassBoost 保持全强度，作为动态低音的降级实现。
            var strength = if (dynamicBassAvailable) {
                (state.effectiveBass * 0.4f).toInt()
            } else state.effectiveBass
            // 外放推不动纯低频，BassBoost 再强也只是浪费功放余量并让声音发闷，减半。
            if (outputKind.isSpeaker) strength = (strength * 0.5f).toInt()
            bb.setStrength(strength.coerceIn(0, SoundEffectState.STRENGTH_MAX).toShort())
            bb.enabled = true
        }
    }

    private fun applySurround(state: SoundEffectState, on: Boolean) {
        val v = virtualizer ?: return
        runCatching {
            val allowed = on && (state.mode == SoundMode.CAR ||
                    ViperModules.enabled(state.viperModules, ViperModules.SURROUND))
            // 手机外放几乎没有立体声场，环绕强了只会让声音发散发虚，减半处理。
            val raw = state.effectiveSurround
            val strength = if (outputKind.isSpeaker) (raw * 0.5f).toInt() else raw
            if (!allowed || strength == 0) {
                v.enabled = false
                return@runCatching
            }
            v.setStrength(strength.coerceIn(0, SoundEffectState.STRENGTH_MAX).toShort())
            v.enabled = true
        }
    }

    private fun applyReverb(state: SoundEffectState, on: Boolean) {
        val r = reverb ?: return
        runCatching {
            // 车载模式同样使用混响：全车/前排声场靠 seat.reverb 产生可听的空间变化。
            val allowed = on && when (state.mode) {
                SoundMode.VIPER -> ViperModules.enabled(state.viperModules, ViperModules.REVERB)
                SoundMode.CAR -> true
                SoundMode.OFF -> false
            }
            // 外放混响过强会把人声糊掉，整体下调一档（0 保持关闭）。
            val raw = state.effectiveReverb.toInt()
            val preset = if (outputKind.isSpeaker && raw > 0) (raw - 1).coerceAtLeast(0) else raw
            if (!allowed || preset == 0) {
                r.enabled = false
                return@runCatching
            }
            r.preset = preset.toShort()
            r.enabled = true
        }
    }

    private fun applyLoudness(state: SoundEffectState, on: Boolean) {
        val l = loudness ?: return
        runCatching {
            val allowed = on && (state.mode == SoundMode.CAR ||
                    ViperModules.enabled(state.viperModules, ViperModules.PLAYBACK_GAIN))
            // 外放动态被压缩，响度是少数能明显听出的维度：在预设基础上额外补一档。
            val raw = state.effectiveLoudness
            val gain = if (outputKind.isSpeaker && raw > 0) {
                (raw + 500).coerceIn(0, SoundEffectState.LOUDNESS_MAX_MB)
            } else raw
            if (!allowed || gain == 0) {
                l.enabled = false
                return@runCatching
            }
            l.setTargetGain(gain.coerceIn(0, SoundEffectState.LOUDNESS_MAX_MB))
            l.enabled = true
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun createDynamics(sessionId: Int): android.media.audiofx.DynamicsProcessing {
        // 首选：MBC（2 段，低频动态压缩 = 动态低音）+ Limiter（总输出限幅）
        val full = runCatching {
            val dp = android.media.audiofx.DynamicsProcessing(
                0, sessionId,
                android.media.audiofx.DynamicsProcessing.Config.Builder(
                    android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    1,           // channelCount
                    false, 0,    // preEq disabled
                    true, 2,     // mbc: 2 bands（低频 / 其余）
                    false, 0,    // postEq disabled
                    true         // limiter enabled
                ).build()
            )
            configureDynamics(dp)
            dp
        }.getOrNull()
        if (full != null) return full

        // 降级：设备不支持 MBC 时只保留 Limiter（旧行为，绝不影响播放）
        val limited = android.media.audiofx.DynamicsProcessing(
            0, sessionId,
            android.media.audiofx.DynamicsProcessing.Config.Builder(
                android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                1, false, 0, false, 0, false, 0, true
            ).build()
        )
        runCatching {
            limited.setLimiterAllChannelsTo(limiterBand())
            limited.enabled = true
        }
        return limited
    }

    /** 限幅器参数：阈值 -1.5dB，attack/release 取温和值，防破音又不压扁动态。 */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun limiterBand() = android.media.audiofx.DynamicsProcessing.Limiter(
        true, false, 0, 5f, 100f, 1f, -1.5f, 0f
    )

    /**
     * 配置 MBC 两段。MbcBand 构造签名（11 参）：
     * enable, cutoffHz, attackMs, releaseMs, ratio, thresholdDb, kneeWidthDb,
     * noiseGateThresholdDb, expanderRatio, preGainDb, postGainDb。
     * 低频段靠 postGain 抬升 + 压缩比控制，实现"弱时提、强时压"的动态低音。
     */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun configureDynamics(dp: android.media.audiofx.DynamicsProcessing) {
        runCatching {
            // 低频段：分频点 250Hz；其余段：分频点 20kHz（覆盖全频段）
            val low = android.media.audiofx.DynamicsProcessing.MbcBand(
                false, 250f, 20f, 250f, 4f, -28f, 6f, -60f, 1f, 0f, 0f
            )
            val rest = android.media.audiofx.DynamicsProcessing.MbcBand(
                true, 20000f, 20f, 250f, 1f, 0f, 0f, -60f, 1f, 0f, 0f
            )
            dp.setMbcBandByChannelIndex(0, 0, low)
            dp.setMbcBandByChannelIndex(0, 1, rest)
            dp.setLimiterAllChannelsTo(limiterBand())
            dp.enabled = false
        }
    }

    /**
     * 动态低音 + 限幅统一应用。动态低音用 MBC：低频弱时提升、强时压缩，
     * 比固定 BassBoost 更接近 ViPER「动态系统」的听感，且不掩盖中频人声。
     */
    private fun applyDynamics(state: SoundEffectState, on: Boolean) {
        val dp = dynamics as? android.media.audiofx.DynamicsProcessing ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        runCatching {
            val bassAllowed = on && (state.mode == SoundMode.CAR ||
                    ViperModules.enabled(state.viperModules, ViperModules.DYNAMIC_BASS))
            val strength = state.effectiveBass.coerceIn(0, SoundEffectState.STRENGTH_MAX) /
                    SoundEffectState.STRENGTH_MAX.toFloat()
            val limiterAllowed = on && when (state.mode) {
                SoundMode.VIPER -> ViperModules.enabled(state.viperModules, ViperModules.LIMITER)
                SoundMode.CAR -> true
                SoundMode.OFF -> false
            }
            if (dynamicBassAvailable) {
                dp.getMbcBandByChannelIndex(0, 0)?.let { low ->
                    // 外放：低频动态提升减半，能量让给中频泛音区（EQ 已做搬移）。
                    val s = if (outputKind.isSpeaker) strength * 0.5f else strength
                    low.isEnabled = bassAllowed && s > 0f
                    // 温和增益（上限 6dB），弱信号提升、强信号压缩，避免与限幅冲突产生失真
                    low.postGain = (1f + s * 5f).coerceIn(0f, 6f)
                    low.threshold = (-16f - s * 18f).coerceIn(-48f, -8f)
                    low.ratio = 1.5f + s * 2.5f
                    dp.setMbcBandByChannelIndex(0, 0, low)
                }
            }
            dp.getLimiterByChannelIndex(0)?.isEnabled = limiterAllowed
            dp.enabled = (bassAllowed && dynamicBassAvailable) || limiterAllowed
        }
    }

    /** 释放全部效果器（Service 销毁或 session 变化时调用）。 */
    fun release() {
        listOf(equalizer, bassBoost, virtualizer, reverb, loudness, dynamics).forEach { effect ->
            runCatching {
                when (effect) {
                    is AudioEffect -> effect.release()
                    is android.media.audiofx.DynamicsProcessing -> effect.release()
                }
            }
        }
        equalizer = null
        bassBoost = null
        virtualizer = null
        reverb = null
        loudness = null
        dynamics = null
        dynamicBassAvailable = false
        attachedSession = -1
        availability = Availability()
    }

    /** 当前附加的 session，用于调试。 */
    fun currentSession(): Int = attachedSession

    /** 最近一次应用的配置，用于调试。 */
    fun lastAppliedState(): SoundEffectState = lastState
}
