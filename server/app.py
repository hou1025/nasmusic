'''
Function:
    A modern web-based music search / download / player powered by musicdl.

    The hard, slow part of musicdl is search: for every track it resolves the real
    audio URL (network round-trips), which is why a naive blocking call feels frozen.
    This server never blocks on that. It drives musicdl's per-result `_search` itself,
    watches the shared result list grow, and streams every track to the browser the
    instant it is resolved (Server-Sent Events). A per-source watchdog abandons any
    source that hangs, so one stuck platform can never freeze the whole UI.

Author:
    Built on top of CharlesPikachu/musicdl.
'''
import os
import re
import sys
import time
import uuid
import json
import queue
import inspect
import threading
import requests
from flask import Flask, request, Response, jsonify, send_from_directory, stream_with_context

from musicdl import musicdl


# ---------------------------------------------------------------------------
# configuration
# ---------------------------------------------------------------------------
HERE = os.path.dirname(os.path.abspath(__file__))
STATIC_DIR = os.path.join(HERE, 'static')
DOWNLOAD_DIR = os.path.join(HERE, 'downloads')
os.makedirs(DOWNLOAD_DIR, exist_ok=True)

# All sources we expose. Only Migu is enabled by default (per requirement);
# the others are one toggle away in the UI.
SUPPORTED_SOURCES = {
    'MiguMusicClient':    {'label': '咪咕音乐', 'short': 'Migu',    'default': True},
    'NeteaseMusicClient': {'label': '网易云音乐', 'short': 'Netease', 'default': False},
    'KuwoMusicClient':    {'label': '酷我音乐', 'short': 'Kuwo',    'default': False},
    'QQMusicClient':      {'label': 'QQ音乐',   'short': 'QQ',      'default': False},
}
SOURCE_ORDER = ['MiguMusicClient', 'NeteaseMusicClient', 'KuwoMusicClient', 'QQMusicClient']

SEARCH_SIZE_PER_SOURCE = 8       # how many tracks to try to resolve per source
PER_SOURCE_TIMEOUT = 35          # seconds before a hanging source is abandoned
RESULT_EXT_TO_MIME = {
    'mp3': 'audio/mpeg', 'flac': 'audio/flac', 'wav': 'audio/wav',
    'm4a': 'audio/mp4', 'aac': 'audio/aac', 'ape': 'audio/x-ape', 'ogg': 'audio/ogg',
}

# 上游 TLS 证书校验：默认开启（安全）。仅在自签证书 / 证书链不全的私有部署场景，
# 由运维显式设置 NASMUSIC_VERIFY_SSL=0 才关闭；其余情况一律校验证书，消除中间人攻击面。
VERIFY_UPSTREAM_SSL = os.environ.get('NASMUSIC_VERIFY_SSL', '1').strip().lower() not in ('0', 'false', 'no')

# 内存注册表 / 下载记录的生命周期：滑动 TTL + 容量上限，防止长跑进程无限增长。
# token 只在「搜索 -> 播放/下载」链路内使用，按最后访问时间滑动续期，因此 TTL 可覆盖
# 用户搜完隔一段时间再播放的场景；容量淘汰按 LRU（最久未访问）进行。
TOKEN_TTL_SECONDS = int(os.environ.get('NASMUSIC_TOKEN_TTL', '86400'))        # 24 小时
REGISTRY_MAX_ENTRIES = int(os.environ.get('NASMUSIC_REGISTRY_MAX', '2000'))
DOWNLOAD_TTL_SECONDS = int(os.environ.get('NASMUSIC_DOWNLOAD_TTL', '3600'))   # 终态记录保留 1 小时
CLEANUP_INTERVAL_SECONDS = 300                                               # 清理线程周期


# ---------------------------------------------------------------------------
# musicdl client manager (one MusicClient, lazily built, holds all sources)
# ---------------------------------------------------------------------------
class ClientManager:
    def __init__(self):
        self._lock = threading.Lock()
        self._mc = None

    def _build(self):
        cfg = {s: {'search_size_per_source': SEARCH_SIZE_PER_SOURCE, 'disable_print': True}
               for s in SUPPORTED_SOURCES}
        return musicdl.MusicClient(music_sources=list(SUPPORTED_SOURCES.keys()),
                                   init_music_clients_cfg=cfg)

    def client(self, source):
        with self._lock:
            if self._mc is None:
                self._mc = self._build()
        return self._mc.music_clients[source]


MANAGER = ClientManager()


# ---------------------------------------------------------------------------
# in-memory registry: token -> resolved track (so play/download need no re-search)
# ---------------------------------------------------------------------------
class TrackRegistry:
    '''token -> 已解析曲目。带滑动 TTL 与容量上限，避免长跑进程内存无限增长。'''

    def __init__(self):
        self._lock = threading.RLock()
        self._tracks = {}

    def add(self, song_info, source):
        token = uuid.uuid4().hex[:16]
        client = MANAGER.client(source)
        headers = dict(getattr(client, 'default_download_headers', {}) or {})
        headers.update(dict(getattr(song_info, 'default_download_headers', {}) or {}))
        cookies = dict(getattr(client, 'default_download_cookies', {}) or {})
        cookies.update(dict(getattr(song_info, 'default_download_cookies', {}) or {}))
        now = time.time()
        with self._lock:
            self._tracks[token] = {
                'song_info': song_info,
                'source': source,
                'headers': headers,
                'cookies': cookies,
                'last_access': now,
            }
            # 添加后淘汰：确保严格不超过容量上限（添加前判断会溢出 1 个）。
            self._evict_locked(now)
        return token

    def get(self, token):
        # 类型守卫：非字符串 / 空 token 直接判失效，避免 unhashable 类型触发 500。
        if not isinstance(token, str) or not token:
            return None
        with self._lock:
            entry = self._tracks.get(token)
            if entry is None:
                return None
            now = time.time()
            if now - entry['last_access'] > TOKEN_TTL_SECONDS:
                del self._tracks[token]
                return None
            entry['last_access'] = now   # 滑动续期：正在播放/下载的曲目不会被中途淘汰
            return entry

    def _evict_locked(self, now):
        # 容量上限：仅在超限时按 last_access 淘汰最久未访问的条目（LRU）。
        if len(self._tracks) <= REGISTRY_MAX_ENTRIES:
            return
        oldest = sorted(self._tracks, key=lambda t: self._tracks[t]['last_access'])
        for token in oldest[:len(self._tracks) - REGISTRY_MAX_ENTRIES]:
            self._tracks.pop(token, None)

    def cleanup(self):
        """清理线程调用：删除超过 TTL 未访问的 token。"""
        with self._lock:
            now = time.time()
            expired = [t for t, e in self._tracks.items()
                       if now - e['last_access'] > TOKEN_TTL_SECONDS]
            for token in expired:
                self._tracks.pop(token, None)


REGISTRY = TrackRegistry()


class _NullProgress:
    '''A no-op stand-in for rich.Progress so we can call musicdl's `_search`
    without rendering anything to a terminal.'''
    def add_task(self, *a, **k): return 0
    def update(self, *a, **k): pass
    def advance(self, *a, **k): pass
    def __getattr__(self, _): return lambda *a, **k: None


def _track_payload(song_info, token):
    '''Serialize a SongInfo into the minimal JSON the frontend needs.'''
    def s(v):
        return '' if v is None else str(v)
    ext = s(song_info.ext).lower().lstrip('.')
    return {
        'token': token,
        'source': SUPPORTED_SOURCES.get(s(song_info.source), {}).get('short', s(song_info.source)),
        'source_label': SUPPORTED_SOURCES.get(s(song_info.source), {}).get('label', s(song_info.source)),
        'song_name': s(song_info.song_name) or '未知曲目',
        'singers': s(song_info.singers) or '未知艺人',
        'album': s(song_info.album),
        'ext': ext,
        'file_size': s(song_info.file_size),
        'duration': s(song_info.duration),
        'cover_url': s(song_info.cover_url),
        'has_lyric': bool(getattr(song_info, 'lyric', None)),
        'lossless': ext in {'flac', 'wav', 'ape', 'alac'},
    }


# ---------------------------------------------------------------------------
# streaming search: drive musicdl per result, emit each track as it resolves
# ---------------------------------------------------------------------------
def search_stream(keyword, sources):
    '''Generator yielding SSE messages. Every source runs concurrently; each
    resolved track is pushed the moment musicdl appends it to its result list.

    客户端断开（生成器被关闭）时通过 cancel 事件通知所有工作线程停止 emit；
    有界队列防止无人消费时消息无界堆积；超时被放弃的 daemon 线程不再写入队列。'''
    out = queue.Queue(maxsize=512)   # 有界：SSE 消费者断开/过慢时防止无界堆积
    cancel = threading.Event()       # 客户端断开时置位，工作线程据此尽早退出
    all_done = threading.Event()     # 所有音源结束标志（sentinel 因队列满丢弃时的兜底）
    seen_identifiers = set()
    seen_lock = threading.Lock()
    active = {'n': 0}

    def emit(event, data):
        if cancel.is_set():
            return
        msg = f'event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n'
        try:
            out.put_nowait(msg)
        except queue.Full:
            # 消费者已断开或过慢：丢弃该条，绝不阻塞工作线程或让队列无限增长。
            pass

    def run_source(source):
        try:
            client = MANAGER.client(source)
            progress = _NullProgress()
            try:
                search_urls = client._constructsearchurls(keyword=keyword, rule={}, request_overrides={})
            except Exception as err:
                emit('source_error', {'source': source, 'message': str(err)})
                return
            buckets = [[] for _ in search_urls]
            threads = []
            for i, url in enumerate(search_urls):
                if cancel.is_set():
                    break
                t = threading.Thread(
                    target=_safe_search,
                    args=(client, keyword, url, buckets[i], progress),
                    daemon=True,
                )
                t.start()
                threads.append(t)

            deadline = time.time() + PER_SOURCE_TIMEOUT
            cursors = [0] * len(buckets)
            count = 0
            while True:
                if cancel.is_set():
                    break
                drained = _drain(buckets, cursors, source, seen_identifiers, seen_lock,
                                 emit, cancel=cancel)
                count += drained
                alive = any(t.is_alive() for t in threads)
                if not alive or time.time() > deadline:
                    break
                time.sleep(0.12)
            # final flush of anything that landed at the very end
            if not cancel.is_set():
                count += _drain(buckets, cursors, source, seen_identifiers, seen_lock,
                                emit, cancel=cancel)
            timed_out = any(t.is_alive() for t in threads)
            emit('source_done', {'source': source, 'count': count, 'timed_out': timed_out})
        except Exception as err:
            emit('source_error', {'source': source, 'message': str(err)})
        finally:
            with seen_lock:
                active['n'] -= 1
                if active['n'] == 0:
                    all_done.set()
                    try:
                        out.put_nowait(None)  # sentinel: all sources finished
                    except queue.Full:
                        pass

    valid = [s for s in SOURCE_ORDER if s in sources]
    if not valid:
        yield 'event: done\ndata: {"count": 0}\n\n'
        return

    active['n'] = len(valid)
    for source in valid:
        emit('source_start', {'source': source,
                              'label': SUPPORTED_SOURCES[source]['label']})
        threading.Thread(target=run_source, args=(source,), daemon=True).start()

    total = 0
    try:
        while True:
            if cancel.is_set():
                break
            try:
                msg = out.get(timeout=0.5)
            except queue.Empty:
                # 所有源已结束且队列排空（含 sentinel 因队列满被丢弃的兜底情形）。
                if all_done.is_set() and out.empty():
                    break
                continue
            if msg is None:
                break
            if msg.startswith('event: result'):
                total += 1
            yield msg
        yield f'event: done\ndata: {{"count": {total}}}\n\n'
    finally:
        # 正常结束或客户端断开（GeneratorExit）都置位，工作线程停止写入/轮询，
        # 让被放弃的 daemon 线程尽快收尾并释放上游连接。
        cancel.set()


def _safe_search(client, keyword, url, bucket, progress):
    '''Call musicdl's per-page _search. musicdl >= 2.14 dropped `progress_id`
    from some source implementations, so only pass what this client accepts.'''
    kwargs = dict(keyword=keyword, search_url=url, request_overrides={},
                  song_infos=bucket, progress=progress)
    try:
        if 'progress_id' in inspect.signature(client._search).parameters:
            kwargs['progress_id'] = 0
    except (TypeError, ValueError):
        kwargs['progress_id'] = 0
    try:
        client._search(**kwargs)
    except TypeError:
        kwargs.pop('progress_id', None)
        try:
            client._search(**kwargs)
        except Exception as err:
            print(f'[search] {type(client).__name__} failed: {err}', file=sys.stderr)
    except Exception as err:
        print(f'[search] {type(client).__name__} failed: {err}', file=sys.stderr)


def _drain(buckets, cursors, source, seen, lock, emit, cancel=None):
    '''Emit every newly-appeared track across all page buckets; dedup by id.'''
    emitted = 0
    for i, bucket in enumerate(buckets):
        while cursors[i] < len(bucket):
            if cancel is not None and cancel.is_set():
                return emitted
            song_info = bucket[cursors[i]]
            cursors[i] += 1
            try:
                ident = str(getattr(song_info, 'identifier', None))
                with lock:
                    if ident in seen:
                        continue
                    seen.add(ident)
                token = REGISTRY.add(song_info, source)
                emit('result', _track_payload(song_info, token))
                emitted += 1
            except Exception:
                continue
    return emitted


# ---------------------------------------------------------------------------
# downloads: chunked, with live progress, using the musicdl-resolved URL
# ---------------------------------------------------------------------------
DOWNLOADS = {}
DL_LOCK = threading.RLock()


def _cleanup_downloads_locked(now):
    """清理终态下载记录（含长期无更新的僵尸记录），释放内存。须在 DL_LOCK 内调用。"""
    for key, rec in list(DOWNLOADS.items()):
        age = now - rec.get('updated', now)
        if age <= DOWNLOAD_TTL_SECONDS:
            continue
        # 终态记录保留 TTL 后删除；进行中的记录只有超过 6 倍 TTL 仍无更新才判为僵尸。
        if rec.get('status') in ('done', 'error') or age > 6 * DOWNLOAD_TTL_SECONDS:
            DOWNLOADS.pop(key, None)


def _janitor():
    """后台清理线程：定期回收过期 token 与下载记录。"""
    while True:
        time.sleep(CLEANUP_INTERVAL_SECONDS)
        try:
            REGISTRY.cleanup()
            with DL_LOCK:
                _cleanup_downloads_locked(time.time())
        except Exception:
            pass


threading.Thread(target=_janitor, name='nasmusic-janitor', daemon=True).start()


def _safe_name(name):
    name = re.sub(r'[\\/:*?"<>|]', '_', name or 'track').strip()
    return name[:120] or 'track'


def run_download(download_id, token):
    entry = REGISTRY.get(token)
    if not entry:
        _set_dl(download_id, status='error', message='曲目已过期，请重新搜索')
        return
    song = entry['song_info']
    url = getattr(song, 'download_url', None)
    if not isinstance(url, str) or not url.startswith('http'):
        _set_dl(download_id, status='error', message='该曲目没有可用的下载地址')
        return

    source = entry['source']
    sub = os.path.join(DOWNLOAD_DIR, SUPPORTED_SOURCES.get(source, {}).get('short', source))
    os.makedirs(sub, exist_ok=True)
    ext = (str(song.ext) or 'mp3').lstrip('.')
    fname = f"{_safe_name(str(song.song_name))} - {_safe_name(str(song.singers))}.{ext}"
    path = os.path.join(sub, fname)

    try:
        with requests.get(url, headers=entry['headers'], cookies=entry['cookies'],
                          stream=True, timeout=(10, 30),
                          verify=VERIFY_UPSTREAM_SSL) as resp:
            resp.raise_for_status()
            total = int(float(resp.headers.get('Content-Length', 0) or 0))
            if total <= 0:
                total = int(getattr(song, 'file_size_bytes', 0) or 0)
            _set_dl(download_id, status='downloading', total=total, downloaded=0,
                    name=fname, path=path)
            done = 0
            last = time.time()
            last_bytes = 0
            tmp = path + '.part'
            with open(tmp, 'wb') as fp:
                for chunk in resp.iter_content(chunk_size=256 * 1024):
                    if not chunk:
                        continue
                    fp.write(chunk)
                    done += len(chunk)
                    now = time.time()
                    if now - last >= 0.25:
                        speed = (done - last_bytes) / (now - last)
                        _set_dl(download_id, downloaded=done, total=total, speed=speed)
                        last, last_bytes = now, done
            os.replace(tmp, path)
            _set_dl(download_id, status='done', downloaded=done,
                    total=total or done, speed=0, name=fname, path=path)
    except Exception as err:
        _set_dl(download_id, status='error', message=str(err))


def _set_dl(download_id, **fields):
    with DL_LOCK:
        rec = DOWNLOADS.setdefault(download_id, {})
        rec.update(fields)
        rec['updated'] = time.time()


def _get_dl(download_id):
    with DL_LOCK:
        return dict(DOWNLOADS.get(download_id, {}))


# ---------------------------------------------------------------------------
# Flask app + routes
# ---------------------------------------------------------------------------
app = Flask(__name__, static_folder=None)
if not VERIFY_UPSTREAM_SSL:
    # 仅在运维显式关闭证书校验时抑制告警，避免刷屏掩盖真正的网络问题。
    requests.packages.urllib3.disable_warnings(
        requests.packages.urllib3.exceptions.InsecureRequestWarning)


@app.route('/')
def index():
    # server/ 目录是「独立部署的纯 API 服务模板」，默认不附带 static/index.html。
    # 缺文件时给出明确说明，避免 GET / 落到 send_from_directory 触发 404（或被误判为 500）。
    index_file = os.path.join(STATIC_DIR, 'index.html')
    if os.path.isfile(index_file):
        return send_from_directory(STATIC_DIR, 'index.html')
    return jsonify({
        'service': 'NasMusic music source service',
        'status': 'ok',
        'message': '本服务为 NasMusic APP 提供音乐源 API，未附带网页前端。',
        'api': ['/api/sources', '/api/search', '/api/stream/<token>',
                '/api/cover/<token>', '/api/lyric/<token>', '/api/download'],
    })


@app.route('/static/<path:fname>')
def static_files(fname):
    return send_from_directory(STATIC_DIR, fname)


@app.route('/api/sources')
def api_sources():
    return jsonify([
        {'id': sid, 'label': SUPPORTED_SOURCES[sid]['label'],
         'short': SUPPORTED_SOURCES[sid]['short'], 'default': SUPPORTED_SOURCES[sid]['default']}
        for sid in SOURCE_ORDER
    ])


@app.route('/api/search')
def api_search():
    keyword = (request.args.get('q') or '').strip()
    raw_sources = (request.args.get('sources') or '').strip()
    sources = [s for s in raw_sources.split(',') if s in SUPPORTED_SOURCES]
    if not sources:
        sources = [s for s in SOURCE_ORDER if SUPPORTED_SOURCES[s]['default']]
    if not keyword:
        return jsonify({'error': '请输入搜索关键词'}), 400

    @stream_with_context
    def generate():
        yield 'retry: 10000\n\n'
        for msg in search_stream(keyword, sources):
            yield msg

    return Response(generate(), mimetype='text/event-stream',
                    headers={'Cache-Control': 'no-cache', 'X-Accel-Buffering': 'no'})


@app.route('/api/stream/<token>')
def api_stream(token):
    '''Proxy the upstream audio with Range support so <audio> can seek.'''
    entry = REGISTRY.get(token)
    if not entry:
        return 'expired', 404
    song = entry['song_info']
    url = getattr(song, 'download_url', None)
    if not isinstance(url, str) or not url.startswith('http'):
        return 'no audio url', 404

    upstream_headers = dict(entry['headers'])
    range_header = request.headers.get('Range')
    if range_header:
        upstream_headers['Range'] = range_header

    try:
        up = requests.get(url, headers=upstream_headers, cookies=entry['cookies'],
                          stream=True, timeout=(10, 30), verify=VERIFY_UPSTREAM_SSL)
    except Exception as err:
        return f'upstream error: {err}', 502

    ext = (str(song.ext) or 'mp3').lstrip('.').lower()
    resp_headers = {
        'Content-Type': RESULT_EXT_TO_MIME.get(ext, 'application/octet-stream'),
        'Accept-Ranges': 'bytes',
        'Cache-Control': 'no-cache',
    }
    for h in ('Content-Length', 'Content-Range'):
        if h in up.headers:
            resp_headers[h] = up.headers[h]

    def generate():
        try:
            for chunk in up.iter_content(chunk_size=64 * 1024):
                if chunk:
                    yield chunk
        finally:
            up.close()

    return Response(stream_with_context(generate()), status=up.status_code,
                    headers=resp_headers)


@app.route('/api/cover/<token>')
def api_cover(token):
    '''Proxy cover art (some hosts block hotlinking / need referer).'''
    entry = REGISTRY.get(token)
    if not entry:
        return '', 404
    url = getattr(entry['song_info'], 'cover_url', None)
    if not isinstance(url, str) or not url.startswith('http'):
        return '', 404
    try:
        up = requests.get(url, headers={'User-Agent': entry['headers'].get('User-Agent', 'Mozilla/5.0')},
                          timeout=(10, 20), verify=VERIFY_UPSTREAM_SSL)
        return Response(up.content, status=up.status_code,
                        headers={'Content-Type': up.headers.get('Content-Type', 'image/jpeg'),
                                 'Cache-Control': 'public, max-age=86400'})
    except Exception:
        return '', 502


@app.route('/api/lyric/<token>')
def api_lyric(token):
    entry = REGISTRY.get(token)
    if not entry:
        return jsonify({'lyric': ''})
    return jsonify({'lyric': getattr(entry['song_info'], 'lyric', '') or ''})


@app.route('/api/download', methods=['POST'])
def api_download():
    data = request.get_json(force=True, silent=True) or {}
    token = data.get('token')
    entry = REGISTRY.get(token)
    if not entry:
        return jsonify({'error': '曲目已过期，请重新搜索'}), 404
    download_id = uuid.uuid4().hex[:16]
    _set_dl(download_id, status='starting', downloaded=0, total=0,
            name=str(entry['song_info'].song_name))
    threading.Thread(target=run_download, args=(download_id, token), daemon=True).start()
    return jsonify({'download_id': download_id})


@app.route('/api/download/<download_id>/progress')
def api_download_progress(download_id):
    @stream_with_context
    def generate():
        yield 'retry: 10000\n\n'
        while True:
            rec = _get_dl(download_id)
            if not rec:
                yield 'event: error\ndata: {"message":"unknown download"}\n\n'
                return
            yield f'event: progress\ndata: {json.dumps(rec, ensure_ascii=False)}\n\n'
            if rec.get('status') in ('done', 'error'):
                return
            time.sleep(0.3)

    return Response(generate(), mimetype='text/event-stream',
                    headers={'Cache-Control': 'no-cache', 'X-Accel-Buffering': 'no'})


@app.route('/api/file/<download_id>')
def api_file(download_id):
    rec = _get_dl(download_id)
    if not rec or rec.get('status') != 'done' or not rec.get('path'):
        return 'not ready', 404
    path = rec['path']
    return send_from_directory(os.path.dirname(path), os.path.basename(path), as_attachment=True)


if __name__ == '__main__':
    # ⚠️ 生产部署提示（P2-3）：以下是 Flask 内置开发服务器，仅适合本机/局域网小并发调试。
    # 正式长时间运行请用 WSGI 容器，例如：
    #   waitress-serve --host=127.0.0.1 --port=5000 app:app
    # 若需局域网访问，通过 --host=0.0.0.0 显式开启；此时服务无任何鉴权，务必置于
    # 可信网络 / 防火墙之后，不要直接暴露到公网。
    port = int(os.environ.get('PORT', 5000))
    print(f'\n  🎵  Music player running at  http://127.0.0.1:{port}\n')
    app.run(host='127.0.0.1', port=port, threaded=True, debug=False)
