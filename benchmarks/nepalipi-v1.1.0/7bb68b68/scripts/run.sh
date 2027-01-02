#!/usr/bin/env bash
# Runs the Akshar engine over the Nepalipi v1.1.0 inputs on a desktop JVM and scores the output.
# Needs: this repository at 7bb68b68 (AKSHAR), which holds the model, the benchmark at tag v1.1.0 (BENCH), Java 17, kotlinc, Node 22, Python 3,
# and LIBS with kotlinx-serialization-core and -json 1.11.0, kotlinx-coroutines-core and onnxruntime 1.22.0 (JVM jars).
set -euo pipefail
: "${AKSHAR:?}" "${BENCH:?}" "${LIBS:?}" "${KOTLIN_STDLIB:?}"
H=$(cd "$(dirname "$0")" && pwd); OUT=${OUT:-$PWD/out}; mkdir -p "$OUT"; D=$AKSHAR/app/src/main/assets/ime/dict
MODEL=$AKSHAR/app/src/neuralModel/assets/ime/translit/tlm-v11; LM=$AKSHAR/app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm
(cd "$AKSHAR" && ./gradlew :core:nepali-linguistics:jvmJar)
CP=$AKSHAR/core/nepali-linguistics/build/libs/nepali-linguistics-jvm.jar:$KOTLIN_STDLIB:$(echo "$LIBS"/*.jar | tr ' ' ':')
kotlinc -cp "$CP" "$H/OrtSeq2SeqRuntime.kt" "$H/NeuralEval.kt" -d "$OUT/eval.jar"
python3 "$H/convert.py" inputs "$BENCH" "$OUT"
for m in "nepali all-nepali" "normal mixed"; do set -- $m; mkdir -p "$OUT/$2"
  for k in words tokens; do
    java -Xmx700m -cp "$OUT/eval.jar:$CP" org.akshar.research.parity.NeuralEvalKt "$D/ne_NP/akshar_ne_v1.akd" \
      "$D/en_US/akshar_en_v1.tsv" "$D/ne_NP/akshar_ne_aliases_v1.tsv" "$MODEL" "$1" words "$OUT/$k.tsv" \
      "$OUT/$2/$k.jsonl" "$OUT/$2/$k-run.json" engine=primary roman="$D/ne_NP/akshar_ne_roman_v1.tsv" \
      names="$D/names/akshar_names_v1.txt" lm="$LM"
  done
  python3 "$H/convert.py" outputs "$OUT/$2"
  (cd "$BENCH" && node score.mjs "$OUT/$2/predictions.json" > "$OUT/$2/report.json" &&
    node score-sentences.mjs "$OUT/$2/token-predictions.json" --mode word-composition > "$OUT/$2/composition-report.json")
done
