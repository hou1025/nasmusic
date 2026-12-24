# UI 视觉回归走查清单（预备版）

> 用途：等 android-developer 完成「修复三项UI反馈（抽屉全屏+返回箭头+顶栏纯文字）」后，立即按本清单执行。
> 执行人：测试工程师 严过关 ｜ 不改代码。
> 环境：emulator-5554（1080×2400，density 420），adb 命令前加 `MSYS_NO_PATHCONV=1`。
> 当前状态（2026-12-20 18:37）：任务 #24 进行中；模拟器进程已退出 / adb offline；本机已有 `NasMusic-v2.3.94.apk`（18:19 构建），但 `PlayerScreen.kt` 18:37 仍有改动，故 v2.3.94 不是最终验证包。**须等工程师回传确认已重装后再走查。**

## 一、执行前置检查（每次走查前）

1. `MSYS_NO_PATHCONV=1 adb devices -l` → 状态须为 `device` 而非 `offline`。
2. `MSYS_NO_PATHCONV=1 adb shell dumpsys package com.nasmusic.player | grep versionName` → 记录被测版本号，写入报告。
3. `MSYS_NO_PATHCONV=1 adb shell settings put system accelerometer_rotation 0` + `user_rotation 0` → 锁定竖屏。
4. `MSYS_NO_PATHCONV=1 adb shell wm density` → 记录原始 density（预期 420），结束时必须恢复。
5. 冷启动：`adb shell am force-stop com.nasmusic.player` → `monkey -p ... LAUNCHER 1` → 等 3 秒。
6. 每页统一采集：截图 `adb exec-out screencap -p > 项目根目录/qa_reg_<编号>.png` + `adb shell "uiautomator dump /sdcard/qa_<编号>.xml; cat /sdcard/qa_<编号>.xml"`。

## 二、走查用例

### 组 A：文字截断（顶栏 + 5 图标行 + 长文本）

| 编号 | 操作 | 截图 | 必须核对的 bounds 证据 | 通过标准 |
|---|---|---|---|---|
| A1 | 冷启动竖屏播放页 | qa_reg_A1.png | 顶栏三个功能键文字节点 text 与 bounds | 文字节点 `text` 完整等于预期（音源/音效/设置等），`bounds` 宽高 ≥ 字体所需；不得只显示「设」「音」单字；不得出现 `ellipsize` 后缺失 |
| A2 | 播放页 5 图标行 | qa_reg_A2.png | 5 个文字节点 text 与 bounds | 5 个标签完整（含「离线缓存」四字，不得截成「离线缓」或「缓存」）；文字 bounds 在各自 48dp 容器内 |
| A3 | 长歌名/歌手歌曲 | qa_reg_A3.png | 歌名 TextView bounds + 是否单行 | 长文本以 `…` 省略，**不得硬切半个字**；不溢出父容器；不顶到相邻控件 |
| A4 | 顶栏三态切换器 | qa_reg_A4.png | 三态文字 bounds | 三态文字完整、互不相压，选态高亮在文字范围内 |

**判定方法**：dump 中 `text="设"` 这类缺字即 FAIL；`text="设置"` 且 bounds 右边界 ≤ 父容器右边界即 PASS。截图目视交叉确认。

### 组 B：页面全屏（音源/音效/设置三个入口）

| 编号 | 操作 | 截图 | 必须核对的 bounds 证据 | 通过标准 |
|---|---|---|---|---|
| B1 | 顶栏点「音源」 | qa_reg_B1.png | 页面根容器 bounds、底部边缘 y 值 | 页面内容延展到屏幕底部（或仅留系统导航栏），**不得出现 86% 半屏 + 底部大片留白** |
| B2 | 顶栏点「音效」 | qa_reg_B2.png | 同上 | 同上 |
| B3 | 顶栏点「设置」 | qa_reg_B3.png | 同上 | 同上 |
| B4 | 各页滚动到底 | qa_reg_B4.png | 最后一项 bounds | 最后一项可见且可点，不被裁在屏幕外；无「滚到底还有空白」 |

**判定方法**：截图量底部留白高度；dump 中最大 y 坐标应接近屏幕高度减去导航栏（约 2274px，1080×2400 density 420）。若最后一个可见节点 y < 2000 且下方无内容 → 半屏 FAIL。

### 组 C：返回按钮

| 编号 | 操作 | 截图 | 必须核对的 bounds 证据 | 通过标准 |
|---|---|---|---|---|
| C1 | 进入任一全屏页后看顶部 | qa_reg_C1.png | 返回箭头 bounds + 标题 bounds | 返回箭头紧贴标题左侧，两者垂直中心对齐；**箭头所在行高度不超过普通标题行**（不得独占一大行空白） |
| C2 | 点返回箭头 | qa_reg_C2.png | 点击后页面节点 | 一步返回播放页；不出现无人响应的死按钮 |
| C3 | 系统返回键 | qa_reg_C3.png | 同上 | 同样返回，行为与箭头一致 |

### 组 D：空间布局

| 编号 | 操作 | 截图 | 通过标准 |
|---|---|---|---|
| D1 | 播放页默认态 | qa_reg_D1.png | Hero（唱片/歌词）填满中上部；无大片空白带；底部播控 5 键完整在可视区，不被挤出 |
| D2 | 长文本歌曲播放页 | qa_reg_D2.png | 歌名变长时 Hero 不被撑出屏幕，播控仍可见 |
| D3 | 分屏/自由窗口（如可模拟） | qa_reg_D3.png | 封面按窗口高度计算，歌词不被挤出 `[需真机]` |

### 组 E：窄屏 320dp

1. `adb shell wm density 337`（1080/337 ≈ 320dp）→ 等 2 秒。
2. 重跑 A1/A2/B1/B3/C1/D1，截图命名 `qa_reg_E_*.png`。
3. 判据同上：文字完整、无溢出、无半屏、返回箭头不占大行。
4. **结束必须** `adb shell wm density 420`（或 `wm density reset`），并在报告中写明已恢复。

### 组 F：横屏零改动（硬约束）

1. `adb shell settings put system user_rotation 1` → 等 2 秒。
2. 截图 `qa_reg_F1.png` + dump；确认横屏主界面仍为 discover 双栏/列表 + 迷你播放器，未出现竖屏新组件错位。
3. 竖屏回到 `user_rotation 0`；恢复 `accelerometer_rotation 0`。

## 三、问题记录模板

每条问题按以下格式写入报告：
- 编号 / 严重度（阻断/严重/中/低/建议）
- 截图路径
- 用户场景
- 复现步骤
- bounds 证据（贴 dump 中原始节点行）
- 影响
- 改进建议（具体到哪个控件/文案/约束）

## 四、最终必答问题

报告开头必须明确回答：**「本次改动是否还有文字截断 / 半屏 / 遮挡问题？」**
答案只能是三选一：是（逐条列出）/ 否（附通过项证据）/ 部分（说明哪几项通过、哪几项未通过）。

## 五、当前阻塞

- emulator-5554 进程已退出，adb 显示 offline；`Get-Process` 未见 emulator/qemu 进程。
- 任务 #24（android-developer 修复）仍 in_progress。
- 因此本轮**尚未执行任何走查**，不产出任何「已通过」结论；待工程师回传 + 模拟器恢复后再执行。
