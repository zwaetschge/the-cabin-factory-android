#!/bin/sh
# Build Clean-Room Lazy JIT Android APK for The Cabin Factory in Docker (no PC files needed at build time):
#   ./build.sh --lazy
set -e
ROOT=$(cd "$(dirname "$0")" && pwd)
IMAGE=${IMAGE:-cabinfactory-build}

if ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  echo "== building Docker image $IMAGE (first run only)"
  docker build -t "$IMAGE" "$ROOT/docker"
fi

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
