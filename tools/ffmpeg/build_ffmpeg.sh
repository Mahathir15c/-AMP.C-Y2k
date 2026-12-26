#!/bin/bash
# Builds minimal static audio libraries from librempeg (GPL-3.0-or-later FFmpeg fork, pinned): AC-3, E-AC-3, TrueHD and AC-4.
# usage: build_ffmpeg.sh <out-dir> [android-ndk-dir abi]     (no NDK = host build, used by the desktop test)
set -e
OUT=$(mkdir -p "$1" && cd "$1" && pwd); NDK="$2"; ABI="$3"
REV=20caceee55e5eec77edcd7e710696479c76e8130
SRC="${FFMPEG_SRC:-$OUT/../librempeg}"
if [ ! -f "$SRC/configure" ]; then
  git init -q "$SRC"
  git -C "$SRC" fetch -q --depth 1 https://github.com/librempeg/librempeg.git $REV
  git -C "$SRC" checkout -q FETCH_HEAD
fi
SRC=$(cd "$SRC" && pwd)
COMMON=(--prefix="$OUT" --disable-everything --disable-programs --disable-doc --disable-network --disable-autodetect
  --enable-gpl --enable-version3 --disable-avdevice --disable-swscale --enable-static --disable-shared --enable-pic --disable-asm
  --enable-decoder=ac3,eac3,truehd,mlp,ac4
  --enable-demuxer=mov,matroska,ac3,eac3,truehd,mlp,ac4
  --enable-parser=ac3,mlp,ac4
  --enable-protocol=file,fd)
if [ -n "$NDK" ]; then
  TC=$(echo "$NDK"/toolchains/llvm/prebuilt/*)
  case "$ABI" in
    arm64-v8a) ARCH=aarch64; TRIPLE=aarch64-linux-android34 ;;
    x86_64)    ARCH=x86_64;  TRIPLE=x86_64-linux-android34 ;;
    *) echo "unknown ABI $ABI"; exit 2 ;;
  esac
  CROSS=(--enable-cross-compile --target-os=android --arch=$ARCH --cc="$TC/bin/$TRIPLE-clang" --cxx="$TC/bin/$TRIPLE-clang++"
         --ar="$TC/bin/llvm-ar" --ranlib="$TC/bin/llvm-ranlib" --strip="$TC/bin/llvm-strip" --nm="$TC/bin/llvm-nm")
else
  CROSS=()
fi
B=$(mktemp -d); cd "$B"
"$SRC/configure" "${COMMON[@]}" "${CROSS[@]}" > "$OUT/configure.log" 2>&1 || { tail -30 "$OUT/configure.log" ffbuild/config.log; exit 1; }
make -j"$(nproc)" > "$OUT/make.log" 2>&1 || { grep -m20 -B3 'error' "$OUT/make.log"; tail -20 "$OUT/make.log"; exit 1; }
make install > /dev/null
rm -rf "$B"
echo "librempeg $REV ($ABI) -> $OUT"
