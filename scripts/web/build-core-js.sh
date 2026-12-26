#!/usr/bin/env bash
# Builds the website's copy of the linguistic engine from core/nepali-linguistics: the JavaScript
# modules with their types and manifest, and the dictionaries. The results are committed, because
# the website's own build has neither a JDK nor the engine sources.
#
#   scripts/web/build-core-js.sh           write the files
#   scripts/web/build-core-js.sh --check   build, write nothing, fail when the committed files differ
#
# Needs JDK 17, Node.js 22 and `npm ci` in website/ (for its pinned esbuild). No Android SDK.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$root"

if [[ ! -x website/node_modules/.bin/esbuild ]]; then
  echo "esbuild is missing: run 'npm ci' in website/ first." >&2
  exit 1
fi

core_hash="$(node --input-type=module -e "
  import { coreHashes } from './scripts/web/core-hash.mjs';
  console.log(coreHashes('.').commonMainSha256.slice(0, 8));")"

# One ES module per Kotlin file, so that the bundler can leave out what the typing module never uses.
# Gradle's own check of the type definitions is skipped: it installs npm packages and leaves a lock file
# in kotlin-js-store/, and svelte-check covers the same definitions in website/.
./gradlew --console=plain \
  -Pakshar.kmpOnly=true \
  -Pakshar.web=true \
  -Pakshar.web.coreHash="$core_hash" \
  -Pkotlin.js.ir.output.granularity=per-file \
  :core:nepali-linguistics:compileProductionLibraryKotlinJs \
  -x :core:nepali-linguistics:jsProductionLibraryValidateGeneratedByCompilerTypeScript

node scripts/web/bundle-core-js.mjs "$@"
