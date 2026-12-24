// 职责：播放记忆持久化模型（PLAY-10/11/SET-05）。对齐 Android core/Preferences.kt SavedPlayback。
// 队列 id 逐行存 RDB 天然安全（PLAY-11）；本模型承载一次快照。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 播放记忆快照：ids 队列 + 索引 + 位置 + 循环/随机 + 当前曲目 id。 */
export interface SavedPlayback {
  ids: string[];
  index: number;
  positionMs: number;
  repeatMode: number;
  shuffle: boolean;
  /** 以 mediaId 定位当前曲目；队列被过滤规则删减后 index 不再可靠，必须反查 currentId。 */
  currentId: string;
}

export function emptySavedPlayback(): SavedPlayback {
  return { ids: [], index: 0, positionMs: 0, repeatMode: 0, shuffle: false, currentId: '' };
}

/**
 * 长度前缀序列化 ids（对齐安卓 Preferences.IDS_FORMAT_PREFIX，兼容含换行符 id）。
 * 格式：'nasmusic_ids_v1:' + 连续 '<字符数>:<id>' 片段。
 */
export function encodeIds(ids: string[]): string {
  let out: string = 'nasmusic_ids_v1:';
  for (const id of ids) {
    out += `${id.length}:${id}`;
  }
  return out;
}

/** 解析 ids：新格式按长度前缀还原；无标记/解析失败回退旧版 '\n' 拼接。 */
export function decodeIds(raw: string): string[] {
  const legacy = (): string[] => raw.split('\n').filter((s: string): boolean => s.length > 0);
  const prefix: string = 'nasmusic_ids_v1:';
  if (!raw.startsWith(prefix)) {
    return legacy();
  }
  const body: string = raw.substring(prefix.length);
  const result: string[] = [];
  let cursor: number = 0;
  while (cursor < body.length) {
    const colon: number = body.indexOf(':', cursor);
    if (colon < 0) {
      return legacy();
    }
    const len: number = Number.parseInt(body.substring(cursor, colon), 10);
    if (Number.isNaN(len) || len < 0) {
      return legacy();
    }
    const start: number = colon + 1;
    if (start + len > body.length) {
      return legacy();
    }
    result.push(body.substring(start, start + len));
    cursor = start + len;
  }
  return result;
}

/*
 * 纯函数自测示例：
 * 1) encodeIds(['a\nb','x']) → 'nasmusic_ids_v1:3:a\nb1:x'；decodeIds 还原含换行 id 不损坏。
 * 2) decodeIds('a\nb\nc') → ['a','b','c']（旧格式兼容）。
 * 3) decodeIds('nasmusic_ids_v1:坏数据') → legacy() 兜底，不抛异常。
 */
