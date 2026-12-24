// 职责：PRD 6.2「通用状态定义（逐页适用）」的状态模型与纯函数判定（XC-03 单一事实源）。
// 六态：空态 / 加载 / 失败 / 无网 / 权限被拒 / 返回键；本文件覆盖前五态的可判定口径，
// 返回键态由表单页 onBackPress 与主 Tab 页 onBackPress 的二次确认实现（pages/ 层）。
// 关键口径（BUG-20261221-112）：
//   1) 无网时若已有缓存内容，状态为 OFFLINE 而非 EMPTY/FAILED，且 shouldKeepCached()=true，
//      页面必须继续渲染已缓存列表，只禁用在线操作并展示"网络不可用"提示；
//   2) 权限被拒走 PERMISSION_DENIED，提供"去设置"引导，不反复弹系统权限框；
//   3) 失败态文案统一来自 ErrorMapper，且提供重试入口，不静默失败。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { messageFor, ErrorCodes } from '../services/ErrorMapper';

/** 逐页页面的五类可视状态；CONTENT 为正常内容态。 */
export enum PageState {
  CONTENT = 0,
  EMPTY = 1,
  LOADING = 2,
  FAILED = 3,
  OFFLINE = 4,
  PERMISSION_DENIED = 5
}

/** 状态判定的输入快照（纯数据，无 IO，便于 Hypium 直接断言）。 */
export interface PageStateInput {
  loading: boolean;
  errorCode: string;
  hasData: boolean;
  permissionDenied: boolean;
  online: boolean;
  /** 该页面的内容是否依赖网络（无网且无缓存时按 FAILED/OFFLINE 呈现）。 */
  networkDependent: boolean;
}

/** 状态视图数据：文案、按钮文案与"是否保留已缓存内容"标记。 */
export interface PageStateView {
  state: PageState;
  message: string;
  retryLabel: string;
  actionLabel: string;
  cachedCount: number;
}

export function defaultPageStateInput(): PageStateInput {
  return {
    loading: false,
    errorCode: '',
    hasData: false,
    permissionDenied: false,
    online: true,
    networkDependent: false
  };
}

/**
 * 六态优先级：权限被拒 > 加载 > 失败 > 无网 > 空态 > 内容。
 * 无网且已有数据时返回 OFFLINE（不是 EMPTY），配合 shouldKeepCached 保留已缓存内容。
 */
export function resolvePageState(input: PageStateInput): PageState {
  if (input.permissionDenied) {
    return PageState.PERMISSION_DENIED;
  }
  if (input.loading) {
    return PageState.LOADING;
  }
  if (input.errorCode.length > 0) {
    return PageState.FAILED;
  }
  if (!input.online && input.networkDependent) {
    return PageState.OFFLINE;
  }
  if (!input.hasData) {
    return PageState.EMPTY;
  }
  return PageState.CONTENT;
}

/**
 * 无网态是否保留已缓存内容：只要本地已有数据就保留（PRD 6.2「已缓存内容仍可展示」）。
 * 页面据此不清空 @Local 列表、不置骨架屏，只在列表顶部挂提示条。
 */
export function shouldKeepCached(state: PageState, hasData: boolean): boolean {
  return state === PageState.OFFLINE && hasData;
}

/** 在线操作（在线搜索/在线音源扫描/在线点播）是否被禁用（PRD 6.2「在线操作禁用并提示」）。 */
export function allowOnlineAction(state: PageState): boolean {
  return state !== PageState.OFFLINE && state !== PageState.PERMISSION_DENIED;
}

/** 状态 → 统一中文文案；失败态用 ErrorMapper 的错误码文案，其余用固定中文提示。 */
export function stateMessage(state: PageState, errorCode: string, cachedCount: number): string {
  switch (state) {
    case PageState.EMPTY:
      return '暂无内容';
    case PageState.LOADING:
      return '加载中…';
    case PageState.FAILED:
      return errorCode.length > 0 ? messageFor(errorCode) : messageFor(ErrorCodes.UNKNOWN);
    case PageState.OFFLINE:
      return cachedCount > 0
        ? `网络不可用，已展示缓存内容 ${cachedCount} 项；在线操作已禁用`
        : messageFor(ErrorCodes.NET_OFFLINE);
    case PageState.PERMISSION_DENIED:
      return messageFor(ErrorCodes.PERM_READ_MEDIA);
    default:
      return '';
  }
}

/** 状态视图装配，供 components/StatePlaceholder.ets 与各页面统一渲染。 */
export function stateView(state: PageState, errorCode: string, cachedCount: number,
  emptyGuide: string = ''): PageStateView {
  let message: string = stateMessage(state, errorCode, cachedCount);
  let actionLabel: string = '';
  let retryLabel: string = '';
  if (state === PageState.EMPTY && emptyGuide.length > 0) {
    message = emptyGuide;
  }
  if (state === PageState.FAILED || (state === PageState.OFFLINE && cachedCount === 0)) {
    retryLabel = '重试';
  }
  if (state === PageState.PERMISSION_DENIED) {
    actionLabel = '去设置';
  }
  return { state: state, message: message, retryLabel: retryLabel, actionLabel: actionLabel,
    cachedCount: cachedCount };
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演；供 Q1 的 XC-03 Hypium 用例参考）：
 * 1) resolvePageState({loading:false,errorCode:'',hasData:true,permissionDenied:false,
 *      online:false,networkDependent:true}) → PageState.OFFLINE；
 *    shouldKeepCached(OFFLINE,true) → true；allowOnlineAction(OFFLINE) → false；
 *    stateMessage(OFFLINE,'',12) → '网络不可用，已展示缓存内容 12 项；在线操作已禁用'。
 *    （BUG-20261221-112 缺失的「无网保留已缓存」证据）
 * 2) resolvePageState(...hasData:false,online:false,networkDependent:false) → EMPTY，
 *    stateView(EMPTY,'',0,'去添加音源') 给出引导按钮文案，不展示骨架残留。
 * 3) resolvePageState(...errorCode:'E-NET-003',hasData:true) → FAILED，
 *    stateView 给出 messageFor('E-NET-003') 中文文案 + '重试'。
 * 4) resolvePageState(...permissionDenied:true) → PERMISSION_DENIED，
 *    stateView 给出 '去设置'，且不触发 requestPermissionsFromUser 二次弹框。
 * 5) resolvePageState(...loading:true) → LOADING；超过阈值无响应由页面置 errorCode 转 FAILED。
 */
