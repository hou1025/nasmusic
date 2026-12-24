// 职责：音效配置层纯模型与 EQ 编解码（FX-01~FX-04）。
// 逐项移植 Android 端 core/AudioModels.kt 的 SoundMode / ViperModules / ViperPreset /
// CarPreset / CarSeat / CarNoise / SoundEffectState 与 parseEq / toEqString。
// 纯配置/序列化，无 IO、无 DSP；DSP 效果层（FX-05 三档）留后续批次。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 音效工作模式。 */
export enum SoundMode {
  OFF = 'OFF',
  VIPER = 'VIPER',
  CAR = 'CAR'
}

export function soundModeFrom(key: string | undefined): SoundMode {
  if (key === SoundMode.VIPER) return SoundMode.VIPER;
  if (key === SoundMode.CAR) return SoundMode.CAR;
  return SoundMode.OFF;
}

export function soundModeLabel(mode: SoundMode): string {
  switch (mode) {
    case SoundMode.OFF: return '原生直通';
    case SoundMode.VIPER: return '蝰蛇音效';
    case SoundMode.CAR: return '车载音效';
    default: return '未知';
  }
}

/** 蝰蛇子模块开关位掩码（8 个 bit）。 */
export const VIPER_EQUALIZER: number = 1 << 0;
export const VIPER_DYNAMIC_BASS: number = 1 << 1;
export const VIPER_CLARITY: number = 1 << 2;
export const VIPER_SURROUND: number = 1 << 3;
export const VIPER_REVERB: number = 1 << 4;
export const VIPER_PLAYBACK_GAIN: number = 1 << 5;
export const VIPER_LIMITER: number = 1 << 6;
export const VIPER_SPECTRAL_EXTEND: number = 1 << 7;
export const VIPER_ALL: number = 255;
/** 默认 8 位全开，与 model/SettingsState 的 viperModules=255 一致。 */
export const VIPER_DEFAULT: number = 255;

export function viperModuleEnabled(mask: number, module: number): boolean {
  return (mask & module) !== 0;
}

/** 预设定义：10 段 EQ（dB）+ 各强度参数。 */
export interface PresetDef {
  key: string;
  label: string;
  description: string;
  eqDb: number[];
  bass: number;
  clarity: number;
  surround: number;
  reverb: number;
  loudnessMb: number;
}

function preset(
  key: string, label: string, description: string,
  eq: number[], bass: number, clarity: number, surround: number, reverb: number, loudness: number
): PresetDef {
  return {
    key: key, label: label, description: description, eqDb: eq,
    bass: bass, clarity: clarity, surround: surround, reverb: reverb, loudnessMb: loudness
  };
}

/** 12 套蝰蛇预设（与 Android ViperPreset 逐项一致）。 */
const VIPER_PRESETS: PresetDef[] = [
  preset('ORIGINAL', '原声', '平直曲线，仅做轻微响度补偿', [0, 0, 0, 0, 0, 0, 0, 0, 0, 0], 0, 0, 0, 0, 0),
  preset('POP', '流行', '低频微升、高频提亮，适合流行乐', [3, 2, 1, 0, 1, 3, 3, 2, 1, 0], 380, 220, 180, 1, 120),
  preset('ROCK', '摇滚', '强化低频与高频，中频略凹', [5, 4, 2, -1, -2, 2, 4, 5, 4, 3], 620, 160, 300, 1, 170),
  preset('JAZZ', '爵士', '中频温暖，高频柔和不刺耳', [3, 2, 2, 3, 3, 2, 2, 1, 0, 0], 300, 300, 340, 2, 90),
  preset('CLASSICAL', '古典', '两端微扬、中频平直，还原声场', [3, 2, 1, 0, 0, 0, 2, 3, 3, 2], 220, 220, 420, 3, 90),
  preset('ELECTRONIC', '电子', '强低音配合亮高频，适合电音', [7, 6, 3, 0, -1, 2, 4, 7, 6, 5], 880, 140, 320, 0, 220),
  preset('VOCAL', '人声', '突出 500Hz~4kHz 人声频段', [0, 0, 2, 5, 6, 6, 5, 2, 0, 0], 180, 500, 100, 1, 120),
  preset('BASS', '重低音', '极强低频，适合电子与嘻哈', [10, 9, 6, 2, 0, 0, 0, 0, 0, 0], 1000, 80, 60, 0, 160),
  preset('HEADPHONE', '耳机', '修正耳机头中效应，声场更开阔', [2, 1, -1, 0, 2, 3, 3, 2, 1, 0], 260, 240, 560, 2, 110),
  preset('LIVE', '现场', '大厅混响，模拟演唱会氛围', [3, 2, 1, 0, 0, 2, 3, 4, 4, 3], 360, 180, 420, 4, 150),
  preset('ACG', '纯净 ACG', '人声与乐器分离度更高，高频通透', [2, 1, 1, 2, 3, 4, 4, 3, 2, 1], 220, 400, 260, 1, 130),
  preset('HIPHOP', '嘻哈', '强劲节奏感，低频厚实', [8, 7, 4, 2, 0, 0, 1, 3, 3, 2], 980, 200, 180, 0, 170)
];

/** 6 套车载预设。 */
const CAR_PRESETS: PresetDef[] = [
  preset('CITY', '城市通勤', '中频清晰、低音适中，适合市区低速', [3, 2, 1, 2, 4, 4, 3, 2, 1, 0], 420, 340, 220, 0, 150),
  preset('HIGHWAY', '高速巡航', '加强低音与中频补偿风噪，人声更突出', [6, 4, 3, 2, 5, 5, 4, 3, 2, 1], 720, 420, 200, 0, 260),
  preset('NIGHT', '夜间驾驶', '柔和高低频，避免疲劳与刺耳', [3, 2, 1, 1, 3, 3, 2, 1, 0, -1], 320, 280, 260, 0, 110),
  preset('ALL_SEATS', '全车共享', '拓宽声场、提升高频，照顾乘客', [4, 3, 2, 1, 3, 4, 5, 5, 4, 3], 480, 260, 520, 0, 180),
  preset('ACG', '纯净 ACG', '高频通透、人声清晰，适合长途', [2, 2, 1, 2, 3, 4, 4, 3, 2, 1], 360, 380, 340, 0, 140),
  preset('LIVE', '现场 Live', '大厅感环绕，适合摇滚与演唱会', [5, 3, 2, 1, 2, 3, 4, 5, 4, 3], 620, 240, 480, 0, 190)
];

function findPreset(list: PresetDef[], key: string | undefined, fallback: string): PresetDef {
  if (key !== undefined) {
    for (const item of list) {
      if (item.key === key) {
        return item;
      }
    }
  }
  for (const item of list) {
    if (item.key === fallback) {
      return item;
    }
  }
  return list[0];
}

export function viperPreset(key: string | undefined): PresetDef {
  return findPreset(VIPER_PRESETS, key, 'POP');
}

export function carPreset(key: string | undefined): PresetDef {
  return findPreset(CAR_PRESETS, key, 'CITY');
}

/** 车内座位：附加环绕量与混响。 */
export interface SeatDef {
  key: string;
  label: string;
  surround: number;
  reverb: number;
}

const SEATS: SeatDef[] = [
  { key: 'DRIVER', label: '驾驶位', surround: 160, reverb: 0 },
  { key: 'PASSENGER', label: '副驾驶', surround: 160, reverb: 0 },
  { key: 'FRONT', label: '前排', surround: 280, reverb: 2 },
  { key: 'ALL', label: '全车', surround: 420, reverb: 3 }
];

export function carSeat(key: string | undefined): SeatDef {
  if (key !== undefined) {
    for (const item of SEATS) {
      if (item.key === key) {
        return item;
      }
    }
  }
  return SEATS[0];
}

/** 车内噪音档位：附加响度与低频补偿。 */
export interface NoiseDef {
  key: string;
  label: string;
  extraLoudnessMb: number;
  extraBass: number;
}

const NOISES: NoiseDef[] = [
  { key: 'QUIET', label: '安静', extraLoudnessMb: 0, extraBass: 0 },
  { key: 'CITY', label: '城市', extraLoudnessMb: 60, extraBass: 80 },
  { key: 'NOISY', label: '嘈杂 / 高速', extraLoudnessMb: 140, extraBass: 200 }
];

export function carNoise(key: string | undefined): NoiseDef {
  if (key !== undefined) {
    for (const item of NOISES) {
      if (item.key === key) {
        return item;
      }
    }
  }
  return NOISES[1];
}

/** EQ 合法范围与常量。 */
export const EQ_MIN_DB: number = -15;
export const EQ_MAX_DB: number = 15;
export const STRENGTH_MAX: number = 1000;
export const EQ_BANDS: number = 10;

/** "1,2,0,-3,..." → number[10]；格式不对返回 undefined（对齐 Kotlin parseEq）。 */
export function parseEq(text: string | undefined): number[] | undefined {
  if (text === undefined || text.trim().length === 0) {
    return undefined;
  }
  const parts: string[] = text.split(',');
  if (parts.length !== EQ_BANDS) {
    return undefined;
  }
  const values: number[] = [];
  for (const part of parts) {
    const value: number = Number.parseInt(part.trim(), 10);
    if (Number.isNaN(value) || value < EQ_MIN_DB || value > EQ_MAX_DB) {
      return undefined;
    }
    values.push(value);
  }
  return values;
}

/** number[] → "1,2,0,-3,..."，逐段 clamp 到 [-15,15]（对齐 Kotlin toEqString）。 */
export function toEqString(db: number[]): string {
  const parts: string[] = [];
  for (let i: number = 0; i < db.length; i++) {
    parts.push(`${clampDb(db[i])}`);
  }
  return parts.join(',');
}

function clampDb(value: number): number {
  return Math.max(EQ_MIN_DB, Math.min(EQ_MAX_DB, value));
}

/** 频谱扩展 boost：从 6kHz 起平滑抬升（对齐 Android effectiveEqDb 的 SPECTRAL_EXTEND）。 */
const SPECTRAL_BOOST: number[] = [0, 0, 0, 0, 0, 0, 1, 2, 2, 3];

/**
 * 实际生效的 10 段 EQ（dB）：手动曲线优先，其次按模式取预设；VIPER+频谱扩展再叠加 boost。
 * 输入为 model/SettingsState 的相关字段子集，返回固定长度 10 的数组。
 */
export function effectiveEqDb(
  modeKey: string,
  viperPresetKey: string,
  carPresetKey: string,
  customEq: string,
  viperModules: number
): number[] {
  const custom: number[] | undefined = parseEq(customEq);
  const mode: SoundMode = soundModeFrom(modeKey);
  let base: number[];
  if (custom !== undefined) {
    base = custom.slice();
  } else if (mode === SoundMode.VIPER) {
    base = viperPreset(viperPresetKey).eqDb.slice();
  } else if (mode === SoundMode.CAR) {
    base = carPreset(carPresetKey).eqDb.slice();
  } else {
    base = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
  }
  if (mode === SoundMode.VIPER && viperModuleEnabled(viperModules, VIPER_SPECTRAL_EXTEND)) {
    for (let i: number = 0; i < base.length; i++) {
      base[i] = clampDb(base[i] + (SPECTRAL_BOOST[i] ?? 0));
    }
  }
  return base;
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演，供 Q1 写 Hypium 用例参考）：
 * 1) parseEq("1,2,0,-3,4,5,6,7,8,9") → number[10] 原值；parseEq("1,2") → undefined。
 * 2) parseEq("16,0,0,0,0,0,0,0,0,0") → undefined（超范围）；parseEq("a,0,...") → undefined。
 * 3) toEqString([20,0,0,0,0,0,0,0,0,-20]) → "15,0,0,0,0,0,0,0,0,-15"（clamp）。
 * 4) 默认 viperModules=255，viperModuleEnabled(255, SPECTRAL_EXTEND)=true；viperModuleEnabled(0, x)=false。
 * 5) AC-FX-04：effectiveEqDb('VIPER','POP',...,'') 得 POP 曲线；改 customEq 后重进以同串还原，逐段一致。
 * 边界：空串/非法段/超范围/段数不足/未知 key 回落预设，均不抛异常。
 */
