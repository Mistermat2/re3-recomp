"""Make the APK's launcher icon from the user's own GOG install: the game's icon
(goggame-*.ico, a 256 px PNG inside) on a dark tile, as Android resources.

Usage: python tools/game_icon.py [game_dir] [out_res_dir]
  game_dir     default: C:/Program Files/GOG Galaxy/Games/Resident Evil 3
  out_res_dir  default: build/gameres (next to build/jniLibs; never committed or shared)

The Gradle build uses the icon when out_res_dir exists, else the drawn one in res/.
"""
import glob
import os
import shutil
import struct
import sys

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GAME = sys.argv[1] if len(sys.argv) > 1 else r'C:/Program Files/GOG Galaxy/Games/Resident Evil 3'
OUT = sys.argv[2] if len(sys.argv) > 2 else os.path.join(HERE, 'build', 'gameres')

ADAPTIVE = '''<?xml version="1.0" encoding="utf-8"?>
<!-- Made by tools/game_icon.py from the user's own GOG install. -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_game_background" />
    <!-- the round badge (85% of its picture) just inside the 66 dp safe zone, so no launcher shape cuts it -->
    <foreground>
        <inset android:drawable="@drawable/ic_game_badge" android:inset="15dp" />
    </foreground>
</adaptive-icon>
'''
COLORS = '''<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_game_background">#FF0D0B0C</color>
</resources>
'''


def biggest_png(path):
    d = open(path, 'rb').read()
    _, kind, n = struct.unpack_from('<HHH', d, 0)
    best = None
    for i in range(n):
        w, h, _, _, _, _, size, off = struct.unpack_from('<BBBBHHII', d, 6 + 16 * i)
        w = w or 256
        if d[off:off + 8] == b'\x89PNG\r\n\x1a\n' and (best is None or w > best[0]):
            best = (w, d[off:off + size])
    return best[1] if best else None


def main():
    icons = sorted(glob.glob(os.path.join(GAME, 'goggame-*.ico')))
    png = biggest_png(icons[0]) if icons else None
    if os.path.isdir(OUT):
        shutil.rmtree(OUT)
    if png is None:
        print('no game icon found in', GAME, '- the APK keeps its drawn icon')
        return
    for sub, name, data in (('drawable-nodpi', 'ic_game_badge.png', png),
                            ('mipmap-anydpi-v26', 'ic_game.xml', ADAPTIVE.encode()),
                            ('values', 'ic_game_colors.xml', COLORS.encode())):
        os.makedirs(os.path.join(OUT, sub), exist_ok=True)
        open(os.path.join(OUT, sub, name), 'wb').write(data)
    print('game icon from', os.path.basename(icons[0]), '->', OUT)


if __name__ == '__main__':
    main()
