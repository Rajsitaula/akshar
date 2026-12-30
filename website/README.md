# Akshar (अक्षर) Website, Interactive Keyboard & Language Lab

Official web portal, edge-to-edge **native Akshar keyboard**, shared **Kotlin/JS linguistic engine**, and community **Akshar Language Lab** for [Project Akshar (अक्षर)](https://github.com/Rajsitaula/akshar) — *"Your language. Your keyboard. Your privacy."*

## Architecture

The website ships as a **single GHCR container image** (`ghcr.io/rajsitaula/akshar-web`) running two services in production from one immutable digest:

1. **Frontend & Legacy Lab (`website`, SvelteKit 2 + Svelte 5 + TypeScript strict)**
   - Built with `@sveltejs/adapter-node` (`precompress: true`, `NODE_ENV=production`).
   - Serves all marketing, documentation, interactive keyboard (`/`, `/keyboard`, `/transliteration`, `/playground`), legacy Language Lab (`/lab`, `/lab/verify`, `/lab/words`, `/admin`), accounts (`/signin`, `/profile`, `/auth/confirm`), moderation (`/moderate`), Voice Lab (`/voice`), and `/support` routes.
   - Proxies `/api/v1/*` server-side to `http://api:8080` via `src/routes/api/v1/[...path]/+server.ts` (single origin, no CORS, returns `503 feature_unavailable` cleanly when `AKSHAR_API_ORIGIN` is unset).
   - `src/lib/server/bodyLimit.ts` enforces a `512 KiB` body cap across the site (and `4 MiB` exclusively on `PUT /api/v1/voice/recordings/{id}/audio`, rejecting bodies without `Content-Length` with `411`).
   - `src/hooks.server.ts` sets `Permissions-Policy: microphone=(self)` **only** on `/voice` (`microphone=()` everywhere else) and applies SSR locale/theme cookies pre-paint.

2. **Edge-to-Edge Native Akshar Keyboard (`scripts/web/sync-keyboard-assets.mjs`)**
   - Keyboard layouts, popups, themes, stickers, art-text stickers, emoji catalog, and brand assets are **extracted directly from the Android app source** — never hand-copied.
   - Outputs under `website/`:
     - `src/lib/keyboard/generated/` — `layouts.json` (6 subtypes: Bakaman, Preeti half-shift, Varnamala, Unicode Phonetic, Romanized, English US), `themes.json` (16 themes), `stickers.json` (36 stickers: 24 characters + 12 Momo Couple), `art-text-stickers.json` (116 art-text stickers), `manifest.json`
     - `static/keyboard/` — `emoji-catalog.json` + 6 theme background PNGs
     - `static/stickers/` — 48 VectorDrawable-converted SVGs
     - `static/brand/` — `akshar-logo.svg`, `og-image.png`
   - Run `node scripts/web/sync-keyboard-assets.mjs` to regenerate, or `--check` (enforced in CI) to verify generated files are up to date.

3. **Shared Compiled Kotlin/JS Linguistic Core (`scripts/web/build-core-js.sh`)**
   - Compiles `core/nepali-linguistics` directly to ES modules (committed under `src/lib/engine/generated/` because the Docker build context has no JDK):
     - **`akshar-typing.mjs`** (~55 KB) — main-thread Devanagari composition, deletion, smart full-stop, double-space, and physical hardware-key mapping (zero dictionary, instant key echo).
     - **`akshar-core.mjs`** (~441 KB) — full rule engine, BS calendar, Preeti↔Unicode conversion, snippets, numerals, and Romanized transliteration run inside a dedicated **Web Worker** (`src/lib/engine/engineWorker.ts`, client in `workerClient.ts`).
     - **`akshar-core.manifest.json`** — source commit, `commonMain`/`jsMain` SHA-256 hashes, Kotlin/esbuild versions, and hashed dictionary URLs.
   - Lazy-loads the full compressed dictionaries from `static/engine/` (`akshar_ne_v1.*.akd.gz`, `akshar_en_v1.*.tsv.gz`, `akshar_ne_aliases_v1.*.tsv.gz`, `akshar_ne_roman_v1.*.tsv.gz`, `akshar_names_v1.*.txt.gz` — skipped automatically when `saveData` is enabled) alongside LGPL-2.1, SCOWL, NOTICE, and provenance files.
   - Verified against **12,068 JVM↔JS golden parity vectors** in `core/nepali-linguistics/testvectors/v1/*.jsonl` (`calendar`: 2,572 · `compose`: 2,858 · `delete`: 1,368 · `full_stop`: 1,656 · `hardware_keys`: 6 · `numbers`: 100 · `preeti`: 651 · `romanized`: 2,848 · `snippets`: 9) via `src/lib/engine/coreParity.test.ts`.

4. **Go `/api/v1` Backend (`website/api/`)**
   - Static `CGO_ENABLED=0` Go binary (`/app/bin/akshar-api`) using `net/http`, `pgx/v5`, `go-oidc/v3`, `golang.org/x/oauth2`, and `golang.org/x/text/unicode/norm` (no ORM or web framework).
   - Packages under `website/api/internal/`: `account`, `auth`, `config`, `httpx`, `lab`, `mail`, `moderate`, `nepali`, `points`, `server`, `snapshot`, `store`, `turnstile`, `voice`.
   - CLI subcommands:
     - `akshar-api serve` — HTTP server (`:8080`, internal network only) + advisory-locked background jobs
     - `akshar-api healthcheck` — process liveness probe (`GET /healthz`, independent of DB)
     - `akshar-api admin grant-role --email <address> --role admin|moderator` — bootstrap named admins/moderators after first sign-in
     - `akshar-api jobs run` — execute maintenance jobs once
   - Runs read-only (`read_only: true`, `user: 10001:10001`, `cap_drop: ALL`, no published port) with optional OAuth (Google/GitHub), SMTP magic-link/OTP, Turnstile verification, and encrypted Voice Lab storage (`AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED=false` by default).
   - Shared Nepali validation & PII/spam vectors are verified in both Vitest (`nepaliVectors.test.ts`) and `go test`.

5. **PostgreSQL 16 & Forward-Only Migrations (`db/migrations/001`–`008`)**
   - `db/migrate.mjs` serializes runners with `pg_advisory_lock(hashtext('akshar-migrate'))`, applies each `.sql` file in a transaction, and records applied versions in `schema_migrations`.
   - Migrations `004`–`008` are strictly **expand-only** (no existing table altered), so pre-API images continue running cleanly during rollbacks:
     - `001_init.sql` — `schema_migrations`, `contributions`, `contribution_votes`, `abuse_reports`, `moderation_events`
     - `002_domain_tags.sql` — extended `sentence_tag` domain tags on `contributions`
     - `003_vocabulary_validation.sql` — `vocab_items`, `vocab_votes`, `vocab_events` (append-only via `vocab_refuse_change()` trigger)
     - `004_identity.sql` — users, identities, opaque sessions, challenges, roles, deletion requests, audit log
     - `005_lab_tasks.sql` — licensed sources, versioned tasks, submission envelope, typed mode tables
     - `006_moderation.sql` — reviews, `lab_moderation_events`, appeals, reports, train/dev/test splits, held-out exclusions, immutable snapshots
     - `007_points.sql` — append-only points ledger, balances view, badges, activity days, daily challenges
     - `008_voice.sql` — versioned consent texts (`voice-v1` draft pending legal review), consents, encrypted recording metadata (no audio bytes in Postgres), withdrawal ledger

## Privacy-Boundary Guarantees

Ordinary typing in the Hero Keyboard, `/keyboard`, and `/transliteration` never leaves the browser. This boundary is enforced by automated tests:

- **`src/lib/client/importBoundary.test.ts`** walks the import graph of `lib/engine`, `lib/keyboard`, `routes/keyboard`, and `lib/nepaliUnicodePhonetic.ts` and fails if any module imports `$lib/client/api.ts`, references `/api/`, or calls `sendBeacon`, `new WebSocket`, or `new EventSource`.
- **Single API client** (`src/lib/client/api.ts`) for explicit submissions/account requests only.
- **No typed text in URLs** — correction reports open an in-page modal pre-filled from memory with CC0 unchecked.
- **Legacy F1 privacy fix** (`src/lib/server/contributionsPrivacy.test.ts`) ensures unauthenticated callers of `GET /api/contributions` and SSR Lab pages only see `pending`/`verified` public fields; queries for `disputed`/`rejected` return `items: []` with `restricted: true` and never leak `moderatorNote` or `contentHash`.
- **Turnstile & microphone isolation** — Turnstile loads only on submission forms, never on keyboard pages; microphone permission is granted solely on `/voice`.

## Local Development

Requires **Node.js 22+**, **npm 10+**, and (for the `/api/v1` backend) **Go** matching `website/api/go.mod`. Regenerating the Kotlin/JS engine additionally needs **JDK 17** (no Android SDK).

### Frontend (SvelteKit)

```bash
cd website
cp .env.example .env
npm ci
npm run dev
```

Without `DATABASE_URL`, the legacy Language Lab falls back to a seeded in-memory store so `/lab`, `/lab/verify`, `/contributors`, and `/admin` work immediately. Set `ADMIN_API_TOKEN` in `.env` to test the legacy `/admin` console locally.

### PostgreSQL & Migrations

```bash
# Start a local Postgres 16 database or point DATABASE_URL at one:
export DATABASE_URL=postgres://akshar:akshar@localhost:5432/akshar_lab
cd website
npm run db:migrate
```

### Go `/api/v1` Service (Optional in Local Dev)

```bash
cd website/api
export DATABASE_URL=postgres://akshar:akshar@localhost:5432/akshar_lab
export AKSHAR_AUTH_SECRET=$(openssl rand -hex 32)
go run ./cmd/akshar-api serve
```

Point the SvelteKit dev server at it with `AKSHAR_API_ORIGIN=http://127.0.0.1:8080` in `website/.env`.

### Regenerating Derived Assets

```bash
# Sync Android layouts, themes, stickers, emoji catalog, and brand assets
node scripts/web/sync-keyboard-assets.mjs
node scripts/web/sync-keyboard-assets.mjs --check

# Rebuild Kotlin/JS modules & hashed dictionaries (requires JDK 17 + npm ci in website/)
bash scripts/web/build-core-js.sh
bash scripts/web/build-core-js.sh --check
```

## Verification & Automated Tests

```bash
# Frontend typecheck, unit/parity/privacy tests, and production build
cd website
npm run check   # svelte-kit sync + svelte-check (0 errors, 0 warnings)
npm test        # vitest run (12,068 golden parity vectors, F1 privacy, import boundary, body limits, forwarder)
npm run build   # production adapter-node build in ./build

# Optional: run PostgreSQL-backed Vitest suites against a throwaway DB
AKSHAR_TEST_DATABASE_URL=postgres://akshar:akshar@localhost:5432/akshar_test npm test

# Go API static checks and race-detector test suite
cd ../website/api
go vet ./...
go test -race ./...

# Optional: Go PostgreSQL integration tests
AKSHAR_TEST_DATABASE_URL=postgres://akshar:akshar@localhost:5432/akshar_test go test -race ./...

# Repository-level consistency checks
cd ../..
node scripts/web/sync-keyboard-assets.mjs --check
python3 -B tools/provenance/sync.py --check
python3 -B -m unittest -v tools/sbom/test_sbom.py
python3 -B scripts/wiki/validate.py --repo-root . --wiki-dir /tmp/akshar-wiki-ci
```

## Docker Build & Smoke Test

Build and verify the exact production `linux/amd64` container (both `website` and `api` services, repeatable migrations, `/api/health`, `/api/v1/health`, `/api/v1/features`, voice upload refusal, resilience with `api` stopped, and `503` on DB outage):

```bash
# Full CI end-to-end smoke test (uses deploy/rajlab/compose.yml on port 18090 with isolated volumes)
bash scripts/ci/smoke-web.sh ghcr.io/rajsitaula/akshar-web:ci-local
```

For local self-hosting of the whole stack (PostgreSQL, a one-shot migration, the Go `/api/v1`
service and the website; not used on `rajlab`):

```bash
cd website
cp .env.example .env   # then edit; every variable is described there
docker compose up -d --build
```

The site listens on `127.0.0.1:3000` (`AKSHAR_BIND`, `PORT`). Without a `.env` the passwords and
`AKSHAR_AUTH_SECRET` are public development values, so set your own before anyone else can connect.
On a localhost origin, e-mail sign-in links are printed by `docker compose logs api`. To review and
export what people send, sign in once, grant a role, then use `/moderate` and `/admin`:

```bash
docker compose exec api /app/bin/akshar-api admin grant-role --email you@example.org --role moderator
docker compose exec api /app/bin/akshar-api admin grant-role --email you@example.org --role admin
```

A person cannot moderate their own submissions. Voice collection stays off until
`AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED=signed-in` and `AKSHAR_VOICE_MASTER_KEY` are set (only after the
consent wording has passed legal review) and a moderator exists.

## Environment Variables

### `website` Service

| Variable | Required in Prod? | Purpose |
| --- | --- | --- |
| `ORIGIN` | **Yes** | Deployed origin (e.g., `https://projectakshar.org`) for CSRF checks & `Secure` cookies |
| `PUBLIC_SITE_URL` / `PUBLIC_APP_URL` | Recommended | Public base URL (never hardcoded) |
| `DATABASE_URL` | **Yes** | PostgreSQL connection URL (in-memory dev fallback if unset) |
| `AKSHAR_REQUIRE_POSTGRES` | Prod (`"true"`) | Causes `/api/health` to return `503` if Postgres is unavailable |
| `AKSHAR_API_ORIGIN` | For `/api/v1/*` | Internal URL for Go API (e.g., `http://api:8080`); unset returns `503` on `/api/v1/*` |
| `ADDRESS_HEADER` | Behind Cloudflare | `CF-Connecting-IP` on loopback-only `cloudflared` setups; **omit** if exposed directly |
| `BODY_SIZE_LIMIT` | Recommended (`4M`) | Adapter-node limit allowing audio uploads; `hooks.server.ts` caps other routes at `512 KiB` |
| `ADMIN_API_TOKEN` | **Yes** (legacy `/admin`) | Constant-time verified token (also accepted as `Authorization: Bearer`) |
| `ADMIN_SESSION_SECRET` | Recommended | HMAC signing key for legacy admin session cookie |
| `PUBLIC_TURNSTILE_SITE_KEY` | Recommended | Cloudflare Turnstile widget site key |
| `TURNSTILE_SECRET_KEY` | Recommended | Cloudflare Turnstile verification secret |

### `api` Service (All New Variables Optional via `${NAME:-}`)

| Variable | Default / When Empty | Purpose |
| --- | --- | --- |
| `DATABASE_URL` | Required for API | Shared PostgreSQL 16 connection URL |
| `AKSHAR_PUBLIC_ORIGIN` | `https://projectakshar.org` | Trusted origin for CSRF & OAuth callbacks |
| `AKSHAR_AUTH_SECRET` | Disabled if empty | ≥32 random bytes; HMAC key for codes & anonymous fingerprints |
| `GOOGLE_OAUTH_CLIENT_ID` / `_SECRET` | Disabled if empty | Google OIDC sign-in |
| `GITHUB_OAUTH_CLIENT_ID` / `_SECRET` | Disabled if empty | GitHub OAuth sign-in |
| `AKSHAR_SMTP_HOST` / `_PORT` / `_USERNAME` / `_PASSWORD` / `_FROM` | Disabled if empty | Email magic-link / 6-digit OTP sign-in |
| `PUBLIC_TURNSTILE_SITE_KEY` / `TURNSTILE_SECRET_KEY` | Fails closed on anon writes | Turnstile anti-abuse verification |
| `AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED` | `false` | Use `signed-in` on Rajlab. Only `true` permits guests. All other values disable collection. |
| `AKSHAR_VOICE_DIR` | `/var/lib/akshar/voice` | Private volume mount for encrypted `.wav.enc` files & deletion journal |
| `AKSHAR_VOICE_MASTER_KEY` | Voice off if empty | 32-byte base64 key wrapping per-file AES-256-GCM keys (back up securely) |
| `AKSHAR_VOICE_MAX_TOTAL_BYTES` | `5368709120` (5 GiB) | Total encrypted voice storage quota |

## Production Deployment & Rollback

For `https://projectakshar.org` on `rajlab`, follow:

- [docs/website-redesign/07-production-rollout-and-rollback-plan.md](../docs/website-redesign/07-production-rollout-and-rollback-plan.md) — two-stage rollout, staging backup rehearsal, post-deploy verification, rollback playbook, and owner gates for Voice Lab & `/support`
- [docs/PRODUCTION_DEPLOYMENT.md](../docs/PRODUCTION_DEPLOYMENT.md) — systemd timer & Compose operations runbook

## License

- Website, keyboard UI, Go API & compiled Kotlin core: **Apache License 2.0**
- Bundled Nepali & English dictionaries: see `static/engine/LICENSE-LGPL-2.1.txt`, `static/engine/LICENSE-SCOWL.txt`, `static/engine/NOTICE.txt`, and `static/engine/PROVENANCE*.json`
- Verified community text datasets submitted through Akshar Lab: **CC0-1.0 (Public Domain)**
