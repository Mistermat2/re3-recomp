"""Lift the user's own GOG ResidentEvil3.exe (or RE3_MERCE.exe, The Mercenaries) to C with pcrecomp.

Usage: python tools/lift.py [--merce] [game_dir] [pcrecomp_dir]
  --merce      RE3_MERCE.exe into gen/merce/ instead of ResidentEvil3.exe into gen/
  game_dir     default: C:/Program Files/GOG Galaxy/Games/Resident Evil 3
  pcrecomp_dir default: C:/Users/<you>/dev-tools/pcrecomp

pcrecomp: this project's own patched copy in build/pcrecomp, made by tools/pcrecomp.sh from the
checkout (pcrecomp_dir); the checkout is left as it is.

Writes gen/pe.json, gen/functions.json, gen/import_stubs.c and gen/c/*.c (git-ignored: the
output is derived from the game and is never committed or shared). Run it with the project's
venv (capstone + pefile installed): .venv/Scripts/python.exe tools/lift.py
"""
import hashlib
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MERCE = '--merce' in sys.argv[1:]
ARGS = [a for a in sys.argv[1:] if a != '--merce']
GAME = ARGS[0] if len(ARGS) > 0 else r'C:/Program Files/GOG Galaxy/Games/Resident Evil 3'
PCRECOMP = ARGS[1] if len(ARGS) > 1 else os.path.expanduser('~/dev-tools/pcrecomp')
# The GOG build this project was checked against (docs/feasibility.md).
GOG_SIZE_OF_IMAGE = 0x667000
# Functions reached only through pointer tables in the game's data, which pcrecomp's scan
# misses (patches/pcrecomp-0005-lift-seeds.patch adds --seed). Unlifted, a call to one does
# nothing ("ICALL: unresolved VA" in re3.log). Found by listing the data's code pointers that
# land outside every lifted function; the 16-byte-aligned ones after padding are these.
SEEDS = [
    0x4A9990,  # per-enemy-type handler (table 0x52DCEC, type 7): unresolved in re3.log when Nemesis first attacked
    0x498CF0,  # an enemy-work handler of the same shape
    0x43DD90,  # sets four pointers at 0xA5C884, then jumps to 0x42AFD0
]
# The same for RE3_MERCE.exe (its own build of the game: the code is laid out differently).
MERCE_SEEDS = [
    0x43DDE0,  # ResidentEvil3.exe's 0x43DD90 (the others above its scan finds by itself)
]


def find_bash():
    for c in (r'C:/Program Files/Git/bin/bash.exe', r'C:/Program Files/Git/usr/bin/bash.exe', 'bash', 'sh'):
        if os.path.isabs(c) and not os.path.isfile(c):
            continue
        return c
    return 'sh'


def main():
    exe = os.path.join(GAME, 'RE3_MERCE.exe' if MERCE else 'ResidentEvil3.exe')
    seeds = MERCE_SEEDS if MERCE else SEEDS
    data = open(exe, 'rb').read()
    pe = int.from_bytes(data[0x3C:0x40], 'little')
    size_of_image = int.from_bytes(data[pe + 0x50:pe + 0x54], 'little')
    print(f'{exe}\n  sha1 {hashlib.sha1(data).hexdigest()}  SizeOfImage {size_of_image:#x}')
    if size_of_image != GOG_SIZE_OF_IMAGE:
        sys.exit('Not the GOG build this project supports (the Steam build is DRM-wrapped).')
    # pcrecomp with the fixes in patches/ (the lifter's loop yield among them), as
    # tools/build_android.sh uses it.
    pcrecomp = subprocess.run([find_bash(), os.path.join(HERE, 'tools', 'pcrecomp.sh')],
                              env=dict(os.environ, PCRECOMP=PCRECOMP),
                              check=True, capture_output=True, text=True).stdout.strip().splitlines()[-1]
    gen = os.path.join(HERE, 'gen', 'merce') if MERCE else os.path.join(HERE, 'gen')
    os.makedirs(gen, exist_ok=True)
    # The app's setup screen only accepts this exact exe (the build's libmain.so is made from it).
    with open(os.path.join(gen, 'exe.sha256'), 'w') as f:
        f.write(hashlib.sha256(data).hexdigest() + '\n')
    subprocess.run([sys.executable, '-m', 'tools', exe, '--all',
                    '--output', os.path.join(gen, 'c'),
                    '--pe-json', os.path.join(gen, 'pe.json'),
                    '--functions-json', os.path.join(gen, 'functions.json'),
                    '--stubs', os.path.join(gen, 'import_stubs.c')]
                   + [a for va in seeds for a in ('--seed', f'{va:x}')],
                   cwd=pcrecomp, check=True)


if __name__ == '__main__':
    main()
