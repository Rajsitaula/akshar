#!/usr/bin/env bash
# Builds and runs the Shrota voice pipeline benchmark on a desktop or single-board computer.
# Requirements: JDK 17+, kotlinc 2.x on PATH, curl. See benchmarks/shrota/README.md.
# The compiler needs more than its default heap for the linguistics module: JAVA_OPTS is set to
# -Xmx1200m for kotlinc unless the caller has set it.
#
# usage: benchmarks/shrota/run.sh --dataset <spec> [ShrotaBench options]
#        benchmarks/shrota/run.sh lab <command> [ShrotaDecoderLab options]   decoder experiments on stored
#                                                                            model output, see README.md
# The model pack, the boundary rules and the lexicon default to the files in this repository.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="${SHROTA_BENCH_WORK:-$ROOT/benchmarks/shrota/.work}"
MAVEN="https://repo1.maven.org/maven2"
mkdir -p "$WORK"

fetch() { # <relative maven path>
  local target="$WORK/$(basename "$1")"
  [ -f "$target" ] || curl -fsSL -o "$target" "$MAVEN/$1"
  echo "$target"
}

newer_than() { # <jar> <source dirs or files...>: true when the jar is missing or older than a source
  local jar="$1"
  shift
  [ ! -f "$jar" ] || [ -n "$(find "$@" -name '*.kt' -newer "$jar" -print -quit)" ]
}

SER_CORE="$(fetch org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/1.11.0/kotlinx-serialization-core-jvm-1.11.0.jar)"
SER_JSON="$(fetch org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/1.11.0/kotlinx-serialization-json-jvm-1.11.0.jar)"
ORT="$(fetch com/microsoft/onnxruntime/onnxruntime/1.22.0/onnxruntime-1.22.0.jar)"
CP="$SER_CORE:$SER_JSON:$ORT"

# The lexicon and morphology the decoder consults: the app's own linguistics module.
export JAVA_OPTS="${JAVA_OPTS:--Xmx1200m}"
CORE_SRC="$ROOT/core/nepali-linguistics/src/commonMain/kotlin"
# The desktop side of the language model reader (maps a model file); the lab's --lm needs it.
CORE_LM_JVM="$ROOT/core/nepali-linguistics/src/jvmMain/kotlin/org/akshar/linguistics/lm"
CORE_JAR="$WORK/nepali-linguistics.jar"
if newer_than "$CORE_JAR" "$CORE_SRC" "$CORE_LM_JVM"; then
  # The pack loader in the module reads its manifest with kotlinx.serialization.json.
  kotlinc -nowarn -cp "$SER_CORE:$SER_JSON" "$CORE_SRC" "$CORE_LM_JVM" -d "$CORE_JAR"
fi

VOICE="$ROOT/app/src/main/kotlin/dev/patrickgold/florisboard/ime/voice"
SRC="$VOICE/shrota"
FULL="$ROOT/app/src/shrota/kotlin/dev/patrickgold/florisboard/ime/voice/shrota"
BENCH="$ROOT/benchmarks/shrota"
BENCH_JAR="$WORK/shrota-bench.jar"
# Exactly the files the app ships, minus the Android session wrapper and its microphone.
APP_SOURCES=(
  "$SRC/ShrotaFeatures.kt" "$SRC/ShrotaCtc.kt" "$SRC/ShrotaBoundary.kt" "$SRC/ShrotaDecoder.kt"
  "$SRC/ShrotaRecognizer.kt" "$SRC/ShrotaModelPack.kt" "$SRC/ShrotaCoreLexicon.kt"
  "$SRC/ShrotaDictation.kt" "$FULL/ShrotaOrtModel.kt"
  # The text stage and the class that commits its output (used with --text-stage).
  "$VOICE/text/NepaliSpeechPostProcessor.kt" "$VOICE/text/VoiceCommitComposer.kt" "$VOICE/VoiceDictationWriter.kt"
)
BENCH_SOURCES=(
  "$BENCH/ShrotaBench.kt" "$BENCH/ShrotaBenchSupport.kt" "$BENCH/ShrotaBenchAksharTextStage.kt"
  "$BENCH/ShrotaBenchAsrStore.kt" "$BENCH/ShrotaBenchStandInLm.kt" "$BENCH/ShrotaDecoderLab.kt"
  "$BENCH/baseline/BaselineRecognizer.kt"
)
if newer_than "$BENCH_JAR" "${APP_SOURCES[@]}" "${BENCH_SOURCES[@]}" || [ "$CORE_JAR" -nt "$BENCH_JAR" ]; then
  kotlinc -nowarn -include-runtime -cp "$CP:$CORE_JAR" "${APP_SOURCES[@]}" "${BENCH_SOURCES[@]}" -d "$BENCH_JAR"
fi

MAIN=shrotabench.ShrotaBenchKt
LAB_COMMAND=()
if [ "${1:-}" = "lab" ]; then
  # The lab takes its command first and its options after it.
  MAIN=shrotabench.ShrotaDecoderLabKt
  shift
  if [ $# -gt 0 ]; then LAB_COMMAND=("$1"); shift; fi
fi

PACK="$ROOT/app/src/shrota/assets/voice/shrota"
DEFAULTS=()
case " $* " in *" --pack "*) ;; *) DEFAULTS+=(--pack "$PACK") ;; esac
case " $* " in *" --rules "*) ;; *) DEFAULTS+=(--rules "$PACK/boundary-rules.v1.json") ;; esac
case " $* " in *" --lexicon "*) ;; *) DEFAULTS+=(--lexicon "$ROOT/app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd") ;; esac

# `run.sh lab` without a command prints the lab's usage: no defaults, so that it sees no arguments.
if [ "$MAIN" = shrotabench.ShrotaDecoderLabKt ] && [ ${#LAB_COMMAND[@]} -eq 0 ]; then DEFAULTS=(); fi

# Recorded in the run-info file. Paths are written as given: keep private paths out of shared files.
export SHROTA_BENCH_GIT_COMMIT="${SHROTA_BENCH_GIT_COMMIT:-$(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo unknown)}"
export SHROTA_BENCH_COMMAND="${SHROTA_BENCH_COMMAND:-benchmarks/shrota/run.sh $*}"

exec java ${SHROTA_BENCH_JAVA_OPTS:--Xmx1500m} -cp "$BENCH_JAR:$CORE_JAR:$CP${SHROTA_BENCH_EXTRA_CP:+:$SHROTA_BENCH_EXTRA_CP}" \
  "$MAIN" "${LAB_COMMAND[@]}" "${DEFAULTS[@]}" "$@"
