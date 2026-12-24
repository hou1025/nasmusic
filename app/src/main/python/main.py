'''Chaquopy entry point.

Kotlin calls:

    py.getModule("main").callAttr("start_server", webDir, filesDir, 5000, readyFile)

on a background thread. This call blocks for the lifetime of the process,
which is intentional: it keeps the local HTTP server (and therefore the
embedded CPython interpreter) alive while the WebView UI is showing.

Why the platformdirs patch below is required:
`modules/utils/logger.py` executes, at *class definition / import time*,

    os.makedirs(user_log_dir(appname='musicdl', appauthor='zcjin'))
    logging.basicConfig(handlers=[FileHandler(...), StreamHandler()])

On Android the default XDG/HOME paths are not writable, so importing musicdl
would crash before any of our code runs. Redirecting platformdirs first is the
least invasive fix -- the upstream source stays untouched.
'''
import os
import sys


def _prepare_environment(files_dir):
    os.makedirs(files_dir, exist_ok=True)
    log_dir = os.path.join(files_dir, 'logs')
    cache_dir = os.path.join(files_dir, 'cache')
    tmp_dir = os.path.join(files_dir, 'tmp')
    for d in (log_dir, cache_dir, tmp_dir):
        os.makedirs(d, exist_ok=True)

    os.environ['HOME'] = files_dir
    os.environ['XDG_CACHE_HOME'] = cache_dir
    os.environ['XDG_DATA_HOME'] = os.path.join(files_dir, 'data')
    os.environ['XDG_STATE_HOME'] = os.path.join(files_dir, 'state')
    os.environ['TMPDIR'] = tmp_dir
    import tempfile
    tempfile.tempdir = tmp_dir

    import platformdirs
    platformdirs.user_log_dir = lambda *a, **k: log_dir
    platformdirs.user_data_dir = lambda *a, **k: os.path.join(files_dir, 'data')
    platformdirs.user_cache_dir = lambda *a, **k: cache_dir
    platformdirs.user_config_dir = lambda *a, **k: os.path.join(files_dir, 'config')
    return log_dir


def start_server(web_dir, files_dir, port=5000, ready_file=None):
    _prepare_environment(files_dir)
    import server
    server.serve(web_dir, files_dir, int(port), ready_file)


def ping():
    '''Cheap smoke test callable from Kotlin before loading the WebView.'''
    return 'ok'
