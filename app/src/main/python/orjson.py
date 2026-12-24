'''Minimal pure-Python stand-in for `orjson`.

`qqutils.py` calls orjson.dumps(...).decode() / orjson.dumps(payload) (bytes)
and orjson.loads(bytes|str). orjson is a Rust extension with no Android wheel
in the Chaquopy package index, so we emulate exactly the subset musicdl uses.

Put this file at the root of src/main/python: Chaquopy adds that directory to
sys.path, so `import orjson` resolves here on Android. On desktop it is simply
shadowed by the real orjson if installed.
'''
import json as _json

# orjson exposes a few OPT_* constants; musicdl does not use them, but keep
# the surface harmless in case a future version does.
OPT_APPEND_NEWLINE = 1
OPT_INDENT_2 = 2
OPT_NAIVE_UTC = 4
OPT_NON_STR_KEYS = 8
OPT_OMIT_MICROSECONDS = 16
OPT_SERIALIZE_DATACLASS = 32
OPT_SERIALIZE_NUMPY = 64
OPT_SERIALIZE_UUID = 128
OPT_SORT_KEYS = 256
OPT_STRICT_INTEGER = 512
OPT_UTC_Z = 1024
OPT_PASSTHROUGH_DATETIME = 2048
OPT_PASSTHROUGH_SUBCLASS = 4096


class JSONEncodeError(TypeError):
    pass


class JSONDecodeError(ValueError):
    pass


def _default(obj):
    # orjson natively handles datetime/date/time/uuid/dataclass; musicdl only
    # ever passes plain dict/list/str/int/float/bool/None here.
    from dataclasses import asdict, is_dataclass
    import datetime, uuid
    if is_dataclass(obj) and not isinstance(obj, type):
        return asdict(obj)
    if isinstance(obj, (datetime.datetime, datetime.date, datetime.time)):
        return obj.isoformat()
    if isinstance(obj, uuid.UUID):
        return str(obj)
    raise JSONEncodeError(f'Type is not JSON serializable: {type(obj).__name__}')


def dumps(obj, *args, **kwargs):
    '''Return compact UTF-8 bytes, matching orjson.dumps defaults.'''
    return _json.dumps(
        obj, ensure_ascii=False, separators=(',', ':'), default=_default,
    ).encode('utf-8')


def loads(value, *args, **kwargs):
    if isinstance(value, (bytes, bytearray, memoryview)):
        value = bytes(value).decode('utf-8')
    return _json.loads(value)
