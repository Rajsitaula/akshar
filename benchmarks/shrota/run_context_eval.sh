#!/usr/bin/env bash
# Reproduces the FLEURS dev error analysis, A/B cross-validation, accuracy, idempotency, and
# per-segment latency measurements for NepaliVoiceContextCorrector.
# Refuses non-dev splits and prints aggregate counts and metrics only (never reference sentences).
#
# usage: benchmarks/shrota/run_context_eval.sh <fleurs-dev-store> <fleurs-root> <lm.aklm> [extra-lm.aklm ...]
set -euo pipefail

if [ $# -lt 3 ]; then
  echo "usage: $0 <fleurs-dev-store> <fleurs-root> <lm.aklm> [extra-lm.aklm ...]" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="${SHROTA_BENCH_WORK:-$ROOT/benchmarks/shrota/.work}"
mkdir -p "$WORK"

# Ensure base core and shrota-bench jars are up to date via run.sh (using cached libs when present).
SHROTA_BENCH_WORK="$WORK" "$ROOT/benchmarks/shrota/run.sh" lab >/dev/null 2>&1 || true

SER_CORE="$WORK/kotlinx-serialization-core-jvm-1.11.0.jar"
SER_JSON="$WORK/kotlinx-serialization-json-jvm-1.11.0.jar"
ORT="$WORK/onnxruntime-1.22.0.jar"
CORE_JAR="$WORK/nepali-linguistics.jar"
BENCH_JAR="$WORK/shrota-bench.jar"
EVAL_JAR="$WORK/shrota-context-eval.jar"
CP="$BENCH_JAR:$CORE_JAR:$SER_CORE:$SER_JSON:$ORT"

if [ ! -f "$EVAL_JAR" ] || [ "$ROOT/benchmarks/shrota/ShrotaContextEval.kt" -nt "$EVAL_JAR" ] || \
   [ "$BENCH_JAR" -nt "$EVAL_JAR" ] || [ "$CORE_JAR" -nt "$EVAL_JAR" ]; then
  JAVA_OPTS="${JAVA_OPTS:--Xmx1200m}" kotlinc -nowarn -cp "$CP" \
    "$ROOT/benchmarks/shrota/ShrotaContextEval.kt" -d "$EVAL_JAR"
fi

exec java ${SHROTA_BENCH_JAVA_OPTS:--Xmx1500m} -cp "$EVAL_JAR:$CP" shrotabench.ShrotaContextEvalKt "$ROOT" "$@"
