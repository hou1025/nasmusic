'''
Local HTTP backend for the Android build of MusicDL-WebPlayer.

This is a 1:1 reimplementation of the original Windows `app.py` routing layer,
but built only on the Python standard library so it runs inside a Chaquopy
APK without Flask / werkzeug. The three frontend files (index.html, style.css,
app.js) are served byte-for-byte unchanged, and every /api/* endpoint keeps
exactly the same URL, payload and SSE event names as the Flask server.

architecture:
    WebView (http://127.0.0.1:5000/)  -->  ThreadingHTTPServer (this file)
                                              -->  musicdl.MusicClient (trimmed)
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
from urllib.parse import urlparse, parse_qs, unquote, quote
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from musicdl import musicdl

try:
    requests.packages.urllib3.disable_warnings()
except Exception:
    pass


# ---------------------------------------------------------------------------
# configuration (injected by main.start_server before the server is created)
# ---------------------------------------------------------------------------
WEB_DIR = ''
DOWNLOAD_DIR = ''
FILES_DIR = ''
PORT = 5000
SERVER = None

SUPPORTED_SOURCES = {
    'MiguMusicClient':    {'label': '咪咕音乐', 'short': 'Migu',    'default': True},
    'NeteaseMusicClient': {'label': '网易云音乐', 'short': 'Netease', 'default': False},
    'KuwoMusicClient':    {'label': '酷我音乐', 'short': 'Kuwo',    'default': False},
    'QQMusicClient':      {'label': 'QQ音乐',   'short': 'QQ',      'default': False},
}
SOURCE_ORDER = ['MiguMusicClient', 'NeteaseMusicClient', 'KuwoMusicClient', 'QQMusicClient']

SEARCH_SIZE_PER_SOURCE = 8
PER_SOURCE_TIMEOUT = 35
RESULT_EXT_TO_MIME = {
    'mp3': 'audio/mpeg', 'flac': 'audio/flac', 'wav': 'audio/wav',
    'm4a': 'audio/mp4', 'aac': 'audio/aac', 'ape': 'audio/x-ape', 'ogg': 'audio/ogg',
}


def sniff_media(head):
    """按数据头魔数判定真实内容类型——不信任 song.ext，也不信任上游 Content-Type。

    返回 (kind, mime)：
      kind ∈ {'audio', 'hls', 'json', 'html', 'unknown'}
      - audio: mime 为准确的 audio/*（或视频容器 video/mp2t），可安全转发并据此校正 Content-Type
      - hls/json/html: 文本类，mime 为 None，必须 502（ExoPlayer 默认 extractor 无法解析，
        不能当音频转发，否则表现为 UnrecognizedInputFormatException / 0:00 卡住）
      - unknown: 无法判定，mime 为 None，回退 song.ext 推断以兼容未知编码
    判定顺序很关键：文本类优先，避免把 m3u8/JSON 错误页误判为音频。
    """
    if not head:
        return ('unknown', None)
    b = head[:512]
    low = b.lower()
    stripped = low.lstrip()

    # ---- 文本类优先（HLS/JSON/HTML 绝不能当音频转发）----
    if stripped.startswith(b'<!doctype') or stripped.startswith(b'<html') or b'<html' in low[:200]:
        return ('html', None)
    if stripped.startswith(b'#extm3u') or stripped.startswith(b'#ext-x-'):
        return ('hls', None)
    if stripped[:1] in (b'{', b'['):
        return ('json', None)

    # ---- 音频/容器类魔数 ----
    # MPEG-TS：0x47 同步字节，每 188 字节一个包（HLS 分片/部分直播源直接返回 TS）
    if len(b) >= 376 and b[0] == 0x47 and b[188] == 0x47:
        return ('audio', 'video/mp2t')
    if b[:3] == b'ID3':                                   # MP3 with ID3 tag
        return ('audio', 'audio/mpeg')
    # AAC ADTS: 0xFF 0xF1 (MPEG-4, layer 0) —— 必须先于 MP3 frame sync 判定
    if len(b) >= 2 and b[0] == 0xFF and (b[1] & 0xF6) == 0xF0:
        return ('audio', 'audio/aac')
    # MP3 MPEG frame sync: 0xFF 0xEx（0xFB/0xF3/0xF2/0xFA…）
    if len(b) >= 2 and b[0] == 0xFF and (b[1] & 0xE0) == 0xE0:
        return ('audio', 'audio/mpeg')
    if len(b) >= 12 and b[4:8] == b'ftyp':                # M4A / MP4 container
        return ('audio', 'audio/mp4')
    if b[:4] == b'fLaC':                                  # FLAC
        return ('audio', 'audio/flac')
    if b[:4] == b'OggS':                                  # OGG (Vorbis/Opus)
        return ('audio', 'audio/ogg')
    if len(b) >= 12 and b[:4] == b'RIFF' and b[8:12] == b'WAVE':
        return ('audio', 'audio/wav')
    if b[:3] == b'MAC':                                   # Monkey's Audio
        return ('audio', 'audio/x-ape')
    return ('unknown', None)


def configure(web_dir, files_dir, port=5000):
    global WEB_DIR, DOWNLOAD_DIR, FILES_DIR, PORT
    WEB_DIR = web_dir
    FILES_DIR = files_dir
    DOWNLOAD_DIR = os.path.join(files_dir, 'downloads')
    PORT = port
    os.makedirs(DOWNLOAD_DIR, exist_ok=True)


# ---------------------------------------------------------------------------
# musicdl client manager (one MusicClient, lazily built, holds all sources)
# ---------------------------------------------------------------------------
class ClientManager:
    def __init__(self):
        self._lock = threading.Lock()
        self._mc = None

    def _build(self):
        cfg = {s: {'search_size_per_source': SEARCH_SIZE_PER_SOURCE,
                   'disable_print': True,
                   'work_dir': os.path.join(FILES_DIR, 'musicdl_outputs')}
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
    def __init__(self):
        self._lock = threading.Lock()
        self._tracks = {}

    def add(self, song_info, source):
        token = uuid.uuid4().hex[:16]
        client = MANAGER.client(source)
        headers = dict(getattr(client, 'default_download_headers', {}) or {})
        headers.update(dict(getattr(song_info, 'default_download_headers', {}) or {}))
        cookies = dict(getattr(client, 'default_download_cookies', {}) or {})
        cookies.update(dict(getattr(song_info, 'default_download_cookies', {}) or {}))
        with self._lock:
            self._tracks[token] = {
                'song_info': song_info,
                'source': source,
                'headers': headers,
                'cookies': cookies,
            }
        return token

    def get(self, token):
        with self._lock:
            return self._tracks.get(token)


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
    resolved track is pushed the moment musicdl appends it to its result list.'''
    out = queue.Queue()
    seen_identifiers = set()
    seen_lock = threading.Lock()
    active = {'n': 0}

    def emit(event, data):
        out.put(f'event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n')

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
                drained = _drain(buckets, cursors, source, seen_identifiers, seen_lock, emit)
                count += drained
                alive = any(t.is_alive() for t in threads)
                if not alive or time.time() > deadline:
                    break
                time.sleep(0.12)
            count += _drain(buckets, cursors, source, seen_identifiers, seen_lock, emit)
            timed_out = any(t.is_alive() for t in threads)
            emit('source_done', {'source': source, 'count': count, 'timed_out': timed_out})
        except Exception as err:
            emit('source_error', {'source': source, 'message': str(err)})
        finally:
            with seen_lock:
                active['n'] -= 1
                if active['n'] == 0:
                    out.put(None)  # sentinel: all sources finished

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
    while True:
        msg = out.get()
        if msg is None:
            break
        if msg.startswith('event: result'):
            total += 1
        yield msg
    yield f'event: done\ndata: {{"count": {total}}}\n\n'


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


def _drain(buckets, cursors, source, seen, lock, emit):
    '''Emit every newly-appeared track across all page buckets; dedup by id.'''
    emitted = 0
    for i, bucket in enumerate(buckets):
        while cursors[i] < len(bucket):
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
DL_LOCK = threading.Lock()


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
                          stream=True, timeout=(10, 30), verify=False) as resp:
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
# HTTP handler
# ---------------------------------------------------------------------------
class Handler(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    server_version = 'MusicDLAndroid/1.0'

    def log_message(self, fmt, *args):
        # keep logcat readable; only errors are logged explicitly
        pass

    # -- low level helpers --------------------------------------------------
    def _headers(self, status, ctype, extra=None, length=None, chunked=False):
        self.send_response(status)
        self.send_header('Content-Type', ctype)
        extra = extra or {}
        for k, v in extra.items():
            self.send_header(k, v)
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Access-Control-Allow-Headers', '*')
        self.send_header('Access-Control-Allow-Methods', 'GET, POST, OPTIONS')
        if chunked:
            self.send_header('Transfer-Encoding', 'chunked')
        else:
            self.send_header('Content-Length', str(length if length is not None else 0))
        self.end_headers()

    def _chunk(self, data):
        if not data:
            return
        self.wfile.write(b'%x\r\n' % len(data))
        self.wfile.write(data)
        self.wfile.write(b'\r\n')
        self.wfile.flush()

    def _chunk_end(self):
        try:
            self.wfile.write(b'0\r\n\r\n')
            self.wfile.flush()
        except Exception:
            pass

    def _json(self, obj, status=200):
        body = json.dumps(obj, ensure_ascii=False).encode('utf-8')
        self._headers(status, 'application/json; charset=utf-8', length=len(body))
        self.wfile.write(body)

    def _text(self, text, status=200, ctype='text/plain; charset=utf-8'):
        body = text.encode('utf-8') if isinstance(text, str) else text
        self._headers(status, ctype, length=len(body))
        self.wfile.write(body)

    def _sse_start(self):
        self._headers(200, 'text/event-stream; charset=utf-8', extra={
            'Cache-Control': 'no-cache',
            'X-Accel-Buffering': 'no',
            'Connection': 'keep-alive',
        }, chunked=True)

    def _sse(self, msg):
        self._chunk(msg.encode('utf-8') if isinstance(msg, str) else msg)

    # -- routing ------------------------------------------------------------
    def do_OPTIONS(self):
        self._headers(204, 'text/plain', length=0)

    def do_GET(self):
        parsed = urlparse(self.path)
        path = unquote(parsed.path)
        qs = parse_qs(parsed.query)
        try:
            if path == '/' or path == '/index.html':
                return self._static('index.html')
            if path.startswith('/static/'):
                return self._static(path[len('/static/'):])
            if path == '/api/sources':
                return self._api_sources()
            if path == '/api/search':
                return self._api_search(qs)
            if path.startswith('/api/stream/'):
                return self._api_stream(path[len('/api/stream/'):])
            if path.startswith('/api/cover/'):
                return self._api_cover(path[len('/api/cover/'):])
            if path.startswith('/api/lyric/'):
                return self._api_lyric(path[len('/api/lyric/'):])
            m = re.fullmatch(r'/api/download/([^/]+)/progress', path)
            if m:
                return self._api_download_progress(m.group(1))
            if path.startswith('/api/file/'):
                return self._api_file(path[len('/api/file/'):])
            return self._text('not found', 404)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            self.close_connection = True
        except Exception as err:
            print(f'[http] GET {path} failed: {err}', file=sys.stderr)
            try:
                self._json({'error': str(err)}, 500)
            except Exception:
                self.close_connection = True

    def do_POST(self):
        parsed = urlparse(self.path)
        path = unquote(parsed.path)
        try:
            length = int(self.headers.get('Content-Length', 0) or 0)
            raw = self.rfile.read(length) if length else b''
            if path == '/api/download':
                return self._api_download(raw)
            return self._text('not found', 404)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            self.close_connection = True
        except Exception as err:
            print(f'[http] POST {path} failed: {err}', file=sys.stderr)
            try:
                self._json({'error': str(err)}, 500)
            except Exception:
                self.close_connection = True

    # -- static files -------------------------------------------------------
    def _static(self, fname):
        if '/' in fname or '\\' in fname or '..' in fname:
            return self._text('forbidden', 403)
        path = os.path.join(WEB_DIR, fname)
        if not os.path.isfile(path):
            return self._text('not found', 404)
        ctype = {
            '.html': 'text/html; charset=utf-8',
            '.css': 'text/css; charset=utf-8',
            '.js': 'application/javascript; charset=utf-8',
            '.svg': 'image/svg+xml', '.png': 'image/png', '.ico': 'image/x-icon',
        }.get(os.path.splitext(fname)[1].lower(), 'application/octet-stream')
        with open(path, 'rb') as fp:
            body = fp.read()
        # no-store: the WebView must never keep a stale copy of the frontend
        # after an APK update (MainActivity copies assets over filesDir/web).
        self._headers(200, ctype,
                      extra={'Cache-Control': 'no-store, no-cache, must-revalidate'},
                      length=len(body))
        self.wfile.write(body)

    # -- api ----------------------------------------------------------------
    def _api_sources(self):
        self._json([
            {'id': sid, 'label': SUPPORTED_SOURCES[sid]['label'],
             'short': SUPPORTED_SOURCES[sid]['short'], 'default': SUPPORTED_SOURCES[sid]['default']}
            for sid in SOURCE_ORDER
        ])

    def _api_search(self, qs):
        keyword = (qs.get('q', [''])[0] or '').strip()
        raw_sources = (qs.get('sources', [''])[0] or '').strip()
        sources = [s for s in raw_sources.split(',') if s in SUPPORTED_SOURCES]
        if not sources:
            sources = [s for s in SOURCE_ORDER if SUPPORTED_SOURCES[s]['default']]
        if not keyword:
            return self._json({'error': '请输入搜索关键词'}, 400)
        self._sse_start()
        try:
            self._sse('retry: 10000\n\n')
            for msg in search_stream(keyword, sources):
                self._sse(msg)
            self._chunk_end()
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            self.close_connection = True
        return

    def _api_stream(self, token):
        '''Proxy the upstream audio with Range support so <audio> can seek.

        V-01 根因修复：先按 peek 数据头的魔数判定真实格式，再决定放行/拒绝及 Content-Type。
        既不信任 song.ext（元数据常与真实 body 不符），也不信任上游 Content-Type（反爬页常伪装）。
        '''
        entry = REGISTRY.get(token)
        if not entry:
            return self._text('expired', 404)
        song = entry['song_info']
        url = getattr(song, 'download_url', None)
        if not isinstance(url, str) or not url.startswith('http'):
            return self._text('no audio url', 404)

        # ext 必须在任何引用它的日志之前定义（V-01 回归：旧代码第 564 行日志引用了尚未
        # 赋值的 ext，抛 UnboundLocalError → do_GET 捕获后返回 500 JSON → ExoPlayer 解析失败）。
        ext = (str(song.ext) or 'mp3').lstrip('.').lower()
        ext_mime = RESULT_EXT_TO_MIME.get(ext, 'application/octet-stream')

        upstream_headers = dict(entry['headers'])
        range_header = self.headers.get('Range')
        if range_header:
            upstream_headers['Range'] = range_header
        try:
            up = requests.get(url, headers=upstream_headers, cookies=entry['cookies'],
                              stream=True, timeout=(10, 30), verify=False)
        except Exception as err:
            return self._text(f'upstream error: {err}', 502)

        up_ct = (up.headers.get('Content-Type') or '').lower()
        # 1) 上游非 2xx/206 → 502
        if not (200 <= up.status_code < 300):
            print(f'[musicdl] stream reject: upstream http {up.status_code} ct={up_ct} url={url[:120]}', flush=True)
            up.close()
            return self._text(f'upstream http {up.status_code}', 502)
        # 2) 上游明确是文本类 Content-Type → 502
        if any(t in up_ct for t in ('text/html', 'text/plain', 'application/json', 'xml')):
            print(f'[musicdl] stream reject: non-audio ct={up_ct} url={url[:120]}', flush=True)
            up.close()
            return self._text(f'upstream returned non-audio content-type: {up_ct}', 502)

        # 3) peek 首块做魔数嗅探。累加读取直到攒够 512 字节或上游流自然结束——
        #    requests 对 chunked/分段上游不保证单次 iter_content 返回满 512 字节，
        #    若首块过短，sniff_media 判 MP4(需≥12)、WAV(需≥12)、MPEG-TS(需≥376) 会失败
        #    → kind='unknown' → 回退 ext_mime → 可能设错 Content-Type 致 ExoPlayer 解析失败。
        first_chunk = b''
        try:
            for chunk in up.iter_content(chunk_size=512):
                if not chunk:
                    continue
                first_chunk += chunk
                if len(first_chunk) >= 512:
                    break
        except Exception as err:
            up.close()
            return self._text(f'upstream read error: {err}', 502)
        if not first_chunk:
            print(f'[musicdl] stream reject: empty body status={up.status_code} ct={up_ct} url={url[:120]}', flush=True)
            up.close()
            return self._text('upstream returned empty body', 502)

        kind, sniff_mime = sniff_media(first_chunk)
        head_hex = first_chunk[:16].hex()
        # 诊断日志：魔数 hex / 嗅探格式 / ext 推断格式 / 最终 Content-Type / 上游 CT 一次性打全。
        print(f'[musicdl] stream sniff: status={up.status_code} head16={head_hex} '
              f'kind={kind} sniff_mime={sniff_mime} ext={ext} ext_mime={ext_mime} '
              f'up_ct={up_ct} url={url[:120]}', flush=True)

        # 文本类（HLS m3u8 / JSON / HTML）一律 502，让客户端"换源重搜"生效。
        # 注意：HLS 若确需支持，应改客户端用 HLS MediaSource，本次先以 502 防止无声卡死。
        if kind in ('hls', 'json', 'html'):
            print(f'[musicdl] stream reject: text body kind={kind} head16={head_hex} url={url[:120]}', flush=True)
            up.close()
            return self._text(f'upstream returned {kind} instead of audio', 502)

        # Content-Type 以魔数为准；魔数无法判定时回退 ext 推断（兼容未知编码）。
        ctype = sniff_mime if kind == 'audio' else ext_mime
        extra = {
            'Accept-Ranges': 'bytes',
            'Cache-Control': 'no-cache',
        }
        length = None
        # Content-Length 由 _headers() 统一发出，绝不重复传入（重复头会让 Chromium 拒绝媒体响应）。
        if 'Content-Length' in up.headers:
            try:
                length = int(up.headers['Content-Length'])
            except (ValueError, TypeError):
                pass
        if 'Content-Range' in up.headers:
            extra['Content-Range'] = up.headers['Content-Range']
        chunked = length is None
        self._headers(up.status_code, ctype, extra=extra, length=length, chunked=chunked)
        print(f'[musicdl] stream OK: ctype={ctype} chunked={chunked} length={length} ext={ext}', flush=True)
        try:
            # 先写回 peek 的首块（否则音频头部丢失导致解码失败）。
            if chunked:
                self._chunk(first_chunk)
            else:
                self.wfile.write(first_chunk)
            for chunk in up.iter_content(chunk_size=64 * 1024):
                if not chunk:
                    continue
                if chunked:
                    self._chunk(chunk)
                else:
                    self.wfile.write(chunk)
            if chunked:
                self._chunk_end()
            else:
                self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            # 客户端主动断开（正常）：不写任何响应，标记连接关闭即可。
            self.close_connection = True
        except Exception as err:
            # 上游中段网络异常（ChunkedEncodingError / ReadTimeout / ConnectionError 等）：
            # 此时 200/206 响应头与首块已写出，绝不能再写第二段响应头或 _json，否则会污染
            # 音频流或破坏 chunked 帧（旧行为冒泡到 do_GET → 500 JSON 混入音频 → 解码失败）。
            # 只打印诊断日志并关闭连接，让客户端按不完整流处理；_chunk_end 不在这里调用。
            print(f'[musicdl] stream aborted mid-way: {type(err).__name__}: {err} '
                  f'ctype={ctype} ext={ext} url={url[:120]}', flush=True)
            self.close_connection = True
        finally:
            up.close()

    def _api_cover(self, token):
        entry = REGISTRY.get(token)
        if not entry:
            return self._text('', 404)
        url = getattr(entry['song_info'], 'cover_url', None)
        if not isinstance(url, str) or not url.startswith('http'):
            return self._text('', 404)
        try:
            up = requests.get(url, headers={'User-Agent': entry['headers'].get('User-Agent', 'Mozilla/5.0')},
                              timeout=(10, 20), verify=False)
            body = up.content
            self._headers(up.status_code, up.headers.get('Content-Type', 'image/jpeg'),
                          extra={'Cache-Control': 'public, max-age=86400'}, length=len(body))
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            self.close_connection = True
        except Exception:
            self._text('', 502)

    def _api_lyric(self, token):
        entry = REGISTRY.get(token)
        if not entry:
            return self._json({'lyric': ''})
        self._json({'lyric': getattr(entry['song_info'], 'lyric', '') or ''})

    def _api_download(self, raw):
        try:
            data = json.loads(raw.decode('utf-8')) if raw else {}
        except Exception:
            data = {}
        token = data.get('token')
        entry = REGISTRY.get(token)
        if not entry:
            return self._json({'error': '曲目已过期，请重新搜索'}, 404)
        download_id = uuid.uuid4().hex[:16]
        _set_dl(download_id, status='starting', downloaded=0, total=0,
                name=str(entry['song_info'].song_name))
        threading.Thread(target=run_download, args=(download_id, token), daemon=True).start()
        self._json({'download_id': download_id})

    def _api_download_progress(self, download_id):
        self._sse_start()
        try:
            self._sse('retry: 10000\n\n')
            while True:
                rec = _get_dl(download_id)
                if not rec:
                    self._sse('event: error\ndata: {"message":"unknown download"}\n\n')
                    break
                self._sse(f'event: progress\ndata: {json.dumps(rec, ensure_ascii=False)}\n\n')
                if rec.get('status') in ('done', 'error'):
                    break
                time.sleep(0.3)
            self._chunk_end()
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            self.close_connection = True
        return

    def _api_file(self, download_id):
        rec = _get_dl(download_id)
        if not rec or rec.get('status') != 'done' or not rec.get('path'):
            return self._text('not ready', 404)
        path = rec['path']
        if not os.path.isfile(path):
            return self._text('not ready', 404)
        fname = os.path.basename(path)
        self._headers(200, 'application/octet-stream', extra={
            'Content-Disposition': "attachment; filename*=UTF-8''" + quote(fname),
        }, length=os.path.getsize(path))
        with open(path, 'rb') as fp:
            while True:
                chunk = fp.read(256 * 1024)
                if not chunk:
                    break
                self.wfile.write(chunk)


class Server(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True


def serve(web_dir, files_dir, port=5000, ready_file=None):
    configure(web_dir, files_dir, port)
    httpd = Server(('127.0.0.1', port), Handler)
    global SERVER
    SERVER = httpd
    if ready_file:
        try:
            with open(ready_file, 'w', encoding='utf-8') as fp:
                fp.write(str(os.getpid()))
        except Exception:
            pass
    print(f'[musicdl] backend listening on http://127.0.0.1:{port}', flush=True)
    try:
        httpd.serve_forever(poll_interval=0.3)
    finally:
        httpd.server_close()
