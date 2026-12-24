// 职责：preferences.get 的强类型读取适配层。
// API 12 的 Preferences.get(key, defValue) 返回联合类型 preferences.ValueType，
// ArkTS 严格静态类型不允许把该联合直接赋给 string / number / boolean 字段，
// 故统一在此做 typeof 收窄（不改变存储语义，类型不符时回落调用方给出的默认值）。

import { preferences } from '@kit.ArkData';

/** 读取字符串型偏好；实际存储类型不符时回落 defValue。 */
export async function prefString(
  store: preferences.Preferences, key: string, defValue: string
): Promise<string> {
  const value: preferences.ValueType = await store.get(key, defValue);
  return typeof value === 'string' ? value : defValue;
}

/** 读取数值型偏好；实际存储类型不符时回落 defValue。 */
export async function prefNumber(
  store: preferences.Preferences, key: string, defValue: number
): Promise<number> {
  const value: preferences.ValueType = await store.get(key, defValue);
  return typeof value === 'number' ? value : defValue;
}

/** 读取布尔型偏好；实际存储类型不符时回落 defValue。 */
export async function prefBoolean(
  store: preferences.Preferences, key: string, defValue: boolean
): Promise<boolean> {
  const value: preferences.ValueType = await store.get(key, defValue);
  return typeof value === 'boolean' ? value : defValue;
}
