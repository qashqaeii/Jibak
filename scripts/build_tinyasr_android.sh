#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
command -v cargo >/dev/null || { echo "Rust cargo is required for TinyASR native build" >&2; exit 1; }
command -v cargo-ndk >/dev/null || { echo "Install cargo-ndk for TinyASR Android build" >&2; exit 1; }
mkdir -p app/build/generated/tinyasr/jniLibs
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o app/build/generated/tinyasr/jniLibs \
  build --manifest-path native/tinyasr-jni/Cargo.toml --release
for arch in arm64-v8a armeabi-v7a x86_64; do
  test -s "app/build/generated/tinyasr/jniLibs/$arch/libjibik_tinyasr.so"
done
