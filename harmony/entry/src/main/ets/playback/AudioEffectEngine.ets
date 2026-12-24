// 职责：音效引擎抽象（FX-01~04/06/07/08/09）——attach/apply/release/availability +
// NoopEffectEngine 默认保底。ArktsDsp/NativeDsp 两档只定义接口骨架 + 待验证注释，不实装。
// 对齐 architecture §5.2：配置层全对齐安卓；DSP 效果层分档，默认 Noop 保证播放不受影响。
// FX-06：speakerEqRemap 外放 EQ 重映射为纯算法移植（安卓 AudioEffectChain.kt）。
// FX-07：按 CC-01 裁剪 V4A 检测，固定文案。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { Song } from '../model/Song';
import { soundModeFrom, SoundMode } from '../core/EqCodec';

/** 输出设备类型（FX-06）。 */
export enum OutputKind {
  SPEAKER = 'SPEAKER',
  WIRED = 'WIRED',
  BLUETOOTH = 'BLUETOOTH',
  OTHER = 'OTHER'
}

export function isSpeaker(kind: OutputKind): boolean {
  return kind === OutputKind.SPEAKER;
}

/** 效果器可用性快照（对齐安卓 Availability）。 */
export interface EffectAvailability {
  equalizer: boolean;
  bass: boolean;
  clarityViaEq: boolean;
  surround: boolean;
  reverb: boolean;
  playbackGain: boolean;
  limiter: boolean;
  spectral: boolean;
}

export function noAvailability(): EffectAvailability {
  return {
    equalizer: false, bass: false, clarityViaEq: false, surround: false,
    reverb: false, playbackGain: false, limiter: false, spectral: false
  };
}

/** 音效引擎接口：配置层与 DSP 层解耦，三档实现共用。 */
export interface AudioEffectEngine {
  /** 附加到播放会话（sessionId 由平台分配；Noop 忽略）。 */
  attach(sessionId: number, song: Song, modeKey: string, viperModules: number): void;
  /** 实时应用参数（换预设/调 EQ/开关模块）。 */
  apply(modeKey: string, viperModules: number): void;
  /** 释放全部效果器（销毁或 session 变化）。 */
  release(): void;
  /** 当前可用性。 */
  availability(): EffectAvailability;
}

/**
 * Noop 引擎（默认保底）：保留全部配置与状态，不处理音频，播放完全不受影响。
 * 对应 architecture §5.2 的 Noop 档；真机不支持 DSP 时静默降级到此档，绝不静默失败到无声。
 */
export class NoopEffectEngine implements AudioEffectEngine {
  private currentMode: string = SoundMode.OFF;
  private currentModules: number = 0;
  private currentSession: number = -1;

  attach(sessionId: number, song: Song, modeKey: string, viperModules: number): void {
    this.currentSession = sessionId;
    this.apply(modeKey, viperModules);
  }

  apply(modeKey: string, viperModules: number): void {
    this.currentMode = modeKey;
    this.currentModules = viperModules;
    // Noop：不创建任何平台效果器，配置仅保存在内存供 UI 展示/后续档位接管。
  }

  release(): void {
    this.currentSession = -1;
  }

  availability(): EffectAvailability {
    return noAvailability();
  }

  /** 供诊断：当前会话与模式。 */
  snapshot(): string {
    return `session=${this.currentSession}, mode=${this.currentMode}, modules=${this.currentModules}`;
  }
}

/** 全局默认 Noop 实例（保底）。 */
export const noopEffectEngine: AudioEffectEngine = new NoopEffectEngine();

/**
 * ArktsDsp 档接口骨架：纯 ArkTS 音频 DSP（待验证实时处理可行性）。
 * 本批不实装；后续批次若启用，需真机验证性能与还原度（Q-01）。
 */
export class ArktsDspEffectEngine implements AudioEffectEngine {
  attach(sessionId: number, song: Song, modeKey: string, viperModules: number): void {
    // TODO(后续批次)：接入 ArkTS 音频帧处理链，验证实时性。
  }
  apply(modeKey: string, viperModules: number): void {
    // TODO(后续批次)：更新 DSP 参数。
  }
  release(): void {
    // TODO(后续批次)：释放 DSP 资源。
  }
  availability(): EffectAvailability {
    return noAvailability();
  }
}

/**
 * NativeDsp 档接口骨架：Native C++ DSP（待验证 NAPI 桥接）。
 * 本批不实装；后续批次若启用，需真机验证 NAPI 与音频 session 绑定。
 */
export class NativeDspEffectEngine implements AudioEffectEngine {
  attach(sessionId: number, song: Song, modeKey: string, viperModules: number): void {
    // TODO(后续批次)：NAPI attach 到 audio session。
  }
  apply(modeKey: string, viperModules: number): void {
    // TODO(后续批次)：NAPI 参数下发。
  }
  release(): void {
    // TODO(后续批次)：NAPI release。
  }
  availability(): EffectAvailability {
    return noAvailability();
  }
}

/** V4A 固定文案（FX-07，CC-01 裁剪）：鸿蒙生态无 V4A，不检测，只提示。 */
export const V4A_NOT_SUPPORTED_TEXT: string = '本平台不支持外部 V4A 检测/音效';

/**
 * 外放 EQ 重映射（FX-06 纯算法，移植安卓 AudioEffectChain.speakerEqRemap）。
 * 小喇叭推不动 60~200Hz，把能量搬到 250~600Hz 泛音区 + 加强人声区，避免发闷。
 * curve 为 10 段 EQ dB（就地修改），bassStrength 为 0~1000 的动态低音强度。
 */
export function speakerEqRemap(curve: number[], bassStrength: number): number[] {
  const lo: number = -15;
  const hi: number = 15;
  const strength: number = Math.max(0, Math.min(1000, bassStrength)) / 1000;
  if (curve.length < 10) {
    return curve;
  }
  // 60Hz / 170Hz：外放推不动，压低避免中频发闷。
  curve[0] = Math.min(curve[0], 2);
  curve[1] = Math.min(curve[1], 3);
  // 310Hz / 600Hz：低音泛音区，把贝斯能量搬到这里。
  curve[2] = clampInt(curve[2] + 2 + Math.floor(3 * strength), lo, hi);
  curve[3] = clampInt(curve[3] + 2 + Math.floor(2 * strength), lo, hi);
  // 1kHz / 3kHz / 6kHz：人声与乐器清晰度，外放最可听维度。
  curve[4] = clampInt(curve[4] + 2, lo, hi);
  curve[5] = clampInt(curve[5] + 2, lo, hi);
  curve[6] = clampInt(curve[6] + 1, lo, hi);
  // 12k 以上小喇叭几乎无输出，不再堆增益。
  for (let i: number = 7; i < 10; i++) {
    curve[i] = Math.min(curve[i], 4);
  }
  return curve;
}

function clampInt(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value));
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演，供 Q1 写 Hypium 用例参考）：
 * 1) NoopEffectEngine.attach(1,song,'VIPER',255) 后 apply('VIPER',255)：availability 全 false，playback 不受影响。
 * 2) speakerEqRemap([10,10,0,0,0,0,0,10,10,10], 1000) →
 *    [2,3,5,4,2,2,1,4,4,4]（低频压低、泛音区抬升、人声区+2、超高频压到<=4）。
 * 3) speakerEqRemap(长度<10) → 原样返回，不越界。
 * 4) isSpeaker(OutputKind.SPEAKER)=true；V4A_NOT_SUPPORTED_TEXT 为固定中文文案。
 */
