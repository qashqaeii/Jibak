#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
command -v cargo >/dev/null || { echo "Rust cargo is required for TinyASR native build" >&2; exit 1; }
command -v cargo-ndk >/dev/null || { echo "Install cargo-ndk for TinyASR Android build" >&2; exit 1; }
root="$PWD"
output="$root/app/build/generated/tinyasr/jniLibs"
mkdir -p "$output"
# Remove stale 32-bit artifacts from previous builds.
rm -rf "$output/armeabi-v7a"
# cargo-ndk invokes cargo metadata before forwarding build options, so it must
# run from the wrapper crate directory (not the Android Gradle project root).
cd native/tinyasr-jni
cargo ndk -t arm64-v8a -t x86_64 -o "$output" build --release
for arch in arm64-v8a x86_64; do
  test -s "$output/$arch/libjibik_tinyasr.so"
done
