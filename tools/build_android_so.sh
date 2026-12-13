#!/bin/sh
# Build libmain.so + libSDL3.so for arm64-v8a with the NDK and copy them into jniLibs.
# env: ANDROID_SDK (default /sdk), JOBS (default 14), CF_AOT_BUNDLE (optional .bin path for AOT)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SDK=${ANDROID_SDK:-/sdk}
NDK=$SDK/ndk/27.3.13750724
CMAKE=$SDK/cmake/3.31.6/bin/cmake
if [ -n "${CF_AOT_BUNDLE:-}" ]; then
  BD=$ROOT/build/android-aot
  AOT_ARG="-DCF_AOT_BUNDLE=$CF_AOT_BUNDLE"
else
  BD=$ROOT/build/android-lazy
  AOT_ARG="-DCF_AOT_BUNDLE="
fi
mkdir -p "$BD"
$CMAKE -S "$ROOT/android/native" -B "$BD" -G Ninja -DCMAKE_MAKE_PROGRAM="$SDK/cmake/3.31.6/bin/ninja" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 \
  -DANDROID_STL=c++_static -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release -DW64_LAZY_JIT=ON "$AOT_ARG" > "$BD.cmake.log" 2>&1 || { tail -30 "$BD.cmake.log"; exit 1; }
if [ $# -gt 0 ]; then "$SDK/cmake/3.31.6/bin/ninja" -C "$BD" -j"${JOBS:-14}" "$@"; exit $?; fi
"$SDK/cmake/3.31.6/bin/ninja" -C "$BD" -j"${JOBS:-14}"
J="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$J"
S="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
"$S" --strip-unneeded -o "$J/libmain.so" "$BD/libmain.so"
"$S" --strip-unneeded -o "$J/libSDL3.so" "$(find "$BD" -name libSDL3.so | head -1)"
if [ -d "$BD/adrenotools" ]; then
  "$SDK/cmake/3.31.6/bin/ninja" -C "$BD" -j"${JOBS:-14}" main_hook file_redirect_hook gsl_alloc_hook hook_impl
  for h in libmain_hook.so libfile_redirect_hook.so libgsl_alloc_hook.so libhook_impl.so; do
    SRC=$(find "$BD/adrenotools" -name "$h" | head -n1)
    [ -n "$SRC" ] && "$S" --strip-unneeded -o "$J/$h" "$SRC"
  done
fi
rm -f "$J/libvulkan_turnip.so"
ls -lh "$J"
