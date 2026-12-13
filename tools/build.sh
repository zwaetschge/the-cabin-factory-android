#!/bin/sh
# One-shot Android APK build for The Cabin Factory (arm64-v8a):
#   Clean-Room Lazy JIT APK (zero game files needed at build time):
#     tools/build.sh --lazy                             -> out/TheCabinFactory-Android-Lazy-<ver>.apk
#   Self-Build AOT APK (with Lazy-JIT fallback for unharvested functions):
#     tools/build.sh "/path/to/The Cabin Factory"       -> out/TheCabinFactory-Android-AOT-<ver>.apk
#     tools/build.sh "/path/to/CabinFactory-Win64-Shipping.exe"
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

SDK=${ANDROID_SDK:-/sdk}
[ -d "$SDK/ndk/27.3.13750724" ] || { echo "ANDROID_SDK ($SDK) has no ndk/27.3.13750724"; exit 1; }
JOBS=${JOBS:-$(nproc 2>/dev/null || echo 8)}

LAZY=1
AOT_EXE=""
if [ "${1:-}" != "" ] && [ "${1:-}" != "--lazy" ]; then
  LAZY=0
  IN=$1
  if [ -f "$IN" ]; then
    AOT_EXE="$IN"
  elif [ -d "$IN" ]; then
    AOT_EXE=$(find "$IN" -maxdepth 4 -iname "CabinFactory-Win64-Shipping.exe" -type f | head -n 1)
  fi
  [ -n "$AOT_EXE" ] && [ -f "$AOT_EXE" ] || {
    echo "error: CabinFactory-Win64-Shipping.exe not found in: $IN"
    exit 1
  }
fi

echo "== 1/7 third-party sources"
sh tools/fetch_deps.sh

echo "== 2/7 build clean-room Cranelift ARM64 JIT/runtime library (libcfjit.a)"
NDK="$SDK/ndk/27.3.13750724"
export CC_aarch64_linux_android="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang"
export AR_aarch64_linux_android="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_aarch64_linux_android"
if [ ! -f jit/target/aarch64-linux-android/release/libcfjit.a ] || [ -n "${FORCE:-}" ]; then
  (cd jit && cargo build --release --target aarch64-linux-android --lib)
fi

CF_AOT_BUNDLE=""
if [ "$LAZY" = "0" ]; then
  echo "== 3/7 AOT cross-compile CabinFactory-Win64-Shipping.exe -> ARM64 bundle (Cranelift AOT)"
  (cd jit && cargo build --release --bin cf-aot)
  mkdir -p "$ROOT/build/aot"
  CF_AOT_BUNDLE="$ROOT/build/aot/cf_aot_arm64.bin"
  "$ROOT/jit/target/release/cf-aot" "$AOT_EXE" "$CF_AOT_BUNDLE" --target aarch64 --jobs "$JOBS"
else
  echo "== 3/7 skipping AOT bundle (--lazy clean-room build)"
fi

echo "== 4/7 prepare DXVK Native D3D11 & compile built-in Vulkan shaders"
SRC=build/dxvk-src
if [ ! -f "$SRC/PREPARE_SHA256" ] || [ "$(cat "$SRC/PREPARE_SHA256")" != "$(sha256sum gfx/dxvk/prepare.py | cut -d' ' -f1)" ]; then
  git config --global --add safe.directory '*' 2>/dev/null || true
  python3 gfx/dxvk/prepare.py third_party/dxvk-native "$SRC"
  python3 gfx/dxvk/shaders.py "$SRC"
fi

echo "== 5/7 compile native Android libraries (arm64-v8a)"
JOBS="$JOBS" W64_LAZY_JIT=1 CF_AOT_BUNDLE="$CF_AOT_BUNDLE" sh tools/build_android_so.sh

echo "== 6/7 generate procedural launcher icons"
if [ ! -f android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png ] || [ ! -f docs/icon_512.png ]; then
  python3 tools/make_icon.py android/app/src/main/res
fi

echo "== 7/7 build & sign APK"
if [ -z "${CABINFACTORY_KEYSTORE:-}" ]; then
  KS="$ROOT/work/release.keystore"
  mkdir -p "$ROOT/work"
  if [ ! -f "$KS" ]; then
    keytool -genkeypair -v -keystore "$KS" -storepass android -keypass android \
      -alias cabinfactory -keyalg RSA -keysize 2048 -validity 10000 \
      -dname "CN=CabinFactoryAndroid, O=LocalBuild" >/dev/null 2>&1
  fi
  export CABINFACTORY_KEYSTORE="$KS" CABINFACTORY_KEYSTORE_PASSWORD=android CABINFACTORY_KEY_ALIAS=cabinfactory CABINFACTORY_KEY_PASSWORD=android
fi
export CABINFACTORY_LAZY_JIT="$LAZY"
echo "sdk.dir=$SDK" > android/local.properties
rm -rf android/app/build/outputs/apk android/app/build/intermediates/apk
(cd android && sh ./gradlew -q --no-daemon assembleRelease)
VER=$(grep -o 'versionName = "[^"]*"' android/app/build.gradle.kts | cut -d'"' -f2)
mkdir -p out
if [ "$LAZY" = "1" ]; then
  OUT="out/TheCabinFactory-Android-Lazy-$VER.apk"
else
  OUT="out/TheCabinFactory-Android-AOT-$VER.apk"
fi
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -n1)
ALN="$OUT.aligned"
"$BT/zipalign" -f -P 16 4 android/app/build/outputs/apk/release/app-release.apk "$ALN"
"$BT/apksigner" sign \
  --ks "$CABINFACTORY_KEYSTORE" --ks-key-alias "$CABINFACTORY_KEY_ALIAS" \
  --ks-pass "pass:$CABINFACTORY_KEYSTORE_PASSWORD" --key-pass "pass:$CABINFACTORY_KEY_PASSWORD" \
  --min-sdk-version 24 --v1-signing-enabled false --v2-signing-enabled true \
  --v3-signing-enabled true --v4-signing-enabled false --out "$OUT" "$ALN"
rm -f "$ALN"
"$BT/zipalign" -c -P 16 4 "$OUT"
"$BT/apksigner" verify --print-certs "$OUT"
(cd out && sha256sum "$(basename "$OUT")" > SHA256SUMS.txt)
ls -lh "$OUT"
cat out/SHA256SUMS.txt
echo "done. Install with: adb install -r $OUT"
