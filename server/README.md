# 音乐源服务（独立部署模板）

这个目录是从桌面 `MusicDL-WebPlayer/app.py` 原样复制的服务端。它不是给 Android APK 打包用的，
而是放到一台**常开设备**上运行，让 NasMusic APP 通过 HTTP 引用它——和桌面网页播放器走的是同一条链路。

## 依赖

Python 3.10+，依赖见 `requirements.txt`：

```
flask>=3.0
musicdl>=2.12
requests>=2.31
```

安装：

```bash
python -m venv venv
# Windows
venv\Scripts\pip install -r requirements.txt
# Linux / macOS
source venv/bin/activate && pip install -r requirements.txt
```

注意：`musicdl` 自带平台风控/DRM 相关凭据，这些**只在这台服务器上运行**，不要打包进任何分发物。

想自己加音乐源、装依赖库，看 [EXTENDING.md](EXTENDING.md)（含精确改动点、常见坑和验证步骤）。

## 启动

```bash
# Windows
venv\Scripts\python app.py
# Linux / macOS
venv/bin/python app.py
```

默认监听 `127.0.0.1:5000`。要局域网访问，把文件末尾的 `app.run(host='127.0.0.1', ...)`
改为 `app.run(host='0.0.0.0', ...)`（或设环境变量 `PORT` 改端口）。

## API

| 路径 | 用途 |
|---|---|
| `/api/sources` | 四个音源（咪咕/网易云/酷我/QQ） |
| `/api/search?q=&sources=` | SSE 流式搜索 |
| `/api/stream/<token>` | 音频代理，支持 Range |
| `/api/cover/<token>` | 封面代理 |
| `/api/lyric/<token>` | 歌词 |
| `/api/download` | 下载（POST） |

## APP 端配置

NasMusic 搜索/播放/下载/歌词/封面全部引用这个服务。APP 会自动探测 `10.0.2.2`（模拟器）
与 `127.0.0.1`；真机请填这台服务器的局域网 IP，例如 `http://192.168.1.10:5000`，
或先执行 `adb reverse tcp:5000 tcp:5000` 再用 `127.0.0.1:5000`。

## 让服务常开

- Windows：用「任务计划程序」建一个开机启动任务，程序填 `pythonw.exe`，参数填 `app.py` 绝对路径。
- Linux：写 systemd unit，`ExecStart=/path/to/venv/bin/python /path/to/server/app.py`，`Restart=always`。
- NAS / Docker：把本目录挂进容器，工作目录设为 `/app`，启动命令 `python app.py`，端口映射 `5000:5000`。

## 本次验证记录

用桌面原工程的 venv 真实跑过：
- `python -m py_compile app.py` 语法检查通过
- 启动后 `GET /api/sources` 返回四个音源
- `GET /api/search?q=等&sources=NeteaseMusicClient` 返回 `source_start` + `result` 事件，搜索链路可用
