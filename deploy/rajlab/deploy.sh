#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
cd /opt/akshar
repo=ghcr.io/rajsitaula/akshar-web
state=/var/lib/akshar-deploy
mkdir -p "$state" "$state/backups"
exec 9>"$state/lock"
flock -n 9 || { echo "Another deployment is running"; exit 0; }
log() { printf '%s %s\n' "$(date -Is)" "$*"; }
read_state() { [[ ! -f $state/$1 ]] || cat "$state/$1"; }
write_state() { printf '%s\n' "$2" > "$state/$1.tmp"; mv -f "$state/$1.tmp" "$state/$1"; }
valid_ref() { [[ $1 =~ ^ghcr\.io/rajsitaula/akshar-web@sha256:[0-9a-f]{64}$ ]]; }
compose() { AKSHAR_IMAGE="$1" docker compose --project-name akshar-production --env-file /opt/akshar/production.env -f /opt/akshar/compose.yml "${@:2}"; }
# An image says whether it carries the API; images from before it did do not.
has_api() { [[ $(docker image inspect --format '{{index .Config.Labels "org.projectakshar.api"}}' "$1") == 1 ]]; }
compose_defines_api() { compose "$1" config --services | grep -qx api; }
runs_api() { compose_defines_api "$1" && has_api "$1"; }
healthy() {
  curl --silent --show-error --fail --max-time 8 http://127.0.0.1:8090/api/health | python3 -c 'import json,sys; d=json.load(sys.stdin); assert d["ok"] and d["storage"]=="postgres"' || return 1
  curl --silent --show-error --fail --max-time 8 http://127.0.0.1:8090/ >/dev/null || return 1
  if runs_api "$1"; then
    curl --silent --show-error --fail --max-time 8 http://127.0.0.1:8090/api/v1/health | python3 -c 'import json,sys; assert json.load(sys.stdin)["ok"]' || return 1
  fi
}
# Dumps hold personal data: keep the newest one and any younger than 30 days, delete the rest.
expire_backups() {
  local newest
  newest=$(find "$state/backups" -maxdepth 1 -type f -name '*.dump' -printf '%T@ %p\n' | sort -nr | head -n1 | cut -d' ' -f2-)
  find "$state/backups" -maxdepth 1 -type f \( -name '*.dump' -o -name '*.dump.tmp' \) -mmin +43200 ! -path "$newest" -delete
}
activate() {
  valid_ref "$1" || return 1
  docker image inspect "$1" >/dev/null 2>&1 || docker pull --platform linux/amd64 "$1" || return 1
  local services=(website)
  if compose_defines_api "$1"; then
    if has_api "$1"; then services+=(api); else compose "$1" rm -sf api || return 1; fi
  fi
  compose "$1" up -d --no-deps --wait --wait-timeout 150 "${services[@]}" || return 1
  healthy "$1"
}
rollback() {
  local target=$1
  if [[ -n $target ]]; then
    log "Restoring $target"
    activate "$target" || { log "CRITICAL: rollback failed; inspect manually"; return 1; }
  else
    log "No previous deployment; stopping failed website"
    compose "$repo:stable" stop website || return 1
    if compose_defines_api "$repo:stable"; then compose "$repo:stable" stop api || return 1; fi
  fi
}
expire_backups
current=$(read_state current)
pending=$(read_state pending)
if [[ -n $pending ]]; then
  log "Interrupted deployment detected: $pending"
  rollback "$current"
  write_state failed "$pending"
  rm -f "$state/pending"
fi
if [[ ${1:-} == --rollback ]]; then
  previous=$(read_state previous)
  valid_ref "$previous" || { log "No previous image"; exit 1; }
  rollback "$previous"
  write_state failed "$current"
  write_state current "$previous"
  write_state previous "$current"
  exit 0
fi
[[ $# == 0 ]] || exit 2
docker pull --platform linux/amd64 "$repo:stable"
candidate=$(docker image inspect --format '{{range .RepoDigests}}{{println .}}{{end}}' "$repo:stable" | grep -m1 "^$repo@sha256:")
valid_ref "$candidate" || exit 1
test "$(docker image inspect --format '{{.Os}}/{{.Architecture}}' "$candidate")" = linux/amd64
test "$(docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.source"}}' "$candidate")" = https://github.com/Rajsitaula/akshar
revision=$(docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$candidate")
[[ $revision =~ ^[0-9a-f]{40}$ ]]
if [[ $candidate == "$current" ]]; then
  healthy "$current" && { log "Already current and healthy"; exit 0; }
  log "Current image unhealthy; attempting recovery"
  activate "$current"
  exit
fi
if [[ $candidate == "$(read_state failed)" ]]; then log "Previously failed or manually rolled back; waiting for a new image"; exit 0; fi
log "Deploying $candidate (previous: ${current:-none})"
compose "$candidate" up -d --wait --wait-timeout 120 postgres
# Backup before migrations. Never automatically restore over newer user submissions.
backup="$state/backups/$(date -u +%Y%m%dT%H%M%SZ)-${candidate: -12}.dump"
compose "$candidate" exec -T postgres pg_dump -U akshar -d akshar_lab -Fc > "$backup.tmp"
test -s "$backup.tmp"
mv "$backup.tmp" "$backup"
write_state pending "$candidate"
if compose "$candidate" run --rm --no-deps website node db/migrate.mjs && activate "$candidate"; then
  write_state previous "$current"
  write_state current "$candidate"
  write_state last-success "$(date -Is)"
  rm -f "$state/pending" "$state/failed"
  log "Deployment healthy: $candidate"
else
  log "Deployment failed: $candidate"
  rollback "$current"
  write_state failed "$candidate"
  rm -f "$state/pending"
  exit 1
fi
