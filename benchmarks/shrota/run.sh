#!/usr/bin/env bash
# Builds and runs the Shrota voice pipeline benchmark on a desktop or single-board computer.
# Requirements: JDK 17+, kotlinc 2.x on PATH, curl. See benchmarks/shrota/README.md.
set -euo pipefail

if [ "$#" -lt 3 ]; then
  echo "usage: $0 <pack-dir> <boundary-rules.json> <samples-dir> [threads] [mel-ref.f32]" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="${SHROTA_BENCH_WORK:-$ROOT/benchmarks/shrota/.work}"
MAVEN="https://repo1.maven.org/maven2"
mkdir -p "$WORK"

fetch() { # <relative maven path>
  local target="$WORK/$(basename "$1")"
  [ -f "$target" ] || curl -fsSL -o "$target" "$MAVEN/$1"
  echo "$target"
}

SER_CORE="$(fetch org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/1.11.0/kotlinx-serialization-core-jvm-1.11.0.jar)"
SER_JSON="$(fetch org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/1.11.0/kotlinx-serialization-json-jvm-1.11.0.jar)"
ORT="$(fetch com/microsoft/onnxruntime/onnxruntime/1.22.0/onnxruntime-1.22.0.jar)"
CP="$SER_CORE:$SER_JSON:$ORT"

SRC="$ROOT/app/src/main/kotlin/dev/patrickgold/florisboard/ime/voice/shrota"
FULL="$ROOT/app/src/shrota/kotlin/dev/patrickgold/florisboard/ime/voice/shrota"
kotlinc -nowarn -include-runtime -cp "$CP" \
  "$SRC/ShrotaFeatures.kt" "$SRC/ShrotaCtc.kt" "$SRC/ShrotaBoundary.kt" \
  "$SRC/ShrotaRecognizer.kt" "$SRC/ShrotaModelPack.kt" \
  "$FULL/ShrotaOrtModel.kt" "$ROOT/benchmarks/shrota/ShrotaBench.kt" \
  -d "$WORK/shrota-bench.jar"

exec java -cp "$WORK/shrota-bench.jar:$CP" ShrotaBenchKt "$@"
