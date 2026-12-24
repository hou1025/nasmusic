// 工程级 Hvigor 构建脚本（Stage 模型 / hvigor 5.7.0）。
// 必须使用 hvigor-ohos-plugin 内置的 appTasks 作为 system plugin，
// 否则 hvigor 会报 "Invalid exports, no system plugins were found in hvigorfile"。
// 自定义插件挂载点保留在 plugins 数组，目前未注入构建期逻辑。
import { appTasks } from '@ohos/hvigor-ohos-plugin';

export default {
  system: appTasks,
  plugins: []
};
