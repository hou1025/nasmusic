// 职责：全量设置数据模型（SET-01~SET-10）。
// 字段逐项对齐 Android 端 core/Preferences.kt 的 SettingsState 与 core/AudioModels.kt 的 SoundEffectState。
// 音效项以字符串 key / int 位掩码保存（与安卓同口径），解析交由 core/EqCodec.ets。
// 持久化在 services/store/SettingsStore.ets（preferences + 迁移标记），本文件只定义纯数据。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 一次性迁移标记：与安卓 Preferences.Keys 的三个 EFFECT/FIXED/LYRIC_SOURCE 标记对应（SET-10）。 */
export interface MigrationFlags {
  /** 混响/频谱扩展纳入默认 viper 模块。 */
  effectEnhancedV348: boolean;
  /** 关闭封面取色，主题色固定。 */
  fixedThemeV349: boolean;
  /** 歌词源收敛到 SERVICE。 */
  lyricSourceSearchV387: boolean;
}

/**
 * 全量设置状态。默认值与安卓 SettingsState 构造函数逐项一致。
 * 注意：downloadFolder 默认 'NasMusic'，经 PathSanitizer 清洗后落盘。
 */
export interface SettingsState {
  darkMode: boolean;
  themePalette: string;
  themeMode: string;
  scheduleStartHour: number;
  scheduleEndHour: number;
  cacheLimitMb: number;
  restorePlayback: boolean;
  autoScanOnStart: boolean;
  lyricsOffsetMs: number;
  minDurationSec: number;
  /** 排除文件夹规则集合（用 string[] 承载，去重在写入方处理）。 */
  excludedFolders: string[];
  excludedMatchMode: string;
  lyricsSource: string;
  autoDownloadLyrics: boolean;
  artworkTint: boolean;
  playerColorSource: string;
  waterRipple: boolean;
  autoDownloadCover: boolean;
  downloadFolder: string;
  downloadTreeUri: string;
  // ===== 音效设置（FX-01~04）=====
  soundMode: string;
  viperPreset: string;
  carPreset: string;
  soundCustomEq: string;
  soundBass: number;
  soundClarity: number;
  soundSurround: number;
  soundReverb: number;
  soundLoudness: number;
  /** 蝰蛇子模块开关位掩码；255 = core/EqCodec ViperModules.DEFAULT（8 位全开）。 */
  viperModules: number;
  carSeat: string;
  carNoise: string;
  carDucking: boolean;
  carAutoEnable: boolean;
}

/** 默认设置：与安卓 SettingsState 默认值逐项对齐。 */
export function defaultSettingsState(): SettingsState {
  return {
    darkMode: false,
    themePalette: 'INDIGO',
    themeMode: 'SYSTEM',
    scheduleStartHour: 7,
    scheduleEndHour: 19,
    cacheLimitMb: 512,
    restorePlayback: true,
    autoScanOnStart: true,
    lyricsOffsetMs: 0,
    minDurationSec: 20,
    excludedFolders: [],
    excludedMatchMode: 'CONTAINS',
    lyricsSource: 'SERVICE',
    autoDownloadLyrics: true,
    artworkTint: false,
    playerColorSource: 'ARTWORK',
    waterRipple: true,
    autoDownloadCover: true,
    downloadFolder: 'NasMusic',
    downloadTreeUri: '',
    soundMode: 'OFF',
    viperPreset: 'POP',
    carPreset: 'CITY',
    soundCustomEq: '',
    soundBass: -1,
    soundClarity: -1,
    soundSurround: -1,
    soundReverb: -1,
    soundLoudness: -1,
    viperModules: 255,
    carSeat: 'DRIVER',
    carNoise: 'CITY',
    carDucking: true,
    carAutoEnable: true
  };
}

/** 默认迁移标记：三项均未执行（false）。 */
export function defaultMigrationFlags(): MigrationFlags {
  return { effectEnhancedV348: false, fixedThemeV349: false, lyricSourceSearchV387: false };
}

/** 定时时段合法性：保证 0 <= start < end <= 24（对齐安卓 setScheduleHours）。 */
export function clampScheduleHours(start: number, end: number): number[] {
  const s: number = Math.max(0, Math.min(23, start));
  const e: number = Math.max(s + 1, Math.min(24, end));
  return [s, e];
}
