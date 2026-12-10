#!/bin/sh
# Make this project's own copy of pcrecomp in build/pcrecomp: the committed source of the
# pcrecomp checkout (PCRECOMP, default dev-tools/pcrecomp in your home folder) with
# patches/pcrecomp-*.patch applied. The checkout itself is never changed, so other projects
# that use it (and their own patches) are unaffected. The copy is made again whenever the
# checkout's commit or a patch changes. Prints the copy's path.
#
# Used by tools/lift.py and tools/build_android.sh.
set -eu
HERE=$(cd "$(dirname "$0")/.." && (pwd -W 2>/dev/null || pwd))
DEV_TOOLS=${DEV_TOOLS:-$(cd ~ && (pwd -W 2>/dev/null || pwd))/dev-tools}
PCRECOMP=${PCRECOMP:-$DEV_TOOLS/pcrecomp}
DST="$HERE/build/pcrecomp"
STAMP="$DST/.git/re3-stamp"

want=$( { git -C "$PCRECOMP" rev-parse HEAD; cat "$HERE"/patches/pcrecomp-*.patch; } | sha256sum | cut -c1-64)
if [ -f "$STAMP" ] && [ "$(cat "$STAMP")" = "$want" ]; then echo "$DST"; exit 0; fi

rm -rf "$DST"
mkdir -p "$DST"
git -C "$PCRECOMP" -c core.autocrlf=false archive --format=tar HEAD | tar -x -C "$DST"
# The copy is a repository of its own: inside this project's repository, git apply would skip
# every path outside the current folder without a word. Its first commit is the checkout's
# source and each patch is a commit after it, so `git -C build/pcrecomp diff` shows only work in
# progress: a new patch is that diff.
commit() { git -C "$DST" add -A && git -C "$DST" -c user.name=re3-recomp -c user.email=re3-recomp@localhost commit -q -m "$1"; }
git -C "$DST" init -q
git -C "$DST" config core.autocrlf false
commit "pcrecomp $(git -C "$PCRECOMP" rev-parse --short HEAD)"
for p in "$HERE"/patches/pcrecomp-*.patch; do
  git -C "$DST" apply --whitespace=nowarn "$p" || { echo "patch does not apply to pcrecomp $(git -C "$PCRECOMP" rev-parse --short HEAD): $p" >&2; exit 1; }
  commit "$(basename "$p")"
  echo "applied $(basename "$p")" >&2
done
# A new patch: change files in build/pcrecomp, then git -C build/pcrecomp diff > patches/pcrecomp-NNNN-name.patch
# (the copy is made again from the patches once that file exists).
echo "$want" > "$STAMP"
echo "$DST"
