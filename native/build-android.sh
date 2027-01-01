#!/usr/bin/env bash
set -euo pipefail

source_dir=$1
ndk_dir=$2
output_dir=$3
export CARGO_TARGET_DIR=$4

case "$(uname -s)" in
    Linux) host=linux-x86_64 ;;
    Darwin) host=darwin-x86_64 ;;
    *) echo "Build TinyASR on Linux or macOS with Rust and the Android NDK." >&2; exit 1 ;;
esac
toolchain="$ndk_dir/toolchains/llvm/prebuilt/$host/bin"
cd "$source_dir"
cargo build --manifest-path "$source_dir/tinyasr/Cargo.toml" --offline --locked \
  --release --features c-api --target aarch64-linux-android
mkdir -p "$output_dir/arm64-v8a"
"$toolchain/clang++" --target=aarch64-linux-android26 -shared -O2 -std=c++17 \
  -fvisibility=hidden -static-libstdc++ -Wl,--exclude-libs,ALL -Wl,--no-undefined \
  -Wl,-z,max-page-size=16384 -Wl,-soname,libpocketflow_tinyasr.so \
  -I"$source_dir/tinyasr/include" "$source_dir/file_inference.cpp" "$source_dir/android_jni.cpp" \
  "$CARGO_TARGET_DIR/aarch64-linux-android/release/libtinyasr.a" -ldl -lm -llog \
  -o "$output_dir/arm64-v8a/libpocketflow_tinyasr.so"
