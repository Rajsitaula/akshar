#!/usr/bin/env bash
set -Eeuo pipefail
image=${1:?image tag required}
# Build and test precisely the image that will be pushed.
docker build --platform linux/amd64 --label "org.opencontainers.image.source=https://github.com/Rajsitaula/akshar" \
  --label "org.opencontainers.image.title=Akshar Website" --label "org.opencontainers.image.licenses=Apache-2.0" \
  --label "org.opencontainers.image.version=$(node -p "require('./website/package.json').version")" \
  --label "org.opencontainers.image.revision=${GITHUB_SHA:-$(git rev-parse HEAD)}" \
  --label "org.projectakshar.api=1" -t "$image" website
export AKSHAR_IMAGE="$image" AKSHAR_DATA_VOLUME="akshar-ci-${GITHUB_RUN_ID:-$$}-${GITHUB_RUN_ATTEMPT:-1}"
export POSTGRES_PASSWORD="$(openssl rand -hex 24)" ADMIN_API_TOKEN="$(openssl rand -hex 32)" ADMIN_SESSION_SECRET="$(openssl rand -hex 32)"
export PUBLIC_TURNSTILE_SITE_KEY=1x00000000000000000000AA TURNSTILE_SECRET_KEY=1x0000000000000000000000000000000AA
export AKSHAR_HOST_PORT=18090
export AKSHAR_VOICE_VOLUME="$AKSHAR_DATA_VOLUME-voice" AKSHAR_AUTH_SECRET="$(openssl rand -hex 32)"
compose=(docker compose -p "$AKSHAR_DATA_VOLUME" -f deploy/rajlab/compose.yml)
docker volume create "$AKSHAR_DATA_VOLUME" >/dev/null
cleanup() {
  if [[ $1 != 0 ]]; then "${compose[@]}" logs --tail 50 || true; fi
  "${compose[@]}" down --remove-orphans || true
  docker volume rm "$AKSHAR_DATA_VOLUME" >/dev/null || true
  docker volume rm "$AKSHAR_VOICE_VOLUME" >/dev/null 2>&1 || true
}
trap 'cleanup $?' EXIT
"${compose[@]}" up -d --wait postgres
"${compose[@]}" run --rm --no-deps website node db/migrate.mjs
"${compose[@]}" up -d --no-deps --wait --wait-timeout 120 website
curl --fail --silent --show-error http://127.0.0.1:18090/api/health | python3 -c 'import json,sys; d=json.load(sys.stdin); assert d["ok"] and d["storage"]=="postgres"'
curl --fail --silent --show-error http://127.0.0.1:18090/ >/dev/null
# The API from the same image: reachable only through the site, voice collection closed.
"${compose[@]}" up -d --no-deps --wait --wait-timeout 120 api
curl --fail --silent --show-error http://127.0.0.1:18090/api/v1/health | python3 -c 'import json,sys; assert json.load(sys.stdin)["ok"]'
curl --fail --silent --show-error http://127.0.0.1:18090/api/v1/features | python3 -c 'import json,sys; d=json.load(sys.stdin); assert d["accounts"] is True and d["voice"]["collection"] is False'
curl --fail --silent --show-error http://127.0.0.1:18090/api/v1/lab/tasks | python3 -c 'import json,sys; assert json.load(sys.stdin)["tasks"]'
upload=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 -X PUT -H 'Content-Type: audio/wav' -H 'Origin: https://projectakshar.org' \
  --data-binary 'RIFF' http://127.0.0.1:18090/api/v1/voice/recordings/00000000-0000-0000-0000-000000000000/audio)
[[ $upload == 401 || $upload == 403 ]]
# The site stays up without the API.
"${compose[@]}" stop api
curl --fail --silent --show-error http://127.0.0.1:18090/api/health >/dev/null
test "$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 http://127.0.0.1:18090/api/v1/health)" = 503
# Test the Rajlab policy through the website proxy using a disposable key.
export AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED=signed-in
export AKSHAR_VOICE_MASTER_KEY="$(openssl rand -base64 32)"
"${compose[@]}" up -d --no-deps --wait --wait-timeout 120 api
voice=http://127.0.0.1:18090/api/v1/voice
curl -fsS http://127.0.0.1:18090/api/v1/features | python3 -c 'import json,sys; v=json.load(sys.stdin)["voice"]; assert v["collection"] is True and v["guestCollection"] is False'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$voice/prompts")" = 401
test "$(curl -sS -o /dev/null -w '%{http_code}' -H 'Origin: https://projectakshar.org' -H 'Content-Type: application/json' -d '{}' "$voice/recordings")" = 401
test "$(curl -sS -o /dev/null -w '%{http_code}' -X PUT -H 'Origin: https://projectakshar.org' -H 'Content-Type: audio/wav' --data-binary RIFF "$voice/recordings/00000000-0000-0000-0000-000000000000/audio")" = 401
"${compose[@]}" stop api
# Migrations must be repeatable, and readiness must fail if the database is unavailable.
"${compose[@]}" run --rm --no-deps website node db/migrate.mjs
"${compose[@]}" stop postgres
test "$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 http://127.0.0.1:18090/api/health)" = 503
