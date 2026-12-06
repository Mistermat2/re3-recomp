"""Unpack .deb files (ar archive with data.tar.*) into a folder.

Usage: python tools/undeb.py <folder of .deb files> <out folder>
Used by tools/pack_ondevice.py for the Termux packages (clang, Python, capstone) the on-device
build runs on.
"""
import io
import os
import sys
import tarfile


def undeb(path, dst):
    b = open(path, 'rb').read()
    if b[:8] != b'!<arch>\n':
        raise SystemExit(f'{path}: not a .deb')
    p = 8
    while p < len(b):
        name = b[p:p + 16].decode().strip().rstrip('/')
        size = int(b[p + 48:p + 58])
        data = b[p + 60:p + 60 + size]
        p += 60 + size + (size & 1)
        if name.startswith('data.tar'):
            with tarfile.open(fileobj=io.BytesIO(data)) as t:
                t.extractall(dst, filter='tar')


def main():
    src, dst = sys.argv[1], sys.argv[2]
    for f in sorted(os.listdir(src)):
        if f.endswith('.deb'):
            undeb(os.path.join(src, f), dst)
            print('unpacked', f)


if __name__ == '__main__':
    main()
