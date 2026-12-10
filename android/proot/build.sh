#!/usr/bin/env bash

set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
WORK=$HERE/work
SRC=$WORK/src
PREFIX=$WORK/prefix

PROOT_VERSION=5.1.107.92
PROOT_REPO=https://github.com/termux/proot.git
PROOT_COMMIT=7266fb3e8516535682f5a9c8f3a7e70f6506eddb # tag v5.1.107.92

SHMEM_REPO=https://github.com/termux/libandroid-shmem.git
SHMEM_COMMIT=7f0bd7e25dbdd146265aff7c6a890029e374622d # tag v0.7

TALLOC_VERSION=2.5.0
TALLOC_URL=https://www.samba.org/ftp/talloc/talloc-$TALLOC_VERSION.tar.gz
TALLOC_SHA256=912afa237510ae542a7733998eb18a12bcda35ab6729c8e2ddb43e8d0ebab007

# Same target as the Termux builds these binaries came from.
TARGET=aarch64-linux-android
API=24

PROOT_LOADER_DIR=/data/data/com.androsid/files/libexec/proot

# Where libandroid-shmem keeps its System V key links. The Termux build pointed at Termux's own tmp dir.
SHMEM_TMP_DIR=/data/data/com.androsid/files/proot-tmp

log() { printf '\n==> %s\n' "$*"; }
die() {
  printf 'error: %s\n' "$*" >&2
  exit 1
}

fetch_git() {
  local dir=$SRC/$1 url=$2 commit=$3
  if [ "$(git -C "$dir" rev-parse HEAD 2>/dev/null)" != "$commit" ]; then
    rm -rf "$dir"
    git init -q "$dir"
    git -C "$dir" fetch -q --depth 1 "$url" "$commit"
    git -C "$dir" checkout -q FETCH_HEAD
  fi
  git -C "$dir" clean -fdxq
}

fetch_talloc() {
  local tarball=$WORK/talloc-$TALLOC_VERSION.tar.gz
  [ -f "$tarball" ] || curl -fsSL --retry 3 -o "$tarball" "$TALLOC_URL"
  sha256sum -c --quiet <<<"$TALLOC_SHA256  $tarball" || {
    rm -f "$tarball"
    die "talloc tarball does not match the pinned SHA-256"
  }
  rm -rf "${SRC:?}/talloc-$TALLOC_VERSION"
  tar -xzf "$tarball" -C "$SRC"
}

build_talloc() (
  cd "$SRC/talloc-$TALLOC_VERSION"
  # waf can't run test programs when cross-compiling, so it takes its answers from here.
  cat >cross-answers.txt <<'EOF'
Checking uname sysname type: "Linux"
Checking uname machine type: "dontcare"
Checking uname release type: "dontcare"
Checking uname version type: "dontcare"
Checking simple C program: OK
building library support: OK
Checking for large file support: OK
Checking for -D_FILE_OFFSET_BITS=64: OK
Checking for WORDS_BIGENDIAN: OK
Checking for C99 vsnprintf: OK
Checking for HAVE_SECURE_MKSTEMP: OK
rpath library support: OK
-Wl,--version-script support: FAIL
Checking correct behavior of strtoll: OK
Checking correct behavior of strptime: OK
Checking for HAVE_IFACE_GETIFADDRS: OK
Checking for HAVE_IFACE_IFCONF: OK
Checking for HAVE_IFACE_IFREQ: OK
Checking getconf LFS_CFLAGS: OK
Checking for large file support without additional flags: OK
Checking for working strptime: OK
Checking for HAVE_SHARED_MMAP: OK
Checking for HAVE_MREMAP: OK
Checking for HAVE_INCOHERENT_MMAP: OK
Checking getconf large file support flags work: OK
EOF
  ./configure --disable-python --cross-compile --cross-answers=cross-answers.txt
  make -j"$JOBS"
  # The shared library has Samba's libreplace compiled in, so the archive needs it as well.
  "$AR" rcs "$PREFIX/lib/libtalloc.a" bin/default/talloc.c.*.o \
    bin/default/lib/replace/replace.c.*.o bin/default/lib/replace/closefrom.c.*.o
  install -D -m 0644 talloc.h "$PREFIX/include/talloc.h"
)

build_shmem() (
  cd "$SRC/libandroid-shmem"
  # shmem.c relies on Termux's patched NDK headers for open() and _PATH_TMP; the stock NDK has neither.
  CFLAGS="-O2 -include fcntl.h -D_PATH_TMP=\\\"$SHMEM_TMP_DIR/\\\"" make -j"$JOBS" libandroid-shmem.a
  install -D -m 0644 libandroid-shmem.a "$PREFIX/lib/libandroid-shmem.a"
  # PRoot includes <sys/shm.h> when built with libandroid-shmem; Bionic has none of its own.
  install -D -m 0644 shm.h "$PREFIX/include/sys/shm.h"
)

build_proot() (
  cd "$SRC/proot/src"
  # GIT=false: otherwise the makefile swaps VERSION for the output of `git describe`.
  # ashmem_memfd.c calls strcmp and memset without <string.h>; Termux's patched <stdio.h> includes it.
  # Since clang 16 that is an error, so make it a warning again.
  CFLAGS="-Wno-error=implicit-function-declaration" \
    CPPFLAGS="-I$PREFIX/include -DARG_MAX=131072 -DVERSION=\\\"$PROOT_VERSION\\\"" \
    LDFLAGS="-L$PREFIX/lib -llog" \
    make -j"$JOBS" proot \
    GIT=false \
    HAS_LOADER_32BIT= \
    PROOT_WITH_LIBANDROID_SHMEM=true \
    PROOT_UNBUNDLE_LOADER="$PROOT_LOADER_DIR"
)

[ $# -eq 1 ] || die "usage: $0 OUT_DIR"
# PRoot's makefile runs an awk script that uses strtonum(), which only GNU awk has.
awk 'BEGIN { exit !(strtonum("0x10") == 16) }' 2>/dev/null || die "awk must be GNU awk (install gawk)"
NDK=${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the Android NDK directory}
TOOLS=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
export CC=$TOOLS/$TARGET$API-clang AR=$TOOLS/llvm-ar
unset CFLAGS CPPFLAGS CXXFLAGS LDFLAGS
JOBS=$(nproc)

OUT=$(mkdir -p "$1" && cd "$1" && pwd)/arm64-v8a
rm -rf "$OUT" "$PREFIX"
mkdir -p "$PREFIX/lib" "$SRC"

log "fetching sources"
fetch_git proot "$PROOT_REPO" "$PROOT_COMMIT"
fetch_git libandroid-shmem "$SHMEM_REPO" "$SHMEM_COMMIT"
fetch_talloc

log "building talloc $TALLOC_VERSION"
build_talloc
log "building libandroid-shmem"
build_shmem
log "building PRoot $PROOT_VERSION"
build_proot

install -D -m 0755 "$SRC/proot/src/proot" "$OUT/libproot.so"
install -D -m 0755 "$SRC/proot/src/loader/loader" "$OUT/libproot_loader.so"
"$TOOLS/llvm-strip" --strip-unneeded "$OUT"/*.so
