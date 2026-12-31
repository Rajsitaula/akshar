#!/usr/bin/env bash
# Copyright (C) 2026 The Akshar Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
# http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# One-command entrypoint for Akshar Kotlin linguistic engine before-and-after benchmarks.
#
# Usage:
#   benchmarks/rust-core/run.sh smoke [--raw-out-dir <dir>] [--allow-provisional]
#   benchmarks/rust-core/run.sh full  [--raw-out-dir <dir>] [--allow-provisional]
#   benchmarks/rust-core/run.sh compare --before-dir <dir> --after-dir <dir> [--workload <jsonl>] [--fail-on-parity-diff]
#   benchmarks/rust-core/run.sh compare-files --before-metrics <f> --after-metrics <f> --before-parity <p> --after-parity <p> --workload <jsonl>
#   benchmarks/rust-core/run.sh test

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

if [[ -f /home/blackkspydo/data/raj-projects/akshar-data/env.sh ]]; then
  # shellcheck disable=SC1091
  source /home/blackkspydo/data/raj-projects/akshar-data/env.sh
fi

if [[ -d /home/blackkspydo/data/.ktools/jdk-17.0.21.1+2 ]]; then
  export JAVA_HOME=/home/blackkspydo/data/.ktools/jdk-17.0.21.1+2
  export PATH="${JAVA_HOME}/bin:${PATH}"
fi

HEAVY_PREFIX=()
if command -v akshar-heavy >/dev/null 2>&1; then
  HEAVY_PREFIX=(akshar-heavy)
fi

CP_FILE="${REPO_ROOT}/core/nepali-linguistics/build/rust-bench/classpath.txt"
SCRATCH_BASE="${AKSHAR_SCRATCH:-${REPO_ROOT}/build}/rust-core"

ensure_jvm_runner() {
  local need_build=0
  if [[ ! -f "${CP_FILE}" || "${AKSHAR_BENCH_REBUILD:-0}" == "1" ]]; then
    need_build=1
  elif [[ -n "$(find "${SCRIPT_DIR}/jvm-runner/src" "${REPO_ROOT}/core/nepali-linguistics/src/commonMain" "${REPO_ROOT}/core/nepali-linguistics/src/jvmMain" "${REPO_ROOT}/core/nepali-linguistics/build.gradle.kts" \( -name '*.kt' -o -name '*.kts' \) -newer "${CP_FILE}" 2>/dev/null)" ]]; then
    need_build=1
  fi
  if [[ "${need_build}" == "1" ]]; then
    echo "Building standalone Kotlin JVM benchmark runner (:core:nepali-linguistics:prepareRustBench)..."
    (cd "${REPO_ROOT}" && "${HEAVY_PREFIX[@]}" ./gradlew -q -Pakshar.kmpOnly=true :core:nepali-linguistics:prepareRustBench)
    touch "${CP_FILE}"
  fi
}

cmd="${1:-}"
if [[ -z "${cmd}" ]]; then
  echo "Usage: $0 <smoke|full|compare|compare-files|test> [args...]" >&2
  exit 1
fi
shift

case "${cmd}" in
  smoke)
    ensure_jvm_runner
    exec "${HEAVY_PREFIX[@]}" python3 -B "${SCRIPT_DIR}/run_baseline.py" \
      --profile smoke \
      --raw-out-dir "${SCRATCH_BASE}/smoke-raw" \
      --markdown-out "${SCRATCH_BASE}/smoke-baseline.md" \
      "$@"
    ;;
  full)
    ensure_jvm_runner
    exec "${HEAVY_PREFIX[@]}" python3 -B "${SCRIPT_DIR}/run_baseline.py" \
      --profile full \
      --raw-out-dir "${SCRIPT_DIR}/raw" \
      --markdown-out "${SCRIPT_DIR}/BASELINE.md" \
      "$@"
    ;;
  compare)
    # Default workload to measured_full.jsonl (or measured_smoke.jsonl with --profile smoke).
    has_wl=0
    prof="full"
    pass_args=()
    while [[ $# -gt 0 ]]; do
      if [[ "$1" == "--workload" ]]; then
        has_wl=1
        pass_args+=("$1" "$2")
        shift 2
      elif [[ "$1" == "--profile" ]]; then
        prof="$2"
        shift 2
      else
        pass_args+=("$1")
        shift
      fi
    done
    if [[ "${has_wl}" == "0" ]]; then
      python3 -B "${SCRIPT_DIR}/generate_workloads.py" \
        --out-dir "${SCRATCH_BASE}/workloads" \
        --verify-manifest "${SCRIPT_DIR}/workloads/MANIFEST.json" >/dev/null
      exec python3 -B "${SCRIPT_DIR}/compare_builds.py" compare-dirs \
        --workload "${SCRATCH_BASE}/workloads/measured_${prof}.jsonl" "${pass_args[@]}"
    else
      exec python3 -B "${SCRIPT_DIR}/compare_builds.py" compare-dirs "${pass_args[@]}"
    fi
    ;;
  compare-files)
    exec python3 -B "${SCRIPT_DIR}/compare_builds.py" compare-files "$@"
    ;;
  test)
    exec python3 -B -m unittest discover -v -s "${SCRIPT_DIR}" -p 'test_*.py'
    ;;
  *)
    echo "Unknown subcommand: ${cmd}. Expected smoke | full | compare | compare-files | test" >&2
    exit 1
    ;;
esac
