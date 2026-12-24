// 模块级 Hvigor 构建脚本（Stage 模型 / hvigor 5.7.0）。
// 使用 hvigor-ohos-plugin 内置的 hapTasks，不注入自定义构建逻辑。
import { hapTasks } from '@ohos/hvigor-ohos-plugin';

export default {
  system: hapTasks,
  plugins: []
};
