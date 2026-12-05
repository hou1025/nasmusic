#!/usr/bin/env python3
"""通过 GitHub REST API 提交本次版本的所有源码改动（git 传输被代理挡住时的替代方案）。

原理：把本地变更文件上传为 git blob → 构造新 tree（基于 master 当前 tree）→
创建 commit → 更新 master 引用。全程 API，保留完整历史，只产生一个新 commit。
"""
import base64
import json
import os
import subprocess
import sys

REPO = "hou1025/nasmusic"
GH = r"C:\Users\Administrator\AppData\Local\gh-cli\bin\gh.exe"
LOCAL = r"C:\Users\Administrator\WorkBuddy\2026-11-10-20-36-34\MusicPlayerApp"

# 本轮相对 v2.3.9 的源码与文档变更（排除 local.properties / .workbuddy 等）
FILES = [
    "app/build.gradle.kts",
    "app/src/main/AndroidManifest.xml",
    "app/src/main/java/com/nasmusic/player/core/AppContainer.kt",
    "app/src/main/java/com/nasmusic/player/core/Utils.kt",
    "app/src/main/java/com/nasmusic/player/data/CoverFetcher.kt",
    "app/src/main/java/com/nasmusic/player/data/FnosApi.kt",
    "app/src/main/java/com/nasmusic/player/data/Lyrics.kt",
    "app/src/main/java/com/nasmusic/player/data/LyricsFetcher.kt",
    "app/src/main/java/com/nasmusic/player/data/MetadataPrefetcher.kt",
    "app/src/main/java/com/nasmusic/player/data/NasCache.kt",
    "app/src/main/java/com/nasmusic/player/playback/AudioEffectChain.kt",
    "app/src/main/java/com/nasmusic/player/playback/NasDataSource.kt",
    "app/src/main/java/com/nasmusic/player/playback/PlaybackService.kt",
    "app/src/main/java/com/nasmusic/player/ui/AppNav.kt",
    "app/src/main/java/com/nasmusic/player/ui/Components.kt",
    "app/src/main/java/com/nasmusic/player/ui/DiscoverScreen.kt",
    "app/src/main/java/com/nasmusic/player/ui/LibraryScreen.kt",
    "app/src/main/java/com/nasmusic/player/ui/MainActivity.kt",
    "app/src/main/java/com/nasmusic/player/ui/PlayerScreen.kt",
    "app/src/main/java/com/nasmusic/player/ui/SettingsScreen.kt",
    "app/src/main/java/com/nasmusic/player/ui/Theme.kt",
    "app/src/main/java/com/nasmusic/player/ui/ViewModels.kt",
    "windows/build.gradle.kts",
    "windows/src/main/kotlin/com/nasmusic/desktop/data/CoverArt.kt",
    "windows/src/main/kotlin/com/nasmusic/desktop/ui/CoverImage.kt",
    "windows/src/main/kotlin/com/nasmusic/desktop/ui/NowPlayingPane.kt",
    "overview.md",
    "播放卡顿系统级修复说明.md",
]

COMMIT_MSG = (
    "NasMusic v2.3.19: 歌词/封面/播放体验优化与横屏布局修复\n\n"
    "- 歌词字号恒定，移除持续呼吸缩放与切行弹跳，长时间观看不伤眼\n"
    "- 新增入库即预下载：扫描后批量补齐缺失歌词/封面，串行限流并给播放让路\n"
    "- 切歌响应加速：本地歌词与缓存封面即时加载，在线匹配延后缩至 0.6s\n"
    "- 修复 LRC 文件 offset 被覆盖导致的歌词时间错位\n"
    "- 飞牛起播优化：复用曲库文件大小跳过 Range 探测，首块 96KB→16KB 短读即出声\n"
    "- 横屏搜索/音效改为右栏内嵌，左侧播放卡片常驻；进度条与播控间距收紧\n"
    "- 错误文案中文化，connection closed 显示为中文连接失败提示"
)


def api(method, path, payload=None, retries=5):
    """调用 gh api，返回解析后的 JSON；对偶发 EOF/502 做指数退避重试。"""
    import time
    cmd = [GH, "api", "-X", method, f"repos/{REPO}/{path}"]
    if payload is not None:
        cmd += ["--input", "-"]
    body = json.dumps(payload).encode("utf-8") if payload else None
    last_err = ""
    for attempt in range(retries):
        p = subprocess.run(cmd, input=body, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        if p.returncode == 0:
            return json.loads(p.stdout.decode("utf-8")) if p.stdout.strip() else {}
        last_err = p.stderr.decode("utf-8", "replace")
        if "EOF" in last_err or "502" in last_err or "timeout" in last_err.lower():
            print(f"  [retry {attempt + 1}/{retries}] {method} {path}: {last_err.strip()[:80]}")
            time.sleep(2 ** attempt)
            continue
        break
    print(f"[ERROR] {method} {path}: {last_err}", file=sys.stderr)
    sys.exit(1)


def b64(path):
    with open(os.path.join(LOCAL, path), "rb") as f:
        return base64.b64encode(f.read()).decode("ascii")


def main():
    print("[1/5] 获取 master 当前 commit / tree ...")
    ref = api("GET", "git/ref/heads/master")
    base_sha = ref["object"]["sha"]
    base_commit = api("GET", f"git/commits/{base_sha}")
    base_tree = base_commit["tree"]["sha"]

    print(f"[2/5] 上传 {len(FILES)} 个文件为 blob ...")
    tree_entries = []
    for i, path in enumerate(FILES, 1):
        full = os.path.join(LOCAL, path)
        if not os.path.isfile(full):
            print(f"[SKIP] 本地不存在: {path}")
            continue
        blob = api("POST", "git/blobs", {"content": b64(path), "encoding": "base64"})
        tree_entries.append({
            "path": path.replace("\\", "/"),
            "mode": "100644",
            "type": "blob",
            "sha": blob["sha"],
        })
        print(f"  [{i}/{len(FILES)}] {path}")

    print("[3/5] 构造新 tree ...")
    tree = api("POST", "git/trees", {"base_tree": base_tree, "tree": tree_entries})

    print("[4/5] 创建 commit ...")
    commit = api("POST", "git/commits", {
        "message": COMMIT_MSG,
        "tree": tree["sha"],
        "parents": [base_sha],
    })

    print("[5/5] 更新 master 引用 ...")
    api("PATCH", "git/refs/heads/master", {"sha": commit["sha"], "force": False})
    print(f"[DONE] master -> {commit['sha'][:12]}")


if __name__ == "__main__":
    main()
