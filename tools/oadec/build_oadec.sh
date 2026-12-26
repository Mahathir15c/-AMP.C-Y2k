#!/bin/bash
# Builds oadec (GPL-3.0-only, https://github.com/blast1see/oadec) as a standalone decoder process for AMP.C.
# usage: build_oadec.sh <out-file> [android-ndk-dir abi]     (no NDK = host build, used by the desktop test)
set -e
OUT=$(mkdir -p "$(dirname "$1")" && cd "$(dirname "$1")" && pwd)/$(basename "$1"); NDK="$2"; ABI="$3"
REV=2f6a5920a507216b60b0590f6ab2bc2bc1c8908e
. "$(cd "$(dirname "$0")/.." && pwd)/versions.env"      # RUST_VERSION, ANDROID_NDK_VERSION
command -v rustup >/dev/null && export RUSTUP_TOOLCHAIN=$RUST_VERSION
if [ -n "$NDK" ]; then
  command -v rustup >/dev/null || { echo "rustup missing: install it from https://rustup.rs"; exit 1; }
  grep -q "^Pkg.Revision *= *$ANDROID_NDK_VERSION\$" "$NDK/source.properties" || { echo "need NDK $ANDROID_NDK_VERSION, got $NDK"; exit 1; }
fi
SRC="${OADEC_SRC:-${TMPDIR:-/tmp}/oadec-$REV}"
[ -f "$SRC/Cargo.toml" ] || git clone -q https://github.com/blast1see/oadec "$SRC"
git -C "$SRC" checkout -q $REV      # an old checkout must not be built by mistake
command -v cargo >/dev/null || { echo "cargo missing: install Rust from https://rustup.rs"; exit 1; }
cd "$SRC"
if [ -n "$NDK" ]; then
  case "$ABI" in
    arm64-v8a) T=aarch64-linux-android ;;
    x86_64)    T=x86_64-linux-android ;;
    *) echo "unknown ABI $ABI"; exit 2 ;;
  esac
  rustup target add --toolchain $RUST_VERSION $T
  CC=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin/${T}34-clang)
  VAR=CARGO_TARGET_$(echo $T | tr 'a-z-' 'A-Z_')_LINKER
  export $VAR="$CC"
  RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" cargo build --release --locked -p oadec-cli --target $T
  cp "target/$T/release/oadec" "$OUT"
else
  cargo build --release --locked -p oadec-cli ${OADEC_CARGO_FLAGS:-}
  cp target/release/oadec "$OUT"
fi
echo "oadec $REV -> $OUT"
