// 职责：路由表（UI-01~13、CAR-05 通知冷启动对齐）。
// 所有页面路径集中在此，避免字符串散落；main_pages.json 与本表保持一致。
// 通知/锁屏点击经 AVSession setSessionActivity 打开 EntryAbility → Index → 按参数跳 PlayerPage。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

export class Routes {
  static readonly INDEX: string = 'pages/Index';
  static readonly PLAYER: string = 'pages/PlayerPage';
  static readonly SEARCH: string = 'pages/SearchOverlay';
  static readonly SOUND_EFFECT: string = 'pages/SoundEffectPage';
  static readonly PLAYLIST: string = 'pages/PlaylistPage';
  static readonly DEDUPE: string = 'pages/DedupePage';
  static readonly SETTINGS: string = 'pages/SettingsPage';
  static readonly DOWNLOADS: string = 'pages/DownloadsPage';
  static readonly NAS_SOURCES: string = 'pages/NasSourcesPage';
  static readonly ABOUT: string = 'pages/AboutPage';
  static readonly SOURCE_SETTINGS: string = 'pages/SourceSettings';
}

/** 打开播放页的参数：通知冷启动时按此键跳转（CAR-05）。 */
export interface PlayerRouteParams {
  openPlayer: boolean;
}

export function playerParams(): PlayerRouteParams {
  return { openPlayer: true };
}
