// 职责：最短时长过滤 + 排除文件夹 CONTAINS/EXACT（SRC-09/SRC-10）。
// 逐行移植 Android 端 core/LibraryFilter.kt 的 FolderMatchMode / LibraryFilterState /
// normalizeFolder / isExcludedFolder / Song.isAllowedBy。
// 纯函数、无 IO；扫描器（后续批次）与 UI 查询共用同一判定，避免“库里有但不显示”。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { Song } from '../model/Song';

/** 排除规则匹配方式：EXACT 只匹配完整路径/子目录，CONTAINS 允许路径片段命中。 */
export enum FolderMatchMode {
  EXACT = 'EXACT',
  CONTAINS = 'CONTAINS'
}

/** 音乐库过滤规则。 */
export interface LibraryFilterState {
  /** 低于该秒数的音频不收入曲库，0 表示不限制。 */
  minDurationSec: number;
  /** 被排除的文件夹路径片段。 */
  excludedFolders: string[];
  matchMode: FolderMatchMode;
}

export function defaultLibraryFilter(): LibraryFilterState {
  return { minDurationSec: 20, excludedFolders: [], matchMode: FolderMatchMode.CONTAINS };
}

export function matchModeFrom(value: string): FolderMatchMode {
  return value === 'EXACT' ? FolderMatchMode.EXACT : FolderMatchMode.CONTAINS;
}

/** 统一斜杠、去首尾分隔符、忽略大小写，便于跨平台匹配。 */
export function normalizeFolder(value: string): string {
  return value.trim().replace(/\\/g, '/').replace(/^\/+|\/+$/g, '').toLowerCase();
}

/**
 * 路径排除判定。CONTAINS 命中完整路径/子目录/任意片段；
 * EXACT 只命中完整路径或其子目录，避免“专辑名恰好含 Excluded 字样”被误伤。
 */
export function isExcludedFolder(folder: string, rules: string[], mode: FolderMatchMode): boolean {
  if (rules.length === 0) {
    return false;
  }
  const path: string = normalizeFolder(folder);
  if (path.length === 0) {
    return false;
  }
  for (const raw of rules) {
    const rule: string = normalizeFolder(raw);
    if (rule.length === 0) {
      continue;
    }
    if (mode === FolderMatchMode.EXACT) {
      if (path === rule || path.startsWith(`${rule}/`)) {
        return true;
      }
    } else {
      if (path === rule || path.startsWith(`${rule}/`) || path.includes(rule)) {
        return true;
      }
    }
  }
  return false;
}

/**
 * 单曲是否允许入曲库。durationMs==0 表示元数据缺失，保守保留，避免误删无法识别时长的文件。
 */
export function isAllowedBy(song: Song, filter: LibraryFilterState): boolean {
  const thresholdMs: number = Math.max(0, filter.minDurationSec) * 1000;
  if (thresholdMs > 0 && song.durationMs > 0 && song.durationMs < thresholdMs) {
    return false;
  }
  return !isExcludedFolder(song.folder, filter.excludedFolders, filter.matchMode);
}

/** 批量过滤（供扫描器一次性筛掉不合规曲目）。 */
export function filterAllowed(songs: Song[], filter: LibraryFilterState): Song[] {
  return songs.filter((s: Song): boolean => isAllowedBy(s, filter));
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演，供 Q1 写 Hypium 用例参考）：
 * 1) AC-SRC-09：minDurationSec=30，durationMs=20000 → isAllowedBy=false；durationMs=0 → true（缺失保守保留）。
 * 2) AC-SRC-10：rule="ringtones"、CONTAINS，folder="/ringtones/a" → isExcludedFolder=true。
 * 3) EXACT 误伤防护：rule="Ex"、EXACT，folder="/new/Explicit/a" → false；CONTAINS → true。
 * 4) normalizeFolder("\\Music\\Rock\\") → "music/rock"（统一斜杠、去首尾）。
 * 5) 空 rules / 空 folder → 不排除；空字符串规则被忽略。
 * 6) filterAllowed 批量不改动入参数组顺序，仅返回合规子集。
 */
