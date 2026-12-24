// 职责：全量设置的 preferences 持久化 + 一次性迁移标记（SET-10，覆盖 SET-01~08）。
// 字段对齐 Android core/Preferences.kt SettingsStore 与 model/SettingsState.ets。
// 关键约束（CC-02 第二节 / 安卓 BUG-01 教训）：每次写入后必须 await flush() 才算落盘完成，
// 绝不依赖“异步协程在作用域释放前自动完成”——本实现所有 setXxx 均为 await 到 flush 的 Promise。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；preferences 接口按 API 12 标准写法）。

import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import {
  SettingsState, MigrationFlags, defaultSettingsState, defaultMigrationFlags, clampScheduleHours
} from '../../model/SettingsState';
import { sanitizeFolder } from '../../core/PathSanitizer';
import { prefString, prefNumber, prefBoolean } from './PrefsValue';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'SettingsStore';
const STORE_NAME: string = 'nasmusic_settings';

/** preferences key 常量：与 Android Preferences.Keys 同名字符串，便于双端对账。 */
const K_DARK_MODE: string = 'dark_mode';
const K_THEME_PALETTE: string = 'theme_palette';
const K_THEME_MODE: string = 'theme_mode';
const K_SCHEDULE_START: string = 'schedule_start_hour';
const K_SCHEDULE_END: string = 'schedule_end_hour';
const K_CACHE_LIMIT_MB: string = 'cache_limit_mb';
const K_RESTORE_PLAYBACK: string = 'restore_playback';
const K_AUTO_SCAN: string = 'auto_scan';
const K_LYRICS_OFFSET: string = 'lyrics_offset_ms';
const K_MIN_DURATION_SEC: string = 'min_duration_sec';
const K_EXCLUDED_FOLDERS: string = 'excluded_folders';
const K_EXCLUDED_MATCH_MODE: string = 'excluded_match_mode';
const K_LYRICS_SOURCE: string = 'lyrics_source';
const K_AUTO_LYRICS: string = 'auto_download_lyrics';
const K_ARTWORK_TINT: string = 'artwork_tint';
const K_PLAYER_COLOR_SOURCE: string = 'player_color_source';
const K_WATER_RIPPLE: string = 'water_ripple';
const K_AUTO_COVER: string = 'auto_download_cover';
const K_DOWNLOAD_FOLDER: string = 'download_folder';
const K_DOWNLOAD_TREE_URI: string = 'download_tree_uri';
const K_SOUND_MODE: string = 'sound_mode';
const K_VIPER_PRESET: string = 'viper_preset';
const K_CAR_PRESET: string = 'car_preset';
const K_SOUND_CUSTOM_EQ: string = 'sound_custom_eq';
const K_SOUND_BASS: string = 'sound_bass';
const K_SOUND_CLARITY: string = 'sound_clarity';
const K_SOUND_SURROUND: string = 'sound_surround';
const K_SOUND_REVERB: string = 'sound_reverb';
const K_SOUND_LOUDNESS: string = 'sound_loudness';
const K_VIPER_MODULES: string = 'viper_modules';
const K_CAR_SEAT: string = 'car_seat';
const K_CAR_NOISE: string = 'car_noise';
const K_CAR_DUCKING: string = 'car_ducking';
const K_CAR_AUTO_ENABLE: string = 'car_auto_enable';
// 迁移标记。
const K_EFFECT_ENHANCED_V348: string = 'effect_enhanced_v348';
const K_FIXED_THEME_V349: string = 'fixed_theme_v349';
const K_LYRIC_SOURCE_SEARCH_V387: string = 'lyric_source_search_v387';

/** 歌词源归一化：对齐 Android SearchSourceLyricAddress.normalizeSourceKey。 */
function normalizeLyricsSource(value: string | undefined): string {
  if (value === undefined || value.length === 0) {
    return 'SERVICE';
  }
  const upper: string = value.toUpperCase();
  if (upper === 'LRCLIB' || upper === 'NETEASE') {
    return upper;
  }
  return 'SERVICE';
}

/** 把 JSON 字符串还原为 string[]；非法回落空数组。 */
function parseStringArray(text: string): string[] {
  try {
    const parsed: string[] = JSON.parse(text) as string[];
    return parsed;
  } catch (error) {
    return [];
  }
}

export class SettingsStore {
  private store: preferences.Preferences | undefined = undefined;
  private context: common.Context | undefined = undefined;
  private migrated: boolean = false;

  attachContext(context: common.Context): void {
    this.context = context;
  }

  private requireContext(): common.Context {
    if (this.context === undefined) {
      throw new Error('SettingsStore 尚未绑定 Context');
    }
    return this.context;
  }

  private async getStore(): Promise<preferences.Preferences> {
    if (this.store !== undefined) {
      return this.store;
    }
    this.store = await preferences.getPreferences(this.requireContext(), STORE_NAME);
    return this.store;
  }

  /**
   * 一次性迁移（SET-10）：三项标记与 Android 一致——补齐新默认模块、关闭封面取色、
   * 歌词源收敛到 SERVICE。只执行一次，之后尊重用户的显式选择。
   * 所有写入 await flush()，确保迁移结果真正落盘。
   */
  async migrate(): Promise<void> {
    if (this.migrated) {
      return;
    }
    const store: preferences.Preferences = await this.getStore();
    let changed: boolean = false;
    if (!(await prefBoolean(store, K_EFFECT_ENHANCED_V348, false))) {
      await store.put(K_VIPER_MODULES, 255);
      await store.put(K_EFFECT_ENHANCED_V348, true);
      changed = true;
    }
    if (!(await prefBoolean(store, K_FIXED_THEME_V349, false))) {
      await store.put(K_ARTWORK_TINT, false);
      await store.put(K_FIXED_THEME_V349, true);
      changed = true;
    }
    if (!(await prefBoolean(store, K_LYRIC_SOURCE_SEARCH_V387, false))) {
      const old: string = await prefString(store, K_LYRICS_SOURCE, 'SERVICE');
      await store.put(K_LYRICS_SOURCE, normalizeLyricsSource(old));
      await store.put(K_LYRIC_SOURCE_SEARCH_V387, true);
      changed = true;
    }
    if (changed) {
      await store.flush();
    }
    this.migrated = true;
  }

  /** 读取全量设置：逐字段带默认值，缺省回落 defaultSettingsState()。 */
  async load(): Promise<SettingsState> {
    await this.migrate();
    const store: preferences.Preferences = await this.getStore();
    const d: SettingsState = defaultSettingsState();
    const themeModeDefault: string = (await prefBoolean(store, K_DARK_MODE, false)) ? 'DARK' : d.themeMode;
    const out: SettingsState = {
      darkMode: await prefBoolean(store, K_DARK_MODE, d.darkMode),
      themePalette: await prefString(store, K_THEME_PALETTE, d.themePalette),
      themeMode: await prefString(store, K_THEME_MODE, themeModeDefault),
      scheduleStartHour: await prefNumber(store, K_SCHEDULE_START, d.scheduleStartHour),
      scheduleEndHour: await prefNumber(store, K_SCHEDULE_END, d.scheduleEndHour),
      cacheLimitMb: await prefNumber(store, K_CACHE_LIMIT_MB, d.cacheLimitMb),
      restorePlayback: await prefBoolean(store, K_RESTORE_PLAYBACK, d.restorePlayback),
      autoScanOnStart: await prefBoolean(store, K_AUTO_SCAN, d.autoScanOnStart),
      lyricsOffsetMs: await prefNumber(store, K_LYRICS_OFFSET, d.lyricsOffsetMs),
      minDurationSec: await prefNumber(store, K_MIN_DURATION_SEC, d.minDurationSec),
      excludedFolders: parseStringArray(await prefString(store, K_EXCLUDED_FOLDERS, '[]')),
      excludedMatchMode: await prefString(store, K_EXCLUDED_MATCH_MODE, d.excludedMatchMode),
      lyricsSource: normalizeLyricsSource(await prefString(store, K_LYRICS_SOURCE, d.lyricsSource)),
      autoDownloadLyrics: await prefBoolean(store, K_AUTO_LYRICS, d.autoDownloadLyrics),
      artworkTint: await prefBoolean(store, K_ARTWORK_TINT, d.artworkTint),
      playerColorSource: await prefString(store, K_PLAYER_COLOR_SOURCE, d.playerColorSource),
      waterRipple: await prefBoolean(store, K_WATER_RIPPLE, d.waterRipple),
      autoDownloadCover: await prefBoolean(store, K_AUTO_COVER, d.autoDownloadCover),
      downloadFolder: sanitizeFolder(await prefString(store, K_DOWNLOAD_FOLDER, d.downloadFolder)),
      downloadTreeUri: await prefString(store, K_DOWNLOAD_TREE_URI, d.downloadTreeUri),
      soundMode: await prefString(store, K_SOUND_MODE, d.soundMode),
      viperPreset: await prefString(store, K_VIPER_PRESET, d.viperPreset),
      carPreset: await prefString(store, K_CAR_PRESET, d.carPreset),
      soundCustomEq: await prefString(store, K_SOUND_CUSTOM_EQ, d.soundCustomEq),
      soundBass: await prefNumber(store, K_SOUND_BASS, d.soundBass),
      soundClarity: await prefNumber(store, K_SOUND_CLARITY, d.soundClarity),
      soundSurround: await prefNumber(store, K_SOUND_SURROUND, d.soundSurround),
      soundReverb: await prefNumber(store, K_SOUND_REVERB, d.soundReverb),
      soundLoudness: await prefNumber(store, K_SOUND_LOUDNESS, d.soundLoudness),
      viperModules: await prefNumber(store, K_VIPER_MODULES, d.viperModules),
      carSeat: await prefString(store, K_CAR_SEAT, d.carSeat),
      carNoise: await prefString(store, K_CAR_NOISE, d.carNoise),
      carDucking: await prefBoolean(store, K_CAR_DUCKING, d.carDucking),
      carAutoEnable: await prefBoolean(store, K_CAR_AUTO_ENABLE, d.carAutoEnable)
    };
    return out;
  }

  /** 读取迁移标记快照（供诊断/关于页展示）。 */
  async loadMigrationFlags(): Promise<MigrationFlags> {
    const store: preferences.Preferences = await this.getStore();
    const flags: MigrationFlags = defaultMigrationFlags();
    flags.effectEnhancedV348 = await prefBoolean(store, K_EFFECT_ENHANCED_V348, false);
    flags.fixedThemeV349 = await prefBoolean(store, K_FIXED_THEME_V349, false);
    flags.lyricSourceSearchV387 = await prefBoolean(store, K_LYRIC_SOURCE_SEARCH_V387, false);
    return flags;
  }

  /** 全量保存：先 put 所有字段，再一次 flush；返回时已全部落盘（避免 BUG-01 覆辙）。 */
  async saveAll(state: SettingsState): Promise<void> {
    const store: preferences.Preferences = await this.getStore();
    await store.put(K_DARK_MODE, state.darkMode);
    await store.put(K_THEME_PALETTE, state.themePalette);
    await store.put(K_THEME_MODE, state.themeMode);
    await store.put(K_SCHEDULE_START, state.scheduleStartHour);
    await store.put(K_SCHEDULE_END, state.scheduleEndHour);
    await store.put(K_CACHE_LIMIT_MB, state.cacheLimitMb);
    await store.put(K_RESTORE_PLAYBACK, state.restorePlayback);
    await store.put(K_AUTO_SCAN, state.autoScanOnStart);
    await store.put(K_LYRICS_OFFSET, state.lyricsOffsetMs);
    await store.put(K_MIN_DURATION_SEC, state.minDurationSec);
    await store.put(K_EXCLUDED_FOLDERS, JSON.stringify(state.excludedFolders));
    await store.put(K_EXCLUDED_MATCH_MODE, state.excludedMatchMode);
    await store.put(K_LYRICS_SOURCE, normalizeLyricsSource(state.lyricsSource));
    await store.put(K_AUTO_LYRICS, state.autoDownloadLyrics);
    await store.put(K_ARTWORK_TINT, state.artworkTint);
    await store.put(K_PLAYER_COLOR_SOURCE, state.playerColorSource === 'THEME' ? 'THEME' : 'ARTWORK');
    await store.put(K_WATER_RIPPLE, state.waterRipple);
    await store.put(K_AUTO_COVER, state.autoDownloadCover);
    await store.put(K_DOWNLOAD_FOLDER, sanitizeFolder(state.downloadFolder));
    await store.put(K_DOWNLOAD_TREE_URI, state.downloadTreeUri.trim());
    await store.put(K_SOUND_MODE, state.soundMode);
    await store.put(K_VIPER_PRESET, state.viperPreset);
    await store.put(K_CAR_PRESET, state.carPreset);
    await store.put(K_SOUND_CUSTOM_EQ, state.soundCustomEq);
    await store.put(K_SOUND_BASS, state.soundBass);
    await store.put(K_SOUND_CLARITY, state.soundClarity);
    await store.put(K_SOUND_SURROUND, state.soundSurround);
    await store.put(K_SOUND_REVERB, state.soundReverb);
    await store.put(K_SOUND_LOUDNESS, state.soundLoudness);
    await store.put(K_VIPER_MODULES, state.viperModules);
    await store.put(K_CAR_SEAT, state.carSeat);
    await store.put(K_CAR_NOISE, state.carNoise);
    await store.put(K_CAR_DUCKING, state.carDucking);
    await store.put(K_CAR_AUTO_ENABLE, state.carAutoEnable);
    await store.flush();
  }

  /** 单字段更新并立即落盘（UI intent 常用）。 */
  async setString(key: string, value: string): Promise<void> {
    const store: preferences.Preferences = await this.getStore();
    await store.put(key, value);
    await store.flush();
  }

  async setBoolean(key: string, value: boolean): Promise<void> {
    const store: preferences.Preferences = await this.getStore();
    await store.put(key, value);
    await store.flush();
  }

  async setNumber(key: string, value: number): Promise<void> {
    const store: preferences.Preferences = await this.getStore();
    await store.put(key, value);
    await store.flush();
  }

  /** 定时时段：clamp 到 0<=start<end<=24 后落盘。 */
  async setScheduleHours(start: number, end: number): Promise<void> {
    const hours: number[] = clampScheduleHours(start, end);
    const store: preferences.Preferences = await this.getStore();
    await store.put(K_SCHEDULE_START, hours[0]);
    await store.put(K_SCHEDULE_END, hours[1]);
    await store.flush();
  }

  /** 排除文件夹：新增规则（去重），落盘。 */
  async addExcludedFolder(rule: string): Promise<void> {
    const clean: string = rule.trim();
    if (clean.length === 0) {
      return;
    }
    const store: preferences.Preferences = await this.getStore();
    const rules: string[] = parseStringArray(await prefString(store, K_EXCLUDED_FOLDERS, '[]'));
    if (rules.indexOf(clean) < 0) {
      rules.push(clean);
    }
    await store.put(K_EXCLUDED_FOLDERS, JSON.stringify(rules));
    await store.flush();
  }

  /** 排除文件夹：移除规则，落盘。 */
  async removeExcludedFolder(rule: string): Promise<void> {
    const store: preferences.Preferences = await this.getStore();
    const rules: string[] = parseStringArray(await prefString(store, K_EXCLUDED_FOLDERS, '[]'));
    const kept: string[] = rules.filter((s: string): boolean => s !== rule);
    await store.put(K_EXCLUDED_FOLDERS, JSON.stringify(kept));
    await store.flush();
  }

  /** 恢复音效全部参数为默认（直通）。 */
  async resetSoundEffect(): Promise<void> {
    const store: preferences.Preferences = await this.getStore();
    const d: SettingsState = defaultSettingsState();
    await store.put(K_SOUND_MODE, d.soundMode);
    await store.put(K_VIPER_PRESET, d.viperPreset);
    await store.put(K_CAR_PRESET, d.carPreset);
    await store.put(K_SOUND_CUSTOM_EQ, d.soundCustomEq);
    await store.put(K_SOUND_BASS, d.soundBass);
    await store.put(K_SOUND_CLARITY, d.soundClarity);
    await store.put(K_SOUND_SURROUND, d.soundSurround);
    await store.put(K_SOUND_REVERB, d.soundReverb);
    await store.put(K_SOUND_LOUDNESS, d.soundLoudness);
    await store.put(K_VIPER_MODULES, d.viperModules);
    await store.put(K_CAR_SEAT, d.carSeat);
    await store.put(K_CAR_NOISE, d.carNoise);
    await store.put(K_CAR_DUCKING, d.carDucking);
    await store.put(K_CAR_AUTO_ENABLE, d.carAutoEnable);
    await store.flush();
  }
}

/** 全局单例，由 EntryAbility.onCreate 注入 Context。 */
export const settingsStore: SettingsStore = new SettingsStore();
