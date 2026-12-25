#!/usr/bin/env bash
# Builds the Rust core for Android and drops the .so files into app/src/main/jniLibs.
# Needs: rustup targets + cargo-ndk + ANDROID_NDK_HOME (all preinstalled/installed by CI).
set -euo pipefail
cd "$(dirname "$0")/../core"

rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
command -v cargo-ndk >/dev/null 2>&1 || cargo install cargo-ndk --locked

# Google Play needs native libraries aligned for 16 KB memory pages.
export RUSTFLAGS="${RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384"

cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 \
  -o ../app/src/main/jniLibs build --release

echo "✔ Rust libraries:"
find ../app/src/main/jniLibs -name '*.so' -exec ls -lh {} \;
