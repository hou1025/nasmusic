'''initialize

Android trimmed build: only the four Chinese mainland sources used by the
web player are registered. The upstream file eagerly imports all 30+ source
clients (Apple / SoundCloud / Deezer / YouTube ...), which would pull in
pywidevine, nodejs-wheel, av and ffmpeg command lines that do not exist on
Android. Keeping this registry small is what makes the Chaquopy build work.
'''
from .qq import QQMusicClient
from .kuwo import KuwoMusicClient
from .migu import MiguMusicClient
from .netease import NeteaseMusicClient
from ..utils import BaseModuleBuilder
from .base import BaseMusicClient, BaseMusicClientKwargs


'''MusicClientBuilder'''
class MusicClientBuilder(BaseModuleBuilder):
    REGISTERED_MODULES = {
        'MiguMusicClient': MiguMusicClient,
        'NeteaseMusicClient': NeteaseMusicClient,
        'KuwoMusicClient': KuwoMusicClient,
        'QQMusicClient': QQMusicClient,
    }


'''BuildMusicClient'''
BuildMusicClient = MusicClientBuilder().build
