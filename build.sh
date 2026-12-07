#!/bin/sh
# Build The Cabin Factory Android APK in Docker (Dual-Mode):
#   Clean-Room Lazy JIT APK (zero game files needed at build time):
#     ./build.sh --lazy
#   Self-Build AOT APK (precompiled ARM64 AOT + Lazy-JIT fallback from your own PC copy):
#     ./build.sh "/path/to/The Cabin Factory"
#     ./build.sh "/path/to/CabinFactory-Win64-Shipping.exe"
# Optional env: JOBS=8, FORCE=1, IMAGE=cabinfactory-build,
#               CABINFACTORY_KEYSTORE, CABINFACTORY_KEYSTORE_PASSWORD,
#               CABINFACTORY_KEY_ALIAS, CABINFACTORY_KEY_PASSWORD
set -e
ROOT=$(cd "$(dirname "$0")" && pwd)
IMAGE=${IMAGE:-cabinfactory-build}

if ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  echo "== building Docker image $IMAGE (first run only)"
  docker build -t "$IMAGE" "$ROOT/docker"
fi

if [ -z "${1:-}" ] || [ "${1:-}" = "--lazy" ]; then
  exec docker run --rm \
    -v "$ROOT":/w \
    -w /w \
    -e JOBS="${JOBS:-$(nproc 2>/dev/null || echo 8)}" \
    -e FORCE="${FORCE:-}" \
    -e CABINFACTORY_KEYSTORE="${CABINFACTORY_KEYSTORE:-}" \
    -e CABINFACTORY_KEYSTORE_PASSWORD="${CABINFACTORY_KEYSTORE_PASSWORD:-}" \
    -e CABINFACTORY_KEY_ALIAS="${CABINFACTORY_KEY_ALIAS:-}" \
    -e CABINFACTORY_KEY_PASSWORD="${CABINFACTORY_KEY_PASSWORD:-}" \
    "$IMAGE" sh tools/build.sh --lazy
fi

IN=$1
[ -e "$IN" ] || { echo "error: path does not exist: $IN"; exit 2; }
if [ -d "$IN" ]; then
  MOUNT=$(cd "$IN" && pwd)
  ARG=/game
else
  MOUNT=$(cd "$(dirname "$IN")" && pwd)
  ARG="/game/$(basename "$IN")"
fi

exec docker run --rm \
  -v "$ROOT":/w \
  -v "$MOUNT":/game:ro \
  -w /w \
  -e JOBS="${JOBS:-$(nproc 2>/dev/null || echo 8)}" \
  -e FORCE="${FORCE:-}" \
  -e CABINFACTORY_KEYSTORE="${CABINFACTORY_KEYSTORE:-}" \
  -e CABINFACTORY_KEYSTORE_PASSWORD="${CABINFACTORY_KEYSTORE_PASSWORD:-}" \
  -e CABINFACTORY_KEY_ALIAS="${CABINFACTORY_KEY_ALIAS:-}" \
  -e CABINFACTORY_KEY_PASSWORD="${CABINFACTORY_KEY_PASSWORD:-}" \
  "$IMAGE" sh tools/build.sh "$ARG"
