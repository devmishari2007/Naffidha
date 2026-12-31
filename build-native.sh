#!/usr/bin/env bash
# Build lib/arm64-v8a/libnaffidha_local.so (llama.cpp MIT, pinned).
set -euo pipefail
cd "$(dirname "$0")"
PIN=e7cf044795a45a80a7882f2399a462ab7135e521
if [ ! -d native/llama.cpp/.git ]; then
  git clone https://github.com/ggml-org/llama.cpp.git native/llama.cpp
fi
git -C native/llama.cpp checkout -q "$PIN"
NDK="${ANDROID_NDK_HOME:-${ANDROID_HOME:-$HOME/Android/Sdk}/ndk/29.0.14206865}"
cmake -S native -B native/build-arm64 \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-30 \
  -DCMAKE_BUILD_TYPE=Release
cmake --build native/build-arm64 -j4
mkdir -p native/prebuilt/arm64-v8a
cp native/build-arm64/libnaffidha_local.so native/prebuilt/arm64-v8a/
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" \
  native/prebuilt/arm64-v8a/libnaffidha_local.so
ls -lh native/prebuilt/arm64-v8a/libnaffidha_local.so
