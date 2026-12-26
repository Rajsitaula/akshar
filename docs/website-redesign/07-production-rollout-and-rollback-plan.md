# 07 — Production Rollout & Rollback Plan

- **Service:** Project Akshar Website, Interactive Keyboard & Language Lab API (`https://projectakshar.org`)
- **Host:** `rajlab` (behind Cloudflare Tunnel → `127.0.0.1:8090`, managed by `akshar-deploy.timer`)
- **Branch:** `feat/website-interactive-revamp`
- **Architecture:** Single GHCR image (`ghcr.io/rajsitaula/akshar-web`) running two Compose services (`website` SvelteKit + `api` Go `/api/v1`) from one immutable `@sha256` digest, sharing PostgreSQL 16 with expand-only migrations `004`–`008`.
- **Related Docs:** [02 — Audit Inventory](./02-audit-inventory.md) · [03 — Keyboard Fidelity & Engine](./03-keyboard-fidelity-and-engine.md) · [04 — Backend & Privacy Architecture](./04-backend-and-privacy-architecture.md) · [Production Deployment Runbook](../PRODUCTION_DEPLOYMENT.md)

> [!IMPORTANT]
> **Manual Operator Steps Required:** `akshar-deploy.timer` only pulls new container images and runs `/opt/akshar/deploy.sh` with the **already installed** `/opt/akshar/compose.yml`. Changes in `deploy/rajlab/` are **never** auto-installed. Follow the two-stage rollout below in order.

---

## 1. Pre-Merge Security & CI Gate

### 1.1 Why Finding F1 Drives Prompt Rollout

Finding **F1** is a privacy/access-control defect in the legacy `GET /api/contributions` read path (and server-rendered `/lab` & `/lab/verify` loaders) where unauthenticated callers could read quarantined (`disputed` / `rejected`) rows and moderator-only fields (`moderatorNote`, `contentHash`).

- F1 is **fixed on `feat/website-interactive-revamp`** and guarded by regression tests in `website/src/lib/server/contributionsPrivacy.test.ts` and `website/src/lib/server/contributionsPrivacy.postgres.test.ts`.
- Unauthenticated callers are now strictly limited to `pending` and `verified` public fields; queries for `status=disputed` or `status=rejected` return `items: []` with `restricted: true` and no moderator-only fields; vote/report responses only echo `{ id, kind, status }` (details withheld from public docs until live).
- **Deploy Stage 1 promptly once CI is green and the owner approves the merge** — Stage 1 closes F1 immediately even before the manual Stage 2 activation of the Go `api` service.

### 1.2 Automated CI & Pre-Merge Verification Matrix

Every check below must pass before merging `feat/website-interactive-revamp` into `main`:

| Check | Command | Where Run Today | Pass Criteria |
| --- | --- | --- | --- |
| Keyboard asset drift | `node scripts/web/sync-keyboard-assets.mjs --check` | `website-publish.yml` | Exit `0` (all generated layouts, themes, stickers, emoji catalog, brand assets match Android source) |
| Kotlin/JS core drift | `bash scripts/web/build-core-js.sh --check` | Manual / JDK-enabled pre-merge check *(requires JDK 17, Node 22, `website/node_modules/.bin/esbuild`)* | Exit `0` (committed `akshar-core.mjs`, `akshar-typing.mjs`, manifest, and hashed dictionaries match `core/nepali-linguistics`) |
| Go static analysis | `(cd website/api && go vet ./...)` | `website-publish.yml` | Exit `0`, zero warnings |
| Go unit & race tests | `(cd website/api && go test -race ./...)` | `website-publish.yml` | Exit `0` (run with `AKSHAR_TEST_DATABASE_URL` against throwaway PostgreSQL 16 prior to merge for DB integration tests) |
| SvelteKit typecheck | `(cd website && npm ci && npm run check)` | `website-publish.yml` + `android.yml` | `0 errors and 0 warnings` |
| Vitest suite | `(cd website && npm test)` | `website-publish.yml` + `android.yml` | All suites pass, including 12,068 JVM↔JS golden parity vectors (`coreParity.test.ts`), privacy import-boundary (`importBoundary.test.ts`), F1 privacy tests (`contributionsPrivacy.test.ts`), body-limit tests, and API forwarder tests |
| Production web build | `(cd website && npm run build)` | `website-publish.yml` + `android.yml` | Clean `@sveltejs/adapter-node` build in `website/build/` |
| Container & E2E smoke test | `bash scripts/ci/smoke-web.sh ghcr.io/rajsitaula/akshar-web:ci-local` | `website-publish.yml` | Builds `linux/amd64` image with `org.projectakshar.api=1`, runs `migrate.mjs` twice (idempotency), asserts `/api/health`, `/`, `/api/v1/health`, `/api/v1/features` (`voice.collection=false`), voice upload refusal (`401`/`403`), resilience with `api` stopped (`200` on `/api/health`, `503` on `/api/v1/health`), and `503` on `/api/health` when Postgres stops |
| Wiki & release tag parity | `python3 -B scripts/wiki/validate.py --repo-root . --wiki-dir /tmp/akshar-wiki-ci` | `android.yml` + `wiki-sync.yml` | Exit `0` (`website/src/lib/releases.ts` matches `gradle.properties`, no stale tags) |
| Lexicon provenance sync | `python3 -B tools/provenance/sync.py --check` | `android.yml` | Exit `0` (`website/src/lib/lexiconFacts.json` matches `PROVENANCE.json`) |
| SBOM integrity | `python3 -B -m unittest -v tools/sbom/test_sbom.py` | `android.yml` | Exit `0` (CycloneDX 1.5 website SBOM checks pass) |

> [!NOTE]
> `website/src/lib/server/contributionsPrivacy.postgres.test.ts`, `vocabDb.postgres.test.ts`, and the Go integration tests in `website/api/` are gated by `AKSHAR_TEST_DATABASE_URL`. Because `website-publish.yml` does not currently attach a `postgres:16-alpine` service to the Go test step, run both suites once against a throwaway local `postgres:16-alpine` before merging.

### 1.3 Known Pre-Merge / Post-Merge Differences to Track

- **`build-core-js.sh --check`** is not yet wired into `website-publish.yml` because that workflow has no JDK job. Run it before approving any PR touching `core/nepali-linguistics/**`.
- **Go toolchain version:** `website/api/go.mod` and `website/Dockerfile` currently target **Go 1.22** (which is past EOL). Acceptable only while optional public accounts/Voice Lab stay unconfigured or internal; **must be upgraded to supported Go 1.23+/1.24+ (target Go 1.25 per Doc 04)** before exposing real user accounts or Voice Lab in production.
- **E-mail confirmation route:** `/auth/confirm` exists on the branch; confirm real SMTP delivery end-to-end before announcing email sign-in publicly.

---

## 2. Zero-Data-Loss Staging & Backup Procedure

Execute this staging rehearsal against a cloned production dump **before** approving the merge to `main`.

### 2.1 Take & Verify a Fresh Production Backup (on `rajlab`)

```bash
BACKUP_DIR=/var/lib/akshar-deploy/backups
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
OUT="${BACKUP_DIR}/pre-revamp-${STAMP}.dump"

sudo docker compose --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml \
  exec -T postgres pg_dump -U akshar -d akshar_lab -Fc > "${OUT}.tmp"

test -s "${OUT}.tmp" && sudo mv "${OUT}.tmp" "${OUT}"
sudo ls -lh "${OUT}"

# Verify archive structure without touching production data
pg_restore --list "${OUT}" | head -n 40
pg_restore --list "${OUT}" | grep -E 'TABLE DATA public (contributions|contribution_votes|abuse_reports|moderation_events|vocab_items|vocab_votes|vocab_events)'
```

### 2.2 Clone Into Throwaway PostgreSQL 16 & Test Migrations `004`–`008`

Run on a disposable staging host or local workstation (never on the production container):

```bash
docker run -d --name akshar-mig-test \
  -e POSTGRES_USER=akshar -e POSTGRES_PASSWORD=staging -e POSTGRES_DB=akshar_lab \
  postgres:16-alpine

# Wait until ready
until docker exec akshar-mig-test pg_isready -U akshar -d akshar_lab; do sleep 1; done

# Restore production dump
docker exec -i akshar-mig-test pg_restore -U akshar -d akshar_lab --no-owner --exit-on-error < "${OUT}"
```

Record **before-migration** row counts and checksums for all 8 existing tables:

```bash
docker exec akshar-mig-test psql -U akshar -d akshar_lab -Atc "
SELECT 'schema_migrations', count(*) FROM schema_migrations
UNION ALL SELECT 'contributions', count(*) FROM contributions
UNION ALL SELECT 'contribution_votes', count(*) FROM contribution_votes
UNION ALL SELECT 'abuse_reports', count(*) FROM abuse_reports
UNION ALL SELECT 'moderation_events', count(*) FROM moderation_events
UNION ALL SELECT 'vocab_items', count(*) FROM vocab_items
UNION ALL SELECT 'vocab_votes', count(*) FROM vocab_votes
UNION ALL SELECT 'vocab_events', count(*) FROM vocab_events
ORDER BY 1;" | tee /tmp/counts-before.txt
```

Apply forward-only migrations `004`–`008` **twice** (verifying `pg_advisory_lock(hashtext('akshar-migrate'))` + idempotency):

```bash
DATABASE_URL=postgres://akshar:staging@127.0.0.1:5432/akshar_lab node website/db/migrate.mjs
DATABASE_URL=postgres://akshar:staging@127.0.0.1:5432/akshar_lab node website/db/migrate.mjs
```

*(If testing against the container network instead of a published host port, run `docker run --rm --network container:akshar-mig-test -e DATABASE_URL=postgres://akshar:staging@127.0.0.1:5432/akshar_lab <candidate-image> node db/migrate.mjs`.)*

### 2.3 Verify Existing Tables & Append-Only Triggers Remain Intact

```bash
# 1. Row counts of all 8 original tables must be identical
docker exec akshar-mig-test psql -U akshar -d akshar_lab -Atc "
SELECT 'schema_migrations', count(*) FROM schema_migrations
UNION ALL SELECT 'contributions', count(*) FROM contributions
UNION ALL SELECT 'contribution_votes', count(*) FROM contribution_votes
UNION ALL SELECT 'abuse_reports', count(*) FROM abuse_reports
UNION ALL SELECT 'moderation_events', count(*) FROM moderation_events
UNION ALL SELECT 'vocab_items', count(*) FROM vocab_items
UNION ALL SELECT 'vocab_votes', count(*) FROM vocab_votes
UNION ALL SELECT 'vocab_events', count(*) FROM vocab_events
ORDER BY 1;" | tee /tmp/counts-after.txt
diff -u <(grep -v '^schema_migrations|' /tmp/counts-before.txt) <(grep -v '^schema_migrations|' /tmp/counts-after.txt)

# 2. Confirm 001–008 are all recorded
docker exec akshar-mig-test psql -U akshar -d akshar_lab -Atc \
  "SELECT version FROM schema_migrations ORDER BY version;"

# 3. Confirm vocab_refuse_change() function and append-only triggers on vocab_votes & vocab_events exist
docker exec akshar-mig-test psql -U akshar -d akshar_lab -c \
  "SELECT event_object_table, trigger_name, action_timing, string_agg(event_manipulation, ',' ORDER BY event_manipulation) AS events, action_statement
   FROM information_schema.triggers
   WHERE event_object_table IN ('vocab_votes', 'vocab_events')
   GROUP BY event_object_table, trigger_name, action_timing, action_statement
   ORDER BY 1;"

# 4. Negative trigger check: UPDATE/DELETE on vocab_votes and vocab_events must raise an exception
docker exec akshar-mig-test psql -U akshar -d akshar_lab -v ON_ERROR_STOP=1 -c "
DO \$\$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_proc WHERE proname = 'vocab_refuse_change') THEN
    RAISE NOTICE 'vocab_refuse_change() present';
  ELSE
    RAISE EXCEPTION 'MISSING vocab_refuse_change()!';
  END IF;
END \$\$;"

# 5. Run rollback compatibility check: boot the PREVIOUS production :stable image against migrated DB
#    and verify GET /api/health returns {"ok":true,"storage":"postgres"}.

# 6. Clean up throwaway staging container
docker rm -f akshar-mig-test
```

---

## 3. Two-Stage Rajlab Production Rollout

### Stage 1 — Merge to `main` (Automatic via `akshar-deploy.timer`)

1. **Owner approves and merges** `feat/website-interactive-revamp` into `main` (after Section 1 CI gates and Section 2 staging rehearsal pass).
2. `.github/workflows/website-publish.yml` runs:
   - `validate`: asset check, `go vet`, `go test -race`, `npm ci && npm run check && npm test && npm run build`, and `scripts/ci/smoke-web.sh`.
   - `publish`: `scripts/ci/publish-web.sh` verifies merged PR ancestry, pushes immutable `ghcr.io/rajsitaula/akshar-web:<sha>`, and promotes `:stable`.
3. On `rajlab`, `akshar-deploy.timer` fires within 5 minutes (or trigger manually: `sudo systemctl start akshar-deploy.service`):
   - Pulls `ghcr.io/rajsitaula/akshar-web:stable`, resolves immutable `@sha256:...` digest, verifies `linux/amd64` + OCI `source` & `revision` labels.
   - Takes a custom-format dump (`pg_dump -U akshar -d akshar_lab -Fc`) into `/var/lib/akshar-deploy/backups/`.
   - Runs `node db/migrate.mjs` (applies `004_identity.sql` through `008_voice.sql` under advisory lock; **zero** existing tables altered).
   - Starts the new `website` container against the **old** `/opt/akshar/compose.yml`.
4. **Expected Stage 1 state:**
   - New SvelteKit frontend, interactive native Akshar keyboard, Kotlin/JS engine + Web Worker, and **F1 privacy fix** are live immediately.
   - `/api/v1/*` returns `503 feature_unavailable` because `AKSHAR_API_ORIGIN` is not set yet and the `api` container is not yet defined in `/opt/akshar/compose.yml`.
   - All legacy routes (`/api/health`, `/api/contributions*`, `/api/vocabulary*`, `/api/admin*`) stay 100% online.
   - The `akshar-api` binary sits unused inside the image.

### Stage 2 — Manual Operator Activation on `rajlab`

> [!IMPORTANT]
> Without this manual step, `akshar-deploy.timer` sees `candidate == current` ("Already current and healthy") and will **never** start the `api` service or pick up `ADDRESS_HEADER: CF-Connecting-IP`.

1. **SSH to `rajlab` over Tailscale** and back up the currently installed deploy files:

   ```bash
   sudo cp /opt/akshar/compose.yml /opt/akshar/compose.yml.bak-$(date -u +%Y%m%dT%H%M%SZ)
   sudo cp /opt/akshar/deploy.sh /opt/akshar/deploy.sh.bak-$(date -u +%Y%m%dT%H%M%SZ)
   sudo cp /opt/akshar/production.env /opt/akshar/production.env.bak-$(date -u +%Y%m%dT%H%M%SZ)
   ```

2. **Install updated `deploy/rajlab/compose.yml` and `deploy/rajlab/deploy.sh`** from the merged `main` commit into `/opt/akshar/`:

   ```bash
   sudo install -m 0644 deploy/rajlab/compose.yml /opt/akshar/compose.yml
   sudo install -m 0755 deploy/rajlab/deploy.sh /opt/akshar/deploy.sh
   ```

   Key changes activated by `compose.yml`:
   - `website`: adds `AKSHAR_API_ORIGIN: http://api:8080`, `ADDRESS_HEADER: CF-Connecting-IP` (safe because `127.0.0.1:8090` is loopback-only behind `cloudflared`), and `BODY_SIZE_LIMIT: 4M` (all non-audio routes remain capped at `512 KiB` by `website/src/lib/server/bodyLimit.ts`).
   - `api`: starts `/app/bin/akshar-api serve` from the **same** immutable digest (`read_only: true`, `user: 10001:10001`, `cap_drop: ALL`, `mem_limit: 256m`, `pids_limit: 128`, mounts named volume `akshar-production-voice` at `/var/lib/akshar/voice`, **no published host port**).
   - `deploy.sh`: adds `has_api()` label check, `expire_backups()` (retains newest dump + dumps younger than 30 days), and `/api/v1/health` verification when `runs_api` is true.

3. **Add optional environment secrets to `/opt/akshar/production.env`** (mode `0600`). Every new variable uses `${NAME:-}` in Compose, so leaving any provider unset disables only that method cleanly:

   ```bash
   # Minimum recommended to enable accounts & /api/v1 writes (generate >=32 random bytes):
   AKSHAR_AUTH_SECRET=<openssl rand -hex 32>

   # Optional OAuth providers (register redirect URIs: https://projectakshar.org/api/v1/auth/{google,github}/callback)
   GOOGLE_OAUTH_CLIENT_ID=
   GOOGLE_OAUTH_CLIENT_SECRET=
   GITHUB_OAUTH_CLIENT_ID=
   GITHUB_OAUTH_CLIENT_SECRET=

   # Optional SMTP for email magic-link / 6-digit OTP sign-in
   AKSHAR_SMTP_HOST=
   AKSHAR_SMTP_PORT=587
   AKSHAR_SMTP_USERNAME=
   AKSHAR_SMTP_PASSWORD=
   AKSHAR_SMTP_FROM=

   # Keep Voice Lab public collection CLOSED until all Section 6 owner gates pass!
   AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED=false
   # Leave AKSHAR_VOICE_MASTER_KEY unset until ready to enable Voice Lab.
   ```

4. **Bring up `website` and `api` pinned to the current healthy digest:**

   ```bash
   CURRENT=$(sudo cat /var/lib/akshar-deploy/current)
   echo "Activating digest: ${CURRENT}"

   # Validate rendered Compose config first (never prints secret values to logs outside terminal)
   AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
     --project-name akshar-production \
     --env-file /opt/akshar/production.env \
     -f /opt/akshar/compose.yml config --services

   AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
     --project-name akshar-production \
     --env-file /opt/akshar/production.env \
     -f /opt/akshar/compose.yml up -d --wait --wait-timeout 150 website api
   ```

   *(Verify the `akshar-production-voice` volume is created automatically with owner `10001:10001` or writable by uid `10001`.)*

5. **Bootstrap the first named administrator** (after that person completes one real sign-in via Google, GitHub, or email):

   ```bash
   CURRENT=$(sudo cat /var/lib/akshar-deploy/current)
   AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
     --project-name akshar-production \
     --env-file /opt/akshar/production.env \
     -f /opt/akshar/compose.yml \
     exec api /app/bin/akshar-api admin grant-role --email owner@example.org --role admin
   ```

   Expected output: `Granted admin. Existing sessions were ended.` Have the admin sign in again to receive a fresh 12-hour privileged session.

---

## 4. Post-Deploy Verification Checklist

Run these checks immediately after **Stage 2** (and run checks 1, 2, 4, 5, 7 after **Stage 1** as well):

```bash
# 1. Host & timer status
sudo bash /opt/akshar/status.sh

# 2. Legacy website health (independent of Go API)
curl -fsS --max-time 8 http://127.0.0.1:8090/api/health
# Expect: {"ok":true,"storage":"postgres",...}

# 3. Go API readiness (via website forwarder, same path browsers use)
curl -fsS --max-time 8 http://127.0.0.1:8090/api/v1/health
# Expect: {"ok":true,...}

# 4. Feature flags & safe defaults (voice collection MUST be false)
curl -fsS --max-time 8 http://127.0.0.1:8090/api/v1/features | python3 -m json.tool
# Expect: "voice": { "collection": false, ... }

# 5. Confirm F1 is closed (unauthenticated caller MUST NOT receive disputed/rejected rows or moderator fields)
curl -fsS --max-time 8 'http://127.0.0.1:8090/api/contributions?status=disputed' | python3 -c '
import json, sys
d = json.load(sys.stdin)
assert d["items"] == [], f"LEAK: {d[\"items\"]}"
assert d.get("restricted") is True, f"Expected restricted=True, got {d}"
assert "moderatorNote" not in json.dumps(d) and "contentHash" not in json.dumps(d)
print("F1 CHECK PASSED: items=[], restricted=true, no moderator fields")'

curl -fsS --max-time 8 'http://127.0.0.1:8090/api/contributions?status=rejected' | python3 -c '
import json, sys
d = json.load(sys.stdin)
assert d["items"] == [] and d.get("restricted") is True
print("F1 REJECTED CHECK PASSED")'

# Note: GET /api/contributions currently returns HTTP 200 with { items: [], restricted: true }
# (rather than 400/403) so public UI pages gracefully show an empty/restricted state.

# 6. Confirm unauthenticated voice upload is refused
CODE=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 \
  -X PUT -H 'Content-Type: audio/wav' -H 'Origin: https://projectakshar.org' \
  --data-binary 'RIFF' \
  http://127.0.0.1:8090/api/v1/voice/recordings/00000000-0000-0000-0000-000000000000/audio)
echo "Voice upload HTTP status: ${CODE}"
# Expect: 401 or 403

# 7. Confirm ADDRESS_HEADER: CF-Connecting-IP is active inside website container
sudo docker compose --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml \
  exec website printenv ADDRESS_HEADER AKSHAR_API_ORIGIN BODY_SIZE_LIMIT
# Expect:
#   CF-Connecting-IP
#   http://api:8080
#   4M

# 8. Confirm external HTTPS endpoint behind Cloudflare Tunnel
curl -fsS --max-time 10 https://projectakshar.org/api/health
curl -fsS --max-time 10 https://projectakshar.org/api/v1/health
```

### Browser Zero-Telemetry Typing Check (Manual, DevTools Network Tab)

1. Open an incognito window to `https://projectakshar.org/`, `/keyboard`, and `/transliteration`.
2. Open DevTools → **Network**, check **Preserve log**, and clear existing entries **after initial page load** (and after the Web Worker finishes loading `/engine/*.gz` if triggered).
3. Type Romanized and Devanagari text across multiple layouts (Bakaman, Romanized, Varnamala, Unicode Phonetic, Preeti half-shift) and trigger candidate selection.
4. **Pass criteria:**
   - **Zero** outbound requests to `/api/*`, third-party origins, or Turnstile (`challenges.cloudflare.com`) while typing.
   - No typed text ever appears in any URL query string or path (clicking "Report wrong transliteration" opens an in-page modal, pre-filled from memory, CC0 unchecked, sends nothing until **Submit**).
   - Verify `Permissions-Policy` header blocks `microphone=()` everywhere except `/voice` (`microphone=(self)`).

---

## 5. Instant Rollback Playbook

### 5.1 One-Command Application Rollback

Use this whenever a deployed image exhibits errors, degraded latency, or failed health checks:

```bash
sudo bash /opt/akshar/deploy.sh --rollback
```

What `--rollback` does atomically:
1. Acquires `/var/lib/akshar-deploy/lock` (`flock -n`).
2. Reads `/var/lib/akshar-deploy/previous` and validates the `@sha256:...` digest.
3. Calls `activate "$previous"`:
   - **Rolling back to another API image (`org.projectakshar.api == 1`):** restarts both `website` and `api` on the previous digest and verifies `/api/health`, `/`, and `/api/v1/health`.
   - **Rolling back to a pre-API `stable` image (no `org.projectakshar.api` label):** removes the `api` container via `compose rm -sf api`, restarts `website` on the pre-API digest, and verifies `/api/health` and `/`.
4. Quarantines the bad digest in `/var/lib/akshar-deploy/failed` so the 5-minute timer will **not** re-deploy it in a loop until a newer commit promotes `:stable`.
5. Swaps `current` ↔ `previous` state files.

Confirm health after rollback:

```bash
sudo bash /opt/akshar/status.sh
```

> [!TIP]
> **Why pre-API `stable` images remain 100% compatible with migrations `004`–`008`:**
> Migrations `004_identity.sql`, `005_lab_tasks.sql`, `006_moderation.sql`, `007_points.sql`, and `008_voice.sql` are strictly **expand-only**. No column, constraint, trigger, or index on any of the 8 existing tables (`schema_migrations`, `contributions`, `contribution_votes`, `abuse_reports`, `moderation_events`, `vocab_items`, `vocab_votes`, `vocab_events`) was dropped, renamed, or tightened. Pre-API `website` containers simply ignore the new tables.

### 5.2 Database Restore Procedure (Last Resort Only)

**Never** restore a database dump for a normal application rollback — restoring overwrites newer community submissions created after the dump. Only restore if database corruption or an irreversible data incident occurs.

> [!CAUTION]
> Never run `docker compose down -v`. That deletes both `akshar-production-pg` and `akshar-production-voice`.

1. **Stop writers and timer** so nothing mutates state during restore:

   ```bash
   sudo systemctl stop akshar-deploy.timer
   CURRENT=$(sudo cat /var/lib/akshar-deploy/current)
   AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
     --project-name akshar-production \
     --env-file /opt/akshar/production.env \
     -f /opt/akshar/compose.yml stop website api
   ```

2. **List available dumps** in `/var/lib/akshar-deploy/backups/` (retained by `expire_backups()`: newest dump plus any younger than 30 days):

   ```bash
   sudo ls -lht /var/lib/akshar-deploy/backups/
   ```

3. **Save a safety dump of the current state first** (even if suspected damaged):

   ```bash
   AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
     --project-name akshar-production \
     --env-file /opt/akshar/production.env \
     -f /opt/akshar/compose.yml \
     exec -T postgres pg_dump -U akshar -d akshar_lab -Fc \
     > "/var/lib/akshar-deploy/backups/pre-restore-$(date -u +%Y%m%dT%H%M%SZ).dump"
   ```

4. **Restore the chosen dump into `akshar_lab`:**

   ```bash
   DUMP=/var/lib/akshar-deploy/backups/<chosen>.dump
   AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
     --project-name akshar-production \
     --env-file /opt/akshar/production.env \
     -f /opt/akshar/compose.yml \
     exec -T postgres pg_restore -U akshar -d akshar_lab \
       --clean --if-exists --no-owner --single-transaction --exit-on-error < "${DUMP}"
   ```

5. **Post-restore checklist before reopening writes:**
   - If any account deletions were executed after the dump timestamp, **replay the deletion journal** stored on the `akshar-production-voice` volume so erased accounts are not resurrected (see [04 — Backend & Privacy Architecture §7.5](./04-backend-and-privacy-architecture.md)).
   - Verify row counts and `SELECT version FROM schema_migrations ORDER BY version;`.
   - Bring services back up (`up -d --wait website api`), re-run Section 4 verification checks, and re-enable the timer: `sudo systemctl start akshar-deploy.timer`.

---

## 6. Owner Gates Before Enabling Optional Public Features

Do **not** flip either feature on until every gate in its checklist is explicitly signed off by the project owner.

### 6.1 Public Voice Lab (`AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED=true`)

The Go API enforces fail-closed activation: collection stays disabled unless **all** runtime guards pass (flag exact string `"true"`, valid 32-byte base64 `AKSHAR_VOICE_MASTER_KEY`, writable `/var/lib/akshar/voice`, published consent version, and at least one active moderator). Before turning it on:

- [ ] **Go Toolchain Upgrade:** Bump `website/api/go.mod` and the builder stage in `website/Dockerfile` from EOL **Go 1.22** to a currently supported release (**Go 1.23+ / 1.24+**, target Go 1.25 per Doc 04). Rebuild, pass `go test -race ./...`, and deploy.
- [ ] **Legal Review of `voice-v1` Consent Text (EN + NE):** Replace the draft wording in `website/db/migrations/008_voice.sql` (via a **new** migration / consent version row — never edit applied `008`) after review against GDPR and Nepal's Individual Privacy Act, 2075, including confirmation of whether training/evaluation consent (box 2) stays required and which licence governs future public voice datasets.
- [ ] **`AKSHAR_VOICE_MASTER_KEY` Provisioning & Backup Policy:** Generate a 32-byte base64 key (`openssl rand -base64 32`), store it in `/opt/akshar/production.env` **and** the owner's off-host secret store. Document key-loss consequence (losing the master key renders all encrypted `.wav.enc` files permanently unreadable) and decide whether encrypted volume backups (≤ 30-day expiry) are enabled.
- [ ] **Named Moderators Assigned:** At least one named human moderator (ideally two, for independent appeal review) granted `moderator` or `admin` via `akshar-api admin grant-role`, with audio review/rejection guidance for PII or background speakers.
- [ ] **Privacy & Security Docs Updated:** Update `PRIVACY.md`, `/privacy`, `SECURITY.md`, and `docs/THREAT_MODEL.md` with accounts, cookies, SMTP sender, Voice Lab retention, deletion process, and a direct privacy-request email address.
- [ ] **Deletion & Restore Drill Completed:** Verify end-to-end recording upload → owner listen → delete leaves no readable `.wav.enc` or `wrapped_key`, and confirm `AKSHAR_VOICE_MAX_TOTAL_BYTES` fits host disk headroom.

### 6.2 Support / Donations Page (`/support`)

Currently, `website/src/routes/support/+page.svelte` intentionally displays *"Payment channels are being configured"* with zero unverified handles or bank details. Before adding payment channels:

- [ ] **Owner-Approved Payment Details Only:** Supply verified, project-owned Nepal-friendly and/or international channels (e.g., GitHub Sponsors, eSewa, Khalti, bank QR) with exact account names and QR images.
- [ ] **Static Only (No Payment Backend):** Keep `/support` strictly static links and images — no payment processor SDK, webhooks, donor database, or card handling inside `website` or `api`.
- [ ] **Independence Disclosure Preserved:** Retain the neutrality pledge stating donations never affect moderation, accuracy reviews, dataset inclusion, or points/badges.
